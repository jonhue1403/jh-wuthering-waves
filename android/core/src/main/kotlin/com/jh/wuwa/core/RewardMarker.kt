package com.jh.wuwa.core

import kotlin.math.sqrt

/** Where the reward marker is, or null when it is not on the screen. */
data class ScreenMarker(val point: NormalizedPoint?, val capturedAtMs: Long)

/**
 * Finds the round chest marker the game draws for a reward waiting in a domain. When the reward is out of
 * sight the marker stays near the edge of the screen, on the side to turn to.
 */
object RewardMarker {
    fun find(frame: ColorFrame): ScreenMarker = ScreenMarker(locate(frame), frame.capturedAtMs)

    private fun locate(frame: ColorFrame): NormalizedPoint? {
        // The marker's size follows the screen height, so everything is compared at one height.
        val fine = shrink(frame) ?: return null
        val coarse = fine.halved()
        val scores = coarse.scores(COARSE)
        var best: NormalizedPoint? = null
        var bestScore = THRESHOLD
        repeat(CANDIDATES) {
            val at = scores.values.indices.maxByOrNull { scores.values[it] } ?: return best
            val x = at % scores.width
            val y = at / scores.width
            for (top in 2 * y - 3..2 * y + 3) for (left in 2 * x - 3..2 * x + 3) {
                val score = fine.score(FINE, left, top)
                if (score <= bestScore) continue
                bestScore = score
                best = NormalizedPoint((left + SIZE / 2f) / fine.width, (top + SIZE / 2f) / fine.height)
            }
            scores.clearAround(x, y)
        }
        return best
    }

    private class Grid(val width: Int, val height: Int, val values: FloatArray) {
        fun halved() = Grid(width / 2, height / 2, FloatArray((width / 2) * (height / 2)) {
            val x = it % (width / 2) * 2
            val y = it / (width / 2) * 2
            (this[x, y] + this[x + 1, y] + this[x, y + 1] + this[x + 1, y + 1]) / 4
        })

        operator fun get(x: Int, y: Int) = values[y * width + x]

        fun scores(template: Grid): Grid {
            val across = width - template.width + 1
            return Grid(across, height - template.height + 1, FloatArray(across * (height - template.height + 1)) {
                score(template, it % across, it / across)
            })
        }

        /** Correlation, which does not mind how bright the scenery behind the see-through marker is. */
        fun score(template: Grid, left: Int, top: Int): Float {
            if (left < 0 || top < 0 || left + template.width > width || top + template.height > height) return -1f
            var sum = 0f; var squares = 0f; var product = 0f; var mean = 0f; var spread = 0f
            for (y in 0 until template.height) for (x in 0 until template.width) {
                val value = this[left + x, top + y]
                val wanted = template[x, y]
                sum += value; squares += value * value; product += value * wanted
                mean += wanted; spread += wanted * wanted
            }
            val count = template.values.size
            val variance = (squares - sum * sum / count) * (spread - mean * mean / count)
            return if (variance < 1f) -1f else (product - sum * mean / count) / sqrt(variance)
        }

        fun clearAround(x: Int, y: Int) {
            for (row in maxOf(0, y - 6)..minOf(height - 1, y + 6)) {
                values.fill(-1f, row * width + maxOf(0, x - 6), row * width + minOf(width, x + 7))
            }
        }
    }

    private fun shrink(frame: ColorFrame): Grid? {
        val width = (frame.width.toLong() * HEIGHT / frame.height).toInt()
        // An upright screen is not the game.
        if (width < HEIGHT) return null
        val sampler = CropSampler(frame, 0, 0, frame.width, frame.height, width, HEIGHT)
        val values = FloatArray(width * HEIGHT)
        sampler.forEach { x, y, red, green, blue -> values[y * width + x] = (77 * red + 150 * green + 29 * blue) / 256 }
        return Grid(width, HEIGHT, values)
    }

    private const val HEIGHT = 612
    private const val SIZE = 26
    private const val CANDIDATES = 5
    /** On 45 screens of one phone the marker scored 0.80 or more, and anything else 0.57 or less. */
    private const val THRESHOLD = 0.7f

    private val FINE = Grid(SIZE, SIZE, FloatArray(SIZE * SIZE) { PICTURE.substring(2 * it, 2 * it + 2).toInt(16).toFloat() })
    private val COARSE = FINE.halved()
    private val PICTURE: String get() =
        "46464747474747474747474848484849494a4a4a4b4b4b4b4c4d" +
        "45464646464747474a51535050525252514e4d4b4a4a4b4b4c4c" +
        "45454545454646474f585d666d6f71706d635c554e4c4b4b4c4c" +
        "454545454547484c57657f9dacafb1afab97836a58534c4c4b4c" +
        "45454546494e586a819aadafa8a19da4aab1ae997967544f4c4c" +
        "4545454b4d5979a8b9a4725a4b47464a4e6688b1b69b69584f4c" +
        "454546505b97bbad7748434544444646464847538dbdaa775b51" +
        "4545475d79bca3674a424342403f3f40414445445479b59b6c59" +
        "44454972a2ae6a4143443f3e3d3c3c3d3d3f4246484a8caf8f67" +
        "474d5493b47c5055605f5f5d5c5c5c5c5c5d6165665c60a3ba82" +
        "4b565fb3a649547d6b656b69676767676665696d6c825080caa2" +
        "505979bf7d4262767fe9e6ebf9fcfdfdfae8e8f0807b585999b2" +
        "4b5c8db26a44627683c47f96d7f4faf9e38d8fc98f7c575181b4" +
        "4a63a09c59475154677e323b4d6175624f3442897e5e515172ac" +
        "4c67a9905248484551715e51405b83583f54627b4f474b4f69a6" +
        "4d69aa8f524751646dcce0b669749d6e62cbdfda41614a4c65a5" +
        "4c65a398594958777ae6fffce5985e8fddfefeee48774c4d68a9" +
        "4b609aa6644b59797ae2fefffcce81d9fafffeed48754e5075b2" +
        "475681bd7f4a5c7e72c4f4f8f8f6f0f6f8f8f6dc527854609fb0" +
        "45516abba55052727887a4a6a6a6a5a5a6a6a48f6f735075bba2" +
        "474e57a3be6749506f817d7c7b7b7c7c7c7c7b7f72585292c288" +
        "444b527ead955f495464625f5e5c5d5d5e616162545176aba36e" +
        "43464a5c7ec296554c4e4b46444241434548494c5268bcad6f59" +
        "434343495991b8ac77514e4e4d4c4c4d5051535a8fb7ab78574c" +
        "444443454c648ab0ae936f5f5754535559667c9ab4a9735a4c48" +
        "44444342434d5e779ac0bea48b7d7a808facbdba8e71554b4746"
}
