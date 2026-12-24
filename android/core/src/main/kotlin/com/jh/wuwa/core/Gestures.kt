package com.jh.wuwa.core

data class TouchStroke(
    val points: List<NormalizedPoint>,
    val startMs: Long,
    val durationMs: Long,
) {
    init {
        require(points.size in 1..32) { "A touch stroke must have between 1 and 32 points" }
        require(startMs in 0L..749L && durationMs in 1L..750L && durationMs <= 750L - startMs) {
            "Every gesture must finish within 750 ms"
        }
    }
}

/** All strokes are submitted together so a tap does not cancel a simultaneous drag. */
data class GesturePlan(val strokes: List<TouchStroke>) {
    init {
        require(strokes.size in 1..5) { "A gesture must contain between 1 and 5 touch strokes" }
        require(strokes.sumOf { it.points.size } <= 64) { "Gesture contains too many path points" }
    }
}

object GesturePresets {
    const val MAX_BURST = 4

    fun tap(point: NormalizedPoint): GesturePlan =
        GesturePlan(listOf(TouchStroke(listOf(point), startMs = 0, durationMs = 80)))

    fun swipe(
        from: NormalizedPoint,
        to: NormalizedPoint,
        durationMs: Long = 500,
    ): GesturePlan = GesturePlan(listOf(TouchStroke(listOf(from, to), 0, durationMs)))

    fun moveAndTap(
        from: NormalizedPoint,
        to: NormalizedPoint,
        attack: NormalizedPoint,
    ): GesturePlan = GesturePlan(
        listOf(
            TouchStroke(listOf(from, to), startMs = 0, durationMs = 600),
            TouchStroke(listOf(attack), startMs = 250, durationMs = 80),
        ),
    )

    /** Several quick presses in one gesture, faster than one dispatch per press. */
    fun burst(point: NormalizedPoint, times: Int): GesturePlan {
        require(times in 1..MAX_BURST) { "A burst must contain between 1 and $MAX_BURST presses" }
        return GesturePlan(List(times) { TouchStroke(listOf(point), startMs = it * 170L, durationMs = 70) })
    }

    fun hold(point: NormalizedPoint, durationMs: Long): GesturePlan =
        GesturePlan(listOf(TouchStroke(listOf(point), 0, durationMs)))

    /**
     * Android moves a stroke along its path at a constant speed, so a plain drag
     * would only reach full tilt at the end. Retracing the outer part of the path
     * reaches the edge early and keeps the stick tilted for the rest of the stroke.
     */
    fun holdStick(center: NormalizedPoint, edge: NormalizedPoint, durationMs: Long): GesturePlan {
        val nearEdge = NormalizedPoint(
            center.x + (edge.x - center.x) * 0.8f,
            center.y + (edge.y - center.y) * 0.8f,
        )
        val sway = List(20) { if (it % 2 == 0) nearEdge else edge }
        return GesturePlan(listOf(TouchStroke(listOf(center, edge) + sway, 0, durationMs)))
    }
}
