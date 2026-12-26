package com.jh.wuwa.runtime

import android.graphics.Bitmap
import android.os.Looper
import android.view.accessibility.AccessibilityNodeInfo
import com.jh.wuwa.IsolatedAndroidTest
import com.jh.wuwa.sampleFrame
import com.jh.wuwa.core.Flow
import com.jh.wuwa.core.FlowProgram
import com.jh.wuwa.core.FlowStep
import com.jh.wuwa.core.GrayFrame
import com.jh.wuwa.core.NormalizedRect
import com.jh.wuwa.core.OnTimeout
import com.jh.wuwa.core.StepKind
import com.jh.wuwa.core.TemplateMatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.android.controller.ServiceController
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.time.Duration

/** Coordinator tests for flows. They prove gating, timing and cancellation, not game behaviour. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED)
class FlowSessionTest : IsolatedAndroidTest() {
    private val target = "com.example.game"
    private val controllers = mutableListOf<ServiceController<AutomationAccessibilityService>>()

    @After
    fun destroyServices() {
        // The shared tap counter is reset only by a successful start, and IsolatedAndroidTest
        // does not reset it. Arm and stop a flow so later test classes see zero taps.
        connectedWithCapture()
        SessionController.startRoutine(application, program())
        SessionController.stopRoutine("Test cleanup")
        controllers.forEach { it.destroy() }
        controllers.clear()
    }

    private fun waitStep(): FlowStep = FlowStep(
        kind = StepKind.WAIT_IMAGE,
        label = "Menu visible",
        image = TemplateMatcher.capture(sampleFrame(), NormalizedRect(0.25f, 0.25f, 0.75f, 0.75f)),
        timeoutMs = 5_000,
        onTimeout = OnTimeout.STOP,
        matchThreshold = 0.9,
        waitUntilGone = false,
    )

    private fun tapStep(): FlowStep = waitStep().copy(
        kind = StepKind.TAP_IMAGE,
        label = "Menu button",
        waitUntilGone = true,
    )

    private fun program(packageName: String = target, steps: List<FlowStep> = listOf(waitStep())) =
        FlowProgram(Flow("session-flow", "Session flow", packageName, steps), layout = null)

    private fun idle(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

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
        // The focus-settle window must pass before any frame can be accepted.
        idle(400)
        return service
    }

    /** Delivers one frame exactly as the capture worker would, from the same geometry the service checks. */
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

    @Test
    fun aFlowCannotStartWithoutCapture() {
        val controller = Robolectric.buildService(AutomationAccessibilityService::class.java).create()
        controllers += controller
        SessionController.configure(application, target)
        SessionController.connectAccessibility(controller.get())
        SessionController.startRoutine(application, program())
        assertFalse(SessionController.snapshot.routineRunning)
        assertTrue(SessionController.snapshot.status.contains("Start screen capture"))
    }

    @Test
    fun aFlowCannotStartWithoutAccessibility() {
        SessionController.configure(application, target)
        SessionController.captureStarted()
        SessionController.startRoutine(application, program())
        assertFalse(SessionController.snapshot.routineRunning)
        assertTrue(SessionController.snapshot.status.contains("accessibility"))
    }

    @Test
    fun aFlowForAnotherPackageIsRefusedEvenWithCaptureAndAccessibility() {
        val service = connectedWithCapture()
        SessionController.startRoutine(application, program(packageName = "com.example.other"))
        assertFalse(SessionController.snapshot.routineRunning)
        assertTrue(SessionController.snapshot.status.contains("another app"))
        idle(500)
        assertTrue(shadowOf(service).gesturesDispatched.isEmpty())
    }

    @Test
    fun aFlowArmsThenTimesOutAfterTenSecondsWithoutFrames() {
        connectedWithCapture()
        SessionController.startRoutine(application, program())
        assertTrue(SessionController.snapshot.routineRunning)
        assertTrue(SessionController.snapshot.status.contains("10 seconds"))
        idle(9_000)
        assertTrue("Still inside the 10 second arming window", SessionController.snapshot.routineRunning)
        assertEquals(0L, SessionController.snapshot.frameCount)
        idle(1_500)
        assertFalse(SessionController.snapshot.routineRunning)
        assertTrue(SessionController.snapshot.status.contains("10 seconds"))
    }

    @Test
    fun captureLossEndsAFlowWithoutAutoResume() {
        val service = connectedWithCapture()
        SessionController.startRoutine(application, program(steps = listOf(waitStep())))
        assertTrue(SessionController.snapshot.routineRunning)
        SessionController.captureStopped("User revoked screen sharing")
        assertFalse(SessionController.snapshot.routineRunning)
        SessionController.captureStarted()
        SessionController.foregroundChanged(target)
        idle(1_000)
        deliver()
        idle(500)
        assertFalse("A new capture must not resume the old flow", SessionController.snapshot.routineRunning)
        assertTrue(shadowOf(service).gesturesDispatched.isEmpty())
    }

    @Test
    fun changingTheTargetEndsAFlowWithoutAutoResume() {
        connectedWithCapture()
        SessionController.startRoutine(application, program())
        assertTrue(SessionController.snapshot.routineRunning)
        SessionController.configure(application, "com.example.other")
        assertFalse(SessionController.snapshot.routineRunning)
        assertTrue(SessionController.snapshot.status.contains("Target changed"))
        SessionController.configure(application, target)
        idle(500)
        assertFalse("Switching back must not resume the old flow", SessionController.snapshot.routineRunning)
    }

    @Test
    fun stopEndsAFlowAndLaterFramesDoNotResumeIt() {
        val service = connectedWithCapture()
        SessionController.startRoutine(application, program())
        SessionController.stopRoutine("Stopped by user")
        assertFalse(SessionController.snapshot.routineRunning)
        assertEquals("Stopped by user", SessionController.snapshot.status)
        deliver()
        idle(500)
        assertFalse(SessionController.snapshot.routineRunning)
        assertTrue(shadowOf(service).gesturesDispatched.isEmpty())
    }

    private fun show(service: AutomationAccessibilityService, packageName: String) {
        shadowOf(service).setRootInActiveWindow(AccessibilityNodeInfo.obtain().apply { this.packageName = packageName })
        SessionController.foregroundChanged(packageName)
    }

    /** The user presses Run outside the game, so arming must tolerate other apps for its 10 seconds. */
    @Test
    fun anArmedFlowWaitsForTheGameToAppear() {
        val service = connectedWithCapture()
        show(service, "com.example.launcher")
        SessionController.startRoutine(application, program())
        idle(2_000)
        assertTrue(SessionController.snapshot.routineRunning)
        assertTrue(shadowOf(service).gesturesDispatched.isEmpty())
        show(service, target)
        idle(400)
        repeat(2) { deliver(); idle(120) }
        assertTrue(SessionController.snapshot.routineRunning)
        assertTrue(SessionController.snapshot.status, SessionController.snapshot.status.contains("step 1/1"))
    }

    @Test
    fun leavingTheGameEndsARunningFlowAndReturningDoesNotResumeIt() {
        val service = connectedWithCapture()
        SessionController.startRoutine(application, program(steps = listOf(waitStep(), tapStep())))
        repeat(2) { deliver(); idle(120) }
        assertTrue(SessionController.snapshot.status, SessionController.snapshot.status.contains("step 1/2"))
        show(service, "com.example.launcher")
        assertFalse(SessionController.snapshot.routineRunning)
        assertTrue(SessionController.snapshot.status.contains("left the foreground"))
        show(service, target)
        idle(400)
        repeat(6) { deliver(); idle(120) }
        assertFalse(SessionController.snapshot.routineRunning)
        assertTrue(shadowOf(service).gesturesDispatched.isEmpty())
    }

    @Test
    fun aWaitThenTapFlowDispatchesExactlyOneTapFromRealFrames() {
        val service = connectedWithCapture()
        SessionController.startRoutine(application, program(steps = listOf(waitStep(), tapStep())))
        assertTrue(SessionController.snapshot.routineRunning)

        // Three stable, distinct frames satisfy the wait; the tap then needs three more.
        repeat(8) {
            idle(120)
            deliver()
        }
        val shadow = shadowOf(service)
        assertEquals("Exactly one touch may be dispatched", 1, shadow.gesturesDispatched.size)
        assertEquals(1, shadow.gesturesDispatched.single().description().strokeCount)

        val dispatch = shadow.gesturesDispatched.single()
        dispatch.callback().onCompleted(dispatch.description())
        assertEquals(1, SessionController.snapshot.taps)

        // The same image still visible after a tap must not be tapped again.
        repeat(6) {
            idle(120)
            deliver()
        }
        assertEquals(1, shadow.gesturesDispatched.size)
        assertTrue(SessionController.snapshot.routineRunning)
        assertTrue(SessionController.snapshot.status.contains("disappear"))
        assertNotNull(SessionController.latestFrame)
    }

    @Test
    fun aFlowFinishesOnceTheTappedImageDisappears() {
        val service = connectedWithCapture()
        SessionController.startRoutine(application, program(steps = listOf(tapStep())))
        repeat(8) {
            idle(120)
            deliver()
        }
        val shadow = shadowOf(service)
        assertEquals(1, shadow.gesturesDispatched.size)
        val dispatch = shadow.gesturesDispatched.single()
        dispatch.callback().onCompleted(dispatch.description())
        assertEquals(1, SessionController.snapshot.taps)

        val blank = ByteArray(96 * 64) { 128.toByte() }
        repeat(6) {
            idle(120)
            deliver(gray = GrayFrame(96, 64, blank, android.os.SystemClock.elapsedRealtime()))
        }
        assertFalse("The flow should finish once the tapped image is gone", SessionController.snapshot.routineRunning)
        assertTrue(SessionController.snapshot.status.contains("Finished"))
        assertEquals(1, shadow.gesturesDispatched.size)
    }
}
