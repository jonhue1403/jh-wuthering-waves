package com.jh.wuwa

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import com.jh.wuwa.core.ControlLayout
import com.jh.wuwa.core.Flow
import com.jh.wuwa.core.FlowStep
import com.jh.wuwa.core.GameControl
import com.jh.wuwa.core.GrayFrame
import com.jh.wuwa.core.NormalizedPoint
import com.jh.wuwa.core.NormalizedRect
import com.jh.wuwa.core.StepKind
import com.jh.wuwa.runtime.CapturedFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowToast

/** Uses sampleCapture(), a 96 x 64 frame. At 400 x 400 the fitted image spans y 66.7..333.3. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED)
class ControlsActivityTest : IsolatedAndroidTest() {
    private fun controlMap(activity: Activity): ControlMapView =
        descendants(activity.window.decorView).filterIsInstance<ControlMapView>().single()

    private fun button(activity: Activity, text: String): Button =
        descendants(activity.window.decorView).filterIsInstance<Button>().first { it.text.toString() == text }

    private fun sized(view: View, width: Int, height: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
    }

    private fun touch(view: View, action: Int, x: Float, y: Float) {
        val time = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(time, time, action, x, y, 0)
        try { view.onTouchEvent(event) } finally { event.recycle() }
    }

    private fun tap(view: View, x: Float, y: Float) {
        touch(view, MotionEvent.ACTION_DOWN, x, y)
        touch(view, MotionEvent.ACTION_UP, x, y)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun assertPoint(x: Float, y: Float, actual: NormalizedPoint?) {
        assertNotNull("Expected a point", actual)
        assertEquals(x, actual!!.x, 0.002f)
        assertEquals(y, actual.y, 0.002f)
    }

    private fun flow(target: String = RoutineStore.DEFAULT_TARGET) = Flow(
        id = "flow-1",
        name = "Test flow",
        targetPackage = target,
        steps = listOf(
            FlowStep(StepKind.TAP_IMAGE, "Menu"),
            FlowStep(StepKind.WAIT_IMAGE, "Loading"),
        ),
    )

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun portraitTapMapsToTheFittedImageAndIgnoresLetterboxPadding() {
        ControlsActivity.pendingFrame = sampleCapture(RoutineStore.DEFAULT_TARGET)
        val controller = Robolectric.buildActivity(ControlsActivity::class.java).create().start().resume().visible()
        try {
            val map = controlMap(controller.get())
            sized(map, 400, 400)
            tap(map, 200f, 20f)
            assertTrue("Top padding must not place a control", map.placed.isEmpty())
            tap(map, 200f, 380f)
            assertTrue("Bottom padding must not place a control", map.placed.isEmpty())
            tap(map, 200f, 200f)
            assertEquals(setOf(GameControl.STICK_CENTER), map.placed.keys)
            assertPoint(0.5f, 0.5f, map.placed[GameControl.STICK_CENTER])
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun landscapeTapMapsToTheFittedImageAndIgnoresSidePadding() {
        ControlsActivity.pendingFrame = sampleCapture(RoutineStore.DEFAULT_TARGET)
        val controller = Robolectric.buildActivity(ControlsActivity::class.java).create().start().resume().visible()
        try {
            val activity = controller.get()
            assertEquals(Configuration.ORIENTATION_LANDSCAPE, activity.resources.configuration.orientation)
            val map = controlMap(activity)
            // 600 x 300 holds the 96 x 64 frame at 450 x 300, with 75 px of padding on each side.
            sized(map, 600, 300)
            tap(map, 10f, 150f)
            assertTrue("Side padding must not place a control", map.placed.isEmpty())
            tap(map, 187.5f, 150f)
            assertPoint(0.25f, 0.5f, map.placed[GameControl.STICK_CENTER])
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun placingAControlSelectsTheNextUnplacedOne() {
        ControlsActivity.pendingFrame = sampleCapture(RoutineStore.DEFAULT_TARGET)
        val controller = Robolectric.buildActivity(ControlsActivity::class.java).create().start().resume().visible()
        try {
            val activity = controller.get()
            val map = controlMap(activity)
            sized(map, 400, 400)
            assertEquals(GameControl.STICK_CENTER, map.selected)
            tap(map, 200f, 200f)
            assertEquals(GameControl.STICK_EDGE, map.selected)
            tap(map, 100f, 150f)
            assertEquals(GameControl.ATTACK, map.selected)
            assertTrue(activityTexts(activity).contains("Joystick centre (placed)"))
            assertTrue(activityTexts(activity).contains("Basic attack"))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun partialLayoutIsSavedAndReloadedOnTheNextOpen() {
        ControlsActivity.pendingFrame = sampleCapture(RoutineStore.DEFAULT_TARGET)
        val first = Robolectric.buildActivity(ControlsActivity::class.java).create().start().resume().visible()
        try {
            val map = controlMap(first.get())
            sized(map, 400, 400)
            tap(map, 200f, 200f)
            tap(map, 100f, 150f)
            button(first.get(), "Save controls").performClick()
        } finally {
            first.pause().stop().destroy()
        }
        val stored = FlowStore.layout(application)
        assertNotNull(stored)
        assertEquals(96, stored!!.frameWidth)
        assertEquals(64, stored.frameHeight)
        assertEquals(2, stored.points.size)
        assertPoint(0.5f, 0.5f, stored.points[GameControl.STICK_CENTER])
        assertPoint(0.25f, 0.3125f, stored.points[GameControl.STICK_EDGE])

        ControlsActivity.pendingFrame = sampleCapture(RoutineStore.DEFAULT_TARGET)
        val reopened = Robolectric.buildActivity(ControlsActivity::class.java).create().start().resume().visible()
        try {
            val map = controlMap(reopened.get())
            assertEquals(setOf(GameControl.STICK_CENTER, GameControl.STICK_EDGE), map.placed.keys)
            assertEquals(GameControl.ATTACK, map.selected)
        } finally {
            reopened.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun storedLayoutOfAnotherFrameSizeStartsEmptyAndSaysSo() {
        FlowStore.saveLayout(application, ControlLayout(1920, 1080, mapOf(GameControl.ATTACK to NormalizedPoint(0.5f, 0.5f))))
        ControlsActivity.pendingFrame = sampleCapture(RoutineStore.DEFAULT_TARGET)
        val controller = Robolectric.buildActivity(ControlsActivity::class.java).create().start().resume().visible()
        try {
            val activity = controller.get()
            assertTrue(controlMap(activity).placed.isEmpty())
            assertTrue(activityTexts(activity).any { it.contains("starts empty") })
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun coincidentJoystickPointsAreRefusedWithoutSaving() {
        ControlsActivity.pendingFrame = sampleCapture(RoutineStore.DEFAULT_TARGET)
        val controller = Robolectric.buildActivity(ControlsActivity::class.java).create().start().resume().visible()
        try {
            val activity = controller.get()
            val map = controlMap(activity)
            sized(map, 400, 400)
            tap(map, 200f, 200f)
            tap(map, 200f, 200f)
            button(activity, "Save controls").performClick()
            assertNull(FlowStore.layout(application))
            assertTrue(activityTexts(activity).any { it.contains("same place") })
            assertTrue(!activity.isFinishing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun rotationKeepsPlacedPointsAndTheSelection() {
        ControlsActivity.pendingFrame = sampleCapture(RoutineStore.DEFAULT_TARGET)
        val controller = Robolectric.buildActivity(ControlsActivity::class.java).create().start().resume().visible()
        try {
            val map = controlMap(controller.get())
            sized(map, 400, 400)
            tap(map, 200f, 200f)
            tap(map, 100f, 150f)
            controller.recreate()
            val rotated = controlMap(controller.get())
            assertEquals(setOf(GameControl.STICK_CENTER, GameControl.STICK_EDGE), rotated.placed.keys)
            assertPoint(0.25f, 0.3125f, rotated.placed[GameControl.STICK_EDGE])
            assertEquals(GameControl.ATTACK, rotated.selected)
            assertNotNull("The pending image must survive a configuration change", ControlsActivity.pendingFrame)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun controlsWithoutItsCapturedFrameFinishesInsteadOfInventingAnImage() {
        ControlsActivity.pendingFrame = null
        val controller = Robolectric.buildActivity(ControlsActivity::class.java).create()
        try {
            assertTrue(controller.get().isFinishing)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun controlsReleasesPendingFrameOnFinalDestroy() {
        ControlsActivity.pendingFrame = sampleCapture(RoutineStore.DEFAULT_TARGET)
        val controller = Robolectric.buildActivity(ControlsActivity::class.java).create().start().resume().visible()
        controller.pause().stop().destroy()
        assertNull(ControlsActivity.pendingFrame)
    }

    /**
     * A 200 x 200 frame. The 96 x 64 fixture is too small: a button's look needs at least 8 pixels
     * on each side. Texture is everywhere except a flat grey patch around the Skill spot (0.8, 0.8).
     */
    private fun texturedCapture(): CapturedFrame {
        val size = 200
        val pixels = ByteArray(size * size) { index ->
            val x = index % size
            val y = index / size
            when {
                x in 140..180 && y in 140..180 -> 128.toByte()
                (x / 4 + y / 4) % 2 == 0 -> 40.toByte()
                else -> 210.toByte()
            }
        }
        val argb = IntArray(size * size) { index ->
            val value = pixels[index].toInt() and 0xff
            (0xff shl 24) or (value shl 16) or (value shl 8) or value
        }
        return CapturedFrame(
            Bitmap.createBitmap(argb, size, size, Bitmap.Config.ARGB_8888),
            GrayFrame(size, size, pixels, SystemClock.elapsedRealtime()),
            size, size, 0, RoutineStore.DEFAULT_TARGET,
        )
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun savingControlsStoresAReadyLookForEachButtonWithAVisibleIconButNoneForTheJoystick() {
        ControlsActivity.pendingFrame = texturedCapture()
        val controller = Robolectric.buildActivity(ControlsActivity::class.java).create().start().resume().visible()
        try {
            val activity = controller.get()
            val map = controlMap(activity)
            sized(map, 400, 400) // The 200 x 200 frame fills 400 x 400 at 2x.
            tap(map, 200f, 200f) // Joystick centre
            tap(map, 200f, 120f) // Joystick pushed fully up
            tap(map, 80f, 80f) // Basic attack, on texture
            button(activity, "Dodge").performClick()
            tap(map, 80f, 160f) // Dodge, on texture
            button(activity, "Save controls").performClick()

            val stored = FlowStore.layout(application)
            assertNotNull(stored)
            assertEquals(setOf(GameControl.ATTACK, GameControl.DODGE), stored!!.readyLooks.keys)
            assertNull(stored.readyLooks[GameControl.STICK_CENTER])
            assertNull(stored.readyLooks[GameControl.STICK_EDGE])
            assertEquals(4, stored.points.size)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun aButtonOnAFlatAreaWithoutAVisibleIconGetsNoReadyLook() {
        ControlsActivity.pendingFrame = texturedCapture()
        val controller = Robolectric.buildActivity(ControlsActivity::class.java).create().start().resume().visible()
        try {
            val activity = controller.get()
            val map = controlMap(activity)
            sized(map, 400, 400)
            tap(map, 200f, 200f)
            tap(map, 200f, 120f)
            button(activity, "Resonance Skill").performClick()
            tap(map, 320f, 320f) // Skill, on the flat grey patch
            button(activity, "Save controls").performClick()

            val stored = requireNotNull(FlowStore.layout(application))
            assertNull("A flat area has too little contrast for a ready look", stored.readyLooks[GameControl.SKILL])
            assertTrue(stored.points.containsKey(GameControl.SKILL))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun stepCalibrationUpdatesOnlyTheTargetedStepImage() {
        val original = flow()
        FlowStore.save(application, original)
        CalibrationActivity.pendingFrame = sampleCapture(RoutineStore.DEFAULT_TARGET)
        val controller = Robolectric.buildActivity(CalibrationActivity::class.java,
            CalibrationActivity.stepIntent(application, "flow-1", 1)).create().start().resume().visible()
        try {
            val activity = controller.get()
            assertTrue(activityTexts(activity).contains("Teach step: Loading"))
            val nameField = descendants(activity.window.decorView).filterIsInstance<EditText>().single()
            assertEquals(View.GONE, nameField.visibility)
            descendants(activity.window.decorView).filterIsInstance<SelectionView>().single().selection =
                NormalizedRect(0.2f, 0.2f, 0.6f, 0.6f)
            button(activity, "Save calibration").performClick()
            val saved = FlowStore.flow(application, "flow-1")!!
            assertEquals(original.name, saved.name)
            assertEquals(original.targetPackage, saved.targetPackage)
            assertEquals(original.steps[0], saved.steps[0])
            assertEquals(original.steps[1], saved.steps[1].copy(image = null))
            assertEquals(NormalizedRect(0.2f, 0.2f, 0.6f, 0.6f), saved.steps[1].image?.region)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun stepCalibrationWithAMissingStepDoesNotWrite() {
        val original = flow()
        FlowStore.save(application, original)
        CalibrationActivity.pendingFrame = sampleCapture(RoutineStore.DEFAULT_TARGET)
        val controller = Robolectric.buildActivity(CalibrationActivity::class.java,
            CalibrationActivity.stepIntent(application, "flow-1", 7)).create()
        try {
            assertTrue(controller.get().isFinishing)
            assertEquals("That step no longer exists. Nothing was saved.", ShadowToast.getTextOfLatestToast())
            assertEquals(original, FlowStore.flow(application, "flow-1"))
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun stepCalibrationFromAnotherGamePackageDoesNotWrite() {
        FlowStore.save(application, flow(target = "com.example.other.game"))
        CalibrationActivity.pendingFrame = sampleCapture(RoutineStore.DEFAULT_TARGET)
        val controller = Robolectric.buildActivity(CalibrationActivity::class.java,
            CalibrationActivity.stepIntent(application, "flow-1", 0)).create().start().resume().visible()
        try {
            val activity = controller.get()
            descendants(activity.window.decorView).filterIsInstance<SelectionView>().single().selection =
                NormalizedRect(0.2f, 0.2f, 0.6f, 0.6f)
            button(activity, "Save calibration").performClick()
            assertEquals("This capture is from a different game than the flow. Nothing was saved.", ShadowToast.getTextOfLatestToast())
            assertNull(FlowStore.flow(application, "flow-1")!!.steps[0].image)
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
