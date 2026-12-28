package com.jh.wuwa.core

import kotlin.math.ceil
import kotlin.math.floor

/**
 * A colour image for recognition models. Pixels are 0xAARRGGBB; timestamps use elapsed time.
 * [corner] is the bottom left of the same screen in full detail, where the game prints the coordinates;
 * [camera] is what [MinimapCamera] read on that screen.
 */
class ColorFrame(
    val width: Int, val height: Int, val pixels: IntArray, val capturedAtMs: Long, val corner: ColorFrame? = null,
    val camera: Double? = null,
) {
    init {
        requireFrameDimensions(width, height)
        require(pixels.size.toLong() == width.toLong() * height) { "Incomplete frame pixels" }
    }
}

/** What a running step needs to know about the screen besides the calibrated images. */
data class SenseRequest(
    val text: Boolean = false,
    /** Limits reading to text centred in this area, which is much faster on a busy screen. */
    val area: NormalizedRect? = null,
    val echoes: Boolean = false,
    val map: MapRequest? = null,
    /** The player's coordinates, read from [ColorFrame.corner]. */
    val position: Boolean = false,
    val enemies: Boolean = false,
    val marker: Boolean = false,
) {
    val isEmpty: Boolean get() = !needsScreen && !position
    /** Whether anything besides the corner has to be looked at. */
    val needsScreen: Boolean get() = text || echoes || map != null || enemies || marker

    companion object { val NONE = SenseRequest() }
}

data class TextItem(val text: String, val confidence: Double, val box: NormalizedRect)

data class ScreenText(val items: List<TextItem>, val capturedAtMs: Long, val area: NormalizedRect? = null)

data class ScreenEchoes(val boxes: List<NormalizedRect>, val capturedAtMs: Long)

/** The newest recognition results. They arrive later than frames and carry their own capture time. */
data class Senses(
    val text: ScreenText? = null,
    val echoes: ScreenEchoes? = null,
    val map: MapReading? = null,
    val position: PositionReading? = null,
    val enemies: ScreenEnemies? = null,
    val marker: ScreenMarker? = null,
) {
    companion object { val NONE = Senses() }
}

class Tensor(val data: FloatArray, val shape: LongArray)

/** One neural network with a single float input and a single float output. */
fun interface TensorModel {
    fun run(input: FloatArray, shape: LongArray): Tensor
}

/** Bilinear sampling with pixel centres aligned, matching the resize the models were trained with. */
internal class CropSampler(
    private val frame: ColorFrame,
    private val left: Int,
    private val top: Int,
    private val cropWidth: Int,
    private val cropHeight: Int,
    private val outWidth: Int,
    private val outHeight: Int,
) {
    /** Calls [sink] with red, green and blue in 0..255 for every output pixel. */
    inline fun forEach(sink: (x: Int, y: Int, red: Float, green: Float, blue: Float) -> Unit) {
        for (y in 0 until outHeight) {
            val sourceY = ((y + 0.5f) * cropHeight / outHeight - 0.5f).coerceIn(0f, cropHeight - 1f)
            val y0 = floor(sourceY).toInt()
            val y1 = ceil(sourceY).toInt()
            val fy = sourceY - y0
            for (x in 0 until outWidth) {
                val sourceX = ((x + 0.5f) * cropWidth / outWidth - 0.5f).coerceIn(0f, cropWidth - 1f)
                val x0 = floor(sourceX).toInt()
                val x1 = ceil(sourceX).toInt()
                val fx = sourceX - x0
                val a = pixel(x0, y0)
                val b = pixel(x1, y0)
                val c = pixel(x0, y1)
                val d = pixel(x1, y1)
                sink(x, y, mix(a, b, c, d, 16, fx, fy), mix(a, b, c, d, 8, fx, fy), mix(a, b, c, d, 0, fx, fy))
            }
        }
    }

    fun pixel(x: Int, y: Int): Int = frame.pixels[(top + y) * frame.width + left + x]

    fun mix(a: Int, b: Int, c: Int, d: Int, shift: Int, fx: Float, fy: Float): Float {
        val upper = (a shr shift and 0xff) * (1 - fx) + (b shr shift and 0xff) * fx
        val lower = (c shr shift and 0xff) * (1 - fx) + (d shr shift and 0xff) * fx
        return upper * (1 - fy) + lower * fy
    }
}
