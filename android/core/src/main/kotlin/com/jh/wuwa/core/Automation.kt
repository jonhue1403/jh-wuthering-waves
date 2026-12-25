package com.jh.wuwa.core

/** Anything the session coordinator can arm against one app and one capture size. */
interface AutomationProgram {
    val name: String
    val targetPackage: String
    /** Capture size the program was calibrated for, or 0 when it works on any screen. */
    val frameWidth: Int
    val frameHeight: Int
    fun start(nowMs: Long): AutomationRunner
}

/**
 * One observe/act/acknowledge loop. At most one gesture is outstanding, and
 * [completedTaps] counts successful touch callbacks, never game results.
 */
interface AutomationRunner {
    val program: AutomationProgram
    val completedTaps: Int
    val message: String
    val finished: Boolean
    /** What the current step needs recognised. Read after each [update]. */
    val senseRequest: SenseRequest get() = SenseRequest.NONE
    fun update(
        frame: GrayFrame?,
        nowMs: Long,
        targetActive: Boolean,
        captureActive: Boolean,
        senses: Senses = Senses.NONE,
    ): RoutineDecision
    fun acknowledgeTap(success: Boolean, nowMs: Long)
    fun cancel(reason: String)
}
