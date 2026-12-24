package com.jh.wuwa.core

/** One entry of a rotation. Every gesture it produces is finite and bounded. */
sealed interface RotationAction {
    data class Press(val control: GameControl, val times: Int = 1, val onlyWhenReady: Boolean = false) : RotationAction
    data class Hold(val control: GameControl, val durationMs: Long) : RotationAction
    data class Move(val direction: MoveDirection, val durationMs: Long) : RotationAction
    /** Camera turn; fractions of the screen, positive is right and down. */
    data class Look(val right: Float, val down: Float) : RotationAction
    data class Scroll(val amount: Float, val x: Float) : RotationAction
    data class Rest(val durationMs: Long) : RotationAction
}

/** What a runner has to do next: touch the screen, or let some time pass. */
sealed interface RotationBeat {
    /** [onlyWhen] is the look a button must have right now; otherwise the beat is skipped. */
    data class Touch(val plan: GesturePlan, val onlyWhen: VisualTemplate? = null) : RotationBeat
    data class Wait(val durationMs: Long) : RotationBeat
}

/**
 * A combat or movement sequence written as text, for example
 * `attack*4, skill?, char2, wait 300, hold attack 700, move forward 1500, look right 20,
 * scroll down 30`. A `?` presses the button only while it looks ready.
 */
data class Rotation(val actions: List<RotationAction>) {
    init { require(actions.size in 1..MAX_ACTIONS) { "Write between 1 and $MAX_ACTIONS actions" } }

    val controls: Set<GameControl>
        get() = actions.flatMapTo(linkedSetOf()) { action ->
            when (action) {
                is RotationAction.Press -> listOf(action.control)
                is RotationAction.Hold -> listOf(action.control)
                is RotationAction.Move -> listOf(GameControl.STICK_CENTER, GameControl.STICK_EDGE)
                is RotationAction.Look, is RotationAction.Scroll, is RotationAction.Rest -> emptyList()
            }
        }

    /** Splits long actions into gestures that each respect the 750 ms limit. */
    fun beats(layout: ControlLayout): List<RotationBeat> = actions.flatMap { action ->
        when (action) {
            is RotationAction.Press -> chunks(action.times.toLong(), GesturePresets.MAX_BURST.toLong()).map {
                val look = if (!action.onlyWhenReady) null else requireNotNull(layout.readyLooks[action.control]) {
                    "The ready look of \"${action.control.title}\" is unknown. " +
                        "Set the game controls again while it is ready, or remove the ?"
                }
                RotationBeat.Touch(GesturePresets.burst(layout.point(action.control), it.toInt()), look)
            }
            is RotationAction.Hold -> listOf(
                RotationBeat.Touch(GesturePresets.hold(layout.point(action.control), action.durationMs)),
            )
            is RotationAction.Move -> chunks(action.durationMs, MAX_GESTURE_MS).map {
                RotationBeat.Touch(
                    GesturePresets.holdStick(
                        layout.point(GameControl.STICK_CENTER), layout.stickTarget(action.direction), it,
                    ),
                )
            }
            is RotationAction.Look -> listOf(RotationBeat.Touch(GesturePresets.look(action.right, action.down)))
            is RotationAction.Scroll -> listOf(RotationBeat.Touch(GesturePresets.scroll(action.amount, action.x)))
            is RotationAction.Rest -> listOf(RotationBeat.Wait(action.durationMs))
        }
    }

    companion object {
        const val MAX_ACTIONS = 60
        private const val MAX_GESTURE_MS = 750L
        private const val MIN_GESTURE_MS = 50L

        fun parse(text: String): Rotation {
            require(text.length <= 2000) { "The rotation is too long" }
            val entries = text.lowercase().split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
            require(entries.isNotEmpty()) { "Write at least one action, for example: attack*4, skill" }
            return Rotation(entries.map(::parseAction))
        }

        private fun parseAction(entry: String): RotationAction {
            val words = entry.split(Regex("\\s+"))
            return when (words[0]) {
                "wait" -> {
                    require(words.size == 2) { "Write \"wait 300\" with a time in ms (got \"$entry\")" }
                    RotationAction.Rest(milliseconds(words[1], MIN_GESTURE_MS, 10_000, entry))
                }
                "move" -> {
                    require(words.size == 3) { "Write \"move forward 1000\" with a time in ms (got \"$entry\")" }
                    val direction = requireNotNull(MoveDirection.entries.firstOrNull { it.token == words[1] }) {
                        "Unknown direction \"${words[1]}\". Use ${MoveDirection.entries.joinToString { it.token }}"
                    }
                    RotationAction.Move(direction, milliseconds(words[2], MIN_GESTURE_MS, 10_000, entry))
                }
                "hold" -> {
                    require(words.size == 3) { "Write \"hold attack 700\" with a time in ms (got \"$entry\")" }
                    RotationAction.Hold(control(words[1]), milliseconds(words[2], MIN_GESTURE_MS, MAX_GESTURE_MS, entry))
                }
                "look" -> {
                    require(words.size == 3) { "Write \"look right 20\" with a percentage (got \"$entry\")" }
                    val amount = percent(words[2], 35, entry)
                    when (words[1]) {
                        "left" -> RotationAction.Look(-amount, 0f)
                        "right" -> RotationAction.Look(amount, 0f)
                        "up" -> RotationAction.Look(0f, -amount)
                        "down" -> RotationAction.Look(0f, amount)
                        else -> throw IllegalArgumentException("Look left, right, up or down (got \"$entry\")")
                    }
                }
                "scroll" -> {
                    require(words.size == 3 || (words.size == 5 && words[3] == "at")) {
                        "Write \"scroll down 30\" or \"scroll down 30 at 25\" in percent (got \"$entry\")"
                    }
                    require(words[1] == "up" || words[1] == "down") { "Scroll up or down (got \"$entry\")" }
                    val amount = percent(words[2], 60, entry)
                    val x = if (words.size == 5) percent(words[4], 100, entry) else 0.5f
                    RotationAction.Scroll(if (words[1] == "down") amount else -amount, x)
                }
                else -> {
                    val parts = entry.split('*').map { it.trim() }
                    require(parts.size <= 2) { "Could not read \"$entry\"" }
                    val times = if (parts.size == 1) 1 else parts[1].toIntOrNull() ?: 0
                    require(times in 1..20) { "Repeat a press between 1 and 20 times (got \"$entry\")" }
                    val ready = parts[0].endsWith("?")
                    RotationAction.Press(control(parts[0].removeSuffix("?").trim()), times, ready)
                }
            }
        }

        private fun control(token: String): GameControl {
            val known = GameControl.entries.filter { it.tappable }
            return requireNotNull(GameControl.fromToken(token)?.takeIf { it.tappable }) {
                "Unknown control \"$token\". Use ${known.joinToString { it.token }}"
            }
        }

        private fun percent(value: String, maximum: Int, entry: String): Float {
            val parsed = value.removeSuffix("%").toIntOrNull()
            require(parsed != null && parsed in 1..maximum) { "Use a percentage between 1 and $maximum (got \"$entry\")" }
            return parsed / 100f
        }

        private fun milliseconds(value: String, minimum: Long, maximum: Long, entry: String): Long {
            val parsed = value.toLongOrNull()
            require(parsed != null && parsed in minimum..maximum) {
                "Use a time between $minimum and $maximum ms (got \"$entry\")"
            }
            return parsed
        }

        /** Splits [total] into pieces of at most [size], never leaving a sliver below the minimum gesture. */
        private fun chunks(total: Long, size: Long): List<Long> {
            val pieces = ((total + size - 1) / size).toInt()
            return List(pieces) { index -> total / pieces + if (index < total % pieces) 1 else 0 }
        }
    }
}
