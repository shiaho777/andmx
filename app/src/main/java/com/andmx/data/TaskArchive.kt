package com.andmx.data

import com.andmx.llm.VideoAttachments
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Base64
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class ArchiveRow(
    val id: Long, val role: String, val body: String, val toolName: String?, val toolError: Boolean,
    val images: String, val videos: String,
)

internal data class ArchiveOptions(
    val children: Boolean = false, val tools: Boolean = false, val media: Boolean = false, val versions: Boolean = false,
)

@Serializable
internal data class TaskArchive(val format: String, val threads: List<Thread>) {
    @Serializable
    data class Thread(val id: Long, val title: String, val parent: Long?, val messages: List<Entry>, val versions: List<Link>)

    @Serializable
    data class Link(val prompt: Long, val thread: Long, val key: String)

    @Serializable
    data class Entry(val id: Long, val role: String, val text: String, val attachments: List<Media> = emptyList())

    @Serializable
    data class Media(val name: String, val mime: String, val base64: String?)

    fun encode(): ByteArray = Json.encodeToString(this).toByteArray().also { require(it.size <= MAX) { LARGE } }

    companion object {
        private const val FORMAT = "andmx-task-archive-v1"
        private const val MAX = 12 * 1024 * 1024
        private const val LARGE = "归档超过 12 MiB、64 个任务或 5000 条消息，请缩小范围"

        fun read(input: InputStream): TaskArchive {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(output.size() + n <= MAX) { LARGE }
                output.write(buffer, 0, n)
            }
            val archive = Json.decodeFromString<TaskArchive>(output.toString("UTF-8"))
            require(archive.format == FORMAT && archive.threads.size in 1..64) { "归档格式或版本不支持" }
            require(archive.threads.sumOf { it.messages.size } <= 5000) { LARGE }
            val ids = mutableSetOf<Long>()
            archive.threads.forEachIndexed { index, thread ->
                require(if (index == 0) thread.parent == null else thread.parent in ids)
                require(ids.add(thread.id) && thread.title.length <= 4096 && thread.versions.size <= 5000)
                require(thread.messages.all { it.role in setOf("user", "assistant", "tool") && it.attachments.size <= 100 })
            }
            return archive
        }

        private fun String.replaceAfterAttachmentMarker(): String {
            val pos = indexOf("\n\n附件 ")
            if (pos < 0 || !substring(pos).contains(":\n```")) return this
            return substring(0, pos)
        }

        suspend fun build(dao: AndmxDao, root: Long, options: ArchiveOptions): TaskArchive {
            val threads = mutableListOf<Thread>()
            val queue = ArrayDeque<Pair<Long, Long?>>()
            val seen = mutableSetOf(root)
            queue.add(root to null)
            var remaining = MAX.toLong()
            var count = 0
            while (queue.isNotEmpty()) {
                val (id, parent) = queue.removeFirst()
                val task = requireNotNull(dao.getConversation(id)) { "找不到任务，请先打开对话" }
                if (options.children) dao.childEdges(id).forEach {
                    if (seen.add(it.childConversationId)) queue.add(it.childConversationId to id)
                    require(seen.size <= 64) { LARGE }
                }
                val versions = if (options.versions) dao.versions(id).first().map {
                    Link(it.promptId, it.conversationId, it.versionKey)
                } else emptyList()
                require(versions.size <= 5000 && task.title.length <= 4096) { LARGE }
                val messages = mutableListOf<Entry>()
                while (true) {
                    val page = dao.archivePage(id, messages.lastOrNull()?.id ?: 0, options.tools, options.media)
                    for (row in page) {
                        require(++count <= 5000) { LARGE }
                        val body = when (row.role) {
                            "tool" -> "${row.toolName} · ${if (row.toolError) "失败" else "完成"}\n${DiagnosticText.clean(row.body)}"
                            "user" -> if (options.media) row.body else row.body.replaceAfterAttachmentMarker()
                            else -> row.body
                        }
                        remaining -= body.toByteArray().size
                        require(remaining >= 0) { LARGE }
                        val media = mutableListOf<Media>()
                        if (row.images.isNotBlank()) {
                            Json.decodeFromString<List<String>>(row.images).forEachIndexed { i, url ->
                                val type = url.substringBefore(',', "").removePrefix("data:").removeSuffix(";base64")
                                val embedded = type.matches(Regex("image/[A-Za-z0-9.+-]+")) && url.startsWith("data:$type;base64,")
                                remaining -= url.length
                                require(remaining >= 0) { LARGE }
                                media.add(Media("图片 ${i+1}", if (embedded) type else "image", if (embedded) url.substringAfter(',') else null))
                            }
                        }
                        for (video in VideoAttachments.decode(row.videos)) {
                            if (VideoAttachments.isAvailable(video)) require(video.bytes * 4 / 3 <= remaining) { LARGE }
                            val encoded = VideoAttachments.archiveBytes(video)?.let { Base64.getEncoder().encodeToString(it) }
                            remaining -= encoded?.length ?: 0
                            media.add(Media(video.name, video.mime, encoded))
                        }
                        require(media.size <= 100) { LARGE }
                        messages.add(Entry(row.id, row.role, body, media))
                    }
                    if (page.size < 32) break
                }
                threads.add(Thread(id, task.title, parent, messages, versions))
            }
            return TaskArchive(FORMAT, threads)
        }
    }
}
