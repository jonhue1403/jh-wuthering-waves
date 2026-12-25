package com.jh.wuwa.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class DownscaleTest {
    @Test
    fun averagesEveryChannelOfABlock() {
        val random = Random(1)
        for ((size, target) in listOf((40 to 22) to (28 to 16), (13 to 7) to (13 to 7), (30 to 12) to (10 to 4))) {
            val (width, height) = size
            val (toWidth, toHeight) = target
            val stride = width + 3
            val bytes = random.nextBytes(stride * height * 4)
            fun channel(x: Int, y: Int, c: Int) = bytes[(minOf(y, height - 1) * stride + minOf(x, width - 1)) * 4 + c].toInt() and 0xff
            val expected = IntArray(toWidth * toHeight) { index ->
                val x = index % toWidth * width / toWidth
                val y = index / toWidth * height / toHeight
                (0..2).fold(0xff) { color, c ->
                    (color shl 8) or ((channel(x, y, c) + channel(x + 1, y, c) + channel(x, y + 1, c) + channel(x + 1, y + 1, c)) shr 2)
                }
            }
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
            assertArrayEquals(expected, Downscale.average(buffer, stride, width, height, toWidth, toHeight))
        }
    }
}
