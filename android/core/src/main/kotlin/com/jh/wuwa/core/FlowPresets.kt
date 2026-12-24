package com.jh.wuwa.core

/** A starter flow. The user supplies every image and control position. */
data class FlowPreset(
    val key: String,
    val title: String,
    val description: String,
    /** The desktop task this follows, for documentation. */
    val desktopTask: String,
    val loops: Int,
    val steps: List<FlowStep>,
) {
    fun create(id: String, targetPackage: String): Flow = Flow(id, title, targetPackage, steps, loops)
}

object FlowPresets {
    val all: List<FlowPreset> = emptyList()
}
