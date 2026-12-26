package com.andmx.workspace

import com.andmx.diff.FileEdit
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class TrackedFiles(private val access: WorkspaceAccess) {
    fun resolve(path: String): String {
        require(path.isNotBlank())
        val resolved = access.resolvePath(path)
        return if (resolved.startsWith("/")) GuestPaths.normalize(resolved) else resolved
    }

    suspend fun read(path: String): String? = withContext(Dispatchers.IO) {
        val local = access.hostFile(path)
        if (local != null) {
            if (Files.notExists(local.toPath())) return@withContext null
            check(local.isFile && local.length() <= LIMIT) { "文件无法读取或过大: $path" }
            val bytes = local.readBytes()
            return@withContext bytes.decodeToString(throwOnInvalidSequence = true)
        }
        val target = quote(path)
        val probe = access.executeShell("if [ -f $target ]; then exit 0; elif [ -e $target ] || [ -L $target ]; then exit 2; else exit 44; fi")
        if (probe.exitCode == 44 && probe.error == null) return@withContext null
        check(probe.ok) { "无法确认文件状态: $path" }
        access.readText(path, LIMIT)
    }

    suspend fun install(edit: FileEdit) = withContext(Dispatchers.IO) {
        val path = edit.path
        val value = edit.after
        if (value == null) {
            check(access.deleteFile(path)) { "删除失败: $path" }
            return@withContext
        }
        val bytes = value.toByteArray()
        require(bytes.size <= LIMIT) { "文件过大: $path" }
        val file = access.hostFile(path)
        if (file == null) {
            val target = quote(path)
            val parent = quote(path.substringBeforeLast('/').ifEmpty { "/" })
            val write = if (edit.before == null) "set -C; cat > $target" else "test -f $target && cat > $target"
            val result = access.executeShell("mkdir -p $parent || exit 1; $write", stdin = value)
            check(result.ok) { "写入失败: $path" }
        } else {
            val dir = requireNotNull(file.parentFile)
            check(dir.isDirectory || dir.mkdirs()) { "无法创建目录: $dir" }
            if (edit.before == null) {
                Files.write(file.toPath(), bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
            } else {
                val temp = File.createTempFile(".andmx-", ".tmp", dir)
                try {
                    temp.outputStream().use { it.write(bytes); it.fd.sync() }
                    if (file.canExecute() && !temp.canExecute()) check(temp.setExecutable(true))
                    check(read(path) == edit.before) { "文件已变化: $path" }
                    Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } finally {
                    temp.delete()
                }
            }
        }
        Unit
    }

    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

    private companion object {
        const val LIMIT = 8 * 1024 * 1024
    }
}
