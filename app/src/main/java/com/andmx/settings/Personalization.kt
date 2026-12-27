package com.andmx.settings

import com.andmx.exec.files.GuestFs
import com.andmx.i18n.tr
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal data class Personalization(
    val language: String,
    val style: String,
    val instructions: String,
)

internal data class SavedPersonalization(val preferences: Personalization, val file: String) {
    val combined = preferences.copy(
        instructions = listOf(preferences.instructions, file).filter { it.isNotBlank() }.joinToString("\n\n"),
    )
}

private fun ProviderSettings.personalization() = Personalization(replyLanguage, outputStylePrompt, customInstructions)

internal suspend fun SettingsStore.loadPersonalization(fs: GuestFs): SavedPersonalization = withContext(Dispatchers.IO) {
    SavedPersonalization(settings.first().personalization(), fs.readUserInstructions())
}

private fun replaceInstructions(file: File, text: String) {
    val parent = requireNotNull(file.parentFile)
    parent.mkdirs()
    val temp = File.createTempFile("instructions-", ".tmp", parent)
    try {
        temp.writeText(text)
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        temp.delete()
    }
}

internal suspend fun SettingsStore.savePersonalization(
    fs: GuestFs,
    expected: SavedPersonalization,
    draft: Personalization,
): SavedPersonalization = withContext(Dispatchers.IO + NonCancellable) {
    val edited = draft.instructions != expected.combined.instructions
    require(!edited || draft.instructions.toByteArray().size <= GuestFs.USER_INSTRUCTIONS_MAX_BYTES)
    val file = fs.resolve(GuestFs.USER_INSTRUCTIONS_PATH)
    val existed = file.exists()
    var replaced = false
    try {
        update { current ->
            check(current.personalization() == expected.preferences && fs.readUserInstructions() == expected.file) {
                tr("指令或偏好已在其他位置更改，请重新打开并核对。")
            }
            if (edited && expected.file != draft.instructions) {
                replaceInstructions(file, draft.instructions)
                replaced = true
            }
            current.copy(
                replyLanguage = draft.language,
                outputStylePrompt = draft.style,
                customInstructions = if (edited) "" else current.customInstructions,
            )
        }
    } catch (failure: Exception) {
        if (replaced && fs.readUserInstructions() == draft.instructions) {
            if (existed) replaceInstructions(file, expected.file) else Files.deleteIfExists(file.toPath())
        }
        throw failure
    }
    if (edited) SavedPersonalization(draft.copy(instructions = ""), draft.instructions)
    else expected.copy(preferences = draft.copy(instructions = expected.preferences.instructions))
}
