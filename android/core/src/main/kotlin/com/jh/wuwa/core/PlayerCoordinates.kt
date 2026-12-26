package com.jh.wuwa.core

import kotlin.math.abs

/** What the corner of the screen said. Parsed later, because a lost minus sign needs context. */
data class PositionReading(val text: String, val capturedAtMs: Long, val camera: Double? = null)

/**
 * Reads the player's position from the line the game prints bottom left, such as
 * `81,-5213,333  2026-12-25 08:06:07+8  HD`. On a bright background recognition can lose a minus
 * sign or a comma, but it does not invent them.
 */
object PlayerCoordinates {
    /** x, y and height in metres exactly as printed, or null when the text is not three clear numbers. */
    fun parse(text: String): Triple<Int, Int, Int>? {
        val numbers = NUMBER.findAll(DATE.find(text)?.let { text.substring(0, it.range.first) } ?: text)
            .map { it.value }.toList()
        if (numbers.size != 3 || numbers.any { it.length > 6 }) return null
        return Triple(numbers[0].toInt(), numbers[1].toInt(), numbers[2].toInt())
    }

    /** Restores lost minus signs by choosing the place closest to where the player should be. */
    fun near(expected: Place, x: Int, y: Int): Place = signs(x, y).minByOrNull { it.distanceTo(expected) }!!

    /**
     * The first position, from several readings of a standing player. A sign that any reading
     * showed is real. If none did, [known] places decide: nobody stands kilometres from all of them.
     */
    fun first(readings: List<Triple<Int, Int, Int>>, known: Collection<Place>): Place? {
        val last = readings.lastOrNull() ?: return null
        val steady = readings.filter { near(it.first, last.first) && near(it.second, last.second) }
        if (steady.size < 2) return null
        val shown = Place(
            if (steady.any { it.first < 0 }) -abs(last.first) else last.first,
            if (steady.any { it.second < 0 }) -abs(last.second) else last.second,
        )
        fun gap(place: Place) = known.minOfOrNull { it.distanceTo(place) } ?: 0.0
        if (gap(shown) <= FAR) return shown
        return signs(shown.x, shown.y).minByOrNull(::gap)!!.takeIf { gap(it) <= FAR } ?: shown
    }

    private fun near(a: Int, b: Int) = abs(abs(a) - abs(b)) <= 3

    /** A printed minus is trusted; a missing one may have been lost. */
    private fun signs(x: Int, y: Int): List<Place> =
        setOf(x, -abs(x)).flatMap { a -> setOf(y, -abs(y)).map { b -> Place(a, b) } }

    private const val FAR = 1_500.0
    /** Whether the game printed its line at all, readable or not. It is gone in menus, dialogues and loading screens. */
    fun shown(text: String): Boolean = DATE.containsMatchIn(text) || parse(text) != null

    private val DATE = Regex("20\\d\\d-\\d")
    private val NUMBER = Regex("-?\\d+")
}
