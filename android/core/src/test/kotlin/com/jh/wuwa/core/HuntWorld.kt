package com.jh.wuwa.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/**
 * A tiny stand-in for the game: it moves the player for stick pushes, opens and drags the full map,
 * travels to beacons, and answers what the runner asks to see. Phone numbers: 2720x1224, 1.70 px per metre.
 */
internal class HuntWorld(
    var x: Double, var y: Double,
    val beacons: List<Place>,
    enemies: List<Place> = emptyList(),
    val zoom: Double = 2.69,
    /** Whether a step from one place to another is blocked. */
    val blocked: (Double, Double) -> Boolean = { _, _ -> false },
) {
    class Enemy(val x: Double, val y: Double, var health: Int = 12)

    val layout = ControlLayout(
        720, 324,
        mapOf(
            GameControl.STICK_CENTER to NormalizedPoint(0.138f, 0.735f), GameControl.STICK_EDGE to NormalizedPoint(0.138f, 0.629f),
            GameControl.MINIMAP to NormalizedPoint(0.11f, 0.125f), GameControl.ATTACK to NormalizedPoint(0.81f, 0.77f),
            GameControl.JUMP to NormalizedPoint(0.88f, 0.70f), GameControl.CHARACTER_1 to NormalizedPoint(0.896f, 0.255f),
            GameControl.CHARACTER_3 to NormalizedPoint(0.896f, 0.377f),
        ),
    )
    val enemies = enemies.map { Enemy(it.x.toDouble(), it.y.toDouble()) }.toMutableList()
    var camera = 40.0
    var now = 1_000L
    var mapOpen = false
    var panel: Place? = null
    var panX = 0.0; var panY = 0.0
    var hudHidden = false
    /** Reads the coordinates the way recognition does; tests can damage the text. */
    var print: (String) -> String = { it }
    var lowHealth = false
    /** Attacks that still land before the character is low on health. */
    var attacksUntilLow = Int.MAX_VALUE
    var attacks = 0
    var switchesUntilHealthy = 1
    var echoes = 0
    /** Plants and chests, which show a button with this name from three metres. */
    var items = mutableListOf<Place>()
    var itemName = "Pearl Leaf"
    var wrongTaps = 0
    /** The button of a locked chest stays after a tap. */
    var itemsLocked = false
    /** Ores show their button only after this many swings close by. */
    var swingsToBreak = 0
    var onPick: (HuntWorld) -> Unit = {}
    /** From how far health bars show. */
    var barsFrom = 0.0
    /** How high the ground is. Whoever pushes against a step of more than a metre climbs it at 0.8 m/s, slower at an angle. */
    var ground: (Double, Double) -> Double = { _, _ -> 0.0 }
    /** Walls under an overhang end the climb at nine metres. */
    var overhang: (Double, Double) -> Boolean = { _, _ -> false }
    var height = 0.0
    /** How fast the camera turns after the player. */
    var drift = 0.03
    var falls = 0
    private var onWall = 0
    /** Whether the wedge on the minimap can be read. Without it the direction is learned from walking. */
    var minimapCamera = false
    var drags = 0; var travels = 0; var backsInWorld = 0; var backs = 0; var switches = 0
    var missingBeacons = false
    /** Real drags overshoot a little, and not the same on every trip. */
    var dragGain = 1.032
    /** The panel for a marker of one's own, which a tap next to every icon opens. */
    var marker = false
    var locked: List<Place> = emptyList()
    /** How the region draws its minimap, which is all the measured zoom is relative to. */
    var minimapSize = 1.0
    /** How long recognition takes before a result arrives. */
    var latencyMs = 100L
    /** The same for looks that search for text. */
    var slowText = 700L
    var slowEcho = 700L
    var touchesWhileHidden = 0
    /** Called every tick, to change the world while the hunt runs. */
    var script: (HuntWorld) -> Unit = {}
    private var arrivesAt = 0L
    private var coming: Senses? = null
    private var senses = Senses.NONE
    private val scale get() = 1.70 * zoom / 2.69

    fun run(runner: HuntRunner, limitMs: Long = 900_000) {
        val end = now + limitMs
        var ackAt = 0L
        while (!runner.finished && now < end) {
            now += 100
            if (ackAt in 1..now) { runner.acknowledgeTap(true, now); ackAt = 0; if (runner.finished) break }
            val request = runner.senseRequest
            script(this)
            if (now >= arrivesAt) {
                coming?.let { senses = it }
                coming = if (request.isEmpty) null else see(request)
                arrivesAt = now + maxOf(latencyMs, if (request.text || request.map != null) slowText else 0, if (request.echoes) slowEcho else 0)
            }
            val frame = if (mapOpen && request.isEmpty) mapFrame() else GrayFrame(720, 324, blank, now)
            when (val decision = runner.update(frame, now, targetActive = true, captureActive = true, senses = senses)) {
                is RoutineDecision.Perform -> { if (hudHidden) touchesWhileHidden++; act(decision.plan); ackAt = now + decision.plan.strokes.maxOf { it.startMs + it.durationMs } }
                is RoutineDecision.Tap -> { act(GesturePresets.tap(decision.point)); ackAt = now + 80 }
                RoutineDecision.Back -> {
                    backs++
                    if (marker) marker = false else if (panel != null) panel = null else if (mapOpen) mapOpen = false else backsInWorld++
                    ackAt = now + 1
                }
                else -> Unit
            }
        }
    }

    private fun see(request: SenseRequest): Senses {
        val at = now
        return Senses(
            text = if (request.text) ScreenText(words().filter { inside(it, request.area) }, at, request.area) else null,
            echoes = if (request.echoes) ScreenEchoes(List(echoes) { NormalizedRect(0.45f, 0.5f, 0.55f, 0.6f) }, at) else null,
            map = request.map?.let {
                if (it.phase == MapPhase.LEARN_MAP && mapOpen) MapReading(it.phase, NormalizedPoint(0.5f, 0.5f), 0.6, zoom / minimapSize, at)
                else MapReading(it.phase, null, 0.0, 0.0, at)
            },
            position = if (request.position) PositionReading(
                if (mapOpen || hudHidden) "" else print("${floor(x).toInt()},${floor(y).toInt()},${333 + height.toInt()}") + " 2026-12-25 08:06:07+8 HD", at, if (minimapCamera && !mapOpen && !hudHidden) camera + (now / 100 % 5 - 2) * 2 else null,
            ) else null,
            enemies = if (request.enemies) ScreenEnemies(visible().map { bar(it) }, lowHealth, at) else null,
        )
    }

    private fun inside(item: TextItem, area: NormalizedRect?) = area == null ||
        (item.box.center.x in area.left..area.right && item.box.center.y in area.top..area.bottom)

    private fun words(): List<TextItem> = buildList {
        fun word(text: String, x: Float, y: Float) = add(TextItem(text, 0.99, NormalizedRect(x - 0.05f, y - 0.02f, x + 0.05f, y + 0.02f)))
        if (mapOpen && panel == null) word("Switch Map", 0.83f, 0.92f)
        if (marker) word("Custom Markers", 0.82f, 0.06f)
        if (panel != null) { word("Resonance Beacon", 0.83f, 0.055f)
            if (panel in locked) { word("Track", 0.77f, 0.922f); word("Go", 0.9f, 0.922f) } else word("Fast Travel", 0.838f, 0.922f) }
        if (echoes > 0) word("Absorb", 0.7f, 0.5f)
        if (!mapOpen) word("Talk", 0.7f, 0.6f)
        if (!mapOpen && inReach() != null) word(itemName, 0.7f, 0.4f)
    }

    private fun close() = items.firstOrNull { hypot(it.x - x, it.y - y) < 2.5 }

    private fun inReach() = close().takeIf { swingsToBreak <= 0 }

    /** Enemies within 30 m and in the half of the world the camera looks at. */
    private fun visible() = enemies.filter { enemy ->
        hypot(enemy.x - x, enemy.y - y) in barsFrom..30.0 && abs(side(enemy)) < 60 &&
            (0..30).none { blocked(x + (enemy.x - x) * it / 30, y + (enemy.y - y) * it / 30) }
    }

    private fun side(it: Enemy) = HuntAngles.turn(HuntAngles.bearing(x, y, it.x, it.y) - camera)

    private fun bar(it: Enemy): NormalizedRect {
        val middle = (0.5 + side(it) / 130).toFloat()
        val half = (0.05 * 6 / (6 + hypot(it.x - x, it.y - y))).toFloat().coerceAtLeast(0.008f)
        return NormalizedRect(middle - half, 0.4f, middle + half, 0.41f)
    }

    private fun act(plan: GesturePlan) {
        val first = plan.strokes[0]
        val from = first.points.first()
        val to = first.points.getOrElse(1) { from }
        fun at(control: GameControl) = near(from, layout.point(control))
        when {
            mapOpen -> actOnMap(from, first.points.last())
            at(GameControl.STICK_CENTER) -> {
                val stick = Math.toDegrees(kotlin.math.atan2((to.x - from.x) * 720.0, (from.y - to.y) * 324.0))
                val step = if (plan.strokes.size > 1) 1.5 else 2.5 * first.durationMs / 600
                val direction = Math.toRadians(stick + camera)
                onWall = if (height > ground(x, y) + 0.5) onWall + 1 else 0
                if (onWall > 60) { height = ground(x, y); onWall = 0; falls++ } // Out of stamina after some 40 seconds.
                repeat(6) {
                    val nx = x + sin(direction) * step / 6
                    val ny = y - cos(direction) * step / 6
                    val wall = ground(nx, ny) - height
                    if (height > ground(x, y) + 1 || wall > 1) {
                        val top = if (overhang(nx, ny)) ground(x, y) + 9 else ground(nx, ny)
                        height = (height + cos(Math.toRadians(stick)) * step / 6 * 0.2).coerceIn(ground(x, y), top)
                        if (height >= ground(nx, ny)) { x = nx; y = ny; height = ground(x, y) }
                    } else if (!blocked(nx, ny)) { x = nx; y = ny; height = ground(x, y) }
                }
                camera = HuntAngles.turn(camera + stick.coerceIn(-90.0, 90.0) * drift)
            }
            at(GameControl.MINIMAP) -> { mapOpen = true; panX = 0.0; panY = 0.0 }
            at(GameControl.ATTACK) && height > ground(x, y) + 1 -> { height = ground(x, y); falls++ }
            at(GameControl.ATTACK) && close() != null && swingsToBreak > 0 -> swingsToBreak -= plan.strokes.size
            at(GameControl.ATTACK) -> enemies.filter { hypot(it.x - x, it.y - y) < 12 }.minByOrNull { hypot(it.x - x, it.y - y) }?.let {
                attacks++
                if (--attacksUntilLow == 0) lowHealth = true
                it.health -= plan.strokes.size
                if (it.health <= 0) enemies -= it
            }
            at(GameControl.CHARACTER_1) || at(GameControl.CHARACTER_3) -> if (++switches >= switchesUntilHealthy) lowHealth = false
            near(from, NormalizedPoint(0.62f, 0.38f)) -> camera = HuntAngles.turn(camera + (to.x - from.x) * 300)
            near(from, NormalizedPoint(0.7f, 0.5f)) -> echoes = 0
            near(from, NormalizedPoint(0.7f, 0.4f)) -> inReach()?.let { if (!itemsLocked) items -= it; onPick(this) }
            near(from, NormalizedPoint(0.7f, 0.6f)) -> wrongTaps++
        }
    }

    private fun actOnMap(from: NormalizedPoint, to: NormalizedPoint) {
        if (from != to) {
            drags++
            panX += (to.x - from.x) * 2720 * dragGain; panY += (to.y - from.y) * 1224 * dragGain
            return
        }
        if (panel != null) {
            if (panel !in locked && near(from, NormalizedPoint(0.838f, 0.922f))) {
                x = panel!!.x + 2.0; y = panel!!.y - 3.0
                panel = null; mapOpen = false; travels++; camera = 0.0; lowHealth = false
            }
            return
        }
        if (missingBeacons || marker) return
        panel = beacons.firstOrNull {
            hypot(1362 + panX + (it.x - x) * scale - from.x * 2720, 606 + panY + (it.y - y) * scale - from.y * 1224) < 28
        }
        marker = panel == null
    }

    private fun near(a: NormalizedPoint, b: NormalizedPoint) = abs(a.x - b.x) < 0.012 && abs(a.y - b.y) < 0.02

    /** Blocks of random brightness fixed to the world, so drags can be measured like on the real map. */
    /** Open sea without anything to measure a drag by, except an icon that stays on its place on the screen. */
    var sea: IntRange = IntRange.EMPTY

    private fun mapFrame(): GrayFrame {
        val pixels = ByteArray(720 * 324) { index ->
            val worldX = floor((index % 720 * 2720.0 / 720 - 1362 - panX) / 22).toInt()
            val worldY = floor((index / 720 * 1224.0 / 324 - 606 - panY) / 22).toInt()
            if (y + worldY * 22 / scale in sea.first.toDouble()..sea.last.toDouble()) {
                return@ByteArray if (index % 720 in 380..391 && index / 720 in 150..161) 120.toByte() else 30
            }
            var hash = worldX * 73_856_093 xor worldY * 19_349_663
            hash = (hash xor (hash ushr 13)) * 1_274_126_177
            (60 + (hash ushr 24) / 2).toByte()
        }
        return GrayFrame(720, 324, pixels, now)
    }

    private companion object { val blank = ByteArray(720 * 324) { 90 } }
}

internal object HuntAngles {
    fun bearing(x: Double, y: Double, toX: Double, toY: Double) = Math.toDegrees(kotlin.math.atan2(toX - x, y - toY))
    fun turn(degrees: Double) = ((degrees % 360) + 540) % 360 - 180
}
