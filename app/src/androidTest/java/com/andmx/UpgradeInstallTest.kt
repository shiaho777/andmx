package com.andmx

import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.andmx.data.ConversationRepository
import com.andmx.exec.files.GuestFs
import com.andmx.settings.SettingsStore
import com.andmx.settings.loadPersonalization
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class UpgradeInstallTest {
    @Test fun retainsConversationAndPreferences() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.containsKey("upgradeToken"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        assertEquals(args.getString("expectedName"), info.versionName)
        assertEquals(args.getString("expectedCode"), PackageInfoCompat.getLongVersionCode(info).toString())
        val token = requireNotNull(args.getString("upgradeToken"))
        val prefs = context.getSharedPreferences("upgrade_fixture", Context.MODE_PRIVATE)
        val repository = ConversationRepository(context)
        val id = prefs.getLong(token, -1)
        assertTrue(id > 0)
        assertEquals(token, repository.conversation(id)?.title)
        val message = repository.messages(id).single()
        assertEquals(token, message.content)
        val dao = com.andmx.data.AndmxDatabase.get(context).dao()
        assertEquals(message.id, dao.observeConversationMessageMatches(token, false).first().single().messageId)
        assertEquals(message.id, dao.historyPage(id, Long.MAX_VALUE, 81).single().id)
        val store = SettingsStore(context)
        val fs = GuestFs(context)
        val upgraded = store.settings.first()
        assertFalse(upgraded.dynamicWorkflowToolsEnabled)
        assertFalse(upgraded.toolGroupingExplore)
        assertTrue(upgraded.toolGroupingTerminal)
        assertTrue(upgraded.toolGroupingChanges)
        assertEquals("中文", upgraded.replyLanguage)
        assertEquals("Style-$token", upgraded.outputStyleName)
        assertEquals("Prompt-$token", upgraded.outputStylePrompt)
        assertEquals("Preferences-$token", upgraded.customInstructions)
        assertEquals("Preferences-$token\n\nFile-$token", store.loadPersonalization(fs).combined.instructions)
        assertEquals("File-$token", fs.readUserInstructions())
        store.update {
            it.copy(replyLanguage = "", outputStyleName = "", outputStylePrompt = "", customInstructions = "",
                toolGroupingExplore = true, toolGroupingChanges = false)
        }
        assertTrue(fs.deleteFile(GuestFs.USER_INSTRUCTIONS_PATH))
    }
}
