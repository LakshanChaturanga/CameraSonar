package com.camerasonar.app

import android.content.Context
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/** Fonts bundled in assets/fonts (all SIL OFL): Tektur (titles), JetBrains Mono (readouts), Outfit (body). */
object Fonts {
    var title: Typeface = Typeface.DEFAULT_BOLD
    var mono: Typeface = Typeface.MONOSPACE
    var monoBold: Typeface = Typeface.MONOSPACE
    var body: Typeface = Typeface.DEFAULT
    var bodyBold: Typeface = Typeface.DEFAULT_BOLD

    fun init(ctx: Context) {
        title = load(ctx, "tektur_medium.ttf", title)
        mono = load(ctx, "jetbrains_mono.ttf", mono)
        monoBold = load(ctx, "jetbrains_mono_bold.ttf", monoBold)
        body = load(ctx, "outfit_regular.ttf", body)
        bodyBold = load(ctx, "outfit_bold.ttf", bodyBold)
    }

    private fun load(ctx: Context, file: String, fallback: Typeface): Typeface =
        try { Typeface.createFromAsset(ctx.assets, "fonts/$file") } catch (e: Exception) { fallback }

    /** android:tag="title" -> Tektur, "mono" -> JetBrains Mono Bold, anything else -> Outfit. */
    fun apply(v: View) {
        if (v is ViewGroup) for (i in 0 until v.childCount) apply(v.getChildAt(i))
        if (v is TextView) v.typeface = when (v.tag) {
            "title" -> title
            "mono" -> monoBold
            "bodybold" -> bodyBold
            else -> body
        }
    }
}
