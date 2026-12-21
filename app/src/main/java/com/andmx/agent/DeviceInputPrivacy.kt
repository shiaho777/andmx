package com.andmx.agent

import com.andmx.llm.ApiToolCall
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal object DeviceInputPrivacy {
    fun safe(name: String, args: JsonObject): JsonObject {
        if (name == "DeferredToolCall") {
            val nested = args["input"] as? JsonObject ?: return args
            val tool = (args["name"] as? JsonPrimitive)?.content ?: return args
            val filtered = safe(tool, nested)
            return if (filtered === nested) args else JsonObject(args + ("input" to filtered))
        }
        if (name !in setOf("computer", "android_ui_type_text") || "text" !in args) return args
        return JsonObject(args + ("text" to JsonPrimitive("••••")))
    }

    fun preview(name: String?, raw: String, partial: Boolean = false): String {
        if (name.isNullOrEmpty()) return ""
        if (name !in setOf("computer", "android_ui_type_text", "DeferredToolCall")) return raw
        if (partial) return ""
        val args = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return "{}"
        val filtered = safe(name, args)
        return if (filtered === args) raw else filtered.toString()
    }

    fun record(call: ApiToolCall): ApiToolCall {
        val safe = preview(call.function.name, call.function.arguments)
        return if (safe == call.function.arguments) call else call.copy(function = call.function.copy(arguments = safe))
    }
}
