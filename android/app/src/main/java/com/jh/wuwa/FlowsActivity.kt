package com.jh.wuwa

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import com.jh.wuwa.core.ControlLayout
import com.jh.wuwa.core.Flow
import com.jh.wuwa.core.FlowPreset
import com.jh.wuwa.core.FlowPresets
import com.jh.wuwa.core.FlowProgram
import com.jh.wuwa.core.FlowStep
import com.jh.wuwa.core.GameControl
import java.io.ByteArrayOutputStream
import java.util.UUID

/** The first page: saved flows and starters on the left; the chosen one with its actions on the right. */
class FlowsActivity : ShellActivity() {
    private lateinit var list: LinearLayout
    private lateinit var details: LinearLayout
    /** The id of the chosen flow, or the key of the chosen starter. */
    private var chosen: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        list = Ui.column(this)
        details = Ui.column(this)
        setPage(Page.TASKS, twoPanes(ScrollView(this).apply { addView(list) }, ScrollView(this).apply { addView(details) }))
    }

    override fun onResume() {
        super.onResume()
        rebuildLists()
    }

    private fun rebuildLists() {
        val flows = FlowStore.flows(this)
        if (flows.none { it.id == chosen } && FlowPresets.all.none { it.key == chosen }) {
            chosen = flows.firstOrNull()?.id ?: FlowPresets.all.firstOrNull()?.key
        }
        list.removeAllViews()
        list.addView(Ui.panel(this).apply {
            addView(heading("Your flows", R.drawable.task_category_onetime, flows.size))
            if (flows.isEmpty()) addView(Ui.label(context, "No flows yet. Add a starter below or make a new empty flow.", 13f, Ui.muted))
            flows.forEach { flow ->
                val loops = if (flow.loops == 1) "1 loop" else "${flow.loops} loops"
                addView(row(flow.id, flow.name, "${flow.steps.size} ${if (flow.steps.size == 1) "step" else "steps"}  ·  $loops", icon(flow.name)) { run(flow) })
            }
            addView(Ui.button(context, "New empty flow") {
                addFlow("New flow added") { Flow(newId(), "New flow", RoutineStore.target(context), emptyList()) }
            })
            addView(Ui.row(context, Ui.button(context, "Export flows") { exportFlows() }, Ui.button(context, "Import flows") { importFlows() }))
            addView(Ui.label(context, "Import replaces flows with the same id and the control positions. Reinstalling the app clears both, so export first.", 12f, Ui.muted))
        })
        list.addView(Ui.panel(this).apply {
            addView(heading("Starters", R.drawable.task_category_all, FlowPresets.all.size))
            FlowPresets.all.forEach { addView(row(it.key, it.title, it.description, icon(it.title), null)) }
        })
        showDetails(flows)
    }

    private fun heading(title: String, icon: Int, count: Int) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        val gap = Ui.dp(context, 8)
        setPadding(0, 0, 0, gap)
        addView(Ui.icon(context, icon, 20, Ui.accent))
        addView(Ui.label(context, title, 15f, bold = true).apply { setPadding(gap, 0, gap, 0) })
        addView(Ui.label(context, count.toString(), 12f, Ui.muted).apply {
            background = Ui.rounded(context, Ui.raised, 6)
            setPadding(gap, 0, gap, 0)
        })
    }

    /** One entry of a list. With [play] it can be started right from the list. */
    private fun row(id: String, title: String, hint: String, icon: Int, play: (() -> Unit)?) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        val gap = Ui.dp(context, 8)
        setPadding(gap, gap, gap, gap)
        background = if (id == chosen) Ui.touchable(context, Ui.selected, stroke = Ui.primary) else Ui.touchable(context, Ui.surface)
        addView(Ui.icon(context, icon, 28, ICON))
        val words = Ui.column(context)
        words.addView(Ui.label(context, title, 14f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        words.addView(Ui.label(context, hint, 12f, Ui.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = gap; marginEnd = gap })
        play?.let { action ->
            addView(Ui.label(context, "▶", 14f).apply {
                gravity = Gravity.CENTER
                background = Ui.touchable(context, Ui.raised, stroke = Ui.border)
                contentDescription = "Run $title"
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(Ui.dp(context, 44), Ui.dp(context, 40)))
        }
        setOnClickListener { chosen = id; rebuildLists() }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = gap / 4 }
    }

    /** Copies keep their icon, because their name still starts with the starter's name. */
    private fun icon(name: String): Int = when (FlowPresets.all.firstOrNull { name.startsWith(it.title) }?.key) {
        "domain", "daily-forgery", "forgery-fights" -> R.drawable.task_forgery
        "tacet" -> R.drawable.task_tacet
        "boss-echo" -> R.drawable.task_boss
        "nightmare-nest", "discord-nest" -> R.drawable.task_nightmare
        "guidebook-travel", "fast-travel" -> R.drawable.task_fast_travel
        "daily", "daily-routine" -> R.drawable.task_daily
        "battle-pass", "mail-claim" -> R.drawable.task_category_daily
        "auto-pick" -> R.drawable.task_pickup
        "auto-combat" -> R.drawable.task_combat
        "merge-echo" -> R.drawable.task_category_echo
        "enhance-echo" -> R.drawable.task_echo_upgrade
        "switch-account" -> R.drawable.task_multi_account
        "map-position" -> R.drawable.task_map
        "login", "close-menus", "leave-challenge" -> R.drawable.task_settings
        else -> R.drawable.task_category_onetime
    }

    private fun showDetails(flows: List<Flow>) {
        details.removeAllViews()
        val flow = flows.firstOrNull { it.id == chosen }
        val preset = FlowPresets.all.firstOrNull { it.key == chosen }
        val layout = FlowStore.layout(this)
        if (flow != null) details.addView(flowPanel(flow, layout, flows))
        else if (preset != null) details.addView(starterPanel(preset))
        details.addView(stepsPanel(flow?.steps ?: preset?.steps.orEmpty()))
        val placed = GameControl.entries.count { layout?.points?.containsKey(it) == true }
        details.addView(Ui.panel(this).apply {
            addView(Ui.setting(
                context, "Game controls", "$placed of ${GameControl.entries.size} controls placed",
                Ui.button(context, "Set game controls") { openControls() },
            ))
        })
    }

    private fun flowPanel(flow: Flow, layout: ControlLayout?, library: List<Flow>) = Ui.panel(this).apply {
        addView(Ui.label(context, flow.name, 19f, bold = true))
        val problems = flow.problems(layout, library)
        if (problems.isEmpty()) addView(Ui.label(context, "Ready to run", 13f, Ui.accent))
        else addView(Ui.label(context, "Still missing\n" + missingText(problems), 13f, Ui.warning))
        addView(Ui.button(context, "Run", true) { run(flow) })
        addView(Ui.row(
            context,
            Ui.button(context, "Edit") { startActivity(FlowEditActivity.intent(context, flow.id)) },
            Ui.button(context, "Copy") {
                addFlow("Copied ${flow.name}") { flow.copy(id = newId(), name = "${flow.name} copy".take(120)) }
            },
            Ui.button(context, "Delete") { confirmDelete(flow) },
        ))
    }

    private fun starterPanel(preset: FlowPreset) = Ui.panel(this).apply {
        addView(Ui.label(context, preset.title, 19f, bold = true))
        addView(Ui.label(context, preset.description, 13f, Ui.muted))
        addView(Ui.button(context, "Add", true) {
            addFlows("Added ${preset.title}") { preset.createAll(RoutineStore.target(context), ::newId) }
        })
    }

    private fun stepsPanel(steps: List<FlowStep>) = Ui.panel(this).apply {
        addView(Ui.label(context, "Steps", 15f, bold = true))
        steps.forEachIndexed { index, step ->
            addView(Ui.setting(context, "${index + 1}. ${step.label.ifBlank { step.kind.title }}", "", Ui.label(context, step.kind.title, 12f, Ui.muted)))
        }
    }

    private fun missingText(problems: List<String>): String {
        val shown = problems.take(3).joinToString("\n") { "• $it" }
        val more = problems.size - 3
        return if (more > 0) "$shown\nand $more more" else shown
    }

    private fun run(flow: Flow) {
        val layout = FlowStore.layout(this)
        val library = FlowStore.flows(this)
        val problems = flow.problems(layout, library)
        if (problems.isNotEmpty()) return showError("Finish this flow first:\n" + missingText(problems))
        if (flow.targetPackage != RoutineStore.target(this)) {
            return showError("This flow belongs to a different game package. Select that package in Settings first.")
        }
        val program = runCatching { FlowProgram(flow, layout, library) }
            .getOrElse { return showError(it.message ?: "This flow cannot run yet") }
        launch(program)
    }

    private fun addFlow(message: String, make: () -> Flow) = addFlows(message) { listOf(make()) }

    private fun addFlows(message: String, make: () -> List<Flow>) {
        runCatching { make().onEach { FlowStore.save(this, it) } }
            .onSuccess { chosen = it.first().id; toast(message) }
            .onFailure { showError(it.message ?: "Could not save the flow") }
        rebuildLists()
    }

    private fun confirmDelete(flow: Flow) {
        AlertDialog.Builder(this)
            .setTitle("Delete flow?")
            .setMessage("\"${flow.name}\" will be removed from this phone. This cannot be undone.")
            .setPositiveButton("Delete") { _, _ ->
                runCatching { FlowStore.delete(this, flow.id) }
                    .onSuccess { toast("Flow deleted") }
                    .onFailure { showError(it.message ?: "Could not delete the flow") }
                rebuildLists()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun exportFlows() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "jh-wuwa-flows.json")
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_EXPORT)
    }

    private fun importFlows() {
        // Many file providers do not report .json as JSON, which would grey the backup out.
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_IMPORT)
    }

    @Deprecated("Activity result API retained to avoid a runtime UI dependency")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQUEST_EXPORT -> runCatching {
                contentResolver.openOutputStream(uri, "wt")?.use {
                    it.write(FlowStore.exportJson(this).toByteArray(Charsets.UTF_8))
                } ?: error("The file could not be opened")
            }.onSuccess { toast("Flows exported") }
                .onFailure { showError(it.message ?: "Could not export flows") }
            REQUEST_IMPORT -> runCatching {
                FlowStore.importJson(this, readLimited(uri).toString(Charsets.UTF_8))
            }.onSuccess { count ->
                toast("Imported $count flow${if (count == 1) "" else "s"}")
                rebuildLists()
            }.onFailure { showError("Import failed. ${it.message ?: "The file is not a flow backup."}") }
        }
    }

    private fun readLimited(uri: Uri): ByteArray {
        val input = contentResolver.openInputStream(uri) ?: error("The file could not be opened")
        input.use { stream ->
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            while (true) {
                val read = stream.read(chunk)
                if (read < 0) break
                if (out.size() + read > MAX_IMPORT_BYTES) error("This file is larger than 4 MB")
                out.write(chunk, 0, read)
            }
            return out.toByteArray()
        }
    }

    private fun newId(): String = UUID.randomUUID().toString()

    private companion object {
        /** The blue of the desktop task icons. */
        val ICON = android.graphics.Color.rgb(137, 190, 240)
        const val REQUEST_EXPORT = 21
        const val REQUEST_IMPORT = 22
        const val MAX_IMPORT_BYTES = 4 * 1024 * 1024
    }
}
