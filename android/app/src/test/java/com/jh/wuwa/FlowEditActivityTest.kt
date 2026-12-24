package com.jh.wuwa

import android.os.Looper
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import com.jh.wuwa.core.Flow
import com.jh.wuwa.core.FlowStep
import com.jh.wuwa.core.NormalizedRect
import com.jh.wuwa.core.OnTimeout
import com.jh.wuwa.core.StepKind
import com.jh.wuwa.core.TemplateMatcher
import com.jh.wuwa.core.VisualTemplate
import com.jh.wuwa.runtime.publishGameFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED)
class FlowEditActivityTest : IsolatedAndroidTest() {
    private val flowId = "daily"

    private fun template(left: Float): VisualTemplate =
        TemplateMatcher.capture(sampleFrame(), NormalizedRect(left, 0.2f, left + 0.4f, 0.6f))

    private fun storeFlow(vararg steps: FlowStep) {
        FlowStore.save(application, Flow(flowId, "Daily claim", RoutineStore.DEFAULT_TARGET, steps.toList()))
    }

    private fun open(): ActivityController<FlowEditActivity> =
        Robolectric.buildActivity(FlowEditActivity::class.java, FlowEditActivity.intent(application, flowId)).setup()

    private fun editText(activity: FlowEditActivity, description: String): EditText =
        descendants(activity.window.decorView).filterIsInstance<EditText>().single { it.contentDescription == description }

    private fun type(activity: FlowEditActivity, description: String, text: String) {
        editText(activity, description).setText(text)
    }

    private fun button(activity: FlowEditActivity, text: String): Button =
        descendants(activity.window.decorView).filterIsInstance<Button>().first { it.text.toString() == text }

    private fun checkBox(activity: FlowEditActivity, text: String): CheckBox =
        descendants(activity.window.decorView).filterIsInstance<CheckBox>().single { it.text.toString() == text }

    private fun latestDialogMessage(): String =
        shadowOf(ShadowAlertDialog.getLatestAlertDialog()).message.toString()

    @Test
    fun editedFieldsRoundTripToTheStore() {
        storeFlow(
            FlowStep(StepKind.TAP_IMAGE, "Claim", image = template(0.25f), waitUntilGone = true),
            FlowStep(StepKind.PERFORM, "Attack", rotation = "attack*2", timeoutMs = 30_000),
        )
        val controller = open()
        val activity = controller.get()
        type(activity, "Flow name", "Morning run")
        type(activity, "Loops", "3")
        type(activity, "Time limit in minutes", "20")
        type(activity, "Step 1 label", "Claim daily")
        type(activity, "Step 1 seconds", "2.5")
        type(activity, "Step 1 match percentage", "90")
        checkBox(activity, "If not seen in time, continue with the next step").isChecked = true
        checkBox(activity, "Wait for it to disappear after the tap").isChecked = false
        type(activity, "Step 2 rotation", "attack*4, skill, wait 300")
        type(activity, "Step 2 seconds", "12")

        controller.pause()

        val stored = FlowStore.flow(application, flowId)!!
        assertEquals("Morning run", stored.name)
        assertEquals(3, stored.loops)
        assertEquals(20 * 60_000L, stored.maxDurationMs)
        val tap = stored.steps[0]
        assertEquals("Claim daily", tap.label)
        assertNotNull(tap.image)
        assertEquals(2_500L, tap.timeoutMs)
        assertEquals(0.90, tap.matchThreshold, 1e-9)
        assertEquals(OnTimeout.SKIP, tap.onTimeout)
        assertFalse(tap.waitUntilGone)
        assertEquals("attack*4, skill, wait 300", stored.steps[1].rotation)
        assertEquals(12_000L, stored.steps[1].timeoutMs)
    }

    @Test
    fun invalidNumbersAreReportedAndNeverStored() {
        storeFlow(FlowStep(StepKind.PAUSE, "Wait", timeoutMs = 1_000))
        val controller = open()
        val activity = controller.get()
        type(activity, "Loops", "0")
        type(activity, "Step 1 seconds", "soon")

        button(activity, "Save").performClick()
        val message = latestDialogMessage()
        assertTrue(message, message.contains("Loops: Enter a whole number from 1 to 500"))
        assertTrue(message, message.contains("Step 1 (Pause), seconds"))

        controller.pause()
        val stored = FlowStore.flow(application, flowId)!!
        assertEquals(1, stored.loops)
        assertEquals(1_000L, stored.steps[0].timeoutMs)
        assertEquals("0", editText(activity, "Loops").text.toString())
        assertEquals("soon", editText(activity, "Step 1 seconds").text.toString())
    }

    @Test
    fun invalidRotationIsShownAndSavedAsDraft() {
        storeFlow(FlowStep(StepKind.PERFORM, "Combo", rotation = "attack*2"))
        val activity = open().get()
        type(activity, "Step 1 rotation", "attack, bogus")

        assertTrue(activityTexts(activity).any { it.contains("Unknown control \"bogus\"") })
        button(activity, "Save").performClick()

        assertTrue(latestDialogMessage().contains("Step 1 (Combo): Unknown control \"bogus\""))
        assertEquals("attack, bogus", FlowStore.flow(application, flowId)!!.steps[0].rotation)
    }

    @Test
    fun addMoveAndRemoveKeepEachImageWithItsStep() {
        val first = template(0.25f)
        val third = template(0.1f)
        val draft = FlowDraft(
            flowId, "Daily claim", RoutineStore.DEFAULT_TARGET, "1", "10",
            mutableListOf(
                StepDraft.blank(StepKind.TAP_IMAGE).apply { label = "A"; image = first },
                StepDraft.blank(StepKind.PAUSE).apply { label = "B" },
                StepDraft.blank(StepKind.WAIT_IMAGE).apply { label = "C"; image = third },
            ),
        )

        draft.move(0, 1)
        assertEquals(listOf("B", "A", "C"), draft.steps.map { it.label })
        assertSame(first, draft.steps[1].image)

        draft.move(2, -1)
        assertEquals(listOf("B", "C", "A"), draft.steps.map { it.label })
        draft.move(0, -1)
        assertEquals(listOf("B", "C", "A"), draft.steps.map { it.label })

        draft.remove(0)
        assertEquals(listOf("C", "A"), draft.steps.map { it.label })
        assertSame(third, draft.steps[0].image)
        assertSame(first, draft.steps[1].image)

        draft.add(StepKind.PERFORM)
        val flow = draft.toFlow()
        assertEquals(listOf("C", "A", "Run controls once"), flow.steps.map { it.label })
        assertSame(third, flow.steps[0].image)
        assertSame(first, flow.steps[1].image)
        assertNull(flow.steps[2].image)
    }

    /** Follows the user's path: Select image, box in CalibrationActivity, back to the editor. */
    private fun teach(controller: ActivityController<FlowEditActivity>, step: Int) {
        val activity = controller.get()
        descendants(activity.window.decorView).filterIsInstance<Button>()
            .filter { it.text.toString() == "Select image" }.toList()[step].performClick()
        val intent = shadowOf(activity).nextStartedActivity
        assertEquals(CalibrationActivity::class.java.name, intent.component?.className)
        controller.pause()
        val calibration = Robolectric.buildActivity(CalibrationActivity::class.java, intent).setup()
        descendants(calibration.get().window.decorView).filterIsInstance<SelectionView>().single().selection =
            NormalizedRect(0.2f, 0.2f, 0.6f, 0.6f)
        descendants(calibration.get().window.decorView).filterIsInstance<Button>()
            .single { it.text.toString() == "Save calibration" }.performClick()
        assertTrue(calibration.get().isFinishing)
        calibration.pause().stop().destroy()
        controller.resume()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun imageStates(activity: FlowEditActivity) =
        activityTexts(activity).filter { it.startsWith("Image: ") }.map { it.removePrefix("Image: ") }

    @Test
    fun teachingAnImageShowsItAndIsKeptByLaterEdits() {
        storeFlow(FlowStep(StepKind.TAP_IMAGE, "Menu"), FlowStep(StepKind.TAP_IMAGE, "Claim"))
        val service = publishGameFrame()
        try {
            val controller = open()
            teach(controller, 0)
            assertEquals(listOf("set", "not set"), imageStates(controller.get()))
            type(controller.get(), "Step 1 label", "Main menu")
            controller.pause()
            val stored = FlowStore.flow(application, flowId)!!
            assertEquals("Main menu", stored.steps[0].label)
            assertNotNull(stored.steps[0].image)
            assertNull(stored.steps[1].image)
        } finally {
            service.destroy()
        }
    }

    @Test
    fun aWalkUntilImageIsSharedWithTheTapThatFollowsIt() {
        storeFlow(
            FlowStep(StepKind.REPEAT_UNTIL_IMAGE, "Walk to prompt", rotation = "move forward 500"),
            FlowStep(StepKind.TAP_IMAGE, "Prompt"),
            FlowStep(StepKind.TAP_IMAGE, "Claim"),
        )
        val service = publishGameFrame()
        try {
            val controller = open()
            teach(controller, 0)
            assertEquals(listOf("set", "set", "not set"), imageStates(controller.get()))
        } finally {
            service.destroy()
        }
    }

    @Test
    fun unsavedReorderingIsNotGivenImagesFromOldPositionsOnResume() {
        storeFlow(FlowStep(StepKind.TAP_IMAGE, "A", image = template(0.1f)), FlowStep(StepKind.TAP_IMAGE, "B"))
        val controller = open()
        type(controller.get(), "Loops", "0") // Invalid, so leaving the screen cannot save the new order.
        descendants(controller.get().window.decorView).filterIsInstance<Button>()
            .first { it.text.toString() == "Down" && it.isEnabled }.performClick()
        assertEquals(listOf("not set", "set"), imageStates(controller.get()))
        controller.pause()
        controller.resume()
        assertEquals("B", editText(controller.get(), "Step 1 label").text.toString())
        assertEquals(listOf("not set", "set"), imageStates(controller.get()))
    }

    @Test
    fun anOverlongRotationIsReportedInsteadOfCrashing() {
        storeFlow(FlowStep(StepKind.PERFORM, "Combo", rotation = "attack"))
        val activity = open().get()
        type(activity, "Step 1 rotation", "attack, ".repeat(400))
        button(activity, "Save").performClick()
        assertTrue(latestDialogMessage().contains("rotation: Use at most 2000 characters"))
        assertEquals("attack", FlowStore.flow(application, flowId)!!.steps[0].rotation)
    }

    @Test
    fun recreateKeepsUnsavedText() {
        storeFlow(FlowStep(StepKind.PAUSE, "Wait", timeoutMs = 1_000))
        val controller = open()
        val activity = controller.get()
        type(activity, "Flow name", "Unsaved name")
        type(activity, "Step 1 seconds", "soon")

        controller.recreate()

        val recreated = controller.get()
        assertEquals("Unsaved name", editText(recreated, "Flow name").text.toString())
        assertEquals("soon", editText(recreated, "Step 1 seconds").text.toString())
        assertEquals("Daily claim", FlowStore.flow(application, flowId)!!.name)
    }

    @Test
    fun selectImageWithoutTheGameScreenExplainsWhatToDo() {
        storeFlow(FlowStep(StepKind.TAP_IMAGE, "Menu"))
        val activity = open().get()

        button(activity, "Select image").performClick()

        assertTrue(latestDialogMessage().contains("game screen"))
        assertNull(CalibrationActivity.pendingFrame)
    }

    @Test
    fun missingFlowFinishesWithoutCrashing() {
        val controller = Robolectric.buildActivity(
            FlowEditActivity::class.java, FlowEditActivity.intent(application, "missing"),
        ).setup()
        assertTrue(controller.get().isFinishing)
    }
}
