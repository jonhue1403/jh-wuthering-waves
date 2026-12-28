package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowPresetsTest {
    private val targetPackage = "com.kurogame.wutheringwaves.global"

    /** Stamina each domain-style preset must see before it spends any. */
    private val staminaPresets = mapOf("domain" to listOf(40), "tacet" to listOf(60), "forgery-fights" to listOf(80, 40))

    /** Words that would buy, refill, exchange or spend something. None may appear in a text query. */
    private val forbiddenWords = listOf(
        "purchase", "buy", "refill", "recharge", "exchange", "spend", "consume", "unlock", "restore",
        "购买", "購買", "充值", "补充", "補充", "兑换", "兌換", "消耗", "自选", "自選", "解锁", "解鎖",
    )

    private val allSteps: List<FlowStep> get() = FlowPresets.all.flatMap { it.steps }

    private fun presetOf(key: String) = FlowPresets.all.single { it.key == key }

    private fun flowOf(preset: FlowPreset) = preset.create("preset-${preset.key}", targetPackage)

    /** Every preset's flows, with ids made fresh for each call. */
    private fun linkedFlows(preset: FlowPreset): List<Flow> {
        var next = 0
        return preset.createAll(targetPackage) { "flow-${next++}" }
    }

    @Test
    fun presetKeysAreUniqueAndUsable() {
        val keys = FlowPresets.all.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals(
            listOf(
                "domain", "tacet", "boss-echo", "nightmare-nest", "discord-nest", "leave-challenge",
                "daily-forgery", "forgery-fights", "guidebook-travel", "fast-travel",
                "daily", "battle-pass", "mail-claim", "auto-pick", "skip-dialogue", "auto-combat",
                "merge-echo", "enhance-echo", "login", "daily-routine", "close-menus", "switch-account",
                "map-position",
            ),
            keys,
        )
        FlowPresets.all.forEach { preset ->
            assertTrue(preset.title.isNotBlank())
            assertTrue(preset.loops in 1..500)
        }
    }

    @Test
    fun descriptionsAreShortAndStartWithTheScreen() {
        FlowPresets.all.forEach { preset ->
            val sentences = preset.description.split(Regex("(?<=[.!?])\\s+")).filter { it.isNotBlank() }
            assertTrue("${preset.key} has ${sentences.size} sentences", sentences.size in 1..2)
            assertTrue("${preset.key} first sentence", sentences.first().startsWith("Start"))
            assertTrue("${preset.key} sentences are short", sentences.all { it.length <= 170 })
        }
    }

    @Test
    fun everyRotationParses() {
        allSteps.filter { it.kind.needsRotation }.forEach { step -> Rotation.parse(step.rotation) }
    }

    @Test
    fun everyTextQueryParses() {
        allSteps.forEach { step ->
            if (step.kind == StepKind.CHECK_NUMBER) {
                assertTrue("${step.label}: marker", TextQuery.normalize(step.text).isNotEmpty())
            } else if (step.kind.needsText && step.text.isNotBlank()) {
                TextQuery(step.text)
            }
            if (step.rowText.isNotBlank() && step.rowText != "?") TextQuery(step.rowText)
        }
    }

    @Test
    fun onlyTheUserFillsBlankTexts() {
        val blankText = allSteps.filter { it.kind.needsText && it.kind != StepKind.CHECK_NUMBER && it.text.isBlank() }
        assertEquals(listOf("Account to log in (type its name)"), blankText.map { it.label })
        val blankRow = allSteps.filter { it.kind == StepKind.TAP_TEXT && it.rowText == "?" && it.label.contains("type the place name") }
        assertEquals(1, blankRow.size)
    }

    @Test
    fun noTextQueryAsksForPurchaseOrRefillWording() {
        allSteps.forEach { step ->
            listOf(step.text, step.rowText).forEach { query ->
                val lower = query.lowercase()
                forbiddenWords.forEach { word ->
                    assertFalse("${step.label} mentions \"$word\"", lower.contains(word))
                }
            }
        }
    }

    @Test
    fun runFlowKeysExistAndLinkWithoutCycles() {
        FlowPresets.all.forEach { preset ->
            preset.steps.filter { it.kind == StepKind.RUN_FLOW }.forEach { step ->
                assertTrue("${preset.key} runs unknown ${step.flowId}", FlowPresets.all.any { it.key == step.flowId })
            }
            val flows = linkedFlows(preset)
            val ids = flows.map { it.id }
            assertEquals(ids.size, ids.toSet().size)
            assertEquals(preset.title, flows.first().name)
            flows.forEach { flow ->
                flow.steps.filter { it.kind == StepKind.RUN_FLOW }.forEach { step ->
                    assertTrue("${flow.name} links an unknown id", step.flowId in ids)
                }
            }
        }
        fun assertAcyclic(key: String, path: List<String>) {
            assertFalse("cycle through $key", key in path)
            presetOf(key).steps.filter { it.kind == StepKind.RUN_FLOW }
                .forEach { assertAcyclic(it.flowId, path + key) }
        }
        FlowPresets.all.forEach { assertAcyclic(it.key, emptyList()) }
    }

    @Test
    fun everyPresetCreatesAValidFlow() {
        FlowPresets.all.forEach { preset ->
            val flow = flowOf(preset)
            assertEquals(preset.steps, flow.steps)
            assertEquals(preset.loops, flow.loops)
            assertEquals(preset.title, flow.name)
        }
    }

    @Test
    fun domainAndTacetWarnToSetLoopsToTheStaminaToSpend() {
        listOf("domain", "tacet").forEach { key ->
            val description = presetOf(key).description
            assertTrue("$key mentions stamina", description.contains("stamina"))
            assertTrue("$key mentions loops", description.contains("loops"))
        }
    }

    /** Claiming spends stamina. Without the check the game would offer to refill with currency. */
    @Test
    fun everyStaminaSpendingClaimDirectlyFollowsItsCheck() {
        FlowPresets.all.forEach { preset ->
            val claims = preset.steps.indices.filter { preset.steps[it].label.contains("spends") }
            assertEquals(preset.key, staminaPresets[preset.key].orEmpty().size, claims.size)
            claims.zip(staminaPresets[preset.key].orEmpty()).forEach { (claim, minimum) ->
                val check = preset.steps[claim - 1]
                assertEquals("${preset.key}: check", StepKind.CHECK_NUMBER, check.kind)
                assertEquals("${preset.key}: marker", "/240", check.text)
                assertEquals("${preset.key}: minimum", minimum, check.number)
                assertTrue("${preset.key}: too little never reaches the claim", check.onTimeout == OnTimeout.STOP || check.skipSteps == 1)
            }
        }
    }

    /** Lines read from the claim dialog and the result page of a Forgery Challenge. */
    @Test
    fun forgeryClaimsTheRightRewardAndStopsWhenTheStaminaIsUsed() {
        val steps = presetOf("forgery-fights").steps
        val dialog = listOf(
            line(0.337f, 0.322f, "Claim Rewards"), line(0.498f, 0.478f, "Consume Waveplates to claim rewards. Do you wish to continue?"),
            line(0.391f, 0.624f, "Claim"), line(0.648f, 0.624f, "Claim×2"),
        )
        assertEquals(dialog[3], target(steps.single { it.label.startsWith("Claim twice") }, dialog))
        assertEquals(dialog[2], target(steps.single { it.label.startsWith("Claim once") }, dialog))
        assertEquals(dialog[2], target(presetOf("domain").steps.single { it.label.startsWith("Claim once") }, dialog))
        val result = listOf(line(0.5f, 0.296f, "Challenge Complete"), line(0.395f, 0.854f, "Exit"), line(0.604f, 0.854f, "Restart"))
        val left = steps.single { it.text == "Remaining" }
        assertEquals(OnTimeout.STOP, left.onTimeout)
        assertEquals("restart follows the check", "Restart", steps[steps.indexOf(left) + 1].label)
        assertEquals(20, TextQuery.number(result + line(0.591f, 0.918f, "Remaining 20"), left.text))
        assertEquals(result[2], target(steps[steps.indexOf(left) + 1], result))
        assertEquals(result[1], target(presetOf("daily-forgery").steps.single { it.label == "Exit" }, result))
    }

    @Test
    fun dailyForgeryOpensTheChosenChallengeAlone() {
        val steps = presetOf("daily-forgery").steps
        val activity = listOf(
            line(0.278f, 0.295f, "Complete 1 Daily Quest"), line(0.877f, 0.313f, "Go"),
            line(0.276f, 0.427f, "Spend 180 Waveplates"), line(0.877f, 0.443f, "Go"),
        )
        val go = steps.single { it.label == "Go on the Waveplates row" }
        assertEquals(activity[3], target(go, activity))
        assertEquals("used up today", null, target(go, activity.take(3) + line(0.877f, 0.443f, "Claim")))
        val list = listOf(
            line(0.198f, 0.264f, "Forgery Challenge"), line(0.460f, 0.296f, "Midnight Reminiscence"), line(0.901f, 0.329f, "Challenge"),
            line(0.447f, 0.438f, "Midnight Tempest"), line(0.901f, 0.471f, "Challenge"),
        )
        assertEquals(list[4], target(steps.single { it.rowText == "Midnight Tempest" }, list))
        val page = listOf(line(0.743f, 0.902f, "Match"), line(0.881f, 0.902f, "Solo Challenge"))
        assertEquals(page[1], target(steps.single { it.label == "Solo Challenge" }, page))
    }

    @Test
    fun aMissingEchoSkipsOnlyTheAbsorbTap() {
        listOf("boss-echo", "nightmare-nest", "discord-nest").forEach { key ->
            val steps = presetOf(key).steps
            val walk = steps.indexOfFirst { it.kind == StepKind.WALK_TO_ECHO }
            assertEquals(OnTimeout.SKIP, steps[walk].onTimeout)
            assertEquals(1, steps[walk].skipSteps)
            assertEquals("Absorb prompt", steps[walk + 1].label)
        }
    }

    @Test
    fun guidebookTravelIsReportedUntilAPlaceIsTyped() {
        val flows = linkedFlows(presetOf("guidebook-travel"))
        assertTrue(flows.first().problems(null, flows).any { it.contains("row text") })
    }

    @Test
    fun claimWordingMatchesTheButtonsTheGameShows() {
        val claim = TextQuery(presetOf("daily").steps.first { it.label == "Claim daily reward" }.text)
        val box = NormalizedRect(0.4f, 0.4f, 0.5f, 0.5f)
        for (shown in listOf("Claim", "Claim Rewards", "Claim Reward", "领取", "领取奖励", "領取獎勵")) {
            assertEquals(shown, claim.find(listOf(TextItem(shown, 0.9, box)))?.text)
        }
    }

    private fun line(x: Float, y: Float, text: String) =
        TextItem(text, 0.99, NormalizedRect(x - 0.02f, y - 0.01f, x + 0.02f, y + 0.01f))

    /** What a text step would tap: reading keeps only lines centred in the step's area. */
    private fun target(step: FlowStep, screen: List<TextItem>): TextItem? {
        val seen = screen.filter { item -> step.area?.let { item.box.center.x in it.left..it.right && item.box.center.y in it.top..it.bottom } ?: true }
        val query = TextQuery(step.text)
        return if (step.rowText.isBlank()) query.find(seen) else query.findInRow(seen, TextQuery(step.rowText))
    }

    /** Lines and positions read from game version 4.0 on a 2720x1224 phone. */
    @Test
    fun guidebookRowsMatchTheMobileGame() {
        val nests = listOf(
            line(0.198f, 0.379f, "Forgery Challenge"),
            line(0.478f, 0.295f, "Dust Plains Tacet Discord Nest"), line(0.890f, 0.329f, "Go"),
            line(0.469f, 0.359f, "Tacet Discords Defeated: 48/48"),
            line(0.189f, 0.487f, "Boss Challenge"),
            line(0.498f, 0.498f, "Simulacrum Nexus Tacet Discord Nest"), line(0.901f, 0.535f, "Challenge"),
            line(0.472f, 0.564f, "Tacet Discords Defeated: 0/48"),
        )
        val challenge = presetOf("discord-nest").steps.single { it.label == "Challenge on that row" }
        assertEquals(nests[6], target(challenge, nests))
        assertEquals("a finished nest", null, target(challenge, nests.dropLast(1) + line(0.472f, 0.564f, "Tacet Discords Defeated: 48/48")))
        val cleared = presetOf("discord-nest").steps.single { it.label.startsWith("Nest cleared") }
        assertEquals(null, target(cleared, listOf(line(0.154f, 0.293f, "Clear the Tacet Discord Nest"), line(0.12f, 0.333f, "TDs defeated: 46/48"))))
        val done = line(0.149f, 0.293f, "Tacet Discord Nest cleared")
        assertEquals(done, target(cleared, listOf(done)))
        val purified = listOf(line(0.157f, 0.293f, "This Nightmare Nest has been"), line(0.09f, 0.331f, "purified"))
        assertEquals(purified[0], target(cleared, purified))
        assertEquals(null, target(cleared, listOf(line(0.13f, 0.293f, "Nightmare Purification"), line(0.12f, 0.333f, "TDs defeated: 26/36"))))
        val travel = presetOf("guidebook-travel").steps.first()
        assertEquals(nests[2], target(travel.copy(rowText = "Dust Plains Tacet Discord Nest"), nests))
        // "Challenge" starts a fight, both in the row and in the category menu next to it.
        assertEquals(null, target(travel.copy(rowText = "Simulacrum Nexus Tacet Discord Nest"), nests))
    }

    @Test
    fun menuAndResultTextsMatchTheMobileGame() {
        val menu = listOf(line(0.624f, 0.277f, "Pioneer"), line(0.626f, 0.315f, "Podcast"), line(0.727f, 0.547f, "Guidebook"))
        val pass = presetOf("battle-pass").steps
        assertEquals(menu[1], target(pass.first { it.label == "Pioneer Podcast entry" }, menu))
        assertEquals("the menu is not the page", null, target(pass.first { it.kind == StepKind.WAIT_TEXT }, menu))
        val tasks = listOf(line(0.894f, 0.206f, "Purchase Level"), line(0.891f, 0.365f, "Claim"), line(0.719f, 0.904f, "Claim All"), line(0.878f, 0.904f, "Unlock Insider Channel"))
        pass.filter { it.label.startsWith("Claim all") }.let { claims ->
            assertEquals(2, claims.size)
            claims.forEach { assertEquals(tasks[2], target(it, tasks)) }
        }
        val offer = listOf(line(0.513f, 0.536f, "Unlock the Insider Channel to obtain"), line(0.368f, 0.904f, "Unlock"), line(0.631f, 0.904f, "Confirm"))
        assertEquals(offer[2], target(pass.last(), offer))
        val beacon = listOf(line(0.828f, 0.055f, "Resonance Beacon"), line(0.838f, 0.922f, "Fast Travel"))
        assertEquals(beacon[1], target(presetOf("fast-travel").steps.first(), beacon))
        val activity = listOf(line(0.347f, 0.228f, "Clear Nightmare Nest or Tacet Discord Nest 1 time"), line(0.877f, 0.244f, "Claim"))
        assertEquals(activity[1], target(presetOf("daily").steps.first { it.label == "Claim daily reward" }, activity))
        val mail = listOf(line(0.141f, 0.911f, "Claim All"), line(0.299f, 0.910f, "Delete Read Mails"), line(0.874f, 0.908f, "Claim"))
        assertEquals(mail[0], target(presetOf("mail-claim").steps.first { it.label == "Claim All" }, mail))
        val title = line(0.502f, 0.926f, "Tap to land in Solaris-3")
        assertEquals(title, target(presetOf("login").steps.first(), listOf(line(0.929f, 0.551f, "Account"), title)))
        val restart = line(0.635f, 0.82f, "Restart")
        assertEquals(restart, target(presetOf("domain").steps.first { it.label == "Rechallenge" }, listOf(restart)))
    }

    @Test
    fun destructiveStepsAreProvedByAWaitOrCountFirst() {
        val merge = presetOf("merge-echo")
        assertEquals(1, merge.loops)
        val mergeTap = merge.steps.indexOfFirst { it.label == "Merge button" }
        val check = merge.steps.indexOfFirst { it.kind == StepKind.CHECK_NUMBER }
        assertTrue("merge is checked before it is tapped", check in 0 until mergeTap)
        assertEquals("/100", merge.steps[check].text)
        assertEquals(100, merge.steps[check].number)
        assertEquals(OnTimeout.STOP, merge.steps[check].onTimeout)

        val mail = presetOf("mail-claim").steps
        val claimAll = mail.indexOfFirst { it.label == "Claim All" }
        val proof = mail.indexOfFirst { it.kind == StepKind.WAIT_TEXT && it.text.contains("Claim All") }
        assertTrue("Claim All is shown before it is tapped", proof in 0 until claimAll)

        val enhance = presetOf("enhance-echo")
        assertEquals(StepKind.WAIT_TEXT, enhance.steps.first().kind)
        assertEquals("Every loop ends by judging the revealed stats", StepKind.COUNT_TEXT, enhance.steps.last().kind)
        assertEquals(OnTimeout.STOP, enhance.steps.last().onTimeout)
    }

    @Test
    fun missingImagesAndControlsAreReported() {
        FlowPresets.all.forEach { preset ->
            val flow = flowOf(preset)
            val problems = flow.problems(null)
            flow.steps.forEachIndexed { index, step ->
                val where = "Step ${index + 1} (${step.label})"
                if (step.kind.needsImage) {
                    assertTrue("$where should ask for its image", problems.any { it == "$where: choose its image" })
                }
                if (step.kind.needsRotation && Rotation.parse(step.rotation).controls.isNotEmpty()) {
                    assertTrue("$where should ask for controls", problems.any {
                        it.startsWith("$where: set the position of")
                    })
                }
            }
            assertFalse(problems.any { it.contains("different screen sizes") })
        }
    }

    @Test
    fun fullyConfiguredPresetsRunAndAreCheckedAgainstTheLayout() {
        val template = TemplateMatcher.capture(patternedFrame(0), testRegion)
        val centre = NormalizedPoint(0.2f, 0.7f)
        val edge = NormalizedPoint(0.2f, 0.5f)
        val layout = ControlLayout(
            96, 64,
            GameControl.entries.associateWith { control ->
                when (control) {
                    GameControl.STICK_CENTER -> centre
                    GameControl.STICK_EDGE -> edge
                    else -> NormalizedPoint(0.6f, 0.4f)
                }
            },
            readyLooks = mapOf(
                GameControl.SKILL to template,
                GameControl.ECHO to template,
                GameControl.LIBERATION to template,
            ),
        )
        FlowPresets.all.forEach { preset ->
            val flows = linkedFlows(preset).map { flow ->
                flow.copy(steps = flow.steps.map { step -> fill(step, template) })
            }
            val root = flows.first()
            val library = flows.drop(1)
            assertEquals("${preset.key}: problems", emptyList<String>(), root.problems(layout, library))
            val program = FlowProgram(root, layout, library)
            assertTrue("${preset.key}: frame size", program.frameWidth == 0 || program.frameWidth == 96)
        }
    }

    @Test
    fun switchAccountAsksForTheAccountName() {
        val unfilled = linkedFlows(presetOf("switch-account")).first()
            .problems(null, emptyList())
        assertTrue(unfilled.any { it.contains("Account to log in (type its name)") && it.contains("Write the text") })
    }

    /** Stands in for the user: images are chosen, and the texts they must type are filled. */
    private fun fill(step: FlowStep, template: VisualTemplate): FlowStep {
        val withImage = if (step.kind.needsImage) step.copy(image = template) else step
        return when {
            step.kind == StepKind.TAP_TEXT && step.label.contains("type the place name") ->
                withImage.copy(rowText = "Example place")
            step.kind == StepKind.TAP_TEXT && step.text.isBlank() -> withImage.copy(text = "ab****cd")
            else -> withImage
        }
    }

    /** A nest's exit question that was not seen in time once blocked the rest of the daily routine. */
    @Test
    fun leavingAlwaysLooksForTheQuestionAndTriesTwice() {
        val leave = FlowPresets.all.single { it.key == "leave-challenge" }
        val (icon, confirm) = leave.steps
        assertEquals(2, leave.loops)
        assertEquals(0, icon.skipSteps)
        assertFalse(icon.waitUntilGone)
        assertEquals("nothing to confirm means already outside", leave.steps.size - 2, confirm.skipSteps)
    }
}
