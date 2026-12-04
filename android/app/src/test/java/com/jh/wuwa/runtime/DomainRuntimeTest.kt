package com.jh.wuwa.runtime

import com.jh.wuwa.IsolatedAndroidTest
import com.jh.wuwa.core.GrayFrame
import com.jh.wuwa.core.NormalizedPoint
import com.jh.wuwa.core.NormalizedRect
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DomainRuntimeTest : IsolatedAndroidTest() {
    @Test
    fun unresolvedClaimSurvivesSessionStopAndCannotBeReservedTwice() {
        val target = "com.example.domain"
        val other = "com.example.other"
        try {
            assertTrue(DomainClaimJournal.reserve(application, target, 40))
            SessionController.stopRoutine("Interrupted after claim")
            assertTrue(SessionController.hasPendingDomainClaim(application, target))
            assertFalse(SessionController.hasPendingDomainClaim(application, other))
            assertFalse(DomainClaimJournal.reserve(application, target, 40))
            assertTrue(SessionController.confirmDomainClaimReconciled(application, target))
            assertFalse(DomainClaimJournal.pending(application, target))
            assertTrue(DomainClaimJournal.reserve(application, target, 40))
        } finally {
            DomainClaimJournal.clear(application, target)
        }
    }

    @Test
    fun asyncRecognitionCannotTapAfterCalibratedTextOrTouchTargetChanges() {
        val pixels = ByteArray(160 * 100) { 20 }
        val initial = GrayFrame(160, 100, pixels, 1000L)
        val anchor = NormalizedRect(0.3f, 0.1f, 0.55f, 0.25f)
        val point = NormalizedPoint(0.8f, 0.8f)
        val identical = GrayFrame(160, 100, pixels.clone(), 1050L)
        assertTrue(domainSceneStable(initial, identical, listOf(anchor), point))
        fun repaint(rect: NormalizedRect): GrayFrame {
            val next = pixels.clone()
            for (y in (rect.top * 100).toInt() until (rect.bottom * 100).toInt()) {
                for (x in (rect.left * 160).toInt() until (rect.right * 160).toInt()) {
                    next[y * 160 + x] = 210.toByte()
                }
            }
            return GrayFrame(160, 100, next, 1050L)
        }
        assertFalse(domainSceneStable(initial, repaint(anchor), listOf(anchor), point))
        assertFalse(domainSceneStable(initial, repaint(NormalizedRect(.76f, .76f, .84f, .84f)), listOf(anchor), point))
    }
}
