package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Feeds map readings into the step; [MapLocatorTest] covers how they are made. */
class MapStepRunnerTest {
    private val minimap = NormalizedPoint(0.11f, 0.125f)
    private val layout = ControlLayout(96, 64, mapOf(GameControl.MINIMAP to minimap))
    private val here = NormalizedPoint(0.5f, 0.4f)
    private val step = FlowStep(StepKind.FIND_POSITION, "Follow", timeoutMs = 5_000)

    private fun runner(loops: Int = 1) =
        FlowRunner(FlowProgram(Flow("map", "Map", "com.example.game", listOf(step), loops), layout), 0)

    private fun FlowRunner.see(now: Long, phase: MapPhase? = null, point: NormalizedPoint? = null, zoom: Double = 2.7) =
        update(
            patternedFrame(now), now, targetActive = true, captureActive = true,
            Senses(map = phase?.let { MapReading(it, point, 0.6, zoom, now - 1) }),
        )

    private fun FlowRunner.phase() = senseRequest.map?.phase

    /** Opens, learns and closes the map; ends at 1_400 ms. */
    private fun FlowRunner.learn() {
        assertEquals(RoutineDecision.Wait, see(100))
        assertEquals(MapPhase.REMEMBER_MINIMAP, phase())
        assertEquals(RoutineDecision.Perform(GesturePresets.tap(minimap)), see(200, MapPhase.REMEMBER_MINIMAP))
        acknowledgeTap(true, 300)
        assertEquals(MapPhase.LEARN_MAP, phase())
        assertEquals(RoutineDecision.Wait, see(1_000, MapPhase.LEARN_MAP, here))
        assertEquals(RoutineDecision.Back, see(1_200, MapPhase.LEARN_MAP, here))
        acknowledgeTap(true, 1_400)
        assertEquals(MapPhase.LOCATE, phase())
    }

    @Test
    fun opensLearnsClosesThenFollowsUntilTheTimeLimit() {
        val r = runner()
        r.learn()
        assertEquals(RoutineDecision.Wait, r.see(2_000, MapPhase.LOCATE))
        assertEquals(RoutineDecision.Wait, r.see(2_500, MapPhase.LOCATE, here))
        assertTrue(r.message, "at 50% across, 40% down" in r.message)
        r.see(3_000, MapPhase.LOCATE, here)
        // The limit counts from the moment the map was closed at 1_200 ms.
        assertEquals(RoutineDecision.Wait, r.see(6_100))
        r.see(6_200)
        assertEquals(FlowOutcome.COMPLETED, r.outcome)
        assertEquals("Finished 1 loop · position found in 2 of 3 looks", r.message)
    }

    @Test
    fun backIsNeverPressedUnlessTheMapWasRecognisedTwiceAtOneZoom() {
        val r = runner()
        r.see(100)
        r.see(200, MapPhase.REMEMBER_MINIMAP)
        r.acknowledgeTap(true, 300)
        assertEquals(RoutineDecision.Wait, r.see(600, MapPhase.LEARN_MAP, here, zoom = 2.0)) // Still opening.
        assertEquals(RoutineDecision.Wait, r.see(900, MapPhase.LEARN_MAP, here, zoom = 2.7))
        assertEquals(RoutineDecision.Wait, r.see(1_200, MapPhase.LEARN_MAP, null))
        assertEquals(RoutineDecision.Wait, r.see(1_500, MapPhase.LEARN_MAP, here))
        r.see(5_100)
        assertEquals(FlowOutcome.CONDITION, r.outcome)
        assertTrue(r.message, "the map was not recognised" in r.message)
    }

    @Test
    fun losingThePositionMostOfTheTimeIsReported() {
        val r = runner()
        r.learn()
        r.see(2_000, MapPhase.LOCATE, here)
        r.see(2_500, MapPhase.LOCATE)
        r.see(6_300)
        assertEquals(FlowOutcome.CONDITION, r.outcome)
        assertTrue(r.message, "found in only 1 of 2 looks" in r.message)
    }

    @Test
    fun lookThatStartedBeforeTheMapClosedIsIgnored() {
        val r = runner()
        r.learn()
        r.see(1_400, MapPhase.LOCATE, here) // Captured at 1_399, before Back was acknowledged.
        r.see(1_500, MapPhase.LEARN_MAP, here)
        r.see(6_300)
        assertTrue(r.message, "0 of 0 looks" in r.message)
    }

    @Test
    fun everyLoopLearnsTheMapAgain() {
        val r = runner(loops = 2)
        r.learn()
        val first = r.senseRequest.map!!.locator
        r.see(2_000, MapPhase.LOCATE, here)
        r.see(6_300)
        r.see(6_400)
        assertEquals(MapPhase.REMEMBER_MINIMAP, r.phase())
        assertNotSame(first, r.senseRequest.map!!.locator)
    }

    @Test
    fun needsThePlacedMinimap() {
        val flow = Flow("map", "Map", "com.example.game", listOf(step))
        assertTrue(flow.problems(null).single().contains("Minimap"))
        assertEquals(emptyList<String>(), flow.problems(layout))
    }
}
