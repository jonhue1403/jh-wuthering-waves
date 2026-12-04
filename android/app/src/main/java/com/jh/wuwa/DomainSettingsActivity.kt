package com.jh.wuwa

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import com.jh.wuwa.core.FarmingMaterialCatalog
import com.jh.wuwa.core.OcrDomainRoutine
import com.jh.wuwa.runtime.SessionController

class DomainSettingsActivity : Activity() {
    private lateinit var store: DomainProfileStore
    private val fields = linkedMapOf<String, EditText>()
    private val cues = linkedMapOf<DomainStage, TextView>()
    private lateinit var claimState: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = DomainProfileStore(this, RoutineStore.target(this))
        val page = Ui.column(this, 18)
        val scroll = ScrollView(this).apply { setBackgroundColor(Ui.background); addView(page) }
        page.addView(Ui.label(this, "Material domain farming", 26f, bold = true))
        page.addView(Ui.label(this, "English OCR · " + store.target, 13f, Ui.muted))
        val limits = Ui.panel(this)
        fun field(key: String, label: String, default: String, numeric: Boolean) {
            limits.addView(Ui.label(this, label, 14f))
            val input = if (key == "material") AutoCompleteTextView(this).apply {
                setAdapter(ArrayAdapter(this@DomainSettingsActivity, android.R.layout.simple_dropdown_item_1line,
                    FarmingMaterialCatalog.englishLabels))
                threshold = 1
            } else EditText(this)
            fields[key] = input.apply {
                inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
                setSingleLine(true); setTextColor(Ui.text)
                setText(store.value(key, default)); contentDescription = label
                filters = arrayOf(android.text.InputFilter.LengthFilter(if (numeric) 5 else 80))
                limits.addView(this)
            }
        }
        field("material", "Exact English material name", "", false)
        field("price", "Ordinary Waveplates per claim", "", true)
        field("budget", "Total ordinary Waveplates allowed this session", "0", true)
        field("runs", "Maximum domain runs", "1", true)
        field("attacks", "Maximum basic attacks per run (1–100)", "30", true)
        field("minutes", "Session timeout in minutes (1–15)", "3", true)
        page.addView(limits)
        val training = Ui.panel(this)
        training.addView(Ui.label(this, "Teach the domain screens", 20f, bold = true))
        training.addView(Ui.label(this, "Start screen capture from the home screen. Play one run manually and return here at each stage to mark its text and touch target. Use the same landscape layout throughout.", 14f, Ui.muted))
        training.addView(Ui.button(this, "Open game for calibration") { launchGame() })
        for (stage in DomainStage.values()) {
            val button = Ui.button(this, stage.title) { calibrate(stage) }
            cues[stage] = button; training.addView(button)
        }
        page.addView(training)
        val controls = Ui.panel(this)
        claimState = Ui.label(this, "", 14f, Ui.warning)
        controls.addView(claimState)
        controls.addView(Ui.button(this, "Review and start", true) { review() })
        controls.addView(Ui.button(this, "Stop domain session") { SessionController.stopRoutine("Domain session stopped by user.") })
        controls.addView(Ui.button(this, "Reconcile interrupted claim") { reconcile() })
        page.addView(controls)
        setContentView(scroll); Ui.insetRoot(this, scroll)
    }

    override fun onResume() {
        super.onResume()
        for ((stage, label) in cues) label.text = store.read(stage)?.let { "${stage.title} · ${it.cue.text}" } ?: "Teach · ${stage.title}"
        claimState.text = if (SessionController.hasPendingDomainClaim(this, store.target))
            "A previous claim needs review. Check your in-game inventory and Waveplates before starting again." else ""
    }

    override fun onPause() {
        store.saveFields(fields.mapValues { it.value.text.toString().trim() })
        super.onPause()
    }

    private fun notice(message: String) {
        AlertDialog.Builder(this).setMessage(message).setPositiveButton("OK", null).show()
    }

    private fun launchGame() {
        val intent = packageManager.getLaunchIntentForPackage(store.target)
        if (intent == null) notice("Game unavailable. Check the package on the home screen.")
        else runCatching { startActivity(intent) }.onFailure { notice("Unable to open the selected game.") }
    }

    private fun calibrate(stage: DomainStage) {
        val frame = SessionController.latestFrame
        if (!SessionController.snapshot.captureActive || frame == null || frame.sourcePackage != store.target) {
            notice("Start screen capture, open the selected game, show this stage, then return here."); return
        }
        DomainCalibrationActivity.pendingFrame = frame
        startActivity(Intent(this, DomainCalibrationActivity::class.java).putExtra("stage", stage.name)
            .putExtra("target", store.target))
    }

    private fun review() {
        if (SessionController.hasPendingDomainClaim(this, store.target)) {
            notice("Reconcile the interrupted claim before starting."); return
        }
        val state = SessionController.snapshot
        if (!state.captureActive || !state.accessibilityConnected) {
            notice("Enable touch control and start screen capture on the home screen first."); return
        }
        val profile = runCatching {
            val saved = DomainStage.values().associateWith { store.read(it) ?: error("Teach the ${it.title} screen first.") }
            val entry = saved.getValue(DomainStage.ENTRY)
            require(saved.values.all { it.width == entry.width && it.height == entry.height &&
                it.screenWidth == entry.screenWidth && it.screenHeight == entry.screenHeight && it.rotation == entry.rotation }) {
                "The saved screens use different display layouts. Teach them again in one orientation."
            }
            fun cue(stage: DomainStage) = saved.getValue(stage).cue
            fun number(key: String) = fields.getValue(key).text.toString().trim().toIntOrNull()
                ?: error("Enter a whole number for ${fields.getValue(key).contentDescription}.")
            require(number("budget") >= number("price")) { "The session budget must cover at least one ordinary claim." }
            require(number("minutes") in 1..15) { "Choose 1–15 minutes for the session timeout." }
            OcrDomainRoutine(targetPackage = store.target, frameWidth = entry.width, frameHeight = entry.height,
                materialLabel = fields.getValue("material").text.toString().trim(), entry = cue(DomainStage.ENTRY),
                combat = cue(DomainStage.COMBAT), claim = cue(DomainStage.CLAIM), cost = cue(DomainStage.COST),
                receipt = cue(DomainStage.RECEIPT), repeat = cue(DomainStage.REPEAT), waveplatesPerClaim = number("price"),
                waveplateBudget = number("budget"), maxRuns = number("runs"), maxAttacksPerRun = number("attacks"), timeoutMs = number("minutes") * 60_000L,
                displayWidth = entry.screenWidth, displayHeight = entry.screenHeight, displayRotation = entry.rotation)
        }.getOrElse { notice(it.message ?: "Check the material, cues and limits."); return }
        val launch = packageManager.getLaunchIntentForPackage(store.target) ?: return notice("Game not installed or unavailable.")
        AlertDialog.Builder(this).setTitle("Start this domain session?")
            .setMessage("${profile.materialLabel}\nUp to ${profile.maxRuns} run(s), ${profile.waveplatesPerClaim} ordinary Waveplates per claim, and ${profile.waveplateBudget} Waveplates total. Stops after ${profile.timeoutMs / 60_000} minute(s). Start on the calibrated entry screen.")
            .setNegativeButton("Cancel", null).setPositiveButton("Start") { _, _ ->
                SessionController.startOcrDomain(this, profile)
                if (!SessionController.snapshot.routineRunning) { notice(SessionController.snapshot.status); return@setPositiveButton }
                runCatching { startActivity(launch) }.onFailure {
                    SessionController.stopRoutine("Game could not be opened."); notice("Game could not be opened.")
                }
            }.show()
    }

    private fun reconcile() {
        if (!SessionController.hasPendingDomainClaim(this, store.target)) return notice("There is no interrupted claim for this game.")
        AlertDialog.Builder(this).setTitle("Have you checked the claim?")
            .setMessage("Compare your inventory and Waveplate balance in the game. Confirming clears the saved interruption so you can start a new session with a fresh budget.")
            .setNegativeButton("Back", null).setPositiveButton("I checked both") { _, _ ->
                val cleared = SessionController.confirmDomainClaimReconciled(this, store.target)
                if (cleared) claimState.text = "" else notice("Stop the session and try again.")
            }.show()
    }
}
