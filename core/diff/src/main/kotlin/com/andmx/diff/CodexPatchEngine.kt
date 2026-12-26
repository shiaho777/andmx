package com.andmx.diff

/**
 * Codex-style freeform patch engine.
 *
 * Supports the `*** Begin Patch` / `*** End Patch` format that Codex uses,
 * with three operations: Add File, Delete File, Update File (with optional Move).
 *
 * Also remains backward-compatible with unified diff format (delegates to [PatchEngine]).
 *
 * Format reference (from Codex binary reverse-engineering):
 * ```
 * *** Begin Patch
 * *** Add File: <path>
 * +line content
 * +another line
 * *** Update File: <path>
 * *** Move to: <new_path>        (optional, must come right after Update header)
 * @@ context anchor
 * -removed line
 * +added line
 *  context line
 * *** Delete File: <path>
 * *** End Patch
 * ```
 *
 * Within an Update File section, hunk context anchors start with `@@` (no line
 * numbers needed — we match by content, same as the unified-diff engine).
 * Lines prefixed with `+` are additions, `-` are removals, ` ` (space) is context.
 */
object CodexPatchEngine {

    suspend fun plan(
        patch: String,
        resolve: (String) -> String,
        read: suspend (String) -> String?,
    ): List<FileEdit> {
        val paths = mutableSetOf<String>()
        fun claim(path: String): String {
            require(path.isNotBlank()) { "缺少文件路径" }
            val resolved = resolve(path)
            require(paths.add(resolved)) { "补丁重复操作同一路径: $resolved" }
            return resolved
        }
        val operations = parse(patch)
        require(operations.isNotEmpty()) { "补丁中没有可识别的操作" }
        val changes = mutableListOf<FileEdit>()
        for (op in operations) {
            when (op) {
                is Op.AddFile -> {
                    val path = claim(op.path)
                    require(read(path) == null) { "目标文件已存在: $path" }
                    changes += FileEdit(path, null, op.lines.joinToString("\n"))
                }
                is Op.DeleteFile -> {
                    val path = claim(op.path)
                    changes += FileEdit(path, requireNotNull(read(path)) { "文件不存在: $path" }, null)
                }
                is Op.UpdateFile -> {
                    val path = claim(op.path)
                    val original = requireNotNull(read(path)) { "文件不存在: $path" }
                    val updated = requireNotNull(applyHunks(original, op.hunks)) { "补丁上下文未匹配: $path" }
                    if (op.moveTo == null) {
                        changes += FileEdit(path, original, updated)
                    } else {
                        val target = claim(op.moveTo)
                        require(read(target) == null) { "目标文件已存在: $target" }
                        changes += FileEdit(target, null, updated, path)
                        changes += FileEdit(path, original, null, target)
                    }
                }
            }
        }
        return changes
    }

    fun isFreeform(patch: String): Boolean =
        patch.contains("*** Begin Patch") || patch.contains("*** Add File:") ||
            patch.contains("*** Update File:") || patch.contains("*** Delete File:")

    // ── Internal: Parsing ───────────────────────────────────────

    private sealed interface Op {
        data class AddFile(val path: String, val lines: List<String>) : Op
        data class DeleteFile(val path: String) : Op
        data class UpdateFile(
            val path: String,
            val moveTo: String?,
            val hunks: List<Hunk>,
        ) : Op
    }

    private data class Hunk(
        val anchor: String?,          // @@ context anchor (informational)
        val oldLines: List<String>,
        val newLines: List<String>,
    )

    private fun parse(patch: String): List<Op> {
        val lines = patch.split("\n")
        val ops = ArrayList<Op>()
        var i = 0

        // Skip to *** Begin Patch (if present)
        while (i < lines.size && lines[i].trim() != "*** Begin Patch") i++
        if (i < lines.size) i++ // skip the Begin Patch line

        while (i < lines.size) {
            val line = lines[i]
            when {
                line.startsWith("*** Add File:") -> {
                    val path = line.substringAfter("*** Add File:").trim()
                    i++
                    val content = ArrayList<String>()
                    while (i < lines.size && !lines[i].startsWith("***")) {
                        val cl = lines[i]
                        if (cl.startsWith("+")) {
                            content.add(cl.substring(1))
                        } else if (cl.isEmpty()) {
                            content.add("")
                        } else {
                            break
                        }
                        i++
                    }
                    ops.add(Op.AddFile(path, content))
                }
                line.startsWith("*** Delete File:") -> {
                    val path = line.substringAfter("*** Delete File:").trim()
                    ops.add(Op.DeleteFile(path))
                    i++
                }
                line.startsWith("*** Update File:") -> {
                    val path = line.substringAfter("*** Update File:").trim()
                    i++
                    var moveTo: String? = null
                    if (i < lines.size && lines[i].startsWith("*** Move to:")) {
                        moveTo = lines[i].substringAfter("*** Move to:").trim()
                        i++
                    }
                    val hunks = ArrayList<Hunk>()
                    var oldL = ArrayList<String>()
                    var newL = ArrayList<String>()
                    var anchor: String? = null
                    var inHunk = false

                    fun flush() {
                        // Save accumulated hunk even without @@ anchor (LLM may omit it)
                        if (oldL.isNotEmpty() || newL.isNotEmpty()) {
                            hunks.add(Hunk(anchor, oldL, newL))
                        }
                        oldL = ArrayList(); newL = ArrayList()
                    }

                    while (i < lines.size && !lines[i].startsWith("***")) {
                        val h = lines[i]
                        when {
                            h.startsWith("@@") -> {
                                flush()
                                anchor = h.substring(2).trim()
                                inHunk = true
                            }
                            h.startsWith("+") -> { inHunk = true; newL.add(h.substring(1)) }
                            h.startsWith("-") -> { inHunk = true; oldL.add(h.substring(1)) }
                            h.startsWith(" ") -> { inHunk = true; oldL.add(h.substring(1)); newL.add(h.substring(1)) }
                            h.isEmpty() -> { inHunk = true; oldL.add(""); newL.add("") }
                            else -> { inHunk = true; oldL.add(h); newL.add(h) }
                        }
                        i++
                    }
                    flush()
                    ops.add(Op.UpdateFile(path, moveTo, hunks))
                }
                line.trim() == "*** End Patch" -> break
                line.trim().isEmpty() -> i++ // skip blank lines between ops
                else -> error("无效补丁行: $line")
            }
        }
        return ops
    }

    // ── Internal: Hunk Application ──────────────────────────────

    private fun applyHunks(original: String, hunks: List<Hunk>): String? {
        if (hunks.isEmpty()) return original
        val lines = if (original.isEmpty()) mutableListOf() else original.split("\n").toMutableList()
        var searchFrom = 0

        for (hunk in hunks) {
            if (hunk.oldLines.isEmpty()) {
                // Pure insertion at cursor
                lines.addAll(searchFrom.coerceAtMost(lines.size), hunk.newLines)
                searchFrom += hunk.newLines.size
                continue
            }
            val at = indexOfSub(lines, hunk.oldLines, searchFrom)
            if (at < 0) {
                // Second pass from start (tolerate drift)
                val retry = indexOfSub(lines, hunk.oldLines, 0)
                if (retry < 0) return null
                repeat(hunk.oldLines.size) { lines.removeAt(retry) }
                lines.addAll(retry, hunk.newLines)
                searchFrom = retry + hunk.newLines.size
            } else {
                repeat(hunk.oldLines.size) { lines.removeAt(at) }
                lines.addAll(at, hunk.newLines)
                searchFrom = at + hunk.newLines.size
            }
        }
        return lines.joinToString("\n")
    }

    private fun indexOfSub(hay: List<String>, needle: List<String>, from: Int): Int {
        if (needle.isEmpty()) return from
        var i = from.coerceAtLeast(0)
        while (i + needle.size <= hay.size) {
            var match = true
            for (j in needle.indices) {
                if (hay[i + j] != needle[j]) { match = false; break }
            }
            if (match) return i
            i++
        }
        return -1
    }
}
