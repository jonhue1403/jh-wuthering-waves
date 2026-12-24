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
import com.jh.wuwa.core.Flow
import com.jh.wuwa.core.FlowStep
import com.jh.wuwa.core.OnTimeout
import com.jh.wuwa.core.Rotation
import com.jh.wuwa.core.StepKind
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
            val where = "Step ${index + 1} (${step.kind.title})"
            if (!validLabel(step.label.trim())) add(EditProblem("$where, label", "Use 1 to 80 characters"))
            if (parseSeconds(step.seconds) == null) {
                add(EditProblem("$where, seconds", "Enter a number from 0.25 to 600"))
            }
            if (step.kind.needsRotation && step.rotation.length > 2000) {
                add(EditProblem("$where, rotation", "Use at most 2000 characters"))
            }
            if (step.kind.needsImage && parsePercent(step.matchPercent) == null) {
                add(EditProblem("$where, match percentage", "Enter a number from 80 to 100"))
            }
        }
    }

    /** Builds the stored flow. Only call this when [problems] is empty. */
    fun toFlow(): Flow {
        require(problems().isEmpty()) { "Fix the marked fields first" }
        val built = steps.map { step ->
            val image = step.kind.needsImage
            FlowStep(
                kind = step.kind,
                label = step.label.trim(),
                image = if (image) step.image else null,
                rotation = if (step.kind.needsRotation) step.rotation else "",
                timeoutMs = requireNotNull(parseSeconds(step.seconds)),
                onTimeout = if (image && step.skipOnTimeout) OnTimeout.SKIP else OnTimeout.STOP,
                matchThreshold = if (image) requireNotNull(parsePercent(step.matchPercent)) else 0.95,
                waitUntilGone = step.kind != StepKind.TAP_IMAGE || step.waitUntilGone,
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

/** The message Rotation.parse gives for [text], or null when the rotation is valid. */
internal fun rotationError(text: String): String? = try {
    Rotation.parse(text)
    null
} catch (e: IllegalArgumentException) {
    e.message ?: "Check the rotation"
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

    private fun stepPanel(index: Int, step: StepDraft): View {
        val number = index + 1
        val panel = Ui.panel(this)
        panel.addView(Ui.label(this, "$number. ${step.kind.title}", 18f, Ui.accent, bold = true))
        addField(panel, "Label", step.label, description = "Step $number label") { step.label = it }

        if (step.kind.needsImage) {
            panel.addView(Ui.label(
                this, if (step.image != null) "Image: set" else "Image: not set", 14f, Ui.muted,
            ))
            panel.addView(Ui.button(this, "Select image") { selectImage(index) })
        }
        if (step.kind.needsRotation) {
            panel.addView(Ui.label(
                this, "Example: attack*4, skill, char2, wait 300, hold attack 700, move forward 1500", 13f, Ui.muted,
            ))
            val error = Ui.label(this, rotationError(step.rotation).orEmpty(), 13f, Ui.warning)
            addField(panel, "Rotation", step.rotation, multiline = true, description = "Step $number rotation") {
                step.rotation = it
                error.text = rotationError(it).orEmpty()
            }
            panel.addView(error)
        }
        val seconds = if (step.kind == StepKind.PAUSE) "Pause length in seconds" else "Time limit in seconds"
        addField(panel, seconds, step.seconds, DECIMAL, description = "Step $number seconds") { step.seconds = it }
        if (step.kind.needsImage) {
            addField(panel, "Match percentage (80-100)", step.matchPercent, DECIMAL,
                description = "Step $number match percentage") { step.matchPercent = it }
            panel.addView(checkBox("If not seen in time, continue with the next step", step.skipOnTimeout) {
                step.skipOnTimeout = it
            })
        }
        if (step.kind == StepKind.TAP_IMAGE) {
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
        description: String = title,
        onChange: (String) -> Unit,
    ) {
        parent.addView(Ui.label(this, title, 13f, Ui.muted))
        parent.addView(EditText(this).apply {
            setText(value)
            setTextColor(Ui.text)
            contentDescription = description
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

        fun intent(context: Context, flowId: String): Intent =
            Intent(context, FlowEditActivity::class.java).putExtra(EXTRA_FLOW_ID, flowId)
    }
}
