package com.jh.wuwa.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Finds dropped echoes in the game world with the desktop version's detection model. */
class EchoDetector(private val model: TensorModel, private val threshold: Float = 0.5f) {
    fun detect(frame: ColorFrame): ScreenEchoes {
        val scale = min(SIZE / frame.width.toFloat(), SIZE / frame.height.toFloat())
        val width = (frame.width * scale).roundToInt()
        val height = (frame.height * scale).roundToInt()
        val left = (SIZE - width) / 2
        val top = (SIZE - height) / 2
        val plane = SIZE * SIZE
        val input = FloatArray(plane * 3) { 114f / 255f }
        CropSampler(frame, 0, 0, frame.width, frame.height, width, height).forEach { x, y, red, green, blue ->
            val index = (y + top) * SIZE + x + left
            input[index] = red / 255f
            input[plane + index] = green / 255f
            input[2 * plane + index] = blue / 255f
        }
        val output = model.run(input, longArrayOf(1, 3, SIZE.toLong(), SIZE.toLong()))
        val rows = output.shape[1].toInt()
        val candidates = output.shape[2].toInt()
        check(rows == 5) { "Unexpected echo detector output" }

        class Candidate(val score: Float, val x0: Float, val y0: Float, val x1: Float, val y1: Float)
        val found = (0 until candidates).mapNotNull { i ->
            val score = output.data[4 * candidates + i]
            if (score < threshold) return@mapNotNull null
            val x = output.data[i] - left
            val y = output.data[candidates + i] - top
            val w = output.data[2 * candidates + i]
            val h = output.data[3 * candidates + i]
            Candidate(score, x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        }.sortedByDescending { it.score }
        val kept = mutableListOf<Candidate>()
        for (candidate in found) {
            val duplicate = kept.any { other ->
                val overlapWidth = max(0f, min(candidate.x1, other.x1) - max(candidate.x0, other.x0))
                val overlapHeight = max(0f, min(candidate.y1, other.y1) - max(candidate.y0, other.y0))
                val overlap = overlapWidth * overlapHeight
                val union = (candidate.x1 - candidate.x0) * (candidate.y1 - candidate.y0) +
                    (other.x1 - other.x0) * (other.y1 - other.y0) - overlap
                overlap > OVERLAP_LIMIT * union
            }
            if (!duplicate) kept += candidate
        }
        return ScreenEchoes(kept.mapNotNull {
            val x0 = (it.x0 / width).coerceIn(0f, 1f)
            val y0 = (it.y0 / height).coerceIn(0f, 1f)
            val x1 = (it.x1 / width).coerceIn(0f, 1f)
            val y1 = (it.y1 / height).coerceIn(0f, 1f)
            if (x0 < x1 && y0 < y1) NormalizedRect(x0, y0, x1, y1) else null
        }, frame.capturedAtMs)
    }

    private companion object {
        const val SIZE = 640
        const val OVERLAP_LIMIT = 0.45f
    }
}
