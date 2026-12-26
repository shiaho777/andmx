package com.andmx.ui2.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

object UiLang {
    var tag by mutableStateOf("zh")
        private set

    fun apply(locale: String) {
        val next = when (locale) {
            "en", "en-US" -> "en"
            "zh", "zh-CN" -> "zh"
            else -> if (Locale.getDefault().language.startsWith("zh")) "zh" else "en"
        }
        com.andmx.i18n.Language.tag = next
        if (tag != next) tag = next
    }
}

typealias AppStrings = com.andmx.i18n.AppStrings

fun tr(text: String): String {
    UiLang.tag
    return com.andmx.i18n.tr(text)
}
