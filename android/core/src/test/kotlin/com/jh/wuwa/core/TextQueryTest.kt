package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class TextQueryTest {
    private fun item(text: String, top: Float = 0.5f, left: Float = 0.5f) =
        TextItem(text, 0.9, NormalizedRect(left, top, left + 0.05f, top + 0.02f))

    @Test
    fun alternativesSeparatedByBarAllowAnyLanguage() {
        val query = TextQuery(" 确认 | Confirm ")
        assertEquals(2, query.size)
        assertEquals("确认", query.find(listOf(item("确认")))?.text)
        assertEquals("Confirm", query.find(listOf(item("Confirm")))?.text)
        assertNull(query.find(listOf(item("取消"))))
    }

    @Test
    fun alternativeMustMakeUpHalfTheLine() {
        val query = TextQuery("Claim")
        assertEquals("Claim now", query.find(listOf(item("Claim now")))?.text) // 5 of 8 letters
        assertEquals("Claimxxxxx", query.find(listOf(item("Claimxxxxx")))?.text) // exactly half
        assertNull(query.find(listOf(item("Claim it all now")))) // 5 of 14
        assertNull(query.find(listOf(item("Please claim your reward")))) // a sentence that mentions it
    }

    @Test
    fun starPrefixAcceptsAnyLineThatContainsTheText() {
        val query = TextQuery("*Claim")
        assertEquals("Please claim your reward", query.find(listOf(item("Please claim your reward")))?.text)
    }

    @Test
    fun ranksExactCoverageAndTiesGoToTopThenLeft() {
        val sentence = item("Claim it all now", top = 0.1f)
        val button = item("Claim", top = 0.9f)
        assertSame(button, TextQuery("Claim").find(listOf(sentence, button)))
        val higher = item("Claim", top = 0.2f, left = 0.8f)
        val leftOf = item("Claim", top = 0.2f, left = 0.1f)
        assertSame(leftOf, TextQuery("Claim").find(listOf(higher, leftOf)))
    }

    @Test
    fun normalisesWidthCaseAndPunctuation() {
        assertEquals("ＣＯＮＦＩＲＭ", TextQuery("Confirm").find(listOf(item("ＣＯＮＦＩＲＭ")))?.text)
        assertEquals("CLAIM", TextQuery("claim").find(listOf(item("CLAIM")))?.text)
        assertEquals("C l a i m!", TextQuery("Claim").find(listOf(item("C l a i m!")))?.text)
        assertEquals("确认！", TextQuery("确认").find(listOf(item("确认！")))?.text)
        assertEquals("Crit. Rate", TextQuery("Crit Rate").find(listOf(item("Crit. Rate")))?.text)
        assertEquals("６０／２４０", TextQuery("60/240").find(listOf(item("６０／２４０")))?.text)
        assertEquals("+10%", TextQuery("+10%").find(listOf(item("+10%")))?.text)
        assertNull("% is kept, so 10% must not equal 10", TextQuery("10%").find(listOf(item("10"))))
    }

    @Test
    fun forgivesOneMisreadCharacterOnlyInLongPhrases() {
        assertEquals("Confrm", TextQuery("Confirm").find(listOf(item("Confrm")))?.text) // one letter missing
        assertEquals("Comfirm", TextQuery("Confirm").find(listOf(item("Comfirm")))?.text) // one letter wrong
        assertEquals("Conffirm", TextQuery("Confirm").find(listOf(item("Conffirm")))?.text) // one letter extra
        assertNull(TextQuery("Confirm").find(listOf(item("Cxnfxrm")))) // two wrong letters
        assertNull(TextQuery("Confirm").find(listOf(item("Confi")))) // two missing
    }

    @Test
    fun neverMatchesShortDifferentWords() {
        assertNull(TextQuery("确定").find(listOf(item("确走"))))
        assertNull(TextQuery("确定").find(listOf(item("确认"))))
        assertNull(TextQuery("Crit").find(listOf(item("Crix"))))
        assertNull(TextQuery("Claim").find(listOf(item("Clain"))))
    }

    @Test
    fun exactMatchBeatsMisreadMatch() {
        val misread = item("Comfirm", top = 0.1f)
        val exact = item("Confirm", top = 0.9f)
        assertSame(exact, TextQuery("Confirm").find(listOf(misread, exact)))
    }

    @Test
    fun findInRowPicksTheButtonOnTheRightRow() {
        val items = listOf(
            item("Mission 1", top = 0.1f), item("Claim", top = 0.1f, left = 0.8f),
            item("Mission 2", top = 0.3f), item("Claim", top = 0.3f, left = 0.8f),
            item("Mission 3", top = 0.5f), item("Claim", top = 0.5f, left = 0.8f),
        )
        val button = TextQuery("Claim")
        assertEquals(0.3f, button.findInRow(items, TextQuery("Mission 2"))!!.box.center.y, 0.011f)
        assertEquals(0.1f, button.findInRow(items, TextQuery("Mission 1"))!!.box.center.y, 0.011f)
    }

    @Test
    fun findInRowReturnsNullWhenRowIsOffScreenOrButtonIsNot() {
        val items = listOf(item("Mission 2", top = 0.3f), item("Claim", top = 0.6f))
        assertNull(TextQuery("Claim").findInRow(items, TextQuery("Mission 9")))
        assertNull(TextQuery("Claim").findInRow(items, TextQuery("Mission 2")))
    }

    @Test
    fun countDistinctCountsAlternativesNotLines() {
        val crit = TextQuery("暴击|暴击伤害")
        assertEquals(2, crit.countDistinct(listOf(item("暴击"), item("暴击伤害", top = 0.6f))))
        assertEquals(1, crit.countDistinct(listOf(item("暴击伤害"))))
        assertEquals(1, TextQuery("暴击").countDistinct(listOf(item("暴击伤害"))))
        assertEquals(0, TextQuery("暴击伤害").countDistinct(listOf(item("暴击"))))

        val rates = TextQuery("Crit. Rate|Crit. DMG")
        assertEquals(2, rates.countDistinct(listOf(item("Crit. Rate"), item("Crit. DMG", top = 0.6f))))
        assertEquals(1, rates.countDistinct(listOf(item("Crit. Rate"), item("Crit Rate", top = 0.6f))))
        assertEquals(1, rates.countDistinct(listOf(item("Crit. DMG"), item("Crit. DMG", top = 0.6f))))
    }

    @Test
    fun numberReadsTheFirstNumberBeforeTheMarker() {
        assertEquals(60, TextQuery.number(listOf(item("60/240")), "/240"))
        assertEquals(2295, TextQuery.number(listOf(item("2,295/3000")), "/3000"))
        assertEquals(60, TextQuery.number(listOf(item("60 / 240")), "/240"))
        assertEquals(60, TextQuery.number(listOf(item("６０/２４０")), "/240"))
    }

    @Test
    fun numberRejectsMissingMarkersAndDigits() {
        assertNull(TextQuery.number(listOf(item("60/240")), "/300"))
        assertNull(TextQuery.number(listOf(item("Stamina/240")), "/240"))
        assertNull(TextQuery.number(emptyList(), "/240"))
    }

    @Test
    fun numberUsesTheTopmostUsefulLine() {
        val items = listOf(item("Lv 5/240", top = 0.9f), item("60/240", top = 0.1f))
        assertEquals(60, TextQuery.number(items, "/240"))
        val noDigitsOnTop = listOf(item("Reward/240", top = 0.1f), item("30/240", top = 0.5f))
        assertEquals(30, TextQuery.number(noDigitsOnTop, "/240"))
    }

    @Test
    fun emptyQueriesAreRejected() {
        for (text in listOf("", "   ", "|", "*", " | ", "...", "*|*")) {
            try {
                TextQuery(text)
                org.junit.Assert.fail("'$text' should be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
    }
}
