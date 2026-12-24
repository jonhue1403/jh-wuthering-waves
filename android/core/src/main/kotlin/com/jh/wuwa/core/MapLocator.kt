package com.jh.wuwa.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What a [MapLocator] should make of the next screen. */
enum class MapPhase { REMEMBER_MINIMAP, LEARN_MAP, LOCATE }

data class MapRequest(val locator: MapLocator, val phase: MapPhase)

/** [point] is a place on the learned full-map picture, or null when it was not recognised. */
data class MapReading(
    val phase: MapPhase,
    val point: NormalizedPoint?,
    val score: Double,
    /** Full-map pixels per minimap pixel. */
    val zoom: Double,
    val capturedAtMs: Long,
)

/**
 * Finds the player on a full-map picture by comparing its lines with those on the round minimap.
 * Both always point north, so only the place has to be searched. The map opens centred on the
 * player, so comparing it with the minimap seen just before gives the zoom as well.
 *
 * Measured at five places on one phone: the right place scores 0.57 or more (0.41 at the edge of the
 * picture), wrong places 0.17 or less.
 * Used from one worker thread at a time.
 */
class MapLocator(private val minimapCenter: NormalizedPoint) {
    private var remembered: ColorFrame? = null
    private var map: MapPicture? = null

    fun read(frame: ColorFrame, phase: MapPhase): MapReading {
        val match = when (phase) {
            MapPhase.REMEMBER_MINIMAP -> {
                remembered = frame
                null
            }
            MapPhase.LEARN_MAP -> remembered?.let { learn(it, frame) }
            MapPhase.LOCATE -> map?.let { locate(frame, it) }
        }
        val point = match?.takeIf { it.accepted }
            ?.let { NormalizedPoint(it.x / map!!.fine.width, it.y / map!!.fine.height) }
        return MapReading(phase, point, match?.score ?: 0.0, map?.zoom ?: 0.0, frame.capturedAtMs)
    }

    private fun learn(world: ColorFrame, screen: ColorFrame): Match? {
        val fine = Lines.of(screen, FINE_WIDTH)
        val steps = generateSequence(MIN_ZOOM) { it * ZOOM_STEP }.takeWhile { it <= MAX_ZOOM }
        val (zoom, match) = steps.map { zoom ->
            zoom to Stencil(world, minimapCenter, zoom, FINE_WIDTH)
                .best(fine, fine.width / 2, fine.height / 2, CENTER_SLACK)
        }.maxByOrNull { it.second.score } ?: return null
        if (match.accepted) map = MapPicture(fine, Lines.of(screen, COARSE_WIDTH), zoom)
        return match
    }

    private fun locate(frame: ColorFrame, map: MapPicture): Match {
        val ratio = FINE_WIDTH / COARSE_WIDTH
        val fine = Stencil(frame, minimapCenter, map.zoom, FINE_WIDTH)
        val refined = Stencil(frame, minimapCenter, map.zoom, COARSE_WIDTH).peaks(map.coarse, 3)
            .map { fine.best(map.fine, it.x.toInt() * ratio, it.y.toInt() * ratio, ratio + 1) }
            .sortedByDescending { it.score }
        val best = refined.first()
        return best.copy(runnerUp = refined.getOrNull(1)?.score ?: 0.0)
    }

    private class MapPicture(val fine: Lines, val coarse: Lines, val zoom: Double)

    private data class Match(val x: Float, val y: Float, val score: Double, val runnerUp: Double = 0.0) {
        val accepted: Boolean get() = score >= MIN_SCORE && score - runnerUp >= MIN_LEAD
    }

    /** Horizontal and vertical brightness changes; these ignore the minimap's different shading. */
    private class Lines(val width: Int, val height: Int, val across: FloatArray, val down: FloatArray) {
        companion object {
            fun of(frame: ColorFrame, width: Int): Lines {
                val height = (frame.height.toDouble() * width / frame.width).roundToInt().coerceAtLeast(3)
                return of(shrink(frame, 0f, 0f, frame.width.toFloat(), frame.height.toFloat(), width, height), width, height)
            }

            fun of(gray: FloatArray, width: Int, height: Int): Lines {
                val across = FloatArray(gray.size)
                val down = FloatArray(gray.size)
                for (y in 1 until height - 1) for (x in 1 until width - 1) {
                    val i = y * width + x
                    val a = gray[i - width - 1]; val b = gray[i - width]; val c = gray[i - width + 1]
                    val d = gray[i - 1]; val e = gray[i + 1]
                    val f = gray[i + width - 1]; val g = gray[i + width]; val h = gray[i + width + 1]
                    val dx = c + 2 * e + h - a - 2 * d - f
                    val dy = f + 2 * g + h - a - 2 * b - c
                    // Without a limit, one bright icon or road edge outweighs all the terrain around it.
                    val limit = minOf(1f, MAX_EDGE / maxOf(hypot(dx, dy), 1e-6f))
                    across[i] = dx * limit
                    down[i] = dy * limit
                }
                return Lines(width, height, across, down)
            }
        }
    }

    /** The minimap ring, without the player arrow and the rim, scaled to a map [mapWidth] pixels wide. */
    private class Stencil(world: ColorFrame, center: NormalizedPoint, zoom: Double, mapWidth: Int) {
        private val size: Int
        private val offsetX: IntArray
        private val offsetY: IntArray
        private val across: FloatArray
        private val down: FloatArray
        private val own: Double

        init {
            val radius = MINIMAP_RADIUS * world.height
            size = (2 * radius * zoom * mapWidth / world.width).roundToInt().coerceAtLeast(8)
            val lines = Lines.of(
                shrink(world, center.x * world.width - radius, center.y * world.height - radius, 2 * radius, 2 * radius, size, size),
                size, size,
            )
            val middle = (size - 1) / 2.0
            val ring = lines.across.indices.filter {
                hypot(it % size - middle, it / size - middle) / (size / 2.0) in RING
            }
            offsetX = IntArray(ring.size) { ring[it] % size - size / 2 }
            offsetY = IntArray(ring.size) { ring[it] / size - size / 2 }
            across = FloatArray(ring.size) { lines.across[ring[it]] }
            down = FloatArray(ring.size) { lines.down[ring[it]] }
            own = across.indices.sumOf { (across[it] * across[it] + down[it] * down[it]).toDouble() }
        }

        /** Similarity from -1 to 1 with the minimap centred at [x], [y]; parts beyond the map lower it. */
        private fun score(map: Lines, x: Int, y: Int): Double {
            var product = 0f
            var other = 0f
            for (i in across.indices) {
                val column = x + offsetX[i]
                val row = y + offsetY[i]
                if (column < 0 || row < 0 || column >= map.width || row >= map.height) continue
                val at = row * map.width + column
                val a = map.across[at]
                val d = map.down[at]
                product += across[i] * a + down[i] * d
                other += a * a + d * d
            }
            return if (own <= 0.0 || other <= 0f) 0.0 else product / sqrt(own * other)
        }

        fun best(map: Lines, x: Int, y: Int, reach: Int): Match {
            var best = Match(x.toFloat(), y.toFloat(), -1.0)
            for (row in y - reach..y + reach) for (column in x - reach..x + reach) {
                if (column !in 0 until map.width || row !in 0 until map.height) continue
                val score = score(map, column, row)
                if (score > best.score) best = Match(column.toFloat(), row.toFloat(), score)
            }
            return best
        }

        /** The best [count] clearly separate places on the whole map. */
        fun peaks(map: Lines, count: Int): List<Match> {
            // At least three quarters of the minimap's width and height must be on the picture.
            val margin = size / 4
            val all = ArrayList<Match>()
            for (y in margin until map.height - margin) for (x in margin until map.width - margin) {
                all += Match(x.toFloat(), y.toFloat(), score(map, x, y))
            }
            all.sortByDescending { it.score }
            val found = ArrayList<Match>()
            for (match in all) {
                if (found.none { abs(it.x - match.x) <= APART && abs(it.y - match.y) <= APART }) found += match
                if (found.size == count) break
            }
            return found
        }
    }

    private companion object {
        const val FINE_WIDTH = 640
        const val COARSE_WIDTH = 320
        /** The minimap's radius as a part of the screen height. */
        const val MINIMAP_RADIUS = 0.085f
        val RING = 0.36..0.88
        const val MIN_ZOOM = 1.0
        const val MAX_ZOOM = 5.0
        /** Matching survives a zoom that is about 3% off. */
        const val ZOOM_STEP = 1.02
        const val CENTER_SLACK = 5
        const val APART = 6
        const val MAX_EDGE = 64f
        const val MIN_SCORE = 0.4
        const val MIN_LEAD = 0.15

        /** Average brightness of each output pixel's area; parts outside the frame repeat its border. */
        fun shrink(
            frame: ColorFrame, left: Float, top: Float, width: Float, height: Float, outWidth: Int, outHeight: Int,
        ): FloatArray {
            val samples = maxOf(1, (width / outWidth).roundToInt())
            return FloatArray(outWidth * outHeight) { index ->
                var sum = 0f
                for (v in 0 until samples) for (u in 0 until samples) {
                    val x = left + (index % outWidth + (u + 0.5f) / samples) * width / outWidth - 0.5f
                    val y = top + (index / outWidth + (v + 0.5f) / samples) * height / outHeight - 0.5f
                    sum += brightness(frame, x, y)
                }
                sum / (samples * samples)
            }
        }

        fun brightness(frame: ColorFrame, x: Float, y: Float): Float {
            val cx = x.coerceIn(0f, frame.width - 1f)
            val cy = y.coerceIn(0f, frame.height - 1f)
            val x0 = cx.toInt()
            val y0 = cy.toInt()
            val x1 = minOf(x0 + 1, frame.width - 1)
            val y1 = minOf(y0 + 1, frame.height - 1)
            val fx = cx - x0
            val fy = cy - y0
            fun at(column: Int, row: Int): Float {
                val p = frame.pixels[row * frame.width + column]
                return 0.299f * (p shr 16 and 0xff) + 0.587f * (p shr 8 and 0xff) + 0.114f * (p and 0xff)
            }
            return (at(x0, y0) * (1 - fx) + at(x1, y0) * fx) * (1 - fy) + (at(x0, y1) * (1 - fx) + at(x1, y1) * fx) * fy
        }
    }
}
