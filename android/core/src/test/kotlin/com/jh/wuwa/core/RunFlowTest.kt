package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunFlowTest {
    private val layout = ControlLayout(
        96, 64,
        mapOf(
            GameControl.ATTACK to NormalizedPoint(0.9f, 0.9f),
            GameControl.SKILL to NormalizedPoint(0.1f, 0.9f),
        ),
    )
    private val attackPoint = NormalizedPoint(0.9f, 0.9f)
    private val skillPoint = NormalizedPoint(0.1f, 0.9f)
    private val image = TemplateMatcher.capture(patternedFrame(0), testRegion)

    private fun perform(label: String, rotation: String) = FlowStep(StepKind.PERFORM, label, rotation = rotation)

    private fun runChild(
        flowId: String,
        label: String = "Run $flowId",
        onTimeout: OnTimeout = OnTimeout.STOP,
        skipSteps: Int = 0,
    ) = FlowStep(StepKind.RUN_FLOW, label, flowId = flowId, onTimeout = onTimeout, skipSteps = skipSteps)

    private fun waitForClaim(timeoutMs: Long = 1_000) = FlowStep(
        StepKind.WAIT_TEXT, "Wait for claim", text = "Claim", timeoutMs = timeoutMs,
    )

    private fun flowOf(
        id: String,
        vararg steps: FlowStep,
        loops: Int = 1,
        pkg: String = "com.jh.wuwa.mobile",
    ) = Flow(id, "Flow $id", pkg, steps.toList(), loops)

    private fun program(root: Flow, vararg library: Flow) = FlowProgram(root, layout, library.toList())

    /** Feeds a fresh frame every 100 ms and acknowledges each gesture 10 ms after it is issued. */
    private fun FlowRunner.drive(
        from: Long,
        to: Long,
        text: (Long) -> ScreenText? = { null },
    ): List<RoutineDecision> {
        val decisions = mutableListOf<RoutineDecision>()
        var now = from
        while (now <= to && !finished) {
            val decision = update(patternedFrame(now), now, true, true, Senses(text = text(now)))
            decisions += decision
            if (decision is RoutineDecision.Perform) acknowledgeTap(true, now + 10)
            now += 100
        }
        return decisions
    }

    private fun performedPoints(decisions: List<RoutineDecision>): List<NormalizedPoint> =
        decisions.filterIsInstance<RoutineDecision.Perform>().map { it.plan.strokes.first().points.first() }

    private fun silentText(now: Long) = ScreenText(emptyList(), now)

    // Running a child flow

    @Test
    fun whenTheChildCompletesTheParentContinues() {
        val child = flowOf("child", perform("Child attack", "attack"))
        val root = flowOf("root", runChild("child"), perform("Parent skill", "skill"))
        val r = FlowRunner(program(root, child), 0)
        val decisions = r.drive(100, 3_000)
        assertEquals(listOf(attackPoint, skillPoint), performedPoints(decisions))
        assertTrue(r.finished)
        assertEquals(FlowOutcome.COMPLETED, r.outcome)
        assertEquals(2, r.completedTaps)
    }

    @Test
    fun aChildStoppedByAConditionWithSkipContinuesAfterSkippingItsSteps() {
        val child = flowOf("child", waitForClaim())
        val root = flowOf(
            "root",
            runChild("child", onTimeout = OnTimeout.SKIP, skipSteps = 1),
            perform("Skipped", "attack"),
            perform("Kept", "skill"),
        )
        val r = FlowRunner(program(root, child), 0)
        val decisions = r.drive(100, 3_000, ::silentText)
        assertEquals(listOf(skillPoint), performedPoints(decisions))
        assertEquals(FlowOutcome.COMPLETED, r.outcome)
        assertTrue(r.message, r.message.startsWith("Finished 1 loop · Run child: Stopped at step 1"))
    }

    @Test
    fun aChildStoppedByAConditionWithStopEndsTheParentWithThatReason() {
        val child = flowOf("child", waitForClaim())
        val root = flowOf("root", runChild("child"), perform("Never", "attack"))
        val r = FlowRunner(program(root, child), 0)
        val decisions = r.drive(100, 3_000, ::silentText)
        assertTrue(r.finished)
        assertEquals(FlowOutcome.CONDITION, r.outcome)
        assertTrue(r.message, r.message.startsWith("Run child: Stopped at step 1 (Wait for claim)"))
        assertTrue(performedPoints(decisions).isEmpty())
    }

    @Test
    fun aChildGestureFailureEndsEverythingWhateverOnTimeoutSays() {
        for (onTimeout in OnTimeout.entries) {
            val child = flowOf("child", perform("Child attack", "attack"))
            val root = flowOf("root", runChild("child", onTimeout = onTimeout, skipSteps = 1), perform("Never", "skill"))
            val r = FlowRunner(program(root, child), 0)
            assertTrue("$onTimeout", r.update(patternedFrame(100), 100, true, true, Senses.NONE) is RoutineDecision.Perform)
            r.acknowledgeTap(false, 110)
            val end = r.update(patternedFrame(120), 120, true, true, Senses.NONE)
            assertTrue("$onTimeout", end is RoutineDecision.Finished)
            assertTrue(r.finished)
            assertEquals("$onTimeout", FlowOutcome.FAILED, r.outcome)
            assertEquals("Run child: Gesture was cancelled or rejected", r.message)
            assertEquals(0, r.completedTaps)
        }
    }

    @Test
    fun focusLossEndsEverythingWhateverOnTimeoutSays() {
        val child = flowOf("child", perform("Child attack", "attack"))
        val root = flowOf("root", runChild("child", onTimeout = OnTimeout.SKIP, skipSteps = 1), perform("Never", "skill"))
        val r = FlowRunner(program(root, child), 0)
        assertTrue(r.update(patternedFrame(100), 100, true, true, Senses.NONE) is RoutineDecision.Perform)
        val decision = r.update(patternedFrame(200), 200, targetActive = false, captureActive = true, Senses.NONE)
        assertEquals(RoutineDecision.Finished("Target app is no longer active"), decision)
        assertEquals(FlowOutcome.FAILED, r.outcome)
    }

    @Test
    fun cancelEndsEverythingWhateverOnTimeoutSays() {
        val child = flowOf("child", perform("Child attack", "attack"))
        val root = flowOf("root", runChild("child", onTimeout = OnTimeout.SKIP, skipSteps = 1), perform("Never", "skill"))
        val r = FlowRunner(program(root, child), 0)
        assertTrue(r.update(patternedFrame(100), 100, true, true, Senses.NONE) is RoutineDecision.Perform)
        r.cancel("Screen locked")
        assertTrue(r.finished)
        assertEquals(FlowOutcome.FAILED, r.outcome)
        assertEquals(
            RoutineDecision.Finished("Screen locked"),
            r.update(patternedFrame(200), 200, true, true, Senses.NONE),
        )
        assertEquals("Screen locked", r.message)
        assertEquals(0, r.completedTaps)
    }

    @Test
    fun tapsFromTheParentAndTheChildAreSummed() {
        val child = flowOf("child", perform("Child", "attack, skill"))
        val root = flowOf("root", perform("Own", "attack"), runChild("child"))
        val r = FlowRunner(program(root, child), 0)

        assertTrue(r.update(patternedFrame(100), 100, true, true, Senses.NONE) is RoutineDecision.Perform)
        r.acknowledgeTap(true, 110)
        assertEquals(1, r.completedTaps)

        val decisions = r.drive(200, 3_000)
        assertEquals(listOf(attackPoint, skillPoint), performedPoints(decisions))
        assertEquals(3, r.completedTaps)
    }

    @Test
    fun aParentLoopRerunsTheChildFromItsStart() {
        val child = flowOf("child", perform("Child attack", "attack"), perform("Child skill", "skill"))
        val root = flowOf("root", runChild("child"), perform("Parent wait", "wait 50"), loops = 3)
        val r = FlowRunner(program(root, child), 0)
        val decisions = r.drive(100, 10_000)
        assertEquals(listOf(attackPoint, skillPoint, attackPoint, skillPoint, attackPoint, skillPoint), performedPoints(decisions))
        assertEquals(3, r.completedLoops)
        assertEquals(6, r.completedTaps)
        assertEquals("Finished 3 loops", r.message)
    }

    @Test
    fun threeLevelsOfNestingRunInOrder() {
        val leaf = flowOf("leaf", perform("Leaf attack", "attack"))
        val mid = flowOf("mid", runChild("leaf"), perform("Mid skill", "skill"))
        val root = flowOf("root", runChild("mid"))
        assertTrue(root.problems(layout, listOf(mid, leaf)).isEmpty())
        val r = FlowRunner(program(root, mid, leaf), 0)
        val decisions = r.drive(100, 3_000)
        assertEquals(listOf(attackPoint, skillPoint), performedPoints(decisions))
        assertEquals(FlowOutcome.COMPLETED, r.outcome)
        assertEquals(2, r.completedTaps)
    }

    // problems() across child flows

    @Test
    fun aMissingChildFlowIsReported() {
        val root = flowOf("root", runChild("gone", label = "Run gone"))
        assertEquals(listOf("Step 1 (Run gone): choose which flow to run"), root.problems(layout))
    }

    @Test
    fun aFlowThatRunsItselfIsReported() {
        val root = flowOf("root", runChild("root", label = "Run self"))
        assertEquals(listOf("Step 1 (Run self): a flow cannot run itself"), root.problems(layout, listOf(root)))
    }

    @Test
    fun aCycleIsReportedInsideTheChildWithItsPath() {
        val a = flowOf("a", runChild("b", label = "Go to B"))
        val b = flowOf("b", runChild("a", label = "Go to A"))
        assertEquals(
            listOf("Step 1 (Go to B) → Step 1 (Go to A): a flow cannot run itself"),
            a.problems(layout, listOf(a, b)),
        )
    }

    private fun chain(depth: Int): List<Flow> = (0 until depth).map { index ->
        val step = if (index + 1 < depth) runChild("f${index + 1}", label = "Run f${index + 1}")
        else perform("Leaf", "attack")
        flowOf("f$index", step)
    }

    @Test
    fun fourLevelsOfNestingAreAllowed() {
        val flows = chain(4)
        assertTrue(flows.first().problems(layout, flows.drop(1)).isEmpty())
    }

    @Test
    fun aFifthLevelOfNestingIsReportedWithItsPath() {
        val flows = chain(5)
        assertEquals(
            listOf(
                "Step 1 (Run f1) → Step 1 (Run f2) → Step 1 (Run f3) → Step 1 (Run f4): flows are nested too deeply",
            ),
            flows.first().problems(layout, flows.drop(1)),
        )
    }

    @Test
    fun aChildFromAnotherGameIsReported() {
        val child = flowOf("child", perform("Child attack", "attack"), pkg = "com.other.game")
        val root = flowOf("root", runChild("child"))
        assertEquals(
            listOf("Step 1 (Run child): that flow belongs to another game"),
            root.problems(layout, listOf(child)),
        )
    }

    @Test
    fun aProblemInsideAChildIsNamedWithItsPath() {
        val child = flowOf("child", FlowStep(StepKind.TAP_IMAGE, "Tap button"))
        val root = flowOf("root", runChild("child", label = "Start child"))
        assertEquals(
            listOf("Step 1 (Start child) → Step 1 (Tap button): choose its image"),
            root.problems(layout, listOf(child)),
        )
    }

    @Test
    fun childFlowsWithDifferentCaptureSizesAreReportedAsMixed() {
        val image192 = TemplateMatcher.capture(patternedFrame(0, width = 192, height = 128), testRegion)
        val root = flowOf("root", FlowStep(StepKind.TAP_IMAGE, "Own tap", image = image), runChild("child"))
        val child = flowOf("child", FlowStep(StepKind.TAP_IMAGE, "Child tap", image = image192))
        assertEquals(
            listOf("Images and controls come from different screen sizes; capture them again"),
            root.problems(layout, listOf(child)),
        )
    }

    @Test
    fun childFlowsWithTheSameCaptureSizeAreAccepted() {
        val a = flowOf("a", FlowStep(StepKind.TAP_IMAGE, "Tap a", image = image))
        val b = flowOf("b", FlowStep(StepKind.TAP_IMAGE, "Tap b", image = image))
        val root = flowOf("root", runChild("a"), runChild("b"))
        assertTrue(root.problems(layout, listOf(a, b)).isEmpty())
        assertEquals(96, FlowProgram(root, layout, listOf(a, b)).frameWidth)
    }

    // Text-only flows

    @Test
    fun aTextOnlyFlowHasNoFrameSizeAndRunsAtAnySize() {
        val root = flowOf("text", waitForClaim(timeoutMs = 5_000), perform("Tail", "wait 50"))
        val program = FlowProgram(root, null)
        assertEquals(0, program.frameWidth)
        assertEquals(0, program.frameHeight)

        val r = FlowRunner(program, 0)
        val sizes = listOf(96 to 64, 192 to 108, 1280 to 720, 96 to 64)
        var now = 100L
        var index = 0
        while (!r.finished && now < 5_000) {
            val (width, height) = sizes[index++ % sizes.size]
            val text = if (now <= 200) ScreenText(listOf(TextItem("Claim", 0.95, NormalizedRect(0.4f, 0.4f, 0.6f, 0.5f))), now) else null
            r.update(patternedFrame(now, width = width, height = height), now, true, true, Senses(text = text))
            now += 100
        }
        assertTrue(r.message, r.finished)
        assertEquals(FlowOutcome.COMPLETED, r.outcome)
        assertFalse(r.message, r.message.contains("Capture dimensions"))
    }
}
