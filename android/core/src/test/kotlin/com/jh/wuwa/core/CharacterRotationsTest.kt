package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CharacterRotationsTest {
    /** The 59 characters registered in src/char/CharFactory.py, sorted by name. */
    private val factoryNames = listOf(
        "Aalto",
        "Aemeath",
        "Anna",
        "Augusta",
        "Baizhi",
        "Brant",
        "Calcharo",
        "Camellya",
        "Cantarella",
        "Carlotta",
        "Cartethyia",
        "Changli",
        "Chisa",
        "Chixia",
        "Ciaccona",
        "Danjin",
        "Denia",
        "Douling",
        "Encore",
        "Galbrena",
        "Hiyuki",
        "Hsin",
        "Iuno",
        "Jianxin",
        "JingRan",
        "Jinhsi",
        "Jiyan",
        "Lily",
        "Lingyang",
        "Linnai",
        "Lucilla",
        "Lucy",
        "Luhesi",
        "Lumi",
        "Lupa",
        "Mornye",
        "Mortefi",
        "Phoebe",
        "Phrolova",
        "Qingxiao",
        "Qiuyuan",
        "Rebecca",
        "Roccia",
        "Rover",
        "Sanhua",
        "ShoreKeeper",
        "Suisui",
        "Suoming",
        "Taoqi",
        "Verina",
        "Xiangliyao",
        "Xigelika",
        "Yangyang",
        "Yangyang: Xuanling",
        "Yinlin",
        "Youhu",
        "Yuanwu",
        "Zani",
        "Zhezhi",
    )

    @Test
    fun namesAreUniqueAndNotBlank() {
        val names = CharacterRotations.all.map { it.name }
        assertEquals(names.size, names.toSet().size)
        assertTrue(names.all { it.isNotBlank() })
    }

    @Test
    fun entriesMatchTheFactoryRosterInNameOrder() {
        assertEquals(factoryNames, CharacterRotations.all.map { it.name })
    }

    @Test
    fun everyRotationParses() {
        CharacterRotations.all.forEach { Rotation.parse(it.rotation) }
    }

    @Test
    fun noRotationNamesAFixedTeamSlot() {
        CharacterRotations.all.forEach {
            assertFalse("${it.name} should not switch team slots", Regex("\\bchar\\d").containsMatchIn(it.rotation))
        }
    }

    @Test
    fun eachSequenceHasAtMostTwelveActions() {
        CharacterRotations.all.forEach {
            val actions = it.rotation.split(",").size
            assertTrue("${it.name} has $actions actions", actions <= 12)
        }
    }

    @Test
    fun teamsOfTheLongestSequencesStayWithinLimits() {
        val longest = CharacterRotations.all
            .sortedByDescending { Rotation.parse(it.rotation).actions.size }
            .take(5)
        for (a in longest) for (b in longest) for (c in longest) {
            val team = CharacterRotations.team(listOf(a, b, c))
            assertTrue("Team text is ${team.length} characters", team.length <= 2000)
            val parsed = Rotation.parse(team)
            assertTrue(parsed.actions.size <= Rotation.MAX_ACTIONS)
        }
    }

    @Test
    fun teamParsesAndStartsWithSlotOne() {
        val team = CharacterRotations.team(CharacterRotations.all.take(3))
        assertTrue(team.startsWith("char1,"))
        Rotation.parse(team)
    }

    /** Every character has different icons on the phone, so one learned look cannot serve a team. */
    @Test
    fun onlyASingleCharacterPressesByTheLearnedReadyLook() {
        val members = CharacterRotations.all.filter { "?" in it.rotation }.take(3)
        assertTrue("?" in CharacterRotations.team(members.take(1)))
        assertTrue("?" !in CharacterRotations.team(members))
        assertTrue(FlowPresets.all.flatMap { it.steps }.none { "?" in it.rotation })
    }

    @Test
    fun teamSizeMustBeOneToThree() {
        val member = CharacterRotations.all.first()
        assertRejected { CharacterRotations.team(emptyList()) }
        assertRejected { CharacterRotations.team(listOf(member, member, member, member)) }
        assertEquals(1, CharacterRotations.team(listOf(member)).split("char1").size - 1)
    }

    private fun assertRejected(block: () -> Unit) {
        try {
            block()
        } catch (expected: IllegalArgumentException) {
            return
        }
        fail("Expected the team size to be rejected")
    }
}
