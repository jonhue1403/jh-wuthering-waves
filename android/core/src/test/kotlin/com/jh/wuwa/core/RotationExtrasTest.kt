package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RotationExtrasTest {
    private val attack = NormalizedPoint(0.9f, 0.9f)
    private val skill = NormalizedPoint(0.1f, 0.9f)
    private val points = mapOf(GameControl.ATTACK to attack, GameControl.SKILL to skill)
    private val readySkill = TemplateMatcher.capture(patternedFrame(0), testRegion)
    private val withLook = ControlLayout(96, 64, points, mapOf(GameControl.SKILL to readySkill))
    private val withoutLook = ControlLayout(96, 64, points)
    private val image = TemplateMatcher.capture(patternedFrame(0), testRegion)
    private val tail = FlowStep(StepKind.PERFORM, "Tail", rotation = "wait 50")
    private val anyScreen = ControlLayout(96, 64, emptyMap())

    private fun perform(label: String, rotation: String) = FlowStep(StepKind.PERFORM, label, rotation = rotation)

    private fun flow(vararg steps: FlowStep, id: String = "extras") =
        Flow(id, "Extras", "com.jh.wuwa.mobile", steps.toList())

    private fun runner(layout: ControlLayout?, vararg steps: FlowStep) = FlowRunner(FlowProgram(flow(*steps), layout), 0)

    /** Where the first finger of a gesture lands, or null when the decision is not a gesture. */
    private fun RoutineDecision.touchedAt(): NormalizedPoint? =
        (this as? RoutineDecision.Perform)?.plan?.strokes?.first()?.points?.first()

    private fun FlowRunner.at(now: Long, frame: GrayFrame): RoutineDecision =
        update(frame, now, targetActive = true, captureActive = true, senses = Senses.NONE)

    /** Acknowledges a gesture 10 ms after it was issued, so the next call may continue. */
    private fun FlowRunner.step(now: Long, frame: GrayFrame): RoutineDecision {
        val decision = at(now, frame)
        if (decision is RoutineDecision.Perform) acknowledgeTap(true, now + 10)
        return decision
    }

    private fun rejectionOf(text: String): String {
        try {
            Rotation.parse(text)
        } catch (expected: IllegalArgumentException) {
            return expected.message.orEmpty()
        }
        fail("Expected \"$text\" to be rejected")
        return ""
    }

    private fun planOf(text: String): GesturePlan =
        (Rotation.parse(text).beats(anyScreen).single() as RotationBeat.Touch).plan

    // "skill?" uses the ready look

    @Test
    fun aReadyButtonIsPressedAndAnUnreadyOneIsSkipped() {
        val ready = runner(withLook, perform("Attack", "skill?")).at(100, patternedFrame(100))
        assertEquals(skill, ready.touchedAt())

        val idle = runner(withLook, perform("Attack", "skill?")).at(100, absentFrame(100))
        assertNull(idle.touchedAt())
        assertTrue(idle is RoutineDecision.Finished)
    }

    @Test
    fun anUnreadyButtonDoesNotBlockTheNextPressInTheSameRotation() {
        val r = runner(withLook, perform("Attack", "skill?, attack"))
        assertEquals(attack, r.at(100, absentFrame(100)).touchedAt())
    }

    @Test
    fun aRepeatingRotationKeepsPressingAttackAndNeverSkillWhileSkillIsNotReady() {
        val r = runner(
            withLook,
            FlowStep(StepKind.REPEAT_UNTIL_IMAGE, "Fight", image = image, rotation = "attack, skill?"),
            tail,
        )
        val touches = (100L..1_000L step 100).mapNotNull { now -> r.step(now, absentFrame(now)).touchedAt() }
        assertTrue(touches.size >= 3)
        assertTrue(touches.all { it == attack })
    }

    @Test
    fun aRepeatingRotationWithOnlyAnUnreadyButtonWaitsWithoutBlockingTheEndImage() {
        val r = runner(
            withLook,
            FlowStep(StepKind.REPEAT_UNTIL_IMAGE, "Wait fight", image = image, rotation = "skill?"),
            tail,
        )
        for (now in 100L..1_000L step 100) {
            assertEquals("at $now", RoutineDecision.Wait, r.at(now, absentFrame(now)))
        }
        assertEquals(RoutineDecision.Wait, r.at(1_100, patternedFrame(1_100)))
        assertEquals(RoutineDecision.Wait, r.at(1_200, patternedFrame(1_200)))
        assertEquals(RoutineDecision.Wait, r.at(1_300, patternedFrame(1_300)))
        assertEquals(1, r.stepIndex)
    }

    @Test
    fun aRunControlsOnceStepSkipsAnUnreadyButtonWithoutSpinning() {
        val r = runner(withLook, perform("Skill if ready", "skill?"), perform("Attack", "attack"))
        assertEquals(RoutineDecision.Wait, r.at(100, absentFrame(100)))
        assertEquals(1, r.stepIndex)
        assertEquals(attack, r.at(200, absentFrame(200)).touchedAt())
    }

    @Test
    fun aMissingReadyLookIsReportedInProblems() {
        val problems = flow(perform("Attack", "skill?")).problems(withoutLook)
        assertEquals(
            listOf(
                "Step 1 (Attack): The ready look of \"Resonance Skill\" is unknown. " +
                    "Set the game controls again while it is ready, or remove the ?",
            ),
            problems,
        )
        assertTrue(flow(perform("Attack", "skill?")).problems(withLook).isEmpty())
    }

    // ControlLayout.learn

    private val screenWidth = 720
    private val screenHeight = 324
    private val flatBox = NormalizedRect(0.7f, 0.35f, 0.9f, 0.65f)

    /** Busy checkerboard everywhere except one flat grey area around the skill button. */
    private fun screen(): GrayFrame = GrayFrame(
        screenWidth, screenHeight,
        ByteArray(screenWidth * screenHeight) { index ->
            val x = index % screenWidth
            val y = index / screenWidth
            val inFlat = x.toFloat() / screenWidth in flatBox.left..flatBox.right &&
                y.toFloat() / screenHeight in flatBox.top..flatBox.bottom
            (if (inFlat) 80 else if ((x / 8 + y / 8) % 2 == 0) 40 else 210).toByte()
        },
        0,
    )

    @Test
    fun learnKeepsContrastyButtonsAndLeavesOutFlatOnesAndTheJoystick() {
        val buttons = mapOf(
            GameControl.STICK_CENTER to NormalizedPoint(0.15f, 0.7f),
            GameControl.STICK_EDGE to NormalizedPoint(0.15f, 0.5f),
            GameControl.ATTACK to NormalizedPoint(0.85f, 0.7f),
            GameControl.SKILL to NormalizedPoint(0.8f, 0.5f),
        )
        val learned = ControlLayout.learn(screen(), buttons)
        assertEquals(setOf(GameControl.ATTACK), learned.readyLooks.keys)
        assertEquals(buttons, learned.points)
        assertEquals(screenWidth, learned.frameWidth)
        assertTrue(TemplateMatcher.similarity(screen(), learned.readyLooks.getValue(GameControl.ATTACK)) > 0.99)
    }

    @Test
    fun learnHandlesButtonsAtTheScreenEdges() {
        val corners = mapOf(
            GameControl.JUMP to NormalizedPoint(0f, 0f),
            GameControl.DODGE to NormalizedPoint(1f, 1f),
            GameControl.ATTACK to NormalizedPoint(0f, 0.5f),
        )
        val learned = ControlLayout.learn(screen(), corners)
        assertEquals(setOf(GameControl.JUMP, GameControl.DODGE, GameControl.ATTACK), learned.readyLooks.keys)
    }

    // Look and scroll

    @Test
    fun lookAndScrollParseWithTheirDirections() {
        val look = Rotation.parse("look up 10").actions.single() as RotationAction.Look
        assertEquals(0f, look.right, 1e-6f)
        assertEquals(-0.1f, look.down, 1e-6f)

        val left = Rotation.parse("look left 10").actions.single() as RotationAction.Look
        assertEquals(-0.1f, left.right, 1e-6f)

        val scroll = Rotation.parse("scroll up 30 at 25").actions.single() as RotationAction.Scroll
        assertEquals(-0.3f, scroll.amount, 1e-6f)
        assertEquals(0.25f, scroll.x, 1e-6f)
    }

    @Test
    fun lookAndScrollLimitsAreInclusiveAndAcceptAPercentSign() {
        Rotation.parse("look right 35")
        Rotation.parse("look right 20%")
        Rotation.parse("scroll down 60")
        Rotation.parse("scroll down 30 at 100")
    }

    @Test
    fun lookAndScrollErrorsNameWhatIsWrong() {
        assertEquals("Use a percentage between 1 and 35 (got \"look right 36\")", rejectionOf("look right 36"))
        assertEquals("Use a percentage between 1 and 35 (got \"look right 0\")", rejectionOf("look right 0"))
        assertEquals("Write \"look right 20\" with a percentage (got \"look right\")", rejectionOf("look right"))
        assertEquals("Look left, right, up or down (got \"look diagonal 20\")", rejectionOf("look diagonal 20"))
        assertEquals("Use a percentage between 1 and 60 (got \"scroll down 61\")", rejectionOf("scroll down 61"))
        assertEquals(
            "Use a percentage between 1 and 100 (got \"scroll down 30 at 101\")",
            rejectionOf("scroll down 30 at 101"),
        )
        assertEquals("Scroll up or down (got \"scroll sideways 30\")", rejectionOf("scroll sideways 30"))
        assertEquals(
            "Write \"scroll down 30\" or \"scroll down 30 at 25\" in percent (got \"scroll down 30 at\")",
            rejectionOf("scroll down 30 at"),
        )
        assertEquals(
            "Write \"scroll down 30\" or \"scroll down 30 at 25\" in percent (got \"scroll down 30 to 25\")",
            rejectionOf("scroll down 30 to 25"),
        )
    }

    @Test
    fun lookAndScrollGesturesMoveInTheRequestedDirection() {
        val right = planOf("look right 10").strokes.single()
        assertTrue(right.points.last().x > right.points.first().x)
        val left = planOf("look left 10").strokes.single()
        assertTrue(left.points.last().x < left.points.first().x)
        val up = planOf("look up 10").strokes.single()
        assertTrue(up.points.last().y < up.points.first().y)
        val down = planOf("look down 10").strokes.single()
        assertTrue(down.points.last().y > down.points.first().y)

        // Scrolling down shows what is further down, so the finger drags upwards.
        val scrollDown = planOf("scroll down 30").strokes.single()
        assertTrue(scrollDown.points.last().y < scrollDown.points.first().y)
        val scrollUp = planOf("scroll up 30").strokes.single()
        assertTrue(scrollUp.points.last().y > scrollUp.points.first().y)

        val atX = planOf("scroll down 30 at 25").strokes.single()
        assertEquals(0.25f, atX.points.first().x, 1e-4f)
    }

    @Test
    fun lookAndScrollAtTheLimitsStayInsideTheScreenAndTheGestureBound() {
        val lookRight = planOf("look right 35").strokes.single()
        assertEquals(0.97f, lookRight.points.last().x, 1e-4f)
        assertTrue(lookRight.durationMs <= 750L)

        val scrollDown = planOf("scroll down 60").strokes.single()
        assertEquals(0.8f, scrollDown.points.first().y, 1e-4f)
        assertEquals(0.2f, scrollDown.points.last().y, 1e-4f)

        for (text in listOf("look left 35", "look up 35", "look down 35", "scroll up 60", "scroll up 60 at 100")) {
            val stroke = planOf(text).strokes.single()
            assertTrue(text, stroke.durationMs in 1L..750L)
            assertTrue(text, stroke.startMs + stroke.durationMs <= 750L)
        }
    }

    @Test
    fun lookAndScrollRotationsRunWithoutAnyPlacedControls() {
        val turn = flow(FlowStep(StepKind.PERFORM, "Turn", rotation = "look right 20, scroll down 30"))
        assertTrue(turn.problems(null).isEmpty())
        assertTrue(turn.problems(anyScreen).isEmpty())

        for (layout in listOf<ControlLayout?>(null, anyScreen)) {
            val r = FlowRunner(FlowProgram(turn, layout), 0)
            assertTrue("look", r.at(100, patternedFrame(100)) is RoutineDecision.Perform)
            r.acknowledgeTap(true, 110)
            assertTrue("scroll", r.at(200, patternedFrame(200)) is RoutineDecision.Perform)
            r.acknowledgeTap(true, 210)
            assertTrue("finish", r.at(300, patternedFrame(300)) is RoutineDecision.Finished)
            assertEquals(FlowOutcome.COMPLETED, r.outcome)
            assertEquals(2, r.completedTaps)
        }
    }
}
