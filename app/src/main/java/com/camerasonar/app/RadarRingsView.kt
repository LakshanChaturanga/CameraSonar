package com.camerasonar.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.max

/** Animated sonar rings + sweep used as the menu background. */
class RadarRingsView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val f = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val grid = Paint().apply { color = Color.argb(18, 150, 170, 200); strokeWidth = 1f }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val d = resources.displayMetrics.density
        var x = 0f
        while (x < w) { c.drawLine(x, 0f, x, h, grid); x += 36f * d }
        var y = 0f
        while (y < h) { c.drawLine(0f, y, w, y, grid); y += 36f * d }

        val cx = w / 2f; val cy = h * 0.26f
        val maxR = max(w, h) * 0.75f
        val t = (System.currentTimeMillis() % 4000L) / 4000f
        for (i in 0 until 4) {
            val k = (t + i / 4f) % 1f
            p.strokeWidth = 1.5f * d
            p.color = Color.argb(((1f - k) * 110).toInt(), 31, 162, 255)
            c.drawCircle(cx, cy, k * maxR, p)
        }
        val ang = (System.currentTimeMillis() % 3200L) / 3200f * 360f
        val oval = RectF(cx - maxR * 0.5f, cy - maxR * 0.5f, cx + maxR * 0.5f, cy + maxR * 0.5f)
        for (i in 0 until 14) {
            f.color = Color.argb((14 - i) * 4, 31, 162, 255)
            c.drawArc(oval, ang - 90f - i * 3f, 3.4f, true, f)
        }
        postInvalidateOnAnimation()
    }
}
