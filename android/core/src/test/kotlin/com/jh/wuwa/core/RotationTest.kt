package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RotationTest {
    private val layout = ControlLayout(
        720, 324,
        mapOf(
            GameControl.STICK_CENTER to NormalizedPoint(0.15f, 0.7f),
            GameControl.STICK_EDGE to NormalizedPoint(0.15f, 0.5f),
            GameControl.ATTACK to NormalizedPoint(0.85f, 0.7f),
            GameControl.SKILL to NormalizedPoint(0.8f, 0.5f),
            GameControl.CHARACTER_2 to NormalizedPoint(0.7f, 0.8f),
        ),
    )

    private fun rejectionOf(text: String): String {
        try {
            Rotation.parse(text)
        } catch (expected: IllegalArgumentException) {
            return expected.message.orEmpty()
        }
        fail("Expected \"$text\" to be rejected")
        return ""
    }

    private fun touches(beats: List<RotationBeat>) = beats.filterIsInstance<RotationBeat.Touch>()

    private fun strokeDurations(beats: List<RotationBeat>): List<Long> =
        touches(beats).map { beat -> beat.plan.strokes.single().durationMs }

    @Test
    fun documentedExampleParsesIntoEveryActionKind() {
        val rotation = Rotation.parse("attack, skill, char2, wait 300, hold attack 700, move forward 1500")
        assertEquals(
            listOf(
                RotationAction.Press(GameControl.ATTACK, 1),
                RotationAction.Press(GameControl.SKILL, 1),
                RotationAction.Press(GameControl.CHARACTER_2, 1),
                RotationAction.Rest(300),
                RotationAction.Hold(GameControl.ATTACK, 700),
                RotationAction.Move(MoveDirection.FORWARD, 1500),
            ),
            rotation.actions,
        )
    }

    @Test
    fun whitespaceNewlinesSeparatorsAndCaseAreIgnoredWhereHarmless() {
        val rotation = Rotation.parse("  ATTACK*4 ;\n\tSkill\r\n  Wait   300 \n move   Back  1000 ,")
        assertEquals(
            listOf(
                RotationAction.Press(GameControl.ATTACK, 4),
                RotationAction.Press(GameControl.SKILL, 1),
                RotationAction.Rest(300),
                RotationAction.Move(MoveDirection.BACK, 1000),
            ),
            rotation.actions,
        )
        assertEquals(
            listOf(RotationAction.Press(GameControl.ATTACK, 2), RotationAction.Hold(GameControl.DODGE, 50)),
            Rotation.parse("attack * 2\nhold\tdodge\t50").actions,
        )
    }

    @Test
    fun unknownControlNamesTheTappableChoicesAndNeverOffersTheStick() {
        val message = rejectionOf("attack, sprint")
        assertTrue(message, message.contains("Unknown control \"sprint\""))
        assertTrue(message, message.contains("attack"))
        assertTrue(message, !message.contains("stick"))
    }

    @Test
    fun stickIsNotTappableAsAPressOrAHold() {
        for (text in listOf("stick", "stick-edge", "stick*2", "hold stick 300", "hold stick-edge 300")) {
            val message = rejectionOf(text)
            assertTrue("$text -> $message", message.contains("Unknown control"))
        }
    }

    @Test
    fun badRepeatCountsAreRejectedWithTheAllowedRange() {
        for (text in listOf("attack*0", "attack*21", "attack*x", "attack*", "attack*-1", "attack*2.5")) {
            val message = rejectionOf(text)
            assertTrue("$text -> $message", message.contains("between 1 and 20"))
        }
        assertEquals(RotationAction.Press(GameControl.ATTACK, 20), Rotation.parse("attack*20").actions.single())
    }

    @Test
    fun malformedRepeatsAreRejected() {
        assertTrue(rejectionOf("attack*4*2").startsWith("Could not read"))
    }

    @Test
    fun timesOutOfRangeAreRejectedWithTheAllowedRange() {
        assertTrue(rejectionOf("wait 9").contains("between 50 and 10000"))
        assertTrue(rejectionOf("wait 10001").contains("between 50 and 10000"))
        assertTrue(rejectionOf("wait 300.5").contains("between 50 and 10000"))
        assertTrue(rejectionOf("wait abc").contains("between 50 and 10000"))
        assertTrue(rejectionOf("hold attack 49").contains("between 50 and 750"))
        assertTrue(rejectionOf("hold attack 751").contains("between 50 and 750"))
        assertTrue(rejectionOf("move forward 49").contains("between 50 and 10000"))
        assertTrue(rejectionOf("move forward 10001").contains("between 50 and 10000"))
    }

    @Test
    fun wrongArgumentCountsGiveAUsefulExample() {
        assertTrue(rejectionOf("wait").contains("\"wait 300\""))
        assertTrue(rejectionOf("wait 300 400").contains("\"wait 300\""))
        assertTrue(rejectionOf("move forward").contains("\"move forward 1000\""))
        assertTrue(rejectionOf("hold attack").contains("\"hold attack 700\""))
        assertTrue(rejectionOf("move sideways 500").contains("Unknown direction \"sideways\""))
    }

    @Test
    fun emptyAndBlankTextAreRejected() {
        for (text in listOf("", "   ", " , ;\n ", ",,,")) {
            assertTrue("\"$text\"", rejectionOf(text).contains("Write at least one action"))
        }
    }

    @Test
    fun tooLongTextAndTooManyActionsAreRejected() {
        assertTrue(rejectionOf("attack, ".repeat(300)).contains("too long"))
        val sixtyOne = List(61) { "attack" }.joinToString(",")
        assertTrue(rejectionOf(sixtyOne).contains("between 1 and 60 actions"))
        assertEquals(60, Rotation.parse(List(60) { "attack" }.joinToString(",")).actions.size)
    }

    @Test
    fun burstOfTenSplitsIntoThreeGesturesWithTenStrokes() {
        val beats = Rotation.parse("attack*10").beats(layout)
        assertEquals(3, beats.size)
        assertTrue(beats.all { it is RotationBeat.Touch })
        val plans = touches(beats).map { it.plan }
        assertEquals(10, plans.sumOf { plan -> plan.strokes.size })
        assertTrue(plans.all { plan -> plan.strokes.size in 1..4 })
    }

    @Test
    fun burstsStayInsideTheGestureLimitAndAllPressesLandOnTheControl() {
        for (times in 1..20) {
            val beats = Rotation.parse("attack*$times").beats(layout)
            val strokes = touches(beats).flatMap { it.plan.strokes }
            assertEquals("attack*$times", times, strokes.size)
            assertTrue(strokes.all { it.startMs + it.durationMs <= 750 })
            assertTrue(strokes.all { it.points == listOf(layout.point(GameControl.ATTACK)) })
        }
    }

    @Test
    fun longMovesSplitIntoChunksThatSumExactlyAndFitTheLimit() {
        for (requested in listOf(50L, 300L, 750L, 751L, 1000L, 1001L, 1500L, 2999L, 10_000L)) {
            val beats = Rotation.parse("move forward $requested").beats(layout)
            val durations = strokeDurations(beats)
            assertEquals("move $requested", requested, durations.sum())
            assertTrue("move $requested -> $durations", durations.all { it in 1L..750L })
            assertEquals("move $requested pieces", (requested + 749) / 750, durations.size.toLong())
        }
    }

    @Test
    fun moveChunksStartAtTheStickCentreAndPushToward() {
        val beats = Rotation.parse("move right 1500").beats(layout)
        assertEquals(2, beats.size)
        val center = layout.point(GameControl.STICK_CENTER)
        val target = layout.stickTarget(MoveDirection.RIGHT)
        for (beat in touches(beats)) {
            val stroke = beat.plan.strokes.single()
            assertEquals(center, stroke.points.first())
            assertEquals(target, stroke.points[1])
        }
    }

    @Test
    fun holdIsOneGestureOfTheRequestedLength() {
        val beats = Rotation.parse("hold attack 700").beats(layout)
        assertEquals(listOf(700L), strokeDurations(beats))
        assertEquals(listOf(layout.point(GameControl.ATTACK)), touches(beats).single().plan.strokes.single().points)
    }

    @Test
    fun waitBecomesAWaitBeatWithTheSameDuration() {
        val beats = Rotation.parse("attack, wait 300, skill").beats(layout)
        assertEquals(3, beats.size)
        assertEquals(RotationBeat.Wait(300), beats[1])
        assertTrue(beats[0] is RotationBeat.Touch && beats[2] is RotationBeat.Touch)
    }

    @Test
    fun controlsListsEveryPositionTheRotationNeeds() {
        assertEquals(
            setOf(GameControl.ATTACK, GameControl.CHARACTER_2),
            Rotation.parse("attack*3, wait 100, char2").controls,
        )
        assertEquals(
            setOf(GameControl.STICK_CENTER, GameControl.STICK_EDGE),
            Rotation.parse("move back 200").controls,
        )
        assertTrue(Rotation.parse("wait 100").controls.isEmpty())
    }

    @Test
    fun beatsNeedEveryControlPositionSet() {
        val partial = ControlLayout(720, 324, mapOf(GameControl.ATTACK to NormalizedPoint(0.5f, 0.5f)))
        val message = runCatching { Rotation.parse("skill").beats(partial) }.exceptionOrNull()?.message.orEmpty()
        assertTrue(message, message.contains("Resonance Skill"))
    }
}
