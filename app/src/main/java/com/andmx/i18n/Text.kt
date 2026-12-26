package com.andmx.i18n

object Language {
    @Volatile var tag = "zh"
        internal set
}

fun tr(text: String): String {
    if (Language.tag != "en") return text
    AppStrings.lookup(text)?.let { return it }
    for (phrase in phraseTemplates) {
        val matched = phrase.regex.matchEntire(text) ?: continue
        val args = matched.groupValues.drop(1).map { AppStrings.lookup(it) ?: it }.toTypedArray()
        return runCatching { phrase.english.format(*args) }.getOrDefault(text)
    }
    return text
}
