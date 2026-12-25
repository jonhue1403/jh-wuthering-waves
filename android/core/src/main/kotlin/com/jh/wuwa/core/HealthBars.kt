package com.jh.wuwa.core

import kotlin.math.abs

/** [bars] are the health bars above enemies in view; the widest one is usually the closest. */
data class ScreenEnemies(val bars: List<NormalizedRect>, val lowHealth: Boolean, val capturedAtMs: Long)

/** Finds enemies by their health bar, which the game always draws in one exact red. */
object HealthBars {
    private const val RED = 0xCF4B3C
    private const val OWN_RED = 0xC52B29
    private const val TOLERANCE = 14
    private const val MIN_WIDTH = 0.012f
    /** Right in front of the camera a bar was 18% wide on the phone. */
    private const val MAX_WIDTH = 0.25f
    private const val TOP = 0.05f
    /** The player's own bar and the skill buttons are below this. */
    private const val BOTTOM = 0.85f

    fun find(frame: ColorFrame): ScreenEnemies {
        val bars = mutableListOf<NormalizedRect>()
        val minWidth = (MIN_WIDTH * frame.width).toInt().coerceAtLeast(6)
        val maxWidth = (MAX_WIDTH * frame.width).toInt()
        val taken = BooleanArray(frame.pixels.size)
        for (y in (TOP * frame.height).toInt()..(BOTTOM * frame.height).toInt().coerceAtMost(frame.height - 1)) {
            var x = 0
            while (x < frame.width) {
                val start = x
                while (x < frame.width && !taken[y * frame.width + x] && frame.isColor(x, y, RED)) x++
                val width = x - start
                if (width in minWidth..maxWidth) {
                    var bottom = y
                    while (bottom + 1 < frame.height && frame.share(start, x, bottom + 1) > 0.6f) bottom++
                    // Damage numbers can cover part of a row, so claim the rows around it too.
                    for (row in y..(bottom + 2).coerceAtMost(frame.height - 1)) {
                        for (column in (start - 4).coerceAtLeast(0) until (x + 4).coerceAtMost(frame.width)) taken[row * frame.width + column] = true
                    }
                    val height = bottom - y + 1
                    if (height in 2..MAX_HEIGHT && width >= 3 * height) bars += NormalizedRect(
                        start / frame.width.toFloat(), y / frame.height.toFloat(),
                        x / frame.width.toFloat(), (bottom + 1f) / frame.height,
                    )
                }
                x++
            }
        }
        return ScreenEnemies(bars, lowHealth(frame), frame.capturedAtMs)
    }

    /** The player's bar starts at 41.3% of the width on a 20:9 screen and is centred on every other. */
    private fun lowHealth(frame: ColorFrame): Boolean {
        val y = (OWN_Y * frame.height).toInt()
        val left = frame.width / 2 - (OWN_HALF_WIDTH * frame.height).toInt()
        return (0 until (0.03f * frame.height).toInt()).count { frame.isColor(left + it, y, OWN_RED, 22) } >= 4
    }

    private fun ColorFrame.share(from: Int, until: Int, y: Int): Float =
        (from until until).count { isColor(it, y, RED) } / (until - from).toFloat()

    private fun ColorFrame.isColor(x: Int, y: Int, color: Int, tolerance: Int = TOLERANCE): Boolean {
        val pixel = pixels[y * width + x]
        return abs((pixel shr 16 and 0xff) - (color shr 16 and 0xff)) <= tolerance &&
            abs((pixel shr 8 and 0xff) - (color shr 8 and 0xff)) <= tolerance &&
            abs((pixel and 0xff) - (color and 0xff)) <= tolerance
    }

    private const val MAX_HEIGHT = 9
    private const val OWN_Y = 0.9379f
    private const val OWN_HALF_WIDTH = 0.138f
}
