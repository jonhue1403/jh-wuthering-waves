package com.jh.wuwa.runtime

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.jh.wuwa.IsolatedAndroidTest
import com.jh.wuwa.core.ControlLayout
import com.jh.wuwa.core.Flow
import com.jh.wuwa.core.FlowProgram
import com.jh.wuwa.core.FlowStep
import com.jh.wuwa.core.GameControl
import com.jh.wuwa.core.GrayFrame
import com.jh.wuwa.core.MapPhase
import com.jh.wuwa.core.MapReading
import com.jh.wuwa.core.NormalizedPoint
import com.jh.wuwa.core.NormalizedRect
import com.jh.wuwa.core.OnTimeout
import com.jh.wuwa.core.ScreenText
import com.jh.wuwa.core.SenseRequest
import com.jh.wuwa.core.Senses
import com.jh.wuwa.core.StepKind
import com.jh.wuwa.core.TemplateMatcher
import com.jh.wuwa.core.TextItem
import com.jh.wuwa.sampleFrame
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.android.controller.ServiceController
import java.time.Duration

/**
 * Coordinator tests for flows that read text. Recognition results are fed straight into the
 * session, as the worker would deliver them. They prove gating, tap position and cancellation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED)
class TextFlowSessionTest : IsolatedAndroidTest() {
    private val target = "com.example.game"
    private val launcher = "com.example.launcher"
    private val controllers = mutableListOf<ServiceController<AutomationAccessibilityService>>()
    private val claimBox = NormalizedRect(0.40f, 0.60f, 0.60f, 0.70f) // centre (0.5, 0.65)

    @After
    fun destroyServices() {
        // Taps are reset only by a successful start, so arm and stop a text flow for later classes.
        connectedWithCapture()
        SessionController.startRoutine(application, program())
        SessionController.stopRoutine("Test cleanup")
        controllers.forEach { it.destroy() }
        controllers.clear()
    }

    private fun textStep(area: NormalizedRect? = null) = FlowStep(
        kind = StepKind.TAP_TEXT,
        label = "Claim button",
        text = "Claim",
        area = area,
    )

    private fun waitStep() = FlowStep(
        kind = StepKind.WAIT_IMAGE,
        label = "Menu visible",
        image = TemplateMatcher.capture(sampleFrame(), NormalizedRect(0.25f, 0.25f, 0.75f, 0.75f)),
        timeoutMs = 5_000,
        onTimeout = OnTimeout.STOP,
        matchThreshold = 0.9,
        waitUntilGone = false,
    )

    private fun program(steps: List<FlowStep> = listOf(textStep()), library: List<Flow> = emptyList()) =
        FlowProgram(Flow("text-flow", "Text flow", target, steps), layout = null, library = library)

    private fun idle(millis: Long) = shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    private fun dispatches(service: AutomationAccessibilityService) = shadowOf(service).gesturesDispatched

    /** Connects a service whose active window belongs to [packageName], then starts capture. */
    private fun connectedWithCapture(packageName: String = target): AutomationAccessibilityService {
        val controller = Robolectric.buildService(AutomationAccessibilityService::class.java).create()
        controllers += controller
        val service = controller.get()
        shadowOf(service).setCanDispatchGestures(true)
        shadowOf(service).setRootInActiveWindow(AccessibilityNodeInfo.obtain().apply { this.packageName = packageName })
        SessionController.configure(application, target)
        SessionController.connectAccessibility(service)
        SessionController.captureStarted()
        SessionController.foregroundChanged(packageName)
        // The focus-settle window must pass before any frame or text result can be accepted.
        idle(400)
        return service
    }

    private fun show(service: AutomationAccessibilityService, packageName: String) {
        shadowOf(service).setRootInActiveWindow(AccessibilityNodeInfo.obtain().apply { this.packageName = packageName })
        SessionController.foregroundChanged(packageName)
    }

    /** Delivers one frame exactly as the capture worker would. */
    private fun deliver(gray: GrayFrame = sampleFrame(), packageName: String = target) {
        val geometry = CaptureService.displayGeometry(application)
        val bitmap = Bitmap.createBitmap(gray.width, gray.height, Bitmap.Config.ARGB_8888)
        val permit = checkNotNull(SessionController.capturePermit()) { "No capture permit for $packageName" }
        SessionController.acceptFrame(
            CapturedFrame(bitmap, gray, geometry.width, geometry.height, geometry.rotation, packageName),
            permit,
        )
        idle(20)
    }

    private fun textSense(present: Boolean, area: NormalizedRect? = null, box: NormalizedRect = claimBox) = Senses(
        text = ScreenText(
            items = if (present) listOf(TextItem("Claim", 0.98, box)) else emptyList(),
            capturedAtMs = SystemClock.elapsedRealtime(),
            area = area,
        ),
    )

    private fun feed(senses: Senses, permit: SessionController.CapturePermit? = null) {
        SessionController.acceptSenses(senses, permit ?: checkNotNull(SessionController.capturePermit()))
    }

    /** One recognition turn: time passes, a fresh frame arrives, then a text result taken after it. */
    private fun cycle(present: Boolean, area: NormalizedRect? = null) {
        idle(120)
        deliver()
        feed(textSense(present, area))
    }

    private fun untilDispatched(service: AutomationAccessibilityService, count: Int) {
        var turns = 0
        while (dispatches(service).size < count && turns++ < 10) cycle(present = true)
        assertEquals("Expected $count tap(s)", count, dispatches(service).size)
    }

    private fun acknowledgeLast(service: AutomationAccessibilityService) {
        val dispatch = dispatches(service).last()
        dispatch.callback().onCompleted(dispatch.description())
    }

    @Test
    fun aTapTextFlowDispatchesExactlyOneTapAtTheCentreOfTheText() {
        val service = connectedWithCapture()
        SessionController.startRoutine(application, program())
        assertTrue(SessionController.snapshot.routineRunning)

        untilDispatched(service, 1)
        val dispatch = dispatches(service).single()
        assertEquals(1, dispatch.description().strokeCount)
        val points = shadowOf(dispatch.description().getStroke(0).path).points
        assertEquals(1, points.size)
        val screen = CaptureService.displayGeometry(application)
        // dispatchPlan maps a normalised point to pixels as point * (size - 1).
        assertEquals(0.5f * (screen.width - 1), points[0].x, 0.01f)
        assertEquals(0.65f * (screen.height - 1), points[0].y, 0.01f)

        acknowledgeLast(service)
        assertEquals(1, SessionController.snapshot.taps)

        // The text is still on screen at the tapped spot, so it must not be tapped again.
        repeat(3) { cycle(present = true) }
        assertEquals(1, dispatches(service).size)
        assertTrue(SessionController.snapshot.status, SessionController.snapshot.status.contains("disappear"))

        repeat(3) { cycle(present = false) }
        idle(120) // The runner reads the newest result on its next tick.
        assertFalse(SessionController.snapshot.routineRunning)
        assertTrue(SessionController.snapshot.status, SessionController.snapshot.status.contains("Finished"))
        assertEquals(1, dispatches(service).size)
        assertEquals(1, SessionController.snapshot.taps)
        assertEquals(SenseRequest.NONE, SessionController.wantedSenses)
    }

    @Test
    fun aMapFlowTapsTheMinimapAndPressesBackOnlyOnceTheMapIsRecognised() {
        val service = connectedWithCapture()
        val gray = sampleFrame()
        val middle = NormalizedPoint(0.5f, 0.5f)
        val layout = ControlLayout(gray.width, gray.height, mapOf(GameControl.MINIMAP to NormalizedPoint(0.11f, 0.12f)))
        val flow = Flow("map-flow", "Map flow", target, listOf(FlowStep(StepKind.FIND_POSITION, "Follow")))
        SessionController.startRoutine(application, FlowProgram(flow, layout))
        fun look() {
            idle(120)
            deliver()
            SessionController.wantedSenses.map?.let {
                val point = middle.takeIf { _ -> it.phase != MapPhase.REMEMBER_MINIMAP }
                feed(Senses(map = MapReading(it.phase, point, 0.6, 2.7, SystemClock.elapsedRealtime())))
            }
        }
        repeat(4) { look() }
        assertEquals(1, dispatches(service).size)
        acknowledgeLast(service)
        assertEquals(emptyList<Int>(), shadowOf(service).globalActionsPerformed)

        repeat(6) { look() }
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_BACK), shadowOf(service).globalActionsPerformed)
        assertEquals(MapPhase.LOCATE, SessionController.wantedSenses.map?.phase)
        assertTrue(SessionController.snapshot.status, "at 50% across" in SessionController.snapshot.status)
        assertEquals("Only the minimap was tapped", 1, dispatches(service).size)
    }

    @Test
    fun wantedSensesFollowsTheCurrentStepAndClearsWhenTheFlowIsStopped() {
        connectedWithCapture()
        val area = NormalizedRect(0.1f, 0.1f, 0.9f, 0.5f)
        SessionController.startRoutine(application, program(steps = listOf(waitStep(), textStep(area))))
        idle(120)
        deliver()
        assertEquals("A picture wait needs no text", SenseRequest.NONE, SessionController.wantedSenses)

        repeat(5) { idle(120); deliver() }
        assertTrue(SessionController.snapshot.status, SessionController.snapshot.status.contains("step 2/2"))
        assertEquals(SenseRequest(text = true, area = area, echoes = false), SessionController.wantedSenses)

        SessionController.stopRoutine("Stopped by user")
        assertEquals(SenseRequest.NONE, SessionController.wantedSenses)
    }

    @Test
    fun wantedSensesClearsWhenCaptureEnds() {
        connectedWithCapture()
        SessionController.startRoutine(application, program())
        repeat(2) { idle(120); deliver() }
        assertTrue(SessionController.snapshot.status, SessionController.wantedSenses.text)

        SessionController.captureStopped("User revoked screen sharing")
        assertFalse(SessionController.snapshot.routineRunning)
        assertEquals(SenseRequest.NONE, SessionController.wantedSenses)
    }

    @Test
    fun aTextResultForAnotherAreaIsIgnoredUntilItMatches() {
        val service = connectedWithCapture()
        val area = NormalizedRect(0.1f, 0.1f, 0.9f, 0.5f)
        SessionController.startRoutine(application, program(steps = listOf(textStep(area))))
        repeat(6) { cycle(present = true, area = null) }
        assertTrue("Text read over the whole screen must not satisfy a step limited to an area", dispatches(service).isEmpty())
        assertTrue(SessionController.snapshot.routineRunning)

        untilDispatchedWithArea(service, area)
        assertEquals(1, dispatches(service).size)
    }

    private fun untilDispatchedWithArea(service: AutomationAccessibilityService, area: NormalizedRect) {
        var turns = 0
        while (dispatches(service).isEmpty() && turns++ < 10) cycle(present = true, area = area)
        assertEquals(1, dispatches(service).size)
    }

    @Test
    fun sensesTakenBeforeAFocusChangeCannotCauseATapAfterTheAppReturns() {
        val service = connectedWithCapture()
        SessionController.startRoutine(application, program())
        repeat(2) { idle(120); deliver() }
        val stale = checkNotNull(SessionController.capturePermit())

        show(service, launcher)
        assertFalse(SessionController.snapshot.routineRunning)
        show(service, target)
        idle(400)

        SessionController.startRoutine(application, program())
        repeat(2) { idle(120); deliver() }
        assertTrue(SessionController.snapshot.routineRunning)

        // Results recognised from the old focus carry an old permit and must never reach the flow.
        repeat(4) {
            idle(60)
            feed(textSense(present = true), permit = stale)
            deliver()
        }
        assertTrue("Stale text must not produce a tap", dispatches(service).isEmpty())
        assertTrue(SessionController.snapshot.routineRunning)

        // Control: fresh results from the current focus do tap, so the empty result above is meaningful.
        untilDispatched(service, 1)
    }

    @Test
    fun recognitionFailureStopsARunningTextFlowWithAReadableReason() {
        connectedWithCapture()
        SessionController.startRoutine(application, program())
        // Recognition is only requested once the flow is running, so let it start first.
        repeat(2) { idle(120); deliver() }
        assertTrue(SessionController.snapshot.status, SessionController.snapshot.routineRunning)
        assertTrue(SessionController.wantedSenses.text)

        SessionController.recognitionFailed("the text model could not be loaded")
        assertFalse(SessionController.snapshot.routineRunning)
        assertEquals(
            "Text recognition stopped working: the text model could not be loaded",
            SessionController.snapshot.status,
        )
    }

    @Test
    fun recognitionFailureIsIgnoredWhenNothingNeedsRecognition() {
        connectedWithCapture()
        val blank = GrayFrame(96, 64, ByteArray(96 * 64) { 128.toByte() }, SystemClock.elapsedRealtime())
        // The picture is never shown, so the flow keeps waiting and never reads text.
        SessionController.startRoutine(application, program(steps = listOf(waitStep())))
        repeat(3) { idle(120); deliver(gray = blank.copy(capturedAtMs = SystemClock.elapsedRealtime())) }
        assertTrue(SessionController.snapshot.routineRunning)
        assertTrue(SessionController.wantedSenses.isEmpty)

        SessionController.recognitionFailed("the text model could not be loaded")
        assertTrue("A flow that reads no text must not stop", SessionController.snapshot.routineRunning)
        assertFalse(SessionController.snapshot.status.contains("Text recognition"))
    }

    @Test
    fun aTextOnlyFlowStartsAtAnyCaptureSizeButAnImageFlowRefusesAnotherSize() {
        connectedWithCapture()
        val wide = GrayFrame(200, 120, ByteArray(200 * 120) { if ((it % 200 / 4 + it / 200 / 4) % 2 == 0) 40 else 210.toByte() }, 0L)
        fun wideFrame() = wide.copy(capturedAtMs = SystemClock.elapsedRealtime())

        SessionController.startRoutine(application, program())
        repeat(3) { idle(120); deliver(gray = wideFrame()) }
        assertTrue(SessionController.snapshot.status, SessionController.snapshot.routineRunning)
        assertFalse(SessionController.snapshot.status.contains("dimensions"))

        SessionController.startRoutine(application, program(steps = listOf(waitStep())))
        repeat(2) { idle(120); deliver(gray = wideFrame()) }
        assertFalse(SessionController.snapshot.routineRunning)
        assertTrue(SessionController.snapshot.status, SessionController.snapshot.status.contains("Capture dimensions changed"))
    }

    @Test
    fun aParentFlowRunningTheSameChildTwiceTapsOncePerChild() {
        val child = Flow("claim-child", "Claim child", target, listOf(textStep()))
        val parent = Flow(
            "parent-flow", "Parent", target,
            listOf(
                FlowStep(kind = StepKind.RUN_FLOW, label = "First claim", flowId = "claim-child"),
                FlowStep(kind = StepKind.RUN_FLOW, label = "Second claim", flowId = "claim-child"),
            ),
        )
        val service = connectedWithCapture()
        SessionController.startRoutine(application, FlowProgram(parent, layout = null, library = listOf(child)))
        assertTrue(SessionController.snapshot.routineRunning)

        untilDispatched(service, 1)
        acknowledgeLast(service)
        repeat(2) { cycle(present = true) }
        assertEquals("The first child must not re-tap while its text is still shown", 1, dispatches(service).size)
        repeat(2) { cycle(present = false) }

        untilDispatched(service, 2)
        acknowledgeLast(service)
        assertEquals(2, SessionController.snapshot.taps)
        repeat(2) { cycle(present = true) }
        assertEquals(2, dispatches(service).size)
        repeat(2) { cycle(present = false) }
        idle(120) // The runner reads the newest result on its next tick.

        assertFalse(SessionController.snapshot.status, SessionController.snapshot.routineRunning)
        assertEquals(2, SessionController.snapshot.taps)
        assertEquals(2, dispatches(service).size)
        assertTrue(SessionController.snapshot.status, SessionController.snapshot.status.contains("Finished"))
    }
}
