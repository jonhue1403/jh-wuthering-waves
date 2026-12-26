package com.jh.wuwa

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import com.jh.wuwa.runtime.SessionController

/** Connecting the phone, the single learned button, the report and the game variant. */
class MainActivity : ShellActivity() {
    private lateinit var controls: TextView
    private lateinit var calibration: TextView
    private lateinit var target: EditText
    private lateinit var repetitions: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = Ui.column(this, 14)
        page.addView(Ui.label(this, "Settings", 22f, bold = true))
        Ui.gap(page, 10)

        val setup = Ui.panel(this)
        setup.addView(Ui.label(this, "1  ·  Connect touch control", 16f, bold = true))
        controls = Ui.label(this, "", 13f, Ui.muted)
        setup.addView(controls)
        setup.addView(Ui.label(this, "Touch control only runs the actions you start. Images and calibration stay on this phone.", 13f, Ui.muted))
        setup.addView(Ui.button(this, "Accessibility settings") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        page.addView(setup)

        val capture = Ui.panel(this)
        capture.addView(Ui.label(this, "2  ·  Share the game screen", 16f, bold = true))
        capture.addView(Ui.label(this, "Hold the phone in landscape. Select the whole screen in Android’s prompt.", 13f, Ui.muted))
        capture.addView(Ui.row(this, Ui.button(this, "Start screen capture") { beginCapture() }, Ui.button(this, "Stop screen capture") { SessionController.stopCapture(this) }, Ui.button(this, "Open game") { openGame() }))
        page.addView(capture)

        val learn = Ui.panel(this)
        learn.addView(Ui.label(this, "Teach one button", 16f, bold = true))
        learn.addView(Ui.label(this, "Visit a game menu, then return here. Select a distinctive button from the last captured game image.", 13f, Ui.muted))
        calibration = Ui.label(this, "No calibration saved", 13f, Ui.accent)
        learn.addView(calibration)
        repetitions = Ui.input(this, "Maximum taps (1–50)").apply {
            setText("1")
            inputType = InputType.TYPE_CLASS_NUMBER
            contentDescription = "Maximum taps"
        }
        learn.addView(Ui.setting(this, "Maximum taps", "Repeats only after the learned image disappears and returns. Stops after 60 seconds or if you leave the game.", repetitions))
        learn.addView(Ui.row(this, Ui.button(this, "Calibrate from game image") { calibrate() }, Ui.button(this, "Run saved routine", true) { runSaved() }))
        page.addView(learn)

        val advanced = Ui.panel(this)
        advanced.addView(Ui.label(this, "Advanced", 16f, bold = true))
        target = Ui.input(this, "").apply {
            setText(RoutineStore.target(this@MainActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            textSize = 12f
            contentDescription = "Target game package"
        }
        advanced.addView(Ui.setting(this, "Game package", "The global version is the default. Change this only for another installed game variant.", target))
        advanced.addView(Ui.row(this, Ui.button(this, "Save game package") { saveTarget() }, Ui.button(this, "Export session report") { exportReport() }))
        page.addView(advanced)
        page.addView(Ui.label(this, "0.3 · Prototype. Keep the phone unlocked and the game visible.", 12f, Ui.muted))
        Ui.gap(page, 16)
        setPage(Page.SETTINGS, ScrollView(this).apply { addView(page) })
    }

    override fun refreshSession() {
        super.refreshSession()
        if (!::calibration.isInitialized) return
        controls.text = if (SessionController.snapshot.accessibilityConnected) "Touch control connected" else "Enable JH WuWa touch control in Android Accessibility settings."
        calibration.text = RoutineStore.load(this)?.let { "Saved: ${it.name}\n${it.template.frameWidth} × ${it.template.frameHeight} · ${it.targetPackage}" }
            ?: "No calibration saved"
    }

    private fun saveTarget() {
        runCatching {
            val value = target.text.toString().trim()
            RoutineStore.setTarget(this, value)
            SessionController.configure(this, value)
            toast("Game package saved")
        }.onFailure { showError(it.message ?: "Invalid package") }
    }

    @Deprecated("Activity result API retained to avoid a runtime UI dependency")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_EXPORT || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        runCatching {
            contentResolver.openOutputStream(uri, "wt")?.use {
                it.write(SessionController.exportReport().toByteArray(Charsets.UTF_8))
            } ?: error("The document could not be opened")
        }.onSuccess { toast("Session report saved") }
            .onFailure { showError(it.message ?: "Could not save report") }
    }

    private fun calibrate() {
        val frame = SessionController.latestFrame
        if (frame == null || frame.sourcePackage != RoutineStore.target(this)) {
            showError("Start capture and open your selected game first. Return here after its menu is visible.")
            return
        }
        CalibrationActivity.pendingFrame = frame
        startActivity(Intent(this, CalibrationActivity::class.java))
    }

    private fun runSaved() {
        val routine = RoutineStore.load(this) ?: return showError("Calibrate a button first")
        val count = repetitions.text.toString().toIntOrNull()
        if (count == null || count !in 1..50) return showError("Choose between 1 and 50 taps")
        if (routine.targetPackage != RoutineStore.target(this)) return showError("This calibration belongs to a different game package. Calibrate this game again.")
        launch(routine.copy(maxTaps = count))
    }

    private fun exportReport() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "jh-wuwa-session.json")
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_EXPORT)
    }

    private companion object {
        const val REQUEST_EXPORT = 11
    }
}
