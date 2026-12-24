package com.jh.wuwa

import com.jh.wuwa.core.ControlLayout
import com.jh.wuwa.core.Flow
import com.jh.wuwa.core.FlowProgram
import com.jh.wuwa.core.FlowStep
import com.jh.wuwa.core.GameControl
import com.jh.wuwa.core.NormalizedPoint
import com.jh.wuwa.core.NormalizedRect
import com.jh.wuwa.core.OnTimeout
import com.jh.wuwa.core.StepKind
import com.jh.wuwa.core.TemplateMatcher
import com.jh.wuwa.core.VisualTemplate
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED)
class FlowStoreTest : IsolatedAndroidTest() {
    private val prefs get() = application.getSharedPreferences("mobile-prototype", 0)

    private fun image(): VisualTemplate =
        TemplateMatcher.capture(sampleFrame(), NormalizedRect(0.25f, 0.25f, 0.75f, 0.75f))

    private fun flow(id: String, name: String = "Flow $id", steps: List<FlowStep> = listOf(waitStep())) =
        Flow(id, name, "com.example.game", steps, loops = 3, maxDurationMs = 60_000)

    private fun waitStep(label: String = "Wait for menu") = FlowStep(
        kind = StepKind.WAIT_IMAGE,
        label = label,
        image = image(),
        timeoutMs = 4_000,
        onTimeout = OnTimeout.SKIP,
        matchThreshold = 0.9,
        waitUntilGone = false,
    )

    private fun pauseStep() = FlowStep(kind = StepKind.PAUSE, label = "Pause", timeoutMs = 750)

    private fun rejectsImport(text: String) {
        val before = FlowStore.exportJson(application)
        try {
            FlowStore.importJson(application, text)
            fail("Malformed backup must be rejected")
        } catch (_: IllegalArgumentException) {
        } catch (_: JSONException) {
        }
        assertEquals("A rejected import changed stored data", before, FlowStore.exportJson(application))
    }

    private fun validBackup(): JSONObject = JSONObject(FlowStore.exportJson(application).also { check(it.isNotEmpty()) })

    @Test
    fun saveLoadReplaceAndDeletePreserveOrderAndEveryField() {
        val withImage = flow(
            "one", "领取 · Daily 🎁",
            listOf(
                waitStep("菜单 按钮 ✓"),
                FlowStep(
                    kind = StepKind.REPEAT_UNTIL_IMAGE,
                    label = "Repeat attack",
                    image = image(),
                    rotation = "attack*4, skill, wait 300",
                    timeoutMs = 9_000,
                    onTimeout = OnTimeout.STOP,
                    matchThreshold = 0.97,
                    waitUntilGone = true,
                ),
                pauseStep(),
            ),
        )
        val withoutImage = flow("two", "Only controls", listOf(
            FlowStep(kind = StepKind.PERFORM, label = "Run controls", rotation = "dodge, jump", timeoutMs = 250),
        ))
        FlowStore.save(application, withImage)
        FlowStore.save(application, withoutImage)
        FlowStore.save(application, flow("three"))
        assertEquals(listOf("one", "two", "three"), FlowStore.flows(application).map { it.id })

        val loaded = FlowStore.flow(application, "one")
        assertNotNull(loaded)
        assertEquals(withImage.name, loaded!!.name)
        assertEquals(withImage.targetPackage, loaded.targetPackage)
        assertEquals(withImage.loops, loaded.loops)
        assertEquals(withImage.maxDurationMs, loaded.maxDurationMs)
        assertEquals(3, loaded.steps.size)
        for ((expected, actual) in withImage.steps.zip(loaded.steps)) assertSameStep(expected, actual)

        val replacement = flow("two", "Replaced", listOf(pauseStep()))
        FlowStore.save(application, replacement)
        assertEquals(listOf("one", "two", "three"), FlowStore.flows(application).map { it.id })
        assertEquals("Replaced", FlowStore.flow(application, "two")?.name)

        FlowStore.delete(application, "one")
        assertEquals(listOf("two", "three"), FlowStore.flows(application).map { it.id })
        assertNull(FlowStore.flow(application, "one"))
    }

    @Test
    fun unicodeStepAndFlowNamesSurviveStorage() {
        val name = "日本語 · Ünïcödé · emoji 🎮"
        FlowStore.save(application, flow("u-1", name, listOf(waitStep("ខ្មែរ 한국어 ✓"))))
        val loaded = FlowStore.flow(application, "u-1")!!
        assertEquals(name, loaded.name)
        assertEquals("ខ្មែរ 한국어 ✓", loaded.steps.single().label)
    }

    @Test
    fun controlLayoutRoundTripsAndRejectsNothingItWroteItself() {
        assertNull(FlowStore.layout(application))
        val layout = ControlLayout(
            1920, 1080,
            mapOf(
                GameControl.STICK_CENTER to NormalizedPoint(0.11f, 0.83f),
                GameControl.STICK_EDGE to NormalizedPoint(0.14f, 0.71f),
                GameControl.ATTACK to NormalizedPoint(0.91f, 0.62f),
                GameControl.LOCK_ON to NormalizedPoint(0.5f, 0.5f),
            ),
        )
        FlowStore.saveLayout(application, layout)
        assertEquals(layout, FlowStore.layout(application))
    }

    @Test
    fun exportClearImportRestoresFlowsAndControls() {
        FlowStore.save(application, flow("a", "Alpha 阿尔法", listOf(waitStep(), pauseStep())))
        FlowStore.save(application, flow("b", "Beta", listOf(
            FlowStep(kind = StepKind.PERFORM, label = "Controls", rotation = "attack*2", timeoutMs = 300),
        )))
        val layout = ControlLayout(1080, 2400, mapOf(GameControl.SKILL to NormalizedPoint(0.8f, 0.7f)))
        FlowStore.saveLayout(application, layout)
        val backup = FlowStore.exportJson(application)
        val before = FlowStore.flows(application)

        prefs.edit().clear().commit()
        assertTrue(FlowStore.flows(application).isEmpty())
        assertNull(FlowStore.layout(application))

        assertEquals(2, FlowStore.importJson(application, backup))
        val restored = FlowStore.flows(application)
        assertEquals(before.map { it.id }, restored.map { it.id })
        for ((expected, actual) in before.zip(restored)) {
            assertEquals(expected.name, actual.name)
            assertEquals(expected.targetPackage, actual.targetPackage)
            assertEquals(expected.loops, actual.loops)
            assertEquals(expected.maxDurationMs, actual.maxDurationMs)
            assertEquals(expected.steps.size, actual.steps.size)
            for ((e, a) in expected.steps.zip(actual.steps)) assertSameStep(e, a)
        }
        assertEquals(layout, FlowStore.layout(application))
    }

    @Test
    fun importMergesByIdAndKeepsFlowsThatAreNotInTheBackup() {
        FlowStore.save(application, flow("keep-1", "Keep one"))
        FlowStore.save(application, flow("shared", "Old shared"))
        FlowStore.save(application, flow("keep-2", "Keep two"))
        val source = FlowStore.exportJson(application)
        FlowStore.delete(application, "keep-1")
        FlowStore.save(application, flow("shared", "Local shared"))
        FlowStore.save(application, flow("other", "Other"))
        FlowStore.importJson(application, source)
        val ids = FlowStore.flows(application).map { it.id }.toSet()
        assertEquals(setOf("keep-1", "shared", "keep-2", "other"), ids)
        assertEquals("Old shared", FlowStore.flow(application, "shared")?.name)
    }

    @Test
    fun malformedImportsAreRejectedAndLeaveStoredDataUnchanged() {
        FlowStore.save(application, flow("local", "Local", listOf(waitStep())))
        FlowStore.saveLayout(application, ControlLayout(1080, 2400, mapOf(GameControl.ATTACK to NormalizedPoint(0.5f, 0.5f))))
        val good = validBackup()

        rejectsImport("not json at all")
        rejectsImport("[]")
        rejectsImport(good.toString().replace("jh-wuwa-flows", "some-other-app"))
        rejectsImport(JSONObject(good.toString()).put("schema", 2).toString())
        rejectsImport(JSONObject(good.toString()).put("schema", 1.5).toString())
        rejectsImport(JSONObject(good.toString()).apply { remove("flows") }.toString())

        val unknownStep = JSONObject(good.toString())
        unknownStep.getJSONArray("flows").getJSONObject(0).getJSONArray("steps")
            .getJSONObject(0).put("kind", "TELEPORT")
        rejectsImport(unknownStep.toString())

        val unknownControl = JSONObject(good.toString())
        unknownControl.getJSONObject("controls").getJSONObject("points")
            .put("warp", JSONObject().put("x", 0.5).put("y", 0.5))
        rejectsImport(unknownControl.toString())

        val truncated = JSONObject(good.toString())
        truncated.getJSONArray("flows").getJSONObject(0).getJSONArray("steps")
            .getJSONObject(0).getJSONObject("image").put("samples", "AAAA")
        rejectsImport(truncated.toString())

        val duplicate = JSONObject(good.toString())
        val flows = duplicate.getJSONArray("flows")
        flows.put(JSONObject(flows.getJSONObject(0).toString()).put("name", "copy"))
        rejectsImport(duplicate.toString())

        val tooMany = JSONArray()
        repeat(51) { tooMany.put(JSONObject(flows.getJSONObject(0).toString()).put("id", "f$it")) }
        rejectsImport(JSONObject(good.toString()).put("flows", tooMany).toString())

        rejectsImport(" ".repeat(4_000_001) + good.toString())
        rejectsImport(JSONObject(good.toString()).put("pad", "x".repeat(4_000_000)).toString())
    }

    @Test
    fun importThatWouldExceedFiftyFlowsIsRejectedWithoutPartialMerge() {
        for (index in 0 until 50) FlowStore.save(application, flow("local-$index"))
        val backup = JSONObject()
            .put("schema", 1)
            .put("kind", "jh-wuwa-flows")
            .put("flows", JSONArray().put(JSONObject(JSONObject(FlowStore.exportJson(application))
                .getJSONArray("flows").getJSONObject(0).toString()).put("id", "brand-new")))
            .put("controls", JSONObject(
                """{"frameWidth":1080,"frameHeight":2400,"points":{"attack":{"x":0.2,"y":0.3}}}""",
            ))
        val layoutBefore = FlowStore.layout(application)
        rejectsImport(backup.toString())
        assertEquals(50, FlowStore.flows(application).size)
        assertNull(FlowStore.flow(application, "brand-new"))
        assertEquals(layoutBefore, FlowStore.layout(application))
    }

    @Test
    fun corruptStoredFlowsOrLayoutLoadAsEmpty() {
        prefs.edit().putString("flows", "[broken").putString("controls", "{nope").commit()
        assertTrue(FlowStore.flows(application).isEmpty())
        assertNull(FlowStore.layout(application))
        prefs.edit().putString("flows", "{}").commit()
        assertTrue(FlowStore.flows(application).isEmpty())
    }

    @Test
    fun theOldSingleRoutineStillLoadsBesideFlows() {
        RoutineStore.save(application, calibratedRoutine())
        FlowStore.save(application, flow("solo"))
        assertNotNull(RoutineStore.load(application))
        assertEquals(listOf("solo"), FlowStore.flows(application).map { it.id })

        FlowStore.delete(application, "solo")
        assertNotNull("Deleting a flow must not remove the routine", RoutineStore.load(application))
        RoutineStore.clear(application)
        FlowStore.save(application, flow("again"))
        assertNull(RoutineStore.load(application))
        assertEquals(listOf("again"), FlowStore.flows(application).map { it.id })
    }

    /** Keys that version 0.2 never wrote. */
    private val newStepKeys = listOf("text", "rowText", "area", "number", "skipSteps", "flowId")

    private fun assertSameTemplate(expected: VisualTemplate, actual: VisualTemplate) {
        assertEquals(expected.region, actual.region)
        assertEquals(expected.frameWidth, actual.frameWidth)
        assertEquals(expected.frameHeight, actual.frameHeight)
        assertEquals(expected.sampleSize, actual.sampleSize)
        assertTrue(expected.samples.contentEquals(actual.samples))
    }

    @Test
    fun everyNewStepFieldAndTheAreasRoundTrip() {
        val area = NormalizedRect(0.1f, 0.2f, 0.9f, 0.75f)
        val steps = listOf(
            FlowStep(
                kind = StepKind.TAP_TEXT, label = "Claim 领取", text = "Claim|领取", rowText = "Claim",
                area = area, timeoutMs = 9_000, onTimeout = OnTimeout.SKIP, skipSteps = 2,
            ),
            FlowStep(kind = StepKind.COUNT_TEXT, label = "Count dailies", text = "Daily", number = 4,
                area = NormalizedRect(0f, 0f, 1f, 0.5f)),
            FlowStep(kind = StepKind.CHECK_NUMBER, label = "Stamina", text = "/240", number = 60),
            FlowStep(kind = StepKind.RUN_FLOW, label = "Run child", flowId = "child-1",
                onTimeout = OnTimeout.SKIP, skipSteps = 1),
            FlowStep(kind = StepKind.WALK_TO_ECHO, label = "Walk to echo", text = "Echo", area = area),
            FlowStep(kind = StepKind.TAP_TEXT, label = "Default fields"),
        )
        FlowStore.save(application, flow("new-fields", "New fields", steps))
        val loaded = FlowStore.flow(application, "new-fields")!!
        assertEquals(steps.size, loaded.steps.size)
        for ((expected, actual) in steps.zip(loaded.steps)) assertSameStep(expected, actual)
        assertEquals(area, loaded.steps[0].area)
        assertNull(loaded.steps.last().area)
    }

    @Test
    fun readyLooksRoundTripThroughStorageAndBackup() {
        val look = image()
        val layout = ControlLayout(
            96, 64,
            mapOf(GameControl.STICK_CENTER to NormalizedPoint(0.5f, 0.5f), GameControl.ATTACK to NormalizedPoint(0.8f, 0.7f)),
            readyLooks = mapOf(GameControl.ATTACK to look),
        )
        FlowStore.saveLayout(application, layout)
        val stored = FlowStore.layout(application)!!
        assertEquals(layout.points, stored.points)
        assertEquals(setOf(GameControl.ATTACK), stored.readyLooks.keys)
        assertSameTemplate(look, stored.readyLooks.getValue(GameControl.ATTACK))

        val backup = FlowStore.exportJson(application)
        prefs.edit().clear().commit()
        FlowStore.importJson(application, backup)
        val restored = FlowStore.layout(application)!!
        assertEquals(layout.points, restored.points)
        assertSameTemplate(look, restored.readyLooks.getValue(GameControl.ATTACK))
    }

    @Test
    fun flowsAndControlsSavedByVersion02StillLoadWithDefaults() {
        FlowStore.save(application, flow("old", "Old flow", listOf(
            waitStep("Old wait"),
            FlowStep(kind = StepKind.PERFORM, label = "Old controls", rotation = "attack*2", timeoutMs = 300),
        )))
        FlowStore.saveLayout(application, ControlLayout(96, 64,
            mapOf(GameControl.ATTACK to NormalizedPoint(0.5f, 0.5f)), readyLooks = mapOf(GameControl.ATTACK to image())))
        val current = JSONObject(FlowStore.exportJson(application))
        // Exactly what a 0.2 install wrote: no new step keys and no ready looks.
        val legacyFlows = current.getJSONArray("flows")
        for (flowIndex in 0 until legacyFlows.length()) {
            val steps = legacyFlows.getJSONObject(flowIndex).getJSONArray("steps")
            for (stepIndex in 0 until steps.length()) {
                newStepKeys.forEach { steps.getJSONObject(stepIndex).remove(it) }
            }
        }
        val legacyControls = current.getJSONObject("controls").apply { remove("readyLooks") }
        prefs.edit()
            .putString("flows", legacyFlows.toString())
            .putString("controls", legacyControls.toString())
            .commit()

        val loaded = FlowStore.flow(application, "old")!!
        assertEquals(2, loaded.steps.size)
        assertEquals("Old wait", loaded.steps[0].label)
        assertEquals("", loaded.steps[0].text)
        assertEquals("", loaded.steps[0].rowText)
        assertNull(loaded.steps[0].area)
        assertEquals(1, loaded.steps[0].number)
        assertEquals(0, loaded.steps[0].skipSteps)
        assertEquals("", loaded.steps[0].flowId)
        assertEquals("attack*2", loaded.steps[1].rotation)

        val layout = FlowStore.layout(application)!!
        assertEquals(NormalizedPoint(0.5f, 0.5f), layout.points[GameControl.ATTACK])
        assertTrue(layout.readyLooks.isEmpty())
    }

    /** A valid backup whose first step has been edited by [edit]. */
    private fun backupWithFirstStep(edit: JSONObject.() -> Unit): String {
        FlowStore.save(application, flow("local", "Local", listOf(waitStep())))
        FlowStore.saveLayout(application, ControlLayout(96, 64,
            mapOf(GameControl.ATTACK to NormalizedPoint(0.5f, 0.5f)), readyLooks = mapOf(GameControl.ATTACK to image())))
        val backup = validBackup()
        backup.getJSONArray("flows").getJSONObject(0).getJSONArray("steps").getJSONObject(0).edit()
        return backup.toString()
    }

    @Test
    fun outOfRangeNewStepNumbersAreRejectedOnImport() {
        rejectsImport(backupWithFirstStep { put("number", 1_000_001) })
        rejectsImport(backupWithFirstStep { put("number", -1) })
        rejectsImport(backupWithFirstStep { put("number", 2.5) })
        rejectsImport(backupWithFirstStep { put("number", "3") })
        rejectsImport(backupWithFirstStep { put("skipSteps", Flow.MAX_STEPS + 1) })
        rejectsImport(backupWithFirstStep { put("skipSteps", -1) })
    }

    @Test
    fun overlongNewStepTextAndFlowIdsAreRejectedOnImport() {
        rejectsImport(backupWithFirstStep { put("text", "x".repeat(501)) })
        rejectsImport(backupWithFirstStep { put("rowText", "x".repeat(501)) })
        rejectsImport(backupWithFirstStep { put("flowId", "x".repeat(65)) })
    }

    @Test
    fun impossibleAreasAreRejectedOnImport() {
        rejectsImport(backupWithFirstStep { put("area", JSONObject().put("left", 0.8).put("top", 0.1).put("right", 0.2).put("bottom", 0.9)) })
        rejectsImport(backupWithFirstStep { put("area", JSONObject().put("left", 0.1).put("top", 0.1).put("right", 1.2).put("bottom", 0.9)) })
        rejectsImport(backupWithFirstStep { put("area", JSONObject().put("left", 0.1).put("top", 0.1).put("right", 0.9)) })
    }

    @Test
    fun readyLooksWithAnUnknownControlOrTruncatedSamplesAreRejectedOnImport() {
        val look = RoutineStore.encodeTemplate(image())
        val unknownControl = JSONObject(backupWithFirstStep {})
        unknownControl.getJSONObject("controls").put("readyLooks", JSONObject().put("warp", look))
        rejectsImport(unknownControl.toString())

        val truncated = JSONObject(backupWithFirstStep {})
        truncated.getJSONObject("controls").put(
            "readyLooks",
            JSONObject().put("attack", JSONObject(look.toString()).put("samples", "AAAA")),
        )
        rejectsImport(truncated.toString())
    }

    // Expected to fail until FlowStore.decodeStep checks the JSON type: optString and optJSONObject
    // silently turn these wrong types into defaults instead of rejecting the backup.
    @Test
    fun aNumberInTheTextFieldIsRejectedOnImport() {
        rejectsImport(backupWithFirstStep { put("text", 5) })
    }

    @Test
    fun aNumberInTheFlowIdFieldIsRejectedOnImport() {
        rejectsImport(backupWithFirstStep { put("flowId", 7) })
    }

    @Test
    fun aStringInTheAreaFieldIsRejectedOnImport() {
        rejectsImport(backupWithFirstStep { put("area", "oops") })
    }

    @Test
    fun aFlowChainSurvivesExportAndImportWithWorkingLinks() {
        val grandchild = flow("grand", "Grandchild", listOf(waitStep("Grand wait")))
        val child = flow("child", "Child", listOf(
            FlowStep(kind = StepKind.TAP_TEXT, label = "Claim", text = "Claim"),
            FlowStep(kind = StepKind.RUN_FLOW, label = "Run grandchild", flowId = "grand"),
        ))
        val root = flow("root", "Root", listOf(
            waitStep("Root wait"),
            FlowStep(kind = StepKind.RUN_FLOW, label = "Run child", flowId = "child"),
        ))
        FlowStore.save(application, root)
        FlowStore.save(application, child)
        FlowStore.save(application, grandchild)

        val backup = FlowStore.exportJson(application)
        prefs.edit().clear().commit()
        assertEquals(3, FlowStore.importJson(application, backup))

        val library = FlowStore.flows(application)
        assertEquals(setOf("root", "child", "grand"), library.map { it.id }.toSet())
        val restoredRoot = FlowStore.flow(application, "root")!!
        assertTrue(restoredRoot.problems(null, library).isEmpty())

        // Building the program resolves every link through the restored library.
        FlowProgram(restoredRoot, layout = null, library = library)

        // Dropping the grandchild must break the chain, proving the link really goes through its id.
        val withoutGrandchild = library.filter { it.id != "grand" }
        val problems = restoredRoot.problems(null, withoutGrandchild)
        assertTrue(problems.toString(), problems.any { it.contains("Run grandchild") || it.contains("choose which flow") })
    }

    private fun assertSameStep(expected: FlowStep, actual: FlowStep) {
        assertEquals(expected.kind, actual.kind)
        assertEquals(expected.label, actual.label)
        assertEquals(expected.rotation, actual.rotation)
        assertEquals(expected.timeoutMs, actual.timeoutMs)
        assertEquals(expected.onTimeout, actual.onTimeout)
        assertEquals(expected.matchThreshold, actual.matchThreshold, 0.0)
        assertEquals(expected.waitUntilGone, actual.waitUntilGone)
        assertEquals(expected.text, actual.text)
        assertEquals(expected.rowText, actual.rowText)
        assertEquals(expected.area, actual.area)
        assertEquals(expected.number, actual.number)
        assertEquals(expected.skipSteps, actual.skipSteps)
        assertEquals(expected.flowId, actual.flowId)
        if (expected.image == null) {
            assertNull(actual.image)
        } else {
            val e = expected.image!!
            assertNotNull(actual.image)
            val a = actual.image!!
            assertEquals(e.region, a.region)
            assertEquals(e.frameWidth, a.frameWidth)
            assertEquals(e.frameHeight, a.frameHeight)
            assertEquals(e.sampleSize, a.sampleSize)
            assertTrue(e.samples.contentEquals(a.samples))
        }
    }
}
