package com.andmx.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * User-level preferences for the agent. Provider connection details (base URL,
 * API key, protocol, model catalogue) now live in [ProviderStore] / Room; this
 * struct keeps only cross-provider UI/behavior settings plus the id of the
 * currently-selected provider and model.
 */
data class ProviderSettings(
    /** Id of the active provider (row in the providers table). */
    val activeProviderId: String = "",
    /** The model id the user has selected within the active provider. */
    val model: String = "",
    /** Extra system-prompt instructions appended by the user. */
    val customInstructions: String = "",
    /** "system" | "light" | "dark" */
    val themeMode: String = "system",
    val uiFont: String = "",
    val readingFont: String = "inherit",
    /** persona/tone, e.g. "务实" | "友好" | "简洁" | "幽默" */
    val persona: String = "务实",
    /** reasoning effort for capable models: "off" | "low" | "medium" | "high" */
    val reasoningEffort: String = "",
    /** newline list of MCP servers as "name|command". */
    val mcpServers: String = "",

    // ── 常规设置──
    /** 界面语言: "system" | "zh" | "en" */
    val locale: String = "system",
    /** 任务完成/失败/需确认时发送通知。 */
    val notification: Boolean = true,
    /** 通知提示音（notification 开启时生效）。 */
    val notificationSound: Boolean = true,
    /** 运行时后续操作的处理: "queue" | "guide" */
    val interactionBehavior: String = "queue",
    /** 在消息流中展示模型思考内容。 */
    val showReasoning: Boolean = true,
    /** 在消息流中展示 Todo 工具卡片。 */
    val showTodos: Boolean = true,
    /** 连续读取/搜索聚成 Explore 分组。 */
    val toolGroupingExplore: Boolean = true,
    val toolGroupingTerminal: Boolean = true,
    /** 连续 Write/Edit/ApplyPatch 聚成 Changes 分组。 */
    val toolGroupingChanges: Boolean = false,
    /** 把工作区长期记忆注入新会话。 */
    val memoryEnabled: Boolean = true,
    /** 界面字号，12–20，默认 14。只缩放文字。 */
    val uiFontSizePx: Int = 14,
    /** 自动归档超过保留期的已完成任务。 */
    val taskAutoArchive: Boolean = false,
    /** 归档保留时长（天）: 3 | 7 | 14 | 30 */
    val taskAutoArchiveDays: Int = 7,
    /** 状态面板展开策略: "auto" | "expanded" | "collapsed" */
    val summaryPanelDisplayMode: String = "auto",
    /** AskUserQuestion 无作答时 5 分钟自动以空答案继续（上游 autoResolution 对齐）。 */
    val askAutoResolve: Boolean = true,
    val dynamicWorkflowToolsEnabled: Boolean = false,
    val toolSearchDeferred: Boolean = false,

    // ── 代码预览──
    /** 浅色模式下代码块主题 id。 */
    val lightCodeTheme: String = "github-light",
    /** 深色模式下代码块主题 id。 */
    val darkCodeTheme: String = "one-dark-pro",
    /** 在代码块中显示行号。 */
    val showLineNumbers: Boolean = false,
    /** 长行自动换行（否则横向滚动）。 */
    val wrapLongLines: Boolean = false,
    /** 代码块字号（sp）。 */
    val codeFontSize: Int = 13,

    val indexNewFolders: Boolean = false,
    val indexNewFoldersUserConfigured: Boolean = false,
    val instantGrep: Boolean = false,
    val indexFileLimit: Int = 50_000,
    /** 闲时窗口起始小时（本地 0-23），OffPeak* 工具排程用。 */
    val offPeakStartHour: Int = 0,
    /** 输出风格名称。提示为空时不注入。 */
    val outputStyleName: String = "",
    /** 输出风格正文，进入动态系统段。 */
    val outputStylePrompt: String = "",
    val replyLanguage: String = "",
    /** 关闭后新会话不再提供网页抓取和搜索。 */
    val browserControlEnabled: Boolean = true,
    /** 关闭后会话不再提供 computer 工具。 */
    val androidUseEnabled: Boolean = true,
    /** 快捷键覆盖，一行 `命令|Ctrl+K`。空着的命令用默认键。 */
    val shortcutBindings: String = "",
    val searchApiProvider: String = "",
    val searchApiKey: String = "",
    val embeddedSearch: Boolean = false,
    val modelRoutes: String = "",
    val routeBase: String = "",
    val bashShellRuntime: String = "",
) {
    /**
     * Whether the agent can take a turn. Provider readiness (key present etc.)
     * is owned by [ProviderStore]/[ProviderDefinition]; this only checks that a
     * provider and model have been chosen.
     */
    val hasSelection: Boolean get() = activeProviderId.isNotBlank() && model.isNotBlank()
}


internal val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "andmx_settings")

class SettingsStore(
    private val context: Context,
    cipher: CredentialCipher = AesGcmCredentialCipher(AndroidKeystoreCredentialKeys()),
) {
    private val credentials = CredentialPersistence(cipher)
    private val activeProviderKey = stringPreferencesKey("active_provider_id")
    private val routesKey = stringPreferencesKey("model_routes")
    private val modelKey = stringPreferencesKey("model")
    private val instructionsKey = stringPreferencesKey("custom_instructions")
    private val themeModeKey = stringPreferencesKey("theme_mode")
    private val uiFontKey = stringPreferencesKey("ui_font")
    private val readingFontKey = stringPreferencesKey("reading_font")
    private val personaKey = stringPreferencesKey("persona")
    private val reasoningKey = stringPreferencesKey("reasoning_effort")
    private val mcpKey = stringPreferencesKey("mcp_servers")
    private val localeKey = stringPreferencesKey("locale")
    private val replyLanguageKey = stringPreferencesKey("reply_language")
    private val notificationKey = androidx.datastore.preferences.core.booleanPreferencesKey("notification")
    private val notificationSoundKey = androidx.datastore.preferences.core.booleanPreferencesKey("notification_sound")
    private val interactionKey = stringPreferencesKey("interaction_behavior")
    private val showReasoningKey = androidx.datastore.preferences.core.booleanPreferencesKey("show_reasoning")
    private val showTodosKey = androidx.datastore.preferences.core.booleanPreferencesKey("show_todos")
    private val toolGroupingExploreKey = androidx.datastore.preferences.core.booleanPreferencesKey("tool_grouping_explore")
    private val toolGroupingTerminalKey = androidx.datastore.preferences.core.booleanPreferencesKey("tool_grouping_terminal")
    private val toolGroupingChangesKey = androidx.datastore.preferences.core.booleanPreferencesKey("tool_grouping_changes")
    private val memoryEnabledKey = androidx.datastore.preferences.core.booleanPreferencesKey("memory_enabled")
    private val uiFontSizePxKey = androidx.datastore.preferences.core.intPreferencesKey("ui_font_size_px")
    private val autoArchiveKey = androidx.datastore.preferences.core.booleanPreferencesKey("task_auto_archive")
    private val autoArchiveDaysKey = androidx.datastore.preferences.core.intPreferencesKey("task_auto_archive_days")
    private val summaryPanelModeKey = stringPreferencesKey("summary_panel_display_mode")
    private val askAutoResolveKey = androidx.datastore.preferences.core.booleanPreferencesKey("ask_auto_resolve")
    private val workflowToolsKey = androidx.datastore.preferences.core.booleanPreferencesKey("dynamic_workflow_tools_enabled")
    private val toolSearchDeferredKey = androidx.datastore.preferences.core.booleanPreferencesKey("tool_search_deferred")
    private val lightCodeThemeKey = stringPreferencesKey("light_code_theme")
    private val darkCodeThemeKey = stringPreferencesKey("dark_code_theme")
    private val showLineNumbersKey = androidx.datastore.preferences.core.booleanPreferencesKey("show_line_numbers")
    private val wrapLongLinesKey = androidx.datastore.preferences.core.booleanPreferencesKey("wrap_long_lines")
    private val codeFontSizeKey = androidx.datastore.preferences.core.intPreferencesKey("code_font_size")
    private val indexNewFoldersKey = androidx.datastore.preferences.core.booleanPreferencesKey("index_new_folders")
    private val indexNewFoldersUserConfiguredKey = androidx.datastore.preferences.core.booleanPreferencesKey("index_new_folders_user_configured")
    private val instantGrepKey = androidx.datastore.preferences.core.booleanPreferencesKey("instant_grep")
    private val indexFileLimitKey = androidx.datastore.preferences.core.intPreferencesKey("index_file_limit")
    private val offPeakStartHourKey = androidx.datastore.preferences.core.intPreferencesKey("off_peak_start_hour")
    private val outputStyleNameKey = stringPreferencesKey("output_style_name")
    private val outputStylePromptKey = stringPreferencesKey("output_style_prompt")
    private val browserControlKey = androidx.datastore.preferences.core.booleanPreferencesKey("browser_control_enabled")
    private val androidUseEnabledKey = androidx.datastore.preferences.core.booleanPreferencesKey("android_use_enabled")
    private val shortcutBindingsKey = stringPreferencesKey("shortcut_bindings")
    private val searchApiProviderKey = stringPreferencesKey("search_api_provider")
    private val searchApiKeyKey = stringPreferencesKey("search_api_key")
    private val embeddedSearchKey = androidx.datastore.preferences.core.booleanPreferencesKey("embedded_search")
    private val bashShellRuntimeKey = stringPreferencesKey("bash_shell_runtime")

    // Legacy keys retained only for one-time migration into the providers table.
    internal val legacyBaseUrlKey = stringPreferencesKey("base_url")
    internal val legacyApiKeyKey = stringPreferencesKey("api_key")
    internal val legacyModelProviderKey = stringPreferencesKey("model_provider")
    internal val legacyWireApiKey = stringPreferencesKey("wire_api")

    val settings: Flow<ProviderSettings> = context.dataStore.data.map(::read)

    private fun read(p: Preferences): ProviderSettings {
        val def = ProviderSettings()
        return ProviderSettings(
            activeProviderId = p[activeProviderKey] ?: def.activeProviderId,
            modelRoutes = p[routesKey].orEmpty(),
            model = p[modelKey] ?: def.model,
            customInstructions = p[instructionsKey] ?: def.customInstructions,
            themeMode = when (val mode = p[themeModeKey]) {
                "light", "dark" -> mode
                else -> def.themeMode
            },
            uiFont = p[uiFontKey].orEmpty(),
            readingFont = p[readingFontKey] ?: def.readingFont,
            persona = p[personaKey] ?: def.persona,
            reasoningEffort = p[reasoningKey] ?: def.reasoningEffort,
            mcpServers = p[mcpKey] ?: def.mcpServers,
            locale = p[localeKey] ?: def.locale,
            replyLanguage = p[replyLanguageKey] ?: def.replyLanguage,
            notification = p[notificationKey] ?: def.notification,
            notificationSound = p[notificationSoundKey] ?: def.notificationSound,
            interactionBehavior = p[interactionKey] ?: def.interactionBehavior,
            showReasoning = p[showReasoningKey] ?: def.showReasoning,
            showTodos = p[showTodosKey] ?: def.showTodos,
            toolGroupingExplore = p[toolGroupingExploreKey] ?: def.toolGroupingExplore,
            toolGroupingTerminal = p[toolGroupingTerminalKey] ?: def.toolGroupingTerminal,
            toolGroupingChanges = p[toolGroupingChangesKey] ?: def.toolGroupingChanges,
            memoryEnabled = p[memoryEnabledKey] ?: def.memoryEnabled,
            uiFontSizePx = (p[uiFontSizePxKey] ?: def.uiFontSizePx).coerceIn(12, 20),
            taskAutoArchive = p[autoArchiveKey] ?: def.taskAutoArchive,
            taskAutoArchiveDays = p[autoArchiveDaysKey] ?: def.taskAutoArchiveDays,
            summaryPanelDisplayMode = p[summaryPanelModeKey] ?: def.summaryPanelDisplayMode,
            askAutoResolve = p[askAutoResolveKey] ?: def.askAutoResolve,
            dynamicWorkflowToolsEnabled = p[workflowToolsKey] ?: def.dynamicWorkflowToolsEnabled,
            toolSearchDeferred = p[toolSearchDeferredKey] ?: def.toolSearchDeferred,
            lightCodeTheme = p[lightCodeThemeKey] ?: def.lightCodeTheme,
            darkCodeTheme = p[darkCodeThemeKey] ?: def.darkCodeTheme,
            showLineNumbers = p[showLineNumbersKey] ?: def.showLineNumbers,
            wrapLongLines = p[wrapLongLinesKey] ?: def.wrapLongLines,
            codeFontSize = p[codeFontSizeKey] ?: def.codeFontSize,
            indexNewFolders = p[indexNewFoldersKey] ?: def.indexNewFolders,
            indexNewFoldersUserConfigured = p[indexNewFoldersUserConfiguredKey] ?: def.indexNewFoldersUserConfigured,
            instantGrep = p[instantGrepKey] ?: def.instantGrep,
            indexFileLimit = p[indexFileLimitKey] ?: def.indexFileLimit,
            offPeakStartHour = p[offPeakStartHourKey] ?: def.offPeakStartHour,
            outputStyleName = p[outputStyleNameKey] ?: def.outputStyleName,
            outputStylePrompt = p[outputStylePromptKey] ?: def.outputStylePrompt,
            browserControlEnabled = p[browserControlKey] ?: def.browserControlEnabled,
            androidUseEnabled = p[androidUseEnabledKey] ?: def.androidUseEnabled,
            shortcutBindings = p[shortcutBindingsKey] ?: def.shortcutBindings,
            searchApiProvider = p[searchApiProviderKey] ?: def.searchApiProvider,
            searchApiKey = p[searchApiKeyKey] ?: def.searchApiKey,
            embeddedSearch = p[embeddedSearchKey] ?: def.embeddedSearch,
            bashShellRuntime = p[bashShellRuntimeKey] ?: def.bashShellRuntime,
        )
    }

    private fun androidx.datastore.preferences.core.MutablePreferences.writeAppearance(settings: ProviderSettings) {
        this[themeModeKey] = settings.themeMode
        this[uiFontKey] = settings.uiFont
        this[readingFontKey] = settings.readingFont
        this[uiFontSizePxKey] = settings.uiFontSizePx.coerceIn(12, 20)
    }

    suspend fun updateAppearance(change: (ProviderSettings) -> ProviderSettings) {
        context.dataStore.edit { it.writeAppearance(change(read(it))) }
    }

    suspend fun replaceMcp(expected: String, value: String) {
        context.dataStore.edit { prefs ->
            check(prefs[mcpKey].orEmpty() == expected)
            prefs[mcpKey] = value
        }
    }

    suspend fun update(settings: ProviderSettings) = update { settings }

    suspend fun update(change: (ProviderSettings) -> ProviderSettings) {
        context.dataStore.edit { p ->
            val settings = change(read(p))
            p[activeProviderKey] = settings.activeProviderId
            p[routesKey] = settings.modelRoutes
            p[modelKey] = settings.model
            p[instructionsKey] = settings.customInstructions
            p.writeAppearance(settings)
            p[personaKey] = settings.persona
            p[reasoningKey] = settings.reasoningEffort
            p[mcpKey] = settings.mcpServers
            p[localeKey] = settings.locale
            p[replyLanguageKey] = settings.replyLanguage
            p[notificationKey] = settings.notification
            p[notificationSoundKey] = settings.notificationSound
            p[interactionKey] = settings.interactionBehavior
            p[showReasoningKey] = settings.showReasoning
            p[showTodosKey] = settings.showTodos
            p[toolGroupingExploreKey] = settings.toolGroupingExplore
            p[toolGroupingTerminalKey] = settings.toolGroupingTerminal
            p[toolGroupingChangesKey] = settings.toolGroupingChanges
            p[memoryEnabledKey] = settings.memoryEnabled
            p[autoArchiveKey] = settings.taskAutoArchive
            p[autoArchiveDaysKey] = settings.taskAutoArchiveDays
            p[summaryPanelModeKey] = settings.summaryPanelDisplayMode
            p[askAutoResolveKey] = settings.askAutoResolve
            p[workflowToolsKey] = settings.dynamicWorkflowToolsEnabled
            p[toolSearchDeferredKey] = settings.toolSearchDeferred
            p[lightCodeThemeKey] = settings.lightCodeTheme
            p[darkCodeThemeKey] = settings.darkCodeTheme
            p[showLineNumbersKey] = settings.showLineNumbers
            p[wrapLongLinesKey] = settings.wrapLongLines
            p[codeFontSizeKey] = settings.codeFontSize
            p[indexNewFoldersKey] = settings.indexNewFolders
            p[indexNewFoldersUserConfiguredKey] = settings.indexNewFoldersUserConfigured
            p[instantGrepKey] = settings.instantGrep
            p[indexFileLimitKey] = settings.indexFileLimit
            p[offPeakStartHourKey] = settings.offPeakStartHour
            p[outputStyleNameKey] = settings.outputStyleName
            p[outputStylePromptKey] = settings.outputStylePrompt
            p[browserControlKey] = settings.browserControlEnabled
            p[androidUseEnabledKey] = settings.androidUseEnabled
            p[shortcutBindingsKey] = settings.shortcutBindings
            p[searchApiProviderKey] = settings.searchApiProvider
            p[searchApiKeyKey] = settings.searchApiKey
            p[embeddedSearchKey] = settings.embeddedSearch
            p[bashShellRuntimeKey] = settings.bashShellRuntime
        }
    }

    suspend fun legacyProvider(): LegacyProvider? {
        var legacy: LegacyProvider? = null
        context.dataStore.edit { p ->
            val baseUrl = p[legacyBaseUrlKey].orEmpty()
            val stored = p[legacyApiKeyKey].orEmpty()
            if (baseUrl.isBlank() && stored.isBlank()) return@edit
            val plaintext = credentials.readAndMigrate(stored, CredentialPersistence.LEGACY_SCOPE) {
                p[legacyApiKeyKey] = it
            }
            legacy = LegacyProvider(baseUrl, plaintext, p[modelKey].orEmpty(), p[legacyWireApiKey].orEmpty())
        }
        return legacy
    }

    suspend fun clearLegacyProvider(legacy: LegacyProvider) {
        context.dataStore.edit { p ->
            if (p[legacyBaseUrlKey].orEmpty() != legacy.baseUrl ||
                p[legacyWireApiKey].orEmpty() != legacy.wireApi
            ) return@edit
            val stored = p[legacyApiKeyKey]
            val plaintext = if (stored == null) "" else
                credentials.decryptStored(stored, CredentialPersistence.LEGACY_SCOPE)
            if (plaintext != legacy.apiKey) return@edit
            p.remove(legacyBaseUrlKey)
            p.remove(legacyApiKeyKey)
            p.remove(legacyModelProviderKey)
            p.remove(legacyWireApiKey)
        }
    }

    private val settingsJson = Json { ignoreUnknownKeys = true }

    // ---- Custom commands（用户自定义 /command）----
    private val commandsKey = stringPreferencesKey("custom_commands")

    val customCommands: Flow<List<CustomCommand>> = context.dataStore.data.map { p ->
        p[commandsKey]?.let {
            runCatching { settingsJson.decodeFromString(ListSerializer(CustomCommand.serializer()), it) }.getOrNull()
        } ?: emptyList()
    }

    suspend fun saveCommands(list: List<CustomCommand>) {
        context.dataStore.edit { p ->
            p[commandsKey] = settingsJson.encodeToString(ListSerializer(CustomCommand.serializer()), list)
        }
    }

    private val subAgentsKey = stringPreferencesKey("custom_subagents")
    private val subAgentStateKey = stringPreferencesKey("subagents_state")

    val customSubAgents: Flow<List<CustomSubAgent>> = context.dataStore.data.map { p ->
        p[subAgentsKey]?.let {
            runCatching { settingsJson.decodeFromString(ListSerializer(CustomSubAgent.serializer()), it) }.getOrNull()
        } ?: emptyList()
    }

    suspend fun saveSubAgents(list: List<CustomSubAgent>) {
        context.dataStore.edit { p ->
            p[subAgentsKey] = settingsJson.encodeToString(ListSerializer(CustomSubAgent.serializer()), list)
        }
    }

    val subagentState: Flow<SubagentStateFile> = context.dataStore.data.map { p ->
        p[subAgentStateKey]?.let {
            runCatching { settingsJson.decodeFromString(SubagentStateFile.serializer(), it) }.getOrNull()
        } ?: SubagentStateFile()
    }

    suspend fun saveSubagentState(state: SubagentStateFile) {
        context.dataStore.edit { p ->
            p[subAgentStateKey] = settingsJson.encodeToString(SubagentStateFile.serializer(), state)
        }
    }
}

@Serializable
data class CustomCommand(
    val id: String,
    val name: String,
    val description: String = "",
    val argumentHint: String = "",
    val prompt: String
)

@Serializable
data class CustomSubAgent(
    val id: String,
    val name: String,
    val description: String = "",
    val systemPrompt: String = "",
    val model: String = "inherit",
    val thoughtLevel: String = "",
    val permissionMode: String = "default",
    val color: String = "blue",
    val background: Boolean = false,
    val enabled: Boolean = true,
    val injectAgentsMd: Boolean = true,
    val tools: List<String> = listOf("*"),
    val disallowedTools: List<String> = emptyList(),
    val skills: List<String> = emptyList(),
    val maxTurns: Int? = null,
    val mcpServers: List<String> = emptyList(),
    val scope: String = "user",
    val source: String = "user",
    val path: String = "",
    val readOnly: Boolean = false,
    val projectPath: String = "",
)

@Serializable
data class SubagentStateFile(
    val builtInModelOverrides: Map<String, String> = emptyMap(),
    val builtInThoughtLevelOverrides: Map<String, String> = emptyMap(),
    val disabledAgentIds: List<String> = emptyList(),
)
