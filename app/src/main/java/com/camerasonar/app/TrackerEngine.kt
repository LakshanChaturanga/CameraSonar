package com.camerasonar.app

import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class Detection(val label: String, val score: Float, val box: RectF, val color: String)

/** Position in the gravity-aligned WORLD frame (x = east-ish, y = north-ish, z = up), metres. */
class Sample(val t: Double, val x: Float, val y: Float, val z: Float)

data class TrackSnap(
    val id: Int,
    val label: String,
    val box: RectF,
    val score: Float,
    val color: String,
    val distance: Float,
    val widthM: Float,
    val heightM: Float,
    val bearingDeg: Float,
    val speedMs: Float,
    val vx: Float,          // m/s, + = moving right in the camera view
    val vz: Float,          // m/s, depth rate: + = receding, - = approaching
    val ttc: Float,
    val truncated: Boolean,
    val sizeKnown: Boolean,
    val ageMs: Long,
    val headingDeg: Float,  // compass bearing to the object (NaN if no compass)
    val fusion: String,     // which distance cues were used
    val relative: Boolean,  // true while the phone itself is moving/translating
    val verified: Boolean = false   // name confirmed by the online model
) {
    val speedKmh get() = speedMs * 3.6f
    val motion: String
        get() = when {
            speedMs < 0.4f -> "STATIONARY"
            abs(vz) >= abs(vx) -> if (vz < 0) "APPROACHING" else "RECEDING"
            vx > 0 -> "MOVING RIGHT"
            else -> "MOVING LEFT"
        }
}

class Track(val id: Int, val label: String, val bornMs: Long) {
    var box = RectF()
    var score = 0f
    var color = ""
    var hits = 1
    var missed = 0
    var lastSeenMs = bornMs
    var distance = Float.NaN
    var widthM = 0f
    var heightM = 0f
    var bearingDeg = 0f
    var headingDeg = Float.NaN
    var fusion = "SIZE"
    var vx = 0f
    var vz = 0f
    var speed = 0f
    var ttc = Float.NaN
    var truncated = false
    var sizeKnown = true
    var nameOverride: String? = null
    var sizeOverride = 0f
    val samples = ArrayDeque<Sample>()

    fun snap(nowMs: Long, relative: Boolean) = TrackSnap(
        id, nameOverride ?: label, RectF(box), score, color, distance, widthM, heightM, bearingDeg,
        speed, vx, vz, ttc, truncated, sizeKnown, nowMs - bornMs, headingDeg, fusion, relative, nameOverride != null
    )
}

private class Cand(val ti: Int, val di: Int, val s: Float)

/**
 * Sensor-fused tracker:
 *  - boxes are pre-shifted by the camera rotation between frames, so matching survives fast pans
 *  - positions are stored in the world frame, so camera rotation never looks like object motion
 *  - distance fuses the object-size cue with a ground-plane cue (phone pitch + camera height)
 */
class ObjectTracker {
    private var nextId = 1
    private val tracks = mutableListOf<Track>()
    private var prevR: FloatArray? = null
    var camHeightM = 1.45f
    var onNewTrack: ((Track) -> Unit)? = null

    @Synchronized fun reset() { tracks.clear(); prevR = null }

    @Synchronized fun update(
        dets: List<Detection>, nowMs: Long, imgW: Int, imgH: Int, fpx: Float,
        R: FloatArray, Rabs: FloatArray?
    ): List<Track> {
        prevR?.let { pr ->
            val s = Geo.panShift(pr, R, fpx)
            val du = s[0] / imgW; val dv = s[1] / imgH
            if (abs(du) > 1e-4f || abs(dv) > 1e-4f) for (t in tracks) t.box.offset(du, dv)
        }
        prevR = R

        val cands = ArrayList<Cand>()
        for ((ti, t) in tracks.withIndex()) for ((di, d) in dets.withIndex()) {
            if (t.label != d.label) continue
            val iou = iou(t.box, d.box)
            val cd = centerDist(t.box, d.box)
            if (iou > 0.12f || cd < 0.12f) cands.add(Cand(ti, di, iou - cd))
        }
        cands.sortByDescending { it.s }
        val tUsed = BooleanArray(tracks.size)
        val dUsed = BooleanArray(dets.size)
        for (c in cands) {
            if (tUsed[c.ti] || dUsed[c.di]) continue
            tUsed[c.ti] = true; dUsed[c.di] = true
            val t = tracks[c.ti]; val d = dets[c.di]
            t.box = lerp(t.box, d.box, 0.65f)
            t.score = d.score; t.color = d.color
            t.hits++; t.missed = 0; t.lastSeenMs = nowMs
            measure(t, imgW, imgH, fpx, nowMs, R, Rabs)
        }
        for ((ti, t) in tracks.withIndex()) if (!tUsed[ti]) t.missed++
        for ((di, d) in dets.withIndex()) {
            if (dUsed[di]) continue
            val t = Track(nextId++, d.label, nowMs)
            t.box = RectF(d.box); t.score = d.score; t.color = d.color; t.lastSeenMs = nowMs
            measure(t, imgW, imgH, fpx, nowMs, R, Rabs)
            tracks.add(t)
            onNewTrack?.invoke(t)
        }
        tracks.removeAll { nowMs - it.lastSeenMs > 1000 }
        return tracks.filter { it.hits >= 2 && it.missed <= 3 }
    }

    /** Called with the online model's answer: better name and real-world size for this track. */
    @Synchronized fun applyOnline(id: Int, name: String, heightM: Float, widthM: Float) {
        val t = tracks.firstOrNull { it.id == id } ?: return
        t.nameOverride = name
        val base = ObjectSizes.get(t.label)
        val size = if (base.useWidth && widthM > 0f) widthM else heightM
        if (size in 0.02f..60f) { t.sizeOverride = size; t.distance = Float.NaN; t.samples.clear() }
    }

    private fun measure(t: Track, imgW: Int, imgH: Int, fpx: Float, nowMs: Long, R: FloatArray, Rabs: FloatArray?) {
        val base = ObjectSizes.get(t.label)
        val ref = if (t.sizeOverride > 0f) ObjectSizes.Ref(t.sizeOverride, base.useWidth, true) else base
        t.sizeKnown = ref.known
        val b = t.box
        val edge = 0.012f
        val truncDim = if (ref.useWidth) (b.left < edge || b.right > 1 - edge) else (b.top < edge || b.bottom > 1 - edge)
        t.truncated = truncDim

        // cue 1: apparent size (pinhole model)
        val px = (if (ref.useWidth) b.width() * imgW else b.height() * imgH).coerceAtLeast(2f)
        val dSize = (ref.meters * fpx / px).coerceIn(0.2f, 300f)

        // cue 2: ground plane – the box bottom's ray hits the floor camHeight below the phone
        var dGround = Float.NaN
        if (GroundClasses.contains(t.label) && b.bottom < 0.985f) {
            val ub = (b.centerX() - 0.5f) * imgW
            val vb = (b.bottom - 0.5f) * imgH
            val rw = Geo.mulR(R, ub / fpx, -vb / fpx, -1f)
            val down = -rw[2]
            if (down > 0.06f) dGround = (camHeightM / down).coerceIn(0.3f, 150f)
        }

        val sizeOk = !truncDim
        val groundOk = !dGround.isNaN()
        var dNew = Float.NaN
        when {
            sizeOk && groundOk && dGround / dSize in 0.5f..2f -> {
                val w = if (ref.known) 0.4f else 0.7f
                dNew = (1 - w) * dSize + w * dGround; t.fusion = "SIZE+GROUND"
            }
            sizeOk -> { dNew = dSize; t.fusion = "SIZE" }
            groundOk -> { dNew = dGround; t.fusion = "GROUND" }
        }
        if (t.distance.isNaN()) t.distance = if (dNew.isNaN()) dSize else dNew
        else if (!dNew.isNaN()) t.distance += 0.3f * (dNew - t.distance)

        val d = t.distance
        val cx = (b.centerX() - 0.5f) * imgW
        val cy = (b.centerY() - 0.5f) * imgH
        t.bearingDeg = Math.toDegrees(atan((cx / fpx).toDouble())).toFloat()
        t.widthM = b.width() * imgW * d / fpx
        t.heightM = b.height() * imgH * d / fpx
        if (Rabs != null) {
            val a = Geo.mulR(Rabs, cx / fpx, -cy / fpx, -1f)
            t.headingDeg = ((Math.toDegrees(atan2(a[0].toDouble(), a[1].toDouble())) + 360.0) % 360.0).toFloat()
        }

        // world-frame position: camera rotation cancels out, only real motion (or phone translation) remains
        val ts = nowMs / 1000.0
        val pw = Geo.mulR(R, cx / fpx * d, -cy / fpx * d, -d)
        t.samples.addLast(Sample(ts, pw[0], pw[1], pw[2]))
        while (t.samples.size > 16 || (t.samples.isNotEmpty() && ts - t.samples.first().t > 1.3)) t.samples.removeFirst()

        if (t.samples.size >= 4 && ts - t.samples.first().t >= 0.4) {
            val tt = t.samples.map { it.t }
            val vwx = slope(tt, t.samples.map { it.x.toDouble() })
            val vwy = slope(tt, t.samples.map { it.y.toDouble() })
            val vwz = slope(tt, t.samples.map { it.z.toDouble() })
            val dv = Geo.mulRT(R, vwx, vwy, vwz)
            t.vx = dv[0]            // right in the current view
            t.vz = -dv[2]           // depth rate (+ receding)
            val raw3 = sqrt(vwx * vwx + vwy * vwy + vwz * vwz)
            val gated = if (raw3 < 0.25f) 0f else raw3
            t.speed = t.speed * 0.6f + gated * 0.4f
            t.ttc = if (t.vz < -0.3f) t.distance / -t.vz else Float.NaN
        }
    }

    private fun slope(t: List<Double>, v: List<Double>): Float {
        val n = t.size
        val mt = t.average(); val mv = v.average()
        var num = 0.0; var den = 0.0
        for (i in 0 until n) { num += (t[i] - mt) * (v[i] - mv); den += (t[i] - mt) * (t[i] - mt) }
        return if (den < 1e-9) 0f else (num / den).toFloat()
    }

    private fun iou(a: RectF, b: RectF): Float {
        val l = max(a.left, b.left); val r = min(a.right, b.right)
        val tp = max(a.top, b.top); val bt = min(a.bottom, b.bottom)
        val inter = max(0f, r - l) * max(0f, bt - tp)
        val u = a.width() * a.height() + b.width() * b.height() - inter
        return if (u <= 0f) 0f else inter / u
    }

    private fun centerDist(a: RectF, b: RectF): Float {
        val dx = a.centerX() - b.centerX(); val dy = a.centerY() - b.centerY()
        return sqrt(dx * dx + dy * dy)
    }

    private fun lerp(a: RectF, b: RectF, k: Float) = RectF(
        a.left + (b.left - a.left) * k, a.top + (b.top - a.top) * k,
        a.right + (b.right - a.right) * k, a.bottom + (b.bottom - a.bottom) * k
    )
}
