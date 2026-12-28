package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextStepRunnerTest {
    private val layout = ControlLayout(96, 64, mapOf(GameControl.ATTACK to NormalizedPoint(0.9f, 0.9f)))
    private val tail = FlowStep(StepKind.PERFORM, "Tail", rotation = "wait 50")
    private val marker = FlowStep(StepKind.PERFORM, "Marker", rotation = "wait 50")

    private fun step(
        kind: StepKind,
        text: String = "Claim",
        rotation: String = "",
        rowText: String = "",
        timeoutMs: Long = 3_000,
        onTimeout: OnTimeout = OnTimeout.STOP,
        skipSteps: Int = 0,
        waitUntilGone: Boolean = true,
        number: Int = 1,
        area: NormalizedRect? = null,
    ) = FlowStep(
        kind, "Read step", timeoutMs = timeoutMs, onTimeout = onTimeout, skipSteps = skipSteps,
        waitUntilGone = waitUntilGone, text = text, rowText = rowText, number = number, area = area,
        rotation = rotation,
    )

    private fun runner(vararg steps: FlowStep) = FlowRunner(
        FlowProgram(Flow("text-flow", "Text flow", "com.jh.wuwa.mobile", steps.toList()), layout), 0,
    )

    private fun item(text: String, x: Float, y: Float, width: Float = 0.2f, height: Float = 0.05f) = TextItem(
        text, 0.95, NormalizedRect(x - width / 2, y - height / 2, x + width / 2, y + height / 2),
    )

    private fun claim(x: Float = 0.5f, y: Float = 0.5f) = listOf(item("Claim", x, y))

    private fun stamina(value: Int) = listOf(item("$value/240", 0.5f, 0.5f, width = 0.3f))

    private fun read(
        at: Long,
        items: List<TextItem>,
        captured: Long = at,
        area: NormalizedRect? = null,
    ) = ScreenText(items, captured, area)

    private fun FlowRunner.tick(now: Long, text: ScreenText?): RoutineDecision =
        update(patternedFrame(now), now, targetActive = true, captureActive = true, senses = Senses(text = text))

    /** Feeds a fresh frame every [every] ms and acknowledges each gesture 10 ms after it is issued. */
    private fun FlowRunner.drive(
        from: Long,
        to: Long,
        every: Long = 100,
        text: (Long) -> ScreenText? = { null },
    ): List<RoutineDecision> {
        val decisions = mutableListOf<RoutineDecision>()
        var now = from
        while (now <= to && !finished) {
            val decision = tick(now, text(now))
            decisions += decision
            if (decision is RoutineDecision.Perform || decision is RoutineDecision.Tap) {
                acknowledgeTap(true, now + 10)
            }
            now += every
        }
        return decisions
    }

    private fun RoutineDecision.tapPoint(): NormalizedPoint = (this as RoutineDecision.Tap).point

    private fun assertPoint(expectedX: Float, expectedY: Float, actual: NormalizedPoint) {
        assertEquals(expectedX, actual.x, 1e-4f)
        assertEquals(expectedY, actual.y, 1e-4f)
    }

    private fun requestOf(step: FlowStep): SenseRequest = FlowRunner(
        FlowProgram(Flow("one", "One", "com.jh.wuwa.mobile", listOf(step, tail)), layout), 0,
    ).senseRequest

    // TAP_TEXT

    @Test
    fun tapNeedsTwoReadsThatAgreeAndTapsTheCentreOfTheMatch() {
        val r = runner(step(StepKind.TAP_TEXT), tail)
        assertEquals(RoutineDecision.Wait, r.tick(100, read(100, claim(0.3f, 0.6f))))
        assertEquals(0, r.completedTaps)
        val decision = r.tick(200, read(200, claim(0.3f, 0.6f)))
        assertTrue(decision is RoutineDecision.Tap)
        assertPoint(0.3f, 0.6f, decision.tapPoint())
    }

    @Test
    fun aMatchThatJumpsBetweenReadsNeverTaps() {
        val r = runner(step(StepKind.TAP_TEXT), tail)
        listOf(0.2f, 0.8f, 0.2f, 0.8f, 0.2f, 0.8f).forEachIndexed { index, x ->
            val now = 100L + 100L * index
            assertEquals("read $index", RoutineDecision.Wait, r.tick(now, read(now, claim(x, 0.5f))))
        }
        assertEquals(0, r.completedTaps)
        assertFalse(r.finished)
    }

    @Test
    fun aReadDeliveredAgainCountsOnlyOnce() {
        val r = runner(step(StepKind.TAP_TEXT), tail)
        val once = read(100, claim())
        assertEquals(RoutineDecision.Wait, r.tick(100, once))
        assertEquals(RoutineDecision.Wait, r.tick(200, once))
        assertEquals(RoutineDecision.Wait, r.tick(300, once))
        assertEquals(RoutineDecision.Wait, r.tick(400, once))
        assertFalse(r.finished)
        assertTrue(r.tick(500, read(500, claim())) is RoutineDecision.Tap)
    }

    @Test
    fun readsCapturedBeforeTheStepStartedDoNotCount() {
        val r = runner(FlowStep(StepKind.PAUSE, "Pause", timeoutMs = 1_000), step(StepKind.TAP_TEXT), tail)
        assertEquals(RoutineDecision.Wait, r.tick(1_000, null))
        assertEquals(1, r.stepIndex)
        // Captured before the step started, then exactly at its start: neither is evidence.
        assertEquals(RoutineDecision.Wait, r.tick(1_010, read(1_010, claim(), captured = 990)))
        assertEquals(RoutineDecision.Wait, r.tick(1_020, read(1_020, claim(), captured = 1_000)))
        assertEquals(RoutineDecision.Wait, r.tick(1_100, read(1_100, claim())))
        assertTrue(r.tick(1_200, read(1_200, claim())) is RoutineDecision.Tap)
    }

    @Test
    fun readsStaleByMoreThanTenSecondsAreIgnoredAndExactlyTenSecondsCount() {
        val r = runner(step(StepKind.TAP_TEXT, timeoutMs = 30_000), tail)
        assertEquals(RoutineDecision.Wait, r.tick(10_100, read(10_100, claim(), captured = 99)))
        assertEquals(RoutineDecision.Wait, r.tick(10_200, read(10_200, claim(), captured = 199)))
        assertEquals(0, r.completedTaps)
        // Exactly 10 s old is still fresh enough.
        assertEquals(RoutineDecision.Wait, r.tick(10_300, read(10_300, claim(), captured = 300)))
        assertTrue(r.tick(10_400, read(10_400, claim(), captured = 400)) is RoutineDecision.Tap)
    }

    @Test
    fun readsFromTheFutureAreIgnored() {
        val r = runner(step(StepKind.TAP_TEXT), tail)
        assertEquals(RoutineDecision.Wait, r.tick(100, read(100, claim(), captured = 150)))
        assertEquals(RoutineDecision.Wait, r.tick(200, read(200, claim(), captured = 250)))
        assertEquals(0, r.completedTaps)
        assertFalse(r.finished)
    }

    @Test
    fun readsForAnotherAreaAreIgnored() {
        val area = NormalizedRect(0.1f, 0.1f, 0.9f, 0.9f)
        val other = NormalizedRect(0f, 0f, 0.5f, 0.5f)
        val r = runner(step(StepKind.TAP_TEXT, area = area), tail)
        assertEquals(RoutineDecision.Wait, r.tick(100, read(100, claim(), area = other)))
        assertEquals(RoutineDecision.Wait, r.tick(200, read(200, claim(), area = other)))
        assertEquals(RoutineDecision.Wait, r.tick(300, read(300, claim(), area = null)))
        assertEquals(RoutineDecision.Wait, r.tick(400, read(400, claim(), area = area)))
        assertTrue(r.tick(500, read(500, claim(), area = area)) is RoutineDecision.Tap)
    }

    @Test
    fun rowModeTapsTheMatchOnTheRowOfTheRowText() {
        val rows = listOf(
            item("Daily", 0.2f, 0.3f), item("Claim", 0.8f, 0.3f),
            item("Weekly", 0.2f, 0.7f), item("Claim", 0.8f, 0.7f),
        )
        val withRow = runner(step(StepKind.TAP_TEXT, rowText = "Weekly"), tail)
        assertEquals(RoutineDecision.Wait, withRow.tick(100, read(100, rows)))
        assertPoint(0.8f, 0.7f, withRow.tick(200, read(200, rows)).tapPoint())

        // Without a row, the topmost match is tapped.
        val withoutRow = runner(step(StepKind.TAP_TEXT), tail)
        withoutRow.tick(100, read(100, rows))
        assertPoint(0.8f, 0.3f, withoutRow.tick(200, read(200, rows)).tapPoint())
    }

    @Test
    fun afterTheTapItWaitsUntilTheTextIsGoneFromThatSpotEvenIfTheSameWordsRemainElsewhere() {
        val both = listOf(item("Claim", 0.8f, 0.3f), item("Claim", 0.8f, 0.7f))
        val lowerOnly = claim(0.8f, 0.7f)
        val r = runner(step(StepKind.TAP_TEXT, timeoutMs = 30_000), tail)
        r.tick(100, read(100, both))
        assertPoint(0.8f, 0.3f, r.tick(200, read(200, both)).tapPoint())
        r.acknowledgeTap(true, 210)

        assertEquals(RoutineDecision.Wait, r.tick(300, read(300, lowerOnly)))
        assertEquals(0, r.stepIndex)
        assertEquals(RoutineDecision.Wait, r.tick(400, read(400, lowerOnly)))
        assertEquals(1, r.stepIndex)
        assertEquals(1, r.completedTaps)
    }

    @Test
    fun aTappedTextThatStaysNeverGetsASecondTap() {
        val both = listOf(item("Claim", 0.8f, 0.3f), item("Claim", 0.8f, 0.7f))
        val r = runner(step(StepKind.TAP_TEXT, timeoutMs = 30_000), tail)
        r.tick(100, read(100, both))
        assertTrue(r.tick(200, read(200, both)) is RoutineDecision.Tap)
        r.acknowledgeTap(true, 210)
        for (now in 300L..25_000L step 100) {
            assertEquals("at $now", RoutineDecision.Wait, r.tick(now, read(now, both)))
        }
        assertEquals(1, r.completedTaps)
        assertEquals(0, r.stepIndex)
        assertFalse(r.finished)
    }

    @Test
    fun withWaitUntilGoneOffTheStepAdvancesAtOnceAfterTheTap() {
        val r = runner(step(StepKind.TAP_TEXT, waitUntilGone = false), tail)
        r.tick(100, read(100, claim()))
        assertTrue(r.tick(200, read(200, claim())) is RoutineDecision.Tap)
        r.acknowledgeTap(true, 210)
        assertEquals(1, r.stepIndex)
        assertEquals(1, r.completedTaps)
    }

    @Test
    fun readsCapturedBeforeTheTapNeverCountTowardsItsDisappearance() {
        val r = runner(step(StepKind.TAP_TEXT), tail)
        r.tick(100, read(100, claim()))
        assertTrue(r.tick(200, read(200, claim())) is RoutineDecision.Tap)
        r.acknowledgeTap(true, 400)

        assertEquals(RoutineDecision.Wait, r.tick(410, read(410, emptyList(), captured = 390)))
        assertEquals(RoutineDecision.Wait, r.tick(420, read(420, emptyList(), captured = 400)))
        assertEquals(0, r.stepIndex)
        // Only the two reads captured after the acknowledgement count.
        assertEquals(RoutineDecision.Wait, r.tick(430, read(430, emptyList(), captured = 410)))
        assertEquals(0, r.stepIndex)
        assertEquals(RoutineDecision.Wait, r.tick(440, read(440, emptyList(), captured = 420)))
        assertEquals(1, r.stepIndex)
    }

    // WAIT_TEXT and COUNT_TEXT

    @Test
    fun waitTextNeedsTwoFindsInARowAndAnyMissResetsThem() {
        val r = runner(step(StepKind.WAIT_TEXT), tail)
        assertEquals(RoutineDecision.Wait, r.tick(100, read(100, claim())))
        assertEquals(RoutineDecision.Wait, r.tick(200, read(200, emptyList())))
        assertEquals(RoutineDecision.Wait, r.tick(300, read(300, claim())))
        assertEquals(0, r.stepIndex)
        assertEquals(RoutineDecision.Wait, r.tick(400, read(400, claim())))
        assertEquals(1, r.stepIndex)
    }

    @Test
    fun countTextCountsDistinctAlternativesAndNotTwoLinesOfTheSameOne() {
        val two = listOf(item("Claim", 0.2f, 0.3f), item("Collect", 0.2f, 0.7f))
        val counted = runner(step(StepKind.COUNT_TEXT, text = "Claim|Collect|Reward", number = 2), tail)
        assertEquals(RoutineDecision.Wait, counted.tick(100, read(100, two)))
        assertEquals(RoutineDecision.Wait, counted.tick(200, read(200, two)))
        assertEquals(1, counted.stepIndex)

        // "Claim" and "Claim now" both match the same alternative, so only one counts.
        val sameTwice = listOf(item("Claim", 0.2f, 0.3f), item("Claim now", 0.2f, 0.7f))
        val r = runner(step(StepKind.COUNT_TEXT, text = "Claim|Collect|Reward", number = 2), tail)
        for (now in 100L..500L step 100) assertEquals(RoutineDecision.Wait, r.tick(now, read(now, sameTwice)))
        assertEquals(0, r.stepIndex)
        val reward = item("Reward", 0.8f, 0.5f)
        assertEquals(RoutineDecision.Wait, r.tick(600, read(600, sameTwice + reward)))
        assertEquals(RoutineDecision.Wait, r.tick(700, read(700, sameTwice + reward)))
        assertEquals(1, r.stepIndex)
    }

    // CHECK_NUMBER

    @Test
    fun checkNumberNeedsTheSameValueTwiceInARow() {
        val r = runner(step(StepKind.CHECK_NUMBER, text = "/240", number = 50), tail)
        assertEquals(RoutineDecision.Wait, r.tick(100, read(100, stamina(60))))
        assertEquals(RoutineDecision.Wait, r.tick(200, read(200, stamina(61))))
        assertEquals(0, r.stepIndex)
        assertEquals(RoutineDecision.Wait, r.tick(300, read(300, stamina(61))))
        assertEquals(1, r.stepIndex)
        assertFalse(r.finished)
    }

    @Test
    fun checkNumberPassesAtExactlyTheMinimum() {
        val r = runner(step(StepKind.CHECK_NUMBER, text = "/240", number = 50), tail)
        r.tick(100, read(100, stamina(50)))
        assertEquals(RoutineDecision.Wait, r.tick(200, read(200, stamina(50))))
        assertEquals(1, r.stepIndex)
        assertFalse(r.finished)
    }

    @Test
    fun checkNumberBelowTheMinimumStopsNamingBothNumbers() {
        val r = runner(step(StepKind.CHECK_NUMBER, text = "/240", number = 50), tail)
        assertEquals(RoutineDecision.Wait, r.tick(100, read(100, stamina(49))))
        assertFalse(r.finished)
        val decision = r.tick(200, read(200, stamina(49)))
        assertTrue(decision is RoutineDecision.Finished)
        assertTrue(r.message, r.message.startsWith("Stopped at step 1 (Read step)"))
        assertTrue(r.message, r.message.contains("49 is below 50"))
    }

    @Test
    fun checkNumberWithSkipJumpsOverOneAndTheSkipSteps() {
        val r = runner(
            step(StepKind.CHECK_NUMBER, text = "/240", number = 50, onTimeout = OnTimeout.SKIP, skipSteps = 1),
            marker, tail,
        )
        r.tick(100, read(100, stamina(10)))
        assertEquals(RoutineDecision.Wait, r.tick(200, read(200, stamina(10))))
        assertEquals(2, r.stepIndex)
        assertFalse(r.finished)
    }

    @Test
    fun checkNumberSkipPastTheEndOfTheFlowFinishesTheLoop() {
        val r = runner(step(StepKind.CHECK_NUMBER, text = "/240", number = 50, onTimeout = OnTimeout.SKIP, skipSteps = 1))
        r.tick(100, read(100, stamina(10)))
        assertTrue(r.tick(200, read(200, stamina(10))) is RoutineDecision.Finished)
        assertTrue(r.finished)
        assertEquals(FlowOutcome.COMPLETED, r.outcome)
        assertEquals("Finished 1 loop", r.message)
    }

    @Test
    fun anUnreadableNumberTimesOutWithTheTimeLimitMessage() {
        val r = runner(step(StepKind.CHECK_NUMBER, text = "/240", number = 50, timeoutMs = 3_000), tail)
        var now = 100L
        while (!r.finished && now <= 10_000) {
            r.tick(now, read(now, listOf(item("Stamina", 0.5f, 0.5f))))
            now += 100
        }
        assertTrue(r.finished)
        assertTrue(r.message, r.message.contains("time limit reached"))
        assertTrue("finished at $now", now <= 3_100)
    }

    // WAIT_TEXT over slow phones and missing reads

    @Test
    fun repeatUntilTextKeepsFiringWhileReadsAreSlow() {
        val r = runner(step(StepKind.REPEAT_UNTIL_TEXT, rotation = "attack", timeoutMs = 30_000), tail)
        val decisions = r.drive(100, 2_600) { now ->
            if (now == 2_500L) read(now, listOf(item("Loading", 0.5f, 0.5f))) else null
        }
        assertTrue(decisions.count { it is RoutineDecision.Perform } >= 5)
        assertFalse(r.finished)
    }

    /** A list that scrolled while a slow phone was still reading it lost the row it had just found. */
    @Test
    fun scrollingAndWalkingLookBeforeEveryMove() {
        val r = runner(step(StepKind.REPEAT_UNTIL_TEXT, rotation = "scroll down 30", timeoutMs = 60_000), tail)
        assertEquals("nothing read yet", RoutineDecision.Wait, r.tick(3_000, null))
        assertTrue(r.tick(3_100, read(3_100, emptyList())) is RoutineDecision.Perform)
        r.acknowledgeTap(true, 3_400)
        assertEquals("read before the scroll ended", RoutineDecision.Wait, r.tick(6_000, read(6_000, claim(), captured = 3_300)))
        assertEquals(RoutineDecision.Wait, r.tick(9_000, read(9_000, claim(), captured = 3_500)))
        r.tick(9_100, read(9_100, claim()))
        assertEquals(1, r.stepIndex)
    }

    @Test
    fun repeatUntilTextHoldsFireAfterTheFirstMatchUntilTheNextRead() {
        val r = runner(step(StepKind.REPEAT_UNTIL_TEXT, rotation = "attack", timeoutMs = 30_000), tail)
        assertTrue(r.drive(100, 900).any { it is RoutineDecision.Perform })

        val held = r.drive(1_000, 2_400) { now -> if (now == 1_000L) read(now, claim()) else null }
        assertTrue(held.none { it is RoutineDecision.Perform })
        assertEquals(0, r.stepIndex)

        val resumed = r.drive(2_500, 2_600) { now ->
            if (now == 2_500L) read(now, listOf(item("Loading", 0.5f, 0.5f))) else null
        }
        assertTrue(resumed.any { it is RoutineDecision.Perform })
    }

    @Test
    fun aSlowPhoneWithOneReadEvery2500MsStillGetsTwoReadsWithinTheThreeSecondLimit() {
        val r = runner(step(StepKind.WAIT_TEXT, timeoutMs = 3_000))
        r.drive(100, 6_000) { now -> if (now % 2_500L == 0L && now > 0) read(now, claim()) else null }
        assertTrue(r.finished)
        assertEquals("Finished 1 loop", r.message)
    }

    /** Measured on a real phone: a page with 34 lines takes up to 3.4 seconds to read while the game runs. */
    @Test
    fun aBusyPageThatTakesOverThreeSecondsToReadIsStillTapped() {
        val r = runner(step(StepKind.TAP_TEXT, timeoutMs = 3_000, onTimeout = OnTimeout.SKIP), tail)
        val decisions = r.drive(0, 9_000) { now ->
            if (now < 3_500) null else ((now - 100) / 3_400 - 1).let { read(now, claim(), captured = 100 + it * 3_400) }
        }
        assertEquals(1, decisions.count { it is RoutineDecision.Tap })
    }

    /** Measured on a real phone: one read takes about 1.5 seconds while the game runs. */
    @Test
    fun aMatchFirstSeenAtTheTimeLimitStillGetsItsConfirmingRead() {
        val r = runner(step(StepKind.TAP_TEXT, timeoutMs = 3_000, onTimeout = OnTimeout.SKIP), tail)
        val decisions = r.drive(0, 6_000) { now ->
            when {
                now < 1_500 -> null
                now < 3_000 -> read(now, emptyList(), captured = 1_500)
                now < 4_500 -> read(now, claim(), captured = 3_000)
                else -> read(now, claim(), captured = 4_500)
            }
        }
        assertEquals(1, decisions.count { it is RoutineDecision.Tap })
    }

    @Test
    fun noReadsAtAllStillEndsTheStepWithinABoundedTime() {
        val r = runner(step(StepKind.WAIT_TEXT, timeoutMs = 3_000), tail)
        var now = 100L
        while (!r.finished && now < 120_000) {
            r.tick(now, null)
            now += 100
        }
        assertTrue(r.finished)
        assertTrue(r.message, r.message.contains("time limit reached"))
        assertTrue("ended at $now", now <= 50_000)
    }

    @Test
    fun theFirstModelLoadIsNotChargedToTheStep() {
        val r = runner(step(StepKind.WAIT_TEXT, timeoutMs = 3_000), tail)
        var now = 100L
        while (now < 12_000) {
            assertEquals("at $now", RoutineDecision.Wait, r.tick(now, null))
            now += 100
        }
        assertEquals(RoutineDecision.Wait, r.tick(12_000, read(12_000, claim())))
        assertEquals(RoutineDecision.Wait, r.tick(12_100, read(12_100, claim())))
        assertEquals(1, r.stepIndex)
        assertFalse(r.message, r.finished)
    }

    // What the step asks the sensors for

    @Test
    fun senseRequestMatchesEachStepKindAndIsEmptyAfterFinishing() {
        val area = NormalizedRect(0.1f, 0.2f, 0.8f, 0.9f)
        assertEquals(SenseRequest(text = true, area = area), requestOf(step(StepKind.TAP_TEXT, area = area)))
        assertEquals(SenseRequest(text = true), requestOf(step(StepKind.WAIT_TEXT)))
        assertEquals(SenseRequest(text = true), requestOf(step(StepKind.REPEAT_UNTIL_TEXT, rotation = "attack")))
        assertEquals(SenseRequest(text = true), requestOf(step(StepKind.CHECK_NUMBER, text = "/240")))
        assertEquals(SenseRequest(text = true), requestOf(step(StepKind.COUNT_TEXT, text = "Claim|Collect", number = 2)))

        val image = TemplateMatcher.capture(patternedFrame(0), testRegion)
        assertEquals(SenseRequest.NONE, requestOf(FlowStep(StepKind.TAP_IMAGE, "Image", image = image)))
        assertEquals(SenseRequest.NONE, requestOf(FlowStep(StepKind.WAIT_IMAGE, "Image", image = image)))
        assertEquals(
            SenseRequest.NONE,
            requestOf(FlowStep(StepKind.REPEAT_UNTIL_IMAGE, "Image", image = image, rotation = "attack")),
        )
        assertEquals(SenseRequest.NONE, requestOf(FlowStep(StepKind.PERFORM, "Perform", rotation = "attack")))
        assertEquals(SenseRequest.NONE, requestOf(FlowStep(StepKind.PAUSE, "Pause", timeoutMs = 500)))

        val r = runner(step(StepKind.TAP_TEXT, area = area), tail)
        assertEquals(SenseRequest(text = true, area = area), r.senseRequest)
        r.cancel("Stopped")
        assertEquals(SenseRequest.NONE, r.senseRequest)

        val finished = runner(step(StepKind.WAIT_TEXT))
        finished.tick(100, read(100, claim()))
        finished.tick(200, read(200, claim()))
        assertTrue(finished.finished)
        assertEquals(SenseRequest.NONE, finished.senseRequest)
    }
}
