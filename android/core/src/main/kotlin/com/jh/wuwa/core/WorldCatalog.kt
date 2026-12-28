package com.jh.wuwa.core

import kotlin.math.hypot

/** A place in the game world in metres, the numbers the game prints in the corner. North is -y. */
data class Place(val x: Int, val y: Int) {
    fun distanceTo(other: Place): Double = hypot((x - other.x).toDouble(), (y - other.y).toDouble())
}

enum class WorldKind(val title: String) { MATERIAL("Materials"), MOB("Mobs"), GATHER("Plants & ores"), CHEST("Chests") }

/** Something to farm. [picture] is a file name, or empty. A material has the names of its mobs in place of [chinese]. */
data class WorldEntry(
    val kind: WorldKind, val english: String, val chinese: String, val picture: String, val places: Map<Int, List<Place>>,
) {
    val title: String get() = english.ifEmpty { chinese }
}

/** Where everything worth farming and every fast travel beacon stands; see `tools/build_world.py` for the file. */
class WorldCatalog(val maps: Map<Int, String>, val beacons: Map<Int, List<Place>>, val entries: List<WorldEntry>) {
    /** What one map has of a [kind], or of every kind, whose English or Chinese name contains [search]. */
    fun on(map: Int, search: String = "", kind: WorldKind? = null): List<WorldEntry> {
        val name = search.trim().replace(GRADE, "")
        return entries.filter {
            map in it.places && (kind == null || it.kind == kind) && (it.english.contains(name, ignoreCase = true) || it.chinese.contains(name, ignoreCase = true))
        }.sortedBy { it.title }
    }

    /**
     * The map the player is most likely on. Maps use overlapping coordinates, so the one [used] last
     * wins as long as it has a beacon near.
     */
    fun likelyMap(reading: Triple<Int, Int, Int>, used: Int): Int {
        fun away(map: Int) = beacons[map].orEmpty()
            .minOfOrNull { it.distanceTo(PlayerCoordinates.near(it, reading.first, reading.second)) } ?: Double.MAX_VALUE
        return if (away(used) <= HuntPlanner.MAX_WALK) used else maps.keys.minByOrNull(::away) ?: used
    }

    companion object {
        /** Players look for "FF Mech Core", but every grade drops from the same mobs. */
        private val GRADE = Regex("^(LF|MF|HF|FF)\\s+", RegexOption.IGNORE_CASE)

        /** Each of [materials] is a name and the English names of the mobs that drop it, tab separated. */
        fun parse(lines: Sequence<String>, materials: Sequence<String> = emptySequence()): WorldCatalog {
            val maps = LinkedHashMap<Int, String>()
            val beacons = LinkedHashMap<Int, MutableList<Place>>()
            val entries = mutableListOf<WorldEntry>()
            var places = LinkedHashMap<Int, List<Place>>()
            lines.filter { it.isNotEmpty() }.forEach { line ->
                val cells = line.split('\t')
                when (cells[0]) {
                    "map" -> maps[cells[1].toInt()] = cells[2]
                    "beacon" -> beacons.getOrPut(cells[1].toInt()) { mutableListOf() } += Place(cells[2].toInt(), cells[3].toInt())
                    "mob", "gather", "chest" -> {
                        places = LinkedHashMap()
                        entries += WorldEntry(WorldKind.valueOf(cells[0].uppercase()), cells[1], cells[2], cells[3], places)
                    }
                    "at" -> places[cells[1].toInt()] = cells.drop(2).chunked(2) { Place(it[0].toInt(), it[1].toInt()) }
                    else -> throw IllegalArgumentException("Unknown line in the world list: ${cells[0]}")
                }
            }
            val mobs = entries.filter { it.kind == WorldKind.MOB }
            materials.filter { it.isNotEmpty() }.forEach { line ->
                val cells = line.split('\t')
                val from = mobs.filter { it.english in cells.drop(1) }
                if (from.isEmpty()) return@forEach
                val all = from.flatMap { it.places.keys }.distinct()
                    .associateWith { map -> from.flatMap { it.places[map].orEmpty() }.distinct() }
                entries += WorldEntry(WorldKind.MATERIAL, cells[0], from.joinToString { it.title }, from.first().picture, all)
            }
            return WorldCatalog(maps, beacons, entries)
        }
    }
}

/** Where to go next. Without a [beacon] the whole way is walked. */
data class Leg(val camp: Place, val beacon: Place?)

object HuntPlanner {
    const val CAMP_RADIUS = 20.0
    /** Longer walks rarely end at the mob, because nothing shows what is in between. */
    const val MAX_WALK = 600.0
    private const val WALK_SPEED = 2.0
    private const val TRAVEL_SECONDS = 25.0
    /** Every 350 m of map takes one more drag. */
    private const val PAN_SPEED = 200.0

    /** Mobs standing together are one stop. Each camp is one of its own places, never a point between them. */
    fun camps(places: List<Place>, radius: Double = CAMP_RADIUS): List<Place> {
        val all = places.distinct()
        val near = all.associateWith { place -> all.filter { it.distanceTo(place) <= radius } }
        val left = near.mapValuesTo(LinkedHashMap()) { it.value.size }
        val camps = mutableListOf<Place>()
        while (left.isNotEmpty()) {
            val center = left.maxByOrNull { it.value }!!.key
            camps += center
            near.getValue(center).filter { left.remove(it) != null }
                .forEach { gone -> near.getValue(gone).forEach { left.computeIfPresent(it) { _, count -> count - 1 } } }
        }
        return camps
    }

    /**
     * The quickest camp to reach, or null when none is within walking distance of anything.
     * Long walks are the part that fails, at walls and cliffs, so a beacon next to a camp is worth a detour.
     */
    fun next(here: Place, camps: Collection<Place>, beacons: Collection<Place>): Leg? = camps.flatMap { camp ->
        val near = beacons.minByOrNull { it.distanceTo(camp) }
        listOfNotNull(Leg(camp, null), near?.let { Leg(camp, it) })
    }.filter { it.walk(here) <= MAX_WALK }.minByOrNull { leg ->
        leg.walk(here) / WALK_SPEED + (leg.beacon?.let { TRAVEL_SECONDS + it.distanceTo(here) / PAN_SPEED } ?: 0.0)
    }

    private fun Leg.walk(here: Place) = camp.distanceTo(beacon ?: here)
}
