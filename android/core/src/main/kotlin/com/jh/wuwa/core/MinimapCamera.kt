package com.jh.wuwa.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Reads which way the camera looks from the lighter wedge on the minimap, whose north is always up.
 * Its two straight edges are found together, because roads, icons and buildings have edges as well.
 */
object MinimapCamera {
    /**
     * Degrees clockwise from north, or null without a clear wedge. [light] gives the brightness (0..255) of a screen pixel.
     * ponytail: placed by one phone's 2720x1224 screen, in units of the height like the rest of the game's
     * interface. Elsewhere it reads nothing, and the direction is learned from walking as before.
     */
    fun read(screenHeight: Int, light: (x: Int, y: Int) -> Int): Double? {
        val unit = screenHeight / 1224.0
        val rise = DoubleArray(ANGLES)
        val ring = IntArray(ANGLES)
        for (radius in RADII) {
            for (i in 0 until ANGLES) {
                val angle = i * 2 * PI / ANGLES
                ring[i] = light(((CENTER_X + radius * sin(angle)) * unit).roundToInt(), ((CENTER_Y - radius * cos(angle)) * unit).roundToInt())
            }
            for (i in 0 until ANGLES) {
                val step = (ring[wrap(i + 2)] + ring[wrap(i + 3)] - ring[wrap(i - 2)] - ring[wrap(i - 3)]) / 2.0
                rise[i] += step.coerceIn(-MAX_STEP, MAX_STEP) / RADII.count()
            }
        }
        // Clockwise it gets lighter at the first edge and darker at the second.
        val scores = DoubleArray(ANGLES) { rise[wrap(it - HALF)] - rise[wrap(it + HALF)] }
        val best = scores.indices.maxByOrNull { scores[it] }!!
        val second = scores.indices.filter { minOf(wrap(it - best), wrap(best - it)) > 8 }.maxOf { scores[it] }
        return if (scores[best] < MIN_SCORE || scores[best] - second < MIN_LEAD) null else best * 360.0 / ANGLES
    }

    private fun wrap(index: Int) = Math.floorMod(index, ANGLES)

    private const val CENTER_X = 300
    private const val CENTER_Y = 153
    private val RADII = 30..94 step 2
    private const val ANGLES = 180
    /** Half the wedge, in steps of two degrees. */
    private const val HALF = 17
    private const val MAX_STEP = 14.0
    private const val MIN_SCORE = 16.0
    private const val MIN_LEAD = 2.0
}
