package com.andmx.ui2.markdown

internal fun streamingParagraph(source: String): String {
    val start = source.lastIndexOf('\n') + 1
    if (source.length - start !in 1..2048) return source
    val markers = ArrayDeque<String>()
    var label = -1
    var code = false
    var i = start
    while (i < source.length) {
        when {
            source[i] == '\\' -> i += 2
            source.startsWith("``", i) -> return source
            source[i] == '`' -> {
                code = !code
                i++
            }
            code -> i++
            source[i] == '[' -> label = i++
            label >= 0 && source.startsWith("](", i) -> {
                var depth = 1
                val end = i
                i += 2
                while (i < source.length && depth > 0) {
                    when (source[i++]) {
                        '\\' -> i++
                        '(' -> depth++
                        ')' -> depth--
                    }
                }
                if (depth > 0) {
                    val image = label > start && source[label - 1] == '!'
                    return source.substring(0, if (image) label - 1 else label) + source.substring(label + 1, end)
                }
                label = -1
            }
            source.startsWith("**", i) || source.startsWith("~~", i) -> {
                val marker = source.substring(i, i + 2)
                if (markers.lastOrNull() == marker) markers.removeLast()
                else if (source.getOrNull(i + 2)?.isWhitespace() == false) markers.addLast(marker)
                i += 2
            }
            else -> i++
        }
    }
    if (!code && markers.isEmpty()) return source
    return source + (if (code) "`" else "") + markers.asReversed().joinToString("")
}
