package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowPresetsTest {
    private val targetPackage = "com.kurogame.wutheringwaves.global"

    private fun flowOf(preset: FlowPreset) = preset.create("preset-${preset.key}", targetPackage)

    @Test
    fun presetKeysAreUniqueAndUsable() {
        val keys = FlowPresets.all.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals(listOf("domain", "boss-echo", "daily", "auto-pick", "skip-dialogue", "auto-combat"), keys)
        FlowPresets.all.forEach { preset ->
            assertTrue(preset.title.isNotBlank())
            assertTrue(preset.description.isNotBlank())
            assertTrue(preset.loops in 1..500)
        }
    }

    @Test
    fun everyRotationParses() {
        FlowPresets.all.forEach { preset ->
            preset.steps.filter { it.kind.needsRotation }.forEach { step ->
                Rotation.parse(step.rotation)
            }
        }
    }

    @Test
    fun everyPresetCreatesAValidFlow() {
        FlowPresets.all.forEach { preset ->
            val flow = flowOf(preset)
            assertEquals(preset.steps, flow.steps)
            assertEquals(preset.loops, flow.loops)
            assertEquals(preset.title, flow.name)
        }
    }

    @Test
    fun domainWarnsToSetLoopsToTheStaminaToSpend() {
        val domain = FlowPresets.all.single { it.key == "domain" }
        assertTrue(domain.description.contains("loops"))
        assertTrue(domain.description.contains("stamina"))
    }

    @Test
    fun staminaSpendingStepsStopWhenTheyTimeOut() {
        val domain = FlowPresets.all.single { it.key == "domain" }
        listOf("Claim reward button", "Challenge again button").forEach { label ->
            assertEquals(OnTimeout.STOP, domain.steps.single { it.label == label }.onTimeout)
        }
        val daily = FlowPresets.all.single { it.key == "daily" }
        assertEquals(OnTimeout.SKIP, daily.steps.single { it.label == "Claim daily reward button" }.onTimeout)
    }

    @Test
    fun missingImagesAndControlsAreReported() {
        FlowPresets.all.forEach { preset ->
            val flow = flowOf(preset)
            val problems = flow.problems(null)
            flow.steps.forEachIndexed { index, step ->
                val where = "Step ${index + 1} (${step.label})"
                if (step.kind.needsImage) {
                    assertTrue("$where should ask for its image", problems.any { it == "$where: choose its image" })
                }
                if (step.kind.needsRotation) {
                    assertTrue("$where should ask for controls", problems.any {
                        it.startsWith("$where: set the position of")
                    })
                }
            }
            assertFalse(problems.any { it.contains("different screen sizes") })
        }
    }

    @Test
    fun fullyConfiguredPresetsRunAndAreCheckedAgainstTheLayout() {
        val template = TemplateMatcher.capture(patternedFrame(0), testRegion)
        val centre = NormalizedPoint(0.2f, 0.7f)
        val edge = NormalizedPoint(0.2f, 0.5f)
        val layout = ControlLayout(
            96, 64,
            GameControl.entries.associateWith { control ->
                when (control) {
                    GameControl.STICK_CENTER -> centre
                    GameControl.STICK_EDGE -> edge
                    else -> NormalizedPoint(0.6f, 0.4f)
                }
            },
        )
        FlowPresets.all.forEach { preset ->
            val flow = flowOf(preset).copy(
                steps = preset.steps.map { step -> if (step.kind.needsImage) step.copy(image = template) else step },
            )
            assertEquals("${preset.key}: ${flow.problems(layout)}", emptyList<String>(), flow.problems(layout))
            val program = FlowProgram(flow, layout)
            assertEquals(96, program.frameWidth)
            assertEquals(64, program.frameHeight)
        }
    }
}
