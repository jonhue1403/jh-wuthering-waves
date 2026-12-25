package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EchoStepRunnerTest {
    private val layout = ControlLayout(
        96, 64,
        mapOf(
            GameControl.STICK_CENTER to NormalizedPoint(0.5f, 0.5f),
            GameControl.STICK_EDGE to NormalizedPoint(0.5f, 0.2f),
        ),
    )
    private val tail = FlowStep(StepKind.PERFORM, "Tail", rotation = "wait 50")
    private val promptText = "Dropped echo"

    private fun walk(
        timeoutMs: Long = 30_000,
        onTimeout: OnTimeout = OnTimeout.STOP,
        skipSteps: Int = 0,
        area: NormalizedRect? = null,
    ) = FlowStep(
        StepKind.WALK_TO_ECHO, "Walk", timeoutMs = timeoutMs, onTimeout = onTimeout,
        skipSteps = skipSteps, text = promptText, area = area,
    )

    private fun runner(vararg steps: FlowStep) = FlowRunner(
        FlowProgram(Flow("echo-flow", "Echo flow", "com.jh.wuwa.mobile", steps.toList()), layout), 0,
    )

    private fun box(cx: Float, cy: Float = 0.5f, width: Float = 0.1f, height: Float = 0.1f) = NormalizedRect(
        cx - width / 2, cy - height / 2, cx + width / 2, cy + height / 2,
    )

    private fun echoes(at: Long, vararg boxes: NormalizedRect, captured: Long = at) =
        ScreenEchoes(boxes.toList(), captured)

    private fun prompt(at: Long, found: Boolean) = ScreenText(
        if (found) listOf(TextItem(promptText, 0.95, box(0.5f, 0.8f, 0.4f, 0.05f))) else emptyList(), at,
    )

    private fun FlowRunner.tick(
        now: Long,
        echo: ScreenEchoes? = null,
        text: ScreenText? = ScreenText(emptyList(), now),
    ): RoutineDecision = update(
        patternedFrame(now), now, targetActive = true, captureActive = true,
        senses = Senses(text = text, echoes = echo),
    )

    private fun plan(decision: RoutineDecision): GesturePlan = (decision as RoutineDecision.Perform).plan

    private fun strokeOf(decision: RoutineDecision) = plan(decision).strokes.single()

    @Test
    fun pushesTheStickStraightAtTheEcho() {
        fun push(cx: Float, cy: Float = 0.5f) = strokeOf(runner(walk(), tail).tick(100, echoes(100, box(cx, cy)))).points[1]
        assertEquals(0.5f, push(0.5f).x, 1e-3f)
        assertTrue(push(0.5f).y < 0.5f)
        assertTrue(push(0.8f).x > 0.5f && push(0.8f).y < 0.5f)
        assertTrue(push(0.2f).x < 0.5f && push(0.2f).y < 0.5f)
        assertTrue("an echo between the camera and the player lies behind her", push(0.5f, 0.9f).y > 0.5f)
    }

    @Test
    fun aNearEchoTakesAShorterPush() {
        fun push(cy: Float) = strokeOf(runner(walk(), tail).tick(100, echoes(100, box(0.5f, cy)))).durationMs
        assertEquals(700L, push(0.4f))
        assertTrue(push(0.65f) in 150L..400L)
    }

    @Test
    fun aFarEchoIsFollowedWhileStillWalking() {
        val r = runner(walk(), tail)
        r.tick(100, echoes(100, box(0.5f, 0.35f)))
        r.acknowledgeTap(true, 800)
        assertTrue(r.tick(810, echoes(500, box(0.5f, 0.35f)), text = null) is RoutineDecision.Perform)
    }

    @Test
    fun theLargestBoxIsTheClosestEchoAndIsTheOneSteeredTowards() {
        val big = box(0.8f, 0.5f, 0.3f, 0.3f)
        val small = box(0.5f, 0.5f, 0.05f, 0.05f)
        val forward = runner(walk(), tail)
        val stroke = strokeOf(forward.tick(100, echoes(100, small, big)))
        assertTrue(stroke.points.last().x > stroke.points.first().x)

        val reversed = runner(walk(), tail)
        val other = strokeOf(reversed.tick(100, echoes(100, big, small)))
        assertTrue(other.points.last().x > other.points.first().x)
    }

    @Test
    fun searchesWhenNoEchoIsVisibleThenGivesUpAfterABoundedNumberOfTurns() {
        val r = runner(walk(), tail)
        var now = 100L
        repeat(12) { turn ->
            val decision = r.tick(now, echoes(now))
            assertTrue("search turn ${turn + 1}", decision is RoutineDecision.Perform)
            // A camera turn is a two-point drag, a walk has many more points.
            assertEquals(2, strokeOf(decision).points.size)
            r.acknowledgeTap(true, now + 10)
            now += 100
        }
        assertTrue(r.tick(now, echoes(now)) is RoutineDecision.Finished)
        assertTrue(r.finished)
        assertEquals("Stopped at step 1 (Walk): no dropped echo found after 0 loops", r.message)
    }

    @Test
    fun givingUpWhileSearchingFollowsTheSkipRuleWhenSet() {
        val r = runner(walk(onTimeout = OnTimeout.SKIP, skipSteps = 1), FlowStep(StepKind.PERFORM, "Marker", rotation = "wait 50"), tail)
        var now = 100L
        repeat(13) {
            val decision = r.tick(now, echoes(now))
            if (decision is RoutineDecision.Perform) r.acknowledgeTap(true, now + 10)
            now += 100
        }
        assertEquals(2, r.stepIndex)
        assertFalse(r.finished)
    }

    @Test
    fun usesOnlyEchoesSeenAfterTheLastMovement() {
        val r = runner(walk(), tail)
        assertTrue(r.tick(100, echoes(100, box(0.5f))) is RoutineDecision.Perform)
        r.acknowledgeTap(true, 700)

        // Captured before the walk finished: the echo may have moved, so it is not used.
        assertEquals(RoutineDecision.Wait, r.tick(710, echoes(650, box(0.8f))))
        assertTrue(r.tick(800, echoes(800, box(0.8f))) is RoutineDecision.Perform)
    }

    @Test
    fun theFirstPromptReadStopsMovingAndTheSecondAdvances() {
        val r = runner(walk(), tail)
        assertEquals(
            RoutineDecision.Wait,
            r.tick(100, echoes(100, box(0.5f)), text = prompt(100, found = true)),
        )
        assertEquals(0, r.stepIndex)
        assertEquals(
            RoutineDecision.Wait,
            r.tick(200, echoes(200, box(0.5f)), text = prompt(200, found = true)),
        )
        assertEquals(1, r.stepIndex)
    }

    @Test
    fun aPromptThatDisappearsResumesSteering() {
        val r = runner(walk(), tail)
        assertEquals(RoutineDecision.Wait, r.tick(100, echoes(100, box(0.5f)), text = prompt(100, found = true)))
        assertTrue(r.tick(200, echoes(200, box(0.5f)), text = prompt(200, found = false)) is RoutineDecision.Perform)
        assertEquals(0, r.stepIndex)
    }

    @Test
    fun neverTwoOutstandingGestures() {
        val r = runner(walk(), tail)
        assertTrue(r.tick(100, echoes(100, box(0.8f))) is RoutineDecision.Perform)
        for (now in 200L..1_500L step 100) {
            assertEquals("at $now", RoutineDecision.Wait, r.tick(now, echoes(now, box(0.8f))))
        }
        r.acknowledgeTap(true, 1_600)
        assertTrue(r.tick(1_700, echoes(1_700, box(0.8f))) is RoutineDecision.Perform)
    }

    @Test
    fun anEchoReadDeliveredAgainIsNotUsedTwice() {
        val r = runner(walk(), tail)
        val seen = echoes(100, box(0.8f))
        assertTrue(r.tick(100, seen) is RoutineDecision.Perform)
        r.acknowledgeTap(true, 110)
        assertEquals(RoutineDecision.Wait, r.tick(200, seen))
        assertTrue(r.tick(300, echoes(300, box(0.8f))) is RoutineDecision.Perform)
    }

    @Test
    fun senseRequestAsksForTextAndEchoesAndIsEmptyAfterFinishing() {
        val area = NormalizedRect(0.1f, 0.1f, 0.9f, 0.9f)
        assertEquals(SenseRequest(text = true, echoes = true), runner(walk(), tail).senseRequest)
        assertEquals(
            SenseRequest(text = true, area = area, echoes = true),
            runner(walk(area = area), tail).senseRequest,
        )

        val r = runner(walk(), tail)
        r.cancel("Stopped")
        assertEquals(SenseRequest.NONE, r.senseRequest)
    }

    /** Walks in a small world seen by a camera behind the player, whose position differs a little from the expected one. */
    private fun reaches(ahead: Double, right: Double, horizon: Double, feet: Double): Boolean {
        val wide = ControlLayout(
            272, 122,
            mapOf(GameControl.STICK_CENTER to NormalizedPoint(0.14f, 0.77f), GameControl.STICK_EDGE to NormalizedPoint(0.14f, 0.62f)),
        )
        val r = FlowRunner(FlowProgram(Flow("echo-flow", "Echo flow", "com.jh.wuwa.mobile", listOf(walk(60_000), tail)), wide), 0)
        val camera = 2.0
        val behind = 1.15 * camera / (feet - horizon)
        var z = ahead
        var x = right
        var now = 1_000L
        while (now < 45_000) {
            now += 1_500
            val depth = z + behind
            val bottom = horizon + 1.15 * camera / depth
            val centre = 0.5 + x / depth * 1.15 / (2720.0 / 1224)
            // Her own body hides whatever stands right behind it on the screen.
            val hidden = z > 0 && kotlin.math.abs(centre - 0.5) < 0.035
            val visible = depth > 0.5 && bottom < 1 && centre in 0.02..0.98 && !hidden
            val seen = if (visible) arrayOf(
                NormalizedRect(
                    (centre - 0.03).toFloat().coerceAtLeast(0f), (bottom - 0.1).toFloat(),
                    (centre + 0.03).toFloat().coerceAtMost(1f), bottom.toFloat(),
                ),
            ) else emptyArray()
            val decision = r.update(
                GrayFrame(272, 122, ByteArray(272 * 122), now), now, targetActive = true, captureActive = true,
                senses = Senses(text = prompt(now, kotlin.math.hypot(x, z) < 1.8), echoes = echoes(now, *seen)),
            )
            if (r.stepIndex == 1) return true
            if (decision is RoutineDecision.Finished) return false
            val stroke = ((decision as? RoutineDecision.Perform) ?: continue).plan.strokes.single()
            val (from, to) = stroke.points
            if (stroke.points.size == 2) {
                val turn = (to.x - from.x) * 5.2 // Radians: a fifth of the screen turns by 60 degrees.
                val oldX = x
                x = x * kotlin.math.cos(turn) - z * kotlin.math.sin(turn)
                z = z * kotlin.math.cos(turn) + oldX * kotlin.math.sin(turn)
            } else {
                val angle = kotlin.math.atan2((to.x - from.x) * 2720.0, (from.y - to.y) * 1224.0)
                val metres = 4.5 * stroke.durationMs / 1000 + 0.4 // She slides on a little.
                x -= metres * kotlin.math.sin(angle)
                z -= metres * kotlin.math.cos(angle)
            }
            r.acknowledgeTap(true, now + 700)
        }
        return false
    }

    @Test
    fun reachesAnEchoWhereverItLies() {
        val missed = mutableListOf<String>()
        for ((horizon, feet) in listOf(0.35 to 0.77, 0.40 to 0.83, 0.30 to 0.72)) {
            for (ahead in listOf(-1.5, 0.0, 1.0, 2.5, 5.0, 9.0, 14.0)) for (right in listOf(-6.0, -2.5, -0.8, 0.0, 0.8, 2.5, 6.0)) {
                if (!reaches(ahead, right, horizon, feet)) missed += "$ahead ahead, $right right ($horizon, $feet)"
            }
        }
        assertEquals("${missed.size} missed: $missed", 0, missed.size)
    }
}
