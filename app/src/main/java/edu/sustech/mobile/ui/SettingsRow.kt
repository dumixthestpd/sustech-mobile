package edu.sustech.mobile.ui

import android.content.Context
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.view.Gravity
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import edu.sustech.mobile.R

/** One whole-row destination, with a wrapping label and a decorative trailing chevron. */
class SettingsRow @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private val icon = ImageView(context)
    private val title = TextView(context)
    private val summary = TextView(context)
    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(72)
        setPaddingRelative(dp(18), dp(12), dp(16), dp(12))
        isClickable = true
        isFocusable = true
        context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).apply {
            background = getDrawable(0)
            recycle()
        }
        icon.imageTintList = ColorStateList.valueOf(context.getColor(R.color.brand))
        icon.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(icon, LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(16) })
        val labels = LinearLayout(context).apply { orientation = VERTICAL }
        title.apply { textSize = 16f; setTextColor(context.getColor(R.color.ink)); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        summary.apply { textSize = 12f; setTextColor(context.getColor(R.color.ink_muted)); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        labels.addView(title, LayoutParams(-1, -2))
        labels.addView(summary, LayoutParams(-1, -2).apply { topMargin = dp(4) })
        addView(labels, LayoutParams(0, -2, 1f))
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_settings_chevron)
            imageTintList = ColorStateList.valueOf(context.getColor(R.color.ink_muted))
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LayoutParams(dp(20), dp(20)).apply { marginStart = dp(8) })
    }
    fun show(label: Int, detail: String, image: Int, action: () -> Unit) {
        title.setText(label)
        summary.text = detail
        summary.visibility = if (detail.isBlank()) GONE else VISIBLE
        icon.setImageResource(image)
        contentDescription = listOf(title.text, detail).filter { it.isNotBlank() }.joinToString(", ")
        setOnClickListener { action() }
    }
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = android.widget.Button::class.java.name
    }
}
