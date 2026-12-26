package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FlowRunnerTest {
    private val image = TemplateMatcher.capture(patternedFrame(0), testRegion)
    private val layout = ControlLayout(
        96, 64,
        mapOf(
            GameControl.STICK_CENTER to NormalizedPoint(0.5f, 0.5f),
            GameControl.STICK_EDGE to NormalizedPoint(0.5f, 0.2f),
            GameControl.ATTACK to NormalizedPoint(0.9f, 0.9f),
            GameControl.SKILL to NormalizedPoint(0.1f, 0.9f),
        ),
    )

    private fun tap(
        waitUntilGone: Boolean = true,
        timeoutMs: Long = 30_000,
        onTimeout: OnTimeout = OnTimeout.STOP,
    ) = FlowStep(
        StepKind.TAP_IMAGE, "Confirm", image = image,
        timeoutMs = timeoutMs, onTimeout = onTimeout, waitUntilGone = waitUntilGone,
    )

    private fun pause(ms: Long = 500) = FlowStep(StepKind.PAUSE, "Pause", timeoutMs = ms)
    private fun perform(rotation: String) = FlowStep(StepKind.PERFORM, "Attack", rotation = rotation)

    private fun flow(vararg steps: FlowStep, loops: Int = 1, maxDurationMs: Long = 3_600_000L) = FlowProgram(
        Flow("flow-1", "Test flow", "com.jh.wuwa.mobile", steps.toList(), loops, maxDurationMs),
        layout,
    )

    private fun runner(vararg steps: FlowStep, loops: Int = 1, maxDurationMs: Long = 3_600_000L) =
        FlowRunner(flow(*steps, loops = loops, maxDurationMs = maxDurationMs), 0)

    private fun FlowRunner.at(nowMs: Long, frame: GrayFrame? = null): RoutineDecision =
        update(frame, nowMs, targetActive = true, captureActive = true)

    private fun frame(t: Long) = patternedFrame(t)
    private fun blank(t: Long) = absentFrame(t)

    private fun RoutineDecision.touchPoints(): List<NormalizedPoint> =
        (this as RoutineDecision.Perform).plan.strokes.flatMap { it.points }

    /** Feeds frames every [step] ms, acknowledging each gesture 10 ms after it is issued. */
    private fun FlowRunner.drive(
        from: Long,
        to: Long,
        step: Long = 100,
        frameAt: (Long) -> GrayFrame? = { blank(it) },
    ): List<RoutineDecision> {
        val decisions = mutableListOf<RoutineDecision>()
        var now = from
        while (now <= to && !finished) {
            val decision = at(now, frameAt(now))
            decisions += decision
            if (decision is RoutineDecision.Perform || decision is RoutineDecision.Tap) acknowledgeTap(true, now + 10)
            now += step
        }
        return decisions
    }

    private fun confirmThreeFrames(r: FlowRunner, start: Long = 100): RoutineDecision {
        assertEquals(RoutineDecision.Wait, r.at(start, frame(start)))
        assertEquals(RoutineDecision.Wait, r.at(start + 100, frame(start + 100)))
        return r.at(start + 200, frame(start + 200))
    }

    @Test
    fun threeDistinctFreshFramesAreNeededBeforeTapping() {
        val r = runner(tap())
        assertEquals(RoutineDecision.Wait, r.at(100, frame(100)))
        assertEquals(RoutineDecision.Wait, r.at(200, frame(200)))
        val decision = r.at(300, frame(300))
        assertTrue(decision is RoutineDecision.Tap)
        assertEquals(image.region.center, (decision as RoutineDecision.Tap).point)
        assertEquals(0, r.completedTaps)
    }

    @Test
    fun repollingOneFrameNeverCountsAsEvidence() {
        val r = runner(tap())
        assertEquals(RoutineDecision.Wait, r.at(100, frame(100)))
        for (now in 150L..190L step 10) assertEquals(RoutineDecision.Wait, r.at(now, frame(100)))
        assertEquals(RoutineDecision.Wait, r.at(200, frame(200)))
        assertEquals(RoutineDecision.Wait, r.at(250, frame(200)))
        assertTrue(r.at(300, frame(300)) is RoutineDecision.Tap)
    }

    @Test
    fun tapWaitsForDisappearanceAndNeverTapsTwiceEvenWhileTheImageStaysForMinutes() {
        val r = runner(tap(timeoutMs = 600_000))
        assertTrue(confirmThreeFrames(r) is RoutineDecision.Tap)
        r.acknowledgeTap(true, 400)
        assertEquals(1, r.completedTaps)

        for (now in 500L..300_000L step 100) {
            assertEquals("at $now", RoutineDecision.Wait, r.at(now, frame(now)))
        }
        assertFalse(r.finished)
        assertEquals(1, r.completedTaps)

        // The limit counts from the tap at 400 ms, not from the start of the step.
        assertEquals(RoutineDecision.Wait, r.at(600_399, frame(600_399)))
        val stop = r.at(600_400, frame(600_400))
        assertTrue(stop is RoutineDecision.Finished)
        assertTrue(r.message, r.message.contains("Stopped at step 1 (Confirm)"))
        assertEquals(1, r.completedTaps)
    }

    @Test
    fun aButtonFoundJustBeforeTheLimitStillGetsTimeToDisappear() {
        val r = runner(tap(timeoutMs = 3_000), pause())
        assertTrue(confirmThreeFrames(r, start = 2_700) is RoutineDecision.Tap)
        r.acknowledgeTap(true, 2_980)
        assertEquals(RoutineDecision.Wait, r.at(3_900, blank(3_900)))
        assertEquals(RoutineDecision.Wait, r.at(4_000, blank(4_000)))
        assertFalse(r.message, r.finished)
        assertEquals(1, r.stepIndex)
    }

    @Test
    fun disappearanceCountsOnlyFramesCapturedAfterTheAcknowledgement() {
        val r = runner(tap())
        assertTrue(confirmThreeFrames(r) is RoutineDecision.Tap)
        r.acknowledgeTap(true, 400)

        // Frames captured before or at the acknowledgement show the image gone but are not evidence.
        assertEquals(RoutineDecision.Wait, r.at(410, blank(390)))
        assertEquals(RoutineDecision.Wait, r.at(420, blank(395)))
        assertEquals(RoutineDecision.Wait, r.at(430, blank(400)))
        assertEquals(RoutineDecision.Wait, r.at(440, blank(410)))
        assertFalse(r.finished)
        assertTrue(r.at(450, blank(420)) is RoutineDecision.Finished)
        assertEquals(1, r.completedTaps)
    }

    @Test
    fun waitUntilGoneOffAdvancesStraightAfterTheAcknowledgedTap() {
        val r = FlowRunner(flow(tap(waitUntilGone = false), pause(1000)), 0)
        assertTrue(confirmThreeFrames(r) is RoutineDecision.Tap)
        r.acknowledgeTap(true, 400)
        assertEquals(1, r.stepIndex)
        assertEquals(1, r.completedTaps)
        assertEquals(RoutineDecision.Wait, r.at(1399, null))
        assertTrue(r.at(1400, null) is RoutineDecision.Finished)
    }

    @Test
    fun framesCapturedBeforeAStepStartsAreNotEvidence() {
        val r = FlowRunner(flow(pause(1000), tap()), 0)
        assertEquals(RoutineDecision.Wait, r.at(1000, null))
        assertEquals(1, r.stepIndex)
        // Matching frames from before the tap step started must not count toward its three frames.
        assertEquals(RoutineDecision.Wait, r.at(1010, frame(990)))
        assertEquals(RoutineDecision.Wait, r.at(1020, frame(995)))
        assertEquals(RoutineDecision.Wait, r.at(1030, frame(999)))
        assertEquals(RoutineDecision.Wait, r.at(1100, frame(1100)))
        assertEquals(RoutineDecision.Wait, r.at(1200, frame(1200)))
        assertTrue(r.at(1300, frame(1300)) is RoutineDecision.Tap)
    }

    @Test
    fun timeoutWithStopFinishesNamingTheStep() {
        val r = runner(tap(timeoutMs = 1000))
        for (now in 100L..900L step 100) assertEquals(RoutineDecision.Wait, r.at(now, blank(now)))
        val decision = r.at(1000, blank(1000))
        assertTrue(decision is RoutineDecision.Finished)
        assertTrue(r.finished)
        assertTrue(r.message, r.message.startsWith("Stopped at step 1 (Confirm)"))
        assertTrue(r.message, r.message.contains("time limit reached after 0 loops"))
    }

    @Test
    fun timeoutWithSkipAdvancesToTheNextStep() {
        val r = runner(tap(timeoutMs = 1000, onTimeout = OnTimeout.SKIP), pause(500))
        for (now in 100L..900L step 100) r.at(now, blank(now))
        assertEquals(RoutineDecision.Wait, r.at(1000, blank(1000)))
        assertEquals(1, r.stepIndex)
        assertFalse(r.finished)
        assertTrue(r.at(1500, null) is RoutineDecision.Finished)
    }

    @Test
    fun waitImageAdvancesOnAStableMatchWithoutTapping() {
        val r = runner(FlowStep(StepKind.WAIT_IMAGE, "Menu", image = image))
        assertEquals(RoutineDecision.Wait, r.at(100, blank(100)))
        assertEquals(RoutineDecision.Wait, r.at(200, blank(200)))
        assertEquals(RoutineDecision.Wait, r.at(300, blank(300)))
        assertEquals(RoutineDecision.Wait, r.at(400, frame(400)))
        assertEquals(RoutineDecision.Wait, r.at(500, frame(500)))
        assertTrue(r.at(600, frame(600)) is RoutineDecision.Finished)
        assertEquals("Finished 1 loop", r.message)
        assertEquals(0, r.completedTaps)
    }

    @Test
    fun repeatUntilImageCyclesItsBeatsHonoursWaitsStopsFiringAndAdvances() {
        val r = runner(
            FlowStep(StepKind.REPEAT_UNTIL_IMAGE, "Fight", image = image, rotation = "attack, wait 300, skill"),
            pause(500),
        )
        assertEquals(listOf(layout.point(GameControl.ATTACK)), r.at(100, blank(100)).touchPoints())
        r.acknowledgeTap(true, 120)
        assertEquals(RoutineDecision.Wait, r.at(200, blank(200)))
        assertEquals(RoutineDecision.Wait, r.at(300, blank(300)))
        assertEquals(RoutineDecision.Wait, r.at(499, blank(499)))
        assertEquals(listOf(layout.point(GameControl.SKILL)), r.at(500, blank(500)).touchPoints())
        r.acknowledgeTap(true, 520)
        assertEquals(listOf(layout.point(GameControl.ATTACK)), r.at(600, blank(600)).touchPoints())
        r.acknowledgeTap(true, 620)
        assertEquals(3, r.completedTaps)

        // The end image starts matching: no further gesture may be dispatched while it is confirmed.
        assertEquals(RoutineDecision.Wait, r.at(700, frame(700)))
        assertEquals(RoutineDecision.Wait, r.at(800, frame(800)))
        assertEquals(RoutineDecision.Wait, r.at(900, frame(900)))
        assertEquals(1, r.stepIndex)
        assertFalse(r.finished)
        assertEquals(RoutineDecision.Wait, r.at(1399, blank(1399)))
        assertTrue(r.at(1400, blank(1400)) is RoutineDecision.Finished)
        assertEquals(3, r.completedTaps)
    }

    @Test
    fun repeatUntilImageNeverDispatchesWhileTheEndImageIsConfirmed() {
        val r = runner(FlowStep(StepKind.REPEAT_UNTIL_IMAGE, "Fight", image = image, rotation = "attack"))
        assertTrue(r.at(100, blank(100)) is RoutineDecision.Perform)
        r.acknowledgeTap(true, 120)
        assertEquals(RoutineDecision.Wait, r.at(200, frame(200)))
        assertEquals(RoutineDecision.Wait, r.at(300, frame(300)))
        assertTrue(r.at(400, frame(400)) is RoutineDecision.Finished)
        assertEquals(1, r.completedTaps)
    }

    @Test
    fun performRunsEachBeatExactlyOnceIncludingTheTrailingWait() {
        val r = runner(perform("attack, wait 300"))
        val decisions = r.drive(100, 1000, step = 20)
        assertEquals(1, decisions.count { it is RoutineDecision.Perform })
        assertEquals(listOf(layout.point(GameControl.ATTACK)), decisions.single { it is RoutineDecision.Perform }.touchPoints())
        assertEquals(1, r.completedTaps)
        assertTrue(r.finished)
        assertEquals("Finished 1 loop", r.message)
    }

    @Test
    fun trailingWaitDelaysTheFinishUntilItHasElapsed() {
        val r = runner(perform("attack, wait 300"))
        assertTrue(r.at(100, blank(100)) is RoutineDecision.Perform)
        r.acknowledgeTap(true, 120)
        assertEquals(RoutineDecision.Wait, r.at(200, blank(200)))
        assertEquals(RoutineDecision.Wait, r.at(499, blank(499)))
        assertFalse(r.finished)
        assertTrue(r.at(500, blank(500)) is RoutineDecision.Finished)
    }

    /** A flow of only pauses is rejected by problems(), so each pause test ends with a no-op wait. */
    private val noOpTail = perform("wait 50")

    @Test
    fun pauseHoldsForItsDurationThenAdvances() {
        val r = runner(pause(1000), pause(500), noOpTail)
        assertEquals(RoutineDecision.Wait, r.at(999, null))
        assertEquals(0, r.stepIndex)
        assertEquals(RoutineDecision.Wait, r.at(1000, null))
        assertEquals(1, r.stepIndex)
        assertEquals(RoutineDecision.Wait, r.at(1499, null))
        assertEquals(1, r.stepIndex)
        assertEquals(RoutineDecision.Wait, r.at(1500, blank(1500)))
        assertEquals(2, r.stepIndex)
        assertEquals(RoutineDecision.Wait, r.at(1501, blank(1501)))
        assertEquals(RoutineDecision.Wait, r.at(1550, blank(1550)))
        assertFalse(r.finished)
        assertTrue(r.at(1551, blank(1551)) is RoutineDecision.Finished)
    }

    @Test
    fun loopsCountAndTheFinalMessageReportThem() {
        val r = runner(perform("attack"), loops = 3)
        val decisions = r.drive(0, 2000, step = 100)
        assertEquals(3, decisions.count { it is RoutineDecision.Perform })
        assertTrue(r.finished)
        assertEquals(3, r.completedLoops)
        assertEquals(3, r.completedTaps)
        assertEquals("Finished 3 loops", r.message)
    }

    @Test
    fun singleLoopUsesTheSingularMessage() {
        val r = runner(pause(250), noOpTail)
        r.drive(0, 1000, step = 50)
        assertTrue(r.finished)
        assertEquals("Finished 1 loop", r.message)
    }

    @Test
    fun totalTimeLimitFinishesEvenMidRotation() {
        val r = runner(pause(500), pause(500), noOpTail, loops = 10, maxDurationMs = 1000)
        r.drive(0, 900, step = 100)
        assertFalse(r.finished)
        assertTrue(r.at(1000, null) is RoutineDecision.Finished)
        assertEquals("Flow reached its time limit", r.message)
    }

    @Test
    fun staleFutureAndNullFramesGiveNoGesture() {
        val r = runner(perform("attack"))
        assertEquals(RoutineDecision.Wait, r.at(100, null))
        assertEquals(RoutineDecision.Wait, r.at(600, blank(700)))
        assertEquals(RoutineDecision.Wait, r.at(1800, blank(500)))
        assertTrue(r.at(1900, blank(1900)) is RoutineDecision.Perform)
    }

    @Test
    fun staleFramesBreakTheStableStreak() {
        val r = runner(tap())
        assertEquals(RoutineDecision.Wait, r.at(100, frame(100)))
        assertEquals(RoutineDecision.Wait, r.at(200, frame(200)))
        assertEquals(RoutineDecision.Wait, r.at(1400, null))
        assertEquals(RoutineDecision.Wait, r.at(1500, frame(1500)))
        assertEquals(RoutineDecision.Wait, r.at(1600, frame(1600)))
        assertTrue(r.at(1700, frame(1700)) is RoutineDecision.Tap)
    }

    @Test
    fun focusLossFinishes() {
        val r = runner(perform("attack"))
        val decision = r.update(blank(100), 100, targetActive = false, captureActive = true)
        assertTrue(decision is RoutineDecision.Finished)
        assertEquals("Target app is no longer active", r.message)
    }

    @Test
    fun captureLossFinishes() {
        val r = runner(perform("attack"))
        val decision = r.update(null, 100, targetActive = true, captureActive = false)
        assertTrue(decision is RoutineDecision.Finished)
        assertEquals("Screen capture ended", r.message)
    }

    @Test
    fun dimensionChangeFinishes() {
        val r = runner(perform("attack"))
        assertTrue(r.at(100, patternedFrame(100, width = 192)) is RoutineDecision.Finished)
        assertTrue(r.message, r.message.contains("Capture dimensions changed"))
    }

    @Test
    fun failedAcknowledgementFinishesWithoutCountingTheTap() {
        val r = runner(perform("attack, skill"))
        assertTrue(r.at(100, blank(100)) is RoutineDecision.Perform)
        r.acknowledgeTap(false, 120)
        assertTrue(r.finished)
        assertEquals(0, r.completedTaps)
        assertEquals("Gesture was cancelled or rejected", r.message)
    }

    @Test
    fun lateAcknowledgementFinishesWithoutCountingTheTap() {
        val r = runner(perform("attack"))
        assertTrue(r.at(100, blank(100)) is RoutineDecision.Perform)
        r.acknowledgeTap(true, 2100)
        assertTrue(r.finished)
        assertEquals(0, r.completedTaps)
        assertEquals("Gesture completion arrived outside its deadline", r.message)
    }

    @Test
    fun missingAcknowledgementFinishesAfterTheDeadline() {
        val r = runner(perform("attack"))
        assertTrue(r.at(100, blank(100)) is RoutineDecision.Perform)
        assertEquals(RoutineDecision.Wait, r.at(2099, blank(2099)))
        assertTrue(r.at(2100, blank(2100)) is RoutineDecision.Finished)
        assertEquals("Gesture did not complete; stopped", r.message)
        assertEquals(0, r.completedTaps)
    }

    @Test
    fun neverTwoOutstandingGestures() {
        val r = runner(perform("attack, skill"))
        assertTrue(r.at(100, blank(100)) is RoutineDecision.Perform)
        for (now in 200L..1500L step 100) assertEquals("at $now", RoutineDecision.Wait, r.at(now, blank(now)))
        r.acknowledgeTap(true, 1600)
        assertTrue(r.at(1700, blank(1700)) is RoutineDecision.Perform)
    }

    @Test
    fun cancelIsSticky() {
        val r = runner(perform("attack"))
        assertTrue(r.at(100, blank(100)) is RoutineDecision.Perform)
        r.cancel("Screen locked")
        assertTrue(r.finished)
        r.acknowledgeTap(true, 150)
        r.cancel("Later callback")
        assertEquals("Screen locked", r.message)
        assertEquals(0, r.completedTaps)
        assertTrue(r.at(200, blank(200)) is RoutineDecision.Finished)
        assertEquals("Screen locked", r.message)
    }

    @Test
    fun cancelWithoutAReasonUsesADefaultMessage() {
        val r = runner(perform("attack"))
        r.cancel("  ")
        assertEquals("Stopped by user", r.message)
    }

    @Test
    fun nothingHappensAfterFinish() {
        val r = runner(perform("attack, skill"))
        assertTrue(r.at(100, blank(100)) is RoutineDecision.Perform)
        r.cancel("Stopped")
        val stepBefore = r.stepIndex
        assertEquals(RoutineDecision.Finished("Stopped"), r.at(200, blank(200)))
        assertEquals(RoutineDecision.Finished("Stopped"), r.at(300, frame(300)))
        r.acknowledgeTap(true, 350)
        assertEquals(0, r.completedTaps)
        assertEquals(stepBefore, r.stepIndex)
        assertEquals("Stopped", r.message)
    }

    @Test
    fun nothingHappensAfterANormalFinish() {
        val r = runner(pause(250), noOpTail)
        r.drive(0, 1000, step = 50)
        assertTrue(r.finished)
        assertTrue(r.at(1100, frame(1100)) is RoutineDecision.Finished)
        r.acknowledgeTap(true, 1150)
        assertEquals(1, r.completedLoops)
        assertEquals(0, r.completedTaps)
        assertEquals("Finished 1 loop", r.message)
    }

    @Test
    fun clockRegressionFinishesAndNegativeStartIsRejected() {
        val regressed = FlowRunner(flow(pause(250), noOpTail), 1000)
        assertTrue(regressed.at(500, null) is RoutineDecision.Finished)
        assertEquals("Monotonic clock changed; start a new session", regressed.message)

        try {
            FlowRunner(flow(pause()), -1)
            fail("Expected a negative start time to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
