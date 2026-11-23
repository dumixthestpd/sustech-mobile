package edu.sustech.mobile.ui

import android.content.res.ColorStateList
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import edu.sustech.mobile.R
import java.util.WeakHashMap

/** Styling follows the first displayed card, independently of its service type. */
object HomeCardStyler {
    private data class Baseline(val text: ColorStateList, val tint: ColorStateList?, val background: android.graphics.drawable.Drawable.ConstantState?, val stroke: ColorStateList?, val ripple: ColorStateList?)
    private val baselines = WeakHashMap<TextView, Baseline>()
    fun apply(card: View, emphasized: Boolean) {
        val context = card.context
        (card as? MaterialCardView)?.apply {
            setCardBackgroundColor(context.getColor(if (emphasized) R.color.hero_background else R.color.surface))
            strokeColor = context.getColor(if (emphasized) R.color.hero_background else R.color.divider)
        }
        fun visit(view: View) {
            if(view is edu.sustech.mobile.ui.tis.HomeDayPreview)view.emphasize(emphasized)
            if (view.tag == "palette_exempt") return
            if (view is TextView) {
                val base = baselines.getOrPut(view) { Baseline(view.textColors, (view as? MaterialButton)?.backgroundTintList, view.background?.constantState, (view as? MaterialButton)?.strokeColor, (view as? MaterialButton)?.rippleColor) }
                when (view) {
                    is Chip -> {
                        view.chipBackgroundColor = context.getColorStateList(if (emphasized) R.color.hero_choice_surface else R.color.paper_choice_surface)
                        view.setTextColor(context.getColorStateList(if (emphasized) R.color.hero_choice_text else R.color.paper_choice_text))
                    }
                    is MaterialButton -> {
                        view.setTextColor(if (emphasized) ColorStateList.valueOf(context.getColor(R.color.white)) else base.text)
                        view.backgroundTintList = if (emphasized) ColorStateList.valueOf(android.graphics.Color.TRANSPARENT) else base.tint
                        view.strokeColor = if (emphasized) ColorStateList.valueOf(0x88ffffff.toInt()) else base.stroke
                        view.rippleColor = if (emphasized) ColorStateList.valueOf(0x22ffffff) else base.ripple
                    }
                    is AppCompatButton -> {
                        view.setTextColor(if (emphasized) ColorStateList.valueOf(context.getColor(R.color.white)) else base.text)
                        view.setBackgroundResource(if (emphasized) R.drawable.paper_hero_action else R.drawable.paper_action)
                    }
                    else -> {
                        view.setTextColor(if (emphasized) ColorStateList.valueOf(context.getColor(R.color.white)) else base.text)
                        if (base.background != null) view.background = if (emphasized) context.getDrawable(R.drawable.paper_hero_tag) else base.background.newDrawable(context.resources)
                    }
                }
            }
            if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
        }
        visit(card)
    }
}
