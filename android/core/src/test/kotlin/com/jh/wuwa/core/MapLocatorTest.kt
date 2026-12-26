package com.jh.wuwa.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Draws a made-up map, so no picture of anyone's game is needed. */
class MapLocatorTest {
    private val width = 1280
    private val height = 576
    private val minimap = NormalizedPoint(0.11f, 0.125f)

    /** Overlapping rectangles in world units; one unit is one minimap pixel. */
    private class World(seed: Int) {
        private val random = Random(seed)
        private val cells = IntArray(SIZE * SIZE) { 90 }

        init {
            repeat(1_600) {
                val left = random.nextInt(SIZE)
                val top = random.nextInt(SIZE)
                val shade = random.nextInt(50, 210)
                for (y in top until minOf(top + random.nextInt(8, 70), SIZE)) {
                    cells.fill(shade, y * SIZE + left, y * SIZE + minOf(left + 8 + shade % 60, SIZE))
                }
            }
        }

        fun at(x: Double, y: Double): Int = cells[(y.toInt() + SIZE / 2) * SIZE + x.toInt() + SIZE / 2]

        private companion object { const val SIZE = 1_400 }
    }

    private fun gray(value: Int) = (0xff shl 24) or (value shl 16) or (value shl 8) or value

    private fun mapScreen(world: World, x: Double, y: Double, zoom: Double) = ColorFrame(
        width, height,
        IntArray(width * height) {
            gray(world.at(x + (it % width - width / 2) / zoom, y + (it / width - height / 2) / zoom))
        }, 0,
    )

    /** The game world around the round minimap is noise, the minimap is darker and has an arrow. */
    private fun worldScreen(world: World, x: Double, y: Double, atMs: Long = 0): ColorFrame {
        val noise = Random(9)
        val radius = 0.085 * height
        return ColorFrame(width, height, IntArray(width * height) {
            val dx = it % width - minimap.x * width.toDouble()
            val dy = it / width - minimap.y * height.toDouble()
            val away = hypot(dx, dy)
            gray(if (away > radius) noise.nextInt(256) else if (away < 10) 250 else world.at(x + dx, y + dy) * 7 / 10)
        }, atMs)
    }

    private fun learned(world: World, zoom: Double) = MapLocator(minimap).also {
        it.read(worldScreen(world, 0.0, 0.0), MapPhase.REMEMBER_MINIMAP)
        val reading = it.read(mapScreen(world, 0.0, 0.0, zoom), MapPhase.LEARN_MAP)
        assertNotNull("score ${reading.score}", reading.point)
        assertEquals(zoom, reading.zoom, zoom * 0.03)
    }

    @Test
    fun learnsTheZoomAndFollowsThePlayer() {
        val world = World(1)
        for (zoom in listOf(1.6, 2.667)) {
            val locator = learned(world, zoom)
            for ((x, y) in listOf(0.0 to 0.0, 60.0 to -25.0, -90.0 to 40.0)) {
                val reading = locator.read(worldScreen(world, x, y, 7), MapPhase.LOCATE)
                val point = requireNotNull(reading.point) { "zoom $zoom at $x,$y scored ${reading.score}" }
                assertEquals(width / 2 + x * zoom, point.x * width.toDouble(), 4.0)
                assertEquals(height / 2 + y * zoom, point.y * height.toDouble(), 4.0)
                assertEquals(7, reading.capturedAtMs)
            }
        }
    }

    @Test
    fun followsThePlayerNearTheEdgeOfThePicture() {
        val world = World(2)
        val y = 75.0 // The minimap reaches about 40 map pixels beyond the bottom of the picture.
        val point = learned(world, 2.667).read(worldScreen(world, 0.0, y), MapPhase.LOCATE).point
        assertEquals(height / 2 + y * 2.667, requireNotNull(point).y * height.toDouble(), 4.0)
    }

    @Test
    fun aMinimapFromSomewhereElseIsRefused() {
        val locator = learned(World(3), 2.667)
        locator.read(worldScreen(World(4), 0.0, 0.0), MapPhase.LOCATE).let { assertNull("score ${it.score} at ${it.point}", it.point) }
        // A place far outside the learned picture.
        assertNull(locator.read(worldScreen(World(3), 600.0, 300.0), MapPhase.LOCATE).point)
        val blank = ColorFrame(width, height, IntArray(width * height) { gray(80) }, 0)
        assertNull(locator.read(blank, MapPhase.LOCATE).point)
    }

    @Test
    fun aScreenThatIsNotThisMapIsNotLearned() {
        val locator = MapLocator(minimap)
        val here = worldScreen(World(5), 0.0, 0.0)
        assertNull("no minimap yet", locator.read(here, MapPhase.LEARN_MAP).point)
        locator.read(here, MapPhase.REMEMBER_MINIMAP)
        assertNull("map not open yet", locator.read(here, MapPhase.LEARN_MAP).point)
        assertNull("other map", locator.read(mapScreen(World(6), 0.0, 0.0, 2.667), MapPhase.LEARN_MAP).point)
        assertNull("nothing learned", locator.read(here, MapPhase.LOCATE).point)
    }

    @Test
    fun aRoughlyPlacedMinimapStillWorks() {
        val world = World(7)
        val locator = MapLocator(NormalizedPoint(minimap.x + 3f / width, minimap.y - 3f / height))
        locator.read(worldScreen(world, 0.0, 0.0), MapPhase.REMEMBER_MINIMAP)
        assertNotNull(locator.read(mapScreen(world, 0.0, 0.0, 2.667), MapPhase.LEARN_MAP).point)
        val point = requireNotNull(locator.read(worldScreen(world, 40.0, 0.0), MapPhase.LOCATE).point)
        assertEquals(0f, abs(point.x * width - (width / 2 + 40 * 2.667f)), 12f)
    }
}
