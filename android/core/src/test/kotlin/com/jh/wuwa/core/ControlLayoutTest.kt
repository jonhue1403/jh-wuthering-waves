package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class ControlLayoutTest {
    private val width = 720
    private val height = 324

    private fun layout(center: NormalizedPoint, edge: NormalizedPoint, w: Int = width, h: Int = height) = ControlLayout(
        w, h,
        mapOf(GameControl.STICK_CENTER to center, GameControl.STICK_EDGE to edge),
    )

    private fun pixelDisplacement(from: NormalizedPoint, to: NormalizedPoint) =
        hypot((to.x - from.x) * width.toDouble(), (to.y - from.y) * height.toDouble())

    @Test
    fun sidewaysAndForwardPushesTravelTheSamePixelDistanceOnAWideFrame() {
        val center = NormalizedPoint(0.3f, 0.6f)
        val edge = NormalizedPoint(0.36f, 0.35f)
        val layout = layout(center, edge)
        val radiusPx = hypot((edge.x - center.x) * width.toDouble(), (edge.y - center.y) * height.toDouble())

        for (direction in MoveDirection.entries) {
            val target = layout.stickTarget(direction)
            val distance = pixelDisplacement(center, target)
            assertEquals("${direction.token} in pixels", radiusPx, distance, 0.01)
        }
    }

    @Test
    fun sidewaysPushIsHorizontalOnlyAndNotStretchedByTheAspectRatio() {
        val center = NormalizedPoint(0.3f, 0.6f)
        val edge = NormalizedPoint(0.3f, 0.2f)
        val layout = layout(center, edge)
        val right = layout.stickTarget(MoveDirection.RIGHT)
        assertEquals(center.y, right.y, 1e-6f)
        val radiusPx = abs((edge.y - center.y) * height)
        assertEquals(radiusPx, (right.x - center.x) * width, 0.01f)
    }

    @Test
    fun forwardPushRespectsTheRelativeEdgeDirection() {
        val layout = layout(NormalizedPoint(0.5f, 0.5f), NormalizedPoint(0.5f, 0.25f))
        val forward = layout.stickTarget(MoveDirection.FORWARD)
        assertEquals(0.5f, forward.x, 1e-6f)
        assertEquals(0.25f, forward.y, 1e-6f)
        val back = layout.stickTarget(MoveDirection.BACK)
        assertEquals(0.75f, back.y, 1e-6f)
    }

    @Test
    fun pushesAreClampedAtEveryScreenEdge() {
        val leftEdge = layout(NormalizedPoint(0.02f, 0.5f), NormalizedPoint(0.08f, 0.5f))
        val left = leftEdge.stickTarget(MoveDirection.LEFT)
        assertEquals(0f, left.x, 0f)
        assertEquals(0.5f, left.y, 1e-6f)

        val rightEdge = layout(NormalizedPoint(0.98f, 0.5f), NormalizedPoint(0.92f, 0.5f))
        assertEquals(1f, rightEdge.stickTarget(MoveDirection.RIGHT).x, 0f)

        val topEdge = layout(NormalizedPoint(0.5f, 0.02f), NormalizedPoint(0.5f, 0.1f))
        assertEquals(0f, topEdge.stickTarget(MoveDirection.FORWARD).y, 0f)

        val bottomEdge = layout(NormalizedPoint(0.5f, 0.97f), NormalizedPoint(0.5f, 0.9f))
        assertEquals(1f, bottomEdge.stickTarget(MoveDirection.BACK).y, 0f)
    }

    @Test
    fun missingStickPointsAreRejectedWithTheControlNamed() {
        val noEdge = ControlLayout(width, height, mapOf(GameControl.STICK_CENTER to NormalizedPoint(0.5f, 0.5f)))
        val edgeError = runCatching { noEdge.stickTarget(MoveDirection.LEFT) }.exceptionOrNull()
        assertTrue(edgeError is IllegalArgumentException)
        assertTrue(edgeError?.message.orEmpty().contains("Joystick pushed fully up"))

        val noCenter = ControlLayout(width, height, mapOf(GameControl.STICK_EDGE to NormalizedPoint(0.5f, 0.2f)))
        val centerError = runCatching { noCenter.stickTarget(MoveDirection.LEFT) }.exceptionOrNull()
        assertTrue(centerError is IllegalArgumentException)
        assertTrue(centerError?.message.orEmpty().contains("Joystick centre"))
    }

    @Test
    fun coincidentOrNearlyCoincidentStickPointsAreRejected() {
        val same = layout(NormalizedPoint(0.5f, 0.5f), NormalizedPoint(0.5f, 0.5f))
        val message = runCatching { same.stickTarget(MoveDirection.FORWARD) }.exceptionOrNull()?.message.orEmpty()
        assertTrue(message, message.contains("too close together"))

        // Under 4 px apart on a 720 by 324 frame.
        val nearly = layout(NormalizedPoint(0.5f, 0.5f), NormalizedPoint(0.5f + 3f / width, 0.5f))
        assertTrue(runCatching { nearly.stickTarget(MoveDirection.RIGHT) }.isFailure)
    }

    @Test
    fun missingControlPositionIsRejectedByName() {
        val layout = ControlLayout(width, height, mapOf(GameControl.ATTACK to NormalizedPoint(0.5f, 0.5f)))
        val message = runCatching { layout.point(GameControl.SKILL) }.exceptionOrNull()?.message.orEmpty()
        assertTrue(message, message.contains("Resonance Skill"))
    }

    @Test
    fun frameDimensionsOutsideTheSupportedRangeAreRejected() {
        val points = mapOf(GameControl.ATTACK to NormalizedPoint(0.5f, 0.5f))
        for ((w, h) in listOf(0 to 324, 720 to 0, 4097 to 10, 10 to 4097, 4096 to 4097, -1 to 1)) {
            assertTrue("$w x $h", runCatching { ControlLayout(w, h, points) }.isFailure)
        }
        assertEquals(4096, ControlLayout(4096, 4096, points).frameWidth)
    }
}
