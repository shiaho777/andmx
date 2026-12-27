package com.andmx

import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.andmx.data.ConversationRepository
import com.andmx.exec.files.GuestFs
import com.andmx.settings.SettingsStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpgradeSeedTest {
    @Test fun seedConversationAndPreferences() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        assertEquals(args.getString("expectedName"), info.versionName)
        assertEquals(args.getString("expectedCode"), PackageInfoCompat.getLongVersionCode(info).toString())
        val token = requireNotNull(args.getString("upgradeToken"))
        val repository = ConversationRepository(context)
        val id = repository.createConversation("/upgrade", token)
        repository.addMessage(id, "user", token)
        val store = SettingsStore(context)
        store.update(store.settings.first().copy(
            replyLanguage = "中文",
            outputStyleName = "Style-$token",
            outputStylePrompt = "Prompt-$token",
            customInstructions = "Preferences-$token",
            toolGroupingExplore = false,
            toolGroupingTerminal = true,
            toolGroupingChanges = true,
        ))
        GuestFs(context).writeText("/root/.andmx/AGENTS.md", "File-$token")
        val prefs = context.getSharedPreferences("upgrade_fixture", Context.MODE_PRIVATE)
        assertTrue(prefs.edit().putLong(token, id).commit())
    }
}
