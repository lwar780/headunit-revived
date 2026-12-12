package com.andrerinas.openheadunit.main

import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.andrerinas.openheadunit.theme.ThemeTokens

/**
 * Paints plain views with a [ThemeTokens] palette. Only API-1 drawing calls (GradientDrawable
 * colour/corner/stroke, TextView text colour) are used, so this is safe at minSdk 16, and no
 * Context is kept: every helper reads density and resources off the view it is given.
 */
object ThemeApply {

    /** Converts dp to px using the view's own resources, rounding like the platform does. */
    fun dpToPx(view: View, dp: Float): Int =
        (dp * view.resources.displayMetrics.density + 0.5f).toInt()

    /** Root wash: a top-to-bottom [ThemeTokens.gradientStart] to [gradientEnd] panel. */
    fun applyGradientBackground(view: View, tokens: ThemeTokens) {
        view.background = GradientDrawable().apply {
            orientation = GradientDrawable.Orientation.TOP_BOTTOM
            setColors(intArrayOf(tokens.gradientStart, tokens.gradientEnd))
            cornerRadius = dpToPx(view, tokens.cornerRadiusDp).toFloat()
        }
    }

    /** An elevated card, with an optional 1dp soft-accent hairline. */
    fun applyCardStyle(view: View, tokens: ThemeTokens, accentStroke: Boolean = false) {
        view.background = GradientDrawable().apply {
            setColor(tokens.surfaceElevated)
            cornerRadius = dpToPx(view, tokens.cornerRadiusDp).toFloat()
            if (accentStroke) setStroke(dpToPx(view, 1f), tokens.accentSoft)
        }
    }

    /** A control-centre pill/tile: the soft accent wash at the pill radius. */
    fun applyPillStyle(view: View, tokens: ThemeTokens) {
        view.background = GradientDrawable().apply {
            setColor(tokens.accentSoft)
            cornerRadius = dpToPx(view, tokens.pillRadiusDp).toFloat()
        }
    }

    /** Paints every TextView under [view] (itself included) with the theme's primary text. */
    fun applyTextColors(view: View, tokens: ThemeTokens) {
        if (view is TextView) {
            view.setTextColor(tokens.textPrimary)
        } else if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                applyTextColors(view.getChildAt(index), tokens)
            }
        }
    }
}
