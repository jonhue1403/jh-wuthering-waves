package com.jh.wuwa.core

import java.text.Normalizer
import kotlin.math.abs

/**
 * What to look for on screen: alternatives separated by `|`, one per game language.
 * An alternative must make up at least half of the recognised line, so "Confirm" finds
 * the button and not a sentence that mentions confirming. Start it with `*` to accept
 * any line that contains it.
 */
class TextQuery(text: String) {
    private class Alternative(val text: String, val anywhere: Boolean)

    private val alternatives = text.split('|').mapNotNull { part ->
        val anywhere = part.trim().startsWith("*")
        normalize(part.trim().removePrefix("*")).takeIf { it.isNotEmpty() }?.let { Alternative(it, anywhere) }
    }

    init { require(alternatives.isNotEmpty()) { "Write the text to look for, for example: Claim" } }

    val size: Int get() = alternatives.size

    /** The best matching line; ties go to the topmost, then leftmost one. */
    fun find(items: List<TextItem>): TextItem? = matches(items).firstOrNull()

    /**
     * The matching line closest in height to the line matching [row], for lists where
     * every row has the same button.
     */
    fun findInRow(items: List<TextItem>, row: TextQuery): TextItem? {
        val anchor = row.find(items) ?: return null
        return matches(items).filter { it != anchor }
            .map { it to abs(it.box.center.y - anchor.box.center.y) }
            .filter { it.second <= ROW_DISTANCE }
            .minByOrNull { it.second }?.first
    }

    /** How many different alternatives are visible. A line counts for its best alternative only. */
    fun countDistinct(items: List<TextItem>): Int = items.mapNotNull { item ->
        val line = normalize(item.text)
        alternatives.indices.map { it to score(line, alternatives[it]) }
            .filter { it.second > 0 }.maxByOrNull { it.second }?.first
    }.toSet().size

    private fun matches(items: List<TextItem>): List<TextItem> = items
        .map { item -> item to alternatives.maxOf { score(normalize(item.text), it) } }
        .filter { it.second > 0 }
        .sortedWith(compareBy({ -it.second }, { it.first.box.top }, { it.first.box.left }))
        .map { it.first }

    private fun score(line: String, alternative: Alternative): Double {
        val wanted = alternative.text
        if (line.contains(wanted)) {
            val coverage = wanted.length / line.length.toDouble()
            return if (alternative.anywhere || coverage >= MIN_COVERAGE) coverage else 0.0
        }
        // Forgive one misread character in longer phrases, ranked below any exact match.
        if (wanted.length < FUZZY_LENGTH || abs(line.length - wanted.length) > 1) return 0.0
        return if (withinOneEdit(line, wanted)) 0.01 else 0.0
    }

    private fun withinOneEdit(a: String, b: String): Boolean {
        val long = if (a.length >= b.length) a else b
        val short = if (a.length >= b.length) b else a
        var same = 0
        while (same < short.length && long[same] == short[same]) same++
        return if (long.length == short.length) long.drop(same + 1) == short.drop(same + 1)
        else long.drop(same + 1) == short.drop(same)
    }

    companion object {
        private const val MIN_COVERAGE = 0.5
        private const val FUZZY_LENGTH = 6
        private const val ROW_DISTANCE = 0.08f

        internal fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC)
            .lowercase().filter { it.isLetterOrDigit() || it in "/%+" }

        /**
         * The first number on the topmost line containing [marker]. With "/240" the line
         * "60/240" gives 60, whatever the game language.
         */
        fun number(items: List<TextItem>, marker: String): Int? {
            val wanted = normalize(marker)
            return items.sortedWith(compareBy({ it.box.top }, { it.box.left })).firstNotNullOfOrNull { item ->
                val line = normalize(item.text.replace(",", ""))
                // The marker's own digits must never pass for the value: "/240" alone is unreadable, not 240.
                if (!line.contains(wanted)) null
                else NUMBER.find(line.replaceFirst(wanted, " "))?.value?.toIntOrNull()
            }
        }

        private val NUMBER = Regex("\\d{1,9}")
    }
}
