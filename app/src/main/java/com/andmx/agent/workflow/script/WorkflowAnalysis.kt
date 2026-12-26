package com.andmx.agent.workflow.script

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class WorkflowAnalysis(
    val ok: Boolean,
    val diagnostics: List<CompileDiagnostic>,
    val declaredArtifacts: List<DeclaredArtifact>,
    val modelReferences: List<ModelReference>,
    val siteGraph: SiteGraph?,
    val raw: JsonObject,
) {
    val compileFailed: Boolean get() = !ok

    /** 只有 `FANOUT_ACTOR_NAME` 这一条**不扣下图**：它描述的是运行期撞名，不是脚本不可分析。 */
    val withholdsGraphs: Boolean
        get() = diagnostics.any { it.code != WorkflowDiagnosticCode.FANOUT_ACTOR_NAME }

    fun hasCode(code: Int): Boolean = diagnostics.any { it.code == code }

    companion object {
        val EMPTY = WorkflowAnalysis(
            ok = false,
            diagnostics = emptyList(),
            declaredArtifacts = emptyList(),
            modelReferences = emptyList(),
            siteGraph = null,
            raw = JsonObject(emptyMap()),
        )
    }
}

data class CompileDiagnostic(
    val code: Int,
    val line: Int,
    val column: Int,
    val message: String,
) {
    /** 这条诊断来自工作流自己的规则（9001..9012），而不是 TypeScript 的类型检查。 */
    val isAuthoringRule: Boolean
        get() = code in WorkflowDiagnosticCode.AUTHORING_RULE_RANGE

    fun render(): String = "$line:$column: $message"
}

data class DeclaredArtifact(val id: String, val kind: String)

data class ModelReference(val name: String, val line: Int, val column: Int)

data class NamePattern(val head: String?, val tail: String?)

enum class SiteKind(val wire: String) {
    ASK("ask"),
    WORLD_READ("world-read"),
    JOIN("join"),
    FAN_OUT("fan-out"),
    HOLE("hole"),
    SOURCE("source"),
    SINK("sink"),
    ;

    companion object {
        fun from(wire: String): SiteKind? = entries.firstOrNull { it.wire == wire }
    }
}

data class SiteGraph(
    val nodes: List<SiteNode>,
    val actors: List<ActorSite>,
    val edges: List<SiteEdge>,
)

data class SiteNode(
    val id: String,
    val kind: String,
    val loc: ScriptLoc?,
    val label: String,
    val labelPattern: NamePattern?,
    val actors: List<String>,
    val within: String?,
    val artifactType: String?,
) {
    val kindOrNull: SiteKind? get() = SiteKind.from(kind)
}

data class ActorSite(
    val id: String,
    val loc: ScriptLoc,
    val name: String?,
    val namePattern: NamePattern?,
    val within: String?,
)

data class SiteEdge(
    val from: String,
    val to: String,
    val kind: String,
    /** 一旦宽化规则沿见证路径触发过就是 false。 */
    val exact: Boolean,
    /** join 入参 / 元素位置（当 join 实参是静态数组字面量时）。 */
    val port: Int?,
    /** 产出者产物的类型名；`context` 边与不可知时缺席。 */
    val type: String?,
)

data class ScriptLoc(val line: Int, val column: Int)

object WorkflowDiagnosticCode {
    /** 9001：facade 可调用对象逃进值空间，没有站点。 */
    const val FACADE_SITING = 9001

    /** 9002：schema 诊断。 */
    const val SCHEMA = 9002

    /** 9003：`world.run` 的 `cmd` 必须是字面量（确认窗展示的命令集在编译期闭合）。 */
    const val WORLD_RUN_LITERAL = 9003

    /** 9004：phase 标记必须是语句位置上的字面量名字。 */
    const val PHASE_MARKER = 9004

    /** 9005：字面量 actor 重名的正门在运行期，这一趟把看得穿的部分提前。 */
    const val DUPLICATE_ACTOR_NAME = 9005

    /** 9006：fan-out 里的静态 actor 名。**唯一不扣下图**的一条。 */
    const val FANOUT_ACTOR_NAME = 9006

    /** 9007：产物 id 必须是编译期字面量。 */
    const val ARTIFACT_DECLARATION = 9007

    /** 9008：产物声明被提升后位置不合法。 */
    const val ARTIFACT_HOISTING = 9008

    /** 9009：同一 id 不横跨两种成员。 */
    const val ARTIFACT_PRIMARY_CONFLICT = 9009

    /** 9010：子代理模型名的集合必须封闭。 */
    const val MODEL_REFERENCE = 9010

    /** 9011：脚本点名的模型在**本机**模型目录里解不出来。改的是脚本，不是参数。 */
    const val MODEL_UNRESOLVED = 9011

    /** 9012：留白（`hole`）的编译期规则。 */
    const val HOLE = 9012

    /** TS1184「修饰符不能出现在这里」——脚本体被编译进函数体，所以顶层 `declare`/`export` 都错。 */
    const val MISPLACED_MODIFIER = 1184

    val AUTHORING_RULE_RANGE = 9001..9012
}

object WorkflowAnalysisCodec {

    fun decode(root: JsonObject): WorkflowAnalysis = WorkflowAnalysis(
        ok = root.bool("ok") ?: false,
        diagnostics = root.objects("diagnostics").map(::decodeDiagnostic),
        declaredArtifacts = root.objects("declaredArtifacts").map { a ->
            DeclaredArtifact(id = a.string("id").orEmpty(), kind = a.string("kind").orEmpty())
        },
        modelReferences = root.objects("modelReferences").map { m ->
            ModelReference(
                name = m.string("name").orEmpty(),
                line = m.int("line") ?: 0,
                column = m.int("column") ?: 0,
            )
        },
        siteGraph = root.object_("graph")?.let(::decodeSiteGraph),
        raw = root,
    )

    /** `compile` 档只有两个字段，不必走整条 decode。 */
    fun decodeCompileOutcome(root: JsonObject): CompileOutcome = CompileOutcome(
        ok = root.bool("ok") ?: false,
        diagnostics = root.objects("diagnostics").map(::decodeDiagnostic),
    )

    fun decodeSnippet(root: JsonObject): SnippetPreparation = SnippetPreparation(
        ok = root.bool("ok") ?: false,
        diagnostics = root.objects("diagnostics").map(::decodeDiagnostic),
        lowered = root.string("lowered"),
    )

    private fun decodeDiagnostic(d: JsonObject): CompileDiagnostic = CompileDiagnostic(
        code = d.int("code") ?: 0,
        line = d.int("line") ?: 0,
        column = d.int("column") ?: 0,
        message = d.string("message").orEmpty(),
    )

    private fun decodeSiteGraph(graph: JsonObject): SiteGraph = SiteGraph(
        nodes = graph.objects("nodes").map { n ->
            SiteNode(
                id = n.string("id").orEmpty(),
                kind = n.string("kind").orEmpty(),
                loc = n.object_("loc")?.let(::decodeLoc),
                label = n.string("label").orEmpty(),
                labelPattern = n.object_("labelPattern")?.let(::decodePattern),
                actors = n.strings("actors"),
                within = n.string("within"),
                artifactType = n.string("artifactType"),
            )
        },
        actors = graph.objects("actors").map { a ->
            ActorSite(
                id = a.string("id").orEmpty(),
                // ActorSite.loc 在上游是必填的，缺了当 1:1 处理，绝不抛——图残缺好过没有图。
                loc = a.object_("loc")?.let(::decodeLoc) ?: ScriptLoc(1, 1),
                name = a.string("name"),
                namePattern = a.object_("namePattern")?.let(::decodePattern),
                within = a.string("within"),
            )
        },
        edges = graph.objects("edges").map { e ->
            SiteEdge(
                from = e.string("from").orEmpty(),
                to = e.string("to").orEmpty(),
                kind = e.string("kind").orEmpty(),
                // 上游 `exact` 是必填布尔；缺省按 false 处理，是宽化方向，不会假装精确。
                exact = e.bool("exact") ?: false,
                port = e.int("port"),
                type = e.string("type"),
            )
        },
    )

    private fun decodeLoc(loc: JsonObject): ScriptLoc =
        ScriptLoc(line = loc.int("line") ?: 0, column = loc.int("column") ?: 0)

    private fun decodePattern(pattern: JsonObject): NamePattern =
        NamePattern(head = pattern.string("head"), tail = pattern.string("tail"))
}

// —— kotlinx.serialization 的小读法：缺字段一律给 null，绝不抛 ——

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.bool(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

/** 不用 `object` 这个名字（Kotlin 关键字），叫 `object_`。 */
private fun JsonObject.object_(key: String): JsonObject? =
    (this[key] as? JsonElement)?.let { runCatching { it.jsonObject }.getOrNull() }

private fun JsonObject.objects(key: String): List<JsonObject> =
    (this[key] as? JsonElement)?.let { runCatching { it.jsonArray }.getOrNull() }
        ?.mapNotNull { runCatching { it.jsonObject }.getOrNull() }
        .orEmpty()

private fun JsonObject.strings(key: String): List<String> =
    (this[key] as? JsonElement)?.let { runCatching { it.jsonArray }.getOrNull() }
        ?.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
        .orEmpty()
