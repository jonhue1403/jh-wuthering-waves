package com.jh.wuwa

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.jh.wuwa.core.ControlLayout
import com.jh.wuwa.core.GameControl
import com.jh.wuwa.core.MoveDirection
import com.jh.wuwa.core.NormalizedPoint
import com.jh.wuwa.runtime.CapturedFrame

/** Learns where the player's touch controls are by tapping them on a captured game image. */
class ControlsActivity : Activity() {
    private val placed = LinkedHashMap<GameControl, NormalizedPoint>()
    private var selected: GameControl? = null
    private var frameWidth = 0
    private var frameHeight = 0
    /** Shown under the status line; explains a start from empty. */
    private var note = ""
    /** Shown in warning colour until the next change; explains a refused save. */
    private var problem = ""
    private var mapView: ControlMapView? = null
    private var statusLabel: TextView? = null
    private var noteLabel: TextView? = null
    private var clearButton: Button? = null
    private val listButtons = LinkedHashMap<GameControl, Button>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val frame = pendingFrame
        if (frame == null) {
            Toast.makeText(this, "Capture the game again to set controls", Toast.LENGTH_LONG).show()
            finish(); return
        }
        frameWidth = frame.gray.width
        frameHeight = frame.gray.height
        if (savedInstanceState?.containsKey(KEY_TOKENS) == true) {
            restore(savedInstanceState)
            note = savedInstanceState.getString(KEY_NOTE).orEmpty()
        } else {
            val stored = FlowStore.layout(this)
            if (stored != null && stored.frameWidth == frameWidth && stored.frameHeight == frameHeight) {
                placed.putAll(stored.points)
            } else if (stored != null) {
                note = "The saved controls were for a different screen size, so this starts empty."
            }
        }
        if (selected == null) selected = nextUnplaced(null)

        val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val map = ControlMapView(this, frame.bitmap) { point -> place(point) }
        mapView = map

        val information = Ui.column(this)
        information.addView(Ui.label(this, "Place the controls", 24f, bold = true))
        information.addView(Ui.label(this, "Pick a control, then tap where it sits on the image. Each placed control selects the next one.", 14f, Ui.muted))
        information.addView(Ui.label(this, "Joystick pushed fully up: tap where your thumb sits when the joystick is pushed fully up. The app uses its distance from the joystick centre to size sideways and forward moves.", 14f, Ui.muted))
        statusLabel = Ui.label(this, "", 14f, Ui.accent).also { information.addView(it) }
        noteLabel = Ui.label(this, "", 14f, Ui.warning).also { information.addView(it) }

        val list = Ui.column(this)
        GameControl.entries.forEach { control ->
            listButtons[control] = Ui.button(this, control.title) { selectControl(control) }
            list.addView(listButtons.getValue(control))
        }

        val actions = Ui.column(this)
        clearButton = Ui.button(this, "Clear this position") { clearSelected() }
        actions.addView(clearButton)
        actions.addView(Ui.button(this, "Save controls", true) { save() })
        actions.addView(Ui.button(this, "Cancel") { finish() })

        val page = Ui.column(this, 18).apply {
            setBackgroundColor(Ui.background)
            if (wide) orientation = LinearLayout.HORIZONTAL
        }
        if (wide) {
            val side = Ui.column(this).apply { addView(information); addView(list); addView(actions) }
            page.addView(map, LinearLayout.LayoutParams(0, -1, 0.58f))
            page.addView(ScrollView(this).apply { addView(side) }, LinearLayout.LayoutParams(0, -1, 0.42f))
        } else {
            page.addView(information)
            page.addView(map, LinearLayout.LayoutParams(-1, 0, 1f))
            page.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 0.9f))
            page.addView(actions)
        }
        val container = FrameLayout(this).apply { addView(page); setBackgroundColor(Ui.background) }
        setContentView(container)
        Ui.insetRoot(this, container)
        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val entries = placed.entries.toList()
        outState.putStringArray(KEY_TOKENS, entries.map { it.key.token }.toTypedArray())
        outState.putFloatArray(KEY_X, entries.map { it.value.x }.toFloatArray())
        outState.putFloatArray(KEY_Y, entries.map { it.value.y }.toFloatArray())
        selected?.let { outState.putString(KEY_SELECTED, it.token) }
        outState.putString(KEY_NOTE, note)
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) pendingFrame = null
        super.onDestroy()
    }

    private fun restore(state: Bundle) {
        val tokens = state.getStringArray(KEY_TOKENS).orEmpty()
        val xs = state.getFloatArray(KEY_X) ?: FloatArray(0)
        val ys = state.getFloatArray(KEY_Y) ?: FloatArray(0)
        if (xs.size != tokens.size || ys.size != tokens.size) return
        tokens.forEachIndexed { index, token ->
            val control = GameControl.fromToken(token) ?: return@forEachIndexed
            runCatching { NormalizedPoint(xs[index], ys[index]) }.getOrNull()?.let { placed[control] = it }
        }
        selected = state.getString(KEY_SELECTED)?.let(GameControl::fromToken)
    }

    /** The next control after [after] (in list order, wrapping) that has no position yet. */
    private fun nextUnplaced(after: GameControl?): GameControl? {
        val all = GameControl.entries
        val start = after?.let { all.indexOf(it) } ?: -1
        for (step in 1..all.size) {
            val candidate = all[(start + step) % all.size]
            if (candidate !in placed) return candidate
        }
        return null
    }

    private fun selectControl(control: GameControl) {
        selected = control
        problem = ""
        refresh()
    }

    private fun place(point: NormalizedPoint) {
        val control = selected ?: return fail("Pick a control in the list first")
        placed[control] = point
        selected = nextUnplaced(control)
        problem = ""
        refresh()
    }

    private fun clearSelected() {
        val control = selected ?: return
        if (placed.remove(control) == null) return
        problem = ""
        refresh()
    }

    private fun save() {
        if (placed.isEmpty()) {
            fail("Place at least one control first")
            return
        }
        if (GameControl.STICK_CENTER in placed && GameControl.STICK_EDGE in placed) {
            val stickOk = runCatching { ControlLayout(frameWidth, frameHeight, placed.toMap()).stickTarget(MoveDirection.FORWARD) }.isSuccess
            if (!stickOk) {
                fail("The joystick centre and its pushed-up spot are in the same place. Tap the pushed-up spot further from the centre.")
                return
            }
        }
        val frame = pendingFrame ?: return fail("Capture the game again to set controls")
        runCatching { FlowStore.saveLayout(this, ControlLayout.learn(frame.gray, placed.toMap())) }
            .onSuccess {
                Toast.makeText(this, "Controls saved", Toast.LENGTH_LONG).show()
                finish()
            }
            .onFailure { fail(it.message ?: "Could not save controls") }
    }

    private fun fail(message: String) {
        problem = message
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        refresh()
    }

    private fun refresh() {
        val map = mapView ?: return
        map.placed = placed.toMap()
        map.selected = selected
        listButtons.forEach { (control, button) ->
            val isSelected = control == selected
            button.text = if (control in placed) "${control.title} (placed)" else control.title
            button.setTextColor(if (isSelected) Ui.background else Ui.text)
            button.backgroundTintList = ColorStateList.valueOf(if (isSelected) Ui.accent else Ui.border)
        }
        clearButton?.isEnabled = selected?.let { it in placed } == true
        val total = GameControl.entries.size
        statusLabel?.text = when {
            placed.size == total -> "Placed $total of $total. All controls are placed; pick one to move it, or save."
            selected == null -> "Placed ${placed.size} of $total. Pick a control in the list."
            else -> "Placed ${placed.size} of $total. Tap the image to place: ${selected?.title}."
        }
        noteLabel?.apply {
            text = listOf(note, problem).filter { it.isNotEmpty() }.joinToString("\n")
            visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    companion object {
        var pendingFrame: CapturedFrame? = null
        private const val KEY_TOKENS = "placed_tokens"
        private const val KEY_X = "placed_x"
        private const val KEY_Y = "placed_y"
        private const val KEY_SELECTED = "selected"
        private const val KEY_NOTE = "note"
    }
}

/**
 * Shows the captured image letterboxed like [SelectionView]. A tap is recorded only when
 * both its press and release land on the fitted image, so padding never becomes a point.
 */
class ControlMapView(context: Context, private val bitmap: Bitmap, private val onPlace: (NormalizedPoint) -> Unit) : View(context) {
    var placed: Map<GameControl, NormalizedPoint> = emptyMap()
        set(value) { field = value; invalidate() }
    var selected: GameControl? = null
        set(value) { field = value; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = Ui.dp(context, 13).toFloat() }
    private val imageBounds = RectF()
    private val labelBounds = RectF()
    private var pressInside = false

    init {
        contentDescription = "Captured game image. Tap to place the selected control."
        isFocusable = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        fitImage()
        paint.style = Paint.Style.FILL; paint.alpha = 255
        canvas.drawBitmap(bitmap, null, imageBounds, paint)
        val radius = Ui.dp(context, 7).toFloat()
        val pad = Ui.dp(context, 3).toFloat()
        placed.forEach { (control, point) ->
            val cx = imageBounds.left + point.x * imageBounds.width()
            val cy = imageBounds.top + point.y * imageBounds.height()
            val isSelected = control == selected
            paint.color = if (isSelected) Ui.warning else Ui.accent
            canvas.drawCircle(cx, cy, if (isSelected) radius + pad else radius, paint)
            val textWidth = labelPaint.measureText(control.title)
            val half = labelPaint.textSize / 2 + pad
            labelBounds.set(cx + radius + pad, cy - half, cx + radius + pad * 3 + textWidth, cy + half)
            paint.color = Color.argb(190, 16, 27, 32)
            canvas.drawRoundRect(labelBounds, pad, pad, paint)
            labelPaint.color = Ui.text
            canvas.drawText(control.title, labelBounds.left + pad * 2, cy + labelPaint.textSize / 3, labelPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        fitImage()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressInside = imageBounds.contains(event.x, event.y)
                return pressInside
            }
            MotionEvent.ACTION_UP -> {
                val inside = pressInside && imageBounds.contains(event.x, event.y)
                pressInside = false
                if (inside) {
                    onPlace(NormalizedPoint(normalizedX(event.x), normalizedY(event.y)))
                    performClick()
                }
                return inside
            }
            MotionEvent.ACTION_CANCEL -> {
                pressInside = false
                return false
            }
        }
        return false
    }

    private fun fitImage() {
        val scale = minOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        imageBounds.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
    }

    private fun normalizedX(x: Float) = ((x - imageBounds.left) / imageBounds.width()).coerceIn(0f, 1f)
    private fun normalizedY(y: Float) = ((y - imageBounds.top) / imageBounds.height()).coerceIn(0f, 1f)
}
