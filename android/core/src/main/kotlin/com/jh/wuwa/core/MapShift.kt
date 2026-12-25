package com.jh.wuwa.core

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Measures how far the full map moved between two frames; a drag can overshoot or hit the map's edge. */
object MapShift {
    /** The part of the full map that no button or panel covers. */
    val CLEAR = NormalizedRect(0.27f, 0.17f, 0.87f, 0.80f)
    private const val MIN_SCORE = 0.7
    /** Land has 16 and more, open sea up to 12. At sea only the icons at the screen's edge match, and those never move. */
    private const val MIN_CONTRAST = 14.0
    private const val SHRINK = 4

    /**
     * The movement in fractions of the screen, close to the [expectedX], [expectedY] that was asked for
     * or shorter. Null when the pictures do not fit together or show open sea.
     */
    fun measure(before: GrayFrame, after: GrayFrame, expectedX: Float, expectedY: Float): Pair<Float, Float>? {
        if (before.width != after.width || before.height != after.height) return null
        if (contrast(before) < MIN_CONTRAST || contrast(after) < MIN_CONTRAST) return null
        // Searching every movement at full size took over half a second on a phone, so search small and refine.
        val smallBefore = shrink(before)
        val smallAfter = shrink(after)
        val goalX = expectedX * smallBefore.width
        val goalY = expectedY * smallBefore.height
        // Along the drag anything from no movement to a third too much; across it only a little.
        fun range(goal: Float): IntRange {
            val end = goal * 1.35f
            return (minOf(0f, end) - 2).roundToInt()..(maxOf(0f, end) + 2).roundToInt()
        }
        var best = -1.0
        var bestX = 0
        var bestY = 0
        fun look(a: GrayFrame, b: GrayFrame, xs: IntRange, ys: IntRange, step: Int) {
            best = -1.0
            for (dy in ys) for (dx in xs) {
                val value = score(a, b, dx, dy, step)
                if (value > best) { best = value; bestX = dx; bestY = dy }
            }
        }
        look(smallBefore, smallAfter, range(goalX), range(goalY), 2)
        val nearX = bestX * SHRINK
        val nearY = bestY * SHRINK
        look(before, after, nearX - SHRINK..nearX + SHRINK, nearY - SHRINK..nearY + SHRINK, 3)
        if (best < MIN_SCORE) return null
        // One pixel here is four on the screen, and dozens of drags add up, so find the peak between pixels.
        fun peak(lower: Double, upper: Double): Double {
            val bend = lower - 2 * best + upper
            return if (lower < 0 || upper < 0 || bend >= 0) 0.0 else ((lower - upper) / (2 * bend)).coerceIn(-0.5, 0.5)
        }
        val x = bestX + peak(score(before, after, bestX - 1, bestY, 3), score(before, after, bestX + 1, bestY, 3))
        val y = bestY + peak(score(before, after, bestX, bestY - 1, 3), score(before, after, bestX, bestY + 1, 3))
        return (x / before.width).toFloat() to (y / before.height).toFloat()
    }

    private fun contrast(frame: GrayFrame): Double {
        var count = 0
        var sum = 0.0; var squares = 0.0
        for (y in (CLEAR.top * frame.height).toInt() until (CLEAR.bottom * frame.height).toInt() step 3) {
            for (x in (CLEAR.left * frame.width).toInt() until (CLEAR.right * frame.width).toInt() step 3) {
                val value = (frame.pixels[y * frame.width + x].toInt() and 0xff).toDouble()
                count++; sum += value; squares += value * value
            }
        }
        return sqrt(abs(squares / count - sum / count * sum / count))
    }

    private fun shrink(frame: GrayFrame): GrayFrame {
        val width = frame.width / SHRINK
        val height = frame.height / SHRINK
        return GrayFrame(width, height, ByteArray(width * height) { index ->
            var sum = 0
            for (y in 0 until SHRINK) for (x in 0 until SHRINK) {
                sum += frame.pixels[(index / width * SHRINK + y) * frame.width + index % width * SHRINK + x].toInt() and 0xff
            }
            (sum / (SHRINK * SHRINK)).toByte()
        }, frame.capturedAtMs)
    }

    /** Correlation of the area both pictures show when the map moved by [dx], [dy] pixels. */
    private fun score(before: GrayFrame, after: GrayFrame, dx: Int, dy: Int, step: Int): Double {
        val left = (CLEAR.left * before.width).toInt() + maxOf(0, dx)
        val right = (CLEAR.right * before.width).toInt() + minOf(0, dx)
        val top = (CLEAR.top * before.height).toInt() + maxOf(0, dy)
        val bottom = (CLEAR.bottom * before.height).toInt() + minOf(0, dy)
        if (right - left < before.width / 12 || bottom - top < before.height / 12) return -1.0
        var count = 0
        var sumA = 0.0; var sumB = 0.0; var sumAA = 0.0; var sumBB = 0.0; var sumAB = 0.0
        for (y in top until bottom step step) for (x in left until right step step) {
            val a = (before.pixels[(y - dy) * before.width + x - dx].toInt() and 0xff).toDouble()
            val b = (after.pixels[y * after.width + x].toInt() and 0xff).toDouble()
            count++
            sumA += a; sumB += b; sumAA += a * a; sumBB += b * b; sumAB += a * b
        }
        val spread = sqrt(abs(sumAA - sumA * sumA / count) * abs(sumBB - sumB * sumB / count))
        return if (spread < 1.0) -1.0 else (sumAB - sumA * sumB / count) / spread
    }
}
