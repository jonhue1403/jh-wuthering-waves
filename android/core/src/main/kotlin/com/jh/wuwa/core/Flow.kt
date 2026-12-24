package com.jh.wuwa.core

enum class StepKind(val title: String, val needsImage: Boolean, val needsRotation: Boolean) {
    TAP_IMAGE("Tap when seen", true, false),
    WAIT_IMAGE("Wait until seen", true, false),
    REPEAT_UNTIL_IMAGE("Repeat controls until seen", true, true),
    PERFORM("Run controls once", false, true),
    PAUSE("Pause", false, false),
}

enum class OnTimeout { STOP, SKIP }

/** A step may be saved unfinished; [Flow.problems] lists what is still missing. */
data class FlowStep(
    val kind: StepKind,
    val label: String,
    val image: VisualTemplate? = null,
    val rotation: String = "",
    /** Time limit for image steps; exact duration for [StepKind.PAUSE]. */
    val timeoutMs: Long = 30_000,
    val onTimeout: OnTimeout = OnTimeout.STOP,
    val matchThreshold: Double = 0.95,
    /** Turn off only for buttons that stay visible after a tap, such as menu tabs. */
    val waitUntilGone: Boolean = true,
) {
    init {
        require(label.isNotBlank() && label.length <= 80 && label.none { it.isISOControl() }) {
            "Give the step a short name"
        }
        require(timeoutMs in 250L..600_000L) { "A step may take between 0.25 and 600 seconds" }
        require(matchThreshold.isFinite() && matchThreshold in 0.80..1.0) {
            "Match threshold must be between 0.80 and 1.0"
        }
        require(rotation.length <= 2000) { "The rotation is too long" }
    }
}

data class Flow(
    val id: String,
    val name: String,
    val targetPackage: String,
    val steps: List<FlowStep>,
    val loops: Int = 1,
    val maxDurationMs: Long = 3_600_000,
) {
    init {
        require(id.length in 1..64 && id.all { it.isLetterOrDigit() || it == '-' }) { "Invalid flow id" }
        requireProgramIdentity(name, targetPackage)
        require(steps.size <= MAX_STEPS) { "A flow may contain at most $MAX_STEPS steps" }
        require(loops in 1..500) { "Choose between 1 and 500 loops" }
        require(maxDurationMs in 1_000L..14_400_000L) { "A flow may run for at most 4 hours" }
    }

    /** Everything the user still has to set up; empty means the flow can run. */
    fun problems(layout: ControlLayout?): List<String> = buildList {
        if (steps.isEmpty()) add("Add at least one step")
        val images = steps.filter { it.kind.needsImage }.mapNotNull { it.image }
        steps.forEachIndexed { index, step ->
            val where = "Step ${index + 1} (${step.label})"
            if (step.kind.needsImage && step.image == null) add("$where: choose its image")
            if (step.kind.needsRotation) {
                val rotation = runCatching { Rotation.parse(step.rotation) }
                    .onFailure { add("$where: ${it.message}") }.getOrNull()
                val missing = rotation?.controls.orEmpty().filter { layout?.points?.containsKey(it) != true }
                if (missing.isNotEmpty()) {
                    add("$where: set the position of ${missing.joinToString { it.title }}")
                } else if (rotation != null && layout != null) {
                    runCatching { rotation.beats(layout) }.onFailure { add("$where: ${it.message}") }
                }
            }
        }
        val sizes = images.map { it.frameWidth to it.frameHeight }.toMutableSet()
        if (layout != null && steps.any { it.kind.needsRotation }) sizes += layout.frameWidth to layout.frameHeight
        if (sizes.size > 1) add("Images and controls come from different screen sizes; capture them again")
        if (steps.isNotEmpty() && steps.none { it.kind.needsImage || it.kind.needsRotation }) add("Add a step that uses an image or the game controls")
    }

    companion object { const val MAX_STEPS = 40 }
}

/** A complete flow bound to the control positions it was checked against. */
class FlowProgram(val flow: Flow, val layout: ControlLayout?) : AutomationProgram {
    override val name: String get() = flow.name
    override val targetPackage: String get() = flow.targetPackage
    override val frameWidth: Int
    override val frameHeight: Int

    init {
        val problems = flow.problems(layout)
        require(problems.isEmpty()) { problems.joinToString("\n") }
        val image = flow.steps.firstNotNullOfOrNull { step -> step.image.takeIf { step.kind.needsImage } }
        frameWidth = image?.frameWidth ?: requireNotNull(layout).frameWidth
        frameHeight = image?.frameHeight ?: requireNotNull(layout).frameHeight
    }

    override fun start(nowMs: Long): AutomationRunner = FlowRunner(this, nowMs)
}
