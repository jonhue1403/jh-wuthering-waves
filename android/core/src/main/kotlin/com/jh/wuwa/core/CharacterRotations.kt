package com.jh.wuwa.core

/**
 * A simple on-field sequence for one character, condensed from the desktop version's
 * combat code. It cannot read energy, forte or buffs, so it is a starting point to tune.
 */
data class CharacterRotation(val name: String, val rotation: String)

object CharacterRotations {
    /** Used by characters whose desktop code is the plain base-class rotation. */
    private const val DEFAULT_SEQUENCE = "attack*4, echo?, liberation?, skill?"

    /** Sorted by name. Each rotation is the main branch of the desktop code, at most 12 actions. */
    val all: List<CharacterRotation> = listOf(
        CharacterRotation("Aalto", "attack*1, skill?, echo?, liberation?, attack*12"),
        CharacterRotation("Aemeath", "attack*6, skill?, echo?, liberation?, hold attack 700, attack*12"),
        CharacterRotation("Anna", "attack*4, echo?, liberation?, skill, skill, attack*12"),
        CharacterRotation("Augusta", "attack*3, skill?, liberation?, wait 2000, echo?, attack*6"),
        CharacterRotation("Baizhi", "attack*4, skill?, liberation?, skill?, echo?"),
        CharacterRotation("Brant", "attack*4, liberation?, attack*2, jump, attack*2"),
        CharacterRotation("Calcharo", "wait 1000, $DEFAULT_SEQUENCE"),
        CharacterRotation("Camellya", "attack*4, hold attack 700, hold attack 700, hold attack 700, hold attack 700, hold attack 700, hold attack 700, liberation?, skill?, echo?"),
        CharacterRotation("Cantarella", "attack*4, liberation?, skill?, echo?"),
        CharacterRotation("Carlotta", "attack*4, liberation?, skill?, echo?, attack*1"),
        CharacterRotation("Cartethyia", "attack*4, jump, echo?, liberation?, skill?, attack*10, liberation?"),
        CharacterRotation("Changli", "attack*1, liberation?, skill?, echo?, attack*1"),
        CharacterRotation("Chisa", "attack*6, echo?, liberation?, skill?, attack*20"),
        CharacterRotation("Chixia", DEFAULT_SEQUENCE),
        CharacterRotation("Ciaccona", "attack*5, echo?, skill?, wait 400, liberation?, echo?"),
        CharacterRotation("Danjin", "liberation?, attack*3, skill*5"),
        CharacterRotation("Denia", "attack*6, skill?, liberation?, attack*4"),
        CharacterRotation("Douling", "attack*4, skill?, wait 200, attack*3"),
        CharacterRotation("Encore", "skill?, liberation?, attack*8, echo?"),
        CharacterRotation("Galbrena", "hold attack 700, hold attack 700, echo?, liberation?, attack*20, attack*10"),
        CharacterRotation("Hiyuki", "attack*3, echo?, skill?, attack*15, liberation?, wait 2000, echo?, skill?"),
        CharacterRotation("Hsin", "skill?, liberation?, echo?, hold attack 700, attack*12"),
        CharacterRotation("Iuno", "echo?, liberation?, skill, attack, skill, attack, skill, attack, skill, attack, attack*2"),
        CharacterRotation("Jianxin", "attack*3, liberation?, skill?, echo?"),
        CharacterRotation("JingRan", "attack*3, echo?, liberation?, skill?, attack*2, attack*20"),
        CharacterRotation("Jinhsi", "skill, liberation?, attack*4, echo?"),
        CharacterRotation("Jiyan", "attack*6, liberation?, skill?, attack*20, attack*16, echo?"),
        CharacterRotation("Lily", "attack*1, echo?, skill?, attack*6, hold attack 700, hold attack 700, hold attack 700, liberation?, skill?"),
        CharacterRotation("Lingyang", "attack*2, echo?, liberation?, attack*3, skill?, attack*20, attack*4, skill?"),
        CharacterRotation("Linnai", "attack*4, liberation?"),
        CharacterRotation("Lucilla", "hold skill 700, hold skill 700, hold skill 700, echo?, liberation?, wait 3000, hold attack 700, hold attack 700, hold attack 700, hold attack 700"),
        CharacterRotation("Lucy", "skill?, hold attack 400, hold attack 400, hold attack 400, hold attack 700, hold attack 700, hold attack 700, echo?, liberation?, attack*11"),
        CharacterRotation("Luhesi", "attack*3, jump, skill?, attack*6, liberation?, attack*6"),
        CharacterRotation("Lumi", "attack*2, echo?, liberation?, skill?, attack*15"),
        CharacterRotation("Lupa", "attack*3, echo?, skill?, liberation?, attack*1"),
        CharacterRotation("Mornye", "attack*4, skill?, attack*6, liberation?, skill?, attack*6, hold attack 700, echo?"),
        CharacterRotation("Mortefi", "liberation?, skill?, echo?, wait 1000, liberation?"),
        CharacterRotation("Phoebe", "attack*5, liberation?, echo?, skill?, attack*6, hold attack 700, hold attack 700"),
        CharacterRotation("Phrolova", "attack*5, liberation?, skill?, echo?, attack*12, liberation?"),
        CharacterRotation("Qingxiao", "skill?"),
        CharacterRotation("Qiuyuan", "attack*4, echo?, liberation?, attack*4, skill?"),
        CharacterRotation("Rebecca", "attack*4, skill?, wait 1500, skill?, attack*12, hold attack 700, hold attack 700, echo?, liberation, attack*16"),
        CharacterRotation("Roccia", "hold attack 700, hold attack 700, liberation?, skill?, echo?"),
        CharacterRotation("Rover", "attack*3, echo?, liberation?, skill?"),
        CharacterRotation("Sanhua", "hold attack 700, liberation?, wait 800, skill?, echo?"),
        CharacterRotation("ShoreKeeper", DEFAULT_SEQUENCE),
        CharacterRotation("Suisui", "hold attack 700, hold attack 700, skill?, attack*10, liberation?, attack*20"),
        CharacterRotation("Suoming", "attack*5, liberation?, echo?"),
        CharacterRotation("Taoqi", "attack*8"),
        CharacterRotation("Verina", "attack*2, liberation?, skill?, echo?, wait 800, jump, attack*2"),
        CharacterRotation("Xiangliyao", "liberation?, attack*3, skill?, echo?"),
        CharacterRotation("Xigelika", "attack*2, echo?, skill?, attack*2"),
        CharacterRotation("Yangyang", "attack*2, skill?, echo?, liberation?, attack*2"),
        CharacterRotation("Yangyang: Xuanling", "skill?, echo?, liberation?, hold attack 700, hold attack 700, hold attack 700, hold attack 700, hold attack 700, hold attack 700, hold attack 700, hold attack 700, hold attack 700"),
        CharacterRotation("Yinlin", "wait 400, liberation?, skill?, echo?"),
        CharacterRotation("Youhu", DEFAULT_SEQUENCE),
        CharacterRotation("Yuanwu", "liberation?, skill?, echo?"),
        CharacterRotation("Zani", "skill?, attack*6, echo?, liberation?, wait 500, attack*12, liberation?"),
        CharacterRotation("Zhezhi", "attack*5, liberation?, skill?, echo?, attack*1"),
    )

    /**
     * One rotation for a team: switch to each slot in turn and play that character's sequence.
     * A learned ready look fits one character's icons only, so a team presses without that check.
     */
    fun team(members: List<CharacterRotation>): String {
        require(members.size in 1..3) { "Choose between 1 and 3 characters" }
        return members.mapIndexed { index, member -> "char${index + 1}, wait 200, ${member.rotation}" }.joinToString(", ")
            .let { if (members.size == 1) it else it.replace("?", "") }
    }
}
