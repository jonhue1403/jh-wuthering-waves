package com.jh.wuwa.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Visits up to [stops] places of one thing: fast travels close and walks there. A mob is fought and its
 * echo picked up; with a [prompt], the button that shows this text is tapped instead.
 */
class HuntProgram(
    val mob: String,
    override val targetPackage: String,
    val layout: ControlLayout,
    val places: List<Place>,
    val beacons: List<Place>,
    rotation: String,
    val stops: Int = 5,
    val maxDurationMs: Long = 3_600_000,
    val prompt: TextQuery? = null,
) : AutomationProgram {
    override val name: String = if (prompt == null) "Hunt $mob" else "Collect $mob"
    override val frameWidth: Int get() = layout.frameWidth
    override val frameHeight: Int get() = layout.frameHeight
    internal val beats: List<RotationBeat>
    internal val pickUp: FlowProgram

    init {
        requireProgramIdentity(name, targetPackage)
        require(places.isNotEmpty()) { "$mob has no known place on this map" }
        require(stops in 1..100) { "Choose between 1 and 100 places" }
        val parsed = Rotation.parse(rotation)
        val missing = (REQUIRED + parsed.controls).filter { it !in layout.points }
        require(missing.isEmpty()) { "Set the position of ${missing.joinToString { it.title }}" }
        layout.stickTarget(MoveDirection.FORWARD)
        beats = parsed.beats(layout)
        pickUp = FlowProgram(FlowPresets.pickUpEcho(targetPackage), layout)
    }

    override fun start(nowMs: Long): AutomationRunner = HuntRunner(this, nowMs)

    companion object {
        /** Prompts of things in reach, between the player and the action buttons. */
        internal val PROMPT_AREA = NormalizedRect(0.5f, 0.25f, 0.86f, 0.75f)
        val REQUIRED = setOf(GameControl.STICK_CENTER, GameControl.STICK_EDGE, GameControl.MINIMAP, GameControl.ATTACK)
    }
}

/**
 * One loop per place. The position comes from the coordinates the game prints, so every walk and
 * every fast travel is checked against the world and not only assumed. Angles are in degrees,
 * 0 is north or the stick pushed up, and 90 is east or the stick pushed right.
 */
class HuntRunner(override val program: HuntProgram, private val startedAtMs: Long) : AutomationRunner {
    private enum class Phase { LOCATE, REMEMBER, OPEN_MAP, LEARN_ZOOM, PAN, BEACON, ARRIVE, CLOSE_MAP, WALK, SEARCH, FIGHT, LOOT, PICK }

    private val layout = program.layout
    private val collecting = program.prompt != null
    private val camps = HuntPlanner.camps(program.places, if (collecting) 0.0 else HuntPlanner.CAMP_RADIUS).toMutableList()
    private val beacons = program.beacons.toMutableList()
    private val known = program.places + program.beacons

    @Volatile override var completedTaps = 0
        private set
    @Volatile override var message = "Starting"
        private set
    @Volatile override var finished = false
        private set
    @Volatile override var senseRequest = SenseRequest.NONE
        private set
    /** The mob's places that were fought at, that were empty, and that could not be reached. */
    var cleared = 0
        private set
    var empty = 0
        private set
    var unreached = 0
        private set

    private var phase = Phase.LOCATE
    private var phaseMs = startedAtMs
    private var pendingSinceMs: Long? = null
    /** Only observations captured after this moment count. */
    private var evidenceAfterMs = startedAtMs
    private var lastSeenMs = -1L

    private var here: Place? = null
    private var height = 0
    private var hereMs = 0L
    private var hereSeenMs = 0L
    /** When the coordinates were last on the screen, which means that no menu covers the world. */
    private var hudMs = startedAtMs
    private val readings = mutableListOf<Triple<Int, Int, Int>>()
    private var strays = 0
    private var leg: Leg? = null
    /** Travelling only to heal; the camp stays on the list. */
    private var healing = false

    // Full map.
    private var locator: MapLocator? = null
    private var pixelsPerMeter = 0.0
    private var lastZoom = 0.0
    private var panX = 0f
    private var panY = 0f
    private var beforeDrag: GrayFrame? = null
    private var dragX = 0f
    private var dragY = 0f
    private var shortDrags = 0
    private var chooserTapped = false
    /** Where else the beacon can be when the first tap misses it. */
    private var spots = ArrayDeque<NormalizedPoint>()
    private var tapSpot = false
    private var closes = 0
    private var unseen = 0
    private var travelMs = 0L
    private var badBeacons = 0
    private var lockedBeacons = 0

    // Walking.
    private var walkMs = 0L
    private var walkLimitMs = 0L
    private var yaw: Double? = null
    private var cameraSeen: Double? = null
    private var anchor: Place? = null
    private var stick = 0.0
    private var stickSinceMs = 0L
    /** Kept for the whole hunt: the next place may lie behind the same rock. */
    private val way = WayAround()
    private var progressAt = Place(0, 0)
    /** The last few places with their heights, and whether they went up instead of forward. */
    private val trail = mutableListOf<Triple<Long, Place, Int>>()
    private var climbing = false
    private var bestHeight = 0
    private var progressMs = 0L
    private var detours = 0
    private val queue = ArrayDeque<GesturePlan>()

    // Fighting.
    private var enemies: ScreenEnemies? = null
    private var enemySeenMs = 0L
    private var fightMs = 0L
    private var looks = 0
    private var fought = false
    private var ambush = false
    private var beat = 0
    private var restUntilMs = 0L
    private var switchMs = 0L
    private var switches = 0
    private var heals = 0
    private var pickUp: FlowRunner? = null
    /** Fights on the way to each camp, so that one that never ends does not take the whole hunt. */
    private val ambushes = mutableMapOf<Place, Int>()

    // Collecting.
    private var steps = 0
    private var taps = 0
    private var gone = 0
    private var swings = 0
    private var probe: Pair<Place, Double>? = null
    private var tappedAt: Place? = null
    private val gathered = mutableListOf<Place>()

    @Synchronized
    override fun update(
        frame: GrayFrame?, nowMs: Long, targetActive: Boolean, captureActive: Boolean, senses: Senses,
    ): RoutineDecision {
        if (finished) return RoutineDecision.Finished(message)
        if (!captureActive) return finish("Screen capture ended")
        if (!targetActive) return finish("Target app is no longer active")
        if (frame != null && (frame.width != program.frameWidth || frame.height != program.frameHeight)) {
            return finish("Capture dimensions changed; set the game controls again")
        }
        pickUp?.let { return loot(it, frame, nowMs, senses) }
        pendingSinceMs?.let {
            return if (nowMs - it >= GESTURE_ACK_TIMEOUT_MS) finish("Gesture did not complete; stopped") else RoutineDecision.Wait
        }
        if (nowMs - startedAtMs >= program.maxDurationMs) return finish("Time limit reached: ${summary()}")
        // Touches are refused once their frame is a second old, so stay clear of that.
        val fresh = frame?.takeIf { nowMs - it.capturedAtMs in 0..FRESH_FRAME_MS } ?: return RoutineDecision.Wait
        senses.position?.let { if (it.capturedAtMs > hudMs && PlayerCoordinates.shown(it.text)) hudMs = it.capturedAtMs }
        // A hot phone reads slowly, so trust the last look for longer while it showed the coordinates.
        val shown = senses.position?.capturedAtMs == hudMs
        if (phase in IN_WORLD && nowMs - hudMs > if (!shown) HUD_MS else if (phase == Phase.LOOT) MAX_AGE_MS else SLOW_HUD_MS) {
            // An ultimate, a dialogue or a defeat: touch nothing until the world is back.
            if (nowMs - hudMs > UNREADABLE_MS) return finish("The coordinates disappeared, so the hunt stopped: ${summary()}")
            if (!shown) enemySeenMs = nowMs
            progressMs = nowMs
            return RoutineDecision.Wait
        }
        val decision = when (phase) {
            Phase.LOCATE -> locate(senses, nowMs)
            Phase.REMEMBER -> remember(senses, nowMs)
            Phase.OPEN_MAP -> openMap(senses, nowMs)
            Phase.LEARN_ZOOM -> learnZoom(senses, nowMs)
            Phase.PAN -> pan(fresh, nowMs)
            Phase.BEACON -> pickBeacon(senses, nowMs)
            Phase.ARRIVE -> arrive(senses, nowMs)
            Phase.CLOSE_MAP -> closeMap(senses, nowMs)
            Phase.WALK -> walk(senses, nowMs)
            Phase.SEARCH -> search(senses, nowMs)
            Phase.FIGHT -> fight(senses, fresh, nowMs)
            Phase.LOOT -> lookForEcho(senses, nowMs)
            Phase.PICK -> pick(senses, nowMs)
        }
        if (!finished && pickUp == null) senseRequest = request()
        return decision
    }

    private fun request(): SenseRequest = when (phase) {
        Phase.LOCATE, Phase.ARRIVE, Phase.CLOSE_MAP -> SenseRequest(position = true)
        Phase.REMEMBER -> SenseRequest(map = MapRequest(locator!!, MapPhase.REMEMBER_MINIMAP))
        Phase.LEARN_ZOOM -> SenseRequest(map = MapRequest(locator!!, MapPhase.LEARN_MAP))
        Phase.OPEN_MAP -> SenseRequest(text = true, area = MAP_BUTTON)
        Phase.PAN -> SenseRequest.NONE
        Phase.BEACON -> SenseRequest(text = true, area = PANEL)
        Phase.WALK -> SenseRequest(text = nearItem(), area = HuntProgram.PROMPT_AREA, position = true, enemies = true)
        Phase.SEARCH, Phase.FIGHT -> SenseRequest(position = true, enemies = true)
        Phase.LOOT -> SenseRequest(position = true, echoes = true)
        Phase.PICK -> SenseRequest(text = swings == 0, area = HuntProgram.PROMPT_AREA, position = true, enemies = true)
    }

    /** Map points are a few metres off, so the button can show before the point is reached. */
    private fun nearItem() = collecting && here!!.distanceTo(leg!!.camp) < NEAR_ITEM

    private fun enter(next: Phase, nowMs: Long): RoutineDecision {
        phase = next
        phaseMs = nowMs
        evidenceAfterMs = nowMs
        lastSeenMs = nowMs
        return RoutineDecision.Wait
    }

    /** Whether a result is new, made after the last action, and not stale. */
    private fun isNew(capturedAtMs: Long, nowMs: Long): Boolean {
        if (capturedAtMs <= evidenceAfterMs || capturedAtMs <= lastSeenMs || nowMs - capturedAtMs !in 0..MAX_AGE_MS) return false
        lastSeenMs = capturedAtMs
        return true
    }

    // ---- Where am I, and where next?

    private fun locate(senses: Senses, nowMs: Long): RoutineDecision {
        describe("reading your position")
        val reading = senses.position
        if (reading != null && isNew(reading.capturedAtMs, nowMs)) {
            PlayerCoordinates.parse(reading.text)?.let { readings += it }
            val place = sameSpot() ?: if (readings.size >= FIRST_READS) PlayerCoordinates.first(readings.takeLast(FIRST_READS + 2), known) else null
            if (place != null) {
                here = place
                height = readings.last().third
                hereMs = nowMs
                return if (healing) travelToHeal(nowMs) else nextCamp(nowMs)
            }
        }
        return if (nowMs - phaseMs < UNREADABLE_MS) RoutineDecision.Wait
        else finish("Your position could not be read. Start in the open world with the coordinates showing at the bottom left")
    }

    /** The place known before still tells which signs were lost, as long as the player stayed around. */
    private fun sameSpot(): Place? {
        val before = here ?: return null
        val (last, other) = readings.takeLast(2).map { PlayerCoordinates.near(before, it.first, it.second) }.takeIf { it.size == 2 } ?: return null
        return last.takeIf { it.distanceTo(other) <= 10 && it.distanceTo(before) <= 100 }
    }

    private fun nextCamp(nowMs: Long): RoutineDecision {
        healing = false
        val next = if (cleared + empty + unreached >= program.stops) null else HuntPlanner.next(here!!, camps, beacons)
        leg = next
        return when {
            next == null && cleared + empty + unreached == 0 -> finish("No place of ${program.mob} is close enough to a beacon or to you")
            next == null -> finish("Hunt finished: ${summary()}")
            next.beacon != null -> startTravel(nowMs)
            else -> startWalk(nowMs)
        }
    }

    private fun campDone(nowMs: Long): RoutineDecision {
        camps.remove(leg!!.camp)
        heals = 0
        switches = 0
        // Looking around for enemies turned the camera.
        if (!collecting) yaw = null
        return replan(nowMs)
    }

    private fun replan(nowMs: Long): RoutineDecision {
        readings.clear()
        return enter(Phase.LOCATE, nowMs)
    }

    // ---- Fast travel

    private fun startTravel(nowMs: Long): RoutineDecision {
        panX = 0f
        panY = 0f
        shortDrags = 0
        beforeDrag = null
        travelMs = nowMs
        chooserTapped = false
        lastZoom = 0.0
        if (pixelsPerMeter == 0.0) {
            // The map keeps the zoom the player left it at, so measure it once.
            locator = MapLocator(layout.point(GameControl.MINIMAP))
            return enter(Phase.REMEMBER, nowMs)
        }
        enter(Phase.OPEN_MAP, nowMs)
        return tap(layout.point(GameControl.MINIMAP), nowMs)
    }

    private fun remember(senses: Senses, nowMs: Long): RoutineDecision {
        describe("opening the map")
        val reading = senses.map ?: return RoutineDecision.Wait
        if (reading.phase != MapPhase.REMEMBER_MINIMAP || !isNew(reading.capturedAtMs, nowMs)) return RoutineDecision.Wait
        enter(Phase.OPEN_MAP, nowMs)
        return tap(layout.point(GameControl.MINIMAP), nowMs)
    }

    private fun openMap(senses: Senses, nowMs: Long): RoutineDecision {
        describe("opening the map")
        val text = senses.text
        if (text != null && text.area == MAP_BUTTON && isNew(text.capturedAtMs, nowMs) && SWITCH_MAP.find(text.items) != null) {
            return enter(if (pixelsPerMeter == 0.0) Phase.LEARN_ZOOM else Phase.PAN, nowMs)
        }
        return if (nowMs - phaseMs < MAP_OPEN_MS) RoutineDecision.Wait else finish("The map did not open: ${summary()}")
    }

    private fun learnZoom(senses: Senses, nowMs: Long): RoutineDecision {
        describe("measuring the map")
        val reading = senses.map
        if (reading != null && reading.phase == MapPhase.LEARN_MAP && isNew(reading.capturedAtMs, nowMs) && reading.point != null) {
            val agreed = lastZoom > 0 && abs(reading.zoom - lastZoom) <= lastZoom * 0.03
            lastZoom = reading.zoom
            if (agreed) {
                pixelsPerMeter = scale(reading.zoom)
                return enter(Phase.PAN, nowMs)
            }
        }
        if (nowMs - phaseMs < LEARN_MS) return RoutineDecision.Wait
        // Every arrival is checked, so the usual zoom is a safe guess.
        pixelsPerMeter = DEFAULT_SCALE
        return enter(Phase.PAN, nowMs)
    }

    /**
     * The minimap itself is drawn at two sizes, one twice the other, depending on the region.
     * ponytail: takes the one closer to the usual zoom, so a map zoomed far out or in may be misjudged.
     */
    private fun scale(zoom: Double): Double =
        listOf(zoom * MINIMAP_SCALE, zoom * MINIMAP_SCALE * 2).minByOrNull { abs(ln(it / DEFAULT_SCALE)) }!!

    /** Drags the map until the beacon is clear of the buttons, then taps it. */
    private fun pan(frame: GrayFrame, nowMs: Long): RoutineDecision {
        describe("moving the map")
        if (nowMs - phaseMs < SETTLE_MS || frame.capturedAtMs <= phaseMs + SETTLE_MS / 2) return RoutineDecision.Wait
        beforeDrag?.let { before ->
            val moved = MapShift.measure(before, frame, dragX, dragY) ?: (dragX * DRAG_GAIN to dragY * DRAG_GAIN)
            panX += moved.first
            panY += moved.second
            shortDrags = if (abs(moved.first) + abs(moved.second) < (abs(dragX) + abs(dragY)) * 0.25f) shortDrags + 1 else 0
            beforeDrag = null
        }
        val beacon = leg!!.beacon!!
        val from = here!!
        val x = PLAYER_X + panX + ((beacon.x - from.x) * pixelsPerMeter * program.frameHeight / program.frameWidth).toFloat()
        val y = PLAYER_Y + panY + ((beacon.y - from.y) * pixelsPerMeter).toFloat()
        val clear = MapShift.CLEAR
        if (x in clear.left..clear.right && y in clear.top..clear.bottom) {
            enter(Phase.BEACON, nowMs)
            spots = NEAR_BEACON.map { y + it }.filter { it in clear.top..clear.bottom }.mapTo(ArrayDeque()) { NormalizedPoint(x, it) }
            tapSpot = false
            return tap(NormalizedPoint(x, y), nowMs)
        }
        if (shortDrags >= 2 || nowMs - travelMs > TRAVEL_MS + beacon.distanceTo(from) * PAN_MS_PER_METER) return badBeacon(nowMs)
        // Aim for the middle, so one drag is enough whenever it can be.
        // A movement too small to measure would be repeated in every drag and add up on a long way.
        fun worthIt(drag: Float) = if (abs(drag) < 0.02f) 0f else drag
        dragX = worthIt(clear.center.x - x).coerceIn(-MAX_DRAG_X, MAX_DRAG_X)
        dragY = worthIt(clear.center.y - y).coerceIn(-MAX_DRAG_Y, MAX_DRAG_Y)
        beforeDrag = frame
        val middle = clear.center
        enter(Phase.PAN, nowMs)
        return touch(
            GesturePresets.swipe(
                NormalizedPoint(middle.x - dragX / 2, middle.y - dragY / 2),
                NormalizedPoint(middle.x + dragX / 2, middle.y + dragY / 2), 750,
            ), nowMs,
        )
    }

    private fun pickBeacon(senses: Senses, nowMs: Long): RoutineDecision {
        describe("choosing the beacon")
        if (tapSpot) {
            if (nowMs - phaseMs < SETTLE_MS) return RoutineDecision.Wait
            tapSpot = false
            phaseMs = nowMs
            return tap(spots.removeFirst(), nowMs)
        }
        val text = senses.text
        if (text != null && text.area == PANEL && isNew(text.capturedAtMs, nowMs)) {
            val name = BEACON_NAME.find(text.items)
            val travel = FAST_TRAVEL.find(text.items)
            if (name != null && travel != null) {
                enter(Phase.ARRIVE, nowMs)
                return tap(travel.box.center, nowMs)
            }
            // A beacon that was never activated offers only to track it.
            if (name != null && TRACK.find(text.items) != null) {
                beacons.remove(leg!!.beacon)
                if (++lockedBeacons >= MAX_LOCKED) return finish("The beacons near this mob are still locked: ${summary()}")
                return closeMap(nowMs)
            }
            // Icons that overlap open a short list first.
            if (name != null && !chooserTapped) {
                chooserTapped = true
                phaseMs = nowMs
                return tap(name.box.center, nowMs)
            }
            // The tap hit no icon. After a drag over the sea the beacon is a little above or below.
            if (name == null && MARKERS.find(text.items) != null) {
                if (spots.isEmpty()) return badBeacon(nowMs)
                tapSpot = true
                phaseMs = nowMs
                pendingSinceMs = nowMs
                return RoutineDecision.Back
            }
        }
        return if (nowMs - phaseMs < PANEL_MS) RoutineDecision.Wait else badBeacon(nowMs)
    }

    private fun badBeacon(nowMs: Long): RoutineDecision {
        beacons.remove(leg!!.beacon)
        if (++badBeacons >= MAX_BAD_BEACONS) return finish("$badBeacons beacons in a row did not work. Check that you chose the map you are on: ${summary()}")
        return closeMap(nowMs)
    }

    private fun closeMap(nowMs: Long): RoutineDecision {
        closes = 0
        unseen = 0
        return enter(Phase.CLOSE_MAP, nowMs)
    }

    /** The coordinates show only while no menu is open, so Back is pressed only when they are gone. */
    private fun closeMap(senses: Senses, nowMs: Long): RoutineDecision {
        describe("closing the map")
        val reading = senses.position
        if (reading != null && isNew(reading.capturedAtMs, nowMs)) {
            if (PlayerCoordinates.parse(reading.text) != null) {
                return replan(nowMs)
            }
            unseen = if (PlayerCoordinates.shown(reading.text)) 0 else unseen + 1
            if (unseen >= 3 && nowMs - phaseMs >= CLOSE_MS) {
                unseen = 0
                if (closes++ >= MAX_CLOSES) return finish("The map did not close: ${summary()}")
                phaseMs = nowMs
                pendingSinceMs = nowMs
                return RoutineDecision.Back
            }
        }
        return if (nowMs - phaseMs < UNREADABLE_MS) RoutineDecision.Wait else finish("The map did not close: ${summary()}")
    }

    private fun arrive(senses: Senses, nowMs: Long): RoutineDecision {
        describe("fast travelling")
        val beacon = leg!!.beacon!!
        val reading = senses.position
        // The old place can still be on screen for a moment.
        if (reading != null && isNew(reading.capturedAtMs, nowMs) && nowMs - phaseMs >= LEAVE_MS) {
            val seen = PlayerCoordinates.parse(reading.text)
            if (seen != null) {
                val place = PlayerCoordinates.near(beacon, seen.first, seen.second)
                if (place.distanceTo(beacon) <= ARRIVAL) {
                    here = place
                    height = seen.third
                    hereMs = nowMs
                    yaw = null
                    switches = 0
                    badBeacons = 0
                    lockedBeacons = 0
                    return if (healing) nextCamp(nowMs) else startWalk(nowMs)
                }
            }
        }
        return if (nowMs - phaseMs < ARRIVE_MS) RoutineDecision.Wait else badBeacon(nowMs)
    }

    // ---- Walking

    private fun startWalk(nowMs: Long): RoutineDecision {
        walkMs = nowMs
        walkLimitMs = WALK_BASE_MS + (here!!.distanceTo(leg!!.camp) * MS_PER_METER).toLong()
        anchor = null
        stickSinceMs = 0
        progressAt = here!!
        bestHeight = height
        progressMs = nowMs
        detours = 0
        trail.clear()
        climbing = false
        queue.clear()
        return enter(Phase.WALK, nowMs)
    }

    private fun walk(senses: Senses, nowMs: Long): RoutineDecision {
        val camp = leg!!.camp
        val reading = senses.position
        val moved = reading != null && isNew(reading.capturedAtMs, nowMs) && follow(reading, nowMs)
        val distance = here!!.distanceTo(camp)
        describe("walking, ${distance.toInt()} m to go")
        senses.enemies?.takeIf { nowMs - it.capturedAtMs in 0..MAX_ENEMY_AGE_MS && it.capturedAtMs > phaseMs }?.let {
            enemies = it
            // Hurt on the way: fight back first, and otherwise let someone healthy walk.
            if (it.bars.isNotEmpty() && (it.lowHealth || distance <= ENGAGE && worthFighting(it))) return startFight(nowMs, collecting || distance > ENGAGE)
            if (it.lowHealth) switchCharacter(nowMs)?.let { decision -> return decision }
        }
        val text = senses.text
        if (moved && nearItem() && text?.area == HuntProgram.PROMPT_AREA && text.capturedAtMs == reading?.capturedAtMs &&
            program.prompt!!.find(text.items) != null
        ) return startPick(nowMs)
        if (distance <= if (collecting) PICK_RADIUS else ARRIVED) return if (collecting) startPick(nowMs) else startSearch(nowMs, false)
        if (nowMs - hereMs > UNREADABLE_MS) return finish("The coordinates disappeared from the screen: ${summary()}")
        if (nowMs - walkMs > walkLimitMs) return giveUp(nowMs)
        if (moved && (here!!.distanceTo(progressAt) > 4 || height > bestHeight + 1)) {
            progressAt = here!!
            bestHeight = height
            progressMs = nowMs
        }
        // Progress shows only in readings, which come late and seldom on a hot phone.
        if (climbing) progressMs = nowMs
        val delay = reading?.let { (nowMs - it.capturedAtMs).coerceIn(0, SLOW_HUD_MS) } ?: 0
        if (queue.isEmpty() && nowMs - progressMs > STUCK_MS + delay) {
            // A chest or an ore is solid, so standing right in front of it looks like being stuck.
            if (collecting && distance <= ARRIVED) return startPick(nowMs)
            detour(detours++)
            progressMs = nowMs
        }
        queue.removeFirstOrNull()?.let {
            if (queue.isEmpty()) progressMs = nowMs
            anchor = null
            stickSinceMs = nowMs
            return touch(it, nowMs)
        }
        // Until the camera direction is known, do not run far without looking.
        if (yaw == null && nowMs - hereMs > 1_000) return RoutineDecision.Wait
        val close = nearItem()
        // With late readings the player may be there already; running on would circle around the place.
        val maybeThere = (nowMs - hereSeenMs) / 1000.0 * RUN_SPEED > distance
        if ((close || maybeThere) && !moved) return RoutineDecision.Wait
        // On a wall, up is the only way that gets anywhere before the stamina runs out.
        val angle = if (climbing) 0.0 else bearing(here!!, way.next(here!!, camp)) - (yaw ?: 0.0)
        // Small corrections would only make the direction harder to learn.
        if (anchor == null && stickSinceMs == 0L || (yaw != null || anchor == null) && abs(turn(angle - stick)) > 12) {
            stick = angle
            stickSinceMs = nowMs
            anchor = null
        }
        return touch(push(stick, if (close && yaw != null) NUDGE_MS else PUSH_MS), nowMs)
    }

    /** Takes in a position. Returns false when the text made no sense for a player who walks. */
    private fun follow(reading: PositionReading, nowMs: Long): Boolean {
        val seen = PlayerCoordinates.parse(reading.text) ?: return false
        val before = here!!
        // Close to zero both signs are near, so lean the way the player is walking.
        val expected = yaw?.let { Math.toRadians(it + stick) }
            ?.let { Place(before.x + (6 * sin(it)).roundToInt(), before.y - (6 * cos(it)).roundToInt()) } ?: before
        val place = PlayerCoordinates.near(expected, seen.first, seen.second)
        val reach = 20 + (nowMs - hereMs) / 1000.0 * 15
        // A misread digit looks like a leap. Three leaps in a row are real, for example after a fall.
        if (mirrored(place).distanceTo(mirrored(before)) > reach && ++strays < 3) return false
        strays = 0
        // A sign may have been lost or found here, and that would look like movement, so learn nothing from it.
        if (place.x xor before.x < 0 || place.y xor before.y < 0) anchor = null
        // Falling off a wall means it is too high or hangs over, so the next try has to be somewhere else.
        val fell = climbing && height - seen.third >= FALL
        here = place
        height = seen.third
        hereMs = nowMs
        hereSeenMs = reading.capturedAtMs
        trail.removeAll { reading.capturedAtMs - it.first > CLIMB_MS }
        climbing = trail.firstOrNull()?.let { (_, at, low) -> height > low && place.distanceTo(at) <= 2 } ?: false
        trail += Triple(reading.capturedAtMs, place, height)
        if (fell) {
            bestHeight = height
            leg?.let { way.stuck(place, bearing(place, way.next(place, it.camp))) }
        }
        if (reading.camera != null) {
            seeCamera(reading.camera)
            anchor = null
            return true
        }
        // Results arrive late, so a place seen before the stick turned says nothing about its direction now.
        if (reading.capturedAtMs < stickSinceMs + TURN_MS) return true
        val from = anchor
        if (from == null) anchor = place
        else if (place.distanceTo(from) >= 4) {
            yaw = turn(bearing(from, place) - stick)
            anchor = place
        }
        return true
    }

    /** A road or a building can look like the wedge on the minimap, so a sudden turn must be seen twice. */
    private fun seeCamera(degrees: Double) {
        val known = listOfNotNull(yaw?.let { it to 40 }, cameraSeen?.let { it to 15 })
        if (known.any { (angle, limit) -> abs(turn(degrees - angle)) <= limit }) yaw = turn(degrees)
        cameraSeen = degrees
    }

    private fun mirrored(place: Place) = Place(abs(place.x), abs(place.y))

    /** Jumps first, for a ledge or a low fence. After that the spot is remembered, and the way leads around it. */
    private fun detour(number: Int) {
        val ahead = bearing(here!!, way.next(here!!, leg!!.camp)) - (yaw ?: 0.0)
        if (number == 0) {
            repeat(3) { queue += jump(ahead) }
            return
        }
        // On a wall the attack button lets go; pushing the stick there would only climb sideways.
        queue += GesturePresets.tap(layout.point(GameControl.ATTACK))
        // Without any movement so far the camera direction is unknown, so just try another side.
        val facing = yaw ?: return repeat(4) { queue += push(ahead + 100.0 * number) }
        way.stuck(here!!, ahead + facing)
    }

    private fun push(angle: Double, durationMs: Long = PUSH_MS): GesturePlan =
        GesturePresets.holdStick(layout.point(GameControl.STICK_CENTER), layout.stickTarget(angle), durationMs)

    private fun jump(angle: Double): GesturePlan {
        val button = layout.points[GameControl.JUMP] ?: return push(angle)
        return GesturePresets.moveAndTap(layout.point(GameControl.STICK_CENTER), layout.stickTarget(angle), button)
    }

    private fun giveUp(nowMs: Long): RoutineDecision {
        unreached++
        return campDone(nowMs)
    }

    // ---- Fighting

    private fun startSearch(nowMs: Long, afterFight: Boolean): RoutineDecision {
        fought = afterFight
        looks = 0
        return enter(Phase.SEARCH, nowMs)
    }

    /** Looks all the way around before deciding that nobody is left. */
    private fun search(senses: Senses, nowMs: Long): RoutineDecision {
        describe(if (fought) "checking that nobody is left" else "looking for ${program.mob}")
        val seen = senses.enemies
        if (seen == null || !isNew(seen.capturedAtMs, nowMs)) {
            return if (nowMs - lastSeenMs < UNREADABLE_MS) RoutineDecision.Wait else finish("The screen could not be read: ${summary()}")
        }
        enemies = seen
        if (seen.bars.isNotEmpty()) return startFight(nowMs)
        if (looks++ < LOOKS) return touch(GesturePresets.look(LOOK, 0f), nowMs)
        if (!fought) {
            empty++
            return campDone(nowMs)
        }
        cleared++
        looks = 0
        return enter(Phase.LOOT, nowMs)
    }

    /** With [away] the enemy only stood in the way, and the camp is still to come. */
    private fun startFight(nowMs: Long, away: Boolean = false): RoutineDecision {
        if (phase != Phase.SEARCH || !fought) fightMs = nowMs
        ambush = away
        if (collecting) yaw = null
        if (away && ambushes.merge(leg!!.camp, 1, Int::plus)!! > MAX_AMBUSHES) return giveUp(nowMs)
        enemySeenMs = nowMs
        beat = 0
        restUntilMs = 0
        return enter(Phase.FIGHT, nowMs)
    }

    private fun fight(senses: Senses, frame: GrayFrame, nowMs: Long): RoutineDecision {
        describe("fighting")
        val seen = senses.enemies
        if (seen != null && seen.capturedAtMs > lastSeenMs && nowMs - seen.capturedAtMs in 0..MAX_AGE_MS) {
            lastSeenMs = seen.capturedAtMs
            enemies = seen
            if (seen.bars.isNotEmpty()) enemySeenMs = maxOf(enemySeenMs, seen.capturedAtMs)
            if (seen.lowHealth) switchCharacter(nowMs)?.let { return it }
        }
        if (nowMs - enemySeenMs > CALM_MS) return if (ambush) replan(nowMs) else startSearch(nowMs, true)
        if (nowMs - fightMs > FIGHT_MS) return giveUp(nowMs)
        if (nowMs < restUntilMs) return RoutineDecision.Wait
        if (beat >= program.beats.size) beat = 0
        if (beat == 0) {
            // Close in on the nearest enemy before every pass, or short attacks hit only air.
            beat = -1
            enemies?.bars?.maxByOrNull { it.right - it.left }?.let { return touch(push((it.center.x - 0.5) * 100), nowMs) }
        }
        if (beat < 0) beat = 0
        while (beat < program.beats.size) when (val next = program.beats[beat++]) {
            is RotationBeat.Wait -> {
                restUntilMs = nowMs + next.durationMs
                return RoutineDecision.Wait
            }
            is RotationBeat.Touch ->
                if (next.onlyWhen == null || TemplateMatcher.similarity(frame, next.onlyWhen) >= READY) return touch(next.plan, nowMs)
        }
        return RoutineDecision.Wait
    }

    /** Brings in someone healthier, or travels to heal once everyone was tried. Null while the last switch still settles. */
    private fun switchCharacter(nowMs: Long): RoutineDecision? {
        if (nowMs - switchMs <= SWITCH_MS) return null
        // The two waiting characters change places, so using both buttons reaches everyone.
        val button = layout.points[if (switches % 2 == 0) GameControl.CHARACTER_1 else GameControl.CHARACTER_3]
        if (switches++ >= MAX_SWITCHES || button == null) return heal(nowMs)
        switchMs = nowMs
        beat = 0
        return tap(button, nowMs)
    }

    /** Arriving at a beacon heals everyone. */
    private fun heal(nowMs: Long): RoutineDecision {
        if (++heals > MAX_HEALS) return finish("Your team keeps running low on health: ${summary()}")
        healing = true
        // A fight moves the player around, and the map needs the exact place.
        return replan(nowMs)
    }

    private fun travelToHeal(nowMs: Long): RoutineDecision {
        val beacon = beacons.minByOrNull { it.distanceTo(here!!) }
            ?: return finish("Your team is low on health and no beacon is known here: ${summary()}")
        leg = Leg(leg!!.camp, beacon)
        return startTravel(nowMs)
    }

    // ---- Picking up

    private fun lookForEcho(senses: Senses, nowMs: Long): RoutineDecision {
        describe("looking for a dropped echo")
        val seen = senses.echoes ?: return waitForEcho(nowMs)
        if (!isNew(seen.capturedAtMs, nowMs)) return waitForEcho(nowMs)
        if (seen.boxes.isNotEmpty()) {
            pickUp = FlowRunner(program.pickUp, nowMs)
            return RoutineDecision.Wait
        }
        return if (looks++ < LOOKS) touch(GesturePresets.look(LOOK, 0f), nowMs) else campDone(nowMs)
    }

    private fun waitForEcho(nowMs: Long) = if (nowMs - phaseMs < LOOT_MS) RoutineDecision.Wait else campDone(nowMs)

    private fun loot(runner: FlowRunner, frame: GrayFrame?, nowMs: Long, senses: Senses): RoutineDecision {
        val decision = runner.update(frame, nowMs, targetActive = true, captureActive = true, senses = senses)
        senseRequest = runner.senseRequest
        describe("picking up the echo")
        if (decision !is RoutineDecision.Finished) return decision
        completedTaps += runner.completedTaps
        pickUp = null
        if (runner.outcome == FlowOutcome.FAILED) return finish(decision.reason)
        return campDone(nowMs).also { senseRequest = request() }
    }

    /** Whoever only wants a plant leaves distant enemies alone. A near enemy has a long bar. */
    private fun worthFighting(seen: ScreenEnemies) = seen.bars.any { !collecting || it.right - it.left >= NEAR_BAR }

    private fun startPick(nowMs: Long): RoutineDecision {
        steps = 0
        taps = 0
        gone = 0
        swings = 0
        restUntilMs = 0
        probe = null
        return enter(Phase.PICK, nowMs)
    }

    /**
     * The prompt shows only within two or three metres, so this steps around until it does. Ores show
     * none until they are broken, so every step ends with a few swings.
     */
    private fun pick(senses: Senses, nowMs: Long): RoutineDecision {
        describe("looking for ${program.mob}")
        if (nowMs < restUntilMs) return RoutineDecision.Wait
        if (swings > 0) {
            swings--
            restUntilMs = nowMs + SWING_MS
            lastSeenMs = nowMs
            return touch(GesturePresets.burst(layout.point(GameControl.ATTACK), GesturePresets.MAX_BURST), nowMs)
        }
        val text = senses.text
        if (text == null || text.area != HuntProgram.PROMPT_AREA || !isNew(text.capturedAtMs, nowMs)) {
            return if (nowMs - lastSeenMs < UNREADABLE_MS) RoutineDecision.Wait else finish("The screen could not be read: ${summary()}")
        }
        // The same look must show the coordinates, or the text belongs to a menu or a dialogue.
        val reading = senses.position?.takeIf { it.capturedAtMs == text.capturedAtMs && PlayerCoordinates.shown(it.text) } ?: return RoutineDecision.Wait
        PlayerCoordinates.parse(reading.text)?.let { PlayerCoordinates.near(here!!, it.first, it.second) }?.takeIf { it.distanceTo(here!!) <= 10 }?.let { place ->
            reading.camera?.let(::seeCamera) ?: probe?.let { (from, angle) -> if (place.distanceTo(from) >= 2) yaw = turn(bearing(from, place) - angle) }
            here = place
        }
        probe = null
        senses.enemies?.takeIf { it.capturedAtMs > evidenceAfterMs }?.let {
            // Whoever is hurting the player can be out of view; attacks aim by themselves.
            if (worthFighting(it) || it.lowHealth) return startFight(nowMs, true)
        }
        val target = leg!!.camp
        val button = program.prompt!!.find(text.items)
        if (button != null) {
            // Something locked, or a full bag: the button stays whatever is done.
            if (taps++ >= MAX_TAPS) return giveUp(nowMs)
            gone = 0
            tappedAt = target
            return tap(button.box.center, nowMs)
        }
        if (tappedAt == target) {
            // The next one of a group can take a moment to show.
            if (gone++ == 0) return RoutineDecision.Wait
            cleared++
            gathered += target
            return campDone(nowMs)
        }
        if (steps >= MAX_STEPS) {
            // A neighbour's button may have taken this one along.
            if (gathered.none { it.distanceTo(target) <= 2 * PICK_RADIUS }) empty++
            return campDone(nowMs)
        }
        val distance = here!!.distanceTo(target)
        val facing = yaw
        val angle = if (facing != null && distance >= 2) bearing(here!!, target) - facing else steps * 100.0
        steps++
        swings = SWINGS
        // Only a longer step is long enough to tell where the camera looks.
        val far = facing == null || distance > PICK_RADIUS
        if (far) probe = here!! to angle
        return touch(push(angle, if (far) PUSH_MS else NUDGE_MS), nowMs)
    }

    // ---- Shared

    private fun tap(point: NormalizedPoint, nowMs: Long) = touch(GesturePresets.tap(point), nowMs)

    private fun touch(plan: GesturePlan, nowMs: Long): RoutineDecision {
        pendingSinceMs = nowMs
        return RoutineDecision.Perform(plan)
    }

    @Synchronized
    override fun acknowledgeTap(success: Boolean, nowMs: Long) {
        pickUp?.let {
            it.acknowledgeTap(success, nowMs)
            return
        }
        val since = pendingSinceMs ?: return
        if (finished) return
        pendingSinceMs = null
        if (nowMs - since !in 0 until GESTURE_ACK_TIMEOUT_MS) finish("Gesture completion arrived outside its deadline")
        else if (!success) finish("Gesture was cancelled or rejected")
        else {
            completedTaps++
            // While walking and fighting, a slightly older look is still useful; elsewhere it would mislead.
            if (phase != Phase.WALK && phase != Phase.FIGHT) evidenceAfterMs = nowMs
            if (phase == Phase.PAN || phase == Phase.ARRIVE || phase == Phase.OPEN_MAP || phase == Phase.BEACON || phase == Phase.LOOT) phaseMs = nowMs
        }
    }

    @Synchronized
    override fun cancel(reason: String) {
        if (finished) return
        pickUp?.cancel(reason)
        finish(reason.ifBlank { "Stopped by user" })
    }

    private fun summary() =
        if (collecting) "$cleared collected, $empty not there, $unreached not reached" else "$cleared cleared, $empty empty, $unreached not reached"

    private fun describe(detail: String) {
        message = "${program.name} · ${summary()} · $detail"
    }

    private fun finish(reason: String): RoutineDecision.Finished {
        finished = true
        pendingSinceMs = null
        senseRequest = SenseRequest.NONE
        message = reason
        return RoutineDecision.Finished(reason)
    }

    private companion object {
        val IN_WORLD = setOf(Phase.WALK, Phase.SEARCH, Phase.FIGHT, Phase.LOOT, Phase.PICK)
        const val FRESH_FRAME_MS = 700L
        const val HUD_MS = 2_500L
        const val SLOW_HUD_MS = 4_000L
        const val TURN_MS = 300L
        val SWITCH_MAP = TextQuery("Switch Map|切换地图|切換地圖")
        val BEACON_NAME = TextQuery("Resonance Beacon|Resonance Nexus|共鸣信标|中枢信标|共鳴信標|中樞信標")
        val FAST_TRAVEL = TextQuery("Fast Travel|快速旅行")
        val TRACK = TextQuery("Track|追踪|追蹤")
        val MAP_BUTTON = NormalizedRect(0.7f, 0.8f, 1f, 1f)
        val MARKERS = TextQuery("Custom Marker|标记|標記")
        val PANEL = NormalizedRect(0.55f, 0f, 1f, 1f)

        /** Where the opened map shows the player, and how far one metre is, in fractions of the height. */
        const val PLAYER_X = 0.5007f
        const val PLAYER_Y = 0.495f
        const val DEFAULT_SCALE = 1.70 / 1224
        const val MINIMAP_SCALE = DEFAULT_SCALE / 2.69
        /**
         * How much further than the finger the map moves, for the sea, where it cannot be measured.
         * It differs by half a percent between trips, which [NEAR_BEACON] makes up for.
         */
        const val DRAG_GAIN = 1.028f
        /** Four 15 km trips on the phone were exact sideways and up to 184 pixels of 1224 off up or down. */
        val NEAR_BEACON = listOf(56, -56, 112, -112, 168, -168, 224, -224).map { it / 1224f }
        const val MAX_DRAG_X = 0.22f
        const val MAX_DRAG_Y = 0.45f

        const val FIRST_READS = 3
        /** Looking for an echo took over five seconds on a hot phone. */
        const val MAX_AGE_MS = 8_000L
        const val MAX_ENEMY_AGE_MS = 1_500L
        const val UNREADABLE_MS = 15_000L
        const val MAP_OPEN_MS = 15_000L
        const val LEARN_MS = 25_000L
        const val SETTLE_MS = 900L
        const val TRAVEL_MS = 90_000L
        /** A hot phone needed 90 seconds for 15 km. */
        const val PAN_MS_PER_METER = 12
        const val PANEL_MS = 10_000L
        const val LEAVE_MS = 3_000L
        const val ARRIVE_MS = 45_000L
        const val ARRIVAL = 80.0
        const val CLOSE_MS = 2_000L
        const val MAX_CLOSES = 4
        const val MAX_BAD_BEACONS = 3
        const val MAX_LOCKED = 8

        const val PUSH_MS = 600L
        const val NUDGE_MS = 250L
        const val PICK_RADIUS = 3.0
        const val NEAR_ITEM = 10.0
        const val MAX_STEPS = 9
        const val MAX_TAPS = 4
        const val SWINGS = 2
        const val NEAR_BAR = 0.05f
        const val SWING_MS = 1_200L
        const val MAX_AMBUSHES = 4
        const val ARRIVED = 6.0
        const val ENGAGE = 25.0
        const val WALK_BASE_MS = 90_000L
        const val MS_PER_METER = 1_000
        const val STUCK_MS = 3_000L
        const val CLIMB_MS = 3_000L
        const val FALL = 4
        /** Metres per second. */
        const val RUN_SPEED = 4.0

        const val LOOKS = 6
        const val LOOK = 0.2f
        const val CALM_MS = 3_500L
        const val FIGHT_MS = 120_000L
        const val SWITCH_MS = 2_500L
        const val MAX_SWITCHES = 4
        const val MAX_HEALS = 3
        const val READY = 0.85
        const val LOOT_MS = 20_000L

        fun bearing(from: Place, to: Place): Double =
            atan2((to.x - from.x).toDouble(), (from.y - to.y).toDouble()) * 180 / PI

        /** The same turn between -180 and 180. */
        fun turn(degrees: Double): Double = ((degrees % 360) + 540) % 360 - 180
    }
}
