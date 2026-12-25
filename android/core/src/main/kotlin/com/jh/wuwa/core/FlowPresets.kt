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
    private const val WALK = "move forward 1000"
    /**
     * No "press only when ready": the phone draws other icons for every character, so a learned look fits
     * only one of them, and a press on cooldown does nothing. It ends on slot 1 to repeat in team order.
     */
    const val COMBAT = "attack*4, skill, attack*4, echo, liberation, char2, attack*4, skill, liberation, " +
        "char3, attack*4, skill, liberation, char1"

    // Words from the desktop task regular expressions. "Enhance and Tune", "Start Game" and the
    // English stat names are not in the desktop code and may differ in the game.
    private const val START_CHALLENGE = "Start Challenge|挑战开始|挑戰開始|开始挑战|開始挑戰|开启挑战|開啟挑戰"
    private const val CHALLENGE_COMPLETE = "Challenge Complete|Challenge Success|挑战成功|挑戰成功"
    private const val RECHALLENGE = "Rechallenge|Restart|重新挑战|重新挑戰|再次挑战|再次挑戰"
    private const val CLAIM = "Claim|Claim Rewards|领取|領取|领取奖励|領取獎勵"
    private const val ABSORB = "Absorb|吸收"
    private const val CONFIRM = "Confirm|确认|確認|确定|確定"
    private const val CONTINUE = "Click anywhere to continue|Click anywhere to close|Click to Continue|" +
        "点击空白处继续|點擊空白處繼續|点击空白处关闭|點擊空白處關閉|点击任意空白处继续|點擊任意空白處繼續"
    /**
     * The phone says "Go". Its "Challenge" rows open a team page and start a fight instead of travelling,
     * so they are left out on purpose.
     */
    private const val PROCEED = "Go|Proceed|前往"
    private const val FAST_TRAVEL = "Travel|快速旅行|前往|Proceed"
    private const val NEST_ROWS = "*Defeated: 0/|0/24|0/36|0/48|0/41"
    private const val CLAIM_ALL = "Claim All|Collect All|全部领取|全部領取|一键领取|一鍵領取"
    private const val CONNECT = "Click to Connect|Tap to land in Solaris-3|点击连接|點擊連接|點擊連線|点击联线|点击联接"
    private const val START_GAME = "Start Game|开始游戏|进入游戏"
    private const val BATTLE_PASS = "Pioneer Podcast|先约电台|先約電台|先駆ラジオ"
    /** The phone's menu breaks this name over two lines. */
    private const val BATTLE_PASS_ENTRY = "$BATTLE_PASS|Podcast"
    private const val ENHANCE_AND_TUNE = "强化并调谐|Enhance and Tune"
    private const val TUNE_RESULT = "调谐成功|点击任意位置返回"
    private const val DONT_SHOW = "不再提示"
    /** Example only: the user replaces these with the stats they want to keep. */
    private const val WANTED_STATS = "暴击|暴击伤害|暴擊|暴擊傷害|Crit. Rate|Crit. DMG"

    // Only coarse regions: the phone interface does not place things where the PC one does.
    // Every line of text costs a phone 50 to 90 ms, so busy pages need one.
    private val TOP = NormalizedRect(0f, 0f, 1f, 0.5f)
    private val BOTTOM = NormalizedRect(0f, 0.5f, 1f, 1f)
    /** Right of the Guidebook's category menu, whose entries sit at the height of the rows. */
    private val GUIDEBOOK_LIST = NormalizedRect(0.34f, 0f, 1f, 1f)
    private val RIGHT = NormalizedRect(0.5f, 0f, 1f, 1f)
    private val LEFT = NormalizedRect(0f, 0f, 0.5f, 1f)
    private val BOTTOM_RIGHT = NormalizedRect(0.5f, 0.5f, 1f, 1f)

    val all: List<FlowPreset> = listOf(
        FlowPreset(
            key = "domain",
            title = "Domain challenge (Forgery or Simulation)",
            description = "Start inside the domain, facing the start prompt. " +
                "Each loop claims one reward for 40 stamina and stops when less is left, so set loops to the runs you want.",
            desktopTask = "ForgeryTask, SimulationTask",
            loops = 5,
            steps = listOf(
                textRepeat("Start Challenge prompt (walk until seen)", START_CHALLENGE, WALK, 60_000),
                textTap("Start Challenge prompt", START_CHALLENGE, 10_000),
            ) + fightAndClaim(staminaPerRun = 40),
        ),
        FlowPreset(
            key = "tacet",
            title = "Tacet Suppression",
            description = "Start inside the Tacet Suppression, facing the arena. " +
                "Each loop claims one reward for 60 stamina and stops when less is left, so set loops to the runs you want.",
            desktopTask = "TacetTask",
            loops = 5,
            // The fight starts by walking in; there is no start prompt.
            steps = listOf(
                FlowStep(StepKind.PERFORM, "Walk into the arena", rotation = "move forward 2000"),
            ) + fightAndClaim(staminaPerRun = 60),
        ),
        FlowPreset(
            key = "boss-echo",
            title = "Boss echo farm",
            description = "Start in combat in the boss arena with the team ready. " +
                "The flow fights until the Absorb prompt or the challenge-complete text, absorbs the echo, then restarts.",
            desktopTask = "FarmEchoTask",
            loops = 20,
            // A boss does not always drop an echo; without one the flow goes straight to the restart.
            steps = listOf(
                textRepeat(
                    "Challenge complete or Absorb (fight until seen)",
                    "$CHALLENGE_COMPLETE|$ABSORB", COMBAT, 180_000,
                ),
                walkToEcho("Walk to the dropped echo, if any", ABSORB, 60_000),
                textTap("Absorb prompt", ABSORB, 10_000),
                textTap("Rechallenge (restart the boss)", RECHALLENGE, 30_000),
            ),
        ),
        FlowPreset(
            key = "nightmare-nest",
            title = "Nightmare nest",
            description = "Start with the Guidebook open on the Nightmare Nest list, with unfinished rows such as 0/24 on screen. " +
                "The flow travels to the nest, fights for up to 3 minutes, then absorbs the echo.",
            desktopTask = "NightmareNestTask",
            loops = 1,
            steps = listOf(
                textTap("Go on the nest row", PROCEED, 10_000, area = GUIDEBOOK_LIST, rowText = NEST_ROWS),
                runFlow("Fast travel to the nest", "fast-travel", OnTimeout.STOP),
                // The level text is too small to read reliably on the phone.
                FlowStep(StepKind.WAIT_IMAGE, "Arrive: the Menu icon (top right)", timeoutMs = 60_000),
                FlowStep(StepKind.PERFORM, "Walk to the nest", rotation = "move forward 6000"),
                textRepeat("Absorb prompt (fight, 3 minutes at most)", ABSORB, COMBAT, 180_000, OnTimeout.SKIP),
                walkToEcho("Walk to the dropped echo, if any", ABSORB, 60_000),
                textTap("Absorb prompt", ABSORB, 10_000),
            ),
        ),
        FlowPreset(
            key = "guidebook-travel",
            title = "Guidebook travel",
            description = "Start with the Guidebook open on the list that holds the place you want. " +
                "Type that place's name in the row text, then the flow taps Go on its row and fast travels.",
            desktopTask = "FastTravelTask",
            loops = 1,
            steps = listOf(
                textTap(
                    "Go on the chosen row (type the place name)", PROCEED, 10_000,
                    area = GUIDEBOOK_LIST, rowText = TO_FILL_IN,
                ),
                runFlow("Fast travel", "fast-travel", OnTimeout.STOP),
            ),
        ),
        FlowPreset(
            key = "fast-travel",
            title = "Fast travel",
            description = "Start on the map with the Fast Travel button in the bottom right. " +
                "The flow taps it once.",
            desktopTask = "FastTravelTask",
            loops = 1,
            steps = listOf(
                textTap("Fast Travel button", FAST_TRAVEL, 10_000, area = BOTTOM_RIGHT),
            ),
        ),
        FlowPreset(
            key = "daily",
            title = "Daily rewards",
            description = "Start in the open world with the Guidebook icon on screen. " +
                "Claim taps are optional, so the flow ends after whatever rewards it finds.",
            desktopTask = "DailyTask",
            loops = 1,
            steps = listOf(
                tapImage("Guidebook icon", 10_000),
                tapImage("Activity tab in the Guidebook", 20_000).copy(waitUntilGone = false),
                textOptional("Claim daily reward", CLAIM, area = RIGHT),
                textOptional("Close reward popup", CONTINUE),
            ),
        ),
        FlowPreset(
            key = "battle-pass",
            title = "Battle pass",
            description = "Start in the open world with the Menu icon on screen. " +
                "The flow opens the Pioneer Podcast battle pass and taps Claim only, never the Unlock button.",
            desktopTask = "DailyTask (claim_battle_pass)",
            loops = 1,
            steps = listOf(
                tapImage("Menu icon (top right)", 10_000),
                textTap("Pioneer Podcast entry", BATTLE_PASS_ENTRY, 10_000, area = TOP),
                textWait("Battle pass page (must show)", BATTLE_PASS, 10_000, area = TOP),
                textOptional("Claim reward", CLAIM),
                textOptional("Close reward popup", CONTINUE),
            ),
        ),
        FlowPreset(
            key = "mail-claim",
            title = "Mail: claim all",
            description = "Start in the open world with the Menu icon on screen. " +
                "The flow claims only when the Claim All button is shown, and never touches the delete button.",
            desktopTask = "BaseWWTask.claim_mail",
            loops = 1,
            steps = listOf(
                tapImage("Menu icon (top right)", 10_000),
                tapImage("Mail envelope icon (bottom of the menu)", 10_000),
                textWait("Claim All button (must show)", CLAIM_ALL, 10_000, area = BOTTOM),
                textTap("Claim All", CLAIM_ALL, 10_000, area = BOTTOM),
                textOptional("Close reward popup", CONTINUE),
            ),
        ),
        FlowPreset(
            key = "auto-pick",
            title = "Auto pick-up",
            description = "Start in the open world near flowers or echoes. " +
                "The flow taps Absorb whenever that prompt shows and moves on when none appears.",
            desktopTask = "AutoPickTask",
            loops = 500,
            steps = listOf(
                textOptional("Absorb prompt", ABSORB),
            ),
        ),
        FlowPreset(
            key = "skip-dialogue",
            title = "Skip dialogue",
            description = "Start during a quest with the Skip button on screen. " +
                "The confirm step is only tapped if it appears.",
            desktopTask = "AutoDialogTask, SkipDialogTask",
            loops = 100,
            steps = listOf(
                optionalImage("Skip dialogue button"),
                optionalImage("Skip confirm (optional)"),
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
        FlowPreset(
            key = "merge-echo",
            title = "Merge discarded echoes",
            description = "Start on the discarded-echo merge page. " +
                "The flow waits for a full 100/100 batch before it merges, so a partial batch stops the flow.",
            desktopTask = "MergeEchoTask",
            loops = 1,
            steps = listOf(
                tapImage("Select all button", 10_000),
                checkNumber("Full batch check (needs 100/100)", "/100", 100, area = BOTTOM_RIGHT),
                tapImage("Merge button", 10_000),
                textTap("Confirm merge", CONFIRM, 10_000),
                textOptional("Close result", CONTINUE),
            ),
        ),
        FlowPreset(
            key = "enhance-echo",
            title = "Enhance and tune one echo",
            description = "Start on the enhancement page of one echo, with staged materials and simultaneous tuning enabled. " +
                "Each loop reveals one stat and uses materials; the flow stops when no wanted stat is on the echo.",
            desktopTask = "EnhanceEchoTask",
            loops = 5,
            steps = listOf(
                textWait("Enhancement page (must show)", ENHANCE_AND_TUNE, 10_000, area = BOTTOM),
                tapImage("Add materials button", 10_000).copy(waitUntilGone = false),
                textTap("Enhance and Tune", ENHANCE_AND_TUNE, 10_000, area = BOTTOM),
                textOptional("Do not show again", DONT_SHOW),
                textOptional("Confirm", CONFIRM),
                textTap("Close the tuning result", TUNE_RESULT, 15_000),
                countText("Wanted stats on the echo (edit words and minimum)", WANTED_STATS, 1, LEFT),
            ),
        ),
        FlowPreset(
            key = "login",
            title = "Log in",
            description = "Start on the title screen with the Click to Connect text on screen. " +
                "The flow taps it, then Start Game if that button appears.",
            desktopTask = "AutoLoginTask",
            loops = 1,
            steps = listOf(
                textTap("Click to Connect", CONNECT, 120_000),
                textTap("Start Game (optional)", START_GAME, 20_000, onTimeout = OnTimeout.SKIP),
            ),
        ),
        FlowPreset(
            key = "daily-routine",
            title = "Daily routine",
            description = "Start in the open world. " +
                "Each part runs in turn and a part that cannot start is skipped; add your farming flow with Run another flow.",
            desktopTask = "DailyTask",
            loops = 1,
            steps = listOf(
                runFlow("Daily rewards", "daily", OnTimeout.SKIP),
                runFlow("Back to the world", "close-menus", OnTimeout.SKIP),
                runFlow("Mail: claim all", "mail-claim", OnTimeout.SKIP),
                runFlow("Back to the world", "close-menus", OnTimeout.SKIP),
                runFlow("Battle pass", "battle-pass", OnTimeout.SKIP),
                runFlow("Back to the world", "close-menus", OnTimeout.SKIP),
            ),
        ),
        FlowPreset(
            key = "close-menus",
            title = "Close menus",
            description = "Start on any menu page with a close or back button. " +
                "The flow taps that button up to 4 times until it is gone.",
            desktopTask = "BaseWWTask.ensure_main",
            loops = 4,
            steps = listOf(optionalImage("Close or back button")),
        ),
        FlowPreset(
            key = "switch-account",
            title = "Switch account",
            description = "Start in the game's Esc menu with the Log Out icon on screen. " +
                "The flow logs out, picks the account whose name you type, and connects.",
            desktopTask = "MultiAccountDailyTask",
            loops = 1,
            steps = listOf(
                tapImage("Log out icon in the Esc menu", 10_000),
                tapImage("Confirm log out (icon)", 10_000),
                textWait("Login screen (must show)", CONNECT, 60_000),
                textTap("Account to log in (type its name)", "", 15_000),
                textTap("Click to Connect", CONNECT, 60_000),
            ),
        ),
        FlowPreset(
            key = "map-position",
            title = "Map position check",
            description = "Start in the open world with a clear view of the minimap. " +
                "The flow opens and closes the full map once, then follows your position on it for a minute while you walk.",
            desktopTask = "FarmMapTask",
            loops = 1,
            steps = listOf(FlowStep(StepKind.FIND_POSITION, "Follow my position", timeoutMs = 60_000)),
        ),
    )

    /** Reported as unfinished until the user replaces it, unlike an empty optional field. */
    private const val TO_FILL_IN = "?"

    /**
     * Fight, reward and rechallenge for any domain. Claiming is what spends stamina, so it is
     * checked while the claim dialog is open. That stops the flow before the game can offer a refill.
     */
    private fun fightAndClaim(staminaPerRun: Int) = listOf(
        textRepeat("Challenge Complete (fight until seen)", CHALLENGE_COMPLETE, COMBAT, 300_000),
        textRepeat("Reward prompt (walk until seen)", CLAIM, WALK, 60_000),
        textTap("Reward prompt", CLAIM, 10_000),
        checkNumber("Stamina check (needs $staminaPerRun of /240)", "/240", staminaPerRun, area = TOP),
        tapImage("Claim button (spends $staminaPerRun stamina, not the double one)", 10_000),
        textTap("Rechallenge", RECHALLENGE, 30_000),
        textOptional("Confirm rechallenge", CONFIRM),
    )

    private fun textTap(
        label: String,
        query: String,
        timeoutMs: Long = 30_000,
        area: NormalizedRect? = null,
        rowText: String = "",
        onTimeout: OnTimeout = OnTimeout.STOP,
    ) = FlowStep(
        StepKind.TAP_TEXT,
        label,
        text = query,
        rowText = rowText,
        area = area,
        timeoutMs = timeoutMs,
        onTimeout = onTimeout,
    )

    /** A tap on text that is skipped after a short wait, for prompts that may not appear. */
    private fun textOptional(label: String, query: String, area: NormalizedRect? = null) = FlowStep(
        StepKind.TAP_TEXT,
        label,
        text = query,
        area = area,
        timeoutMs = 3_000,
        onTimeout = OnTimeout.SKIP,
    )

    private fun textWait(label: String, query: String, timeoutMs: Long, area: NormalizedRect? = null) = FlowStep(
        StepKind.WAIT_TEXT,
        label,
        text = query,
        area = area,
        timeoutMs = timeoutMs,
    )

    private fun textRepeat(
        label: String,
        query: String,
        rotation: String,
        timeoutMs: Long,
        onTimeout: OnTimeout = OnTimeout.STOP,
    ) = FlowStep(
        StepKind.REPEAT_UNTIL_TEXT,
        label,
        rotation = rotation,
        text = query,
        timeoutMs = timeoutMs,
        onTimeout = onTimeout,
    )

    /** Used by [HuntProgram] once an echo is in sight. */
    internal fun pickUpEcho(targetPackage: String) = Flow(
        "hunt-pick-up", "Pick up the echo", targetPackage,
        listOf(
            walkToEcho("Walk to the dropped echo", ABSORB, 60_000),
            textTap("Absorb prompt", ABSORB, 10_000).copy(onTimeout = OnTimeout.SKIP),
        ).map { it.copy(area = HuntProgram.PROMPT_AREA) }, // The whole screen took eight seconds on a hot phone.
    )

    private fun walkToEcho(label: String, query: String, timeoutMs: Long) = FlowStep(
        StepKind.WALK_TO_ECHO,
        label,
        text = query,
        timeoutMs = timeoutMs,
        onTimeout = OnTimeout.SKIP,
        skipSteps = 1, // The absorb tap that follows.
    )

    /** Passes only when the number next to [marker] is at least [minimum]; otherwise the flow stops. */
    private fun checkNumber(label: String, marker: String, minimum: Int, area: NormalizedRect? = null) = FlowStep(
        StepKind.CHECK_NUMBER,
        label,
        text = marker,
        number = minimum,
        area = area,
        timeoutMs = 15_000,
    )

    private fun countText(label: String, query: String, minimum: Int, area: NormalizedRect? = null) = FlowStep(
        StepKind.COUNT_TEXT,
        label,
        text = query,
        number = minimum,
        area = area,
        timeoutMs = 15_000,
    )

    private fun runFlow(label: String, key: String, onTimeout: OnTimeout) = FlowStep(
        StepKind.RUN_FLOW,
        label,
        flowId = key,
        onTimeout = onTimeout,
    )

    private fun tapImage(label: String, timeoutMs: Long) = FlowStep(
        StepKind.TAP_IMAGE,
        label,
        timeoutMs = timeoutMs,
    )

    /** An icon tap that is skipped after a short wait, for buttons that may not appear. */
    private fun optionalImage(label: String) = FlowStep(
        StepKind.TAP_IMAGE,
        label,
        timeoutMs = 3_000,
        onTimeout = OnTimeout.SKIP,
    )
}
