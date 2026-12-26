package com.jh.wuwa.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/** Obstacles on the 100 m between the player and a mob in the north, measured from the player. */
class HuntCourseTest {
    private class Course(val name: String, val blocked: (Double, Double) -> Boolean)

    private val courses = buildList {
        for (length in listOf(30, 60, 100)) for (middle in listOf(-20, 0, 20)) {
            add(Course("wall $length at $middle") { x, y -> abs(y + 50) < 2 && abs(x - middle) < length / 2.0 })
        }
        for (depth in listOf(10, 25)) for (width in listOf(20, 40)) add(Course("dead end $width by $depth") { x, y ->
            (abs(y + 60) < 2 && abs(x) < width / 2.0) || (abs(abs(x) - width / 2.0) < 2 && y in -60.0..-60.0 + depth)
        })
        for (seed in 1..15) {
            val random = Random(seed)
            val rocks = List(9) { Triple(random.nextInt(-45, 45), random.nextInt(-88, -12), random.nextInt(4, 13)) }
            add(Course("rocks $seed") { x, y -> rocks.any { (rx, ry, r) -> hypot(x - rx, y - ry) < r } })
        }
        for (gap in listOf(-45, -25, 0, 25, 45)) add(Course("gap at $gap") { x, y -> abs(y + 50) < 2 && abs(x - gap) > 5 && abs(x) < 90 })
        for (shift in listOf(12, 25)) add(Course("two walls $shift") { x, y ->
            (abs(y + 35) < 2 && x > -shift && x < 70) || (abs(y + 65) < 2 && x < shift && x > -70)
        })
    }

    @Test
    fun mostObstaclesAreWalkedAround() {
        val missed = mutableListOf<String>()
        for (latency in listOf(100L, 1_200L)) for (course in courses) {
            val camp = Place(1_000, -5_100)
            val world = HuntWorld(1_000.0, -5_000.0, listOf(Place(1_000, -4_997)), listOf(camp), blocked = { x, y -> course.blocked(x - 1_000, y + 5_000) })
            world.latencyMs = latency
            world.minimapCamera = true
            val program = HuntProgram("Zip Zap", "com.example.game", world.layout, listOf(camp), world.beacons, "attack*4, wait 200", 1)
            world.run(HuntRunner(program, world.now), 600_000)
            if (world.enemies.isNotEmpty()) missed += "${course.name} ($latency)"
        }
        assertTrue("missed ${missed.size}: $missed", missed.size <= 2)
    }

    /** Sends the player to a mob 100 m north over ground with a wide cliff half way. */
    private fun climb(camera: Double, cliff: Double, width: Int, overhang: Boolean): HuntWorld {
        val camp = Place(1_000, -5_100)
        val world = HuntWorld(1_000.0, -5_000.0, listOf(Place(1_000, -4_997)), listOf(camp))
        world.camera = camera
        world.drift = 0.0
        world.minimapCamera = true
        world.ground = { x, y -> if (y < -5_050 && (width == 0 || y > -5_060 && abs(x - 1_000) < width / 2)) cliff else 0.0 }
        world.overhang = { _, _ -> overhang }
        world.run(HuntRunner(HuntProgram("Zip Zap", "com.example.game", world.layout, listOf(camp), world.beacons, "attack*4, wait 200", 1), world.now), 600_000)
        return world
    }

    @Test
    fun aCliffIsClimbedWithoutLettingGo() {
        for (camera in listOf(0.0, 60.0, -75.0)) for (cliff in listOf(4.0, 12.0, 25.0)) {
            val world = climb(camera, cliff, 0, overhang = false)
            assertTrue("camera $camera, $cliff m: ${world.falls} falls", world.enemies.isEmpty() && world.falls == 0)
        }
    }

    /** The stamina runs out before the top, and the next try must not be at the same spot. */
    @Test
    fun aCliffTooHighToClimbIsWalkedAround() {
        for (camera in listOf(0.0, 60.0)) for (width in listOf(20, 50)) {
            val world = climb(camera, 60.0, width, overhang = false)
            assertTrue("camera $camera, $width m wide, ${world.falls} falls, at ${world.x},${world.y}", world.enemies.isEmpty())
        }
    }

    @Test
    fun anOverhangIsWalkedAround() {
        for (camera in listOf(0.0, 60.0)) for (width in listOf(20, 50)) {
            val world = climb(camera, 30.0, width, overhang = true)
            assertTrue("camera $camera, $width m wide, ${world.falls} falls, at ${world.x},${world.y}", world.enemies.isEmpty())
        }
    }
}
