package com.jh.wuwa

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.jh.wuwa.core.ControlLayout
import com.jh.wuwa.core.Flow
import com.jh.wuwa.core.FlowPreset
import com.jh.wuwa.core.FlowPresets
import com.jh.wuwa.core.FlowProgram
import com.jh.wuwa.core.GameControl
import com.jh.wuwa.runtime.SessionController
import java.io.ByteArrayOutputStream
import java.util.UUID

/** Lists saved flows and starters; runs, edits, backs up and restores them. */
class FlowsActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var metrics: TextView
    private lateinit var controlSummary: TextView
    private lateinit var flowList: LinearLayout
    private lateinit var starterList: LinearLayout
    private val listener: () -> Unit = { refreshSession() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SessionController.configure(this, RoutineStore.target(this))
        val scroll = ScrollView(this).apply { setBackgroundColor(Ui.background); isFillViewport = true }
        val page = Ui.column(this, 22)
        scroll.addView(page)
        page.addView(Ui.label(this, "JH  /  WUWA MOBILE", 12f, Ui.accent, true))
        Ui.gap(page, 14)
        page.addView(Ui.label(this, "Automations", 30f, bold = true))
        Ui.gap(page, 8)
        page.addView(Ui.label(this, "Flows run only the steps you set up. No game result is checked.", color = Ui.muted))
        Ui.gap(page, 18)

        val session = Ui.panel(this)
        session.addView(Ui.label(this, "SESSION", 11f, Ui.accent, true))
        status = Ui.label(this, "", 19f, bold = true)
        metrics = Ui.label(this, "", 13f, Ui.muted)
        session.addView(status); Ui.gap(session, 8); session.addView(metrics)
        session.addView(Ui.button(this, "Stop") { SessionController.stopRoutine() })
        page.addView(session)

        val controls = Ui.panel(this)
        controls.addView(Ui.label(this, "Game controls", 19f, bold = true))
        controlSummary = Ui.label(this, "", 14f, Ui.muted)
        controls.addView(controlSummary)
        controls.addView(Ui.button(this, "Set game controls") { openControls() })
        page.addView(controls)

        page.addView(Ui.label(this, "Your flows", 19f, bold = true))
        Ui.gap(page, 8)
        flowList = Ui.column(this)
        page.addView(flowList)
        Ui.gap(page, 6)

        page.addView(Ui.label(this, "Starters", 19f, bold = true))
        Ui.gap(page, 8)
        starterList = Ui.column(this)
        page.addView(starterList)
        page.addView(Ui.button(this, "New empty flow") {
            addFlow("New flow added") { Flow(newId(), "New flow", RoutineStore.target(this), emptyList()) }
        })
        Ui.gap(page, 6)

        val backup = Ui.panel(this)
        backup.addView(Ui.label(this, "Backup", 19f, bold = true))
        backup.addView(Ui.label(this, "Export saves every flow and control position to a file. Import replaces flows with the same id. Reinstalling the app clears local data.", 14f, Ui.muted))
        backup.addView(Ui.button(this, "Export flows") { exportFlows() })
        backup.addView(Ui.button(this, "Import flows") { importFlows() })
        page.addView(backup)
        Ui.gap(page, 20)
        setContentView(scroll)
        Ui.insetRoot(this, scroll)
    }

    override fun onResume() {
        super.onResume()
        SessionController.addListener(listener)
        refreshSession()
        rebuildLists()
    }

    override fun onPause() {
        SessionController.removeListener(listener)
        super.onPause()
    }

    private fun refreshSession() {
        if (!::status.isInitialized) return
        val s = SessionController.snapshot
        status.text = s.status
        metrics.text = "Capture ${if (s.captureActive) "on" else "off"}  ·  ${s.frameCount} frames  ·  ${s.taps} taps\n" +
            "Touch control ${if (s.accessibilityConnected) "connected" else "not connected"}"
    }

    private fun rebuildLists() {
        val layout = FlowStore.layout(this)
        val placed = GameControl.entries.count { layout?.points?.containsKey(it) == true }
        controlSummary.text = "$placed of ${GameControl.entries.size} controls placed"

        flowList.removeAllViews()
        val flows = FlowStore.flows(this)
        if (flows.isEmpty()) flowList.addView(Ui.label(this, "No flows yet. Add a starter below or make a new empty flow.", 14f, Ui.muted))
        flows.forEach { flowList.addView(flowPanel(it, layout, flows)) }

        starterList.removeAllViews()
        if (FlowPresets.all.isEmpty()) starterList.addView(Ui.label(this, "No starters yet.", 14f, Ui.muted))
        FlowPresets.all.forEach { starterList.addView(starterPanel(it)) }
    }

    private fun flowPanel(flow: Flow, layout: ControlLayout?, library: List<Flow>): LinearLayout {
        val panel = Ui.panel(this)
        panel.addView(Ui.label(this, flow.name, 19f, bold = true))
        val loops = if (flow.loops == 1) "1 loop" else "${flow.loops} loops"
        panel.addView(Ui.label(this, "${flow.steps.size} steps  ·  $loops", 13f, Ui.muted))
        val problems = flow.problems(layout, library)
        if (problems.isEmpty()) {
            panel.addView(Ui.label(this, "Ready to run", 14f, Ui.accent))
        } else {
            panel.addView(Ui.label(this, "Still missing\n" + missingText(problems), 14f, Ui.warning))
        }
        panel.addView(Ui.button(this, "Run", true) { run(flow) })
        panel.addView(Ui.row(
            this,
            Ui.button(this, "Edit") { startActivity(FlowEditActivity.intent(this, flow.id)) },
            Ui.button(this, "Copy") {
                addFlow("Copied ${flow.name}") { flow.copy(id = newId(), name = "${flow.name} copy".take(120)) }
            },
            Ui.button(this, "Delete") { confirmDelete(flow) },
        ))
        return panel
    }

    private fun starterPanel(preset: FlowPreset): LinearLayout {
        val panel = Ui.panel(this)
        panel.addView(Ui.label(this, preset.title, 17f, bold = true))
        panel.addView(Ui.label(this, preset.description, 14f, Ui.muted))
        panel.addView(Ui.button(this, "Add") {
            addFlows("Added ${preset.title}") { preset.createAll(RoutineStore.target(this), ::newId) }
        })
        return panel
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
            return showError("This flow belongs to a different game package. Select that package on the main screen first.")
        }
        if (!SessionController.snapshot.captureActive) return showError("Start screen capture before running a flow")
        if (!SessionController.snapshot.accessibilityConnected) return showError("Enable touch control first")
        val launch = packageManager.getLaunchIntentForPackage(flow.targetPackage)
            ?: return showError("The selected game is not installed or cannot be opened")
        val program = runCatching { FlowProgram(flow, layout, library) }
            .getOrElse { return showError(it.message ?: "This flow cannot run yet") }
        SessionController.startRoutine(this, program)
        runCatching { startActivity(launch) }.onFailure {
            SessionController.stopRoutine("Game could not be opened")
            showError("The game could not be opened")
        }
    }

    private fun openControls() {
        val frame = SessionController.latestFrame
        if (frame == null || frame.sourcePackage != RoutineStore.target(this)) {
            return showError("Start capture and open your selected game first. Return here after its menu is visible.")
        }
        ControlsActivity.pendingFrame = frame
        startActivity(Intent(this, ControlsActivity::class.java))
    }

    private fun addFlow(message: String, make: () -> Flow) = addFlows(message) { listOf(make()) }

    private fun addFlows(message: String, make: () -> List<Flow>) {
        runCatching { make().forEach { FlowStore.save(this, it) } }
            .onSuccess { toast(message) }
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

    @Deprecated("Activity result API retained to match MainActivity")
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
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    private fun showError(message: String) { AlertDialog.Builder(this).setTitle("One more step").setMessage(message).setPositiveButton("OK", null).show() }

    companion object {
        private const val REQUEST_EXPORT = 21
        private const val REQUEST_IMPORT = 22
        private const val MAX_IMPORT_BYTES = 4 * 1024 * 1024
    }
}
