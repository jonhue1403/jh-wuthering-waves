package com.jh.wuwa.core

import org.junit.Assert.*
import org.junit.Test

class OcrDomainRunnerTest {
    private val region = NormalizedRect(0.05f, 0.05f, 0.95f, 0.95f)
    private val box = NormalizedRect(0.3f, 0.3f, 0.7f, 0.5f)
    private val entry = "Start Challenge"
    private val attack = "Attack"
    private val claim = "Claim Rewards"
    private val price = "Waveplates 40"
    private val repeat = "Repeat Challenge"
    private fun cue(text: String) = DomainCue(text, region)
    private val routine = OcrDomainRoutine(
        "com.jh.wuwa.mobile", 720, 1280, "FF Mech Core",
        cue(entry), cue(attack), cue(claim), cue(price), cue("FF Mech Core ×{n}"), cue(repeat),
        waveplatesPerClaim = 40, waveplateBudget = 80, maxRuns = 2,
    )
    private inner class Session(config: OcrDomainRoutine = routine) {
        val runner = OcrDomainRunner(config, 0)
        var now = 0L
        fun read(vararg text: String): RoutineDecision {
            now += 300
            return runner.observe(text.map { OcrLine(it, box) }, now, now)
        }
        fun seeTwice(vararg text: String): RoutineDecision {
            assertEquals(RoutineDecision.Wait, read(*text))
            return read(*text)
        }
        fun tap(vararg text: String) {
            assertTrue(seeTwice(*text) is RoutineDecision.Tap)
            runner.acknowledgeTap(true, ++now)
        }
        fun fight() {
            tap(entry)
            tap(attack)
        }
        fun claim() {
            fight()
            tap(this@OcrDomainRunnerTest.claim, price)
            assertTrue(runner.claimPending)
        }
    }

    @Test fun twoDomainRunsRequireCombatReceiptsAndOrdinaryBudget() {
        val s = Session()
        s.claim()
        assertEquals(RoutineDecision.Wait, s.seeTwice("FF Mech Core x2", repeat))
        assertEquals(1, s.runner.completedRuns)
        assertFalse(s.runner.claimPending)
        s.tap(repeat)
        s.claim()
        assertTrue(s.seeTwice("ＦＦ Mech  Core × 3", repeat) is RoutineDecision.Finished)
        assertEquals(2, s.runner.completedRuns)
        assertEquals(80, s.runner.waveplatesCommitted)
        assertEquals(5, s.runner.observedRewardQuantity)
        assertEquals(7, s.runner.completedTaps)
    }

    @Test fun budgetStopsBeforeEntryOrAfterAClaimEvenIfRunTargetIsHigher() {
        assertTrue(Session(routine.copy(waveplateBudget = 39)).read(entry) is RoutineDecision.Finished)
        val s = Session(routine.copy(waveplateBudget = 79))
        s.claim()
        assertTrue(s.seeTwice("FF Mech Core ×1", repeat) is RoutineDecision.Finished)
        assertEquals(40, s.runner.waveplatesCommitted)
        assertEquals(1, s.runner.completedRuns)
    }

    @Test fun receiptMustBePositiveExactStableAndFromRewardScreen() {
        val s = Session()
        s.claim()
        listOf("FF Howler Core x2", "FF Mech Core x0", "FF Mech Core x10000", "FF Mech Core x2 bonus").forEach {
            assertEquals(RoutineDecision.Wait, s.seeTwice(it, repeat))
        }
        assertEquals(RoutineDecision.Wait, s.seeTwice("FF Mech Core x2"))
        assertEquals(RoutineDecision.Wait, s.read("FF Mech Core x2", repeat))
        assertEquals(RoutineDecision.Wait, s.read("FF Mech Core x3", repeat))
        assertTrue(s.runner.claimPending)
        assertEquals(0, s.runner.completedRuns)
        assertEquals(RoutineDecision.Wait, s.read("FF Mech Core x3", repeat))
        assertEquals(1, s.runner.completedRuns)
    }

    @Test fun premiumNamedMaterialReceiptsAreDistinctFromPremiumSpending() {
        val s = Session(routine.copy(materialLabel = "Premium Tuner", receipt = cue("Premium Tuner ×{n}"), maxRuns = 1))
        s.claim()
        assertTrue(s.seeTwice("Premium Tuner ×3", repeat) is RoutineDecision.Finished)
        assertEquals(1, s.runner.completedRuns)
        val spend = Session()
        spend.fight()
        assertTrue(spend.read(claim, price, "Premium Tuner Purchase") is RoutineDecision.Finished)
        assertEquals(0, spend.runner.waveplatesCommitted)
    }

    @Test fun aPendingClaimCannotBeRepeatedEvenIfClaimScreenDoesNotChange() {
        val s = Session()
        s.claim()
        repeat(5) { assertEquals(RoutineDecision.Wait, s.read(claim, price)) }
        assertEquals(40, s.runner.waveplatesCommitted)
        s.runner.cancel("Capture stopped")
        assertTrue(s.runner.claimPending)
        assertTrue(s.runner.finished)
        assertTrue(s.read("FF Mech Core ×2", repeat) is RoutineDecision.Finished)
        assertEquals(0, s.runner.completedRuns)
    }

    @Test fun ambiguousCostsConflictingScreensAndMissingCombatCannotSpend() {
        val s = Session()
        s.tap(entry)
        assertEquals(RoutineDecision.Wait, s.seeTwice(claim, price))
        s.tap(attack)
        listOf(arrayOf(claim), arrayOf(price), arrayOf(claim, "Waveplates 60"),
            arrayOf(claim, price, "Waveplates 60"), arrayOf(claim, price, repeat),
            arrayOf(claim, claim, price), arrayOf(claim, price, attack)).forEach {
            assertEquals(RoutineDecision.Wait, s.seeTwice(*it))
        }
        assertEquals(0, s.runner.waveplatesCommitted)
    }

    @Test fun refillAndPremiumDialogsStopBeforeDispatchEvenWhenOCRSplitsText() {
        listOf(arrayOf("Astri", "te"), arrayOf("Crystal", "Solvent"), arrayOf("Re", "fill"),
            arrayOf("Insufficient", "Waveplates"), arrayOf("Waveplate", "Crystal")).forEach {
            val s = Session()
            s.fight()
            assertTrue(s.read(claim, price, *it) is RoutineDecision.Finished)
            assertFalse(s.runner.claimPending)
            assertEquals(0, s.runner.waveplatesCommitted)
        }
    }

    @Test fun duplicatesUnknownPositionsClippedRowsAndStaleFramesDoNotArm() {
        val r = OcrDomainRunner(routine, 0)
        fun observe(t: Long, vararg rects: NormalizedRect?, now: Long = t) =
            r.observe(rects.map { OcrLine(entry, it) }, t, now)
        assertEquals(RoutineDecision.Wait, observe(10, box, null))
        assertEquals(RoutineDecision.Wait, observe(20, region))
        assertEquals(RoutineDecision.Wait, observe(30, box))
        assertEquals(RoutineDecision.Wait, observe(30, box))
        assertEquals(RoutineDecision.Wait, observe(60, box, now = 1200))
        assertEquals(RoutineDecision.Wait, observe(1250, box))
        assertTrue(observe(1350, box) is RoutineDecision.Tap)
        assertTrue(r.poll(3400) is RoutineDecision.Finished)
    }

    @Test fun combatIsBoundedAndFixedRewardMustMatchConfiguredQuantity() {
        val s = Session(routine.copy(maxAttacksPerRun = 1))
        s.fight()
        assertTrue(s.seeTwice(attack) is RoutineDecision.Finished)
        val fixed = Session(routine.copy(receipt = cue("FF Mech Core x2")))
        fixed.claim()
        assertEquals(RoutineDecision.Wait, fixed.seeTwice("FF Mech Core x3", repeat))
        assertTrue(fixed.runner.claimPending)
        assertTrue(fixed.runner.poll(200_000) is RoutineDecision.Finished)
    }

    @Test fun geometryIncludesPhysicalResolutionAndRotationsWithTheSameAspectRatio() {
        val exact = routine.copy(displayWidth = 1080, displayHeight = 1920, displayRotation = 0)
        assertTrue(exact.matchesDisplay(720, 1280, 1080, 1920, 0))
        assertFalse(exact.matchesDisplay(720, 1280, 1080, 1920, 2))
        assertFalse(exact.matchesDisplay(720, 1280, 1440, 2560, 0))
        rejects { routine.copy(displayWidth = 1080) }
        assertTrue(matchesDomainCueText("Claim Rewards", "ＣＬＡＩＭ   Rewards"))
    }

    @Test fun invalidCalibrationsAndCatalogDriftAreDetected() {
        rejects { routine.copy(cost = cue("Waveplates 60")) }
        rejects { routine.copy(receipt = cue("Different material ×{n}")) }
        rejects { routine.copy(receipt = cue("FF Mech Core x0")) }
        rejects { routine.copy(combat = routine.entry) }
        assertEquals(27, FarmingMaterialCatalog.englishLabels.distinct().size)
        assertTrue("FF Mech Core" in FarmingMaterialCatalog.englishLabels)
    }
}
