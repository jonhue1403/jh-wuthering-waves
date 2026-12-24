package com.jh.wuwa

import android.content.Context
import com.jh.wuwa.core.ControlLayout
import com.jh.wuwa.core.Flow
import com.jh.wuwa.core.FlowStep
import com.jh.wuwa.core.GameControl
import com.jh.wuwa.core.NormalizedPoint
import com.jh.wuwa.core.NormalizedRect
import com.jh.wuwa.core.OnTimeout
import com.jh.wuwa.core.StepKind
import org.json.JSONArray
import org.json.JSONObject

/** Device-local flows and control positions. Malformed data is rejected, never guessed. */
object FlowStore {
    private const val PREFS = "mobile-prototype"
    private const val MAX_FLOWS = 50
    private const val MAX_IMPORT_CHARS = 4_000_000

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun flows(context: Context): List<Flow> {
        val stored = prefs(context).getString("flows", null) ?: return emptyList()
        return runCatching { decodeFlows(JSONArray(stored)) }.getOrDefault(emptyList())
    }

    fun flow(context: Context, id: String): Flow? = flows(context).firstOrNull { it.id == id }

    /** Replaces the flow with the same id, or appends a new one. */
    fun save(context: Context, flow: Flow) {
        val current = flows(context)
        val updated = if (current.any { it.id == flow.id }) current.map { if (it.id == flow.id) flow else it }
        else current + flow
        write(context, updated)
    }

    fun delete(context: Context, id: String) = write(context, flows(context).filter { it.id != id })

    private fun write(context: Context, flows: List<Flow>) {
        require(flows.size <= MAX_FLOWS) { "You can keep at most $MAX_FLOWS flows" }
        prefs(context).edit().putString("flows", encodeFlows(flows).toString()).apply()
    }

    fun layout(context: Context): ControlLayout? {
        val stored = prefs(context).getString("controls", null) ?: return null
        return runCatching { decodeLayout(JSONObject(stored)) }.getOrNull()
    }

    fun saveLayout(context: Context, layout: ControlLayout) =
        prefs(context).edit().putString("controls", encodeLayout(layout).toString()).apply()

    /** A backup of every flow and control position; reinstalling the app clears local data. */
    fun exportJson(context: Context): String = JSONObject().apply {
        put("schema", 1)
        put("kind", "jh-wuwa-flows")
        put("flows", encodeFlows(flows(context)))
        layout(context)?.let { put("controls", encodeLayout(it)) }
    }.toString(2)

    /** Validates the whole file before changing anything. Returns the number of flows imported. */
    fun importJson(context: Context, text: String): Int {
        require(text.length <= MAX_IMPORT_CHARS) { "This file is too large to be a flow backup" }
        val json = JSONObject(text)
        require(json.optString("kind") == "jh-wuwa-flows") { "This is not a JH WuWa flow backup" }
        RoutineStore.exactInt(json, "schema", 1, 1)
        val incoming = decodeFlows(json.getJSONArray("flows"))
        val layout = json.optJSONObject("controls")?.let(::decodeLayout)
        val ids = incoming.map { it.id }.toSet()
        write(context, flows(context).filter { it.id !in ids } + incoming)
        layout?.let { saveLayout(context, it) }
        return incoming.size
    }

    private fun encodeFlows(flows: List<Flow>) = JSONArray(flows.map { flow ->
        JSONObject().apply {
            put("id", flow.id)
            put("name", flow.name)
            put("targetPackage", flow.targetPackage)
            put("loops", flow.loops)
            put("maxDurationMs", flow.maxDurationMs)
            put("steps", JSONArray(flow.steps.map { step ->
                JSONObject().apply {
                    put("kind", step.kind.name)
                    put("label", step.label)
                    put("rotation", step.rotation)
                    put("timeoutMs", step.timeoutMs)
                    put("onTimeout", step.onTimeout.name)
                    put("matchThreshold", step.matchThreshold)
                    put("waitUntilGone", step.waitUntilGone)
                    step.image?.let { put("image", RoutineStore.encodeTemplate(it)) }
                    put("text", step.text)
                    put("rowText", step.rowText)
                    step.area?.let { put("area", encodeArea(it)) }
                    put("number", step.number)
                    put("skipSteps", step.skipSteps)
                    put("flowId", step.flowId)
                }
            }))
        }
    })

    private fun decodeFlows(array: JSONArray): List<Flow> {
        require(array.length() <= MAX_FLOWS) { "Too many flows" }
        val flows = List(array.length()) { index ->
            val json = array.getJSONObject(index)
            val steps = json.getJSONArray("steps")
            require(steps.length() <= Flow.MAX_STEPS) { "Too many steps" }
            Flow(
                id = json.getString("id"),
                name = json.getString("name"),
                targetPackage = json.getString("targetPackage"),
                steps = List(steps.length()) { decodeStep(steps.getJSONObject(it)) },
                loops = RoutineStore.exactInt(json, "loops", 1, 500),
                maxDurationMs = RoutineStore.exactInt(json, "maxDurationMs", 1_000, 14_400_000).toLong(),
            )
        }
        require(flows.map { it.id }.toSet().size == flows.size) { "Duplicate flow id" }
        return flows
    }

    private fun decodeStep(json: JSONObject) = FlowStep(
        kind = StepKind.valueOf(json.getString("kind")),
        label = json.getString("label"),
        image = json.optJSONObject("image")?.let(RoutineStore::decodeTemplate),
        rotation = json.getString("rotation"),
        timeoutMs = RoutineStore.exactInt(json, "timeoutMs", 250, 600_000).toLong(),
        onTimeout = OnTimeout.valueOf(json.getString("onTimeout")),
        matchThreshold = json.getDouble("matchThreshold"),
        waitUntilGone = json.getBoolean("waitUntilGone"),
        // Absent in flows saved by 0.2.
        text = optionalText(json, "text"),
        rowText = optionalText(json, "rowText"),
        area = if (json.has("area")) decodeArea(json.getJSONObject("area")) else null,
        number = if (json.has("number")) RoutineStore.exactInt(json, "number", 0, 1_000_000) else 1,
        skipSteps = if (json.has("skipSteps")) RoutineStore.exactInt(json, "skipSteps", 0, Flow.MAX_STEPS) else 0,
        flowId = optionalText(json, "flowId"),
    )

    /** Missing is fine, a wrong type is not: getString would quietly turn numbers into text. */
    private fun optionalText(json: JSONObject, key: String): String {
        if (!json.has(key)) return ""
        val value = json.get(key)
        require(value is String) { "$key must be text" }
        return value
    }

    internal fun encodeArea(area: NormalizedRect) = JSONObject()
        .put("left", area.left).put("top", area.top).put("right", area.right).put("bottom", area.bottom)

    internal fun decodeArea(json: JSONObject) = NormalizedRect(
        RoutineStore.unit(json, "left"), RoutineStore.unit(json, "top"),
        RoutineStore.unit(json, "right"), RoutineStore.unit(json, "bottom"),
    )

    private fun encodeLayout(layout: ControlLayout) = JSONObject().apply {
        put("frameWidth", layout.frameWidth)
        put("frameHeight", layout.frameHeight)
        put("points", JSONObject().apply {
            layout.points.forEach { (control, point) ->
                put(control.token, JSONObject().put("x", point.x).put("y", point.y))
            }
        })
        put("readyLooks", JSONObject().apply {
            layout.readyLooks.forEach { (control, look) -> put(control.token, RoutineStore.encodeTemplate(look)) }
        })
    }

    private fun decodeLayout(json: JSONObject): ControlLayout {
        val points = json.getJSONObject("points")
        return ControlLayout(
            RoutineStore.exactInt(json, "frameWidth", 1, 8192),
            RoutineStore.exactInt(json, "frameHeight", 1, 8192),
            points.keys().asSequence().associate { token ->
                val point = points.getJSONObject(token)
                requireNotNull(GameControl.fromToken(token)) { "Unknown control $token" } to
                    NormalizedPoint(RoutineStore.unit(point, "x"), RoutineStore.unit(point, "y"))
            },
            json.optJSONObject("readyLooks")?.let { looks ->
                looks.keys().asSequence().associate { token ->
                    requireNotNull(GameControl.fromToken(token)) { "Unknown control $token" } to
                        RoutineStore.decodeTemplate(looks.getJSONObject(token))
                }
            }.orEmpty(),
        )
    }
}
