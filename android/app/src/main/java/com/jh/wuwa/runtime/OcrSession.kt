package com.jh.wuwa.runtime

import android.graphics.Bitmap
import android.graphics.Rect
import android.media.Image
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.jh.wuwa.core.GrayFrame
import com.jh.wuwa.core.NormalizedPoint
import com.jh.wuwa.core.NormalizedRect
import com.jh.wuwa.core.OcrDomainRunner
import com.jh.wuwa.core.OcrLine
import kotlin.math.abs
import kotlin.math.roundToInt

/** An OCR image is scoped to a single routine by object identity. No raw text is persisted. */
internal class OcrSession(val runner: OcrDomainRunner) {
    @Volatile var busy = false
        private set
    private var closed = false
    private var recognizer: TextRecognizer? = null
    private var capturePixels = IntArray(0)

    /** Full-screen OCR includes transaction prompts outside the calibrated action regions. */
    fun capture(plane: Image.Plane, width: Int, height: Int): Bitmap {
        // Keep more text detail than the 720-pixel preview without changing its calibration space.
        val scale = minOf(1.0, 1920.0 / maxOf(width, height), 1080.0 / minOf(width, height))
        val outWidth = (width * scale).roundToInt().coerceAtLeast(1)
        val outHeight = (height * scale).roundToInt().coerceAtLeast(1)
        if (capturePixels.size != outWidth * outHeight) capturePixels = IntArray(outWidth * outHeight)
        val colors = capturePixels
        val buffer = plane.buffer
        for (y in 0 until outHeight) {
            val row = (y.toLong() * height / outHeight).toInt() * plane.rowStride
            for (x in 0 until outWidth) {
                val sourceX = (x.toLong() * width / outWidth).toInt()
                val offset = row + sourceX * plane.pixelStride
                val red = buffer.get(offset).toInt() and 255
                val green = buffer.get(offset + 1).toInt() and 255
                val blue = buffer.get(offset + 2).toInt() and 255
                colors[y * outWidth + x] = (255 shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
        return Bitmap.createBitmap(colors, outWidth, outHeight, Bitmap.Config.ARGB_8888)
    }

    /** ML Kit delivers completion on the main thread. Only one request is processed at a time. */
    fun read(bitmap: Bitmap, completed: (List<OcrLine>?) -> Unit) {
        if (closed || busy) return
        busy = true
        val width = bitmap.width
        val height = bitmap.height
        try {
            val client = recognizer ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                .also { recognizer = it }
            client.process(InputImage.fromBitmap(bitmap, 0)).addOnCompleteListener { task ->
                busy = false
                bitmap.recycle()
                if (closed) {
                    release()
                } else if (!task.isSuccessful) {
                    completed(null)
                } else {
                    val lines = task.result.textBlocks.flatMap { block ->
                        block.lines.map { OcrLine(it.text, bounds(it.boundingBox, width, height)) }
                    }
                    completed(lines)
                }
            }
        } catch (_: RuntimeException) {
            busy = false
            bitmap.recycle()
            completed(null)
        }
    }

    fun close() {
        closed = true
        if (!busy) release()
    }

    private fun release() {
        recognizer?.close()
        recognizer = null
    }

    private fun bounds(box: Rect?, width: Int, height: Int): NormalizedRect? {
        if (box == null || box.isEmpty || box.left < 0 || box.top < 0 ||
            box.right > width || box.bottom > height) return null
        return NormalizedRect(
            box.left.toFloat() / width, box.top.toFloat() / height,
            box.right.toFloat() / width, box.bottom.toFloat() / height,
        )
    }
}

/** A recognition result may finish after the capture thread has already observed a new screen. */
internal fun domainSceneStable(
    observed: GrayFrame,
    latest: GrayFrame,
    evidence: List<NormalizedRect>,
    point: NormalizedPoint,
): Boolean {
    if (observed === latest) return true
    if (observed.width != latest.width || observed.height != latest.height) return false
    fun changed(region: NormalizedRect, columns: Int, rows: Int, percent: Int): Boolean {
        var changed = 0
        for (row in 0 until rows) {
            val y = ((region.top + (row + 0.5f) / rows * (region.bottom - region.top)) *
                observed.height).toInt().coerceIn(0, observed.height - 1)
            for (column in 0 until columns) {
                val x = ((region.left + (column + 0.5f) / columns * (region.right - region.left)) *
                    observed.width).toInt().coerceIn(0, observed.width - 1)
                val i = y * observed.width + x
                val before = observed.pixels[i].toInt() and 255
                val after = latest.pixels[i].toInt() and 255
                if (abs(before - after) > 35) changed++
            }
        }
        return changed * 100 > columns * rows * percent
    }
    val target = NormalizedRect((point.x - 0.015f).coerceAtLeast(0f), (point.y - 0.02f).coerceAtLeast(0f),
        (point.x + 0.015f).coerceAtMost(1f), (point.y + 0.02f).coerceAtMost(1f))
    if (changed(NormalizedRect(0f, 0f, 1f, 1f), 32, 18, 25) || changed(target, 16, 10, 12)) return false
    return evidence.none { changed(it, 20, 8, 12) }
}
