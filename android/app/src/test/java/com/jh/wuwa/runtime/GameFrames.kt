package com.jh.wuwa.runtime

import android.os.Looper
import android.view.accessibility.AccessibilityNodeInfo
import com.jh.wuwa.RoutineStore
import com.jh.wuwa.sampleCapture
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import java.time.Duration

/** Publishes one synthetic game frame through the production path. The caller destroys the service. */
internal fun publishGameFrame(
    target: String = RoutineStore.DEFAULT_TARGET,
): ServiceController<AutomationAccessibilityService> {
    val main = shadowOf(Looper.getMainLooper())
    val controller = Robolectric.buildService(AutomationAccessibilityService::class.java).create()
    @Suppress("DEPRECATION")
    val window = AccessibilityNodeInfo.obtain().apply { packageName = target }
    shadowOf(controller.get()).setRootInActiveWindow(window)
    SessionController.configure(RuntimeEnvironment.getApplication(), target)
    SessionController.connectAccessibility(controller.get())
    SessionController.captureStarted()
    SessionController.foregroundChanged(target)
    main.idleFor(Duration.ofMillis(400))
    SessionController.acceptFrame(sampleCapture(target), checkNotNull(SessionController.capturePermit()))
    main.idleFor(Duration.ofMillis(20))
    checkNotNull(SessionController.latestFrame) { "The frame was not accepted" }
    return controller
}
