package com.andmx.ui2.product

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ApkDeltaTest {
    @get:Rule val dir = TemporaryFolder()

    private fun patch(offset: Int = 2): ByteArray = ByteArrayOutputStream().also {
        DataOutputStream(it).apply {
            writeBytes("AMX1")
            writeInt(-80)
            writeInt(offset)
            writeInt(3)
            writeBytes("end")
            writeInt(0)
        }
    }.toByteArray()

    private fun ByteArray.sha() = MessageDigest.getInstance("SHA-256").digest(this).asHex()

    @Test fun rebuildsCopyAndLiteral() {
        val old = dir.newFile().apply { writeText("AB" + "x".repeat(80)) }
        val dst = dir.newFile()
        val patch = patch()
        val expected = ("x".repeat(80) + "end").toByteArray()
        ApkDelta(old.apkDigest(), patch.sha(), patch.size.toLong(), 83).rebuild(
            old, dst, patch.inputStream(), expected.sha(), {}, { _, _ -> })
        assertArrayEquals(expected, dst.readBytes())
    }

    @Test fun rejectsBadBoundsTruncationAndDigests() {
        val old = dir.newFile().apply { writeText("x".repeat(82)) }
        val dst = dir.newFile()
        val expected = ("x".repeat(80) + "end").toByteArray().sha()
        fun rejected(bytes: ByteArray, digest: String = bytes.sha(), target: String = expected) {
            assertThrows(Exception::class.java) {
                ApkDelta(old.apkDigest(), digest, bytes.size.toLong(), 83).rebuild(
                    old, dst, bytes.inputStream(), target, {}, { _, _ -> })
            }
        }
        rejected(patch(3))
        rejected(patch(-1))
        rejected(patch().dropLast(3).toByteArray())
        rejected(patch() + 1.toByte())
        rejected(patch(), digest = "0".repeat(64))
        rejected(patch(), target = "0".repeat(64))
    }
}
