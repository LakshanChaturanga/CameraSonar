package com.camerasonar.app

import android.graphics.Bitmap
import android.graphics.RectF
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

enum class OcrScript(val label: String) {
    AUTO("AUTO"), LATIN("LATIN"), CHINESE("中文"), DEVANAGARI("देवनागरी"), JAPANESE("日本語"), KOREAN("한국어")
}

class OcrResult(val text: String, val lines: List<RectF>)

/** On-device OCR. All script models are bundled in the APK, so no network is ever needed. */
class TextEngine {
    private val latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val zh = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    private val deva = TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    private val ja = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    private val ko = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    private val autoOrder = listOf(latin, zh, deva, ja, ko)
    private var autoIdx = 0

    private fun client(s: OcrScript): TextRecognizer = when (s) {
        OcrScript.LATIN -> latin
        OcrScript.CHINESE -> zh
        OcrScript.DEVANAGARI -> deva
        OcrScript.JAPANESE -> ja
        OcrScript.KOREAN -> ko
        OcrScript.AUTO -> autoOrder[autoIdx]
    }

    /** Blocking – call from the analysis thread only. */
    fun recognize(bmp: Bitmap, script: OcrScript): OcrResult {
        val r = Tasks.await(client(script).process(InputImage.fromBitmap(bmp, 0)))
        val boxes = ArrayList<RectF>()
        val sb = StringBuilder()
        for (block in r.textBlocks) {
            for (line in block.lines) {
                line.boundingBox?.let {
                    boxes.add(RectF(it.left.toFloat() / bmp.width, it.top.toFloat() / bmp.height,
                        it.right.toFloat() / bmp.width, it.bottom.toFloat() / bmp.height))
                }
            }
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(block.text)
        }
        val text = sb.toString().trim()
        // AUTO mode: keep the script that found text, otherwise rotate to the next script each frame
        if (script == OcrScript.AUTO && text.length < 2) autoIdx = (autoIdx + 1) % autoOrder.size
        return OcrResult(text, boxes)
    }

    fun close() { listOf(latin, zh, deva, ja, ko).forEach { it.close() } }
}
