package com.jh.wuwa

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.jh.wuwa.core.AutomationProgram
import com.jh.wuwa.runtime.CaptureService
import com.jh.wuwa.runtime.SessionController

/**
 * The frame around every main page, laid out like the desktop window: the session and one main button
 * on top, the menu on the left, the page beside it. The button always offers the next thing to do.
 */
abstract class ShellActivity : Activity() {
    protected enum class Page(val title: String, val icon: Int, val group: String) {
        TASKS("Tasks", R.drawable.task_category_onetime, "RUN"),
        FARM("Farming", R.drawable.task_map, "RUN"),
        CONTROLS("Controls", R.drawable.task_multi_account, "GAME"),
        SETTINGS("Settings", R.drawable.task_settings, "APP"),
        TOUCH_LAB("Touch lab", R.drawable.task_category_trigger, "APP"),
    }

    private lateinit var dot: View
    private lateinit var status: TextView
    private lateinit var metrics: TextView
    private lateinit var next: Button
    private val handler = Handler(Looper.getMainLooper())
    private val listener: () -> Unit = { refreshSession() }
    private val tick = object : Runnable {
        override fun run() { refreshSession(); handler.postDelayed(this, 1000) }
    }

    protected fun setPage(page: Page, content: View) {
        SessionController.configure(this, RoutineStore.target(this))
        val root = Ui.column(this).apply { setBackgroundColor(Ui.background) }
        root.addView(header(), LinearLayout.LayoutParams(-1, -2))
        root.addView(View(this).apply { setBackgroundColor(Ui.border) }, LinearLayout.LayoutParams(-1, Ui.dp(this, 1)))
        val body = LinearLayout(this)
        // Too narrow for words in portrait, which only happens on foldables and tablets.
        val wide = resources.configuration.screenWidthDp >= 700
        body.addView(menu(page, wide), LinearLayout.LayoutParams(Ui.dp(this, if (wide) 156 else 52), -1))
        body.addView(content, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        Ui.insetRoot(this, root)
    }

    /** A list with the details of the chosen item: side by side, or one above the other on narrow screens. */
    protected fun twoPanes(list: View, details: View): View = LinearLayout(this).apply {
        val wide = resources.configuration.run { screenWidthDp > screenHeightDp }
        orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        val gap = Ui.dp(context, 12)
        setPadding(gap, gap, gap, 0)
        addView(list, if (wide) LinearLayout.LayoutParams(0, -1, 0.45f).apply { marginEnd = gap } else LinearLayout.LayoutParams(-1, 0, 1f))
        addView(details, if (wide) LinearLayout.LayoutParams(0, -1, 0.55f) else LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun header() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Ui.rail)
        val gap = Ui.dp(context, 12)
        setPadding(gap, gap / 2, gap, gap / 2)
        addView(Ui.icon(context, R.drawable.ic_app, 26, null))
        addView(Ui.label(context, "JH-WUWA", 14f, bold = true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = gap / 2; marginEnd = gap })
        dot = View(context)
        addView(dot, LinearLayout.LayoutParams(Ui.dp(context, 8), Ui.dp(context, 8)).apply { marginEnd = gap / 2 })
        val words = Ui.column(context)
        status = Ui.label(context, "", 13f, bold = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        metrics = Ui.label(context, "", 11f, Ui.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        words.addView(status); words.addView(metrics)
        // The reason a run ended can be longer than two lines.
        words.setOnClickListener { AlertDialog.Builder(context).setMessage(SessionController.snapshot.status).setPositiveButton("OK", null).show() }
        addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = gap })
        next = Ui.button(context, "", true) { nextStep() }
        addView(next, LinearLayout.LayoutParams(-2, -2))
        next.setPadding(gap * 3 / 2, 0, gap * 3 / 2, 0)
    }

    private fun menu(current: Page, wide: Boolean): View {
        val column = Ui.column(this, 8)
        var group = ""
        Page.entries.forEach { page ->
            if (wide && page.group != group) {
                group = page.group
                column.addView(Ui.label(this, group, 11f, Ui.muted, true).apply { setPadding(Ui.dp(context, 8), Ui.dp(context, 8), 0, Ui.dp(context, 2)) })
            }
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                val gap = Ui.dp(context, 8)
                setPadding(gap, 0, gap, 0)
                background = if (page == current) Ui.touchable(context, Ui.selected, stroke = Ui.primary) else Ui.touchable(context, Ui.rail)
                contentDescription = page.title
                addView(Ui.icon(context, page.icon, 18, if (page == current) Ui.accent else Ui.muted))
                if (wide) addView(Ui.label(context, page.title, 14f, bold = page == current).apply { setPadding(gap, 0, 0, 0) })
                setOnClickListener { if (page != current) open(page) }
            }
            column.addView(row, LinearLayout.LayoutParams(-1, Ui.dp(this, 42)).apply { bottomMargin = Ui.dp(this@ShellActivity, 2) })
        }
        return ScrollView(this).apply { setBackgroundColor(Ui.rail); addView(column) }
    }

    private fun open(page: Page) {
        when (page) {
            Page.TASKS -> show(FlowsActivity::class.java)
            Page.FARM -> show(FarmActivity::class.java)
            Page.SETTINGS -> show(MainActivity::class.java)
            Page.TOUCH_LAB -> startActivity(Intent(this, TouchLabActivity::class.java))
            Page.CONTROLS -> openControls()
        }
    }

    /** Pages keep what was chosen on them, and Back leads to the tasks. */
    private fun show(page: Class<out ShellActivity>) {
        startActivity(Intent(this, page).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    @Deprecated("The newer back callbacks need Android 13")
    override fun onBackPressed() {
        if (this is FlowsActivity) moveTaskToBack(true) else open(Page.TASKS)
    }

    protected fun openControls() {
        val frame = SessionController.latestFrame
        if (frame == null || frame.sourcePackage != RoutineStore.target(this)) {
            return showError("Start capture and open your selected game first. Return here after its menu is visible.")
        }
        ControlsActivity.pendingFrame = frame
        startActivity(Intent(this, ControlsActivity::class.java))
    }

    override fun onResume() {
        super.onResume()
        SessionController.addListener(listener)
        tick.run()
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        SessionController.removeListener(listener)
        super.onPause()
    }

    protected open fun refreshSession() {
        if (!::status.isInitialized) return
        val s = SessionController.snapshot
        status.text = s.status
        metrics.text = "Capture ${if (s.captureActive) "on" else "off"}  ·  Touch control ${if (s.accessibilityConnected) "connected" else "not connected"}  ·  ${s.taps} taps"
        dot.background = Ui.rounded(this, if (s.routineRunning) Ui.primary else if (s.captureActive && s.accessibilityConnected) READY else Ui.warning)
        val title = when {
            s.routineRunning -> "Stop"
            !s.accessibilityConnected -> "Enable touch control"
            !s.captureActive -> "Start screen capture"
            else -> "Open game"
        }
        if (next.text != title) next.text = title
    }

    private fun nextStep() {
        val s = SessionController.snapshot
        when {
            s.routineRunning -> SessionController.stopRoutine()
            !s.accessibilityConnected -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            !s.captureActive -> beginCapture()
            else -> openGame()
        }
    }

    /** Arms [program] and brings the game to the front, or says what is missing. */
    protected fun launch(program: AutomationProgram) {
        if (!SessionController.snapshot.captureActive) return showError("Start screen capture first")
        if (!SessionController.snapshot.accessibilityConnected) return showError("Enable touch control first")
        val game = packageManager.getLaunchIntentForPackage(program.targetPackage)
            ?: return showError("The selected game is not installed or cannot be opened")
        SessionController.startRoutine(this, program)
        runCatching { startActivity(game) }.onFailure {
            SessionController.stopRoutine("Game could not be opened")
            showError("The game could not be opened")
        }
    }

    protected fun openGame() {
        val launch = packageManager.getLaunchIntentForPackage(RoutineStore.target(this))
        if (launch == null) showError("Game not found. Check the installed variant’s package in Settings.")
        else runCatching { startActivity(launch) }.onFailure { showError("The game could not be opened") }
    }

    protected fun beginCapture() {
        if (!SessionController.snapshot.accessibilityConnected) {
            showError("Enable touch control first so captured images can be limited to your selected game or the touch lab.")
            return
        }
        if (SessionController.snapshot.captureActive) { toast("Capture is already active"); return }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        } else requestCapture()
    }

    private fun requestCapture() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else manager.createScreenCaptureIntent()
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_CAPTURE)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS) requestCapture()
    }

    @Deprecated("Activity result API retained to avoid a runtime UI dependency")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CAPTURE) return
        if (resultCode == RESULT_OK && data != null) {
            CaptureService.start(this, resultCode, data)
            toast("Capture starting. Open the game or touch lab.")
        } else toast("Screen sharing was not started")
    }

    protected fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    protected fun showError(message: String) {
        AlertDialog.Builder(this).setTitle("One more step").setMessage(message).setPositiveButton("OK", null).show()
    }

    private companion object {
        const val REQUEST_CAPTURE = 10
        const val REQUEST_NOTIFICATIONS = 12
        val READY = android.graphics.Color.rgb(108, 203, 95)
    }
}
