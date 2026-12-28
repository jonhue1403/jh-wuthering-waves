package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class HuntPartsTest {
    /** Lines as the phone's recognition really returned them. */
    @Test
    fun readsCoordinatesAsPrinted() {
        fun parse(text: String) = PlayerCoordinates.parse(text)
        assertEquals(Triple(81, -5213, 333), parse("81,-5213,333  2026-12-25 08:06:07+8  HD"))
        assertEquals(Triple(731, -5152, 472), parse("731,-5152,4722026-12-2512:49:31+8 HD"))
        assertEquals(Triple(0, 5, 3), parse("0,5,32026-12"))
        assertEquals(Triple(102, -5135, 428), parse("102-5135,428"))
        assertEquals(Triple(81, 5213, 333), parse("81.5213.3332026-12-2508:09:26+8HD"))
        assertEquals(Triple(-641, -4976, 379), parse("-641,-4976,379"))
        for (bad in listOf("", "91,-5132429", "102,5135428", "HD", "2026-12-25 08:06", "1,2,3,4", "1234567,5,6")) assertNull(bad, parse(bad))
    }

    @Test
    fun lostSignsAreRestored() {
        assertEquals(Place(-20, -5100), PlayerCoordinates.near(Place(-15, -5090), 20, 5100))
        assertEquals(Place(20, -5100), PlayerCoordinates.near(Place(15, -5090), 20, 5100))
        // A printed minus is never dropped.
        assertEquals(Place(-20, 5), PlayerCoordinates.near(Place(20, 5), -20, 5))
        val known = listOf(Place(100, -5132))
        assertEquals(Place(81, -5213), PlayerCoordinates.first(listOf(Triple(81, 5213, 3), Triple(81, -5213, 3)), known))
        assertEquals(Place(81, -5213), PlayerCoordinates.first(listOf(Triple(81, 5213, 3), Triple(81, 5213, 3)), known))
        assertEquals(Place(81, 5213), PlayerCoordinates.first(listOf(Triple(81, 5213, 3), Triple(81, 5213, 3)), listOf(Place(0, 5000))))
        assertNull(PlayerCoordinates.first(listOf(Triple(500, 1, 3), Triple(81, 5213, 3)), known))
    }

    @Test
    fun findsEnemyBarsAndIgnoresOtherReds() {
        val pixels = IntArray(1280 * 576) { 0xFF406050.toInt() }
        fun fill(left: Int, top: Int, width: Int, height: Int, color: Long) {
            for (y in top until top + height) for (x in left until left + width) pixels[y * 1280 + x] = color.toInt()
        }
        fun look() = HealthBars.find(ColorFrame(1280, 576, pixels.copyOf(), 7))
        assertEquals(0, look().bars.size)
        fill(475, 251, 98, 5, 0xFFCF4B3C)
        fill(680, 235, 80, 4, 0xFFCF4B3C)
        fill(300, 300, 60, 60, 0xFFCF4B3C) // A red wall.
        fill(900, 300, 60, 4, 0xFFFF3020) // Another red.
        fill(560, 540, 80, 4, 0xFFC52B29) // The player's own bar.
        fill(200, 120, 226, 5, 0xFFCF4B3C) // Right in front of the camera.
        val seen = look()
        assertEquals(3, seen.bars.size)
        assertEquals(200 / 1280f, seen.bars.maxByOrNull { it.right - it.left }!!.left, 0.002f)
        assertTrue(seen.lowHealth)
        fill(560, 540, 80, 4, 0xFFF0F0F0)
        assertFalse(look().lowHealth)
    }

    @Test
    fun measuresHowFarTheMapMoved() {
        fun map(dx: Int, dy: Int) = GrayFrame(
            720, 324,
            ByteArray(720 * 324) {
                val x = Math.floorDiv(it % 720 - dx, 7)
                val y = Math.floorDiv(it / 720 - dy, 7)
                var hash = x * 73_856_093 xor y * 19_349_663
                hash = (hash xor (hash ushr 13)) * 1_274_126_177
                (60 + (hash ushr 24) / 2).toByte()
            }, 1,
        )
        val before = map(0, 0)
        for ((dx, dy) in listOf(0 to 0, 150 to -40, -158 to 120, 60 to 0, 201 to 3)) {
            val moved = MapShift.measure(before, map(dx, dy), if (dx == 60) 0.2f else if (dx == 201) 0.22f else dx / 720f, dy / 324f)!!
            assertTrue("$dx $dy got $moved", abs(moved.first * 720 - dx) <= 1 && abs(moved.second * 324 - dy) <= 1)
        }
        val other = GrayFrame(720, 324, ByteArray(720 * 324) { ((it * 31) xor (it / 7)).toByte() }, 1)
        assertNull(MapShift.measure(before, other, 0.1f, 0f))
    }

    @Test
    fun mobsAreGroupedIntoCampsAndTheQuickestIsNext() {
        val camp = listOf(Place(0, 0), Place(5, 5), Place(-8, 3))
        assertEquals(1, HuntPlanner.camps(camp).size)
        assertTrue(HuntPlanner.camps(camp).single() in camp)
        assertEquals(2, HuntPlanner.camps(camp + Place(200, 0)).size)
        val here = Place(0, 60)
        assertEquals(Leg(Place(0, 0), null), HuntPlanner.next(here, listOf(Place(0, 0), Place(3000, 0)), listOf(Place(3010, 0))))
        assertEquals(Leg(Place(3000, 0), Place(3010, 0)), HuntPlanner.next(here, listOf(Place(3000, 0)), listOf(Place(3010, 0))))
        assertNull(HuntPlanner.next(here, listOf(Place(3000, 0)), listOf(Place(0, 0))))
        // Next to a beacon beats a long walk.
        assertEquals(Place(900, 100), HuntPlanner.next(here, listOf(Place(180, 100), Place(900, 100)), listOf(Place(905, 100)))!!.camp)
    }

    @Test
    fun theWorldListIsReadAndSearched() {
        val catalog = WorldCatalog.parse(
            sequenceOf(
                "map\t906\tLahai-Roi", "beacon\t906\t100\t-5132", "mob\tZip Zap\t噼啪啪\ta.webp", "at\t906\t-1034\t-5420\t5\t6",
                "gather\t\t无名\t", "at\t8\t1\t2", "chest\tBox\t箱\t", "at\t906\t7\t8", "",
            ),
        )
        assertEquals("Lahai-Roi", catalog.maps[906])
        assertEquals(listOf(Place(100, -5132)), catalog.beacons[906])
        assertEquals(listOf(Place(-1034, -5420), Place(5, 6)), catalog.on(906, "zip").single().places[906])
        assertEquals("无名", catalog.on(8, "名").single().title)
        assertTrue(catalog.on(906, "wolf").isEmpty())
        assertEquals(listOf("Box", "Zip Zap"), catalog.on(906).map { it.title })
        assertEquals(listOf("Zip Zap"), catalog.on(906, kind = WorldKind.MOB).map { it.title })
        assertEquals("a.webp", catalog.on(906, "zip").single().picture)
    }

    @Test
    fun aMaterialStandsForEveryMobThatDropsIt() {
        val catalog = WorldCatalog.parse(
            sequenceOf("map\t906\tLahai-Roi", "mob\tZip Zap\t噼\ta.webp", "at\t906\t1\t2\t3\t4", "mob\tZig Zag\t啪\tb.webp", "at\t906\t3\t4", "at\t8\t5\t6"),
            sequenceOf("Mech Core\tZig Zag\tZip Zap\tUnknown Mob", "Lost Core\tUnknown Mob"),
        )
        val core = catalog.on(906, "FF mech core").single()
        assertEquals(WorldKind.MATERIAL, core.kind)
        assertEquals(mapOf(906 to listOf(Place(1, 2), Place(3, 4)), 8 to listOf(Place(5, 6))), core.places)
        assertEquals(listOf("Mech Core", "Zip Zap"), catalog.on(906, "zip").map { it.title })
        assertEquals("Mech Core", catalog.on(906, kind = WorldKind.MATERIAL).single().title)
    }

    @Test
    fun theMapIsGuessedFromTheNearestBeacon() {
        val catalog = WorldCatalog(
            mapOf(8 to "Main", 906 to "Lahai-Roi"), mapOf(8 to listOf(Place(90, -5000), Place(12454, -5677)), 906 to listOf(Place(100, -5132))), emptyList(),
        )
        assertEquals(8, catalog.likelyMap(Triple(12570, 5363, 403), 906))
        assertEquals(906, catalog.likelyMap(Triple(90, -5010, 403), 906))
    }

    @Test
    fun theCameraDirectionComesFromTheLighterWedgeOnTheMinimap() {
        fun look(wedge: Int?) = MinimapCamera.read(1224) { x, y ->
            val angle = Math.toDegrees(kotlin.math.atan2(x - 300.0, 153.0 - y))
            val road = if (x in 330..336) 60 else 0
            90 + road + if (wedge != null && kotlin.math.abs(Math.IEEEremainder(angle - wedge, 360.0)) < 34) 30 else 0
        }
        for (wedge in 0 until 360 step 30) assertEquals(0.0, Math.IEEEremainder(look(wedge)!! - wedge, 360.0), 4.0)
        assertNull(look(null))
    }
}
