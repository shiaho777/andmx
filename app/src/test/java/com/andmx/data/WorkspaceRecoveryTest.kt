package com.andmx.data

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.andmx.exec.alpine.BootIssue
import com.andmx.exec.alpine.RuntimeRecovery
import com.andmx.ui2.chat.Delivery
import com.andmx.ui2.chat.RecoveryAction
import com.andmx.ui2.chat.failureHint
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class WorkspaceRecoveryTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Test fun onlyConsecutiveBootFailuresEnableRecovery() {
        RuntimeRecovery.configure(ctx, false, setOf("single"))
        assertTrue(RuntimeRecovery.blocked(ctx, "single"))
        RuntimeRecovery.failed(ctx, BootIssue.EARLY)
        RuntimeRecovery.failed(ctx, BootIssue.classify("Unexpected Alpine disk size"))
        RuntimeRecovery.failed(ctx, BootIssue.TIMEOUT)
        assertFalse(RuntimeRecovery.safe(ctx))
        RuntimeRecovery.begin(ctx)
        RuntimeRecovery.initialized(ctx, 0)
        assertEquals(BootIssue.EXTERNAL, RuntimeRecovery.issue(ctx))
        RuntimeRecovery.failed(ctx, BootIssue.TIMEOUT)
        assertFalse(RuntimeRecovery.safe(ctx))
        RuntimeRecovery.failed(ctx, BootIssue.EARLY)
        assertTrue(RuntimeRecovery.safe(ctx))
        assertTrue(RuntimeRecovery.blocked(ctx, "another"))
        RuntimeRecovery.success(ctx)
        assertTrue(RuntimeRecovery.safe(ctx))
        assertEquals(0, RuntimeRecovery.failures(ctx))
    }

    @Test fun deliveryRecordsFollowProjectAndMessageLifetime() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ctx, AndmxDatabase::class.java).build()
        try {
            val dao = db.dao()
            val id = dao.insertConversation(ConversationEntity(project = "/repo", title = "Build"))
            val row = dao.insertMessage(MessageEntity(conversationId = id, role = "tool", toolName = "deliver_file", content = "登记文件"))
            val record = Delivery("build/app.apk", "apk", "/repo", "", "call", "turn")
            assertTrue(dao.deliveries("/repo").first().isEmpty())
            dao.publishDelivery(row, id + 1, record.encode())
            assertTrue(dao.deliveries("/repo").first().isEmpty())
            dao.publishDelivery(row, id, record.encode())
            assertEquals(record, Delivery.decode(dao.deliveries("/repo").first().single().content))
            assertTrue(dao.deliveries("/other").first().isEmpty())
            dao.deleteMessagesFrom(id, row)
            assertTrue(dao.deliveries("/repo").first().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test fun blocksParentPathsSymlinksAndMissingFiles() {
        val root = Files.createTempDirectory(ctx.cacheDir.toPath(), "project").toFile()
        try {
            val file = File(root, "report.pdf").apply { writeText("ok") }
            Delivery.verify(root, Delivery.relative("./report.pdf"))
            Files.createSymbolicLink(File(root, "alias").toPath(), file.toPath())
            assertThrows(IllegalArgumentException::class.java) { Delivery.verify(root, "alias") }
            assertThrows(IllegalArgumentException::class.java) { Delivery.relative("../outside") }
            assertThrows(IllegalArgumentException::class.java) { Delivery.relative("/other") }
            file.delete()
            assertThrows(IllegalArgumentException::class.java) { Delivery.verify(root, "report.pdf") }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun redactsDiagnosticCredentialsAndRoutesErrors() {
        val raw = "Authorization: Bearer mytoken\n{\"api_key\":\"private words\"}\nhttps://me:pwd@example.org/?token=short&ok=1\nsk-proj-test0123456789"
        val result = DiagnosticText.clean(raw)
        for (value in listOf("mytoken", "private", "me:pwd", "short", "test0123")) assertFalse(result, value in result)
        assertTrue(result, "ok=1" in result)
        assertEquals(RecoveryAction.COMPACT, failureHint("context_length_exceeded").second)
        assertEquals(RecoveryAction.ALPINE, failureHint("Alpine boot failed").second)
        assertEquals(RecoveryAction.MODEL, failureHint("401").second)
    }
}
