package com.jh.wuwa.core

import kotlin.math.hypot

/**
 * The touch controls a player can place freely in the mobile HUD settings, so
 * their positions are always learned from the user's own screen. [token] is the
 * word used in a written rotation.
 */
enum class GameControl(val token: String, val title: String) {
    STICK_CENTER("stick", "Joystick centre"),
    STICK_EDGE("stick-edge", "Joystick pushed fully up"),
    ATTACK("attack", "Basic attack"),
    SKILL("skill", "Resonance Skill"),
    LIBERATION("liberation", "Resonance Liberation"),
    ECHO("echo", "Echo Skill"),
    DODGE("dodge", "Dodge"),
    JUMP("jump", "Jump"),
    CHARACTER_1("char1", "Team slot 1"),
    CHARACTER_2("char2", "Team slot 2"),
    CHARACTER_3("char3", "Team slot 3"),
    INTERACT("interact", "Interact / pick up"),
    LOCK_ON("lock", "Lock on"),
    ;

    val tappable: Boolean get() = this != STICK_CENTER && this != STICK_EDGE

    companion object {
        fun fromToken(token: String): GameControl? = entries.firstOrNull { it.token == token }
    }
}

enum class MoveDirection(val token: String, internal val right: Float, internal val down: Float) {
    FORWARD("forward", 0f, -1f),
    BACK("back", 0f, 1f),
    LEFT("left", -1f, 0f),
    RIGHT("right", 1f, 0f),
}

/** Control positions learned at one capture size. */
data class ControlLayout(
    val frameWidth: Int,
    val frameHeight: Int,
    val points: Map<GameControl, NormalizedPoint>,
) {
    init { requireFrameDimensions(frameWidth, frameHeight) }

    fun point(control: GameControl): NormalizedPoint =
        requireNotNull(points[control]) { "Set the position of \"${control.title}\" first" }

    /** Pushes the stick by its learned pixel radius, so sideways works on wide screens. */
    fun stickTarget(direction: MoveDirection): NormalizedPoint {
        val center = point(GameControl.STICK_CENTER)
        val edge = point(GameControl.STICK_EDGE)
        val radius = hypot((edge.x - center.x) * frameWidth, (edge.y - center.y) * frameHeight)
        require(radius >= 4f) { "The joystick centre and its pushed position are too close together" }
        return NormalizedPoint(
            (center.x + direction.right * radius / frameWidth).coerceIn(0f, 1f),
            (center.y + direction.down * radius / frameHeight).coerceIn(0f, 1f),
        )
    }
}
