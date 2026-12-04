package com.jh.wuwa

import android.app.Activity
import android.content.res.Configuration
import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.jh.wuwa.core.DomainCue
import com.jh.wuwa.core.NormalizedRect
import com.jh.wuwa.runtime.CapturedFrame

class DomainCalibrationActivity : Activity() {
    private var textRegion: NormalizedRect? = null
    private lateinit var selection: SelectionView
    private lateinit var label: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val stage = DomainStage.values().find { it.name == intent.getStringExtra("stage") }
        val target = intent.getStringExtra("target")
        val frame = pendingFrame
        if (stage == null || target == null || frame == null || frame.sourcePackage != target) {
            message("Open the game and capture this stage again."); finish(); return
        }
        val store = DomainProfileStore(this, target)
        val previous = store.read(stage)
        val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val page = Ui.column(this, 12).apply {
            setBackgroundColor(Ui.background)
            if (wide) orientation = LinearLayout.HORIZONTAL
        }
        val options = Ui.column(this, 8)
        options.addView(Ui.label(this, stage.title, 22f, bold = true))
        options.addView(Ui.label(this, stage.guide, 14f, Ui.muted))
        label = EditText(this).apply {
            setSingleLine(true); setTextColor(Ui.text); setHintTextColor(Ui.muted)
            hint = "Exact English text"; contentDescription = hint
            filters = arrayOf(android.text.InputFilter.LengthFilter(120))
            setText(savedInstanceState?.getString("label") ?: previous?.cue?.text.orEmpty())
        }
        options.addView(label)
        selection = SelectionView(this, frame.bitmap)
        selection.contentDescription = "Captured game screen. Drag a box around the text or control."
        fun readRect(key: String): NormalizedRect? = savedInstanceState?.getFloatArray(key)?.let {
            if (it.size != 4) null else runCatching { NormalizedRect(it[0], it[1], it[2], it[3]) }.getOrNull()
        }
        textRegion = readRect("textBox")
        selection.selection = readRect("selection")
        val instruction = Ui.label(this, "", 14f, Ui.accent)
        options.addView(instruction)
        fun prompt() {
            instruction.text = if (textRegion == null) "Drag a box around the complete text line, then tap Use text area."
                else if (stage.action == null) "Text area selected. Save this observation."
                else "Drag a box over the ${stage.action}. Its centre is the tap point. If the text is the button, drag over it again."
        }
        options.addView(Ui.button(this, "Use text area") {
            val selected = selection.selection ?: return@button message("Drag a box around the text first.")
            if (label.text.isBlank()) return@button message("Enter the whole text line.")
            textRegion = selected
            if (stage.action != null) selection.selection = null
            prompt()
        })
        options.addView(Ui.button(this, "Save stage", true) {
            val region = textRegion ?: return@button message("Choose Use text area first.")
            val tap = if (stage.action == null) region.center else selection.selection?.center
                ?: return@button message("Drag over the ${stage.action} to set its tap point.")
            runCatching {
                val cue = DomainCue(label.text.toString().trim(), region, tap)
                store.save(stage, SavedDomainCue(cue, frame.gray.width, frame.gray.height,
                    frame.displayWidth, frame.displayHeight, frame.rotation))
            }.onSuccess { message("Stage saved"); finish() }
                .onFailure { message(it.message ?: "Check the text and selected area.") }
        })
        prompt()
        val controls = ScrollView(this).apply { addView(options) }
        page.addView(selection, if (wide) LinearLayout.LayoutParams(0, -1, 0.61f) else LinearLayout.LayoutParams(-1, 0, 0.52f))
        page.addView(controls, if (wide) LinearLayout.LayoutParams(0, -1, 0.39f) else LinearLayout.LayoutParams(-1, 0, 0.48f))
        setContentView(page); Ui.insetRoot(this, page)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::label.isInitialized) outState.putString("label", label.text.toString())
        fun save(key: String, rect: NormalizedRect?) {
            rect?.let { outState.putFloatArray(key, floatArrayOf(it.left, it.top, it.right, it.bottom)) }
        }
        save("textBox", textRegion)
        if (::selection.isInitialized) save("selection", selection.selection)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) pendingFrame = null
        super.onDestroy()
    }

    private fun message(text: String) { Toast.makeText(this, text, Toast.LENGTH_LONG).show() }

    companion object { internal var pendingFrame: CapturedFrame? = null }
}
