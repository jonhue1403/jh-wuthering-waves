package com.jh.wuwa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Runs the real text and echo models on the desktop screenshots. Positions were judged by
 * looking at each image; ranges are normalised (0 to 1) and allow for the model's box size.
 */
class RecognitionTest {
    private fun frame(name: String, width: Int = 1280): ColorFrame =
        frames.getOrPut("$name@$width") { Models.screenshot(name, width) }

    private fun read(name: String, width: Int = 1280): ScreenText =
        texts.getOrPut("$name@$width") { Models.textReader.read(frame(name, width)) }

    private fun assertAt(item: TextItem?, label: String, x: ClosedFloatingPointRange<Float>, y: ClosedFloatingPointRange<Float>) {
        assertNotNull("$label was not found", item)
        val centre = item!!.box.center
        assertTrue("$label centre x=${centre.x} is outside $x (text '${item.text}')", centre.x in x)
        assertTrue("$label centre y=${centre.y} is outside $y (text '${item.text}')", centre.y in y)
    }

    @Test
    fun staminaReadsSixtyOfTwoHundredFortyOnTeleportBoss() {
        for (width in listOf(960, 1280, 1600)) {
            val items = read("teleport_boss.png", width).items
            assertAt(TextQuery("60/240").find(items), "stamina $width px", 0.74f..0.88f, 0f..0.12f)
            assertEquals("stamina number at $width px", 60, TextQuery.number(items, "/240"))
            assertEquals("map 0/6000 at $width px", 0, TextQuery.number(items, "/6000"))
        }
    }

    @Test
    fun absorbPromptIsFoundOnThePromptNotElsewhere() {
        for (width in listOf(960, 1280, 1600)) {
            val items = read("absorb.png", width).items
            assertAt(TextQuery("吸收").find(items), "absorb prompt $width px", 0.66f..0.78f, 0.45f..0.58f)
        }
    }

    @Test
    fun confirmButtonBeatsTheSentenceThatContainsIt() {
        for (width in listOf(960, 1280, 1600)) {
            val found = TextQuery("确认").find(read("find_confirm.png", width).items)
            assertAt(found, "confirm button $width px", 0.6f..0.8f, 0.62f..0.8f)
            assertTrue("found the sentence instead of the button: '${found!!.text}'", !found.text.contains("继续"))
        }
    }

    @Test
    fun confirmDingFindsTheRewardButton() {
        for (width in listOf(960, 1280, 1600)) {
            val items = read("battle_pass_reward.png", width).items
            assertAt(TextQuery("确定").find(items), "reward 确定 $width px", 0.6f..0.73f, 0.85f..0.95f)
        }
    }

    @Test
    fun quitGameButtonOnCloudDisconnect() {
        for (width in listOf(960, 1280, 1600)) {
            val items = read("cloud_disconnect_1020.png", width).items
            assertAt(TextQuery("退出游戏").find(items), "quit button $width px", 0.62f..0.75f, 0.56f..0.7f)
        }
    }

    @Test
    fun areaRestrictsWhatIsRead() {
        val frame = frame("teleport_boss.png")
        val topRight = NormalizedRect(0.7f, 0f, 1f, 0.2f)
        val restricted = Models.textReader.read(frame, topRight).items
        assertTrue("expected some text in the area", restricted.isNotEmpty())
        for (item in restricted) {
            val c = item.box.center
            assertTrue("'${item.text}' centre $c is outside the area", c.x in 0.7f..1f && c.y in 0f..0.2f)
        }
        assertEquals(60, TextQuery.number(restricted, "/240"))
        assertNull("0/6000 is outside the area", TextQuery("/6000").find(restricted))

        val blankCorner = Models.textReader.read(frame("cloud_disconnect_1020.png"), NormalizedRect(0f, 0f, 0.3f, 0.3f))
        assertNull("退出游戏 is outside the top-left", TextQuery("退出游戏").find(blankCorner.items))
    }

    @Test
    fun echoStatsOnEchoEnhance() {
        for (width in listOf(960, 1280, 1600)) {
            val items = read("echo_enhance.png", width).items
            assertEquals("echo count $width px", 2295, TextQuery.number(items, "/3000"))
            val topLeft = Models.textReader.read(frame("echo_enhance.png", width), NormalizedRect(0f, 0f, 0.3f, 0.12f))
            assertEquals("echo count in top-left $width px", 2295, TextQuery.number(topLeft.items, "/3000"))
        }
    }

    @Test
    fun ultraWideSkipQuestButtons() {
        for (width in listOf(960, 1280)) {
            val items = read("skip_quest_confirm_21_9.jpg", width).items
            assertAt(TextQuery("跳过剧情").find(items), "skip story $width px", 0.56f..0.7f, 0.6f..0.8f)
            assertAt(TextQuery("继续观看").find(items), "keep watching $width px", 0.3f..0.43f, 0.6f..0.8f)
        }
    }

    @Test
    fun anAreaReadsTheSameLabelsAsTheWholeScreen() {
        val areas = listOf(NormalizedRect(0.5f, 0.25f, 0.86f, 0.75f), NormalizedRect(0.6f, 0.8f, 1f, 1f), NormalizedRect(0.68f, 0f, 1f, 1f))
        for (name in listOf("absorb.png", "battle_pass_reward.png", "big_map.png", "cloud_disconnect_1020.png", "echo2.png", "echo_enhance.png", "find_confirm.png", "in_combat.png", "teleport_boss.png", "treasure.png")) for (area in areas) {
            fun words(items: List<TextItem>) = items.filter { it.text.length in 4..10 && it.confidence > 0.9 }.map { it.text.lowercase().filter(Char::isLetterOrDigit) }.toSet()
            val whole = words(read(name).items.filter { it.box.center.x in area.left..area.right && it.box.center.y in area.top..area.bottom })
            val part = words(Models.textReader.read(frame(name), area).items)
            assertTrue("$name $area: missing ${whole - part} of $whole, got $part", part.containsAll(whole))
        }
    }

    @Test
    fun blankFramesGiveNoText() {
        val black = ColorFrame(1280, 720, IntArray(1280 * 720) { 0xFF000000.toInt() }, 0)
        val white = ColorFrame(960, 540, IntArray(960 * 540) { 0xFFFFFFFF.toInt() }, 0)
        assertTrue(Models.textReader.read(black).items.isEmpty())
        assertTrue(Models.textReader.read(white).items.isEmpty())
    }

    @Test
    fun timestampsArePassedThrough() {
        val source = frame("absorb.png", 960)
        val stamped = ColorFrame(source.width, source.height, source.pixels, 4242)
        val area = NormalizedRect(0.5f, 0.3f, 1f, 0.8f)
        val result = Models.textReader.read(stamped, area)
        assertEquals(4242L, result.capturedAtMs)
        assertEquals(area, result.area)
    }

    @Test
    fun echoDetectorFindsTheGoldenEcho() {
        for (name in listOf("echo2.png", "absorb.png")) {
            val boxes = Models.echoDetector.detect(frame(name)).boxes
            assertEquals("$name should give one echo", 1, boxes.size)
        }
        val echo2 = Models.echoDetector.detect(frame("echo2.png")).boxes.single().center
        assertTrue("echo2 centre $echo2", kotlin.math.abs(echo2.x - 0.45f) < 0.12f && kotlin.math.abs(echo2.y - 0.40f) < 0.12f)
        val absorb = Models.echoDetector.detect(frame("absorb.png")).boxes.single().center
        assertTrue("absorb centre $absorb", kotlin.math.abs(absorb.x - 0.48f) < 0.15f && kotlin.math.abs(absorb.y - 0.62f) < 0.15f)
    }

    @Test
    fun echoDetectorIgnoresScreensWithoutEchoes() {
        for (name in listOf("in_combat.png", "big_map.png", "treasure.png")) {
            assertEquals("$name should give no echo", 0, Models.echoDetector.detect(frame(name)).boxes.size)
        }
    }

    private companion object {
        val frames = HashMap<String, ColorFrame>()
        val texts = HashMap<String, ScreenText>()
    }
}
