package com.andmx.mcp

import java.net.URI
import kotlinx.serialization.json.*
import org.tomlj.Toml

internal const val INACTIVE_MCP = "#andmx-disabled "

internal data class ImportCandidate(
    val name: String, val config: McpServerConfig?, val warnings: List<String>, val blocked: String = "",
) {
    val selectable get() = config != null && blocked.isBlank()
}

internal object McpImport {
    private val reference = Regex("""\$\{([A-Za-z_][A-Za-z0-9_]*)[^}]*\}""")
    private val names = Regex("[A-Za-z0-9_.-]{1,100}")

    fun parse(raw: String, reserved: Set<String>): List<ImportCandidate> {
        require(raw.length <= 512 * 1024)
        val text = raw.removePrefix("\uFEFF").trim()
        val entries = try {
            readServers(text)
        } catch (_: StackOverflowError) {
            throw IllegalArgumentException("配置嵌套过深")
        }
        return parseEntries(entries, reserved)
    }

    private fun readServers(text: String): JsonObject =
        if (text.startsWith("{")) {
            val root = Json.parseToJsonElement(text).jsonObject
            (root["mcpServers"] ?: root["mcp_servers"] ?: root).jsonObject
        } else {
            val toml = Toml.parse(text)
            require(!toml.hasErrors())
            val table = requireNotNull(toml.getTable("mcp_servers"))
            Json.parseToJsonElement(table.toJson()).jsonObject
        }

    private fun parseEntries(entries: JsonObject, reserved: Set<String>): List<ImportCandidate> {
        require(entries.size in 1..100)
        val known = reserved.map { it.lowercase() }.toMutableSet()
        return entries.map { (name, data) ->
            when {
                !names.matches(name) -> ImportCandidate("无效名称", null, emptyList(), "名称只能包含字母、数字、点、横线和下划线")
                !known.add(name.lowercase()) -> ImportCandidate(name, null, emptyList(), "同名服务器已存在")
                else -> runCatching { candidate(name, data.jsonObject) }
                    .getOrElse { ImportCandidate(name, null, emptyList(), "配置格式或地址无效") }
            }
        }
    }

    private fun candidate(name: String, body: JsonObject): ImportCandidate {
        fun str(key: String): String = body[key]?.jsonPrimitive?.also { require(it.isString) }?.content.orEmpty()
        val type = str("type").ifBlank { str("transport") }.ifBlank { if ("url" in body) "http" else "stdio" }
        if (type !in setOf("stdio", "streamableHttp", "http", "sse")) {
            return ImportCandidate(name, null, emptyList(), "不兼容的传输类型")
        }
        val local = type == "stdio"
        val warnings = mutableListOf<String>()
        if (local) {
            val command = str("command")
            require("url" !in body && command.isNotBlank() && command.none { it.isISOControl() })
            warnings += "本机 Alpine 命令，启用后会执行"
        } else {
            require("command" !in body)
            val url = URI(str("url"))
            require(url.scheme in setOf("https", "http") && !url.host.isNullOrBlank() && url.userInfo == null)
            if (url.scheme == "http") warnings += "明文 HTTP"
        }
        if ("cwd" in body || "enabled_tools" in body || "disabled_tools" in body || "tool_approval" in body) {
            return ImportCandidate(name, null, emptyList(), "包含无法保留的目录或工具限制")
        }
        val env = (body["env"]?.jsonObject ?: JsonObject(emptyMap())).toMutableMap()
        val headers = ((body["http_headers"] ?: body["headers"])?.jsonObject ?: JsonObject(emptyMap())).toMutableMap()
        fun ref(key: String): String {
            require(key.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")))
            return "$" + "{" + key + "}"
        }
        body["env_vars"]?.jsonArray?.forEach {
            val key = it.jsonPrimitive.content
            env[key] = JsonPrimitive(ref(key))
        }
        body["env_http_headers"]?.jsonObject?.forEach { (key, v) -> headers[key] = JsonPrimitive(ref(v.jsonPrimitive.content)) }
        if ("bearer_token_env_var" in body) headers["Authorization"] = JsonPrimitive("Bearer " + ref(str("bearer_token_env_var")))
        require(if (local) headers.isEmpty() else env.isEmpty() && "args" !in body)
        require((env.entries + headers.entries).all { (key, value) ->
            names.matches(key) && value.jsonPrimitive.isString && value.jsonPrimitive.content.none { it == '\n' || it == '\r' }
        })
        if (env.isNotEmpty() || headers.isNotEmpty()) warnings += "含环境变量或请求头，预览已隐藏值"
        body["args"]?.jsonArray?.forEach { require(it.jsonPrimitive.isString) }
        require("mcpServers" !in body && "oauth" !in body && !("headers" in body && "http_headers" in body))
        val normalized = JsonObject(body + mapOf("name" to JsonPrimitive(name), "type" to JsonPrimitive(type),
            "env" to JsonObject(env), "headers" to JsonObject(headers)))
        val cfg = McpServerConfig.parseDraft(normalized.toString()).copy(direct = local)
        val missing = missing(cfg)
        if (missing.isNotEmpty()) warnings += "启用前需填写 " + missing.joinToString()
        return ImportCandidate(name, cfg, warnings)
    }

    fun missing(config: McpServerConfig) =
        reference.findAll(config.toLine()).map { it.groupValues[1] }.distinct().toList()
}
