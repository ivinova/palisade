package com.ivinova.palisade

import android.util.TypedValue
import android.view.View

/**
 * The theme's touch feedback: a soft grey ripple when pressed (and a light tint for mouse hover or keyboard
 * focus). Use this instead of android.R.drawable.list_selector_background, whose old pressed/focused
 * state is a bright yellow-orange.
 */
fun View.setRippleBackground(borderless: Boolean = false) {
    val tv = TypedValue()
    context.theme.resolveAttribute(
        if (borderless) android.R.attr.selectableItemBackgroundBorderless else android.R.attr.selectableItemBackground,
        tv, true,
    )
    setBackgroundResource(tv.resourceId)
}
