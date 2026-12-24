package com.jh.wuwa

import android.app.Activity
import android.app.AlertDialog
import android.content.res.Configuration
import android.os.Looper
import android.widget.Button
import com.jh.wuwa.core.Flow
import com.jh.wuwa.core.FlowStep
import com.jh.wuwa.core.StepKind
import com.jh.wuwa.runtime.SessionController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowAlertDialog
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED)
class FlowsActivityTest : IsolatedAndroidTest() {
    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portraitShowsEverySectionAndStaysScrollable() {
        val controller = Robolectric.buildActivity(FlowsActivity::class.java).setup()
        try {
            val activity = controller.get()
            assertEquals(Configuration.ORIENTATION_PORTRAIT, activity.resources.configuration.orientation)
            val texts = activityTexts(activity)
            listOf("Automations", "SESSION", "Game controls", "Your flows", "Starters", "Backup").forEach {
                assertTrue("Missing section $it", texts.contains(it))
            }
            assertTrue(texts.contains("Export flows"))
            assertTrue(texts.contains("Import flows"))
            assertTrue(texts.contains("0 of ${com.jh.wuwa.core.GameControl.entries.size} controls placed"))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun landscapeShowsTheSameSections() {
        val controller = Robolectric.buildActivity(FlowsActivity::class.java).setup()
        try {
            val activity = controller.get()
            assertEquals(Configuration.ORIENTATION_LANDSCAPE, activity.resources.configuration.orientation)
            assertTrue(activityTexts(activity).contains("Your flows"))
            assertTrue(findButtons(activity).any { it.text == "New empty flow" })
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun newEmptyFlowIsStoredAndListed() {
        val controller = Robolectric.buildActivity(FlowsActivity::class.java).setup()
        try {
            val activity = controller.get()
            assertTrue(activityTexts(activity).contains("No flows yet. Add a starter below or make a new empty flow."))
            button(activity, "New empty flow").performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val stored = FlowStore.flows(application)
            assertEquals(1, stored.size)
            assertEquals("New flow", stored.single().name)
            assertTrue(stored.single().steps.isEmpty())
            assertTrue(activityTexts(activity).contains("New flow"))
            assertTrue(activityTexts(activity).any { it.contains("• Add at least one step") })
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun addingAStarterStoresItWithEverythingStillToSetUp() {
        val controller = Robolectric.buildActivity(FlowsActivity::class.java).setup()
        try {
            val activity = controller.get()
            val preset = com.jh.wuwa.core.FlowPresets.all.first()
            assertTrue(activityTexts(activity).contains(preset.title))
            button(activity, "Add").performClick()
            val stored = FlowStore.flows(application).single()
            assertEquals(preset.steps, stored.steps)
            assertEquals(RoutineStore.DEFAULT_TARGET, stored.targetPackage)
            assertTrue(activityTexts(activity).any { it.startsWith("Still missing") })
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun missingItemsAreListedFirstThreeWithACount() {
        FlowStore.save(application, incompleteFlow("flow-missing", steps = 4))
        val controller = Robolectric.buildActivity(FlowsActivity::class.java).setup()
        try {
            val texts = activityTexts(controller.get())
            assertTrue(texts.any { it.contains("Step 1 (Tap 1): choose its image") })
            assertTrue(texts.any { it.contains("Step 3 (Tap 3): choose its image") })
            assertFalse(texts.any { it.contains("Step 4 (Tap 4): choose its image") })
            assertTrue(texts.any { it.endsWith("and 1 more") })
            assertTrue(texts.any { it.contains("4 steps  ·  3 loops") })
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun runOnAnIncompleteFlowShowsWhatIsMissingAndStartsNothing() {
        FlowStore.save(application, incompleteFlow("flow-run", steps = 1))
        val controller = Robolectric.buildActivity(FlowsActivity::class.java).setup()
        try {
            button(controller.get(), "Run").performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(SessionController.snapshot.routineRunning)
            assertFalse(SessionController.snapshot.status.contains("Waiting for"))
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            assertNotNull(dialog)
            assertEquals("One more step", shadowOf(dialog).title.toString())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun deleteRemovesTheFlowOnlyAfterConfirmation() {
        FlowStore.save(application, incompleteFlow("flow-delete", steps = 1))
        val controller = Robolectric.buildActivity(FlowsActivity::class.java).setup()
        try {
            button(controller.get(), "Delete").performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, FlowStore.flows(application).size)
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(FlowStore.flows(application).isEmpty())
            assertTrue(activityTexts(controller.get()).contains("No flows yet. Add a starter below or make a new empty flow."))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun listenerIsRemovedOnPause() {
        val controller = Robolectric.buildActivity(FlowsActivity::class.java).setup()
        var paused = false
        try {
            val activity = controller.get()
            SessionController.stopRoutine("Visible session update")
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(activityTexts(activity).contains("Visible session update"))
            controller.pause()
            paused = true
            SessionController.stopRoutine("Paused activities must not refresh")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
            assertFalse(activityTexts(activity).contains("Paused activities must not refresh"))
        } finally {
            if (!paused) controller.pause()
            controller.stop().destroy()
        }
    }

    private fun incompleteFlow(id: String, steps: Int) = Flow(
        id = id,
        name = "Morning run",
        targetPackage = RoutineStore.DEFAULT_TARGET,
        steps = List(steps) { FlowStep(StepKind.TAP_IMAGE, "Tap ${it + 1}") },
        loops = 3,
    )

    private fun findButtons(activity: Activity): List<Button> =
        descendants(activity.window.decorView).filterIsInstance<Button>().toList()

    private fun button(activity: Activity, text: String): Button =
        findButtons(activity).first { it.text == text }
}
