package com.jh.wuwa

import com.jh.wuwa.core.ControlLayout
import com.jh.wuwa.core.Flow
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

    private fun assertSameStep(expected: FlowStep, actual: FlowStep) {
        assertEquals(expected.kind, actual.kind)
        assertEquals(expected.label, actual.label)
        assertEquals(expected.rotation, actual.rotation)
        assertEquals(expected.timeoutMs, actual.timeoutMs)
        assertEquals(expected.onTimeout, actual.onTimeout)
        assertEquals(expected.matchThreshold, actual.matchThreshold, 0.0)
        assertEquals(expected.waitUntilGone, actual.waitUntilGone)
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
