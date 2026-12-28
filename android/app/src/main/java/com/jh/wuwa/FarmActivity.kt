package com.jh.wuwa

import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import com.jh.wuwa.core.FlowPresets
import com.jh.wuwa.core.HuntProgram
import com.jh.wuwa.core.Place
import com.jh.wuwa.core.PlayerCoordinates
import com.jh.wuwa.core.SenseRequest
import com.jh.wuwa.core.TextQuery
import com.jh.wuwa.core.WorldCatalog
import com.jh.wuwa.core.WorldEntry
import com.jh.wuwa.core.WorldKind
import com.jh.wuwa.runtime.Perception
import com.jh.wuwa.runtime.SessionController

/** Shows the materials, mobs, plants, ores and chests of a map with their pictures, nearest first, and farms the one picked. */
class FarmActivity : ShellActivity() {
    private lateinit var catalog: WorldCatalog
    private lateinit var summary: TextView
    private lateinit var search: EditText
    private lateinit var maps: Spinner
    private lateinit var stops: Spinner
    private lateinit var fights: Spinner
    private lateinit var details: LinearLayout
    private val tabs = mutableMapOf<WorldKind, TextView>()
    private val rows = Rows()
    private val pictures = HashMap<String, Bitmap?>()
    private val prefs by lazy { getSharedPreferences("farm", Context.MODE_PRIVATE) }
    private val mapIds get() = catalog.maps.keys.toList()
    private var map = 0
    private var kind = WorldKind.MOB
    private var picked: WorldEntry? = null
    private var stopChoice = 1
    private var rotations: List<Pair<String, String>> = emptyList()
    private var rotation = FlowPresets.COMBAT
    /** Until something is picked by hand, the nearest one is shown. */
    private var byHand = false
    /** The numbers last seen in the corner of the game; the place they mean depends on the chosen map. */
    private var seen: Triple<Int, Int, Int>? = null
    private var here: Place? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        catalog = assets.open("world.txt").bufferedReader().useLines { world ->
            assets.open("materials.txt").bufferedReader().useLines { WorldCatalog.parse(world, it) }
        }
        map = prefs.getInt("map", 0).takeIf { it in catalog.maps } ?: mapIds.first()

        val list = Ui.panel(this)
        list.addView(LinearLayout(this).apply {
            WorldKind.entries.forEach { entry ->
                val tab = Ui.label(context, entry.title, 13f, bold = true).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setOnClickListener { kind = entry; picked = null; rebuild() }
                }
                tabs[entry] = tab
                addView(tab, LinearLayout.LayoutParams(0, Ui.dp(context, 38), entry.title.length + 2f).apply { marginEnd = Ui.dp(context, 4) })
            }
        })
        search = Ui.input(this, "Search by name").apply {
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) = rebuild()
            })
        }
        list.addView(search, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@FarmActivity, 8) })
        summary = Ui.label(this, "", 12f, Ui.muted)
        list.addView(summary, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@FarmActivity, 6) })
        list.addView(ListView(this).apply {
            adapter = rows
            divider = null
            setOnItemClickListener { _, _, position, _ -> picked = rows.items[position]; byHand = true; rows.notifyDataSetChanged(); showDetails() }
        }, LinearLayout.LayoutParams(-1, 0, 1f))

        // Kept for the life of the page, so choices survive picking something else.
        maps = Ui.spinner(this, catalog.maps.values.toList()) { position ->
            if (mapIds[position] != map) { useMap(mapIds[position]); rebuild() }
        }
        maps.setSelection(mapIds.indexOf(map))
        stops = Ui.spinner(this, STOPS.map { if (it == 1) "1 place" else "$it places" }) { stopChoice = it }
        stops.setSelection(stopChoice)
        details = Ui.column(this)
        setPage(Page.FARM, twoPanes(list, ScrollView(this).apply { addView(details) }))
        rebuild()
    }

    override fun onResume() {
        super.onResume()
        rotations = listOf("Standard: attacks, skills and all three characters" to FlowPresets.COMBAT) +
            FlowStore.flows(this).flatMap { flow ->
                flow.steps.filter { it.kind.needsRotation && it.kind.reads && it.rotation.isNotBlank() }
                    .map { "${flow.name}: ${it.label}" to it.rotation }
            }.distinctBy { it.second }.filter { it.second != FlowPresets.COMBAT }
        fights = Ui.spinner(this, rotations.map { it.first }) { rotation = rotations[it].second }
        fights.setSelection(rotations.indexOfFirst { it.second == rotation }.coerceAtLeast(0))
        showDetails()
        readPosition()
    }

    private fun useMap(id: Int) {
        map = id
        picked = picked?.takeIf { map in it.places }
        prefs.edit().putInt("map", id).apply()
    }

    /** The last game frame still holds the coordinates, so the list can be sorted by distance. */
    private fun readPosition() {
        val frame = SessionController.latestFrame ?: return
        val corner = frame.corner ?: return
        if (frame.sourcePackage != RoutineStore.target(this) || !SessionController.snapshot.captureActive) return
        Perception.submit(this, corner, SenseRequest(position = true), onResult = { senses ->
            val numbers = senses.position?.text?.let(PlayerCoordinates::parse)
            runOnUiThread {
                if (!isDestroyed && numbers != null) {
                    seen = numbers
                    useMap(catalog.likelyMap(numbers, map))
                    maps.setSelection(mapIds.indexOf(map))
                    rebuild()
                }
            }
        }, onFailure = {})
    }

    private fun rebuild() {
        val beacons = catalog.beacons[map].orEmpty()
        here = seen?.let { PlayerCoordinates.first(listOf(it, it), beacons) }
        val entries = catalog.on(map, search.text.toString(), kind)
        val distances = here?.let { from -> entries.associateWith { entry -> entry.places.getValue(map).minOf(from::distanceTo) } }
        rows.distances = distances.orEmpty()
        rows.items = if (distances == null) entries else entries.sortedBy { distances[it] }
        rows.notifyDataSetChanged()
        summary.text = when {
            entries.isEmpty() -> "Nothing with that name on this map."
            here == null -> "${entries.size} on this map. Come here right after the game to sort them by distance."
            else -> "${entries.size} on this map, nearest first. You are at ${here!!.x}, ${here!!.y}."
        }
        tabs.forEach { (entry, tab) ->
            tab.background = if (entry == kind) Ui.touchable(this, Ui.selected, stroke = Ui.primary) else Ui.touchable(this, Ui.surface)
            tab.setTextColor(if (entry == kind) Ui.text else Ui.muted)
        }
        if (picked !in entries) byHand = false
        if (!byHand) picked = rows.items.firstOrNull()
        showDetails()
    }

    private fun showDetails() {
        // The spinners move into the new panel, so take them out of the old one first.
        if (!::fights.isInitialized) return
        listOf(maps, stops, fights).forEach { (it.parent as? ViewGroup)?.removeView(it) }
        details.removeAllViews()
        val entry = picked
        val collecting = kind == WorldKind.GATHER || kind == WorldKind.CHEST
        if (entry != null) details.addView(Ui.panel(this).apply {
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(picture(entry), LinearLayout.LayoutParams(Ui.dp(context, 84), Ui.dp(context, 84)).apply { marginEnd = Ui.dp(context, 14) })
                val words = Ui.column(context)
                words.addView(Ui.label(context, entry.title, 19f, bold = true))
                words.addView(Ui.label(context, entry.chinese, 13f, Ui.muted).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END })
                val far = rows.distances[entry]?.let { "  ·  nearest ${it.toInt()} m" }.orEmpty()
                words.addView(Ui.label(context, "${entry.places.getValue(map).size} on this map$far", 13f, Ui.accent))
                addView(words, LinearLayout.LayoutParams(0, -2, 1f))
            })
            addView(Ui.button(context, if (collecting) "Start collecting" else "Start hunting", true) { confirm(entry) })
        })
        details.addView(Ui.panel(this).apply {
            addView(Ui.label(context, "Settings", 15f, bold = true))
            addView(Ui.setting(context, "Map you are on", "Chosen by itself when your position can be read.", maps))
            addView(Ui.setting(context, "Places to visit", "It stops after this many.", stops))
            addView(Ui.setting(context, "How to fight", if (collecting) "Used when something attacks on the way." else "Rotations from your flows appear here too.", fights))
        })
        details.addView(Ui.label(
            this, "Start in the open world. The app travels to unlocked beacons and walks from there. It looks for a way around rocks and " +
                "cliffs, and skips a place after two or three minutes. " + (if (kind == WorldKind.CHEST) "Chests you already opened are gone, and some need a puzzle first. " else "") +
                "It never spends Waveplates or Astrite.", 12f, Ui.muted,
        ))
        Ui.gap(details, 16)
    }

    private fun picture(entry: WorldEntry) = ImageView(this).apply {
        setImageBitmap(pictures.getOrPut(entry.picture) {
            runCatching { assets.open("pictures/${entry.picture}").use(BitmapFactory::decodeStream) }.getOrNull()
        })
        background = Ui.rounded(context, Ui.raised)
        contentDescription = entry.title
    }

    private fun confirm(entry: WorldEntry) {
        val visits = STOPS[stopChoice]
        val program = runCatching {
            val layout = requireNotNull(FlowStore.layout(this)) { "Set the game controls first" }
            HuntProgram(
                entry.title, RoutineStore.target(this), layout, entry.places.getValue(map), catalog.beacons[map].orEmpty(),
                rotation, visits, prompt = prompt(entry),
            )
        }.getOrElse { return showError(it.message ?: "This cannot start yet") }
        AlertDialog.Builder(this)
            .setTitle("${program.name}?")
            .setMessage((if (visits == 1) "One place" else "Up to $visits places") + ". The app travels, walks and fights by itself. Stop it from its notification.")
            .setPositiveButton("Start") { _, _ -> launch(program) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** What the button in the game says next to such a thing; null for mobs, which are fought, and their drops. */
    private fun prompt(entry: WorldEntry): TextQuery? = when (entry.kind) {
        WorldKind.MATERIAL, WorldKind.MOB -> null
        // No general words such as Open: the game uses them on challenge and shop buttons too.
        else -> TextQuery("${entry.title}|${entry.chinese}")
    }

    private inner class Rows : BaseAdapter() {
        var items: List<WorldEntry> = emptyList()
        var distances: Map<WorldEntry, Double> = emptyMap()
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        // Few rows are on screen at once, so making them anew is quick enough.
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View = LinearLayout(this@FarmActivity).apply {
            val entry = items[position]
            val gap = Ui.dp(context, 8)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(gap, gap / 2, gap, gap / 2)
            if (entry == picked) background = Ui.rounded(context, Ui.selected, stroke = Ui.primary)
            addView(picture(entry), LinearLayout.LayoutParams(Ui.dp(context, 48), Ui.dp(context, 48)).apply { marginEnd = gap })
            val words = Ui.column(context)
            words.addView(Ui.label(context, entry.title, 14f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            val far = distances[entry]?.let { "  ·  ${it.toInt()} m" }.orEmpty()
            val count = "${entry.places.getValue(map).size}$far"
            words.addView(Ui.label(context, if (entry.kind == WorldKind.MATERIAL) "$count  ·  ${entry.chinese}" else "${entry.chinese}  ·  $count", 12f, Ui.muted)
                .apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    private companion object {
        val STOPS = listOf(1, 3, 5, 10, 20, 50)
    }
}
