package com.camerasonar.app

import com.google.mlkit.nl.translate.TranslateLanguage
import java.util.Locale

object Languages {
    data class Lang(val code: String, val english: String, val native: String, val offline: Boolean) {
        val display get() = if (native.equals(english, true) || native.isBlank()) english else "$native  ·  $english"
    }

    /** ML Kit languages work offline once their pack is downloaded. Sinhala is added as an online-only language. */
    val all: List<Lang> by lazy {
        val mlkit = TranslateLanguage.getAllLanguages().toSet()
        (mlkit + "si").map { c ->
            val loc = Locale.forLanguageTag(c)
            Lang(
                c,
                loc.getDisplayLanguage(Locale.ENGLISH).ifBlank { c },
                loc.getDisplayLanguage(loc).replaceFirstChar { it.uppercase() },
                c in mlkit
            )
        }.sortedWith(compareBy({ if (it.code == "si") 0 else if (it.code == "en") 1 else 2 }, { it.english }))
    }

    fun byCode(c: String?) = all.firstOrNull { it.code == c }
}
