package com.jh.wuwa

import android.os.Looper
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import com.jh.wuwa.core.WorldCatalog
import com.jh.wuwa.core.WorldKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land")
@LooperMode(LooperMode.Mode.PAUSED)
class FarmActivityTest : IsolatedAndroidTest() {
    @Test
    fun everyEntryHasItsPicture() {
        val catalog = application.assets.open("world.txt").bufferedReader().useLines { world ->
            application.assets.open("materials.txt").bufferedReader().useLines { WorldCatalog.parse(world, it) }
        }
        val files = application.assets.list("pictures")!!.toSet()
        assertTrue(WorldKind.entries.all { kind -> catalog.entries.any { it.kind == kind } })
        // The same numbers as the desktop version has.
        val cores = listOf("Warborn Core" to 8, "Mech Core" to 906, "Exoswarm Core" to 906)
        assertEquals(listOf(700, 235, 354), cores.map { (name, map) -> catalog.on(map, name, WorldKind.MATERIAL).single().places.getValue(map).size })
        assertEquals(emptyList<String>(), catalog.entries.filter { it.picture !in files }.map { it.title })
    }

    @Test
    fun mobsAndPlantsAreListedSearchedAndPicked() {
        val controller = Robolectric.buildActivity(FarmActivity::class.java).setup()
        try {
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()
            val views = { descendants(activity.window.decorView) }
            val list = views().filterIsInstance<ListView>().single()
            assertTrue(list.adapter.count > 10)
            assertTrue(views().filterIsInstance<Button>().any { it.text == "Start hunting" })
            views().filterIsInstance<TextView>().first { it.text == WorldKind.GATHER.title }.performClick()
            assertTrue(views().filterIsInstance<Button>().any { it.text == "Start collecting" })
            views().filterIsInstance<EditText>().single().setText("no such thing")
            assertEquals(0, list.adapter.count)
            assertTrue(activityTexts(activity).contains("Nothing with that name on this map."))
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
