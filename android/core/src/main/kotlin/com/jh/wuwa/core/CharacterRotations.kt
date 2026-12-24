package com.jh.wuwa.core

/**
 * A simple on-field sequence for one character, condensed from the desktop version's
 * combat code. It cannot read energy, forte or buffs, so it is a starting point to tune.
 */
data class CharacterRotation(val name: String, val rotation: String)

object CharacterRotations {
    val all: List<CharacterRotation> = emptyList()

    /** One rotation for a team: switch to each slot in turn and play that character's sequence. */
    fun team(members: List<CharacterRotation>): String {
        require(members.size in 1..3) { "Choose between 1 and 3 characters" }
        return members.mapIndexed { index, member -> "char${index + 1}, wait 200, ${member.rotation}" }.joinToString(", ")
    }
}
