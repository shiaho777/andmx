package com.andmx

import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.andmx.data.ConversationRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class UpgradeInstallTest {
    @Test fun retainsConversationAndPreferences() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("upgradePhase")
        assumeTrue(phase != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        assertEquals(args.getString("expectedName"), info.versionName)
        assertEquals(args.getString("expectedCode"), PackageInfoCompat.getLongVersionCode(info).toString())
        val token = requireNotNull(args.getString("upgradeToken"))
        val prefs = context.getSharedPreferences("upgrade_fixture", Context.MODE_PRIVATE)
        val repository = ConversationRepository(context)
        when (phase) {
            "seed" -> {
                val id = repository.createConversation("/upgrade", token)
                repository.addMessage(id, "user", token)
                assertTrue(prefs.edit().putLong(token, id).commit())
            }
            "verify" -> {
                val id = prefs.getLong(token, -1)
                assertTrue(id > 0)
                assertEquals(token, repository.conversation(id)?.title)
                val message = repository.messages(id).single()
                assertEquals(token, message.content)
                val dao = com.andmx.data.AndmxDatabase.get(context).dao()
                assertEquals(message.id, dao.observeConversationMessageMatches(token, false).first().single().messageId)
                assertEquals(message.id, dao.historyPage(id, Long.MAX_VALUE, 81).single().id)
            }
            else -> error("Unknown upgrade phase")
        }
    }
}
