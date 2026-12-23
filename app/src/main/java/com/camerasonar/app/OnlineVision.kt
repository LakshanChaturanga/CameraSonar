package com.camerasonar.app

import android.graphics.Bitmap
import android.util.Base64
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

class OnlineResult(
    val name: String, val category: String, val description: String,
    val color: String, val heightM: Float, val widthM: Float, val confidence: String,
    val source: String = "ONLINE AI"
)

/**
 * "Second opinion" on an object, three levels (best first):
 *  1. Anthropic vision API – needs your own API key (optional, most accurate)
 *  2. Free keyless online AI (Pollinations, best effort – a free community service that may be slow or change)
 *  3. Google ML Kit image labeling – free, no key, runs on the phone, works offline
 */
object OnlineVision {
    private const val MODEL = "claude-haiku-5-5"

    private fun prompt(guess: String) =
        "Identify the main object in this cropped camera photo as precisely as you can. " +
            "A small on-device detector guessed \"$guess\" and may be wrong. " +
            "Reply with ONLY a JSON object, no other text: " +
            "{\"name\": specific common name (e.g. \"water bottle\", \"office chair\", \"Toyota Corolla\"), " +
            "\"category\": short category, \"description\": one short sentence, " +
            "\"color\": main colour, \"typical_height_m\": number (real-world height of this object when upright), " +
            "\"typical_width_m\": number, \"confidence\": \"high\" or \"medium\" or \"low\"}"

    private fun jpegB64(crop: Bitmap, maxSide: Int): String {
        val m = maxOf(crop.width, crop.height)
        val bmp = if (m > maxSide) {
            val k = maxSide.toFloat() / m
            Bitmap.createScaledBitmap(crop, (crop.width * k).toInt().coerceAtLeast(1), (crop.height * k).toInt().coerceAtLeast(1), true)
        } else crop
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, baos)
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private fun parse(reply: String, guess: String, source: String): OnlineResult {
        val j = JSONObject(reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1))
        return OnlineResult(
            j.optString("name", guess).ifBlank { guess },
            j.optString("category", ""), j.optString("description", ""), j.optString("color", ""),
            j.optDouble("typical_height_m", 0.0).toFloat(), j.optDouble("typical_width_m", 0.0).toFloat(),
            j.optString("confidence", ""), source
        )
    }

    private fun readBody(c: HttpURLConnection): String =
        (if (c.responseCode in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""

    /** 1. Anthropic Messages API (own key). */
    suspend fun identify(apiKey: String, crop: Bitmap, guess: String): OnlineResult = withContext(Dispatchers.IO) {
        val content = JSONArray()
            .put(JSONObject().put("type", "image").put("source", JSONObject()
                .put("type", "base64").put("media_type", "image/jpeg").put("data", jpegB64(crop, 768))))
            .put(JSONObject().put("type", "text").put("text", prompt(guess)))
        val body = JSONObject().put("model", MODEL).put("max_tokens", 300)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))

        val c = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true
        c.connectTimeout = 8000; c.readTimeout = 25000
        c.setRequestProperty("content-type", "application/json")
        c.setRequestProperty("x-api-key", apiKey.trim())
        c.setRequestProperty("anthropic-version", "2023-06-01")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        val text = readBody(c)
        if (code == 401) throw Exception("Invalid API key")
        if (code == 429) throw Exception("Rate limited – try again shortly")
        if (code !in 200..299) throw Exception("Online recognition error $code")
        val reply = JSONObject(text).getJSONArray("content").getJSONObject(0).getString("text")
        parse(reply, guess, "ONLINE AI")
    }

    /** 2. Free keyless OpenAI-compatible vision endpoint (best effort). */
    suspend fun identifyFree(crop: Bitmap, guess: String): OnlineResult = withContext(Dispatchers.IO) {
        val url = "data:image/jpeg;base64," + jpegB64(crop, 512)
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt(guess)))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", url)))
        val body = JSONObject().put("model", "openai").put("max_tokens", 300)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))

        val c = URL("https://text.pollinations.ai/openai").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true
        c.connectTimeout = 8000; c.readTimeout = 30000
        c.setRequestProperty("content-type", "application/json")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        val text = readBody(c)
        if (code !in 200..299) throw Exception("Free AI service unavailable ($code)")
        val reply = JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        parse(reply, guess, "FREE ONLINE AI")
    }

    private val labeler by lazy {
        ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.55f).build())
    }

    /** 3. On-device ML Kit labels (400+ everyday categories) compared with the detector's guess. */
    suspend fun localOpinion(crop: Bitmap, guess: String): OnlineResult? = try {
        val labels = labeler.process(InputImage.fromBitmap(crop, 0)).await().sortedByDescending { it.confidence }.take(3)
        if (labels.isEmpty()) null else {
            val g = guess.lowercase()
            val agree = labels.any { val t = it.text.lowercase(); t.contains(g) || g.contains(t) }
            val top = labels.first()
            val pct = (top.confidence * 100).toInt()
            when {
                agree -> OnlineResult(guess, "", "On-device check agrees ($pct%).", "", 0f, 0f, "", "ON-DEVICE")
                top.confidence >= 0.75f -> OnlineResult(top.text, "", "Looks like “${top.text}” ($pct%); the detector said “$guess”.", "", 0f, 0f, "", "ON-DEVICE")
                else -> OnlineResult(guess, "", "Also looks like: " + labels.joinToString(", ") { it.text }, "", 0f, 0f, "", "ON-DEVICE")
            }
        }
    } catch (e: Exception) { null }
}
