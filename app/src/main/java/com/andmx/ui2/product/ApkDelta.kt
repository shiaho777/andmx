package com.andmx.ui2.product

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.DigestInputStream
import java.security.MessageDigest
import org.json.JSONObject

internal const val APK_LIMIT = 160L * 1024 * 1024

internal data class ApkDelta(val base: String, val sha: String, val bytes: Long, val size: Long) {
    fun fits(space: Long) = space >= size + 8L * 1024 * 1024

    companion object {
        fun parse(raw: JSONObject?, version: String): ApkDelta? {
            if (raw == null) return null
            val delta = ApkDelta(raw.optString("baseSha256"), raw.optString("sha256"),
                raw.optLong("bytes"), raw.optLong("targetBytes"))
            val valid = Regex("[0-9a-f]{64}")
            return delta.takeIf {
                raw.optString("file") == "andmx.$version.amx" && valid.matches(it.base) && valid.matches(it.sha) &&
                    it.size in 1..APK_LIMIT && it.bytes in 9 until it.size
            }
        }
    }
}

internal fun File.apkDigest(active: () -> Unit = {}): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(65536)
        while (true) {
            active()
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().asHex()
}

internal fun ApkDelta.rebuild(
    installed: File, target: File, source: InputStream, expected: String,
    active: () -> Unit, progress: (Long, Long) -> Unit,
) {
    val digest = MessageDigest.getInstance("SHA-256")
    val input = DataInputStream(DigestInputStream(source.buffered(), digest))
    require(input.readInt() == 0x414d5831)
    var received = 4L
    var written = 0L
    var steps = 0
    var nextProgress = 0L
    val buffer = ByteArray(65536)
    RandomAccessFile(installed, "r").use { base ->
        target.outputStream().buffered().use { out ->
            while (true) {
                active()
                require(++steps <= 150000 && received + 4 <= bytes)
                val tag = input.readInt()
                received += 4
                if (tag == 0) break
                var length = kotlin.math.abs(tag.toLong())
                require(written + length <= size)
                if (tag < 0) {
                    received += 4
                    require(received <= bytes)
                    val offset = input.readInt().toLong()
                    require(offset >= 0 && offset + length <= base.length())
                    base.seek(offset)
                } else require(received + length <= bytes)
                while (length > 0) {
                    active()
                    val count = minOf(length, buffer.size.toLong()).toInt()
                    if (tag < 0) base.readFully(buffer, 0, count)
                    else {
                        input.readFully(buffer, 0, count)
                        received += count
                    }
                    out.write(buffer, 0, count)
                    written += count
                    length -= count
                    if (received >= nextProgress) {
                        progress(received, bytes)
                        nextProgress = received + 262144
                    }
                }
            }
        }
    }
    require(received == bytes && written == size && input.read() == -1)
    require(digest.digest().asHex() == sha && target.apkDigest(active) == expected)
}
