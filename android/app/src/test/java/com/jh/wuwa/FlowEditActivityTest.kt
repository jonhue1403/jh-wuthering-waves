package com.jh.wuwa

import android.app.AlertDialog
import android.os.Looper
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import com.jh.wuwa.core.CharacterRotation
import com.jh.wuwa.core.CharacterRotations
import com.jh.wuwa.core.Flow
import com.jh.wuwa.core.FlowStep
import com.jh.wuwa.core.NormalizedRect
import com.jh.wuwa.core.OnTimeout
import com.jh.wuwa.core.StepKind
import com.jh.wuwa.core.TemplateMatcher
import com.jh.wuwa.core.VisualTemplate
import com.jh.wuwa.runtime.publishGameFrame
import org.junit.After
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

    private val customArea = NormalizedRect(0.1f, 0.2f, 0.6f, 0.9f)

    private val fabricatedTeam = listOf(
        CharacterRotation("Alpha", "attack*2, skill"),
        CharacterRotation("Beta", "attack*3, skill?"),
        CharacterRotation("Gamma", "attack*4"),
    )

    @After
    fun restoreTeamCharacters() {
        FlowEditActivity.teamCharacters = { CharacterRotations.all }
    }

    private fun checkBoxes(activity: FlowEditActivity, text: String): List<CheckBox> =
        descendants(activity.window.decorView).filterIsInstance<CheckBox>()
            .filter { it.text.toString() == text }.toList()

    private fun dialogItems(): List<String> =
        shadowOf(ShadowAlertDialog.getLatestAlertDialog()).items.map { it.toString() }

    private fun clickDialogItem(text: String) {
        val index = dialogItems().indexOf(text)
        assertTrue("No dialog item \"$text\" in ${dialogItems()}", index >= 0)
        shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(index)
    }

    /** A step of [kind] with every field it can use set. Fields it cannot use stay at their defaults. */
    private fun fullStep(kind: StepKind, image: VisualTemplate?) = FlowStep(
        kind = kind,
        label = kind.title,
        image = if (kind.needsImage) image else null,
        rotation = if (kind.needsRotation) "attack*2, skill?, look right 20" else "",
        timeoutMs = if (kind == StepKind.RUN_FLOW) 30_000L else 4_000L,
        onTimeout = if (kind.canFail) OnTimeout.SKIP else OnTimeout.STOP,
        matchThreshold = if (kind.needsImage) 0.9 else 0.95,
        waitUntilGone = kind != StepKind.TAP_IMAGE && kind != StepKind.TAP_TEXT,
        text = when {
            kind == StepKind.CHECK_NUMBER -> "/240"
            kind.needsText -> "Claim|领取"
            else -> ""
        },
        rowText = if (kind == StepKind.TAP_TEXT) "Daily" else "",
        area = if (kind.reads) customArea else null,
        number = if (kind.needsNumber) 75 else 1,
        skipSteps = if (kind.canFail) 2 else 0,
        flowId = if (kind == StepKind.RUN_FLOW) "other" else "",
    )

    @Test
    fun everyNewFieldSurvivesEditAndSaveForEveryKind() {
        val steps = StepKind.entries.map { fullStep(it, template(0.25f)) }
        FlowStore.save(application, Flow(flowId, "Daily claim", RoutineStore.DEFAULT_TARGET, steps))
        FlowStore.save(application, Flow("other", "Other", RoutineStore.DEFAULT_TARGET,
            listOf(FlowStep(StepKind.PAUSE, "Wait", timeoutMs = 1_000))))
        val controller = open()
        type(controller.get(), "Flow name", "Edited")
        controller.pause()

        val stored = FlowStore.flow(application, flowId)!!
        assertEquals("Edited", stored.name)
        assertEquals(steps.size, stored.steps.size)
        stored.steps.zip(steps).forEach { (actual, expected) ->
            val where = expected.kind.name
            assertEquals(where, expected.image != null, actual.image != null)
            assertEquals(where, expected.copy(image = null), actual.copy(image = null))
        }
    }

    @Test
    fun onlyTheFieldsThatApplyToAKindAreShown() {
        FlowStore.save(application, Flow(flowId, "Daily claim", RoutineStore.DEFAULT_TARGET, listOf(
            FlowStep(StepKind.PAUSE, "Wait"),
            FlowStep(StepKind.WAIT_TEXT, "Find", text = "Claim"),
            FlowStep(StepKind.RUN_FLOW, "Chain"),
            FlowStep(StepKind.TAP_TEXT, "Tap", text = "Claim", rowText = "Daily"),
            FlowStep(StepKind.CHECK_NUMBER, "Count", text = "/240", number = 40),
            FlowStep(StepKind.TAP_IMAGE, "Image", image = template(0.25f)),
        )))
        val activity = open().get()
        val decor = activity.window.decorView

        val fields = descendants(decor).filterIsInstance<EditText>().map { it.contentDescription.toString() }.toList()
        assertEquals(listOf(
            "Flow name", "Loops", "Time limit in minutes",
            "Step 1 label", "Step 1 seconds",
            "Step 2 label", "Step 2 seconds", "Step 2 text",
            "Step 3 label",
            "Step 4 label", "Step 4 same row", "Step 4 seconds", "Step 4 text",
            "Step 5 label", "Step 5 minimum", "Step 5 seconds", "Step 5 text",
            "Step 6 label", "Step 6 match percentage", "Step 6 seconds",
        ).sorted(), fields.sorted())

        val buttons = descendants(decor).filterIsInstance<Button>().map { it.text.toString() }.toList()
        assertEquals(3, buttons.count { it == "Where to look" })
        assertEquals(1, buttons.count { it == "Choose flow" })
        assertEquals(1, buttons.count { it == "Select image" })
        assertFalse(buttons.contains("Build from team"))

        val boxes = descendants(decor).filterIsInstance<CheckBox>().map { it.text.toString() }.toList()
        assertEquals(4, boxes.count { it == "If not seen in time, continue with the next step" })
        assertEquals(1, boxes.count { it == "If that flow stops early, continue with the next step" })
        assertEquals(2, boxes.count { it == "Wait for it to disappear after the tap" })
    }

    @Test
    fun fieldsTheKindDoesNotUseAreClearedOnSave() {
        FlowStore.save(application, Flow(flowId, "Daily claim", RoutineStore.DEFAULT_TARGET, listOf(
            FlowStep(StepKind.PAUSE, "Wait", timeoutMs = 1_000, onTimeout = OnTimeout.SKIP, text = "Claim",
                rowText = "Daily", area = customArea, number = 5, skipSteps = 2, flowId = "other"),
            FlowStep(StepKind.TAP_IMAGE, "Menu", image = template(0.25f), text = "Claim", area = customArea,
                number = 5, skipSteps = 2, flowId = "other"),
        )))
        val controller = open()
        controller.pause()

        val stored = FlowStore.flow(application, flowId)!!
        assertEquals(FlowStep(StepKind.PAUSE, "Wait", timeoutMs = 1_000), stored.steps[0])
        val menu = stored.steps[1]
        assertEquals("", menu.text)
        assertNull(menu.area)
        assertEquals(1, menu.number)
        assertEquals(2, menu.skipSteps)
        assertEquals("", menu.flowId)
    }

    @Test
    fun invalidMinimumAndSkipCountAreReportedAndNotStored() {
        FlowStore.save(application, Flow(flowId, "Daily claim", RoutineStore.DEFAULT_TARGET, listOf(
            FlowStep(StepKind.CHECK_NUMBER, "Count", text = "/240", number = 40),
            FlowStep(StepKind.WAIT_TEXT, "Find", text = "Claim"),
        )))
        val controller = open()
        val activity = controller.get()
        type(activity, "Step 1 minimum", "lots")
        type(activity, "Step 2 text", "")
        button(activity, "Save").performClick()
        val message = latestDialogMessage()
        assertTrue(message, message.contains("Step 1 (Check a number), minimum: Enter a whole number from 0 to 1000000"))
        assertTrue(activityTexts(activity).any { it.contains("Write the text to look for") })
        controller.pause()
        assertEquals(40, FlowStore.flow(application, flowId)!!.steps[0].number)
        assertEquals("Claim", FlowStore.flow(application, flowId)!!.steps[1].text)

        controller.resume()
        checkBoxes(activity, "If not seen in time, continue with the next step")[1].isChecked = true
        type(activity, "Step 2 text", "Claim")
        type(activity, "Step 2 steps to skip", "41")
        button(activity, "Save").performClick()
        assertTrue(latestDialogMessage().contains("Step 2 (Wait for text), steps to skip: Enter a whole number from 0 to 40"))

        // Hiding the skip field stops it from blocking, and the hidden value is not stored.
        checkBoxes(activity, "If not seen in time, continue with the next step")[1].isChecked = false
        assertTrue(descendants(activity.window.decorView).filterIsInstance<EditText>()
            .none { it.contentDescription == "Step 2 steps to skip" })
        type(activity, "Step 1 minimum", "5")
        controller.pause()
        val fixed = FlowStore.flow(application, flowId)!!
        assertEquals(5, fixed.steps[0].number)
        assertEquals(OnTimeout.STOP, fixed.steps[1].onTimeout)
        assertEquals(0, fixed.steps[1].skipSteps)
    }

    @Test
    fun areaChoiceReplacesTheAreaAndACustomAreaIsKept() {
        storeFlow(FlowStep(StepKind.TAP_TEXT, "Tap", text = "Claim", area = customArea))
        val controller = open()
        val activity = controller.get()
        assertTrue(activityTexts(activity).contains("Looking at: Custom area"))
        type(activity, "Step 1 label", "Tap claim")
        controller.pause()
        assertEquals(customArea, FlowStore.flow(application, flowId)!!.steps[0].area)

        controller.resume()
        button(activity, "Where to look").performClick()
        assertEquals(
            listOf("Whole screen", "Top half", "Bottom half", "Left half", "Right half",
                "Top left", "Top right", "Bottom left", "Bottom right", "Centre"),
            dialogItems(),
        )
        clickDialogItem("Top half")
        assertTrue(activityTexts(activity).contains("Looking at: Top half"))
        controller.pause()
        assertEquals(NormalizedRect(0f, 0f, 1f, 0.5f), FlowStore.flow(application, flowId)!!.steps[0].area)

        controller.resume()
        button(activity, "Where to look").performClick()
        clickDialogItem("Whole screen")
        controller.pause()
        assertNull(FlowStore.flow(application, flowId)!!.steps[0].area)
    }

    @Test
    fun runFlowOffersOnlyOtherFlowsForTheSameGame() {
        FlowStore.save(application, Flow("other", "Warm up", RoutineStore.DEFAULT_TARGET,
            listOf(FlowStep(StepKind.PAUSE, "Wait", timeoutMs = 1_000))))
        FlowStore.save(application, Flow("foreign", "Elsewhere", "com.example.other",
            listOf(FlowStep(StepKind.PAUSE, "Wait", timeoutMs = 1_000))))
        storeFlow(FlowStep(StepKind.RUN_FLOW, "Chain"))
        val controller = open()
        val activity = controller.get()

        button(activity, "Choose flow").performClick()
        assertEquals(listOf("Warm up"), dialogItems())
        clickDialogItem("Warm up")
        assertNotNull(button(activity, "Warm up"))
        controller.pause()
        assertEquals("other", FlowStore.flow(application, flowId)!!.steps[0].flowId)
    }

    @Test
    fun unfinishedTextIsSavedAsADraftAndReported() {
        storeFlow(FlowStep(StepKind.TAP_TEXT, "Account", text = "Claim"))
        val controller = open()
        type(controller.get(), "Step 1 text", "")
        button(controller.get(), "Save").performClick()
        assertTrue(latestDialogMessage().contains("Step 1 (Account): Write the text to look for"))
        assertEquals("", FlowStore.flow(application, flowId)!!.steps[0].text)
    }

    @Test
    fun buildFromTeamPicksUpToThreeCharactersInOrder() {
        FlowEditActivity.teamCharacters = { fabricatedTeam }
        storeFlow(FlowStep(StepKind.PERFORM, "Combo"))
        val controller = open()
        val activity = controller.get()

        button(activity, "Build from team").performClick()
        assertEquals(listOf("Alpha", "Beta", "Gamma"), dialogItems())
        clickDialogItem("Gamma")
        assertEquals(listOf("Alpha", "Beta"), dialogItems())
        clickDialogItem("Alpha")
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        val expected = CharacterRotations.team(listOf(fabricatedTeam[2], fabricatedTeam[0]))
        assertEquals(expected, editText(activity, "Step 1 rotation").text.toString())
        controller.pause()
        assertEquals(expected, FlowStore.flow(application, flowId)!!.steps[0].rotation)
    }

    @Test
    fun buildFromTeamAsksBeforeReplacingARotation() {
        FlowEditActivity.teamCharacters = { fabricatedTeam }
        storeFlow(FlowStep(StepKind.PERFORM, "Combo", rotation = "attack"))
        val activity = open().get()

        button(activity, "Build from team").performClick()
        assertTrue(latestDialogMessage().contains("already has text"))
        assertEquals("attack", editText(activity, "Step 1 rotation").text.toString())
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        clickDialogItem("Alpha")
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(CharacterRotations.team(listOf(fabricatedTeam[0])), editText(activity, "Step 1 rotation").text.toString())
    }

    @Test
    fun buildFromTeamWithNoCharactersSaysSo() {
        FlowEditActivity.teamCharacters = { emptyList() }
        storeFlow(FlowStep(StepKind.PERFORM, "Combo"))

        button(open().get(), "Build from team").performClick()

        assertTrue(latestDialogMessage().contains("no character rotations"))
    }

    @Test
    fun recreateKeepsTheNewFieldsUnsaved() {
        storeFlow(
            FlowStep(StepKind.TAP_TEXT, "Tap", text = "Claim"),
            FlowStep(StepKind.CHECK_NUMBER, "Count", text = "/240", number = 40),
        )
        val controller = open()
        val activity = controller.get()
        type(activity, "Step 1 text", "Reward|奖励")
        type(activity, "Step 1 same row", "Daily")
        button(activity, "Where to look").performClick()
        clickDialogItem("Top half")
        type(activity, "Step 2 minimum", "75")

        controller.recreate()

        val recreated = controller.get()
        assertEquals("Reward|奖励", editText(recreated, "Step 1 text").text.toString())
        assertEquals("Daily", editText(recreated, "Step 1 same row").text.toString())
        assertEquals("75", editText(recreated, "Step 2 minimum").text.toString())
        assertTrue(activityTexts(recreated).contains("Looking at: Top half"))
        controller.pause()
        val stored = FlowStore.flow(application, flowId)!!
        assertEquals("Reward|奖励", stored.steps[0].text)
        assertEquals("Daily", stored.steps[0].rowText)
        assertEquals(NormalizedRect(0f, 0f, 1f, 0.5f), stored.steps[0].area)
        assertEquals(75, stored.steps[1].number)
    }

    @Test
    fun missingFlowFinishesWithoutCrashing() {
        val controller = Robolectric.buildActivity(
            FlowEditActivity::class.java, FlowEditActivity.intent(application, "missing"),
        ).setup()
        assertTrue(controller.get().isFinishing)
    }
}
