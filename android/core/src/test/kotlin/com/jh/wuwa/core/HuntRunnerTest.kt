package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HuntRunnerTest {
    private val rotation = "attack*4, wait 200"

    private fun hunt(world: HuntWorld, places: List<Place>, stops: Int = places.size, beacons: List<Place> = world.beacons, prompt: TextQuery? = null): HuntRunner {
        val program = HuntProgram("Zip Zap", "com.example.game", world.layout, places, beacons, rotation, stops, prompt = prompt)
        return HuntRunner(program, world.now).also { world.run(it) }
    }

    @Test
    fun walksToANearbyMobWithAnyCameraDirectionAndFightsIt() {
        val spot = Place(60, -5160)
        for (camera in listOf(0.0, 90.0, 180.0, -120.0)) {
            val world = HuntWorld(100.0, -5135.0, listOf(Place(900, -5132)), listOf(spot, Place(64, -5158))).apply { this.camera = camera }
            val runner = hunt(world, listOf(spot, Place(64, -5158)), stops = 1)
            assertEquals("camera $camera", "Hunt finished: 1 cleared, 0 empty, 0 not reached", runner.message)
            assertTrue(world.enemies.isEmpty())
            assertEquals(0, world.travels)
        }
    }

    @Test
    fun slowReadingOnAHotPhoneStillWalksAndFights() {
        val spot = Place(60, -5160)
        val world = HuntWorld(100.0, -5135.0, emptyList(), listOf(spot)).apply { latencyMs = 2_600 }
        assertEquals("Hunt finished: 1 cleared, 0 empty, 0 not reached", hunt(world, listOf(spot)).message)
    }

    @Test
    fun travelsAcrossTheWholeWorld() {
        val spot = Place(1540, 13_470)
        // At sea the drags cannot be measured, so the beacon ends up to 200 pixels above or below the expected point.
        for (gain in listOf(1.032, 1.023, 1.041)) {
            val world = HuntWorld(100.0, -5135.0, listOf(Place(1500, 13_500)), listOf(spot)).apply { sea = -3000..6000; dragGain = gain }
            assertEquals("Hunt finished: 1 cleared, 0 empty, 0 not reached", hunt(world, listOf(spot)).message)
        }
    }

    @Test
    fun travelsToABeaconOffTheScreenThenWalks() {
        val beacon = Place(1500, -4300)
        val spot = Place(1540, -4330)
        val world = HuntWorld(100.0, -5135.0, listOf(Place(110, -5130), beacon), listOf(spot))
        val runner = hunt(world, listOf(spot))
        assertEquals("Hunt finished: 1 cleared, 0 empty, 0 not reached", runner.message)
        assertEquals(1, world.travels)
        assertTrue("drags ${world.drags}", world.drags in 2..12)
        assertEquals(0, world.backs)
    }

    @Test
    fun aMapLeftAtAnotherZoomIsMeasured() {
        val beacon = Place(800, -5300)
        val spot = Place(820, -5310)
        for ((zoom, size) in listOf(2.1 to 1.0, 3.6 to 1.0, 2.69 to 2.0, 3.0 to 2.0)) {
            val world = HuntWorld(100.0, -5135.0, listOf(beacon), listOf(spot), zoom).apply { minimapSize = size }
            assertEquals("zoom $zoom size $size", "Hunt finished: 1 cleared, 0 empty, 0 not reached", hunt(world, listOf(spot)).message)
        }
    }

    @Test
    fun aLockedBeaconIsLeftForTheNextOne() {
        val locked = Place(800, -5300)
        val open = Place(700, -5200)
        val spot = Place(820, -5310)
        val world = HuntWorld(100.0, -5135.0, listOf(locked, open), listOf(spot)).apply { this.locked = listOf(locked) }
        assertEquals("Hunt finished: 1 cleared, 0 empty, 0 not reached", hunt(world, listOf(spot)).message)
        assertEquals(1, world.travels)
        assertEquals(2, world.backs)
        assertEquals(0, world.backsInWorld)
    }

    @Test
    fun goesAroundAWall() {
        val spot = Place(100, -5200)
        val world = HuntWorld(100.0, -5135.0, listOf(Place(900, -5132)), listOf(spot), blocked = { x, y -> y in -5165.0..-5160.0 && x in 92.0..108.0 })
        assertEquals("Hunt finished: 1 cleared, 0 empty, 0 not reached", hunt(world, listOf(spot)).message)
    }

    @Test
    fun aPlaceBehindACliffIsSkippedAndTheNextOneIsTried() {
        val closed = Place(100, -5200)
        val open = Place(100, -5050)
        val world = HuntWorld(100.0, -5135.0, listOf(Place(900, -5132)), listOf(open), blocked = { _, y -> y < -5150 })
        assertEquals("Hunt finished: 1 cleared, 0 empty, 1 not reached", hunt(world, listOf(closed, open)).message)
    }

    @Test
    fun anEmptyPlaceIsCountedAsEmptyAfterLookingAllAround() {
        val spot = Place(60, -5160)
        val world = HuntWorld(100.0, -5135.0, listOf(Place(900, -5132)))
        assertEquals("Hunt finished: 0 cleared, 1 empty, 0 not reached", hunt(world, listOf(spot)).message)
    }

    @Test
    fun lostMinusSignsAndMisreadDigitsDoNotLeadAstray() {
        val spot = Place(-40, -5160)
        var count = 0
        val world = HuntWorld(60.0, -5135.0, listOf(Place(900, -5132)), listOf(spot)).apply {
            print = { text ->
                count++
                when {
                    count % 5 == 0 -> text.replace(",-5", ",-6") // A wrong digit.
                    count % 7 == 0 -> text.replace(",", "")
                    count % 2 == 0 -> text.replace("-", "")
                    else -> text
                }
            }
        }
        assertEquals("Hunt finished: 1 cleared, 0 empty, 0 not reached", hunt(world, listOf(spot)).message)
    }

    @Test
    fun aDroppedEchoIsPickedUp() {
        val spot = Place(60, -5160)
        val world = HuntWorld(100.0, -5135.0, listOf(Place(900, -5132)), listOf(spot)).apply { echoes = 1 }
        assertEquals("Hunt finished: 1 cleared, 0 empty, 0 not reached", hunt(world, listOf(spot)).message)
        assertEquals(0, world.echoes)
    }

    @Test
    fun aDroppedEchoIsPickedUpOnAHotPhone() {
        val spot = Place(60, -5160)
        for (dropped in listOf(1, 0)) {
            val world = HuntWorld(100.0, -5135.0, listOf(Place(900, -5132)), listOf(spot)).apply { echoes = dropped; slowEcho = 5_600; latencyMs = 1_500 }
            assertEquals("Hunt finished: 1 cleared, 0 empty, 0 not reached", hunt(world, listOf(spot)).message)
            assertEquals(0, world.echoes)
            assertTrue("took ${world.now}", world.now < 180_000)
        }
    }

    @Test
    fun lowHealthSwitchesCharacterFirst() {
        val spot = Place(60, -5160)
        val world = HuntWorld(66.0, -5155.0, listOf(Place(900, -5132)), listOf(spot)).apply { attacksUntilLow = 1 }
        assertEquals("Hunt finished: 1 cleared, 0 empty, 0 not reached", hunt(world, listOf(spot)).message)
        assertEquals(1, world.switches)
        assertEquals(0, world.travels)
    }

    @Test
    fun aTeamThatStaysLowTravelsToABeaconAndComesBack() {
        val spot = Place(60, -5160)
        val world = HuntWorld(66.0, -5155.0, listOf(Place(110, -5130)), listOf(spot)).apply { attacksUntilLow = 1; switchesUntilHealthy = 99 }
        world.enemies.single().let { world.enemies[0] = HuntWorld.Enemy(it.x, it.y, 80) }
        assertEquals("Hunt finished: 1 cleared, 0 empty, 0 not reached", hunt(world, listOf(spot)).message)
        assertEquals(1, world.travels)
    }

    @Test
    fun beaconsThatAreNotThereStopTheHuntWithTheMapClosed() {
        val beacons = List(5) { Place(500 + it * 40, -5100) }
        val world = HuntWorld(100.0, -5135.0, beacons).apply { missingBeacons = true }
        val runner = hunt(world, listOf(Place(700, -4900)))
        assertTrue(runner.message, "Check that you chose the map you are on" in runner.message)
        assertEquals(0, world.backsInWorld)
        assertEquals(0, world.travels)
    }

    @Test
    fun missingCoordinatesStopTheHunt() {
        val spot = Place(60, -5400)
        val world = HuntWorld(100.0, -5135.0, listOf(Place(900, -5132)), listOf(spot)).apply {
            var reads = 0
            script = { if (++reads > 150) it.hudHidden = true }
        }
        val runner = hunt(world, listOf(spot))
        assertTrue(runner.message, runner.message.startsWith("The coordinates disappeared"))
        assertFalse(world.mapOpen)
        // Whatever covered the world must not be tapped.
        assertTrue("${world.touchesWhileHidden}", world.touchesWhileHidden <= 5)
    }

    @Test
    fun slowRecognitionStillFindsTheWay() {
        val spot = Place(60, -5280)
        for (latency in listOf(600L, 1_200L)) for (camera in listOf(0.0, 45.0, 90.0, 135.0, 180.0, -90.0)) {
            val world = HuntWorld(100.0, -5135.0, listOf(Place(900, -5132)), listOf(spot)).apply { latencyMs = latency; this.camera = camera }
            assertEquals("latency $latency camera $camera", "Hunt finished: 1 cleared, 0 empty, 0 not reached", hunt(world, listOf(spot)).message)
        }
    }

    @Test
    fun aDefeatIsNotCountedAsCleared() {
        val spot = Place(60, -5160)
        val world = HuntWorld(66.0, -5155.0, listOf(Place(110, -5130)), listOf(spot)).apply {
            script = { if (it.attacks > 0) { it.hudHidden = true; it.enemies.clear() } }
        }
        val runner = hunt(world, listOf(spot))
        assertTrue(runner.message, runner.message.endsWith("0 cleared, 0 empty, 0 not reached"))
        assertTrue("${world.touchesWhileHidden}", world.touchesWhileHidden <= 5)
    }

    @Test
    fun aFightOnTheWayDoesNotCountAsTheCamp() {
        val spot = Place(60, -5400)
        val world = HuntWorld(100.0, -5135.0, listOf(Place(900, -5132)), listOf(spot, Place(90, -5230))).apply {
            script = { if (it.y < -5215 && it.switches == 0) it.lowHealth = true }
        }
        assertEquals("Hunt finished: 1 cleared, 0 empty, 0 not reached", hunt(world, listOf(spot)).message)
        assertTrue(world.enemies.isEmpty())
    }

    @Test
    fun aLostMinusSignWhileStandingStillKeepsThePlace() {
        val beacon = Place(1000, -5100)
        val spots = listOf(Place(-300, -5160), Place(1020, -5110))
        val world = HuntWorld(-290.0, -5150.0, listOf(beacon), spots)
        world.script = { if (it.enemies.size == 1) it.print = { text -> text.removePrefix("-") } }
        assertEquals("Hunt finished: 2 cleared, 0 empty, 0 not reached", hunt(world, spots).message)
        assertEquals(1, world.travels)
    }

    @Test
    fun stopsAfterTheChosenNumberOfPlaces() {
        val spots = List(6) { Place(100 + it * 50, -5200) }
        val world = HuntWorld(100.0, -5135.0, listOf(Place(900, -9000)), spots)
        assertEquals("Hunt finished: 2 cleared, 0 empty, 0 not reached", hunt(world, spots, stops = 2).message)
    }

    @Test
    fun aPlaceTooFarFromEverythingIsReported() {
        val world = HuntWorld(100.0, -5135.0, listOf(Place(110, -5130)))
        assertEquals("No place of Zip Zap is close enough to a beacon or to you", hunt(world, listOf(Place(3000, -5000))).message)
    }

    @Test
    fun collectsEachPlantAndTapsNothingElse() {
        val plants = listOf(Place(60, -5160), Place(66, -5164), Place(30, -5200))
        for (latency in listOf(300L, 900L)) {
            val world = HuntWorld(100.0, -5135.0, listOf(Place(900, -5132))).apply { items = plants.toMutableList(); latencyMs = latency }
            // One of the listed places has nothing.
            val runner = hunt(world, plants + Place(10, -5150), prompt = TextQuery("Pearl Leaf|珍珠草"))
            assertEquals("Hunt finished: 3 collected, 1 not there, 0 not reached", runner.message)
            assertTrue(world.items.isEmpty())
            assertEquals(0, world.wrongTaps)
        }
    }

    private fun collect(world: HuntWorld, places: List<Place> = world.items.toList()) = hunt(world, places, prompt = TextQuery("Pearl Leaf")).message

    @Test
    fun startsNextToAPlantWhicheverWayTheCameraLooks() {
        for (angle in listOf(0.0, 45.0, 90.0, 180.0, -90.0)) for (latency in listOf(100L, 900L)) {
            val world = HuntWorld(60.0, -5160.0, emptyList()).apply { camera = angle; latencyMs = latency; items = mutableListOf(Place(62, -5162), Place(67, -5165), Place(61, -5170)) }
            assertEquals("camera $angle, latency $latency", "Hunt finished: 3 collected, 0 not there, 0 not reached", collect(world))
        }
    }

    @Test
    fun aGroupOfPlantsIsCollectedCompletely() {
        val world = HuntWorld(100.0, -5135.0, emptyList()).apply { items = mutableListOf(Place(58, -5160), Place(60, -5160), Place(62, -5160)) }
        val message = collect(world)
        assertTrue(message, world.items.isEmpty() && message.contains(" 0 not there, 0 not reached"))
    }

    @Test
    fun aPlantTakenJustBeforeAnAttackStillCounts() {
        val world = HuntWorld(100.0, -5135.0, emptyList()).apply {
            items = mutableListOf(Place(60, -5160))
            onPick = { if (it.enemies.isEmpty()) it.enemies += HuntWorld.Enemy(it.x + 3, it.y + 3) }
        }
        assertEquals("Hunt finished: 1 collected, 0 not there, 0 not reached", collect(world))
    }

    @Test
    fun anOreIsBrokenBeforeItIsPickedUp() {
        val world = HuntWorld(100.0, -5135.0, emptyList()).apply { items = mutableListOf(Place(60, -5160)); swingsToBreak = 6 }
        assertEquals("Hunt finished: 1 collected, 0 not there, 0 not reached", collect(world))
    }

    @Test
    fun aHurtCharacterIsSwitchedWhileCollecting() {
        val world = HuntWorld(61.0, -5161.0, emptyList()).apply { items = mutableListOf(Place(60, -5160)); lowHealth = true }
        assertEquals("Hunt finished: 1 collected, 0 not there, 0 not reached", collect(world))
        assertEquals(1, world.switches)
    }

    @Test
    fun distantEnemiesAreLeftAloneWhileCollecting() {
        val world = HuntWorld(100.0, -5135.0, emptyList(), listOf(Place(50, -5178))).apply { items = mutableListOf(Place(60, -5160)) }
        assertEquals("Hunt finished: 1 collected, 0 not there, 0 not reached", collect(world))
        assertEquals(1, world.enemies.size)
        assertEquals(0, world.attacks)
    }

    @Test
    fun lateReadingsDuringDetoursAreStillPositions() {
        val spot = Place(60, -5160)
        val world = HuntWorld(100.0, -5100.0, emptyList(), listOf(spot), blocked = { x, y -> kotlin.math.hypot(x - 78, y + 5132) < 6 }).apply { latencyMs = 1_700 }
        val message = hunt(world, listOf(spot)).message
        assertTrue(message, message.startsWith("Hunt finished"))
    }

    @Test
    fun slowReadingOnAHotPhoneStillCollects() {
        val world = HuntWorld(100.0, -5135.0, emptyList()).apply { slowText = 2_600; latencyMs = 2_400; items = mutableListOf(Place(60, -5160)); swingsToBreak = 20 }
        assertEquals("Hunt finished: 1 collected, 0 not there, 0 not reached", collect(world))
    }

    @Test
    fun aButtonSeenOnTheWayIsUsedWhenTheMapPointIsOff() {
        val world = HuntWorld(68.0, -5160.0, emptyList()).apply { items = mutableListOf(Place(67, -5160)) }
        assertEquals("Hunt finished: 1 collected, 0 not there, 0 not reached", collect(world, listOf(Place(60, -5160))))
    }

    @Test
    fun aLockedChestIsLeftAlone() {
        val world = HuntWorld(100.0, -5135.0, emptyList()).apply { items = mutableListOf(Place(60, -5160)); itemsLocked = true }
        assertEquals("Hunt finished: 0 collected, 0 not there, 1 not reached", collect(world))
    }

    @Test
    fun nothingIsTappedInAPageThatAPickOpened() {
        val world = HuntWorld(100.0, -5135.0, emptyList()).apply { items = mutableListOf(Place(60, -5160)); itemsLocked = true; onPick = { it.hudHidden = true } }
        assertTrue(collect(world).startsWith("The coordinates disappeared"))
        assertEquals(0, world.touchesWhileHidden)
    }

    @Test
    fun anEnemyThatCannotBeKilledDoesNotTakeTheWholeHour() {
        val world = HuntWorld(100.0, -5135.0, emptyList()).apply {
            items = mutableListOf(Place(60, -5160)); barsFrom = 5.0
            enemies += HuntWorld.Enemy(70.0, -5160.0, 1_000_000)
        }
        val runner = hunt(world, world.items.toList(), prompt = TextQuery("Pearl Leaf"))
        assertTrue(runner.message, runner.message.startsWith("Hunt finished"))
    }

    @Test
    fun guardsAreFoughtBeforeTheirChestIsOpened() {
        val chest = Place(60, -5160)
        val world = HuntWorld(100.0, -5135.0, listOf(Place(900, -5132)), listOf(Place(61, -5161))).apply { items = mutableListOf(chest) }
        val runner = hunt(world, listOf(chest), prompt = TextQuery("Pearl Leaf"))
        assertEquals("Hunt finished: 1 collected, 0 not there, 0 not reached", runner.message)
        assertTrue(world.enemies.isEmpty() && world.items.isEmpty())
    }

    @Test
    fun aHuntNeedsItsControls() {
        val world = HuntWorld(0.0, 0.0, emptyList())
        val bare = world.layout.copy(points = world.layout.points - GameControl.MINIMAP)
        rejects { HuntProgram("Zip Zap", "com.example.game", bare, listOf(Place(1, 1)), emptyList(), rotation) }
        rejects { HuntProgram("Zip Zap", "com.example.game", world.layout, listOf(Place(1, 1)), emptyList(), "skill") }
        rejects { HuntProgram("Zip Zap", "com.example.game", world.layout, emptyList(), emptyList(), rotation) }
    }
}
