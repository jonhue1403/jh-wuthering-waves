package com.jh.wuwa.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** Why a flow ended. A flow that runs another one may carry on after a [CONDITION]. */
enum class FlowOutcome { COMPLETED, CONDITION, FAILED }

/**
 * Runs the steps of a flow in order, then loops. Steps advance only on several distinct
 * fresh observations. Something that was tapped is never tapped again within the step:
 * the runner waits for it to disappear, so a slow game cannot be made to confirm twice.
 */
class FlowRunner(override val program: FlowProgram, private val startedAtMs: Long) : AutomationRunner {
    private val flow = program.flow
    private val images = flow.steps.map { step -> step.image?.let { it.copy(samples = it.samples.copyOf()) } }
    private val queries = flow.steps.map { step ->
        if (step.kind.needsText && step.kind != StepKind.CHECK_NUMBER) TextQuery(step.text) else null
    }
    private val rows = flow.steps.map { step ->
        step.rowText.takeIf { step.kind == StepKind.TAP_TEXT && it.isNotBlank() }?.let(::TextQuery)
    }
    private val beats = flow.steps.map { step ->
        if (!step.kind.needsRotation) emptyList()
        else Rotation.parse(step.rotation).beats(program.layout ?: ANY_SCREEN)
    }

    /**
     * Steps that scroll, turn or walk until a text shows. They look before every move: on a slow phone the
     * wanted row would otherwise scroll away while it is being read. A fight cannot wait for that.
     */
    private val careful = flow.steps.map { step ->
        step.kind == StepKind.REPEAT_UNTIL_TEXT && Rotation.parse(step.rotation).controls.all {
            it == GameControl.STICK_CENTER || it == GameControl.STICK_EDGE
        }
    }

    @Volatile private var ownTaps = 0
    @Volatile private var child: FlowRunner? = null
    override val completedTaps: Int get() = ownTaps + (child?.completedTaps ?: 0)
    @Volatile override var message: String = "Starting ${flow.name}"
        private set
    @Volatile override var finished: Boolean = false
        private set
    @Volatile var outcome: FlowOutcome? = null
        private set
    @Volatile var completedLoops: Int = 0
        private set
    @Volatile var stepIndex: Int = 0
        private set

    override val senseRequest: SenseRequest
        get() {
            if (finished) return SenseRequest.NONE
            child?.let { return it.senseRequest }
            val step = flow.steps[stepIndex]
            return when {
                step.kind.reads -> SenseRequest(
                    true, step.area, step.kind == StepKind.WALK_TO_ECHO, marker = step.kind == StepKind.WALK_TO_REWARD,
                )
                step.kind == StepKind.FIND_POSITION -> SenseRequest(map = mapRequest)
                else -> SenseRequest.NONE
            }
        }

    private var stepStartedMs = startedAtMs
    private var lastFrameMs = -1L
    private var lastTextMs = -1L
    private var lastEchoMs = -1L
    private var lastMarkerMs = -1L
    /** Only observations captured after this moment may confirm the current step. */
    private var evidenceAfterMs = startedAtMs
    private var matched = 0
    private var absent = 0
    /** Recognition results seen in this step. Slow phones must not time out before reading. */
    private var reads = 0
    private var firstReadSeen = false
    private var firstReadWantedMs: Long? = null
    private var lastPosition: NormalizedPoint? = null
    private var lastNumber: Int? = null
    private var tappedAt: NormalizedPoint? = null
    private var searchTurns = 0
    private var farEcho = false
    private var mapRequest: MapRequest? = null
    private var lastMapMs = -1L
    private var lastZoom = 0.0
    private var looks = 0
    private var finds = 0
    private var mapSummary = ""
    /** Other flows that ended before finishing even once, for the closing message. */
    private val skipped = mutableListOf<String>()
    private var beatIndex = 0
    private var restUntilMs = 0L
    private var pendingSinceMs: Long? = null

    init { require(startedAtMs >= 0) { "Start timestamp must be non-negative" } }

    @Synchronized
    override fun update(
        frame: GrayFrame?,
        nowMs: Long,
        targetActive: Boolean,
        captureActive: Boolean,
        senses: Senses,
    ): RoutineDecision {
        if (finished) return RoutineDecision.Finished(message)
        if (nowMs < startedAtMs) return fail("Monotonic clock changed; start a new session")
        if (!captureActive) return fail("Screen capture ended")
        if (!targetActive) return fail("Target app is no longer active")
        if (frame != null && program.frameWidth != 0 &&
            (frame.width != program.frameWidth || frame.height != program.frameHeight)
        ) return fail("Capture dimensions changed; calibrate the flow again")
        pendingSinceMs?.let {
            return if (nowMs - it >= GESTURE_ACK_TIMEOUT_MS) fail("Gesture did not complete; stopped")
            else RoutineDecision.Wait
        }
        if (nowMs - startedAtMs >= flow.maxDurationMs) return finish("Flow reached its time limit", FlowOutcome.CONDITION)

        val step = flow.steps[stepIndex]
        if (step.kind == StepKind.RUN_FLOW) return runChild(step, frame, nowMs, senses)
        if (step.kind == StepKind.PAUSE) {
            describe("pausing")
            return if (nowMs - stepStartedMs >= step.timeoutMs) advance(nowMs) else RoutineDecision.Wait
        }

        val freshFrame = frame?.takeIf { nowMs - it.capturedAtMs in 0..MAX_FRAME_AGE_MS }
        val decision = when {
            freshFrame == null -> {
                if (step.kind.needsImage) { matched = 0; absent = 0 }
                describe("waiting for a fresh game frame")
                null
            }
            step.kind.needsImage -> observeImage(freshFrame, step, nowMs)
            step.kind.reads -> observeText(senses, step, nowMs)
            step.kind == StepKind.FIND_POSITION -> observeMap(senses, nowMs)
            else -> null
        }
        if (decision != null) return decision

        if (timedOut(step, nowMs)) return when {
            step.kind != StepKind.FIND_POSITION -> unmet(step, nowMs, "time limit reached")
            mapRequest?.phase != MapPhase.LOCATE -> unmet(step, nowMs, "the map was not recognised")
            finds * 2 > looks -> {
                mapSummary = " · position found in $finds of $looks looks"
                advance(nowMs)
            }
            else -> unmet(step, nowMs, "position found in only $finds of $looks looks")
        }
        if (freshFrame == null) return RoutineDecision.Wait
        if (step.kind == StepKind.WALK_TO_ECHO) return steer(senses, step, nowMs)
        if (step.kind == StepKind.WALK_TO_REWARD) return approach(senses, step, nowMs)
        // Hold fire while the end condition is being confirmed, so attacks do not land on it.
        if (!step.kind.needsRotation || matched > 0 || nowMs < restUntilMs) return RoutineDecision.Wait
        if (careful[stepIndex] && lastTextMs <= evidenceAfterMs) return RoutineDecision.Wait
        return perform(step, freshFrame, nowMs)
    }

    private fun timedOut(step: FlowStep, nowMs: Long): Boolean {
        if (!step.kind.canFail) return false
        val elapsed = nowMs - stepStartedMs
        if (elapsed < step.timeoutMs) return false
        // Reads can take over a second each, so one that agrees so far still gets its confirming read.
        val confirming = matched > 0 || absent > 0
        return !step.kind.reads || (reads >= REQUIRED_READS && !confirming) || elapsed >= step.timeoutMs + READ_GRACE_MS
    }

    /** The step did not get what it was looking for. */
    private fun unmet(step: FlowStep, nowMs: Long, reason: String): RoutineDecision =
        if (step.onTimeout == OnTimeout.SKIP) advance(nowMs, step.skipSteps)
        else finish(
            "Stopped at step ${stepIndex + 1} (${step.label}): $reason after $completedLoops loops",
            FlowOutcome.CONDITION,
        )

    private fun runChild(step: FlowStep, frame: GrayFrame?, nowMs: Long, senses: Senses): RoutineDecision {
        val active = child ?: FlowRunner(requireNotNull(program.children[stepIndex]), nowMs).also {
            it.firstReadSeen = firstReadSeen
            child = it
        }
        val decision = active.update(frame, nowMs, targetActive = true, captureActive = true, senses = senses)
        firstReadSeen = active.firstReadSeen
        if (decision !is RoutineDecision.Finished) {
            describe(active.message)
            return decision
        }
        ownTaps += active.completedTaps
        child = null
        return when (active.outcome) {
            FlowOutcome.COMPLETED -> advance(nowMs)
            FlowOutcome.CONDITION -> if (step.onTimeout == OnTimeout.SKIP) {
                if (active.completedLoops == 0) skipped += "${step.label}: ${decision.reason}"
                advance(nowMs, step.skipSteps)
            } else finish("${step.label}: ${decision.reason}", FlowOutcome.CONDITION)
            else -> fail("${step.label}: ${decision.reason}")
        }
    }

    private fun perform(step: FlowStep, frame: GrayFrame, nowMs: Long): RoutineDecision {
        val sequence = beats[stepIndex]
        // One full pass at most: a rotation whose buttons are all on cooldown must not spin.
        repeat(sequence.size) {
            if (beatIndex >= sequence.size) {
                if (step.kind == StepKind.PERFORM) return advance(nowMs)
                beatIndex = 0
            }
            when (val beat = sequence[beatIndex++]) {
                is RotationBeat.Wait -> {
                    restUntilMs = nowMs + beat.durationMs
                    return RoutineDecision.Wait
                }
                is RotationBeat.Touch -> {
                    val ready = beat.onlyWhen == null ||
                        TemplateMatcher.similarity(frame, beat.onlyWhen) >= READY_THRESHOLD
                    if (ready) {
                        if (step.kind == StepKind.PERFORM) describe("running controls")
                        return touch(beat.plan, nowMs)
                    }
                }
            }
        }
        return if (step.kind == StepKind.PERFORM && beatIndex >= sequence.size) advance(nowMs) else RoutineDecision.Wait
    }

    private fun touch(plan: GesturePlan, nowMs: Long): RoutineDecision {
        pendingSinceMs = nowMs
        return RoutineDecision.Perform(plan)
    }

    /** Null means keep going; otherwise the step tapped or moved on. */
    private fun observeImage(frame: GrayFrame, step: FlowStep, nowMs: Long): RoutineDecision? {
        if (frame.capturedAtMs <= lastFrameMs || frame.capturedAtMs <= evidenceAfterMs) return null
        if (lastFrameMs >= 0 && frame.capturedAtMs - lastFrameMs > MAX_FRAME_AGE_MS) {
            matched = 0
            absent = 0
        }
        lastFrameMs = frame.capturedAtMs
        val image = requireNotNull(images[stepIndex])
        val similarity = TemplateMatcher.seen(frame, image)
        if (tappedAt != null) {
            absent = if (similarity < step.matchThreshold - DISAPPEAR_MARGIN) absent + 1 else 0
            describe("tapped, waiting for it to disappear")
            return if (absent >= ABSENT_FRAMES_REQUIRED) advance(nowMs) else null
        }
        matched = if (similarity >= step.matchThreshold) matched + 1 else 0
        // Showing the score lets the user tune the threshold on their own phone.
        describe("match ${percent(similarity)}, needs ${percent(step.matchThreshold)}")
        if (matched < STABLE_FRAMES) return null
        return if (step.kind == StepKind.TAP_IMAGE) tap(image.region.center, nowMs) else advance(nowMs)
    }

    private fun observeText(senses: Senses, step: FlowStep, nowMs: Long): RoutineDecision? {
        val text = senses.text
        if (text == null || text.capturedAtMs <= lastTextMs || text.capturedAtMs <= evidenceAfterMs ||
            nowMs - text.capturedAtMs !in 0..MAX_READING_AGE_MS || text.area != step.area
        ) {
            if (!firstReadSeen) {
                // The first read also loads the models; do not charge that to the step.
                val since = firstReadWantedMs ?: nowMs.also { firstReadWantedMs = it }
                if (nowMs - since <= MODEL_LOAD_GRACE_MS) {
                    stepStartedMs = nowMs
                    describe("starting text recognition")
                }
            }
            return null
        }
        lastTextMs = text.capturedAtMs
        firstReadSeen = true
        reads++
        return when (step.kind) {
            StepKind.TAP_TEXT -> observeTapText(text.items, step, nowMs)
            StepKind.CHECK_NUMBER -> observeNumber(text.items, step, nowMs)
            StepKind.COUNT_TEXT -> {
                val count = requireNotNull(queries[stepIndex]).countDistinct(text.items)
                describe("found $count, needs ${step.number}")
                confirm(count >= step.number, nowMs)
            }
            else -> {
                val found = requireNotNull(queries[stepIndex]).find(text.items)
                describe(if (found == null) "looking for \"${step.text}\"" else "found \"${found.text}\"")
                confirm(found != null, nowMs)
            }
        }
    }

    private fun confirm(seen: Boolean, nowMs: Long): RoutineDecision? {
        matched = if (seen) matched + 1 else 0
        return if (matched >= REQUIRED_READS) advance(nowMs) else null
    }

    private fun observeTapText(items: List<TextItem>, step: FlowStep, nowMs: Long): RoutineDecision? {
        val query = requireNotNull(queries[stepIndex])
        val tapped = tappedAt
        if (tapped != null) {
            // The same words may exist elsewhere, so only the tapped spot counts.
            val still = items.any { query.find(listOf(it)) != null && near(it.box.center, tapped) }
            absent = if (still) 0 else absent + 1
            describe("tapped, waiting for it to disappear")
            return if (absent >= REQUIRED_READS) advance(nowMs) else null
        }
        val row = rows[stepIndex]
        val found = if (row == null) query.find(items) else query.findInRow(items, row)
        val position = found?.box?.center
        val previous = lastPosition
        matched = when {
            position == null -> 0
            previous != null && near(position, previous) -> matched + 1
            else -> 1
        }
        lastPosition = position
        describe(if (found == null) "looking for \"${step.text}\"" else "found \"${found.text}\"")
        return if (position != null && matched >= REQUIRED_READS) tap(position, nowMs) else null
    }

    private fun observeNumber(items: List<TextItem>, step: FlowStep, nowMs: Long): RoutineDecision? {
        val value = TextQuery.number(items, step.text)
        val agreed = value != null && value == lastNumber
        lastNumber = value
        describe(if (value == null) "looking for a number next to \"${step.text}\"" else "read $value, needs ${step.number}")
        if (!agreed) return null
        return if (requireNotNull(value) >= step.number) advance(nowMs)
        else unmet(step, nowMs, "$value is below ${step.number}")
    }

    /** Learns the full map around the player, closes it, then follows the position until the time limit. */
    private fun observeMap(senses: Senses, nowMs: Long): RoutineDecision? {
        val request = mapRequest ?: MapRequest(
            MapLocator(requireNotNull(program.layout).point(GameControl.MINIMAP)), MapPhase.REMEMBER_MINIMAP,
        ).also { mapRequest = it }
        val reading = senses.map
        if (reading == null || reading.phase != request.phase || reading.capturedAtMs <= lastMapMs ||
            reading.capturedAtMs <= evidenceAfterMs || nowMs - reading.capturedAtMs !in 0..MAX_READING_AGE_MS
        ) return null
        lastMapMs = reading.capturedAtMs
        val point = reading.point
        when (request.phase) {
            MapPhase.REMEMBER_MINIMAP -> {
                mapRequest = request.copy(phase = MapPhase.LEARN_MAP)
                describe("opening the map")
                return touch(GesturePresets.tap(program.layout!!.point(GameControl.MINIMAP)), nowMs)
            }
            MapPhase.LEARN_MAP -> {
                // Two agreeing looks, so a map that is still sliding open is not learned.
                matched = if (point == null) 0 else if (abs(reading.zoom - lastZoom) <= lastZoom * 0.03) matched + 1 else 1
                lastZoom = reading.zoom
                describe("comparing the map, match ${percent(reading.score)}")
                if (matched < REQUIRED_READS) return null
                matched = 0
                mapRequest = request.copy(phase = MapPhase.LOCATE)
                stepStartedMs = nowMs
                pendingSinceMs = nowMs
                describe("map recognised, closing it")
                return RoutineDecision.Back
            }
            MapPhase.LOCATE -> {
                looks++
                if (point != null) finds++
                describe(
                    (if (point == null) "position unknown" else
                        "at ${percent(point.x.toDouble())} across, ${percent(point.y.toDouble())} down") +
                        ", match ${percent(reading.score)}, found $finds of $looks",
                )
                return null
            }
        }
    }

    /** Turns towards the nearest dropped echo and walks until its prompt text is confirmed. */
    private fun steer(senses: Senses, step: FlowStep, nowMs: Long): RoutineDecision {
        val echoes = senses.echoes
        if (matched > 0 || echoes == null || echoes.capturedAtMs <= lastEchoMs ||
            echoes.capturedAtMs <= evidenceAfterMs || nowMs - echoes.capturedAtMs !in 0..MAX_READING_AGE_MS
        ) return RoutineDecision.Wait
        lastEchoMs = echoes.capturedAtMs
        val layout = requireNotNull(program.layout)
        // The largest box is the closest echo.
        val target = echoes.boxes.maxByOrNull { (it.right - it.left) * (it.bottom - it.top) }
        if (target == null) {
            if (searchTurns++ >= MAX_SEARCH_TURNS) return unmet(step, nowMs, "no dropped echo found")
            farEcho = false
            describe("looking around for an echo")
            return touch(GesturePresets.look(SEARCH_TURN, 0f), nowMs)
        }
        searchTurns = 0
        describe("walking to an echo")
        // Seen by a camera behind the player, whatever stands lower on the screen stands closer.
        // Distances are in camera heights, about two metres.
        val height = (target.bottom - HORIZON).coerceAtLeast(0.03f).toDouble()
        val right = (target.center.x - 0.5) * layout.frameWidth / layout.frameHeight / height
        val ahead = LENS * (1 / height - 1 / (FEET - HORIZON))
        farEcho = hypot(right, ahead) > FAR
        return touch(
            GesturePresets.holdStick(
                layout.point(GameControl.STICK_CENTER), layout.stickTarget(Math.toDegrees(atan2(right, ahead))),
                (hypot(right, ahead) * WALK_MS).toLong().coerceIn(150, 700),
            ), nowMs,
        )
    }

    /** Turns the camera until the reward marker is in front, then walks to it until its prompt is confirmed. */
    private fun approach(senses: Senses, step: FlowStep, nowMs: Long): RoutineDecision {
        val marker = senses.marker
        if (matched > 0 || marker == null || marker.capturedAtMs <= lastMarkerMs ||
            marker.capturedAtMs <= evidenceAfterMs || nowMs - marker.capturedAtMs !in 0..MAX_READING_AGE_MS
        ) return RoutineDecision.Wait
        lastMarkerMs = marker.capturedAtMs
        farEcho = false
        val layout = requireNotNull(program.layout)
        val point = marker.point
        if (point == null) {
            if (searchTurns++ >= MAX_SEARCH_TURNS) return unmet(step, nowMs, "no reward marker found")
            describe("looking around for the reward marker")
            return touch(GesturePresets.look(SEARCH_TURN, 0f), nowMs)
        }
        searchTurns = 0
        val right = (point.x - 0.5) * layout.frameWidth / layout.frameHeight
        if (hypot((point.x - 0.5) / MARKER_ACROSS, (point.y - 0.5) / MARKER_DOWN) > MARKER_EDGE) {
            describe("turning to the reward")
            // Beside the player the reward is only just out of view, and a large turn would swing past it.
            val turn = if (point.y > 0.6f) MAX_TURN else MAX_TURN / 2
            return touch(GesturePresets.look(if (right < 0) -turn else turn, 0f), nowMs)
        }
        describe("walking to the reward")
        farEcho = point.y < 0.5
        return touch(
            GesturePresets.holdStick(
                layout.point(GameControl.STICK_CENTER),
                layout.stickTarget(Math.toDegrees(atan2(right, (FEET - point.y).coerceAtLeast(0.05)))),
                if (farEcho) 700 else 400,
            ), nowMs,
        )
    }

    private fun near(a: NormalizedPoint, b: NormalizedPoint) = abs(a.x - b.x) <= NEAR && abs(a.y - b.y) <= NEAR

    private fun tap(point: NormalizedPoint, nowMs: Long): RoutineDecision {
        describe("tapping")
        lastPosition = point
        pendingSinceMs = nowMs
        return RoutineDecision.Tap(point)
    }

    @Synchronized
    override fun acknowledgeTap(success: Boolean, nowMs: Long) {
        child?.let {
            it.acknowledgeTap(success, nowMs)
            return
        }
        val dispatchedAt = pendingSinceMs ?: return
        if (finished) return
        pendingSinceMs = null
        if (nowMs < dispatchedAt || nowMs - dispatchedAt >= GESTURE_ACK_TIMEOUT_MS) {
            fail("Gesture completion arrived outside its deadline")
            return
        }
        if (!success) {
            fail("Gesture was cancelled or rejected")
            return
        }
        ownTaps += 1
        val step = flow.steps[stepIndex]
        // Look again after every move. On a long way, a look while walking is good enough and saves half the time.
        if (step.kind == StepKind.WALK_TO_ECHO || step.kind == StepKind.WALK_TO_REWARD) evidenceAfterMs = if (farEcho) dispatchedAt else nowMs
        if (step.kind == StepKind.FIND_POSITION || careful[stepIndex]) evidenceAfterMs = nowMs
        if (step.kind != StepKind.TAP_IMAGE && step.kind != StepKind.TAP_TEXT) return
        if (!step.waitUntilGone) {
            advance(nowMs)
            return
        }
        tappedAt = lastPosition
        // A button found just before the limit still gets full time to react.
        stepStartedMs = nowMs
        evidenceAfterMs = nowMs
        matched = 0
        absent = 0
        reads = 0
    }

    @Synchronized
    override fun cancel(reason: String) {
        if (finished) return
        child?.cancel(reason)
        fail(reason.ifBlank { "Stopped by user" })
    }

    private fun advance(nowMs: Long, alsoSkip: Int = 0): RoutineDecision {
        stepIndex += 1 + alsoSkip
        stepStartedMs = nowMs
        evidenceAfterMs = nowMs
        matched = 0
        absent = 0
        reads = 0
        lastPosition = null
        lastNumber = null
        tappedAt = null
        searchTurns = 0
        mapRequest = null
        lastZoom = 0.0
        looks = 0
        finds = 0
        beatIndex = 0
        restUntilMs = 0
        if (stepIndex >= flow.steps.size) {
            stepIndex = 0
            completedLoops += 1
            if (completedLoops >= flow.loops) {
                return finish(
                    "Finished $completedLoops loop${if (completedLoops == 1) "" else "s"}$mapSummary" +
                        skipped.joinToString("") { " · $it" },
                    FlowOutcome.COMPLETED,
                )
            }
        }
        describe("starting")
        return RoutineDecision.Wait
    }

    private fun describe(detail: String) {
        message = "Loop ${completedLoops + 1}/${flow.loops} · step ${stepIndex + 1}/${flow.steps.size} " +
            "${flow.steps[stepIndex].label}: $detail"
    }

    private fun percent(value: Double) = String.format(Locale.ROOT, "%.0f%%", value * 100)

    private fun fail(reason: String) = finish(reason, FlowOutcome.FAILED)

    private fun finish(reason: String, result: FlowOutcome): RoutineDecision.Finished {
        finished = true
        outcome = result
        pendingSinceMs = null
        message = reason
        return RoutineDecision.Finished(reason)
    }

    private companion object {
        const val STABLE_FRAMES = 3
        const val REQUIRED_READS = 2
        const val DISAPPEAR_MARGIN = 0.10
        const val READY_THRESHOLD = 0.85
        /** A hot phone needs over five seconds for a busy page, and nothing moves meanwhile. */
        const val MAX_READING_AGE_MS = 10_000L
        const val READ_GRACE_MS = 10_000L
        const val MODEL_LOAD_GRACE_MS = 30_000L
        const val NEAR = 0.04f
        // ponytail: measured on one phone with the game's normal camera. Every push is followed by another look, so near is enough.
        /** Where the horizon and the player's feet are, from the top of the screen. */
        const val HORIZON = 0.35f
        const val FEET = 0.77
        const val LENS = 1.15
        const val WALK_MS = 450
        const val FAR = 4
        /** About 40 degrees. The player's body hides an echo straight ahead, and a wider turn would skip past it. */
        const val SEARCH_TURN = 0.13f
        const val MAX_SEARCH_TURNS = 12
        /** A marker for something out of sight slides along an oval with these half axes. */
        const val MARKER_ACROSS = 0.33
        const val MARKER_DOWN = 0.277
        const val MARKER_EDGE = 0.94
        const val MAX_TURN = 0.3f

        /** Lets camera and scroll rotations run before any control has been placed. */
        val ANY_SCREEN = ControlLayout(1, 1, emptyMap())
    }
}
