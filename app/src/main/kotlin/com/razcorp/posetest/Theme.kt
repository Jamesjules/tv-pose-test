package com.razcorp.posetest

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface

/** One place for the look of the app. Drop heading.ttf / body.ttf into app/src/main/assets/fonts/ to change the fonts. */
object Theme {
    val ink = Color.rgb(14, 20, 46)
    val midnight = Color.rgb(28, 34, 84)
    val grapeDark = Color.rgb(70, 32, 120)
    val coral = Color.rgb(255, 107, 107)
    val sun = Color.rgb(255, 201, 60)
    val mint = Color.rgb(72, 219, 166)
    val sky = Color.rgb(86, 180, 255)
    val grape = Color.rgb(156, 110, 255)
    val cream = Color.rgb(255, 247, 235)
    val muted = Color.rgb(160, 175, 205)

    var heading: Typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
    var body: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun load(ctx: Context) {
        try { heading = Typeface.createFromAsset(ctx.assets, "fonts/heading.ttf") } catch (_: Throwable) {}
        try { body = Typeface.createFromAsset(ctx.assets, "fonts/body.ttf") } catch (_: Throwable) {}
    }
}
