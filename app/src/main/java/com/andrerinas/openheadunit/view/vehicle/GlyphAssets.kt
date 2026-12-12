package com.andrerinas.openheadunit.view.vehicle

import android.content.Context
import android.graphics.drawable.Drawable
import androidx.annotation.ColorInt
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.DrawableCompat
import com.andrerinas.openheadunit.R

/**
 * Minimal reusable drawable assets for the vehicle glyph: one car-body silhouette and one
 * seamless road tile (for BitmapShader/tileMode reuse). Both are tiny XML vectors, tinted at
 * runtime — the view never redraws geometry.
 *
 * [body] and [roadTile] are lazily inflated once per instance; [tinted] returns an independently
 * tinted copy so callers can recolor per draw state without mutating the shared drawable.
 */
class GlyphAssets(private val context: Context) {

    val body: Drawable by lazy { AppCompatResources.getDrawable(context, R.drawable.vehicle_glyph_body)!! }
    val roadTile: Drawable by lazy { AppCompatResources.getDrawable(context, R.drawable.vehicle_glyph_road_tile)!! }

    /** Independently tinted copy of [drawable]; shared original stays untouched. */
    fun tinted(drawable: Drawable, @ColorInt color: Int): Drawable =
        DrawableCompat.wrap(drawable.mutate()).also { DrawableCompat.setTint(it, color) }
}