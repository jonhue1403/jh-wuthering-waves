package com.jh.wuwa.core

import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Remembers where the player got stuck, and plans around it. Nothing is ever closed
 * completely, only made expensive: what stopped the player once may be passable a few metres further.
 */
class WayAround {
    private val cost = HashMap<Long, Double>()

    /** The player pushed towards [degrees] (0 is north, 90 is east) and did not get on. */
    fun stuck(at: Place, degrees: Double) {
        val angle = Math.toRadians(degrees)
        // Obstacles are mostly wide, so the sides get dearer as well, the more so with every time.
        for (side in -SIDE..SIDE step CELL) for (ahead in 2..8 step CELL) {
            val x = at.x + ahead * sin(angle) + side * cos(angle)
            val y = at.y - ahead * cos(angle) + side * sin(angle)
            cost.merge(cell(x, y), if (abs(side) <= CELL) WALL else HALO * exp(-abs(side) / 8.0), Double::plus)
        }
    }

    /** Where to head next to reach [to], or [to] itself while nothing is in the way. */
    fun next(from: Place, to: Place): Place {
        if (cost.isEmpty()) return to
        val start = cell(from.x.toDouble(), from.y.toDouble())
        val goal = cell(to.x.toDouble(), to.y.toDouble())
        val spent = hashMapOf(start to 0.0)
        val before = HashMap<Long, Long>()
        val open = PriorityQueue<Pair<Long, Double>>(compareBy { it.second })
        open += start to 0.0
        while (true) {
            val (at, _) = open.poll() ?: return to
            if (at == goal || spent.size > MAX_CELLS) {
                if (at != goal) return to
                break
            }
            val here = spent.getValue(at)
            for (dx in -1..1) for (dy in -1..1) if (dx != 0 || dy != 0) {
                val next = key(x(at) + dx, y(at) + dy)
                val total = here + hypot(dx.toDouble(), dy.toDouble()) * (1 + (cost[next] ?: 0.0))
                if (total < (spent[next] ?: Double.MAX_VALUE)) {
                    spent[next] = total
                    before[next] = at
                    open += next to total + hypot((x(next) - x(goal)).toDouble(), (y(next) - y(goal)).toDouble())
                }
            }
        }
        val way = generateSequence(goal) { before[it] }.toList().asReversed()
        if (way.size <= AHEAD) return to
        val target = way[AHEAD]
        return Place(x(target) * CELL + CELL / 2, y(target) * CELL + CELL / 2)
    }

    private fun cell(x: Double, y: Double) = key(floor(x / CELL).toInt(), floor(y / CELL).toInt())
    private fun key(x: Int, y: Int) = (x.toLong() shl 32) or (y.toLong() and 0xffffffffL)
    private fun x(key: Long) = (key shr 32).toInt()
    private fun y(key: Long) = key.toInt()

    private companion object {
        /** Metres. */
        const val CELL = 3
        const val SIDE = 18
        const val WALL = 60.0
        const val HALO = 12.0
        /** Cells to look ahead, so that the direction does not change with every step. */
        const val AHEAD = 3
        const val MAX_CELLS = 20_000
    }
}
