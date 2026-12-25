package com.jh.wuwa

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView

object Ui {
    // The colours of the desktop version.
    val background = Color.rgb(18, 21, 26)
    val rail = Color.rgb(23, 27, 33)
    val surface = Color.rgb(28, 33, 40)
    val raised = Color.rgb(41, 48, 58)
    val border = Color.rgb(45, 52, 62)
    val text = Color.rgb(242, 244, 247)
    val muted = Color.rgb(160, 170, 182)
    val accent = Color.rgb(108, 184, 246)
    val primary = Color.rgb(0, 120, 212)
    val selected = Color.rgb(21, 47, 74)
    val warning = Color.rgb(255, 199, 127)

    fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    fun label(context: Context, value: String, size: Float = 15f, color: Int = text, bold: Boolean = false) =
        TextView(context).apply {
            this.text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(dp(context, 3).toFloat(), 1f)
        }

    fun rounded(context: Context, color: Int, radius: Int = 8, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(context, radius).toFloat()
        stroke?.let { setStroke(dp(context, 1), it) }
    }

    /** A background that shows touches. */
    fun touchable(context: Context, color: Int, radius: Int = 8, stroke: Int? = null) = RippleDrawable(
        ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), rounded(context, color, radius, stroke), rounded(context, Color.WHITE, radius),
    )

    fun icon(context: Context, resource: Int, size: Int = 24, tint: Int? = text) = ImageView(context).apply {
        setImageResource(resource)
        tint?.let { imageTintList = ColorStateList.valueOf(it) }
        scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LinearLayout.LayoutParams(dp(context, size), dp(context, size))
    }

    /** One line of settings: what it is on the left, the control on the right. */
    fun setting(context: Context, title: String, hint: String, control: View) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        val gap = dp(context, 10)
        setPadding(0, gap, 0, gap)
        val words = column(context)
        words.addView(label(context, title, 14f, bold = true))
        if (hint.isNotEmpty()) words.addView(label(context, hint, 12f, muted))
        addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = gap })
        addView(control, LinearLayout.LayoutParams(0, -2, 1f))
    }

    fun spinner(context: Context, titles: List<String>, picked: (Int) -> Unit = {}) = Spinner(context).apply {
        adapter = object : ArrayAdapter<String>(context, android.R.layout.simple_spinner_dropdown_item, titles) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                super.getView(position, convertView, parent).apply { (this as TextView).textSize = 13f }
        }
        background = touchable(context, raised, stroke = border)
        minimumHeight = dp(context, 40)
        setPopupBackgroundDrawable(rounded(context, raised, stroke = border))
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = picked(position)
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    fun input(context: Context, hint: String) = EditText(context).apply {
        this.hint = hint
        setTextColor(Ui.text)
        setHintTextColor(muted)
        textSize = 14f
        isSingleLine = true
        background = rounded(context, raised, stroke = border)
        minimumHeight = dp(context, 40)
        setPadding(dp(context, 12), 0, dp(context, 12), 0)
        // In landscape the keyboard covers nearly the whole page, so its full screen editor stays allowed.
        imeOptions = EditorInfo.IME_ACTION_DONE
    }

    fun column(context: Context, padding: Int = 0) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val p = dp(context, padding)
        setPadding(p, p, p, p)
    }

    fun panel(context: Context) = column(context, 14).apply {
        background = rounded(context, surface, 10, border)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(context, 12) }
    }

    fun button(context: Context, title: String, primary: Boolean = false, action: () -> Unit) = Button(context).apply {
        text = title
        isAllCaps = false
        textSize = 14f
        minHeight = dp(context, 44)
        minimumHeight = minHeight
        stateListAnimator = null
        setTextColor(Ui.text)
        background = if (primary) touchable(context, Ui.primary) else touchable(context, raised, stroke = border)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(context, 8) }
        setOnClickListener { action() }
    }

    fun row(context: Context, vararg buttons: Button) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        buttons.forEachIndexed { index, it ->
            addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) marginStart = dp(context, 8) })
        }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(context, 8) }
    }

    fun gap(parent: LinearLayout, height: Int = 10) {
        parent.addView(View(parent.context), LinearLayout.LayoutParams(1, dp(parent.context, height)))
    }

    fun insetRoot(activity: Activity, root: View) {
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        root.requestApplyInsets()
    }
}
