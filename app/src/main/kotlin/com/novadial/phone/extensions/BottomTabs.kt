package com.novadial.phone.extensions

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.View
import androidx.annotation.DrawableRes
import androidx.core.graphics.ColorUtils
import com.novadial.phone.R
import com.novadial.phone.databinding.ItemBottomTabBinding
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.getBottomNavigationBackgroundColor
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor

private const val INACTIVE_TAB_DIMMING = 0.35f

fun Context.updateBottomTabHighlight(view: View?, isActive: Boolean, @DrawableRes iconId: Int) {
    if (view == null) return

    val textColor = getProperTextColor()
    val highlightColor = getProperPrimaryColor()
    val inactiveColor = ColorUtils.blendARGB(textColor, getBottomNavigationBackgroundColor(), INACTIVE_TAB_DIMMING)

    ItemBottomTabBinding.bind(view).apply {
        tabItemIcon.setImageResource(iconId)
        if (isActive) {
            // the primary color can be anything, so use whichever theme color is easier to see on it
            val iconColor = listOf(textColor, getProperBackgroundColor())
                .maxBy { ColorUtils.calculateContrast(it, highlightColor) }
            tabItemIcon.setBackgroundResource(R.drawable.bottom_tab_highlight)
            tabItemIcon.backgroundTintList = ColorStateList.valueOf(highlightColor)
            tabItemIcon.applyColorFilter(iconColor)
        } else {
            tabItemIcon.background = null
            tabItemIcon.applyColorFilter(inactiveColor)
        }

        tabItemLabel.setTextColor(if (isActive) textColor else inactiveColor)
        // setTypeface() keeps an already bold typeface bold, so start from the regular one
        val regularTypeface = Typeface.create(tabItemLabel.typeface, Typeface.NORMAL)
        tabItemLabel.setTypeface(regularTypeface, if (isActive) Typeface.BOLD else Typeface.NORMAL)
    }
}
