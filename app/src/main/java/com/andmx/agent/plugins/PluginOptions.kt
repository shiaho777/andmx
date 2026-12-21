package com.andmx.agent.plugins

import android.content.Context
import com.andmx.agent.ext.ExtensionSecrets
import com.andmx.agent.plugins.mobile.MobilePluginConfig
import com.andmx.exec.files.GuestFs
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

internal object PluginOptions {
    const val ANDROID = "andmx-android-dev"
    private val keyPattern = Regex("[A-Za-z][A-Za-z0-9_-]{0,63}")
    private val androidFields = listOf(
        Field("sdk_path", "Android SDK 根目录，空则自动探测"),
        Field("default_avd", "默认 AVD 名称"),
        Field("api_level", "默认 API level"),
        Field("build_tools_version", "build-tools 版本"),
        Field("system_image_variant", "系统镜像类型"),
        Field("system_image_abi", "ABI，空则自动"),
        Field("jdk_major", "JDK 主版本"),
    )

    @Serializable
    data class Field(val key: String, val label: String, val type: String = "text", val choices: List<String> = emptyList())

    data class Snapshot(val id: String, val fields: List<Field>, val values: Map<String, String>, val revision: Long)

    fun parse(text: String): List<Field> {
        val fields = Json.decodeFromString<List<Field>>(text)
        require(fields.size <= 32 && fields.distinctBy { it.key }.size == fields.size)
        fields.forEach {
            require(it.key.matches(keyPattern) && it.label.length in 1..100 && it.label.none(Char::isISOControl))
            require(it.type in listOf("text", "choice", "credential"))
            require((it.type == "choice") == it.choices.isNotEmpty() && it.choices.size <= 32)
            require(it.choices.all { value -> value.length in 1..100 && value.none(Char::isISOControl) })
        }
        return fields
    }

    fun error(id: String, field: Field, value: String): String? {
        if (value.length > 1024 || value.any(Char::isISOControl)) return "最长 1024 字符，不允许控制字符"
        if (value.isEmpty()) return null
        if (field.type == "choice" && value !in field.choices) return "请选择声明的选项"
        if (field.type == "credential" && !value.matches(keyPattern)) return "仅填写本插件的凭据名称"
        if (id != ANDROID) return null
        return when (field.key) {
            "api_level", "jdk_major" -> if (value.toIntOrNull() !in 1..999) "请输入 1–999 的整数" else null
            "build_tools_version" -> if (!value.matches(Regex("""\d+\.\d+\.\d+(-[a-zA-Z0-9.]+)?"""))) "例如 35.0.0" else null
            "sdk_path" -> if (!value.startsWith('/')) "请输入绝对路径" else null
            else -> if (!value.matches(Regex("[a-zA-Z0-9_][a-zA-Z0-9_.-]*"))) "名称含不支持的字符" else null
        }
    }

    private fun prefs(context: Context, id: String) = context.getSharedPreferences(
        if (id == ANDROID) "andmx_mobile_plugin_config" else "andmx_plugin_options_$id", Context.MODE_PRIVATE,
    )

    @Synchronized
    fun load(context: Context, id: String): Snapshot {
        require(id.matches(Regex("[A-Za-z0-9_-][A-Za-z0-9._-]{0,127}")))
        val fs = GuestFs(context)
        val path = "${PluginSystem.PLUGINS_DIR}/$id/andmx-settings.json"
        val fields = when {
            id == ANDROID -> androidFields
            !fs.exists(path) -> emptyList()
            else -> parse(fs.readText(path, 32768))
        }
        val store = prefs(context, id)
        val values = if (id == ANDROID) MobilePluginConfig.allAndroid(context) else fields.associate {
            it.key to store.getString("${it.type}.${it.key}", "").orEmpty()
        }
        return Snapshot(id, fields, values, store.getLong("_revision", 0))
    }

    class Invalid(val errors: Map<String, String>) : IllegalArgumentException("请检查标记的字段")

    @Synchronized
    fun save(context: Context, original: Snapshot, values: Map<String, String>): Snapshot {
        val id = original.id
        check(load(context, id) == original) { "配置或字段已变化，草稿已保留。请核对后重新加载" }
        require(values.keys == original.values.keys)
        val changes = prefs(context, id).edit()
        val errors = mutableMapOf<String, String>()
        original.fields.forEach { field ->
            val value = values.getValue(field.key)
            val problem = error(id, field, value)
            if (problem != null) errors[field.key] = problem
            else if (field.type == "credential" && value.isNotEmpty() && !ExtensionSecrets.create(context).exists(id, value)) {
                errors[field.key] = "本插件没有该凭据，请先在扩展内授权"
            }
            val prefix = if (id == ANDROID) "android" else field.type
            changes.putString("$prefix.${field.key}", value)
        }
        if (errors.isNotEmpty()) throw Invalid(errors)
        check(changes.putLong("_revision", original.revision + 1).commit()) { "写入失败，请重新加载核对" }
        return load(context, id)
    }

    fun exposed(context: Context, id: String, secrets: ExtensionSecrets): JsonObject {
        if (id == ANDROID) return JsonObject(emptyMap())
        val snapshot = load(context, id)
        return buildJsonObject {
            snapshot.fields.forEach { field ->
                val value = snapshot.values.getValue(field.key)
                if (error(id, field, value) != null) return@forEach
                if (field.type != "credential") put(field.key, value)
                else if (value.isNotBlank() && secrets.exists(id, value)) put(field.key, secrets.handle(id, value))
            }
        }
    }
}
