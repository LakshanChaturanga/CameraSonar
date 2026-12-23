package com.camerasonar.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import java.util.Locale
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Collects every motion/environment sensor the phone has and turns it into things the tracker can use:
 *  - GAME_ROTATION_VECTOR (gyro+accel fusion): drift-free-ish orientation -> world-frame tracking, pan compensation
 *  - ROTATION_VECTOR (+magnetometer): absolute compass heading of the camera and of tracked objects
 *  - GYROSCOPE: motion-blur gate (skip frames during fast pans)
 *  - ACCELEROMETER: camera-translation detector (when you walk, speeds are only relative)
 *  - LIGHT: low-light warning / torch hint     - PROXIMITY: pause when the phone is covered
 *  - PRESSURE (barometer): relative altitude   - MAGNETIC_FIELD: compass reliability
 */
class SensorHub(ctx: Context) : SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private fun s(t: Int): Sensor? = sm.getDefaultSensor(t)

    private val sGame = s(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val sAbs = s(Sensor.TYPE_ROTATION_VECTOR)
    private val sGyro = s(Sensor.TYPE_GYROSCOPE)
    private val sAcc = s(Sensor.TYPE_ACCELEROMETER)
    private val sLight = s(Sensor.TYPE_LIGHT)
    private val sProx = s(Sensor.TYPE_PROXIMITY)
    private val sBaro = s(Sensor.TYPE_PRESSURE)
    private val sMag = s(Sensor.TYPE_MAGNETIC_FIELD)

    val found: List<String> get() = listOfNotNull(
        sGame?.let { "GAME-ROT" }, sAbs?.let { "ROT" }, sGyro?.let { "GYRO" }, sAcc?.let { "ACCEL" },
        sMag?.let { "MAG" }, sLight?.let { "LIGHT" }, sProx?.let { "PROX" }, sBaro?.let { "BARO" }
    )

    // ---- orientation ring buffer (so a camera frame can be matched to the rotation at its timestamp)
    private val N = 64
    private val ringT = LongArray(N)
    private val ringR = Array(N) { Geo.I }
    private var head = 0
    private var count = 0

    @Volatile var rotAbs: FloatArray? = null
    @Volatile var gyroMag = 0f          // rad/s, smoothed
    @Volatile var accDyn = 0f           // m/s², |a|-g, smoothed  (camera translation / walking)
    @Volatile var lux = -1f
    @Volatile var near = false
    @Volatile var magUt = Float.NaN
    @Volatile private var pressure = Float.NaN
    private var basePressure = Float.NaN
    private val m = FloatArray(9)

    val hasOrientation get() = sGame != null || sAbs != null
    val blurry get() = gyroMag > 1.2f
    val translating get() = accDyn > 0.7f
    val lowLight get() = lux in 0f..12f
    val steadiness: Int get() = (100f - gyroMag * 60f - accDyn * 15f).coerceIn(0f, 100f).toInt()

    @Synchronized private fun push(ts: Long, r: FloatArray) {
        ringT[head] = ts; ringR[head] = r
        head = (head + 1) % N; if (count < N) count++
    }

    @Synchronized fun latest(): FloatArray = if (count == 0) Geo.I else ringR[(head - 1 + N) % N]

    /** Orientation closest in time to a camera frame (timestamp in ns, elapsed-realtime clock). */
    @Synchronized fun rotationAt(tsNs: Long): FloatArray {
        if (count == 0) return Geo.I
        var best = (head - 1 + N) % N
        var bd = Long.MAX_VALUE
        for (i in 0 until count) {
            val d = abs(ringT[i] - tsNs)
            if (d < bd) { bd = d; best = i }
        }
        return if (bd > 250_000_000L) latest() else ringR[best]
    }

    fun start() {
        basePressure = Float.NaN
        val fast = SensorManager.SENSOR_DELAY_GAME
        sGame?.let { sm.registerListener(this, it, fast) }
        sAbs?.let { sm.registerListener(this, it, fast) }
        sGyro?.let { sm.registerListener(this, it, fast) }
        sAcc?.let { sm.registerListener(this, it, fast) }
        sMag?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        sLight?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        sProx?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        sBaro?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() = sm.unregisterListener(this)

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(m, e.values)
                push(e.timestamp, m.copyOf())
            }
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(m, e.values)
                val r = m.copyOf(); rotAbs = r
                if (sGame == null) push(e.timestamp, r)   // fall back to the magnetometer-based vector
            }
            Sensor.TYPE_GYROSCOPE -> {
                val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
                gyroMag += 0.3f * (g - gyroMag)
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val a = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
                accDyn += 0.15f * (abs(a - SensorManager.GRAVITY_EARTH) - accDyn)
            }
            Sensor.TYPE_LIGHT -> lux = e.values[0]
            Sensor.TYPE_PROXIMITY -> near = e.values[0] < (e.sensor.maximumRange.coerceAtMost(5f))
            Sensor.TYPE_PRESSURE -> {
                pressure = if (pressure.isNaN()) e.values[0] else pressure + 0.1f * (e.values[0] - pressure)
                if (basePressure.isNaN()) basePressure = pressure
            }
            Sensor.TYPE_MAGNETIC_FIELD ->
                magUt = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
        }
    }

    /** Camera pitch above the horizon in degrees (negative = looking down). */
    fun pitchDeg(): Float = Math.toDegrees(asin((-latest()[8]).coerceIn(-1f, 1f).toDouble())).toFloat()

    /** Compass heading of the camera's optical axis, 0..360, or NaN without a compass. */
    fun headingDeg(): Float {
        val r = rotAbs ?: return Float.NaN
        return ((Math.toDegrees(atan2((-r[2]).toDouble(), (-r[5]).toDouble())) + 360.0) % 360.0).toFloat()
    }

    fun altitudeDelta(): Float =
        if (pressure.isNaN() || basePressure.isNaN()) Float.NaN else SensorManager.getAltitude(basePressure, pressure)

    fun strip(): String {
        val l1 = ArrayList<String>(); val l2 = ArrayList<String>()
        if (sGyro != null || sAcc != null) l1.add("STEADY ${steadiness}%")
        headingDeg().let { if (!it.isNaN()) l1.add(String.format(Locale.US, "HDG %03.0f° %s", it, compass(it))) }
        if (hasOrientation) l1.add(String.format(Locale.US, "PITCH %+.0f°", pitchDeg()))
        if (lux >= 0f) l2.add(if (lowLight) "LOW LIGHT ${lux.toInt()} lx" else "${lux.toInt()} lx")
        altitudeDelta().let { if (!it.isNaN()) l2.add(String.format(Locale.US, "ΔALT %+.1f m", it)) }
        if (!magUt.isNaN()) l2.add(String.format(Locale.US, "MAG %.0f µT%s", magUt, if (magUt < 22f || magUt > 70f) " ⚠" else ""))
        if (translating) l2.add("MOVING")
        if (near) l2.add("COVERED · PAUSED")
        val a = l1.joinToString("  ·  "); val b = l2.joinToString("  ·  ")
        return if (b.isEmpty()) a else "$a\n$b"
    }

    companion object {
        private val names = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        fun compass(deg: Float) = names[(((deg + 22.5f) % 360f) / 45f).toInt().coerceIn(0, 7)]
    }
}
