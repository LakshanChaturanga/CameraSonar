package com.camerasonar.app

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class TranslateResult(val text: String, val src: String?, val mode: String)

/**
 * 1) Offline: ML Kit translation (language packs download once, ~30 MB each, then work with no network).
 * 2) Online fallback: used for languages ML Kit has no pack for (e.g. Sinhala) or when a pack isn't downloaded yet.
 */
class TranslateEngine {
    private val langId = LanguageIdentification.getClient()
    private val translators = HashMap<String, Translator>()
    private val mlkit = TranslateLanguage.getAllLanguages().toSet()

    suspend fun detect(text: String): String? = try {
        val c = langId.identifyLanguage(text).await()
        if (c == "und") null else (TranslateLanguage.fromLanguageTag(c) ?: c.substringBefore('-'))
    } catch (e: Exception) { null }

    /** Fire-and-forget: pre-download the offline pack for a language (English <-> lang). */
    suspend fun preload(code: String) {
        if (code !in mlkit || code == "en") return
        try { translatorFor("en", code).downloadModelIfNeeded(DownloadConditions.Builder().build()).await() } catch (_: Exception) {}
        try { translatorFor(code, "en").downloadModelIfNeeded(DownloadConditions.Builder().build()).await() } catch (_: Exception) {}
    }

    private fun translatorFor(src: String, dst: String): Translator =
        translators.getOrPut("$src>$dst") {
            Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(dst).build())
        }

    suspend fun translate(text: String, from: String?, to: String, online: Boolean): TranslateResult {
        val src = from ?: detect(text)
        if (src != null && src == to) return TranslateResult(text, src, "SAME LANGUAGE")

        if (src != null && src in mlkit && to in mlkit) {
            try {
                val t = translatorFor(src, to)
                withTimeout(if (online) 90_000 else 4_000) {
                    t.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
                }
                return TranslateResult(t.translate(text).await(), src, "OFFLINE")
            } catch (_: Exception) { /* fall through to online */ }
        }
        if (online) {
            try { return googleOnline(text, src ?: "auto", to, src) } catch (_: Exception) {}
        }
        val why = if (to !in mlkit || (src != null && src !in mlkit))
            "This language pair needs an internet connection (no offline pack exists for it)."
        else "The offline pack for this pair isn't downloaded yet. Connect once and it will download automatically."
        return TranslateResult(why, src, "UNAVAILABLE")
    }

    private suspend fun googleOnline(text: String, sl: String, tl: String, src: String?): TranslateResult =
        withContext(Dispatchers.IO) {
            val out = StringBuilder()
            for (chunk in chunk(text, 1200)) {
                val url = URL(
                    "https://translate.googleapis.com/translate_a/single?client=gtx&sl=$sl&tl=$tl&dt=t&q=" +
                        URLEncoder.encode(chunk, "UTF-8")
                )
                val c = url.openConnection() as HttpURLConnection
                c.connectTimeout = 6000; c.readTimeout = 9000
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) CameraSonar")
                val body = c.inputStream.bufferedReader().use { it.readText() }
                val arr = JSONArray(body).getJSONArray(0)
                for (i in 0 until arr.length()) out.append(arr.getJSONArray(i).optString(0, ""))
                out.append('\n')
            }
            TranslateResult(out.toString().trim(), src, "ONLINE")
        }

    private fun chunk(text: String, max: Int): List<String> {
        val res = ArrayList<String>(); val cur = StringBuilder()
        for (line in text.split('\n')) {
            if (cur.length + line.length + 1 > max && cur.isNotEmpty()) { res.add(cur.toString()); cur.clear() }
            cur.append(line.take(max)).append('\n')
        }
        if (cur.isNotBlank()) res.add(cur.toString())
        return res
    }

    fun close() { translators.values.forEach { it.close() }; langId.close() }
}
