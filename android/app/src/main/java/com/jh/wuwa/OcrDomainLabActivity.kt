package com.jh.wuwa

import android.app.Activity
import android.app.AlertDialog
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.jh.wuwa.core.DomainCue
import com.jh.wuwa.core.NormalizedRect
import com.jh.wuwa.core.OcrDomainRoutine
import com.jh.wuwa.runtime.CapturedFrame
import com.jh.wuwa.runtime.SessionController

/** The same on-device OCR runner as a game profile, aimed only at this activity's controls. */
class OcrDomainLabActivity : Activity() {
    private lateinit var action: Button
    private lateinit var detail: TextView
    private lateinit var start: Button
    private lateinit var result: TextView
    private lateinit var status: TextView
    private lateinit var clock: TextView
    private val scene = DomainLabScene()
    private val listener = { updateStatus() }
    private var resumedAt = 0L
    private var startTime = 0L
    private var trialStarted = false
    private val updateClock = object : Runnable {
        override fun run() {
            // A changing timer also gives MediaProjection fresh frames on an otherwise static page.
            val session = SessionController.snapshot
            if (session.captureActive) {
                val running = trialStarted && session.routineRunning
                val tenths = (SystemClock.elapsedRealtime() - if (running) startTime else resumedAt) / 100
                val prefix = if (running) "Trial time" else "Lab time"
                clock.text = "$prefix ${tenths / 10}.${tenths % 10} s"
            }
            clock.postDelayed(this, 330)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val controls = Ui.column(this, 12)
        controls.addView(Ui.label(this, "Domain OCR lab", 22f, bold = true))
        controls.addView(Ui.label(this, "Two practice runs on this screen. All costs and rewards are simulated.", 14f, Ui.muted))
        result = Ui.label(this, "", 14f).also { controls.addView(it) }
        clock = Ui.label(this, "", 12f, Ui.muted).also { controls.addView(it) }
        status = Ui.label(this, "", 13f, Ui.warning).apply {
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
        }.also { controls.addView(it) }
        start = Ui.button(this, "Run two OCR trials", true) { requestTest() }.also { controls.addView(it) }
        controls.addView(Ui.button(this, "Stop test") { SessionController.stopRoutine("Domain lab stopped.") })
        controls.addView(Ui.button(this, "Return to touch lab") { finish() })

        val field = Ui.column(this, 12).apply { gravity = Gravity.CENTER }
        detail = Ui.label(this, "", 26f, Ui.text, true).apply {
            gravity = Gravity.CENTER
            setSingleLine()
            setAutoSizeTextTypeUniformWithConfiguration(16, 26, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        field.addView(detail, LinearLayout.LayoutParams(-1, Ui.dp(this, 52)))
        action = Ui.button(this, DomainLabScene.ENTRY) {
            if (trialStarted && SessionController.snapshot.routineRunning) {
                scene.press()
                renderScene()
            }
        }.apply {
            setSingleLine()
            setAutoSizeTextTypeUniformWithConfiguration(16, 26, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            setTypeface(typeface, Typeface.BOLD)
        }
        field.addView(action, LinearLayout.LayoutParams(-1, Ui.dp(this, 64)))
        val scroller = ScrollView(this).apply { addView(controls) }
        val page = LinearLayout(this).apply {
            orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setBackgroundColor(Ui.background)
            if (landscape) {
                addView(scroller, LinearLayout.LayoutParams(0, -1, 0.42f))
                addView(field, LinearLayout.LayoutParams(0, -1, 0.58f))
            } else {
                // Keep recognition regions stationary even when the controls need to scroll.
                addView(scroller, LinearLayout.LayoutParams(-1, 0, 0.6f))
                addView(field, LinearLayout.LayoutParams(-1, 0, 0.4f))
            }
        }
        val root = FrameLayout(this).apply { addView(page) }
        setContentView(root)
        Ui.insetRoot(this, root)
        renderScene()
    }

    override fun onResume() {
        super.onResume()
        SessionController.setLabActive(true)
        SessionController.addListener(listener)
        resumedAt = SystemClock.elapsedRealtime()
        clock.post(updateClock)
        updateStatus()
    }

    override fun onPause() {
        trialStarted = false
        SessionController.removeListener(listener)
        SessionController.setLabActive(false)
        clock.removeCallbacks(updateClock)
        super.onPause()
    }

    private fun requestTest() {
        if (!SessionController.hasPendingDomainClaim(this, packageName)) {
            startTest()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Reset the unfinished practice claim?")
            .setMessage("The previous test stopped during its simulated reward. Reset this lab’s practice budget and item count to start again.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Reset practice") { _, _ ->
                if (SessionController.confirmDomainClaimReconciled(this, packageName)) {
                    scene.reset()
                    renderScene()
                    Toast.makeText(this, "Practice reset. Tap Run two OCR trials.", Toast.LENGTH_SHORT).show()
                }
            }.show()
    }

    private fun startTest() {
        val frame = SessionController.latestFrame
        if (frame == null || frame.sourcePackage != packageName ||
            SystemClock.elapsedRealtime() - frame.gray.capturedAtMs !in 0L..1000L) {
            Toast.makeText(this, "Start capture and wait for a fresh lab frame.", Toast.LENGTH_LONG).show()
            return
        }
        val actionRegion = displayRegion(action, frame) ?: return
        val detailRegion = displayRegion(detail, frame) ?: return
        val routine = OcrDomainRoutine(
            targetPackage = packageName, frameWidth = frame.gray.width, frameHeight = frame.gray.height,
            materialLabel = DomainLabScene.MATERIAL,
            entry = DomainCue(DomainLabScene.ENTRY, actionRegion),
            combat = DomainCue(DomainLabScene.COMBAT, actionRegion),
            claim = DomainCue(DomainLabScene.CLAIM, actionRegion),
            cost = DomainCue(DomainLabScene.COST_LABEL, detailRegion),
            receipt = DomainCue(DomainLabScene.RECEIPT, detailRegion),
            repeat = DomainCue(DomainLabScene.REPEAT, actionRegion),
            waveplatesPerClaim = DomainLabScene.COST, waveplateBudget = 2 * DomainLabScene.COST,
            maxRuns = 2, maxAttacksPerRun = 5, timeoutMs = 120_000,
            displayWidth = frame.displayWidth, displayHeight = frame.displayHeight, displayRotation = frame.rotation,
        )
        scene.reset()
        startTime = SystemClock.elapsedRealtime()
        renderScene()
        SessionController.startOcrDomain(this, routine)
        trialStarted = SessionController.snapshot.routineRunning
    }

    private fun displayRegion(view: View, frame: CapturedFrame): NormalizedRect? {
        val point = IntArray(2)
        view.getLocationOnScreen(point)
        val right = point[0] + view.width
        val bottom = point[1] + view.height
        if (view.width == 0 || view.height == 0 || point[0] < 0 || point[1] < 0 ||
            right > frame.displayWidth || bottom > frame.displayHeight) {
            Toast.makeText(this, "Wait for the lab layout to fit the captured display.", Toast.LENGTH_LONG).show()
            return null
        }
        return NormalizedRect(point[0].toFloat() / frame.displayWidth, point[1].toFloat() / frame.displayHeight,
            right.toFloat() / frame.displayWidth, bottom.toFloat() / frame.displayHeight)
    }

    private fun renderScene() {
        action.text = scene.actionText
        detail.text = scene.detailText
        result.text = "Practice claims: ${scene.claims}/2 · Attack hits: ${scene.totalAttacks} · Items received: ${scene.items}"
    }

    private fun updateStatus() {
        val session = SessionController.snapshot
        if (!session.routineRunning) trialStarted = false
        start.isEnabled = !session.routineRunning
        status.text = session.status
    }
}

/** Scene transitions occur only when the displayed button receives a click. */
internal class DomainLabScene {
    companion object {
        const val MATERIAL = "FF Mech Core"
        const val ENTRY = "Start Challenge"
        const val COMBAT = "Attack"
        const val CLAIM = "Claim Rewards"
        const val REPEAT = "Repeat Challenge"
        const val COST = 40
        const val COST_LABEL = "Waveplates 40"
        const val RECEIPT = "FF Mech Core ×2"
    }

    var actionText = ENTRY
        private set
    val detailText get() = when (actionText) {
        CLAIM -> COST_LABEL
        REPEAT -> RECEIPT
        else -> ""
    }
    var claims = 0
        private set
    var totalAttacks = 0
        private set
    val items get() = claims * 2
    private var encounterHits = 0

    fun reset() {
        actionText = ENTRY
        claims = 0
        totalAttacks = 0
        encounterHits = 0
    }

    fun press() {
        when (actionText) {
            ENTRY -> { encounterHits = 0; actionText = COMBAT }
            COMBAT -> {
                totalAttacks++
                encounterHits++
                if (encounterHits == 2) actionText = CLAIM
            }
            CLAIM -> { claims++; actionText = REPEAT }
            REPEAT -> if (claims < 2) actionText = ENTRY
        }
    }
}
