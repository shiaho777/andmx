package com.andmx.settings

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.andmx.exec.files.GuestFs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SettingsCompatibilityTest {
    private lateinit var context: Context
    private lateinit var store: SettingsStore

    @Before
    fun setup() = runBlocking {
        context = RuntimeEnvironment.getApplication()
        context.dataStore.edit {
            it.clear()
            it[booleanPreferencesKey("tool_grouping_explore")] = false
            it[booleanPreferencesKey("tool_grouping_changes")] = true
            it[stringPreferencesKey("custom_instructions")] = "Old preferences"
            it[stringPreferencesKey("output_style_name")] = "Legacy style"
            it[stringPreferencesKey("output_style_prompt")] = "Be precise"
        }
        store = SettingsStore(context)
    }

    @Test
    fun workflowFlagSurvivesReopeningAndIndependentUpdates() = runBlocking {
        val before = store.settings.first()
        assertFalse(before.dynamicWorkflowToolsEnabled)
        assertFalse(before.toolGroupingExplore)
        assertTrue(before.toolGroupingChanges)
        store.update { it.copy(dynamicWorkflowToolsEnabled = true) }
        val reopened = SettingsStore(context)
        reopened.update { it.copy(locale = "en") }
        assertEquals(before.copy(locale = "en", dynamicWorkflowToolsEnabled = true), reopened.settings.first())
        reopened.update { it.copy(dynamicWorkflowToolsEnabled = false) }
        assertEquals(before.copy(locale = "en"), SettingsStore(context).settings.first())
    }

    @Test
    fun changingOnlyStyleKeepsBothInstructionSourcesUntilExplicitEdit() = runBlocking {
        val fs = GuestFs(context)
        fs.writeText(GuestFs.USER_INSTRUCTIONS_PATH, "Old file")
        val original = store.loadPersonalization(fs)
        assertEquals("Old preferences\n\nOld file", original.combined.instructions)
        val changed = store.savePersonalization(fs, original, original.combined.copy(style = "Concise"))
        assertEquals("Old file", fs.readUserInstructions())
        assertEquals("Old preferences", store.settings.first().customInstructions)
        assertEquals("Legacy style", store.settings.first().outputStyleName)
        assertEquals(changed, store.loadPersonalization(fs))
        store.update { it.copy(dynamicWorkflowToolsEnabled = true) }
        val edit = changed.combined.copy(instructions = changed.combined.instructions + "\nNew rule")
        val saved = store.savePersonalization(fs, changed, edit)
        assertEquals("", store.settings.first().customInstructions)
        assertTrue(store.settings.first().dynamicWorkflowToolsEnabled)
        assertEquals(edit.instructions, fs.readUserInstructions())
        assertEquals(edit, saved.combined)
        assertEquals(saved, SettingsStore(context).loadPersonalization(fs))
    }

    @Test
    fun externalFileChangesAreNeverOverwrittenByAnOldEditor() = runBlocking {
        val fs = GuestFs(context)
        fs.writeText(GuestFs.USER_INSTRUCTIONS_PATH, "Original")
        val opened = store.loadPersonalization(fs)
        fs.writeText(GuestFs.USER_INSTRUCTIONS_PATH, "Changed elsewhere")
        val result = runCatching { store.savePersonalization(fs, opened, opened.combined.copy(instructions = "Draft")) }
        assertTrue(result.exceptionOrNull() is IllegalStateException)
        assertEquals("Changed elsewhere", fs.readUserInstructions())
        assertEquals("Old preferences", store.settings.first().customInstructions)
    }
}
