package org.andmx.runtime

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AlpineDiskImageTest {
    @get:Rule val folder = TemporaryFolder()

    private val blockSize = 65536
    private val size = blockSize * 4L
    private val block = ByteArray(blockSize) { (it % 251).toByte() }

    private fun template(body: DataOutputStream.() -> Unit): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(GZIPOutputStream(bytes)).use {
            it.writeBytes("AMX1")
            it.writeLong(size)
            it.writeInt(blockSize)
            it.body()
        }
        return bytes.toByteArray()
    }

    private fun expand(file: File, input: ByteArray) {
        RandomAccessFile(file, "rw").use { AlpineDiskImage.expand(input.inputStream(), it, size) }
    }

    @Test fun reconstructsHolesAndReplacesAnOldPartialImage() {
        val partial = folder.newFile()
        partial.writeBytes(ByteArray(size.toInt()) { 123 })
        expand(partial, template { writeInt(1); write(block); writeInt(4) })
        val expected = ByteArray(size.toInt())
        block.copyInto(expected, blockSize)
        assertEquals(size, partial.length())
        assertArrayEquals(expected, partial.readBytes())
    }

    @Test fun refusesShortDuplicateOutOfRangeAndTrailingRecords() {
        val invalid = listOf(
            template { writeInt(1); writeByte(1) },
            template { writeInt(1); write(block); writeInt(1); write(block); writeInt(4) },
            template { writeInt(5) },
            template { writeInt(4); writeByte(1) },
            template { writeInt(4) }.dropLast(6).toByteArray(),
        )
        for (input in invalid) assertThrows(IOException::class.java) { expand(folder.newFile(), input) }
    }
}
