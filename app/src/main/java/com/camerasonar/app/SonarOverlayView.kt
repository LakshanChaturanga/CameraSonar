package com.camerasonar.app

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Draws tracking boxes, the mini sonar/radar and OCR line boxes on top of the camera preview. */
class SonarOverlayView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    var imgW = 480
    var imgH = 640
    var tracks: List<TrackSnap> = emptyList()
    var selectedId = -1
    var textBoxes: List<RectF> = emptyList()
    var trackMode = true
        set(v) { field = v; invalidate() }
    /** 0..1 while a deep analysis runs (scan line sweeps over the selected object), -1 otherwise. */
    var scanProgress = -1f
    var onTrackTap: ((Int) -> Unit)? = null
    /** Live orientation + the orientation of the analysed frame: boxes are shifted so they stay glued to the preview. */
    var rotProvider: (() -> FloatArray)? = null
    var frameR: FloatArray = Geo.I
    var focalFrac = 0.785f
    private var shX = 0f
    private var shY = 0f

    private val neon = ctx.getColor(R.color.neon)
    private val grey = Color.parseColor("#9AA3B0")
    private val dens = resources.displayMetrics.density
    private fun dp(v: Float) = v * dens

    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(12f) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1f); color = Color.argb(90, 31, 162, 255) }
    private val path = Path()

    private fun map(r: RectF): RectF {
        val s = max(width / imgW.toFloat(), height / imgH.toFloat())
        val dx = (width - imgW * s) / 2f
        val dy = (height - imgH * s) / 2f
        return RectF(r.left * imgW * s + dx + shX, r.top * imgH * s + dy + shY,
            r.right * imgW * s + dx + shX, r.bottom * imgH * s + dy + shY)
    }

    private fun computeShift() {
        val now = rotProvider?.invoke()
        if (now == null || width == 0) { shX = 0f; shY = 0f; return }
        val s = Geo.panShift(frameR, now, focalFrac * imgH)
        val sc = max(width / imgW.toFloat(), height / imgH.toFloat())
        shX = (s[0] * sc).coerceIn(-width * 0.5f, width * 0.5f)
        shY = (s[1] * sc).coerceIn(-height * 0.5f, height * 0.5f)
    }

    override fun onDraw(c: Canvas) {
        computeShift()
        if (trackMode) { drawTracks(c); drawRadar(c) } else drawText(c)
        drawLevel(c)
        postInvalidateOnAnimation()
    }

    private fun drawText(c: Canvas) {
        boxPaint.strokeWidth = dp(1.5f); boxPaint.color = neon
        fill.color = Color.argb(40, 31, 162, 255)
        for (b in textBoxes) {
            val r = map(b); r.inset(-dp(3f), -dp(2f))
            c.drawRoundRect(r, dp(4f), dp(4f), fill)
            c.drawRoundRect(r, dp(4f), dp(4f), boxPaint)
        }
    }

    private fun bracket(c: Canvas, r: RectF, len: Float) {
        path.reset()
        path.moveTo(r.left, r.top + len); path.lineTo(r.left, r.top); path.lineTo(r.left + len, r.top)
        path.moveTo(r.right - len, r.top); path.lineTo(r.right, r.top); path.lineTo(r.right, r.top + len)
        path.moveTo(r.right, r.bottom - len); path.lineTo(r.right, r.bottom); path.lineTo(r.right - len, r.bottom)
        path.moveTo(r.left + len, r.bottom); path.lineTo(r.left, r.bottom); path.lineTo(r.left, r.bottom - len)
        c.drawPath(path, boxPaint)
    }

    private fun drawTracks(c: Canvas) {
        for (t in tracks) {
            val sel = t.id == selectedId
            val r = map(t.box)
            boxPaint.strokeWidth = if (sel) dp(2.6f) else dp(1.6f)
            boxPaint.color = if (sel) neon else grey
            if (sel) { fill.color = Color.argb(28, 31, 162, 255); c.drawRect(r, fill) }
            if (sel) {   // soft neon glow behind the selected object
                val keep = boxPaint.strokeWidth
                boxPaint.strokeWidth = dp(7f); boxPaint.color = Color.argb(55, 31, 162, 255)
                bracket(c, r, min(dp(22f), min(r.width(), r.height()) / 3f))
                boxPaint.strokeWidth = keep; boxPaint.color = neon
            }
            bracket(c, r, min(dp(22f), min(r.width(), r.height()) / 3f))

            val tag = buildString {
                append(t.label.uppercase()).append(" ").append(t.id)
                if (!t.distance.isNaN()) append("  ").append(fmtDist(t.distance))
            }
            textPaint.typeface = Fonts.monoBold
            val tw = textPaint.measureText(tag) + dp(14f)
            val th = dp(20f)
            val ty = if (r.top - th - dp(4f) < 0) r.bottom + dp(4f) else r.top - th - dp(4f)
            val tr = RectF(r.left, ty, r.left + tw, ty + th)
            fill.color = if (sel) neon else Color.argb(200, 24, 29, 36)
            c.drawRoundRect(tr, dp(6f), dp(6f), fill)
            textPaint.color = if (sel) Color.parseColor("#06121C") else Color.WHITE
            c.drawText(tag, tr.left + dp(7f), tr.bottom - dp(6f), textPaint)

            if (sel && scanProgress in 0f..1f) {
                val y = r.top + r.height() * (0.5f + 0.5f * sin(scanProgress * Math.PI * 6).toFloat())
                boxPaint.strokeWidth = dp(2f); boxPaint.color = Color.argb(230, 120, 210, 255)
                c.drawLine(r.left, y, r.right, y, boxPaint)
            }
        }
    }

    /** Artificial horizon at screen centre: tilts with the phone, turns neon when level. */
    private fun drawLevel(c: Canvas) {
        val r = rotProvider?.invoke() ?: return
        if (Math.hypot(r[6].toDouble(), r[7].toDouble()) < 0.35) return   // phone flat: roll undefined
        val roll = Math.toDegrees(Math.atan2(r[6].toDouble(), r[7].toDouble())).toFloat()
        val cx = width / 2f; val cy = height * 0.42f
        val level = kotlin.math.abs(roll) < 1.5f
        boxPaint.strokeWidth = dp(1.6f)
        boxPaint.color = if (level) neon else Color.argb(130, 255, 255, 255)
        c.save(); c.rotate(roll, cx, cy)
        c.drawLine(cx - dp(70f), cy, cx - dp(22f), cy, boxPaint)
        c.drawLine(cx + dp(22f), cy, cx + dp(70f), cy, boxPaint)
        c.restore()
        fill.color = boxPaint.color; c.drawCircle(cx, cy, dp(2f), fill)
    }

    private fun fmtDist(d: Float) = if (d < 10f) String.format("%.1f m", d) else String.format("%.0f m", d)

    private fun drawRadar(c: Canvas) {
        val rad = dp(54f)
        val cx = width - dp(14f) - rad
        val cy = dp(112f) + rad
        fill.color = Color.argb(150, 12, 16, 22); c.drawCircle(cx, cy, rad, fill)
        val maxD = tracks.maxOfOrNull { if (it.distance.isNaN()) 0f else it.distance } ?: 0f
        val range = listOf(4f, 8f, 15f, 30f, 60f).firstOrNull { maxD <= it * 0.9f } ?: 120f
        for (i in 1..3) c.drawCircle(cx, cy, rad * i / 3f, ring)
        // field-of-view wedge
        val fov = 35.0
        c.drawLine(cx, cy, cx + (rad * sin(Math.toRadians(-fov))).toFloat(), cy - (rad * cos(Math.toRadians(-fov))).toFloat(), ring)
        c.drawLine(cx, cy, cx + (rad * sin(Math.toRadians(fov))).toFloat(), cy - (rad * cos(Math.toRadians(fov))).toFloat(), ring)
        // sweep
        val ang = ((System.currentTimeMillis() % 2400L) / 2400f) * 360f
        val oval = RectF(cx - rad, cy - rad, cx + rad, cy + rad)
        for (i in 0 until 10) {
            fill.color = Color.argb(((10 - i) * 7), 31, 162, 255)
            c.drawArc(oval, ang - 90f - i * 4f, 4.5f, true, fill)
        }
        // dots
        for (t in tracks) {
            if (t.distance.isNaN()) continue
            val rr = min(t.distance / range, 1f) * rad
            val th = Math.toRadians(t.bearingDeg.toDouble())
            val x = cx + (rr * sin(th)).toFloat(); val y = cy - (rr * cos(th)).toFloat()
            fill.color = if (t.id == selectedId) neon else Color.WHITE
            c.drawCircle(x, y, if (t.id == selectedId) dp(4f) else dp(2.6f), fill)
        }
        textPaint.typeface = Fonts.mono; textPaint.color = grey; textPaint.textSize = dp(9f)
        c.drawText(String.format("%.0f m", range), cx - rad + dp(2f), cy + rad - dp(2f), textPaint)
        textPaint.textSize = dp(11f)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!trackMode) return false
        if (e.action == MotionEvent.ACTION_DOWN) return true
        if (e.action == MotionEvent.ACTION_UP) {
            val hit = tracks.filter { map(it.box).contains(e.x, e.y) }
                .minByOrNull { map(it.box).width() * map(it.box).height() }
            if (hit != null) { onTrackTap?.invoke(hit.id); performClick() }
            return true
        }
        return super.onTouchEvent(e)
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
