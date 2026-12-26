package com.andmx

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.andmx.settings.SettingsStore
import com.andmx.ui2.MainActivity2
import com.andmx.ui2.settings.UiLang
import com.andmx.ui2.theme.AppFonts
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppearanceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity2>()

    @Test
    fun themeModesAndFontsAreIndependent() {
        val store = SettingsStore(compose.activity)
        fun current() = runBlocking { store.settings.first() }
        val initial = current()
        fun tap(label: String) = compose.onNodeWithText(label).performScrollTo().performClick()
        try {
            runBlocking {
                store.update(initial.copy(locale = "zh", themeMode = "system",
                    uiFont = "", readingFont = "inherit"))
            }
            compose.waitUntil(5000) { UiLang.tag == "zh" }
            if (compose.onAllNodes(androidx.compose.ui.test.hasTestTag("product-first-skip")).fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithTag("product-first-skip").performScrollTo().performClick()
            }
            compose.onNodeWithContentDescription("切换侧边栏").performClick()
            compose.onNodeWithText("设置").performClick()
            tap("外观")
            compose.waitUntil(5000) { compose.onAllNodesWithText("跟随系统").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("跟随系统").assertIsSelected()
            compose.onNodeWithText("主题色").assertDoesNotExist()
            compose.onNodeWithText("系统取色").assertDoesNotExist()
            compose.onNodeWithText("底色浓度").assertDoesNotExist()
            tap("深色")
            compose.waitUntil(5000) { current().themeMode == "dark" }
            tap("系统默认")
            compose.waitUntil(5000) { current().uiFont == "system" }
            tap("浅色")
            compose.waitUntil(5000) { current().themeMode == "light" }
            tap("跟随系统")
            compose.waitUntil(5000) { current().themeMode == "system" }
            check(current().uiFont == "system")
            tap("跟随界面")
            compose.onNode(hasText("MiSans") and hasAnyAncestor(isDialog())).performClick()
            compose.waitUntil(5000) { current().readingFont == "" }
        } finally {
            runBlocking { store.update(initial) }
        }
    }

    @Test
    fun importedFontsAreValidatedDeduplicatedAndRemovable() {
        val ctx = compose.activity
        val file = ctx.cacheDir.resolve("appearance-test.ttf")
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
        val before = AppFonts.list(ctx)
        try {
            file.writeText("not a font")
            check(runCatching { AppFonts.importFont(ctx, uri) }.isFailure)
            ctx.resources.openRawResource(R.font.misans_variable).use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            val saved = AppFonts.importFont(ctx, uri)
            check(AppFonts.load(ctx, saved) != null)
            check(saved == AppFonts.importFont(ctx, uri))
            check(AppFonts.load(ctx, "../appearance-test.ttf") == null)
            if (saved !in before) {
                check(AppFonts.delete(ctx, saved))
                check(AppFonts.load(ctx, saved) == null)
            }
        } finally {
            file.delete()
        }
    }
}
