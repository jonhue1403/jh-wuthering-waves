package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowTest {
    private val image = TemplateMatcher.capture(patternedFrame(0), testRegion)
    private val wideImage = TemplateMatcher.capture(patternedFrame(0, width = 192), testRegion)
    private val layout = ControlLayout(
        96, 64,
        mapOf(
            GameControl.STICK_CENTER to NormalizedPoint(0.2f, 0.7f),
            GameControl.STICK_EDGE to NormalizedPoint(0.2f, 0.5f),
            GameControl.ATTACK to NormalizedPoint(0.9f, 0.9f),
            GameControl.SKILL to NormalizedPoint(0.1f, 0.9f),
        ),
    )

    private fun flow(vararg steps: FlowStep, loops: Int = 1, maxDurationMs: Long = 3_600_000L) =
        Flow("flow-1", "Test flow", "com.jh.wuwa.mobile", steps.toList(), loops, maxDurationMs)

    private fun tap(img: VisualTemplate? = image) = FlowStep(StepKind.TAP_IMAGE, "Confirm", image = img)
    private fun perform(rotation: String) = FlowStep(StepKind.PERFORM, "Attack", rotation = rotation)
    private fun pause(ms: Long = 500) = FlowStep(StepKind.PAUSE, "Pause", timeoutMs = ms)

    private fun rejectionOf(block: () -> Unit): String {
        try {
            block()
        } catch (expected: IllegalArgumentException) {
            return expected.message.orEmpty()
        }
        org.junit.Assert.fail("Expected invalid input to be rejected")
        return ""
    }

    @Test
    fun emptyFlowAsksForAStep() {
        assertEquals(listOf("Add at least one step"), flow().problems(null))
        assertEquals(listOf("Add at least one step"), flow().problems(layout))
    }

    @Test
    fun pauseOnlyFlowNeedsAnImageOrControls() {
        assertEquals(
            listOf("Add a step that uses an image or the game controls"),
            flow(pause(), pause()).problems(null),
        )
    }

    @Test
    fun imageStepWithoutItsImageIsReportedByStepNumberAndName() {
        val problems = flow(pause(), tap(img = null)).problems(null)
        assertEquals(
            listOf("Step 2 (Confirm): choose its image"),
            problems,
        )
    }

    @Test
    fun controlStepWithoutPositionsListsEveryMissingControl() {
        val problems = flow(perform("attack, skill")).problems(null)
        assertTrue(problems.toString(), problems.contains("Step 1 (Attack): set the position of Basic attack, Resonance Skill"))
    }

    @Test
    fun controlStepWithoutPositionsIsNotDescribedAsHavingNoControls() {
        val problems = flow(perform("attack, skill")).problems(null)
        assertFalse(problems.toString(), problems.any { it.contains("Add a step that uses an image or the game controls") })
    }

    @Test
    fun controlStepWithPositionsOnlyForSomeControlsNamesTheRest() {
        val partial = ControlLayout(96, 64, mapOf(GameControl.ATTACK to NormalizedPoint(0.5f, 0.5f)))
        val problems = flow(perform("attack, skill")).problems(partial)
        assertEquals(listOf("Step 1 (Attack): set the position of Resonance Skill"), problems)
    }

    @Test
    fun movementNeedsTheJoystickPositionsAndAMeaningfulRadius() {
        val noEdge = ControlLayout(96, 64, mapOf(GameControl.STICK_CENTER to NormalizedPoint(0.2f, 0.7f)))
        val missing = flow(perform("move forward 500")).problems(noEdge)
        assertEquals(listOf("Step 1 (Attack): set the position of Joystick pushed fully up"), missing)

        val coincident = ControlLayout(
            96, 64,
            mapOf(
                GameControl.STICK_CENTER to NormalizedPoint(0.2f, 0.7f),
                GameControl.STICK_EDGE to NormalizedPoint(0.2f, 0.7f),
            ),
        )
        val tooClose = flow(perform("move forward 500")).problems(coincident)
        assertEquals(1, tooClose.size)
        assertTrue(tooClose.single(), tooClose.single().contains("too close together"))
    }

    @Test
    fun invalidRotationTextIsReportedAgainstItsStep() {
        val unknown = flow(perform("stick")).problems(layout)
        assertEquals(1, unknown.size)
        assertTrue(unknown.single(), unknown.single().startsWith("Step 1 (Attack): Unknown control \"stick\""))

        val empty = flow(perform("")).problems(layout)
        assertEquals(listOf("Step 1 (Attack): Write at least one action, for example: attack*4, skill"), empty)
    }

    @Test
    fun completeFlowHasNoProblems() {
        val complete = flow(tap(), perform("attack*3, wait 200, move forward 900"), pause(300))
        assertEquals(emptyList<String>(), complete.problems(layout))
    }

    @Test
    fun controlOnlyFlowNeedsNoImageButNeedsTheLayoutSize() {
        assertEquals(emptyList<String>(), flow(perform("attack")).problems(layout))
        assertTrue(flow(perform("attack")).problems(null).isNotEmpty())
    }

    @Test
    fun imageAndControlsFromDifferentCaptureSizesAreRejected() {
        val mixedWithLayout = flow(tap(wideImage), perform("attack")).problems(layout)
        assertTrue(mixedWithLayout.toString(), mixedWithLayout.any { it.contains("different screen sizes") })

        val mixedImages = flow(tap(), tap(wideImage)).problems(null)
        assertEquals(
            listOf("Images and controls come from different screen sizes; capture them again"),
            mixedImages,
        )
    }

    @Test
    fun imagesMatchingEachOtherAndTheLayoutAreAccepted() {
        assertEquals(emptyList<String>(), flow(tap(), tap()).problems(null))
        assertEquals(emptyList<String>(), flow(tap(), perform("attack")).problems(layout))
    }

    @Test
    fun programRefusesToBindAFlowThatHasProblems() {
        val broken = flow(perform("attack"))
        assertTrue(rejectionOf { FlowProgram(broken, null) }.contains("set the position of Basic attack"))
        val program = FlowProgram(flow(tap(), perform("attack")), layout)
        assertEquals(96, program.frameWidth)
        assertEquals(64, program.frameHeight)
    }

    @Test
    fun flowIdentityAndLimitsAreEnforced() {
        for (id in listOf("", "has space", "bad/id", "a".repeat(65), "dots.in.id")) {
            rejectionOf { Flow(id, "Name", "com.example.app", listOf(pause())) }
        }
        Flow("a".repeat(64), "Name", "com.example.app", listOf(pause()))
        rejectionOf { flow(pause()).copy(name = " ") }
        rejectionOf { flow(pause()).copy(targetPackage = "not a package") }
        rejectionOf { flow(pause()).copy(targetPackage = "com.example;input") }
        rejectionOf { flow(*Array(41) { pause() }) }
        Flow("many", "Name", "com.example.app", List(40) { pause() })
    }

    @Test
    fun loopCountIsBounded() {
        rejectionOf { flow(pause(), loops = 0) }
        rejectionOf { flow(pause(), loops = 501) }
        assertEquals(500, flow(pause(), loops = 500).loops)
    }

    @Test
    fun maximumRunTimeIsBounded() {
        rejectionOf { flow(pause(), maxDurationMs = 999L) }
        rejectionOf { flow(pause(), maxDurationMs = 14_400_001L) }
        assertEquals(14_400_000L, flow(pause(), maxDurationMs = 14_400_000L).maxDurationMs)
        assertEquals(1_000L, flow(pause(), maxDurationMs = 1_000L).maxDurationMs)
    }

    @Test
    fun stepNameTimeoutThresholdAndRotationLimitsAreEnforced() {
        rejectionOf { FlowStep(StepKind.PAUSE, "") }
        rejectionOf { FlowStep(StepKind.PAUSE, "   ") }
        rejectionOf { FlowStep(StepKind.PAUSE, "a".repeat(81)) }
        rejectionOf { FlowStep(StepKind.PAUSE, "line\nbreak") }
        FlowStep(StepKind.PAUSE, "a".repeat(80))

        rejectionOf { pause(249) }
        rejectionOf { pause(600_001) }
        FlowStep(StepKind.PAUSE, "Pause", timeoutMs = 250)
        FlowStep(StepKind.PAUSE, "Pause", timeoutMs = 600_000)

        for (threshold in listOf(0.79, 1.01, Double.NaN, Double.POSITIVE_INFINITY)) {
            rejectionOf { FlowStep(StepKind.TAP_IMAGE, "Tap", image, matchThreshold = threshold) }
        }
        FlowStep(StepKind.TAP_IMAGE, "Tap", image, matchThreshold = 0.80)
        FlowStep(StepKind.TAP_IMAGE, "Tap", image, matchThreshold = 1.0)

        rejectionOf { perform("attack, ".repeat(300)) }
    }
}
