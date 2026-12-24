package com.jh.wuwa.core

/**
 * A starter flow. The user supplies images and control positions; texts are prefilled for
 * the languages the desktop version knows. A RUN_FLOW step names another preset's key.
 */
data class FlowPreset(
    val key: String,
    val title: String,
    val description: String,
    /** The desktop task this follows, for documentation. */
    val desktopTask: String,
    val loops: Int,
    val steps: List<FlowStep>,
) {
    fun create(id: String, targetPackage: String): Flow = Flow(id, title, targetPackage, steps, loops)

    /** This flow first, followed by every flow it runs, linked by freshly made ids. */
    fun createAll(targetPackage: String, newId: () -> String): List<Flow> {
        val presets = linkedMapOf<String, FlowPreset>()
        fun collect(preset: FlowPreset) {
            if (presets.put(preset.key, preset) != null) return
            preset.steps.filter { it.kind == StepKind.RUN_FLOW }.forEach { step ->
                collect(FlowPresets.all.first { it.key == step.flowId })
            }
        }
        collect(this)
        val ids = presets.keys.associateWith { newId() }
        return presets.values.map { preset ->
            val linked = preset.steps.map {
                if (it.kind == StepKind.RUN_FLOW) it.copy(flowId = ids.getValue(it.flowId)) else it
            }
            Flow(ids.getValue(preset.key), preset.title, targetPackage, linked, preset.loops)
        }
    }
}

object FlowPresets {
    private const val COMBAT = "attack*4, skill, attack*4, echo, liberation, char2, attack*4, char3, attack*4, skill"
    private const val WALK = "move forward 1000"

    val all: List<FlowPreset> = listOf(
        FlowPreset(
            key = "domain",
            title = "Domain challenge",
            description = "Start inside the domain, facing the start prompt. Every loop claims one reward and spends " +
                "stamina, so set loops to the number of rewards you want to pay for.",
            desktopTask = "TacetTask, ForgeryTask, SimulationTask",
            loops = 5,
            steps = listOf(
                walkUntil("Start challenge prompt (walk until seen)", timeoutMs = 120_000),
                tap("Start challenge prompt"),
                fightUntil("Challenge complete sign (fight until seen)", COMBAT, timeoutMs = 300_000),
                walkUntil("Reward prompt (walk until seen)", timeoutMs = 60_000),
                tap("Reward prompt", timeoutMs = 10_000),
                tap("Claim reward button", timeoutMs = 10_000),
                tap("Challenge again button", timeoutMs = 30_000),
                optional("Confirm dialog (optional)"),
            ),
        ),
        FlowPreset(
            key = "boss-echo",
            title = "Boss echo farm",
            description = "Start in combat in the boss arena with the team ready. " +
                "The flow keeps fighting until the Absorb prompt appears.",
            desktopTask = "FarmEchoTask",
            loops = 20,
            steps = listOf(
                fightUntil("Absorb prompt (fight until seen)", COMBAT, timeoutMs = 180_000),
                tap("Absorb prompt", timeoutMs = 10_000),
                tap("Restart challenge button", timeoutMs = 30_000),
                optional("Confirm dialog (optional)"),
            ),
        ),
        FlowPreset(
            key = "daily",
            title = "Daily rewards",
            description = "Start in the open world with the Guidebook icon on screen. " +
                "Claim steps are skipped when the rewards are already claimed.",
            desktopTask = "DailyTask",
            loops = 1,
            steps = listOf(
                tap("Guidebook icon", timeoutMs = 10_000),
                tap("Activity tab", timeoutMs = 10_000, waitUntilGone = false),
                optional("Claim daily reward button"),
                optional("Claim milestone button"),
                tap("Close guidebook button", timeoutMs = 10_000),
            ),
        ),
        FlowPreset(
            key = "auto-pick",
            title = "Auto pick-up",
            description = "Start in the open world near flowers or echoes. " +
                "The flow taps the prompt whenever it shows and moves on when none appears.",
            desktopTask = "AutoPickTask",
            loops = 500,
            steps = listOf(
                optional("Absorb or pick-up prompt"),
            ),
        ),
        FlowPreset(
            key = "skip-dialogue",
            title = "Skip dialogue",
            description = "Start during a quest with the Skip button on screen. " +
                "The confirm step is only tapped if it appears.",
            desktopTask = "AutoDialogTask",
            loops = 100,
            steps = listOf(
                optional("Skip dialogue button"),
                optional("Skip confirm (optional)"),
            ),
        ),
        FlowPreset(
            key = "auto-combat",
            title = "Auto combat",
            description = "Start in the open world or in a fight with the team on screen. " +
                "Waits up to 10 minutes for the in-combat marker, then runs the controls once per loop.",
            desktopTask = "AutoCombatTask",
            loops = 500,
            steps = listOf(
                FlowStep(StepKind.WAIT_IMAGE, "In-combat marker", timeoutMs = 600_000),
                FlowStep(
                    StepKind.PERFORM,
                    "Combat controls (run once)",
                    rotation = "attack*4, skill, attack*4, echo, liberation",
                ),
            ),
        ),
    )

    private fun tap(
        label: String,
        timeoutMs: Long = 30_000,
        waitUntilGone: Boolean = true,
    ) = FlowStep(
        StepKind.TAP_IMAGE,
        label,
        timeoutMs = timeoutMs,
        waitUntilGone = waitUntilGone,
    )

    /** A tap that is skipped after a short wait, for prompts that may not appear. */
    private fun optional(label: String) = FlowStep(
        StepKind.TAP_IMAGE,
        label,
        timeoutMs = 3_000,
        onTimeout = OnTimeout.SKIP,
    )

    private fun walkUntil(label: String, timeoutMs: Long) = FlowStep(
        StepKind.REPEAT_UNTIL_IMAGE,
        label,
        rotation = WALK,
        timeoutMs = timeoutMs,
    )

    private fun fightUntil(label: String, rotation: String, timeoutMs: Long) = FlowStep(
        StepKind.REPEAT_UNTIL_IMAGE,
        label,
        rotation = rotation,
        timeoutMs = timeoutMs,
    )
}
