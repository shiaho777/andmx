package com.andmx.ui2.settings

import com.andmx.settings.ProviderSettings
import com.andmx.ui2.settings.pages.ToolDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {

    private val groups = listOf(
        "基础设置" to listOf(SettingsPage.GENERAL, SettingsPage.MODEL, SettingsPage.CODE_PREVIEW),
        "Agent 能力" to listOf(SettingsPage.MEMORY, SettingsPage.SUBAGENT),
    )
    private val descriptions = mapOf(
        SettingsPage.GENERAL to "语言与当前窗口体验",
        SettingsPage.MODEL to "模型供应商与默认模型",
        SettingsPage.CODE_PREVIEW to "代码主题与字号",
        SettingsPage.MEMORY to "长期上下文与 Token 成本",
        SettingsPage.SUBAGENT to "子智能体目录",
    )

    @Test
    fun blankQueryKeepsEverything() {
        assertEquals(groups, filterSettingsGroups("", groups, descriptions) { it })
    }

    @Test
    fun matchesTitleAndDropsEmptyGroups() {
        val result = filterSettingsGroups("模型", groups, descriptions) { it }
        assertEquals(listOf("基础设置"), result.map { it.first })
        assertEquals(listOf(SettingsPage.MODEL), result.single().second)
    }

    @Test
    fun matchesSubtitle() {
        val result = filterSettingsGroups("token", groups, descriptions) { it }
        assertEquals(listOf(SettingsPage.MEMORY), result.single().second)
    }

    @Test
    fun matchesGroupNameAndKeepsWholeGroup() {
        val result = filterSettingsGroups("agent", groups, descriptions) { it }
        assertEquals(listOf("Agent 能力"), result.map { it.first })
        assertEquals(listOf(SettingsPage.MEMORY, SettingsPage.SUBAGENT), result.single().second)
    }

    @Test
    fun matchesEnumNameAsFallback() {
        val result = filterSettingsGroups("code_preview", groups, descriptions) { it }
        assertEquals(listOf(SettingsPage.CODE_PREVIEW), result.single().second)
    }

    @Test
    fun noMatchReturnsEmpty() {
        assertEquals(emptyList<Pair<String, List<SettingsPage>>>(), filterSettingsGroups("nope", groups, descriptions) { it })
    }

    @Test
    fun homeHasEightDestinationsAndSearchFindsAllAvailablePages() {
        for (slim in listOf(false, true)) {
            fun matches(query: String) = findSettings(query, slim) { it }.flatMap { it.second }
            val home = matches(" ")
            assertEquals(
                listOf("常规", "外观", "模型", "AI 行为", "扩展", "自动化", "工作环境", "关于与更多"),
                home.map { it.title },
            )
            fun descendants(page: SettingsPage): List<SettingsPage> =
                settingsSections(page, slim).flatMap { it.second }.flatMap { listOf(it) + descendants(it) }
            val nested = home.flatMap(::descendants)
            val hidden = if (slim) listOf(SettingsPage.PLUGIN, SettingsPage.SKILLS) else emptyList()
            val available = SettingsPage.entries - SettingsPage.HOME - hidden
            assertEquals(available.sortedBy { it.name }, (home + nested).sortedBy { it.name })
            available.forEach { assertTrue(it in matches(it.title)) }
            hidden.forEach { assertTrue(it !in matches(it.title)) }
            assertEquals(listOf(SettingsPage.PERSONALIZATION), matches("AGENTS.md"))
            assertEquals(listOf(SettingsPage.AUTOMATIONS), matches("动态工作流"))
            assertEquals(listOf(SettingsPage.WORKSPACE), matches("Alpine"))
        }
    }

    @Test
    fun onlyMatchingLegacyCombinationsSelectAPreset() {
        val combinations = (0..7).map { bits ->
            ProviderSettings(toolGroupingExplore = bits and 4 != 0,
                toolGroupingTerminal = bits and 2 != 0, toolGroupingChanges = bits and 1 != 0)
        }
        assertEquals(listOf(ToolDisplay.DETAILED, null, null, null, null, null,
            ToolDisplay.STANDARD, ToolDisplay.COMPACT), combinations.map(ToolDisplay::from))
        for (preset in ToolDisplay.entries) {
            val before = ProviderSettings(customInstructions = "Keep", dynamicWorkflowToolsEnabled = true)
            val after = preset.applyTo(before)
            assertEquals(preset, ToolDisplay.from(after))
            assertEquals(before, ToolDisplay.STANDARD.applyTo(after))
        }
    }
}
