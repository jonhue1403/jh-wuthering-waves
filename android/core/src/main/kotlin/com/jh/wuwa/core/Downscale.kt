package com.jh.wuwa.core

import java.nio.IntBuffer

/** Shrinks a captured screen. A whole row is copied at once: fetching single bytes took two seconds on a hot phone. */
object Downscale {
    /**
     * [source] holds little-endian RGBA pixels, [stride] pixels per row. Each result pixel (ARGB) is the
     * average of a 2x2 block, because plain skipping breaks thin strokes.
     */
    fun average(source: IntBuffer, stride: Int, width: Int, height: Int, toWidth: Int, toHeight: Int): IntArray {
        val upper = IntArray(width)
        val lower = IntArray(width)
        val columns = IntArray(toWidth) { (it.toLong() * width / toWidth).toInt() }
        val pixels = IntArray(toWidth * toHeight)
        var index = 0
        for (y in 0 until toHeight) {
            val row = (y.toLong() * height / toHeight).toInt()
            source.position(row * stride)
            source.get(upper)
            source.position(minOf(row + 1, height - 1) * stride)
            source.get(lower)
            for (x in columns) {
                val next = minOf(x + 1, width - 1)
                val a = upper[x]; val b = upper[next]; val c = lower[x]; val d = lower[next]
                // Red and blue are 16 bits apart, so they can be added together.
                val redBlue = (a and RED_BLUE) + (b and RED_BLUE) + (c and RED_BLUE) + (d and RED_BLUE) shr 2
                val green = (a and GREEN) + (b and GREEN) + (c and GREEN) + (d and GREEN) shr 2 and GREEN
                pixels[index++] = (0xff shl 24) or (redBlue and 0xff shl 16) or green or (redBlue shr 16 and 0xff)
            }
        }
        return pixels
    }

    private const val RED_BLUE = 0xff00ff
    private const val GREEN = 0x00ff00
}
