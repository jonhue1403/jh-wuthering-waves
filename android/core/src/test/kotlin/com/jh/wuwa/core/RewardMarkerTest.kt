package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import javax.imageio.ImageIO

class RewardMarkerTest {
    /** Rough scenery; with [markerAt] a 64 pixel cut-out of a real screen has the marker in its middle. */
    private fun screen(markerAt: Pair<Int, Int>? = null): ColorFrame {
        val random = Random(7)
        val blocks = IntArray(160 * 72) { random.nextInt(200) }
        val pixels = IntArray(1280 * 576) { blocks[it / 1280 / 8 * 160 + it % 1280 / 8] * 0x010101 }
        markerAt?.let { (x, y) ->
            val cut = ImageIO.read(javaClass.getResource("/reward-marker.png"))
            for (dy in 0 until 64) for (dx in 0 until 64) pixels[(y - 32 + dy) * 1280 + x - 32 + dx] = cut.getRGB(dx, dy)
        }
        return ColorFrame(1280, 576, pixels, 5)
    }

    @Test
    fun findsTheRealMarkerAnywhereAndNothingInPlainScenery() {
        for (at in listOf(690 to 440, 201 to 100, 1101 to 333)) {
            val point = RewardMarker.find(screen(at)).point!!
            assertEquals(at.first / 1280f, point.x, 0.006f)
            assertEquals(at.second / 576f, point.y, 0.012f)
        }
        assertNull(RewardMarker.find(screen()).point)
    }

    private val layout = ControlLayout(
        720, 324,
        mapOf(GameControl.STICK_CENTER to NormalizedPoint(0.2f, 0.7f), GameControl.STICK_EDGE to NormalizedPoint(0.2f, 0.5f)),
    )

    private fun runner() = FlowRunner(
        FlowProgram(
            Flow(
                "reward", "Reward", "com.jh.wuwa.mobile",
                listOf(
                    FlowStep(StepKind.WALK_TO_REWARD, "Walk", text = "Claim Rewards"),
                    FlowStep(StepKind.PERFORM, "Tail", rotation = "wait 50"),
                ),
            ), layout,
        ), 0,
    )

    private fun FlowRunner.look(now: Long, marker: NormalizedPoint?, prompt: Boolean = false) = update(
        GrayFrame(720, 324, ByteArray(720 * 324), now), now, targetActive = true, captureActive = true,
        senses = Senses(
            text = ScreenText(
                if (prompt) listOf(TextItem("Claim Rewards", 0.95, NormalizedRect(0.64f, 0.4f, 0.74f, 0.44f))) else emptyList(), now,
            ),
            marker = ScreenMarker(marker, now),
        ),
    )

    private fun RoutineDecision.move(): Pair<Float, Float> {
        val points = (this as RoutineDecision.Perform).plan.strokes.single().points
        return (points.last().x - points.first().x) to (points.last().y - points.first().y)
    }

    @Test
    fun turnsToAMarkerAtTheEdgeAndWalksToOneInFront() {
        // Positions read while the reward was out of sight: right, left, behind to the right, behind to the left.
        assertEquals(0.15f, runner().look(100, NormalizedPoint(0.82f, 0.57f)).move().first, 1e-3f)
        assertEquals(-0.15f, runner().look(100, NormalizedPoint(0.158f, 0.46f)).move().first, 1e-3f)
        assertEquals(0.3f, runner().look(100, NormalizedPoint(0.54f, 0.77f)).move().first, 1e-3f)
        assertEquals(-0.3f, runner().look(100, NormalizedPoint(0.42f, 0.77f)).move().first, 1e-3f)
        val (right, down) = runner().look(100, NormalizedPoint(0.5f, 0.45f)).move()
        assertEquals("straight ahead", 0f, right, 1e-3f)
        assertTrue(down < 0)
        assertTrue("one look around without a marker", runner().look(100, null).move().first > 0)
    }

    @Test
    fun stopsAtTheClaimPrompt() {
        val r = runner()
        assertEquals(RoutineDecision.Wait, r.look(100, NormalizedPoint(0.5f, 0.45f), prompt = true))
        r.look(200, NormalizedPoint(0.5f, 0.45f), prompt = true)
        assertEquals(1, r.stepIndex)
    }
}
