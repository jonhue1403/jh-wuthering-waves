package com.jh.wuwa

import android.content.Context
import com.jh.wuwa.core.DomainCue
import com.jh.wuwa.core.NormalizedPoint
import com.jh.wuwa.core.NormalizedRect
import org.json.JSONObject

internal enum class DomainStage(val title: String, val guide: String, val action: String?) {
    ENTRY("Enter domain", "Select the unique English domain or challenge title, then mark the entry button. A generic Start label can appear in multiple domains.", "entry button"),
    COMBAT("Combat", "Select a persistent English combat objective. It must disappear when the fight ends.", "basic attack button"),
    CLAIM("Claim reward", "Select the exact ordinary reward-claim label.", "ordinary claim button"),
    COST("Waveplate cost", "Select the line that states the ordinary Waveplate cost, for example Waveplates 40.", null),
    RECEIPT("Material reward", "Select the reward line containing the material name and quantity. Use ×{n} for a variable positive amount.", null),
    REPEAT("Repeat domain", "Select the exact label shown when another run is available.", "repeat button")
}

internal data class SavedDomainCue(
    val cue: DomainCue, val width: Int, val height: Int,
    val screenWidth: Int, val screenHeight: Int, val rotation: Int
)

internal class DomainProfileStore(context: Context, val target: String) {
    private val preferences = context.getSharedPreferences("domain-ocr-v1", Context.MODE_PRIVATE)
    private fun key(field: String) = "$target/$field"
    fun value(field: String, fallback: String): String = preferences.getString(key(field), fallback) ?: fallback
    fun saveFields(fields: Map<String, String>) {
        val edit = preferences.edit()
        fields.forEach { (name, value) -> edit.putString(key(name), value) }
        edit.apply()
    }
    fun save(stage: DomainStage, saved: SavedDomainCue) {
        val cue = saved.cue
        val json = JSONObject().apply {
            put("text", cue.text)
            put("width", saved.width)
            put("height", saved.height)
            put("screenWidth", saved.screenWidth)
            put("screenHeight", saved.screenHeight)
            put("rotation", saved.rotation)
            put("left", cue.region.left.toDouble())
            put("top", cue.region.top.toDouble())
            put("right", cue.region.right.toDouble())
            put("bottom", cue.region.bottom.toDouble())
            put("tapX", cue.tap.x.toDouble())
            put("tapY", cue.tap.y.toDouble())
        }
        preferences.edit().putString(key(stage.name), json.toString()).apply()
    }
    fun read(stage: DomainStage): SavedDomainCue? {
        val saved = preferences.getString(key(stage.name), null) ?: return null
        return runCatching {
            val json = JSONObject(saved)
            fun number(key: String) = json.getDouble(key).toFloat()
            SavedDomainCue(
                DomainCue(json.getString("text"), NormalizedRect(number("left"), number("top"),
                    number("right"), number("bottom")), NormalizedPoint(number("tapX"), number("tapY"))),
                json.getInt("width"), json.getInt("height"), json.getInt("screenWidth"),
                json.getInt("screenHeight"), json.getInt("rotation")
            )
        }.getOrNull()
    }
}
