package com.jh.wuwa

import android.content.Intent
import android.widget.Button
import android.widget.EditText
import com.jh.wuwa.core.NormalizedRect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DomainCalibrationTest : IsolatedAndroidTest() {
    @After fun cleanup() {
        DomainCalibrationActivity.pendingFrame = null
        application.getSharedPreferences("domain-ocr-v1", 0).edit().clear().commit()
    }

    @Test fun combatSavesSeparateOcrAndAttackRegionsForOnlyTheCalibratedGame() {
        val target = RoutineStore.DEFAULT_TARGET
        val frame = sampleCapture(target)
        DomainCalibrationActivity.pendingFrame = frame
        val intent = Intent(application, DomainCalibrationActivity::class.java)
            .putExtra("stage", "COMBAT").putExtra("target", target)
        val controller = Robolectric.buildActivity(DomainCalibrationActivity::class.java, intent).setup()
        try {
            val views = descendants(controller.get().window.decorView).toList()
            val selection = views.filterIsInstance<SelectionView>().single()
            val buttons = views.filterIsInstance<Button>().associateBy { it.text.toString() }
            val textRegion = NormalizedRect(.12f, .10f, .32f, .25f)
            val attackRegion = NormalizedRect(.80f, .70f, .95f, .88f)
            views.filterIsInstance<EditText>().single().setText("Defeat the enemies")
            selection.selection = textRegion
            buttons.getValue("Use text area").performClick()
            buttons.getValue("Save stage").performClick()
            val store = DomainProfileStore(application, target)
            assertNull(store.read(DomainStage.COMBAT))
            selection.selection = attackRegion
            buttons.getValue("Save stage").performClick()
            val saved = store.read(DomainStage.COMBAT)
            assertNotNull(saved)
            assertEquals(textRegion, saved!!.cue.region)
            assertEquals(attackRegion.center, saved.cue.tap)
            assertEquals(frame.displayWidth, saved.screenWidth)
            assertEquals(frame.rotation, saved.rotation)
            assertNull(DomainProfileStore(application, "another.game").read(DomainStage.COMBAT))
        } finally { controller.pause().stop().destroy() }
    }
}
