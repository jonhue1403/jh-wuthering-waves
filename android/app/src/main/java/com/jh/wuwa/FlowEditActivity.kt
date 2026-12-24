package com.jh.wuwa

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.jh.wuwa.core.CharacterRotation
import com.jh.wuwa.core.CharacterRotations
import com.jh.wuwa.core.Flow
import com.jh.wuwa.core.FlowStep
import com.jh.wuwa.core.NormalizedRect
import com.jh.wuwa.core.OnTimeout
import com.jh.wuwa.core.Rotation
import com.jh.wuwa.core.StepKind
import com.jh.wuwa.core.TextQuery
import com.jh.wuwa.core.VisualTemplate
import com.jh.wuwa.runtime.SessionController
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode

/** A field that must be fixed before the flow can be stored. [where] names the step and field. */
data class EditProblem(val where: String, val message: String) {
    override fun toString() = "$where: $message"
}

private const val MAX_MINIMUM = 1_000_000
private const val RUN_FLOW_TIMEOUT_MS = 30_000L

/** One step as the user is editing it. Text stays as typed until it is valid. */
class StepDraft(
    var kind: StepKind,
    var label: String,
    var image: VisualTemplate?,
    var rotation: String,
    var seconds: String,
    var matchPercent: String,
    var skipOnTimeout: Boolean,
    var waitUntilGone: Boolean,
    var text: String = "",
    var rowText: String = "",
    var area: NormalizedRect? = null,
    var number: String = "1",
    var skipSteps: String = "0",
    var flowId: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("kind", kind.name)
        put("label", label)
        image?.let { put("image", RoutineStore.encodeTemplate(it)) }
        put("rotation", rotation)
        put("seconds", seconds)
        put("matchPercent", matchPercent)
        put("skipOnTimeout", skipOnTimeout)
        put("waitUntilGone", waitUntilGone)
        put("text", text)
        put("rowText", rowText)
        area?.let { put("area", FlowStore.encodeArea(it)) }
        put("number", number)
        put("skipSteps", skipSteps)
        put("flowId", flowId)
    }

    companion object {
        fun from(step: FlowStep) = StepDraft(
            kind = step.kind,
            label = step.label,
            image = step.image,
            rotation = step.rotation,
            seconds = decimal(BigDecimal(step.timeoutMs).movePointLeft(3)),
            matchPercent = decimal(BigDecimal.valueOf(step.matchThreshold).movePointRight(2)),
            skipOnTimeout = step.onTimeout == OnTimeout.SKIP,
            waitUntilGone = step.waitUntilGone,
            text = step.text,
            rowText = step.rowText,
            area = step.area,
            number = step.number.toString(),
            skipSteps = step.skipSteps.toString(),
            flowId = step.flowId,
        )

        fun blank(kind: StepKind) = StepDraft(
            kind = kind,
            label = kind.title,
            image = null,
            rotation = "",
            seconds = if (kind == StepKind.PAUSE) "1" else "30",
            matchPercent = "95",
            skipOnTimeout = false,
            waitUntilGone = true,
            text = if (kind == StepKind.CHECK_NUMBER) "/240" else "",
            number = if (kind == StepKind.CHECK_NUMBER) "40" else "1",
        )

        fun fromJson(json: JSONObject) = StepDraft(
            kind = StepKind.valueOf(json.getString("kind")),
            label = json.getString("label"),
            image = json.optJSONObject("image")?.let(RoutineStore::decodeTemplate),
            rotation = json.getString("rotation"),
            seconds = json.getString("seconds"),
            matchPercent = json.getString("matchPercent"),
            skipOnTimeout = json.getBoolean("skipOnTimeout"),
            waitUntilGone = json.getBoolean("waitUntilGone"),
            text = json.optString("text"),
            rowText = json.optString("rowText"),
            area = json.optJSONObject("area")?.let(FlowStore::decodeArea),
            number = json.optString("number", "1"),
            skipSteps = json.optString("skipSteps", "0"),
            flowId = json.optString("flowId"),
        )
    }
}

/** The whole flow being edited, independent of any view. */
class FlowDraft(
    val id: String,
    var name: String,
    val targetPackage: String,
    var loops: String,
    var minutes: String,
    val steps: MutableList<StepDraft>,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("targetPackage", targetPackage)
        put("loops", loops)
        put("minutes", minutes)
        put("steps", JSONArray(steps.map { it.toJson() }))
    }

    /** Fields that block saving. Rotation text is not here: it is saved and reported after saving. */
    fun problems(): List<EditProblem> = buildList {
        if (!validName(name.trim())) add(EditProblem("Flow name", "Use 1 to 120 characters"))
        if (loops.trim().toIntOrNull()?.let { it in 1..500 } != true) {
            add(EditProblem("Loops", "Enter a whole number from 1 to 500"))
        }
        if (minutes.trim().toIntOrNull()?.let { it in 1..240 } != true) {
            add(EditProblem("Time limit in minutes", "Enter whole minutes from 1 to 240"))
        }
        if (steps.size > Flow.MAX_STEPS) add(EditProblem("Steps", "Keep at most ${Flow.MAX_STEPS} steps"))
        steps.forEachIndexed { index, step ->
            val kind = step.kind
            val where = "Step ${index + 1} (${kind.title})"
            if (!validLabel(step.label.trim())) add(EditProblem("$where, label", "Use 1 to 80 characters"))
            if (kind != StepKind.RUN_FLOW && parseSeconds(step.seconds) == null) {
                add(EditProblem("$where, seconds", "Enter a number from 0.25 to 600"))
            }
            if (kind.needsRotation && step.rotation.length > 2000) {
                add(EditProblem("$where, rotation", "Use at most 2000 characters"))
            }
            if (kind.needsImage && parsePercent(step.matchPercent) == null) {
                add(EditProblem("$where, match percentage", "Enter a number from 80 to 100"))
            }
            // Like a rotation, unfinished text is saved as a draft and reported before running.
            if (kind.needsText && maxOf(step.text.length, step.rowText.length) > 500) {
                add(EditProblem("$where, text to look for", "Use at most 500 characters"))
            }
            if (kind.needsNumber && parseWhole(step.number, MAX_MINIMUM) == null) {
                add(EditProblem("$where, minimum", "Enter a whole number from 0 to $MAX_MINIMUM"))
            }
            if (kind.canFail && step.skipOnTimeout && parseWhole(step.skipSteps, Flow.MAX_STEPS) == null) {
                add(EditProblem("$where, steps to skip", "Enter a whole number from 0 to ${Flow.MAX_STEPS}"))
            }
        }
    }

    /** Builds the stored flow. Only call this when [problems] is empty. */
    fun toFlow(): Flow {
        require(problems().isEmpty()) { "Fix the marked fields first" }
        val built = steps.map { step ->
            val kind = step.kind
            val image = kind.needsImage
            FlowStep(
                kind = kind,
                label = step.label.trim(),
                image = if (image) step.image else null,
                rotation = if (kind.needsRotation) step.rotation else "",
                timeoutMs = if (kind == StepKind.RUN_FLOW) RUN_FLOW_TIMEOUT_MS
                else requireNotNull(parseSeconds(step.seconds)),
                onTimeout = if (kind.canFail && step.skipOnTimeout) OnTimeout.SKIP else OnTimeout.STOP,
                matchThreshold = if (image) requireNotNull(parsePercent(step.matchPercent)) else 0.95,
                waitUntilGone = if (kind == StepKind.TAP_IMAGE || kind == StepKind.TAP_TEXT) step.waitUntilGone else true,
                text = if (kind.needsText) step.text.trim() else "",
                rowText = if (kind == StepKind.TAP_TEXT) step.rowText.trim() else "",
                area = if (kind.reads) step.area else null,
                number = if (kind.needsNumber) requireNotNull(parseWhole(step.number, MAX_MINIMUM)) else 1,
                // Kept while the kind can fail, even with the continue box unticked, so ticking it again shows it.
                skipSteps = if (kind.canFail) parseWhole(step.skipSteps, Flow.MAX_STEPS) ?: 0 else 0,
                flowId = if (kind == StepKind.RUN_FLOW) step.flowId else "",
            )
        }
        return Flow(
            id = id,
            name = name.trim(),
            targetPackage = targetPackage,
            steps = built,
            loops = loops.trim().toInt(),
            maxDurationMs = minutes.trim().toLong() * 60_000L,
        )
    }

    fun add(kind: StepKind) {
        steps += StepDraft.blank(kind)
    }

    fun remove(index: Int) {
        steps.removeAt(index)
    }

    /** Moves a step with its own image. Out-of-range moves are ignored. */
    fun move(index: Int, delta: Int) {
        val target = index + delta
        if (target !in steps.indices) return
        val step = steps.removeAt(index)
        steps.add(target, step)
    }

    fun toJsonString(): String = toJson().toString()

    companion object {
        fun from(flow: Flow) = FlowDraft(
            id = flow.id,
            name = flow.name,
            targetPackage = flow.targetPackage,
            loops = flow.loops.toString(),
            minutes = ((flow.maxDurationMs + 59_999) / 60_000).toString(),
            steps = flow.steps.map { StepDraft.from(it) }.toMutableList(),
        )

        fun fromJson(json: JSONObject): FlowDraft {
            val array = json.getJSONArray("steps")
            return FlowDraft(
                id = json.getString("id"),
                name = json.getString("name"),
                targetPackage = json.getString("targetPackage"),
                loops = json.getString("loops"),
                minutes = json.getString("minutes"),
                steps = MutableList(array.length()) { StepDraft.fromJson(array.getJSONObject(it)) },
            )
        }
    }
}

private fun validName(name: String) = name.isNotEmpty() && name.length <= 120 && name.none { it.isISOControl() }

private fun validLabel(label: String) = label.isNotEmpty() && label.length <= 80 && label.none { it.isISOControl() }

private fun decimal(value: BigDecimal): String = value.stripTrailingZeros().toPlainString()

/** Seconds as typed, converted to milliseconds within the engine's 0.25 to 600 second range. */
internal fun parseSeconds(text: String): Long? {
    val ms = text.trim().toBigDecimalOrNull()?.movePointRight(3)?.setScale(0, RoundingMode.HALF_UP) ?: return null
    return if (ms >= BigDecimal(250) && ms <= BigDecimal(600_000)) ms.toLong() else null
}

/** A match percentage from 80 to 100, returned as the engine's threshold from 0.80 to 1.0. */
internal fun parsePercent(text: String): Double? {
    val value = text.trim().toBigDecimalOrNull() ?: return null
    return if (value >= BigDecimal(80) && value <= BigDecimal(100)) value.toDouble() / 100 else null
}

/** A whole number within [0, max], or null when the text is not one. */
internal fun parseWhole(text: String, max: Int): Int? = text.trim().toIntOrNull()?.takeIf { it in 0..max }

/** The message TextQuery gives for [text], or null when it is usable. */
internal fun queryError(text: String): String? = try {
    TextQuery(text)
    null
} catch (e: IllegalArgumentException) {
    e.message ?: "Check the text"
}

/** Text to look for: CHECK_NUMBER needs the text beside the number, other kinds need a query. */
internal fun textError(kind: StepKind, text: String): String? =
    if (kind == StepKind.CHECK_NUMBER && text.isBlank()) "Write the text next to the number, for example /240"
    else queryError(text)

/** The optional same-row text is only checked when something was typed. */
internal fun rowError(text: String): String? = if (text.isBlank()) null else queryError(text)

/** The message Rotation.parse gives for [text], or null when the rotation is valid. */
internal fun rotationError(text: String): String? = try {
    Rotation.parse(text)
    null
} catch (e: IllegalArgumentException) {
    e.message ?: "Check the rotation"
}

/** A choice in "Where to look". Whole screen is stored as no area at all. */
internal data class AreaChoice(val name: String, val area: NormalizedRect?)

internal val areaChoices = listOf(
    AreaChoice("Whole screen", null),
    AreaChoice("Top half", NormalizedRect(0f, 0f, 1f, 0.5f)),
    AreaChoice("Bottom half", NormalizedRect(0f, 0.5f, 1f, 1f)),
    AreaChoice("Left half", NormalizedRect(0f, 0f, 0.5f, 1f)),
    AreaChoice("Right half", NormalizedRect(0.5f, 0f, 1f, 1f)),
    AreaChoice("Top left", NormalizedRect(0f, 0f, 0.5f, 0.5f)),
    AreaChoice("Top right", NormalizedRect(0.5f, 0f, 1f, 0.5f)),
    AreaChoice("Bottom left", NormalizedRect(0f, 0.5f, 0.5f, 1f)),
    AreaChoice("Bottom right", NormalizedRect(0.5f, 0.5f, 1f, 1f)),
    AreaChoice("Centre", NormalizedRect(0.25f, 0.25f, 0.75f, 0.75f)),
)

/** The name shown for [area]. An area that matches no choice is kept and shown as a custom area. */
internal fun areaName(area: NormalizedRect?): String {
    if (area == null || area == NormalizedRect(0f, 0f, 1f, 1f)) return "Whole screen"
    return areaChoices.firstOrNull { it.area == area }?.name ?: "Custom area"
}

/** Edits one stored flow, identified by [EXTRA_FLOW_ID]. */
class FlowEditActivity : Activity() {
    private lateinit var flowId: String
    private lateinit var draft: FlowDraft
    private lateinit var content: LinearLayout
    private var calibratingStep: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        flowId = intent.getStringExtra(EXTRA_FLOW_ID).orEmpty()
        val stored = FlowStore.flow(this, flowId)
        if (stored == null) {
            Toast.makeText(this, "This flow no longer exists", Toast.LENGTH_LONG).show()
            finish(); return
        }
        draft = savedInstanceState?.getString(DRAFT_STATE)
            ?.let { runCatching { FlowDraft.fromJson(JSONObject(it)) }.getOrNull() }
            ?: FlowDraft.from(stored)
        calibratingStep = savedInstanceState?.getInt(CALIBRATING_STATE, -1)?.takeIf { it >= 0 }
        content = Ui.column(this, 18)
        val root = ScrollView(this).apply {
            setBackgroundColor(Ui.background)
            addView(content)
        }
        setContentView(root)
        Ui.insetRoot(this, root)
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::draft.isInitialized) outState.putString(DRAFT_STATE, draft.toJsonString())
        calibratingStep?.let { outState.putInt(CALIBRATING_STATE, it) }
    }

    override fun onResume() {
        super.onResume()
        reloadImages()
    }

    override fun onPause() {
        // Valid edits are kept without a button press. Invalid text stays in the editor only.
        if (::draft.isInitialized && draft.problems().isEmpty() && FlowStore.flow(this, flowId) != null) {
            runCatching { FlowStore.save(this, draft.toFlow()) }
                .onFailure { Toast.makeText(this, it.message ?: "Could not save the flow", Toast.LENGTH_LONG).show() }
        }
        super.onPause()
    }

    /**
     * Calibration writes images straight into the store. Take them only for the step that was
     * sent there (and the tap right after it, which may share the image): the draft can hold
     * unsaved reordering, so other stored positions may belong to different steps.
     */
    private fun reloadImages() {
        if (!::draft.isInitialized) return
        val index = calibratingStep ?: return
        calibratingStep = null
        val stored = FlowStore.flow(this, flowId) ?: return
        if (stored.steps.map { it.kind } != draft.steps.map { it.kind }) return
        for (position in index..minOf(index + 1, draft.steps.lastIndex)) {
            draft.steps[position].image = stored.steps[position].image
        }
        render()
    }

    private fun render() {
        content.removeAllViews()
        content.addView(Ui.label(this, "Edit flow", 24f, bold = true))
        content.addView(Ui.label(
            this,
            "Valid changes are saved when you leave this screen. Save shows anything still missing.",
            14f, Ui.muted,
        ))
        addField(content, "Flow name", draft.name, description = "Flow name") { draft.name = it }
        addField(content, "Loops (1-500)", draft.loops, InputType.TYPE_CLASS_NUMBER, description = "Loops") {
            draft.loops = it
        }
        addField(content, "Time limit in minutes (1-240)", draft.minutes, InputType.TYPE_CLASS_NUMBER,
            description = "Time limit in minutes") { draft.minutes = it }
        draft.steps.forEachIndexed { index, step -> content.addView(stepPanel(index, step)) }
        content.addView(Ui.button(this, "Add step") { chooseKind() })
        content.addView(Ui.button(this, "Save", true) { save() })
    }

    /** Shows only the fields that apply to the step's kind. */
    private fun stepPanel(index: Int, step: StepDraft): View {
        val number = index + 1
        val kind = step.kind
        val panel = Ui.panel(this)
        panel.addView(Ui.label(this, "$number. ${kind.title}", 18f, Ui.accent, bold = true))
        addField(panel, "Label", step.label, description = "Step $number label") { step.label = it }

        if (kind.needsImage) {
            panel.addView(Ui.label(
                this, if (step.image != null) "Image: set" else "Image: not set", 14f, Ui.muted,
            ))
            panel.addView(Ui.button(this, "Select image") { selectImage(index) })
        }
        if (kind.needsText) {
            val hint = if (kind == StepKind.CHECK_NUMBER) "Text next to the number, e.g. /240"
            else "Separate languages with |, e.g. Claim|领取"
            val error = Ui.label(this, textError(kind, step.text).orEmpty(), 13f, Ui.warning)
            addField(panel, "Text to look for", step.text, hintText = hint, description = "Step $number text") {
                step.text = it
                error.text = textError(kind, it).orEmpty()
            }
            panel.addView(error)
        }
        if (kind == StepKind.TAP_TEXT) {
            val error = Ui.label(this, rowError(step.rowText).orEmpty(), 13f, Ui.warning)
            addField(panel, "On the same row as (optional)", step.rowText, description = "Step $number same row") {
                step.rowText = it
                error.text = rowError(it).orEmpty()
            }
            panel.addView(error)
        }
        if (kind.reads) {
            panel.addView(Ui.label(this, "Looking at: ${areaName(step.area)}", 13f, Ui.muted))
            panel.addView(Ui.button(this, "Where to look") { chooseArea(index) })
        }
        if (kind == StepKind.RUN_FLOW) {
            panel.addView(Ui.label(this, "Flow to run", 13f, Ui.muted))
            val chosen = FlowStore.flows(this).firstOrNull { it.id == step.flowId }?.name ?: "Choose flow"
            panel.addView(Ui.button(this, chosen) { chooseFlow(index) })
        }
        if (kind.needsRotation) {
            panel.addView(Ui.label(
                this,
                "Example: attack*4, skill?, char2, wait 300, hold attack 700, look right 20, move forward 1500",
                13f, Ui.muted,
            ))
            val error = Ui.label(this, rotationError(step.rotation).orEmpty(), 13f, Ui.warning)
            addField(panel, "Rotation", step.rotation, multiline = true, description = "Step $number rotation") {
                step.rotation = it
                error.text = rotationError(it).orEmpty()
            }
            panel.addView(error)
            panel.addView(Ui.button(this, "Build from team") { buildTeam(index) })
        }
        if (kind.needsNumber) {
            addField(panel, "Minimum", step.number, InputType.TYPE_CLASS_NUMBER,
                hintText = "0 to $MAX_MINIMUM", description = "Step $number minimum") { step.number = it }
        }
        if (kind != StepKind.RUN_FLOW) {
            val seconds = if (kind == StepKind.PAUSE) "Pause length in seconds" else "Time limit in seconds"
            addField(panel, seconds, step.seconds, DECIMAL, description = "Step $number seconds") { step.seconds = it }
        }
        if (kind.needsImage) {
            addField(panel, "Match percentage (80-100)", step.matchPercent, DECIMAL,
                description = "Step $number match percentage") { step.matchPercent = it }
        }
        if (kind.canFail) {
            val continueText = if (kind == StepKind.RUN_FLOW) "If that flow stops early, continue with the next step"
            else "If not seen in time, continue with the next step"
            panel.addView(checkBox(continueText, step.skipOnTimeout) {
                step.skipOnTimeout = it
                render()
            })
            if (step.skipOnTimeout) {
                addField(panel, "Steps to skip as well (0-40)", step.skipSteps, InputType.TYPE_CLASS_NUMBER,
                    description = "Step $number steps to skip") { step.skipSteps = it }
            }
        }
        if (kind == StepKind.TAP_IMAGE || kind == StepKind.TAP_TEXT) {
            panel.addView(checkBox("Wait for it to disappear after the tap", step.waitUntilGone) {
                step.waitUntilGone = it
            })
        }
        panel.addView(Ui.row(
            this,
            Ui.button(this, "Up") { move(index, -1) }.apply { isEnabled = index > 0 },
            Ui.button(this, "Down") { move(index, 1) }.apply { isEnabled = index < draft.steps.lastIndex },
            Ui.button(this, "Remove") { draft.remove(index); render() },
        ))
        return panel
    }

    private fun addField(
        parent: LinearLayout,
        title: String,
        value: String,
        type: Int = InputType.TYPE_CLASS_TEXT,
        multiline: Boolean = false,
        hintText: String? = null,
        description: String = title,
        onChange: (String) -> Unit,
    ) {
        parent.addView(Ui.label(this, title, 13f, Ui.muted))
        parent.addView(EditText(this).apply {
            setText(value)
            setTextColor(Ui.text)
            contentDescription = description
            if (hintText != null) hint = hintText
            inputType = if (multiline) type or InputType.TYPE_TEXT_FLAG_MULTI_LINE else type
            setSingleLine(!multiline)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) = onChange(s?.toString().orEmpty())
            })
        })
    }

    private fun checkBox(text: String, checked: Boolean, onChange: (Boolean) -> Unit) = CheckBox(this).apply {
        this.text = text
        setTextColor(Ui.text)
        isChecked = checked
        setOnCheckedChangeListener { _, value -> onChange(value) }
    }

    private fun move(index: Int, delta: Int) {
        draft.move(index, delta)
        render()
    }

    private fun chooseKind() {
        if (draft.steps.size >= Flow.MAX_STEPS) {
            Toast.makeText(this, "A flow may contain at most ${Flow.MAX_STEPS} steps", Toast.LENGTH_LONG).show()
            return
        }
        val kinds = StepKind.entries
        AlertDialog.Builder(this)
            .setTitle("Add step")
            .setItems(kinds.map { it.title }.toTypedArray()) { _, which ->
                draft.add(kinds[which])
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun chooseArea(index: Int) {
        AlertDialog.Builder(this)
            .setTitle("Where to look")
            .setItems(areaChoices.map { it.name }.toTypedArray()) { _, which ->
                draft.steps[index].area = areaChoices[which].area
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun chooseFlow(index: Int) {
        val options = FlowStore.flows(this).filter { it.id != flowId && it.targetPackage == draft.targetPackage }
        if (options.isEmpty()) {
            showMessage("No other flows", "Save another flow for this game first, then choose it here.")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Run which flow?")
            .setItems(options.map { it.name }.toTypedArray()) { _, which ->
                draft.steps[index].flowId = options[which].id
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun buildTeam(index: Int) {
        val characters = teamCharacters()
        if (characters.isEmpty()) {
            showMessage("No characters yet", "There are no character rotations to build from yet. Type the rotation instead.")
            return
        }
        if (draft.steps[index].rotation.isBlank()) {
            pickTeam(characters, emptyList()) { applyTeam(index, it) }
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Replace the rotation?")
            .setMessage("The rotation field already has text. Building from a team replaces it.")
            .setPositiveButton("Replace") { _, _ -> pickTeam(characters, emptyList()) { applyTeam(index, it) } }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun applyTeam(index: Int, chosen: List<CharacterRotation>) {
        if (chosen.isEmpty()) return
        draft.steps[index].rotation = CharacterRotations.team(chosen)
        render()
    }

    /** One dialog per team member, up to three. "Done" ends the choice early. */
    private fun pickTeam(
        available: List<CharacterRotation>,
        chosen: List<CharacterRotation>,
        onDone: (List<CharacterRotation>) -> Unit,
    ) {
        if (chosen.size == 3 || available.isEmpty()) {
            onDone(chosen)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Team slot ${chosen.size + 1}")
            .setItems(available.map { it.name }.toTypedArray()) { _, which ->
                pickTeam(
                    available.filterIndexed { i, _ -> i != which },
                    chosen + available[which],
                    onDone,
                )
            }
            .apply { if (chosen.isNotEmpty()) setPositiveButton("Done") { _, _ -> onDone(chosen) } }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun save() {
        val problems = draft.problems()
        if (problems.isNotEmpty()) {
            showMessage("Not saved. Fix these first", problems.joinToString("\n"))
            return
        }
        val flow = draft.toFlow()
        FlowStore.save(this, flow)
        val warnings = flow.problems(FlowStore.layout(this), FlowStore.flows(this))
        if (warnings.isEmpty()) {
            Toast.makeText(this, "Flow saved", Toast.LENGTH_SHORT).show()
            finish()
        } else {
            showMessage("Saved. Still to fix before it can run", warnings.joinToString("\n"))
        }
    }

    private fun selectImage(index: Int) {
        val problems = draft.problems()
        if (problems.isNotEmpty()) {
            showMessage("Not saved. Fix these first", problems.joinToString("\n"))
            return
        }
        FlowStore.save(this, draft.toFlow())
        val frame = SessionController.latestFrame
        if (frame == null || frame.sourcePackage != draft.targetPackage) {
            showMessage(
                "Open the game screen",
                "Open the game screen that shows this step, keep the capture running, then come back and tap Select image.",
            )
            return
        }
        CalibrationActivity.pendingFrame = frame
        calibratingStep = index
        startActivity(CalibrationActivity.stepIntent(this, flowId, index))
    }

    private fun showMessage(title: String, message: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK", null).show()
    }

    companion object {
        const val EXTRA_FLOW_ID = "flow_id"
        private const val DRAFT_STATE = "draft"
        private const val CALIBRATING_STATE = "calibrating_step"
        private const val DECIMAL = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL

        /** Characters offered by "Build from team". Tests replace this; the app uses the built-in list. */
        internal var teamCharacters: () -> List<CharacterRotation> = { CharacterRotations.all }

        fun intent(context: Context, flowId: String): Intent =
            Intent(context, FlowEditActivity::class.java).putExtra(EXTRA_FLOW_ID, flowId)
    }
}
