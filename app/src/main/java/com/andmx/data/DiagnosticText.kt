package com.andmx.data

import kotlinx.serialization.json.*

internal object DiagnosticText {
    private const val MASK = "[已隐藏]"
    private val privateFields = setOf("password", "passwd", "pwd", "secret", "key", "apikey", "auth", "authorization",
        "accesskey", "token", "accesstoken", "refreshtoken", "authtoken", "clientsecret", "credentials", "credential",
        "secretkey", "privatekey", "passphrase", "signature", "cookie", "setcookie", "proxyauthorization",
        "headers", "env", "environment", "config", "configuration", "settings", "sshpassword", "bearertoken")
    private val sensitiveMethod = Regex("""(?i)["']method["']\s*:\s*["'](?:ext\.(?:getSecret|setSecret|invokeSecret|settings\.get)|(?:config|settings|auth|credentials?)[./][^"']*)["']""")
    private val unsafeStructure = Regex("""(?i)["'](?:headers|credentials?|env|environment|config|configuration|settings|private[_-]?key|passphrase)["']\s*:\s*[\[{]""")
    private val query = Regex("""(?i)([?&](?:[^?&#=\s]{0,80}[-_])?(?:key|code|sig|auth|password|token|secret|signature|session|access_token|api_key|credential)=)[^&#\s"']*""")

    private fun hideJson(node: JsonElement, depth: Int): JsonElement {
        if (depth > 32) return JsonPrimitive(MASK)
        return when (node) {
            is JsonObject -> JsonObject(node.mapValues { (key, value) ->
                val normalized = key.filter { it.isLetterOrDigit() }.lowercase()
                if (normalized in privateFields || normalized.endsWith("apikey") ||
                    normalized.endsWith("token") || normalized.endsWith("password") || normalized.endsWith("secret"))
                    JsonPrimitive(MASK) else hideJson(value, depth + 1)
            })
            is JsonArray -> JsonArray(node.map { hideJson(it, depth + 1) })
            is JsonPrimitive -> if (node.isString) JsonPrimitive(scrub(node.content)) else node
        }
    }

    private val rules = listOf(
        Regex("""(?is)-----BEGIN [^-\r\n]*PRIVATE KEY-----.*?(?:-----END [^-\r\n]*PRIVATE KEY-----|$)"""),
        Regex("""(?im)\b(?:authorization|proxy-authorization|set-cookie|cookie)["']?\s*[:=]\s*[^\r\n]+"""),
        Regex("""(?i)\b(?:bearer|basic)\s+[\w/+~.=-]+"""),
        Regex("""(?i)\b(?:[\w.-]{0,80}[_-])?(?:api[_-]?key|access[_-]?key|secret|password|passwd|token|pwd|signature|credential|clientSecret|accessToken|refreshToken|authToken|private[_-]?key|passphrase|secretKey|bearerToken)["']?\s*[:=]\s*(?:"(?:\\.|[^"\\])*+"?|'[^']*'?|[^\s&,;]+)"""),
        Regex("""(?i)\b(?:sk-|gh[pousr]_|github_pat_|AKIA|xox[baprs]-)[\w-]{8,}"""),
        Regex("""(?i)(?<=://)[^/\s@]+@"""),
        Regex("""(?i)data:[\w.+/-]+;base64,[a-z0-9+/=]+"""),
    )

    private fun scrub(text: String): String {
        val plain = if ("\\\"" in text) text.replace("\\\"", "\"") else text
        if (sensitiveMethod.containsMatchIn(plain) || unsafeStructure.containsMatchIn(plain)) return MASK
        val urls = query.replace(plain) { it.groupValues[1] + MASK }
        return rules.fold(urls) { value, pattern -> pattern.replace(value, MASK) }
    }

    fun clean(text: String): String {
        if (text.isBlank()) return text
        if (sensitiveMethod.containsMatchIn(text)) return MASK
        val first = text.firstOrNull { !it.isWhitespace() }
        if ((first == '{' || first == '[') && text.length <= 512 * 1024) {
            val tree = try {
                Json.parseToJsonElement(text)
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: StackOverflowError) {
                return MASK
            }
            if (tree != null) return hideJson(tree, 0).toString()
        }
        return scrub(text)
    }
}

internal fun MessageEntity.sourceLabel(): String = when (role) {
    "user" -> "用户要求"
    "assistant" -> "模型建议"
    "tool" -> "工具结果 · $toolName · ${if (toolError) "失败" else "完成"}"
    else -> role
} + " · 对话 #$conversationId · 消息 #$id"

internal fun MessageEntity.sourceExcerpt(limit: Int) = sourceLabel() + "\n" + DiagnosticText.clean(content.take(limit))
