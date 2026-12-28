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
    val maxDurationMs: Long = 3_600_000,
) {
    fun create(id: String, targetPackage: String): Flow = Flow(id, title, targetPackage, steps, loops, maxDurationMs)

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
            Flow(ids.getValue(preset.key), preset.title, targetPackage, linked, preset.loops, preset.maxDurationMs)
        }
    }
}

object FlowPresets {
    private const val WALK = "move forward 1000"
    /**
     * A restart puts the player a few steps from the start prompt, facing anywhere. So step out and back on
     * each side, then a little ahead.
     */
    private const val FIND_START = "move right 600, move left 600, move back 600, move forward 600, " +
        "move left 600, move right 600, move forward 1000"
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
    /** The phone says "Challenge Complete" only after the reward was claimed. */
    private const val FIGHT_WON = "$CHALLENGE_COMPLETE|Claim the rewards|Claim Rewards|领取奖励|領取獎勵"
    private const val ABSORB = "Absorb|吸收"
    private const val CONFIRM = "Confirm|确认|確認|确定|確定"
    private const val CONTINUE = "Tap the blank area to continue|Click anywhere to continue|Click anywhere to close|Click to Continue|" +
        "点击空白处继续|點擊空白處繼續|点击空白处关闭|點擊空白處關閉|点击任意空白处继续|點擊任意空白處繼續"
    /** Travels. "Challenge" rows open a team page and start a fight instead, see [CHALLENGE]. */
    private const val PROCEED = "Go|Proceed|前往"
    private const val FAST_TRAVEL = "Travel|快速旅行|前往|Proceed"
    private const val CHALLENGE = "Challenge|挑战|挑戰"
    /** Beside "Match", which would invite strangers. */
    private const val SOLO = "Solo Challenge|单人挑战|單人挑戰"
    private const val EXIT = "Exit|退出|离开|離開"
    private const val WAVEPLATE_ROW = "*180 Waveplates|*结晶波片|*結晶波片"
    private const val NEST_CLEARED = "*Nest cleared|*Refreshes tomorrow|*Nest has been|*Nest will be refreshed"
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
    /** The stamina counter, at the same place on every page that has one. */
    private val STAMINA = NormalizedRect(0.5f, 0f, 1f, 0.15f)
    private val BOTTOM = NormalizedRect(0f, 0.5f, 1f, 1f)
    /** Right of the Guidebook's category menu, whose entries sit at the height of the rows. */
    private val GUIDEBOOK_LIST = NormalizedRect(0.34f, 0f, 1f, 1f)
    private val RIGHT = NormalizedRect(0.5f, 0f, 1f, 1f)
    private val LEFT = NormalizedRect(0f, 0f, 0.5f, 1f)
    private val BOTTOM_RIGHT = NormalizedRect(0.5f, 0.5f, 1f, 1f)
    private val GUIDEBOOK_MENU = NormalizedRect(0.1f, 0.1f, 0.34f, 0.9f)
    /** The rows of the Activity page, without the chests below them. */
    private val ACTIVITY_LIST = NormalizedRect(0.1f, 0.15f, 1f, 0.8f)
    /** The quest text under the minimap. */
    private val OBJECTIVE = NormalizedRect(0f, 0.2f, 0.4f, 0.45f)
    /** The claim dialog has the single claim on the left and the double one on the right. */
    private val CLAIM_ONCE = NormalizedRect(0.25f, 0.5f, 0.5f, 0.75f)
    private val CLAIM_DOUBLE = NormalizedRect(0.5f, 0.5f, 0.75f, 0.75f)
    private const val FOUR_HOURS = 14_400_000L

    /** The world loads after a challenge. The game ignores a tap in its first moment. */
    private val ARRIVE = listOf(
        FlowStep(StepKind.PAUSE, "Wait for the loading screen", timeoutMs = 8_000),
        FlowStep(StepKind.WAIT_IMAGE, "Arrive: the Guidebook icon", timeoutMs = 60_000),
        FlowStep(StepKind.PAUSE, "Let the world settle", timeoutMs = 3_000),
    )

    private val WIN_AND_OPEN_REWARD = listOf(
        textRepeat("Fight won (fight until seen)", FIGHT_WON, COMBAT, 300_000).copy(area = TOP),
        FlowStep(
            StepKind.WALK_TO_REWARD, "Walk to the reward marker", text = CLAIM, area = HuntProgram.PROMPT_AREA,
            timeoutMs = 90_000, onTimeout = OnTimeout.SKIP,
        ),
        textRepeat("Reward prompt (walk until seen)", CLAIM, WALK, 60_000).copy(area = HuntProgram.PROMPT_AREA),
        textTap("Reward prompt", CLAIM, 10_000, area = HuntProgram.PROMPT_AREA),
    )

    val all: List<FlowPreset> = listOf(
        FlowPreset(
            key = "domain",
            title = "Domain challenge (Forgery or Simulation)",
            description = "Start inside the domain, facing the start prompt. " +
                "Each loop claims one reward for 40 stamina and stops when less is left, so set loops to the runs you want.",
            desktopTask = "ForgeryTask, SimulationTask",
            loops = 5,
            steps = listOf(
                textRepeat("Start Challenge prompt (walk until seen)", START_CHALLENGE, FIND_START, 90_000)
                    .copy(area = HuntProgram.PROMPT_AREA),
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
        nests("nightmare-nest", "Nightmare nests", "Nightmare Purification"),
        nests("discord-nest", "Tacet Discord nests", "Tacet Discord Nest"),
        FlowPreset(
            key = "leave-challenge",
            title = "Leave a challenge",
            description = "Start inside a domain or nest. " +
                "The flow leaves it and waits for the open world; anywhere else it does nothing.",
            desktopTask = "DomainTask.make_sure_in_world",
            // The game can miss the first tap, and a question left open would block every flow after this one.
            loops = 2,
            steps = listOf(
                optionalImage("Leave icon (top left, inside a challenge)").copy(waitUntilGone = false),
                textTap("Confirm leaving", CONFIRM, 5_000, onTimeout = OnTimeout.SKIP).copy(skipSteps = ARRIVE.size),
            ) + ARRIVE,
        ),
        FlowPreset(
            key = "daily-forgery",
            title = "Daily Forgery Challenge",
            description = "Start in the open world. If today's 180 Waveplates are not used up yet, " +
                "the flow repeats the Forgery Challenge named in step 6 until fewer than 40 are left.",
            desktopTask = "DailyTask, ForgeryTask",
            loops = 1,
            steps = listOf(
                tapImage("Guidebook icon", 60_000),
                tapImage("Activity tab in the Guidebook", 20_000).copy(waitUntilGone = false),
                textRepeat("Waveplates row (scroll until seen)", WAVEPLATE_ROW, "wait 800, scroll down 25", 20_000)
                    .copy(area = ACTIVITY_LIST),
                // The row loses this button once 180 are used, and the button opens the Forgery list.
                textTap("Go on the Waveplates row", PROCEED, 10_000, area = ACTIVITY_LIST, rowText = WAVEPLATE_ROW),
                checkNumber("Stamina check (needs 40 of /240)", "/240", 40, area = STAMINA),
                textTap(
                    "Challenge on the row of your Forgery", CHALLENGE, 10_000,
                    area = GUIDEBOOK_LIST, rowText = "Midnight Tempest",
                ),
                textTap("Solo Challenge", SOLO, 20_000, area = BOTTOM_RIGHT),
                textTap("Start Challenge on the team page", START_CHALLENGE, 20_000, area = BOTTOM_RIGHT),
                runFlow("Fight until the stamina is used", "forgery-fights", OnTimeout.SKIP),
                textTap("Exit", EXIT, 10_000, area = BOTTOM, onTimeout = OnTimeout.SKIP),
            ) + ARRIVE,
        ),
        FlowPreset(
            key = "forgery-fights",
            title = "Forgery until the stamina is used",
            description = "Start inside a Forgery Challenge. " +
                "Each loop claims the double reward for 80 stamina, or the single one for 40, and stops when less is left.",
            desktopTask = "DomainTask.farm_in_domain",
            loops = 6,
            steps = listOf(
                textRepeat("Start Challenge prompt (walk until seen)", START_CHALLENGE, FIND_START, 90_000)
                    .copy(area = HuntProgram.PROMPT_AREA),
                textTap("Start Challenge prompt", START_CHALLENGE, 10_000),
            ) + WIN_AND_OPEN_REWARD + listOf(
                checkNumber("Enough for the double reward (80 of /240)", "/240", 80, area = STAMINA)
                    .copy(onTimeout = OnTimeout.SKIP, skipSteps = 1),
                textTap("Claim twice (spends 80 stamina)", CLAIM, 10_000, area = CLAIM_DOUBLE),
                // After a double claim the number is gone, so both of these are passed over.
                checkNumber("Enough for the single reward (40 of /240)", "/240", 40, area = STAMINA)
                    .copy(timeoutMs = 4_000, onTimeout = OnTimeout.SKIP, skipSteps = 1),
                textTap("Claim once (spends 40 stamina)", CLAIM, 10_000, area = CLAIM_ONCE, onTimeout = OnTimeout.SKIP),
                checkNumber("Enough left for another run (40)", "Remaining", 40, area = BOTTOM),
                textTap("Restart", RECHALLENGE, 10_000, area = BOTTOM),
                textOptional("Confirm restart", CONFIRM),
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
                // One tap claims every finished row, and one chest gives all the ready ones.
                textOptional("Claim daily reward", CLAIM, area = RIGHT),
                optionalImage("Activity chest for 20 points, glowing"),
                textOptional("Close reward popup", CONTINUE),
                optionalImage("Activity chest for 100 points, glowing"),
                textOptional("Close reward popup", CONTINUE),
            ),
        ),
        FlowPreset(
            key = "battle-pass",
            title = "Battle pass",
            description = "Start in the open world with the Menu icon on screen. " +
                "The flow opens the Pioneer Podcast battle pass and taps Claim All for the tasks, then for the rewards, " +
                "never the Unlock or Purchase button.",
            desktopTask = "DailyTask (claim_battle_pass)",
            loops = 1,
            steps = listOf(
                tapImage("Menu icon (top right)", 10_000),
                textTap("Pioneer Podcast entry", BATTLE_PASS_ENTRY, 10_000, area = TOP),
                textWait("Battle pass page (must show)", BATTLE_PASS, 10_000, area = TOP),
                // The tasks give the levels, so they come first.
                tapImage("Battle pass tasks tab", 10_000).copy(waitUntilGone = false),
                textOptional("Claim all tasks", CLAIM_ALL, area = BOTTOM),
                textOptional("Close task popup", CONTINUE),
                tapImage("Battle pass rewards tab", 10_000).copy(waitUntilGone = false),
                textOptional("Claim all rewards", CLAIM_ALL, area = BOTTOM),
                // Without the paid pass, this popup has a Confirm button beside the one that buys it.
                textOptional("Close reward popup", "$CONFIRM|$CONTINUE", area = BOTTOM),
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
                "It uses up the stamina on your Forgery Challenge, clears the nests, then claims everything; a part that cannot start is skipped.",
            desktopTask = "DailyTask",
            loops = 1,
            steps = listOf(
                runFlow("Mail: claim all", "mail-claim", OnTimeout.SKIP),
                runFlow("Back to the world", "close-menus", OnTimeout.SKIP),
                runFlow("Forgery Challenge", "daily-forgery", OnTimeout.SKIP),
                runFlow("Back to the world", "close-menus", OnTimeout.SKIP),
                // Each round of a nest flow starts by leaving the challenge before it.
                runFlow("Tacet Discord nests", "discord-nest", OnTimeout.SKIP),
                runFlow("Back to the world", "close-menus", OnTimeout.SKIP),
                runFlow("Nightmare nests", "nightmare-nest", OnTimeout.SKIP),
                runFlow("Back to the world", "close-menus", OnTimeout.SKIP),
                runFlow("Leave the last challenge", "leave-challenge", OnTimeout.SKIP),
                runFlow("Daily rewards", "daily", OnTimeout.SKIP),
                runFlow("Back to the world", "close-menus", OnTimeout.SKIP),
                runFlow("Battle pass", "battle-pass", OnTimeout.SKIP),
                runFlow("Back to the world", "close-menus", OnTimeout.SKIP),
            ),
            maxDurationMs = FOUR_HOURS,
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
    private fun fightAndClaim(staminaPerRun: Int) = WIN_AND_OPEN_REWARD + listOf(
        checkNumber("Stamina check (needs $staminaPerRun of /240)", "/240", staminaPerRun, area = STAMINA),
        textTap("Claim once (spends $staminaPerRun stamina)", CLAIM, 10_000, area = CLAIM_ONCE),
        textTap("Rechallenge", RECHALLENGE, 30_000),
        textOptional("Confirm rechallenge", CONFIRM),
    )

    /** Every nest of one Guidebook list, one per loop, until no row is left at zero. */
    private fun nests(key: String, title: String, category: String) = FlowPreset(
        key = key,
        title = title,
        description = "Start in the open world. " +
            "Each loop clears the next nest that still shows 0 defeated, and the flow ends when there is none.",
        desktopTask = "NightmareNestTask",
        loops = 20,
        steps = listOf(
            runFlow("Leave the nest before", "leave-challenge", OnTimeout.SKIP),
            tapImage("Guidebook icon", 60_000),
            tapImage("Material Collection tab in the Guidebook", 20_000).copy(waitUntilGone = false),
            textRepeat("$category (scroll until seen)", category, "wait 800, scroll down 30 at 20", 20_000)
                .copy(area = GUIDEBOOK_MENU),
            textTap(category, category, 10_000, area = GUIDEBOOK_MENU).copy(waitUntilGone = false),
            textRepeat("Untouched nest (scroll until seen)", NEST_ROWS, "wait 800, scroll down 30 at 60", 40_000)
                .copy(area = GUIDEBOOK_LIST),
            textTap("Challenge on that row", CHALLENGE, 10_000, area = GUIDEBOOK_LIST, rowText = NEST_ROWS),
            textTap("Start Challenge on the team page", START_CHALLENGE, 20_000, area = BOTTOM_RIGHT),
            textRepeat("Nest cleared (fight until seen)", NEST_CLEARED, COMBAT, 600_000).copy(area = OBJECTIVE),
            walkToEcho("Walk to the dropped echo, if any", ABSORB, 60_000),
            textTap("Absorb prompt", ABSORB, 10_000, onTimeout = OnTimeout.SKIP),
        ),
        maxDurationMs = FOUR_HOURS,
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
