package com.jh.wuwa.core

import java.util.Locale

/**
 * Runs the steps of a flow in order, then loops. Image steps advance only on
 * several distinct fresh frames, and a tapped image is never tapped again: the
 * runner waits for it to disappear, so a slow game cannot be made to confirm twice.
 */
class FlowRunner(override val program: FlowProgram, private val startedAtMs: Long) : AutomationRunner {
    private val flow = program.flow
    private val images = flow.steps.map { step -> step.image?.let { it.copy(samples = it.samples.copyOf()) } }
    private val beats = flow.steps.map { step ->
        if (step.kind.needsRotation) Rotation.parse(step.rotation).beats(requireNotNull(program.layout)) else emptyList()
    }

    @Volatile override var completedTaps: Int = 0
        private set
    @Volatile override var message: String = "Starting ${flow.name}"
        private set
    @Volatile override var finished: Boolean = false
        private set
    @Volatile var completedLoops: Int = 0
        private set
    @Volatile var stepIndex: Int = 0
        private set

    private var stepStartedMs = startedAtMs
    private var lastFrameMs = -1L
    /** Only frames captured after this moment may confirm the current step. */
    private var evidenceAfterMs = startedAtMs
    private var matchedFrames = 0
    private var absentFrames = 0
    private var awaitingDisappearance = false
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
    ): RoutineDecision {
        if (finished) return RoutineDecision.Finished(message)
        if (nowMs < startedAtMs) return finish("Monotonic clock changed; start a new session")
        if (!captureActive) return finish("Screen capture ended")
        if (!targetActive) return finish("Target app is no longer active")
        if (nowMs - startedAtMs >= flow.maxDurationMs) return finish("Flow reached its time limit")
        if (frame != null && (frame.width != program.frameWidth || frame.height != program.frameHeight)) {
            return finish("Capture dimensions changed; calibrate the flow again")
        }
        pendingSinceMs?.let {
            return if (nowMs - it >= GESTURE_ACK_TIMEOUT_MS) finish("Gesture did not complete; stopped")
            else RoutineDecision.Wait
        }

        val step = flow.steps[stepIndex]
        if (step.kind == StepKind.PAUSE) {
            describe("pausing")
            return if (nowMs - stepStartedMs >= step.timeoutMs) advance(nowMs) else RoutineDecision.Wait
        }

        val fresh = frame != null && nowMs - frame.capturedAtMs in 0..MAX_FRAME_AGE_MS
        val image = images[stepIndex].takeIf { step.kind.needsImage }
        if (!fresh) {
            matchedFrames = 0
            absentFrames = 0
            describe("waiting for a fresh game frame")
        } else if (image != null && observe(requireNotNull(frame), image, step)) {
            if (step.kind != StepKind.TAP_IMAGE || awaitingDisappearance) return advance(nowMs)
            describe("tapping")
            pendingSinceMs = nowMs
            return RoutineDecision.Tap(image.region.center)
        }

        if (step.kind != StepKind.PERFORM && nowMs - stepStartedMs >= step.timeoutMs) {
            return if (step.onTimeout == OnTimeout.SKIP) advance(nowMs)
            else finish("Stopped at step ${stepIndex + 1} (${step.label}): time limit reached after $completedLoops loops")
        }
        // Hold fire while the end image is being confirmed, so attacks do not land on it.
        if (!step.kind.needsRotation || !fresh || matchedFrames > 0 || nowMs < restUntilMs) return RoutineDecision.Wait
        return perform(step, nowMs)
    }

    private fun perform(step: FlowStep, nowMs: Long): RoutineDecision {
        val sequence = beats[stepIndex]
        if (beatIndex >= sequence.size) {
            if (step.kind == StepKind.PERFORM) return advance(nowMs)
            beatIndex = 0
        }
        return when (val beat = sequence[beatIndex++]) {
            is RotationBeat.Wait -> {
                restUntilMs = nowMs + beat.durationMs
                RoutineDecision.Wait
            }
            is RotationBeat.Touch -> {
                if (step.kind == StepKind.PERFORM) describe("running controls")
                pendingSinceMs = nowMs
                RoutineDecision.Perform(beat.plan)
            }
        }
    }

    /** True once enough new frames agree that the image appeared, or disappeared after a tap. */
    private fun observe(frame: GrayFrame, image: VisualTemplate, step: FlowStep): Boolean {
        if (frame.capturedAtMs <= lastFrameMs || frame.capturedAtMs <= evidenceAfterMs) return false
        if (lastFrameMs >= 0 && frame.capturedAtMs - lastFrameMs > MAX_FRAME_AGE_MS) {
            matchedFrames = 0
            absentFrames = 0
        }
        lastFrameMs = frame.capturedAtMs
        val similarity = TemplateMatcher.similarity(frame, image)
        if (awaitingDisappearance) {
            absentFrames = if (similarity < step.matchThreshold - DISAPPEAR_MARGIN) absentFrames + 1 else 0
            describe("tapped, waiting for it to disappear")
            return absentFrames >= ABSENT_FRAMES_REQUIRED
        }
        matchedFrames = if (similarity >= step.matchThreshold) matchedFrames + 1 else 0
        // Showing the score lets the user tune the threshold on their own phone.
        describe("match ${percent(similarity)}, needs ${percent(step.matchThreshold)}")
        return matchedFrames >= STABLE_FRAMES
    }

    @Synchronized
    override fun acknowledgeTap(success: Boolean, nowMs: Long) {
        val dispatchedAt = pendingSinceMs ?: return
        if (finished) return
        pendingSinceMs = null
        if (nowMs < dispatchedAt || nowMs - dispatchedAt >= GESTURE_ACK_TIMEOUT_MS) {
            finish("Gesture completion arrived outside its deadline")
            return
        }
        if (!success) {
            finish("Gesture was cancelled or rejected")
            return
        }
        completedTaps += 1
        val step = flow.steps[stepIndex]
        if (step.kind != StepKind.TAP_IMAGE) return
        if (step.waitUntilGone) {
            awaitingDisappearance = true
            // A button found just before the limit still gets full time to react.
            stepStartedMs = nowMs
            evidenceAfterMs = nowMs
            matchedFrames = 0
            absentFrames = 0
        } else advance(nowMs)
    }

    @Synchronized
    override fun cancel(reason: String) {
        if (!finished) finish(reason.ifBlank { "Stopped by user" })
    }

    private fun advance(nowMs: Long): RoutineDecision {
        stepIndex += 1
        stepStartedMs = nowMs
        evidenceAfterMs = nowMs
        matchedFrames = 0
        absentFrames = 0
        awaitingDisappearance = false
        beatIndex = 0
        restUntilMs = 0
        if (stepIndex >= flow.steps.size) {
            stepIndex = 0
            completedLoops += 1
            if (completedLoops >= flow.loops) {
                return finish("Finished $completedLoops loop${if (completedLoops == 1) "" else "s"}")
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

    private fun finish(reason: String): RoutineDecision.Finished {
        finished = true
        pendingSinceMs = null
        message = reason
        return RoutineDecision.Finished(reason)
    }

    private companion object {
        const val STABLE_FRAMES = 3
        const val DISAPPEAR_MARGIN = 0.10
    }
}
