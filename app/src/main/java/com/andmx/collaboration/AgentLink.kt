package com.andmx.collaboration

import android.content.Context
import com.andmx.workspace.DeviceSsh
import com.andmx.workspace.RemoteWorkspaceSpec
import com.andmx.workspace.RemoteWorkspaceStore
import com.andmx.workspace.shellWord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.util.UUID

@Serializable
internal data class AgentTarget(
    val profile: String = "",
    val location: String,
    val project: String,
    val backend: String,
    val fingerprint: String = "",
    val resume: String = "",
    val provider: String = "",
    val model: String = "",
) {
    val local get() = profile.isEmpty()
    val label get() = "$backend · $location" + if (model.isBlank()) "" else " · $model"
    fun matches(spec: RemoteWorkspaceSpec, pin: String?) =
        profile == spec.id && location == "${spec.sshTarget}:${spec.port}" &&
            project == spec.remotePath && fingerprint.isNotEmpty() && fingerprint == pin

    companion object {
        fun from(spec: RemoteWorkspaceSpec, pin: String, backend: String) =
            AgentTarget(spec.id, "${spec.sshTarget}:${spec.port}", spec.remotePath, backend, pin)
    }
}

@Serializable
internal data class Choice(val id: String, val name: String, val kind: String = "")

@Serializable
internal data class Setting(val id: String, val name: String, val value: String, val choices: List<Choice>)

@Serializable
internal data class Permission(val id: String, val title: String, val choices: List<Choice>)

@Serializable
internal data class HostFeatures(
    val available: List<String>, val git: Boolean, val files: Boolean, val writable: Boolean,
)

@Serializable
internal data class AgentSnapshot(
    val phase: String = "draft",
    val revision: Int = -1,
    val session: String = "",
    val path: String = "",
    val agent: String = "",
    val options: List<Setting> = emptyList(),
    val history: List<Choice> = emptyList(),
    val canLoad: Boolean = false,
    val historyText: String = "",
    val text: String = "",
    val note: String = "",
    val tools: List<String> = emptyList(),
    val deliveries: List<String> = emptyList(),
    val approvals: List<Permission> = emptyList(),
) {
    val finished get() = phase in setOf("done", "failed", "stopped")
}

@Serializable
internal data class Assignment(
    val target: AgentTarget,
    val prompt: String,
    val group: String,
    val role: String,
    val id: String = UUID.randomUUID().toString(),
    val after: String = "",
    val isolated: Boolean = false,
    val conversation: Long = 0,
    val snapshot: AgentSnapshot = AgentSnapshot(),
    val question: String = "",
    val accepted: Boolean = false,
    val scheduled: Boolean = false,
    val leader: Long = 0,
    val criteria: String = "",
) {
    val started get() = snapshot.phase != "draft"
    fun unlocked(all: List<Assignment>) = after.isEmpty() ||
        all.any { it.id == after && it.snapshot.phase == "done" && it.question.isBlank() }

    fun handoff() = "成果来源 · $role · ${target.label}\n${snapshot.path.ifBlank { target.project }}\n" +
        "任务 $id\n" + snapshot.deliveries.joinToString("\n", postfix = "\n") + snapshot.text.take(24000) +
        if (snapshot.tools.isEmpty()) "" else "\n工具记录\n" + snapshot.tools.takeLast(10).joinToString("\n")
}

internal fun assignments(first: AgentTarget, second: AgentTarget?, prompt: String, independent: Boolean, isolate: Boolean): List<Assignment> {
    require(prompt.isNotBlank() && prompt.length <= 64000)
    val group = UUID.randomUUID().toString()
    val parallel = second != null && independent
    val separate = parallel || isolate
    require(!separate || (first.resume.isEmpty() && second?.resume.orEmpty().isEmpty())) { "历史会话必须在原目录继续" }
    val lead = Assignment(first, prompt, group, if (parallel) "独立评审 A" else "执行", isolated = separate)
    if (second == null) return listOf(lead)
    val peer = Assignment(second, if (parallel) prompt else "请核对前一项任务的成果，并列出问题及验证依据。\n$prompt",
        group, if (parallel) "独立评审 B" else "复核", after = if (parallel) "" else lead.id, isolated = separate)
    return listOf(lead, peer)
}

internal val wire = Json { ignoreUnknownKeys = true; encodeDefaults = true }

internal class AgentLink(private val context: Context) {
    private val source by lazy { context.assets.open("collaboration/acp_host.py").bufferedReader().use { it.readText() } }

    fun resolve(target: AgentTarget): RemoteWorkspaceSpec {
        val spec = RemoteWorkspaceStore(context).profiles.value.firstOrNull { it.id == target.profile }
        check(spec != null && target.matches(spec, DeviceSsh.pin(context, spec))) { "主机、指纹或目录已改变，请恢复原连接" }
        return spec
    }

    private suspend fun exchange(target: AgentTarget, body: JsonObject): JsonObject = withContext(Dispatchers.IO) {
        val spec = resolve(target)
        val response = DeviceSsh.exec(context, spec, "python3 -c " + shellWord(source), wire.encodeToString(body))
        check(response.ok) { response.error ?: "远端需要 Python 3.8+ 和可用的 SSH 会话（${response.exitCode}）" }
        val obj = wire.parseToJsonElement(response.stdout.trimEnd().substringAfterLast('\n')).jsonObject
        obj["error"]?.let { error(it.jsonPrimitive.content) }
        obj
    }

    suspend fun probe(target: AgentTarget): HostFeatures {
        val raw = exchange(target, buildJsonObject {
            put("op", "probe")
            put("path", target.project)
            put("backend", target.backend)
        })
        return wire.decodeFromJsonElement(raw)
    }

    suspend fun request(
        task: Assignment, operation: String, value: String = "", key: String = "",
    ): AgentSnapshot? {
        val raw = exchange(task.target, buildJsonObject {
            put("op", operation)
            put("path", task.target.project)
            put("backend", task.target.backend)
            put("id", task.id)
            put("revision", task.snapshot.revision)
            when (operation) {
                "prepare" -> {
                    put("resume", task.target.resume)
                    put("isolated", task.isolated)
                }
                "configure" -> { put("key", key); put("value", value) }
                "send" -> put("prompt", task.prompt)
                "answer" -> { put("token", key); put("value", value) }
            }
        })
        if (raw["unchanged"]?.jsonPrimitive?.booleanOrNull == true) return null
        check(raw["source"]?.jsonPrimitive?.content == task.target.project &&
            raw["backend"]?.jsonPrimitive?.content == task.target.backend) { "主机返回了其他任务的状态" }
        return wire.decodeFromJsonElement(raw)
    }
}
