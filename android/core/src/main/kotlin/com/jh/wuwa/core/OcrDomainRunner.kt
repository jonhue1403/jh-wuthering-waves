package com.jh.wuwa.core

import java.text.Normalizer
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Full-display coordinates, including when the text detector uses a cropped image. */
data class OcrLine(val text: String, val bounds: NormalizedRect?)

data class DomainCue(
    val text: String,
    val region: NormalizedRect,
    val tap: NormalizedPoint = region.center,
) {
    init {
        require(text.isNotBlank() && text.length <= 120 && text.none { it.isISOControl() }) {
            "A cue needs a single, nonempty line of text."
        }
    }
}

private val whitespace = Regex("[\\s\\p{Z}]+")
private fun label(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC)
    .replace(whitespace, " ").trim().lowercase(Locale.ROOT)

fun matchesDomainCueText(expected: String, observed: String) = label(expected) == label(observed)

private val costFirst = Regex("""([1-9]\d*)\s*waveplates?""")
private val costLast = Regex("""waveplates?\s*:?\s*([1-9]\d*)""")
private fun waveplatePrice(text: String): Int? {
    val line = label(text)
    return (costFirst.matchEntire(line) ?: costLast.matchEntire(line))?.groupValues?.get(1)?.toIntOrNull()
}

private fun quantityPattern(material: String) =
    Regex("""${Regex.escape(label(material))}\s*[x×]\s*([1-9]\d{0,3})""")

private fun anyQuantityPattern(material: String) =
    Regex("""${Regex.escape(label(material))}\s*[x×]\s*\{n\}""")

data class OcrDomainRoutine(
    val targetPackage: String,
    val frameWidth: Int,
    val frameHeight: Int,
    val materialLabel: String,
    val entry: DomainCue,
    val combat: DomainCue,
    val claim: DomainCue,
    val cost: DomainCue,
    val receipt: DomainCue,
    val repeat: DomainCue,
    val waveplatesPerClaim: Int,
    val waveplateBudget: Int,
    val maxRuns: Int = 1,
    val maxAttacksPerRun: Int = 30,
    val timeoutMs: Long = 180_000L,
    val displayWidth: Int? = null,
    val displayHeight: Int? = null,
    val displayRotation: Int? = null,
) {
    init {
        require(Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+""").matches(targetPackage)) {
            "Select a valid Android app package."
        }
        requireFrameDimensions(frameWidth, frameHeight)
        require((displayWidth == null && displayHeight == null && displayRotation == null) ||
            (displayWidth != null && displayWidth > 0 && displayHeight != null && displayHeight > 0 &&
                displayRotation != null && displayRotation in 0..3)) {
            "Use the physical size and orientation of the same calibrated display."
        }
        require(materialLabel.length in 2..100 && materialLabel.none { it.isISOControl() } &&
            materialLabel.any { it.isLetter() } && label(materialLabel).length >= 2) {
            "Enter the complete English material name."
        }
        require(waveplatesPerClaim in 1..240 && waveplatePrice(cost.text) == waveplatesPerClaim) {
            "The cost text must show the selected ordinary Waveplate amount, e.g. Waveplates 40."
        }
        require(waveplateBudget in 0..240) { "Choose a Waveplate budget between 0 and 240." }
        require(maxRuns in 1..20 && maxAttacksPerRun in 1..100) {
            "Choose 1–20 runs and 1–100 attacks per run."
        }
        require(timeoutMs in 1_000L..900_000L) { "Choose a session duration from 1 to 900 seconds." }
        val cues = listOf(entry, combat, claim, cost, receipt, repeat)
        cues.forEach { it.region.requireUsableSize(frameWidth, frameHeight) }
        require(cues.map { label(it.text) }.toSet().size == cues.size) { "Use different text for each screen cue." }
        require(quantityPattern(materialLabel).matches(label(receipt.text)) ||
            anyQuantityPattern(materialLabel).matches(label(receipt.text))) {
            "Set the reward cue to the selected material followed by ×{n} or an exact positive quantity."
        }
    }
    fun matchesDisplay(analysisWidth: Int, analysisHeight: Int, physicalWidth: Int, physicalHeight: Int,
                       rotation: Int): Boolean =
        frameWidth == analysisWidth && frameHeight == analysisHeight &&
            (displayWidth == null || (displayWidth == physicalWidth && displayHeight == physicalHeight &&
                displayRotation == rotation))
}

private enum class Stage { ENTRY, FIGHT, RECEIPT, REPEAT, AFTER_REPEAT }
private enum class Action { ENTER, ATTACK, CLAIM, ACCEPT_RECEIPT, REPEAT }
private data class Evidence(val action: Action, val boxes: List<NormalizedRect>, val quantity: Int = 0)

/**
 * Confines a session to calibrated English domain screens. Input is serialized:
 * a receipt is the observed item on a reward screen, never an inventory delta.
 * An unanswered claim stays pending on timeout, cancellation, or failed dispatch.
 * The host must durably reserve it before sending the tap.
 */
class OcrDomainRunner(val routine: OcrDomainRoutine, val startedAtMs: Long) {
    var completedTaps = 0
        private set
    var completedRuns = 0
        private set
    var waveplatesCommitted = 0
        private set
    var observedRewardQuantity = 0
        private set
    var claimPending = false
        private set
    var finished = false
        private set
    var message = "Waiting for the calibrated domain entry"
        private set

    private var stage = Stage.ENTRY
    private var attacks = 0
    private var pendingAction: Action? = null
    private var dispatchedAt = -1L
    private var lastFrame = -1L
    private var acknowledgedAt = -1L
    private var previous: Evidence? = null
    private val rewardQuantity = quantityPattern(routine.materialLabel)
    private val fixedReward = rewardQuantity.matchEntire(label(routine.receipt.text))?.groupValues?.get(1)?.toInt()

    init { require(startedAtMs >= 0L) { "Start timestamp must be non-negative." } }

    fun poll(nowMs: Long): RoutineDecision {
        if (finished) return RoutineDecision.Finished(message)
        if (nowMs < startedAtMs || nowMs < acknowledgedAt) return finish("Session clock changed")
        if (nowMs - startedAtMs >= routine.timeoutMs) return finish("Domain session timed out")
        if (pendingAction != null && (nowMs < dispatchedAt || nowMs - dispatchedAt >= 2_000L)) {
            return finish("Gesture confirmation timed out")
        }
        if (!claimPending && waveplatesCommitted + routine.waveplatesPerClaim > routine.waveplateBudget) {
            return finish("Ordinary Waveplate budget exhausted")
        }
        return RoutineDecision.Wait
    }

    /** Accept only successful full-screen OCR from the authorized current foreground capture. */
    fun observe(lines: List<OcrLine>, capturedAtMs: Long, nowMs: Long): RoutineDecision {
        val result = poll(nowMs)
        if (finished || pendingAction != null) return result
        if (capturedAtMs < startedAtMs || capturedAtMs <= lastFrame || capturedAtMs <= acknowledgedAt) {
            return RoutineDecision.Wait
        }
        if (capturedAtMs > nowMs || nowMs - capturedAtMs > 1_000L) {
            previous = null
            return RoutineDecision.Wait
        }
        if (lastFrame >= 0 && capturedAtMs - lastFrame > 1_000L) previous = null
        lastFrame = capturedAtMs

        val recognized = lines.map { OcrLine(label(it.text), it.bounds) }
        // Catalog items such as Premium Tuner are ordinary reward text. Only
        // exempt a complete known item line; added purchase wording still triggers the guard.
        val page = recognized.filterNot { premiumItemRow.matches(it.text) }.joinToString(" ") { it.text }
        val compact = page.replace(" ", "")
        if (unsafeScreen.containsMatchIn(page) || fragmentedRiskWords.any { it in compact }) {
            return finish("Purchase, refill or insufficient-resource text detected")
        }
        val current = evidence(recognized)
        val last = previous
        previous = current
        if (current == null || last == null || !sameEvidence(last, current)) return RoutineDecision.Wait

        val point = when (current.action) {
            Action.ENTER -> routine.entry.tap
            Action.ATTACK -> {
                if (attacks >= routine.maxAttacksPerRun) return finish("Attack limit reached for this run")
                if (acknowledgedAt >= 0L && nowMs - acknowledgedAt < 500L) return RoutineDecision.Wait
                routine.combat.tap
            }
            Action.CLAIM -> {
                if (claimPending || waveplatesCommitted + routine.waveplatesPerClaim > routine.waveplateBudget) {
                    return finish("Reward claim exceeds the remaining budget")
                }
                claimPending = true
                waveplatesCommitted += routine.waveplatesPerClaim
                routine.claim.tap
            }
            Action.ACCEPT_RECEIPT -> {
                completedRuns++
                observedRewardQuantity += current.quantity
                claimPending = false
                acknowledgedAt = nowMs
                previous = null
                if (completedRuns >= routine.maxRuns) return finish("Completed $completedRuns verified reward screen(s)")
                if (waveplatesCommitted + routine.waveplatesPerClaim > routine.waveplateBudget) {
                    return finish("Ordinary Waveplate budget exhausted after $completedRuns run(s)")
                }
                stage = Stage.REPEAT
                message = "Reward recorded. Waiting for the repeat prompt"
                return RoutineDecision.Wait
            }
            Action.REPEAT -> routine.repeat.tap
        }
        pendingAction = current.action
        dispatchedAt = nowMs
        previous = null
        return RoutineDecision.Tap(point)
    }

    fun acknowledgeTap(success: Boolean, nowMs: Long) {
        val action = pendingAction ?: return
        if (poll(nowMs) is RoutineDecision.Finished) return
        if (!success) {
            finish("Gesture was cancelled or rejected")
            return
        }
        pendingAction = null
        completedTaps++
        acknowledgedAt = nowMs
        when (action) {
            Action.ENTER -> {
                stage = Stage.FIGHT
                message = "Waiting for combat or the claim screen"
            }
            Action.ATTACK -> {
                attacks++
                stage = Stage.FIGHT
                message = "Combat. $attacks of ${routine.maxAttacksPerRun} attack taps"
            }
            Action.CLAIM -> {
                stage = Stage.RECEIPT
                message = "Claim sent. Waiting for the selected material and quantity"
            }
            Action.REPEAT -> {
                attacks = 0
                stage = Stage.AFTER_REPEAT
                message = "Waiting for the next entry or combat screen"
            }
            Action.ACCEPT_RECEIPT -> error("A receipt never dispatches input")
        }
    }

    fun cancel(reason: String) { if (!finished) finish(reason.ifBlank { "Stopped by user" }) }

    private fun finish(reason: String): RoutineDecision.Finished {
        finished = true
        pendingAction = null
        message = if (claimPending) "$reason. Verify the outstanding reward claim before starting again." else reason
        return RoutineDecision.Finished(message)
    }

    private fun evidence(lines: List<OcrLine>): Evidence? {
        val entry = matching(lines, routine.entry)
        val fight = matching(lines, routine.combat)
        val claim = matching(lines, routine.claim)
        val cost = matching(lines, routine.cost)
        val repeat = matching(lines, routine.repeat)
        val reward = lines.filter { rewardQuantity.matches(it.text) && intersectsCue(routine.receipt, it) }
        val claimScreen = claim.isNotEmpty() || cost.isNotEmpty()
        val rewardScreen = reward.isNotEmpty() || repeat.isNotEmpty()
        // Distinct screens can overlap during UI transitions. Wait for one unambiguous state.
        if (listOf(entry.isNotEmpty(), fight.isNotEmpty(), claimScreen, rewardScreen).count { it } != 1) return null

        fun one(cue: DomainCue, candidates: List<OcrLine>) =
            candidates.singleOrNull()?.bounds?.takeIf { inside(cue.region, it) }

        if (stage == Stage.ENTRY || stage == Stage.AFTER_REPEAT) {
            one(routine.entry, entry)?.let { return Evidence(Action.ENTER, listOf(it)) }
        }
        if (stage == Stage.FIGHT || stage == Stage.AFTER_REPEAT) {
            one(routine.combat, fight)?.let { return Evidence(Action.ATTACK, listOf(it)) }
        }
        if (stage == Stage.FIGHT && attacks > 0) {
            // A second amount or an unreadable combined price cannot authorize the claim.
            val priceLines = lines.filter { "waveplate" in it.text && intersectsCue(routine.cost, it) }
            if (priceLines.size != 1 || waveplatePrice(priceLines.single().text) != routine.waveplatesPerClaim) {
                return null
            }
            val claimBox = one(routine.claim, claim) ?: return null
            val costBox = one(routine.cost, cost) ?: return null
            return Evidence(Action.CLAIM, listOf(claimBox, costBox))
        }
        if (stage == Stage.RECEIPT && claimPending) {
            val rewardBox = one(routine.receipt, reward) ?: return null
            val repeatBox = one(routine.repeat, repeat) ?: return null
            val quantity = rewardQuantity.matchEntire(reward.single().text)!!.groupValues[1].toInt()
            if (fixedReward == null || quantity == fixedReward) {
                return Evidence(Action.ACCEPT_RECEIPT, listOf(rewardBox, repeatBox), quantity)
            }
        }
        if (stage == Stage.REPEAT) {
            one(routine.repeat, repeat)?.let { return Evidence(Action.REPEAT, listOf(it)) }
        }
        return null
    }

    private fun matching(lines: List<OcrLine>, cue: DomainCue) =
        lines.filter { it.text == label(cue.text) && intersectsCue(cue, it) }

    private fun sameEvidence(a: Evidence, b: Evidence) = a.action == b.action && a.quantity == b.quantity &&
        a.boxes.size == b.boxes.size && a.boxes.zip(b.boxes).all { (first, second) -> overlapRatio(first, second) >= 0.6f }

    private companion object {
        val premiumItemRow = Regex(
            FarmingMaterialCatalog.englishLabels.filter { it.startsWith("Premium ") }
                .joinToString("|", prefix = "(?:", postfix = """)(?:\s*[x×]\s*[1-9]\d{0,3})?""") { Regex.escape(label(it)) }
        )
        val unsafeScreen = Regex("""\b(refill|premium|astrite|lunite|solvent|purchase|insufficient|replenish|restore|recharge)\b""")
        val fragmentedRiskWords = listOf("refill", "premium", "astrite", "lunite", "solvent", "purchase",
            "insufficient", "replenish", "restorewaveplate", "recharge", "waveplatecrystal", "backupwaveplate",
            "reservewaveplate", "crystalwaveplate", "notenough")
        fun intersectsCue(cue: DomainCue, line: OcrLine): Boolean {
            val b = line.bounds ?: return true
            val a = cue.region
            return a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom
        }
        fun inside(a: NormalizedRect, b: NormalizedRect) =
            b.left > a.left && b.right < a.right && b.top > a.top && b.bottom < a.bottom
        fun overlapRatio(a: NormalizedRect, b: NormalizedRect): Float {
            val width = max(0f, min(a.right, b.right) - max(a.left, b.left))
            val height = max(0f, min(a.bottom, b.bottom) - max(a.top, b.top))
            val intersection = width * height
            val union = (a.right - a.left) * (a.bottom - a.top) +
                (b.right - b.left) * (b.bottom - b.top) - intersection
            return if (union > 0f) intersection / union else 0f
        }
    }
}
