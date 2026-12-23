package com.camerasonar.app

import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.camerasonar.app.databinding.ActivityMenuBinding

/** Start menu: choose a page, change sound settings, see the credits. */
class MenuActivity : AppCompatActivity() {
    private lateinit var b: ActivityMenuBinding
    private lateinit var prefs: SharedPreferences
    private lateinit var sfx: SoundFx
    private val heights = floatArrayOf(1.0f, 1.25f, 1.45f, 1.6f, 1.8f)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMenuBinding.inflate(layoutInflater)
        setContentView(b.root)
        Fonts.init(this)

        val credit = SpannableString("CameraSonar Created by Lakshan Chaturanga")
        credit.setSpan(ForegroundColorSpan(getColor(R.color.neon)), 12, credit.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        b.credit.text = credit
        Fonts.apply(b.root)

        prefs = getSharedPreferences("camerasonar", MODE_PRIVATE)
        sfx = SoundFx(this)
        loadPrefs()

        b.cardTrack.setOnClickListener { sfx.play(SoundFx.Fx.SCAN, 0); open("track") }
        b.cardTranslate.setOnClickListener { sfx.play(SoundFx.Fx.TRANSLATE, 0); open("translate") }
        b.btnSettings.setOnClickListener { sfx.play(SoundFx.Fx.SELECT); b.settingsPanel.visibility = View.VISIBLE }
        b.btnAbout.setOnClickListener { sfx.play(SoundFx.Fx.SELECT); b.aboutPanel.visibility = View.VISIBLE }
        b.settingsClose.setOnClickListener { sfx.play(SoundFx.Fx.SELECT); b.settingsPanel.visibility = View.GONE }
        b.aboutClose.setOnClickListener { sfx.play(SoundFx.Fx.SELECT); b.aboutPanel.visibility = View.GONE }
        b.settingsPanel.setOnClickListener { }
        b.aboutPanel.setOnClickListener { }

        b.tgSfx.setOnClickListener {
            prefs.edit().putBoolean("sfx", !prefs.getBoolean("sfx", true)).apply(); loadPrefs(); sfx.play(SoundFx.Fx.SELECT)
        }
        b.tgBeep.setOnClickListener {
            prefs.edit().putBoolean("beep", !prefs.getBoolean("beep", true)).apply(); loadPrefs(); sfx.play(SoundFx.Fx.BEEP, 0)
        }
        b.tgOnline.setOnClickListener {
            prefs.edit().putBoolean("online", !prefs.getBoolean("online", true)).apply(); loadPrefs(); sfx.play(SoundFx.Fx.SELECT)
        }
        b.tgKey.setOnClickListener { sfx.play(SoundFx.Fx.SELECT); askKey() }
        b.tgHeight.setOnClickListener {
            val cur = prefs.getFloat("camHeight", 1.45f)
            val i = heights.indexOfFirst { it == cur }.let { if (it < 0) 2 else it }
            prefs.edit().putFloat("camHeight", heights[(i + 1) % heights.size]).apply(); loadPrefs(); sfx.play(SoundFx.Fx.SELECT)
        }
        sfx.play(SoundFx.Fx.SCAN, 0)
    }

    private fun loadPrefs() {
        val s = prefs.getBoolean("sfx", true); val bp = prefs.getBoolean("beep", true)
        sfx.enabled = true; sfx.beepEnabled = true       // menu sounds always preview
        b.tgSfx.text = "SOUND EFFECTS      ${if (s) "ON" else "OFF"}"
        b.tgBeep.text = "RADAR BEEP         ${if (bp) "ON" else "OFF"}"
        b.tgSfx.setBackgroundResource(if (s) R.drawable.bg_chip_active else R.drawable.bg_chip)
        b.tgBeep.setBackgroundResource(if (bp) R.drawable.bg_chip_active else R.drawable.bg_chip)
        b.tgHeight.text = String.format(java.util.Locale.US, "PHONE HEIGHT      %.2f m", prefs.getFloat("camHeight", 1.45f))
        val on = prefs.getBoolean("online", true)
        b.tgOnline.text = "SMART RECOGNITION   ${if (on) "ON" else "OFF"}"
        b.tgOnline.setBackgroundResource(if (on) R.drawable.bg_chip_active else R.drawable.bg_chip)
        val k = prefs.getString("apiKey", "") ?: ""
        b.tgKey.text = if (k.isBlank()) "API KEY (optional)  NOT SET" else "API KEY          …" + k.takeLast(4)
        sfx.enabled = s
    }

    private fun askKey() {
        val input = android.widget.EditText(this).apply {
            hint = "sk-ant-…"; setSingleLine(true)
            setText(prefs.getString("apiKey", ""))
        }
        val box = android.widget.FrameLayout(this).apply { setPadding(56, 24, 56, 0); addView(input) }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Anthropic API key").setView(box)
            .setPositiveButton("Save") { _, _ -> prefs.edit().putString("apiKey", input.text.toString().trim()).apply(); loadPrefs() }
            .setNeutralButton("Clear") { _, _ -> prefs.edit().remove("apiKey").apply(); loadPrefs() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun open(mode: String) = startActivity(Intent(this, MainActivity::class.java).putExtra("mode", mode))

    override fun onBackPressed() {
        when {
            b.settingsPanel.visibility == View.VISIBLE -> b.settingsPanel.visibility = View.GONE
            b.aboutPanel.visibility == View.VISIBLE -> b.aboutPanel.visibility = View.GONE
            else -> super.onBackPressed()
        }
    }

    override fun onDestroy() { super.onDestroy(); sfx.release() }
}
