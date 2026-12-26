package com.andmx.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.andmx.agent.turn.TurnOutcome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class TurnSettlementTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before @After fun reset() {
        AndmxDatabase.resetForTests()
        context.deleteDatabase("andmx.db")
    }

    @Test fun cancellationSettlesOnceAndUnfinishedToolsRequireRecovery() = runBlocking {
        val repo = ConversationRepository(context)
        val id = repo.createConversation("/root", "test")
        repo.admitUser(id, "test", emptyList(), emptyList(), null, null)
        repo.settleTurn(id, TurnOutcome.CANCELLED)
        repo.settleTurn(id, TurnOutcome.SUCCEEDED)
        assertEquals("cancelled", repo.conversation(id)?.taskStatus)
        repo.admitUser(id, "new", emptyList(), emptyList(), null, null)
        repo.setPendingTools(id, "Write")
        assertEquals(TurnOutcome.INTERRUPTED, repo.settleTurn(id, TurnOutcome.SUCCEEDED))
        assertEquals("interrupted", repo.conversation(id)?.taskStatus)
    }
}
