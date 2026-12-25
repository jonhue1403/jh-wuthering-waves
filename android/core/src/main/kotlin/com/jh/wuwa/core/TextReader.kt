package com.jh.wuwa.core

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finds and reads horizontal text with the PP-OCR models the desktop version uses.
 * Game interface text is not rotated, so axis-aligned boxes replace the original
 * minimum-area rectangles.
 */
class TextReader(
    private val detector: TensorModel,
    private val recognizer: TensorModel,
    dictionary: List<String>,
) {
    // Index 0 is the "no character" class; the space character comes last.
    private val characters = listOf("") + dictionary + " "

    fun read(frame: ColorFrame, area: NormalizedRect? = null): ScreenText {
        val items = detect(frame, area)
            .filter { box ->
                val x = (box.left + box.right) / 2f / frame.width
                val y = (box.top + box.bottom) / 2f / frame.height
                area == null || (x in area.left..area.right && y in area.top..area.bottom)
            }
            .mapNotNull { recognize(frame, it) }
            .sortedWith(compareBy({ it.box.top }, { it.box.left }))
        return ScreenText(items, frame.capturedAtMs, area)
    }

    /** Reads an image that holds exactly one line of text, without searching for it. */
    fun readLine(line: ColorFrame): String =
        recognize(line, PixelBox(0, 0, line.width, line.height))?.text.orEmpty()

    private class PixelBox(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /**
     * Searches only [area] and a margin around it, which is several times faster.
     * ponytail: a sentence that sticks out further than the margin is cut; labels and numbers are not.
     */
    private fun detect(frame: ColorFrame, area: NormalizedRect?): List<PixelBox> {
        val left = ((area?.left ?: 0f) - MARGIN).coerceAtLeast(0f).times(frame.width).toInt()
        val top = ((area?.top ?: 0f) - MARGIN).coerceAtLeast(0f).times(frame.height).toInt()
        val cropWidth = ((area?.right ?: 1f) + MARGIN).coerceAtMost(1f).times(frame.width).toInt() - left
        val cropHeight = ((area?.bottom ?: 1f) + MARGIN).coerceAtMost(1f).times(frame.height).toInt() - top
        val ratio = min(1f, MAX_SIDE / max(frame.width, frame.height).toFloat())
        val width = multipleOf32(cropWidth * ratio)
        val height = multipleOf32(cropHeight * ratio)
        val plane = width * height
        val input = FloatArray(plane * 3)
        // The models were trained on BGR images normalised with these per-channel values.
        CropSampler(frame, left, top, cropWidth, cropHeight, width, height).forEach { x, y, red, green, blue ->
            val index = y * width + x
            input[index] = (blue / 255f - 0.485f) / 0.229f
            input[plane + index] = (green / 255f - 0.456f) / 0.224f
            input[2 * plane + index] = (red / 255f - 0.406f) / 0.225f
        }
        val output = detector.run(input, longArrayOf(1, 3, height.toLong(), width.toLong()))
        check(output.data.size == plane) { "Unexpected text detector output" }
        return textRegions(output.data, width, height, cropWidth, cropHeight)
            .map { PixelBox(it.left + left, it.top + top, it.right + left, it.bottom + top) }
    }

    private fun textRegions(map: FloatArray, width: Int, height: Int, outWidth: Int, outHeight: Int): List<PixelBox> {
        val seen = BooleanArray(map.size)
        val stack = IntArray(map.size)
        val boxes = mutableListOf<PixelBox>()
        for (start in map.indices) {
            if (seen[start] || map[start] <= PIXEL_THRESHOLD) continue
            var size = 0
            stack[size++] = start
            seen[start] = true
            var minX = width; var maxX = 0; var minY = height; var maxY = 0
            var count = 0
            var sum = 0.0
            while (size > 0) {
                val index = stack[--size]
                val x = index % width
                val y = index / width
                minX = min(minX, x); maxX = max(maxX, x); minY = min(minY, y); maxY = max(maxY, y)
                count++
                sum += map[index]
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx
                    val ny = y + dy
                    if (nx !in 0 until width || ny !in 0 until height) continue
                    val next = ny * width + nx
                    if (!seen[next] && map[next] > PIXEL_THRESHOLD) {
                        seen[next] = true
                        stack[size++] = next
                    }
                }
            }
            val w = maxX - minX + 1f
            val h = maxY - minY + 1f
            if (min(w, h) < 3 || sum / count < BOX_THRESHOLD) continue
            // The detector marks a shrunken core of each line; grow it back to the full glyphs.
            val grow = w * h * UNCLIP_RATIO / (2 * (w + h))
            val box = PixelBox(
                ((minX - grow) * outWidth / width).roundToInt().coerceIn(0, outWidth - 1),
                ((minY - grow) * outHeight / height).roundToInt().coerceIn(0, outHeight - 1),
                ((maxX + 1 + grow) * outWidth / width).roundToInt().coerceIn(1, outWidth),
                ((maxY + 1 + grow) * outHeight / height).roundToInt().coerceIn(1, outHeight),
            )
            if (box.right - box.left > 3 && box.bottom - box.top > 3) boxes += box
            if (boxes.size >= MAX_BOXES) break
        }
        return boxes
    }

    private fun recognize(frame: ColorFrame, box: PixelBox): TextItem? {
        val cropWidth = box.right - box.left
        val cropHeight = box.bottom - box.top
        val textWidth = ceil(LINE_HEIGHT * cropWidth / cropHeight.toFloat()).toInt().coerceIn(1, MAX_LINE_WIDTH)
        val width = max(MIN_LINE_WIDTH, textWidth)
        val plane = width * LINE_HEIGHT
        val input = FloatArray(plane * 3) // Zero is the padding value to the right of short lines.
        CropSampler(frame, box.left, box.top, cropWidth, cropHeight, textWidth, LINE_HEIGHT)
            .forEach { x, y, red, green, blue ->
                val index = y * width + x
                input[index] = blue / 127.5f - 1f
                input[plane + index] = green / 127.5f - 1f
                input[2 * plane + index] = red / 127.5f - 1f
            }
        val output = recognizer.run(input, longArrayOf(1, 3, LINE_HEIGHT.toLong(), width.toLong()))
        val classes = output.shape.last().toInt()
        check(classes == characters.size) { "The text dictionary does not match the recognition model" }

        val text = StringBuilder()
        var confidence = 0.0
        var accepted = 0
        var previous = 0
        for (step in 0 until output.data.size / classes) {
            var best = 0
            val offset = step * classes
            for (index in 1 until classes) if (output.data[offset + index] > output.data[offset + best]) best = index
            if (best != 0 && best != previous) {
                text.append(characters[best])
                confidence += output.data[offset + best]
                accepted++
            }
            previous = best
        }
        if (accepted == 0 || text.isBlank() || confidence / accepted < TEXT_THRESHOLD) return null
        return TextItem(
            text.toString().trim(), confidence / accepted,
            NormalizedRect(
                box.left / frame.width.toFloat(), box.top / frame.height.toFloat(),
                box.right / frame.width.toFloat(), box.bottom / frame.height.toFloat(),
            ),
        )
    }

    private fun multipleOf32(value: Float) = max(32, (value.toInt() / 32f).roundToInt() * 32)

    private companion object {
        const val MAX_SIDE = 960
        const val MARGIN = 0.1f
        const val PIXEL_THRESHOLD = 0.3f
        const val BOX_THRESHOLD = 0.5
        const val UNCLIP_RATIO = 1.6f
        const val TEXT_THRESHOLD = 0.5
        const val MAX_BOXES = 150
        const val LINE_HEIGHT = 48
        const val MIN_LINE_WIDTH = 320
        const val MAX_LINE_WIDTH = 1600
    }
}
