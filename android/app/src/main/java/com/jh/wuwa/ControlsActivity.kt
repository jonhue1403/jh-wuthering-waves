package com.jh.wuwa

import android.app.Activity
import com.jh.wuwa.runtime.CapturedFrame

/** Learns where the player's touch controls are by tapping them on a captured game image. */
class ControlsActivity : Activity() {
    companion object {
        var pendingFrame: CapturedFrame? = null
    }
}
