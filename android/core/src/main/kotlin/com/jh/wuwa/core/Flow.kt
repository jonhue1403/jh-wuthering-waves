package com.jh.wuwa.core

enum class StepKind(
    val title: String,
    val needsImage: Boolean = false,
    val needsRotation: Boolean = false,
    val needsText: Boolean = false,
    /** Uses recognition results, so it works on any screen without teaching an image. */
    val reads: Boolean = false,
    val needsNumber: Boolean = false,
    /** Whether [OnTimeout] applies; the remaining kinds always continue. */
    val canFail: Boolean = true,
    /** Controls the step uses by itself, besides those in its rotation. */
    val controls: Set<GameControl> = emptySet(),
) {
    TAP_TEXT("Tap text", needsText = true, reads = true),
    WAIT_TEXT("Wait for text", needsText = true, reads = true),
    REPEAT_UNTIL_TEXT("Repeat controls until text", needsRotation = true, needsText = true, reads = true),
    CHECK_NUMBER("Check a number", needsText = true, reads = true, needsNumber = true),
    COUNT_TEXT("Count matching texts", needsText = true, reads = true, needsNumber = true),
    WALK_TO_ECHO(
        "Walk to a dropped echo", needsText = true, reads = true,
        controls = setOf(GameControl.STICK_CENTER, GameControl.STICK_EDGE),
    ),
    WALK_TO_REWARD(
        "Walk to the reward marker", needsText = true, reads = true,
        controls = setOf(GameControl.STICK_CENTER, GameControl.STICK_EDGE),
    ),
    FIND_POSITION("Find my position on the map", controls = setOf(GameControl.MINIMAP)),
    TAP_IMAGE("Tap when seen", needsImage = true),
    WAIT_IMAGE("Wait until seen", needsImage = true),
    REPEAT_UNTIL_IMAGE("Repeat controls until seen", needsImage = true, needsRotation = true),
    PERFORM("Run controls once", needsRotation = true, canFail = false),
    PAUSE("Pause", canFail = false),
    RUN_FLOW("Run another flow"),
}

enum class OnTimeout { STOP, SKIP }

/** A step may be saved unfinished; [Flow.problems] lists what is still missing. */
data class FlowStep(
    val kind: StepKind,
    val label: String,
    val image: VisualTemplate? = null,
    val rotation: String = "",
    /** Time limit for steps that look for something; exact duration for [StepKind.PAUSE]. */
    val timeoutMs: Long = 30_000,
    val onTimeout: OnTimeout = OnTimeout.STOP,
    val matchThreshold: Double = 0.95,
    /** Turn off only for buttons that stay visible after a tap, such as menu tabs. */
    val waitUntilGone: Boolean = true,
    /** Alternatives separated by `|`, see [TextQuery]. For CHECK_NUMBER, text on the number's line. */
    val text: String = "",
    /** For TAP_TEXT: tap the match on the same row as this text. */
    val rowText: String = "",
    /** Limits reading to one part of the screen. */
    val area: NormalizedRect? = null,
    /** The minimum for CHECK_NUMBER and COUNT_TEXT. */
    val number: Int = 1,
    /** With [OnTimeout.SKIP]: how many of the following steps to skip as well. */
    val skipSteps: Int = 0,
    /** For RUN_FLOW. */
    val flowId: String = "",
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
        require(text.length <= 500 && rowText.length <= 500) { "The text to look for is too long" }
        require(number in 0..1_000_000) { "Use a number between 0 and 1000000" }
        require(skipSteps in 0..Flow.MAX_STEPS) { "Skip at most ${Flow.MAX_STEPS} steps" }
        require(flowId.length <= 64) { "Invalid flow id" }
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

    /**
     * Everything the user still has to set up, including inside flows this one runs;
     * empty means the flow can run.
     */
    fun problems(layout: ControlLayout?, library: Collection<Flow> = emptyList()): List<String> {
        val flows = library.associateBy { it.id }
        val own = ownProblems(layout, flows, listOf(id))
        val sizes = captureSizes(layout, flows)
        return if (sizes.size <= 1) own
        else own + "Images and controls come from different screen sizes; capture them again"
    }

    private fun ownProblems(layout: ControlLayout?, library: Map<String, Flow>, path: List<String>): List<String> =
        buildList {
            if (steps.isEmpty()) add("Add at least one step")
            else if (steps.all { it.kind == StepKind.PAUSE }) add("Add a step that does more than pause")
            steps.forEachIndexed { index, step ->
                val where = "Step ${index + 1} (${step.label})"
                stepProblems(step, layout).forEach { add("$where: $it") }
                if (step.kind == StepKind.RUN_FLOW) {
                    val child = library[step.flowId]
                    when {
                        child == null -> add("$where: choose which flow to run")
                        child.id in path -> add("$where: a flow cannot run itself")
                        path.size >= MAX_DEPTH -> add("$where: flows are nested too deeply")
                        child.targetPackage != targetPackage -> add("$where: that flow belongs to another game")
                        else -> child.ownProblems(layout, library, path + child.id)
                            .forEach { add("$where → $it") }
                    }
                }
            }
        }

    private fun stepProblems(step: FlowStep, layout: ControlLayout?): List<String> = buildList {
        val kind = step.kind
        if (kind.needsImage && step.image == null) add("choose its image")
        if (kind.needsText) {
            if (kind == StepKind.CHECK_NUMBER) {
                if (TextQuery.normalize(step.text).isEmpty()) add("write the text next to the number, for example /240")
            } else runCatching { TextQuery(step.text) }.onFailure { add(it.message.orEmpty()) }
        }
        if (kind == StepKind.TAP_TEXT && step.rowText.isNotBlank()) {
            runCatching { TextQuery(step.rowText) }.onFailure { add("row text: ${it.message}") }
        }
        val rotation = if (!kind.needsRotation) null
        else runCatching { Rotation.parse(step.rotation) }.onFailure { add(it.message.orEmpty()) }.getOrNull()
        val controls = kind.controls + rotation?.controls.orEmpty()
        val missing = controls.filter { layout?.points?.containsKey(it) != true }
        if (missing.isNotEmpty()) add("set the position of ${missing.joinToString { it.title }}")
        else runCatching {
            if (layout != null && rotation != null) rotation.beats(layout)
            if (layout != null && (kind == StepKind.WALK_TO_ECHO || kind == StepKind.WALK_TO_REWARD)) layout.stickTarget(MoveDirection.FORWARD)
        }.onFailure { add(it.message.orEmpty()) }
    }

    /** Capture sizes the flow depends on. Text steps and camera moves work on any screen. */
    internal fun captureSizes(
        layout: ControlLayout?,
        library: Map<String, Flow>,
        path: List<String> = listOf(id),
    ): Set<Pair<Int, Int>> = steps.flatMapTo(mutableSetOf()) { step ->
        buildSet {
            if (step.kind.needsImage) step.image?.let { add(it.frameWidth to it.frameHeight) }
            val usesLayout = step.kind.controls.isNotEmpty() || (step.kind.needsRotation &&
                runCatching { Rotation.parse(step.rotation).controls.isNotEmpty() }.getOrDefault(false))
            if (usesLayout && layout != null) add(layout.frameWidth to layout.frameHeight)
            val child = library[step.flowId].takeIf { step.kind == StepKind.RUN_FLOW }
            if (child != null && child.id !in path && path.size < MAX_DEPTH) {
                addAll(child.captureSizes(layout, library, path + child.id))
            }
        }
    }

    companion object {
        const val MAX_STEPS = 40
        const val MAX_DEPTH = 4
    }
}

/** A complete flow bound to the control positions and other flows it was checked against. */
class FlowProgram(
    val flow: Flow,
    val layout: ControlLayout?,
    library: Collection<Flow> = emptyList(),
) : AutomationProgram {
    override val name: String get() = flow.name
    override val targetPackage: String get() = flow.targetPackage
    override val frameWidth: Int
    override val frameHeight: Int
    internal val children: List<FlowProgram?>

    init {
        val problems = flow.problems(layout, library)
        require(problems.isEmpty()) { problems.joinToString("\n") }
        val size = flow.captureSizes(layout, library.associateBy { it.id }).singleOrNull()
        frameWidth = size?.first ?: 0
        frameHeight = size?.second ?: 0
        children = flow.steps.map { step ->
            if (step.kind != StepKind.RUN_FLOW) null
            else FlowProgram(library.first { it.id == step.flowId }, layout, library)
        }
    }

    override fun start(nowMs: Long): AutomationRunner = FlowRunner(this, nowMs)
}
