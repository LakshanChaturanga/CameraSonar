package com.camerasonar.app

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock

/** The 5 effects were cut from the supplied "data readout" sound pack. */
class SoundFx(ctx: Context) {
    enum class Fx(val res: Int) {
        SCAN(R.raw.sfx_scan_ping),        // radar ping: app start / switching to Track
        LOCK(R.raw.sfx_lock_on),          // a new object was locked
        SELECT(R.raw.sfx_select),         // taps, toggles, selecting an object
        ANALYZE(R.raw.sfx_analyze),       // deep analysis run
        TRANSLATE(R.raw.sfx_translate)    // translation finished
    }

    var enabled = true
    private val pool = SoundPool.Builder()
        .setMaxStreams(3)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        ).build()
    private val ids = HashMap<Fx, Int>()
    private val last = HashMap<Fx, Long>()

    init { Fx.values().forEach { ids[it] = pool.load(ctx, it.res, 1) } }

    fun play(fx: Fx, minGapMs: Long = 250) {
        if (!enabled) return
        val now = SystemClock.elapsedRealtime()
        if (now - (last[fx] ?: 0L) < minGapMs) return
        last[fx] = now
        ids[fx]?.let { pool.play(it, 1f, 1f, 1, 0, 1f) }
    }

    fun release() = pool.release()
}
