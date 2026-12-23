package com.camerasonar.app

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock

/** Effects cut from the supplied sound packs (data-readout pack, radar beep, Analyzer.mp4). */
class SoundFx(ctx: Context) {
    enum class Fx(val res: Int) {
        SCAN(R.raw.sfx_scan_ping),        // app start, switching to TRACK
        LOCK(R.raw.sfx_lock_on),          // you lock an object
        SELECT(R.raw.sfx_select),         // taps, toggles
        ANALYZE(R.raw.sfx_analyzer),      // deep analysis (6 s, from Analyzer.mp4)
        TRANSLATE(R.raw.sfx_translate),   // translation finished
        BEEP(R.raw.sfx_radar_beep)        // radar beep: pitch = how close, bursts = how many objects
    }

    var enabled = true
    var beepEnabled = true
    private val pool = SoundPool.Builder()
        .setMaxStreams(6)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        ).build()
    private val ids = java.util.concurrent.ConcurrentHashMap<Fx, Int>()
    private val last = java.util.concurrent.ConcurrentHashMap<Fx, Long>()
    private val streams = java.util.concurrent.ConcurrentHashMap<Fx, Int>()

    init { Fx.values().forEach { ids[it] = pool.load(ctx, it.res, 1) } }

    fun play(fx: Fx, minGapMs: Long = 250, rate: Float = 1f, volume: Float = 1f) {
        if (!enabled) return
        if (fx == Fx.BEEP && !beepEnabled) return
        val now = SystemClock.elapsedRealtime()
        if (now - (last[fx] ?: 0L) < minGapMs) return
        last[fx] = now
        ids[fx]?.let { streams[fx] = pool.play(it, volume, volume, 1, 0, rate.coerceIn(0.5f, 2f)) }
    }

    fun stop(fx: Fx) { streams[fx]?.let { pool.stop(it) } }

    fun release() = pool.release()
}
