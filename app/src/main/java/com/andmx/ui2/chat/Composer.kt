package com.andmx.ui2.chat

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import ui.feice.mochi.navigation.mochiNavSource
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import ui.feice.mochi.basic.ProvideMochiTextToolbar
import ui.feice.mochi.effect.content.mochiAnimateHeight
import ui.feice.mochi.theme.MochiTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import com.andmx.ui2.theme.WorkbenchSheet
import com.andmx.ui2.settings.ResourceSearchField
import ui.feice.mochi.basic.MochiChip
import ui.feice.mochi.basic.MochiLazySheetScaffold
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import ui.feice.mochi.basic.MochiEmptyState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import com.andmx.ui2.theme.DestinationTile
import androidx.compose.foundation.layout.IntrinsicSize
import ui.feice.mochi.basic.MochiComposerBarDefaults
import ui.feice.mochi.basic.MochiComposerIconButton
import ui.feice.mochi.shape.rememberMochiAnimatedCornerShape
import ui.feice.mochi.basic.MochiSheet
import ui.feice.mochi.basic.rememberMochiSheetState
import ui.feice.mochi.basic.MochiSheetDetent
import ui.feice.mochi.basic.MochiSheetHeader
import ui.feice.mochi.basic.MochiSheetPresentation
import ui.feice.mochi.basic.MochiSheetScaffold
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListDefaults
import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.list.MochiListIconTile
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.Folder
import ui.feice.mochi.basic.MochiChipGroup
import ui.feice.mochi.basic.MochiRemovableChip
import ui.feice.mochi.basic.MochiComposerReplyBanner
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.PaddingValues
import com.andmx.ui2.theme.ContentMenu
import ui.feice.mochi.shape.MochiRoundedRectangle
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.andmx.agent.SlashCommands
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.llm.provider.ReasoningConfig
import com.andmx.ui2.chat.voice.NativeWhisperBackend
import com.andmx.ui2.chat.voice.VoiceCapsuleBar
import com.andmx.ui2.chat.voice.VoiceCapsuleState
import com.andmx.ui2.chat.voice.VoiceInputManager
import com.andmx.ui2.chat.voice.VoiceMicButton
import com.andmx.ui2.chat.voice.VoicePhase
import com.andmx.ui2.chat.voice.WhisperModelManager
import com.andmx.ui2.chat.voice.appendVoiceText
import com.andmx.ui2.ext.ExtensionSlotHost
import com.andmx.ui2.ext.ExtensionSlotIds
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.ActionIcon
import com.andmx.ui2.theme.Chrome
import com.andmx.ui2.theme.LocalMotion
import com.andmx.ui2.theme.TextAction
import com.andmx.ui2.theme.pressAction
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiMorphBox
import ui.feice.mochi.basic.MochiMorphBoxDefaults
import ui.feice.mochi.basic.MochiSurface
import ui.feice.mochi.m3.M3Slider
import ui.feice.mochi.shape.MochiExpressiveShapes
import ui.feice.mochi.utils.MochiHapticProfile

@Composable
private fun ComposerField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    replyBanner: (@Composable () -> Unit)?,
    attachmentsRow: (@Composable () -> Unit)?,
    secondaryAction: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = LocalMotion.current
    val defaults = MochiComposerBarDefaults
    val colors = defaults.colors(placeholder = MaterialTheme.colorScheme.onSurfaceVariant)
    val textStyle = MochiTheme.textStyles.body.copy(color = colors.text)
    val selection = remember(colors.cursor) { TextSelectionColors(colors.cursor, colors.cursor.copy(alpha = .3f)) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = defaults.HorizontalPadding, vertical = defaults.VerticalPadding),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(defaults.ItemSpacing),
    ) {
        Column(Modifier.weight(1f)) {
            AnimatedVisibility(
                visible = replyBanner != null,
                enter = motion.riseIn(),
                exit = motion.riseOut(),
            ) {
                var banner by remember { mutableStateOf(replyBanner) }
                if (replyBanner != null) banner = replyBanner
                Box(
                    Modifier.padding(defaults.BannerInset)
                        .background(colors.bannerContainer, MochiRoundedRectangle(defaults.PlatterCornerRadius - defaults.BannerInset))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) { banner?.invoke() }
            }
            AnimatedVisibility(
                visible = attachmentsRow != null,
                enter = motion.riseIn(),
                exit = motion.riseOut(),
            ) {
                var files by remember { mutableStateOf(attachmentsRow) }
                if (attachmentsRow != null) files = attachmentsRow
                Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(top = 8.dp)) { files?.invoke() }
            }
            ProvideMochiTextToolbar(
                Modifier.fillMaxWidth().mochiAnimateHeight(
                    MochiRoundedRectangle(defaults.PlatterCornerRadius),
                    enabled = motion.baseMs > 0,
                ),
            ) {
                CompositionLocalProvider(LocalTextSelectionColors provides selection) {
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        modifier = modifier.fillMaxWidth(),
                        textStyle = textStyle,
                        maxLines = 8,
                        cursorBrush = SolidColor(colors.cursor),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.None),
                        decorationBox = { input ->
                            Box(
                                Modifier.fillMaxWidth().heightIn(min = defaults.PlatterMinHeight)
                                    .padding(horizontal = 14.dp, vertical = 8.dp).draftTextTransition(),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (value.text.isEmpty() && placeholder.isNotEmpty()) {
                                    Text(placeholder, style = textStyle, color = colors.placeholder,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                input()
                            }
                        },
                    )
                }
            }
        }
        Box(Modifier.padding(bottom = 2.dp).size(defaults.ButtonSize), contentAlignment = Alignment.Center) {
            secondaryAction()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Composer(
    input: DraftInput,
    onSend: () -> Unit,
    isLoading: Boolean,
    onStop: () -> Unit,
    steeringPending: Boolean = false,
    onCancelSteer: () -> Unit = {},
    modelLabel: String,
    selectedModel: String,
    activeProviderId: String,
    providers: List<ProviderDefinition>,
    onSwitchModel: (providerId: String, modelId: String) -> Unit,
    reasoningEffort: String,
    reasoning: ReasoningConfig?,
    onReasoningSelected: (String) -> Unit,
    planOverlayActive: Boolean = false,
    onExitPlanMode: () -> Unit = {},
    contextChips: List<ContextChip> = emptyList(),
    onRemoveContextChip: (String) -> Unit = {},
    attachments: List<Attachment> = emptyList(),
    onRemoveAttachment: (Int) -> Unit = {},
    onAddAttachment: () -> Unit = {},
    onProjectImport: () -> Unit = {},
    onAddDocument: () -> Unit = {},
    onAddVideo: (() -> Unit)? = null,
    onPasteClipboardImage: (android.net.Uri) -> Unit = {},
    onInsertMention: () -> Unit = {},
    onInsertConversation: () -> Unit = {},
    onInsertCommand: () -> Unit = {},
    onInsertSkill: () -> Unit = {},
    slashSuggestions: List<SlashCommands.Spec> = emptyList(),
    onPickSlash: (SlashCommands.Spec) -> Unit = {},
    argSuggestions: List<ArgSuggestion> = emptyList(),
    onPickArg: (ArgSuggestion) -> Unit = {},
    conversationSuggestions: List<ConversationPick> = emptyList(),
    onPickConversation: (ConversationPick) -> Unit = {},
    skillSuggestions: List<SkillSuggestion> = emptyList(),
    onPickSkill: (SkillSuggestion) -> Unit = {},
    mentionSuggestions: List<MentionSuggestion> = emptyList(),
    onPickMention: (MentionSuggestion) -> Unit = {},
    inputHistory: List<InputHistoryEntry> = emptyList(),
    onPickHistory: (InputHistoryEntry) -> Unit = {},
    placeholder: String = DEFAULT_PLACEHOLDER,
    guideFollowUps: Boolean = false,
    modelMenuToken: Int = 0,
    voiceTranscribe: (suspend (ByteArray) -> String?)? = null,
    modifier: Modifier = Modifier,
    onManageModels: (() -> Unit)? = null,
    draftId: Long = 0L,
) {
    val fieldValue = input.field
    val value = fieldValue.text
    val updateDraft = input.update
    val onValueChange: (String) -> Unit = { updateDraft(TextFieldValue(it, TextRange(it.length))) }
    val motion = LocalMotion.current
    val canSend = value.isNotBlank() || attachments.isNotEmpty() || contextChips.isNotEmpty()
    var modelMenuOpen by remember { mutableStateOf(false) }
    LaunchedEffect(modelMenuToken) {
        if (modelMenuToken > 0) modelMenuOpen = true
    }
    var inputFocused by remember { mutableStateOf(false) }
    var historyBrowse by remember { mutableStateOf<HistoryBrowseState?>(null) }
    val suggestions = when {
        slashSuggestions.isNotEmpty() -> slashSuggestions.map {
            ComposerSuggestion(it.name, tr(it.desc), Icons.Outlined.Terminal) { onPickSlash(it) }
        }
        argSuggestions.isNotEmpty() -> argSuggestions.map {
            ComposerSuggestion(it.label, it.desc, null) { onPickArg(it) }
        }
        conversationSuggestions.isNotEmpty() -> conversationSuggestions.map {
            ComposerSuggestion("#${it.title}", it.subtitle, Icons.AutoMirrored.Outlined.Chat) { onPickConversation(it) }
        }
        skillSuggestions.isNotEmpty() -> skillSuggestions.map {
            ComposerSuggestion("\$${it.name}", "", Icons.Outlined.Bolt) { onPickSkill(it) }
        }
        else -> mentionSuggestions.map {
            val icon = when (it.kind) {
                MentionKind.AGENT -> Icons.Outlined.Psychology
                MentionKind.PLUGIN -> Icons.Outlined.Terminal
                MentionKind.SESSION -> Icons.AutoMirrored.Outlined.Chat
                else -> Icons.AutoMirrored.Outlined.InsertDriveFile
            }
            val label = if (it.kind == MentionKind.FILE_BROWSER) it.label else "@${it.label.removePrefix("@")}"
            ComposerSuggestion(label, it.subtitle, icon) { onPickMention(it) }
        }
    }
    var dismissed by remember(value) { mutableStateOf(false) }
    var selectedIndex by remember(value) { mutableStateOf(0) }
    val suggestionsOpen = !dismissed && suggestions.isNotEmpty()
    val selectedSuggestion = selectedIndex.coerceIn(0, suggestions.lastIndex.coerceAtLeast(0))

    LaunchedEffect(inputHistory) { historyBrowse = null }
    LaunchedEffect(value) {
        if (value.isEmpty() && historyBrowse != null) historyBrowse = null
    }

    val voiceContext = LocalContext.current
    val latestValue by rememberUpdatedState(value)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val workbench = com.andmx.android.Workbench.read()
    val whisperModels = remember(voiceContext) { WhisperModelManager(voiceContext) }
    val voiceState = remember(voiceContext, voiceTranscribe, draftId, workbench.offlineVoice, workbench.slim) {
        VoiceCapsuleState(
            manager = VoiceInputManager(
                voiceContext,
                transcribe = voiceTranscribe,
                whisperModel = whisperModels,
                whisperBackend = NativeWhisperBackend,
                preferOffline = workbench.offlineVoice,
            ),
            onInsertText = { spoken ->
                latestOnValueChange(appendVoiceText(latestValue, spoken))
            },
            modelManager = whisperModels,
        )
    }
    DisposableEffect(voiceState) {
        onDispose { voiceState.cancel() }
    }
    LaunchedEffect(voiceState, voiceState.phase) {
        if (voiceState.phase == VoicePhase.RECORDING) {
            while (true) {
                voiceState.tick(System.currentTimeMillis())
                delay(200)
            }
        }
    }
    LaunchedEffect(voiceState, voiceState.phase) {
        if (voiceState.phase == VoicePhase.TRANSCRIBING) {
            voiceState.runTranscription()
        }
    }

    Column(
        modifier
            .onPreviewKeyEvent { event ->
                if (!inputFocused) return@onPreviewKeyEvent false
                if (suggestionsOpen && event.type == KeyEventType.KeyDown && !event.isShiftPressed &&
                    !event.isCtrlPressed && !event.isAltPressed
                ) {
                    when (event.key) {
                        Key.DirectionUp -> selectedIndex = (selectedSuggestion - 1 + suggestions.size) % suggestions.size
                        Key.DirectionDown -> selectedIndex = (selectedSuggestion + 1) % suggestions.size
                        Key.Enter, Key.NumPadEnter, Key.Tab -> {
                            dismissed = true
                            suggestions[selectedSuggestion].pick()
                        }
                        Key.Escape -> dismissed = true
                        else -> Unit
                    }
                    if (event.key in listOf(Key.DirectionUp, Key.DirectionDown, Key.Enter, Key.NumPadEnter, Key.Tab, Key.Escape)) {
                        return@onPreviewKeyEvent true
                    }
                }
                when (
                    SessionShortcuts.composerAction(
                        event,
                        isLoading = isLoading,
                        suggestionsEmpty = !suggestionsOpen,
                    )
                ) {
                    SessionShortcuts.STOP -> {
                        onStop()
                        true
                    }
                    SessionShortcuts.SEND -> {
                        historyBrowse = null
                        if (canSend) onSend()
                        true
                    }
                    SessionShortcuts.NEWLINE -> {
                        historyBrowse = null
                        val start = fieldValue.selection.min
                        val next = value.replaceRange(start, fieldValue.selection.max, "\n")
                        updateDraft(TextFieldValue(next, TextRange(start + 1)))
                        true
                    }
                    else -> {
                        if (suggestionsOpen || event.type != KeyEventType.KeyDown) {
                            false
                        } else {
                            when (event.key) {
                                Key.DirectionUp -> {
                                    val next = historyUp(
                                        inputHistory.map { it.text },
                                        historyBrowse,
                                        value,
                                    )
                                    if (next == null) {
                                        false
                                    } else {
                                        historyBrowse = next.first
                                        onValueChange(next.second)
                                        true
                                    }
                                }
                                Key.DirectionDown -> {
                                    val next = historyDown(
                                        inputHistory.map { it.text },
                                        historyBrowse,
                                    )
                                    if (next == null) {
                                        false
                                    } else {
                                        historyBrowse = next.first
                                        onValueChange(next.second)
                                        true
                                    }
                                }
                                else -> false
                            }
                        }
                    }
                }
            },
    ) {
        if (suggestionsOpen) {
            SuggestionPanel {
                suggestions.forEachIndexed { index, item ->
                    SuggestionRow(
                        selected = index == selectedSuggestion,
                        leading = {
                            item.icon?.let {
                                Icon(it, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        trailing = item.detail,
                        onClick = {
                            dismissed = true
                            item.pick()
                        },
                    )
                }
            }
        }

        val colors = MaterialTheme.colorScheme
        val corner = if (inputFocused) 18.dp else 24.dp
        val shape = rememberMochiAnimatedCornerShape(corner)
        val replies = contextChips.filter { it.kind == ContextChipKind.MESSAGE }
        val hasFiles = attachments.isNotEmpty() || contextChips.any { it.kind != ContextChipKind.MESSAGE }
        VoiceCapsuleBar(voiceState)
        if (isLoading && steeringPending) {
            SteerBar(pending = true, onCancel = onCancelSteer, onGuide = {})
        }
        ExtensionSlotHost(ExtensionSlotIds.COMPOSER_STATUS, Modifier.fillMaxWidth())
        if (planOverlayActive) PlanOverlayChip(onExit = onExitPlanMode)
        MochiSurface(
            modifier = Modifier.fillMaxWidth()
                .mochiNavSource(DraftSource, corner, colors.surface)
                .border(1.dp, if (inputFocused) colors.outline else colors.outlineVariant, shape),
            shape = shape,
            color = colors.surface,
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                key(draftId) {
                    ComposerField(
                        value = fieldValue,
                        onValueChange = {
                            historyBrowse = null
                            updateDraft(it)
                        },
                        modifier = Modifier.focusRequester(input.focus)
                            .onFocusChanged { inputFocused = it.isFocused },
                        placeholder = when {
                            hasFiles || replies.isNotEmpty() -> ""
                            isLoading || inputFocused -> placeholder
                            inputHistory.isNotEmpty() -> tr("继续这个任务…")
                            else -> tr("输入消息或指令…")
                        },
                        replyBanner = if (replies.isEmpty()) null else ({
                            Column(
                                Modifier.fillMaxWidth().heightIn(max = 126.dp).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                replies.forEach { chip ->
                                    key(chip.id) {
                                        MochiComposerReplyBanner(
                                            sender = chip.label,
                                            previewText = chip.payload.take(240).replace('\n', ' '),
                                            onDismiss = { onRemoveContextChip(chip.id) },
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                                if (!hasFiles) {
                                    FlowRow(Modifier.fillMaxWidth()) {
                                        ExtensionSlotHost(ExtensionSlotIds.COMPOSER_MENTION, inline = true)
                                    }
                                }
                            }
                        }),
                        attachmentsRow = if (!hasFiles) null else ({
                            Column(Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState())) {
                                if (attachments.isNotEmpty()) {
                                    MochiChipGroup(
                                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                                        contentPadding = PaddingValues(0.dp),
                                    ) {
                                        attachments.forEachIndexed { index, attachment ->
                                            MochiRemovableChip(
                                                label = attachment.name,
                                                onRemove = { onRemoveAttachment(index) },
                                                modifier = Modifier.widthIn(max = 220.dp),
                                                removeDescription = tr("移除") + " " + attachment.name,
                                            )
                                        }
                                    }
                                }
                                if (contextChips.isNotEmpty()) {
                                    FlowRow(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        contextChips.filterNot { it.kind == ContextChipKind.MESSAGE }.forEach { chip ->
                                            MentionChipView(
                                                kind = chip.kind,
                                                label = chip.label,
                                                onRemove = { onRemoveContextChip(chip.id) },
                                            )
                                        }
                                        ExtensionSlotHost(ExtensionSlotIds.COMPOSER_MENTION, inline = true)
                                    }
                                }
                            }
                        }),
                        secondaryAction = {
                            when {
                                !isLoading -> SendButton(canSend, onSend)
                                canSend -> QueueButton(guideFollowUps, onSend)
                                else -> StopButton(onStop)
                            }
                        },
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    PlusMenu(
                        onAddAttachment = onAddAttachment,
                        onProjectImport = onProjectImport,
                        onAddDocument = onAddDocument,
                        onAddVideo = onAddVideo,
                        onPasteClipboardImage = onPasteClipboardImage,
                        onInsertMention = onInsertMention,
                        onInsertConversation = onInsertConversation,
                        onInsertCommand = onInsertCommand,
                        onInsertSkill = onInsertSkill,
                    )
                    ModelPill(
                        modelLabel = modelLabel,
                        selectedModel = selectedModel,
                        activeProviderId = activeProviderId,
                        providers = providers,
                        onSwitchModel = onSwitchModel,
                        expanded = modelMenuOpen,
                        onExpandedChange = { modelMenuOpen = it },
                        onManageModels = onManageModels,
                        reasoning = reasoning,
                        effort = reasoningEffort,
                        onSelectEffort = onReasoningSelected,
                        modifier = Modifier.weight(1f),
                    )
                    if (inputHistory.isNotEmpty()) {
                        InputHistoryMenu(history = inputHistory, onPick = onPickHistory)
                    }
                    AnimatedVisibility(
                        visible = inputFocused || value.isNotEmpty(),
                        enter = expandHorizontally(motion.defaultExpand, Alignment.End) +
                            scaleIn(motion.fastSpatial, initialScale = .6f),
                        exit = shrinkHorizontally(motion.defaultExpand, Alignment.End) +
                            scaleOut(motion.fastSpatial, targetScale = .6f),
                    ) {
                        CircleIcon(Icons.Outlined.OpenInFull, tr("全屏编辑"), input.expand)
                    }
                    if (!workbench.slim) VoiceMicButton(voiceState)
                    if (isLoading && canSend) StopButton(onStop)
                }
            }
        }
    }
}

@Composable
private fun SteerBar(
    pending: Boolean,
    onCancel: () -> Unit,
    onGuide: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MochiRoundedRectangle(10.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.AutoMirrored.Outlined.Chat,
            null,
            Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            tr(if (pending) tr("等待引导当前任务…") else tr("引导当前任务")),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        if (pending) {
            TextAction(onClick = onCancel) {
                Text(tr("取消"), style = MaterialTheme.typography.labelMedium)
            }
        } else {
            TextAction(onClick = onGuide) {
                Text(tr("引导"), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

// ── 输入历史 ─────────────────────────────────────────────────────────────

data class InputHistoryEntry(
    val messageId: Long,
    val text: String,
    val sentAt: Long,
)

@Composable
private fun InputHistoryMenu(
    history: List<InputHistoryEntry>,
    onPick: (InputHistoryEntry) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ContentMenu(
        expanded = expanded,
        onDismissRequest = { expanded = false },
        width = 296.dp,
        anchor = {
            CircleIcon(Icons.Outlined.History, tr("历史提示词")) { expanded = true }
        },
    ) {
        history.take(50).forEach { entry ->
            val whenSent = com.andmx.ui2.drawer.historySentLabel(entry.sentAt)
            DropdownMenuItem(
                text = {
                    Column(Modifier.widthIn(min = 220.dp, max = 280.dp)) {
                        if (whenSent.isNotBlank()) {
                            Text(
                                whenSent,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            entry.text.replace('\n', ' ').take(80),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                onClick = {
                    expanded = false
                    onPick(entry)
                },
            )
        }
    }
}

// ── + 菜单 ────────────────────────────────────────────────────────────────

@Composable
private fun PlusMenu(
    onAddAttachment: () -> Unit,
    onProjectImport: () -> Unit,
    onAddDocument: () -> Unit,
    onAddVideo: (() -> Unit)?,
    onPasteClipboardImage: (android.net.Uri) -> Unit,
    onInsertMention: () -> Unit,
    onInsertConversation: () -> Unit,
    onInsertCommand: () -> Unit,
    onInsertSkill: () -> Unit,
) {
    val sheet = rememberMochiSheetState(initial = MochiSheetDetent.Large)
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val rotation by animateFloatAsState(
        if (sheet.isVisible) 45f else 0f,
        LocalMotion.current.fastSpatial,
        label = "contextTray",
    )
    ActionIcon(
        onClick = {
            focus.clearFocus()
            keyboard?.hide()
            sheet.show()
        },
        modifier = Modifier.size(40.dp),
    ) {
        Icon(
            Icons.Outlined.Add, tr("添加上下文"),
            Modifier.size(24.dp).graphicsLayer { rotationZ = rotation },
            tint = MaterialTheme.colorScheme.onSurface,
        )
    }
    MochiSheet(
        state = sheet,
        presentation = MochiSheetPresentation.Adaptive,
        color = MaterialTheme.colorScheme.background,
        hideNavigationBar = false,
    ) {
        val rows = MochiListDefaults.colors(container = MaterialTheme.colorScheme.surface)
        MochiSheetScaffold(
            header = {
                MochiSheetHeader(
                    title = tr("添加上下文"),
                    actions = {
                        ActionIcon(onClick = sheet::hide, style = MochiButtonStyle.Tonal) {
                            Icon(Icons.Outlined.Close, tr("关闭"))
                        }
                    },
                )
            },
        ) {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DestinationTile(
                    tr("添加图片"), Icons.Outlined.Image,
                    onClick = { sheet.hide(); onAddAttachment() },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    compact = true, accent = true,
                )
                if (onAddVideo != null) {
                    DestinationTile(
                        tr("添加视频"), Icons.Outlined.Videocam,
                        onClick = { sheet.hide(); onAddVideo() },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        compact = true,
                    )
                }
                DestinationTile(
                    tr("添加文档给模型"), Icons.AutoMirrored.Outlined.InsertDriveFile,
                    onClick = { sheet.hide(); onAddDocument() },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    compact = true,
                )
            }
            Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onAddVideo != null) Text(tr("每条消息最多 20 MiB 视频"), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr("文本/代码/JSON 等可读文档会直接内联为上下文"), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            MochiListCard(colors = rows) {
                PlusMenuItem(Icons.Outlined.Folder, "放入项目", "先检查目标，不发送给模型") {
                    sheet.hide()
                    onProjectImport()
                }
                val clipCtx = androidx.compose.ui.platform.LocalContext.current
                val clipImage = remember {
                    val cm = clipCtx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as? android.content.ClipboardManager
                    val clip = cm?.primaryClip
                    (0 until (clip?.itemCount ?: 0))
                        .mapNotNull { clip?.getItemAt(it)?.uri }
                        .firstOrNull { u ->
                            runCatching {
                                clipCtx.contentResolver.getType(u)?.startsWith("image/") == true
                            }.getOrDefault(false)
                        }
                }
                if (clipImage != null) {
                    PlusMenuItem(Icons.Outlined.ContentPaste, tr("粘贴剪贴板图片"), tr("将剪贴板中的图片添加为附件")) {
                        sheet.hide()
                        onPasteClipboardImage(clipImage)
                    }
                }
            }
            MochiListCard(colors = rows) {
                PlusMenuItem(Icons.AutoMirrored.Outlined.InsertDriveFile, tr("插入 @ 引用"), tr("引用工作区文件")) {
                    sheet.hide()
                    onInsertMention()
                }
                PlusMenuItem(Icons.AutoMirrored.Outlined.Chat, tr("插入 # 会话"), tr("关联历史对话上下文")) {
                    sheet.hide()
                    onInsertConversation()
                }
                PlusMenuItem(Icons.Outlined.Terminal, tr("插入 / 命令"), tr("调用已保存的命令或子智能体")) {
                    sheet.hide()
                    onInsertCommand()
                }
                if (!com.andmx.android.Workbench.read().slim) PlusMenuItem(Icons.Outlined.Bolt, "插入 \$ 技能", tr("调用已安装的技能")) {
                    sheet.hide()
                    onInsertSkill()
                }
            }
        }
    }
}

@Composable
private fun PlusMenuItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    MochiListRow(
        title = tr(title),
        subtitle = tr(subtitle),
        leadingStyle = MochiListLeadingStyle.Tile,
        leading = {
            val colors = MaterialTheme.colorScheme
            MochiListIconTile(colors.primaryContainer, contentColor = colors.onPrimaryContainer, size = 36.dp) {
                Icon(icon, null, Modifier.size(19.dp), tint = colors.onPrimaryContainer)
            }
        },
        onClick = onClick,
    )
}

// ── 计划模式 overlay 退出入口 ──────────────────────────────────────────────

@Composable
private fun PlanOverlayChip(onExit: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(start = 4.dp)
            .clip(MochiRoundedRectangle(16.dp))
            .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f))
            .pressAction(onClick = onExit)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Icon(
            Icons.Outlined.Close,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(tr("退出计划"),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ── 模型选择 ──────────────────────────────────────────────────────────────

@Composable
private fun ModelPill(
    modelLabel: String,
    selectedModel: String,
    activeProviderId: String,
    providers: List<ProviderDefinition>,
    onSwitchModel: (providerId: String, modelId: String) -> Unit,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onManageModels: (() -> Unit)?,
    reasoning: ReasoningConfig?,
    effort: String,
    onSelectEffort: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val enabledProviders = providers.filter { it.enabled }
    val showProviderRail = enabledProviders.size > 1
    var focusProviderId by remember(activeProviderId, providers) {
        mutableStateOf(activeProviderId.ifBlank { enabledProviders.firstOrNull()?.id.orEmpty() })
    }
    var query by remember { mutableStateOf("") }
    val motion = LocalMotion.current

    Box(modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
            modifier = Modifier
                .clip(Chrome.panel)
                .semantics { contentDescription = tr("选择模型") }
                .pressAction {
                    onExpandedChange(true)
                    focusProviderId = activeProviderId.ifBlank { enabledProviders.firstOrNull()?.id.orEmpty() }
                    query = ""
                }
                .heightIn(min = 44.dp)
                .padding(horizontal = 4.dp),
        ) {
            AnimatedContent(
                targetState = modelLabel,
                transitionSpec = { motion.rollUp() },
                modifier = Modifier.weight(1f, fill = false),
                label = "composerModel",
            ) { label ->
                Text(
                    tr(label.ifBlank { "选择模型" }),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (label.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                )
            }
            Icon(
                Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
        }

    }
    if (!expanded) return
    val provider = enabledProviders.firstOrNull { it.id == focusProviderId } ?: enabledProviders.firstOrNull()
    val models = provider?.models.orEmpty().filter { (id, model) ->
        query.isBlank() || id.contains(query, ignoreCase = true) || model.displayName.orEmpty().contains(query, ignoreCase = true)
    }.keys.toList()
    WorkbenchSheet(
        onDismiss = { onExpandedChange(false) },
        initial = if (showProviderRail || models.size > 4) MochiSheetDetent.Large else MochiSheetDetent.Medium,
    ) {
        MochiLazySheetScaffold(
            header = {
                MochiSheetHeader(
                    title = tr("选择模型"),
                    actions = {
                        if (onManageModels != null) {
                            TextAction(onClick = {
                                onExpandedChange(false)
                                onManageModels()
                            }) { Text(tr("管理模型")) }
                        }
                    },
                )
            },
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (showProviderRail) {
                item {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        enabledProviders.forEach { entry ->
                            MochiChip(
                                selected = entry.id == provider?.id,
                                label = entry.name.ifBlank { tr("未命名") },
                                onClick = {
                                    focusProviderId = entry.id
                                    query = ""
                                },
                            )
                        }
                    }
                }
            }
            if (!provider?.models.isNullOrEmpty()) {
                item { ResourceSearchField(query, { query = it }, tr("搜索模型…")) }
            }
            if (thoughtOptionsFor(reasoning).isNotEmpty()) {
                item { ModelEffortControl(reasoning, effort, onSelectEffort) }
            }
            if (models.isEmpty()) {
                item {
                    MochiEmptyState(
                        title = tr(when {
                            provider == null -> "暂无供应商"
                            query.isNotBlank() -> "暂无相关结果"
                            else -> "该供应商暂无模型"
                        }),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    )
                }
            } else if (provider != null) {
                items(models, key = { it }) { id ->
                    val selected = provider.id == activeProviderId && id == selectedModel
                    val name = provider.models[id]?.displayName?.takeIf { it.isNotBlank() } ?: id
                    MochiListCard(colors = MochiListDefaults.colors(container = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else MaterialTheme.colorScheme.surface)) {
                        MochiListRow(
                            title = name,
                            subtitle = id.takeIf { it != name },
                            checked = selected,
                            selected = selected,
                            onClick = {
                                onSwitchModel(provider.id, id)
                                onExpandedChange(false)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelEffortControl(reasoning: ReasoningConfig?, effort: String, onSelect: (String) -> Unit) {
    val options = thoughtOptionsFor(reasoning)
    if (options.isEmpty()) return
    val index = options.indexOfFirst { it.wireValue == effort }.coerceAtLeast(0)
    HorizontalDivider()
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
        Text("${tr("思考级别")} (${thoughtLabel(effort, options)})", style = MaterialTheme.typography.labelMedium)
        if (options.size > 1) {
            var position by remember(reasoning, effort) { mutableStateOf(index.toFloat()) }
            M3Slider(
                value = position,
                onValueChange = { position = it },
                onValueChangeFinished = { onSelect(options[position.roundToInt()].wireValue) },
                valueRange = 0f..options.lastIndex.toFloat(),
                steps = options.size - 2,
                modifier = Modifier.semantics { contentDescription = tr("思考级别") },
                hapticProfile = MochiHapticProfile.Rich,
            )
        }
    }
}

// ── 发送 / 停止 ───────────────────────────────────────────────────────────

@Composable
private fun SendButton(enabled: Boolean, onSend: () -> Unit) {
    val palette = MaterialTheme.colorScheme
    val ink = if (enabled) palette.onPrimary else palette.onPrimaryContainer.copy(alpha = .38f)
    MochiComposerIconButton(
        enabled = enabled,
        onClick = onSend,
        colors = MochiComposerBarDefaults.colors(
            buttonContainer = if (enabled) palette.primary else palette.primaryContainer.copy(alpha = .38f),
            buttonContent = ink,
        ),
    ) {
        Icon(Icons.Outlined.ArrowUpward, tr("发送"), Modifier.size(20.dp), tint = ink)
    }
}

@Composable
private fun StopButton(onStop: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    MochiMorphBox(
        shape = MochiExpressiveShapes.Square,
        pressedShape = MochiExpressiveShapes.Circle,
        onClick = onStop,
        colors = MochiMorphBoxDefaults.colors(colors.errorContainer, colors.onErrorContainer),
        modifier = Modifier.size(42.dp),
    ) {
        Icon(Icons.Outlined.Stop, tr("停止生成"), Modifier.size(22.dp), tint = colors.onErrorContainer)
    }
}

@Composable
private fun QueueButton(guide: Boolean, onSend: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    MochiMorphBox(
        shape = MochiExpressiveShapes.Circle,
        pressedShape = MochiExpressiveShapes.Cookie4Sided,
        onClick = onSend,
        colors = MochiMorphBoxDefaults.colors(colors.primary, colors.onPrimary),
        modifier = Modifier.size(42.dp),
    ) {
        Icon(
            if (guide) Icons.Outlined.ArrowUpward else Icons.AutoMirrored.Outlined.PlaylistAdd,
            if (guide) tr("发送后续消息") else tr("加入队列"),
            tint = colors.onPrimary,
        )
    }
}

@Composable
private fun CircleIcon(icon: ImageVector, desc: String, onClick: () -> Unit) {
    ActionIcon(onClick = onClick, modifier = Modifier.size(40.dp), style = MochiButtonStyle.Text) {
        Icon(
            icon,
            contentDescription = tr(desc),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun ContextChipView(
    icon: ImageVector,
    label: String,
    onRemove: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(Chrome.inset)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(13.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).widthIn(max = 176.dp),
        )
        Box(
            Modifier
                .padding(start = 2.dp)
                .size(32.dp)
                .clip(CircleShape)
                .pressAction(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Close, tr("移除"), Modifier.size(16.dp))
        }
    }
}

@Composable
private fun MentionChipView(
    kind: ContextChipKind,
    label: String,
    onRemove: () -> Unit,
) {
    val display = when (kind) {
        ContextChipKind.SKILL -> label.removePrefix("$")
        ContextChipKind.COMMAND -> label.removePrefix("/")
        else -> label
    }
    ContextChipView(kind.icon(), display, onRemove)
}

private data class ComposerSuggestion(val label: String, val detail: String, val icon: ImageVector?, val pick: () -> Unit)

@Composable
private fun SuggestionPanel(content: @Composable () -> Unit) {
    val shape = Chrome.panel
    Box(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface),
    ) {
        Column(
            Modifier
                .padding(vertical = 4.dp)
                .heightIn(max = 200.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            content()
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SuggestionRow(
    selected: Boolean,
    leading: @Composable () -> Unit,
    trailing: String,
    onClick: () -> Unit,
) {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(selected) { if (selected) requester.bringIntoView() }
    Row(
        Modifier
            .fillMaxWidth()
            .bringIntoViewRequester(requester)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .semantics { this.selected = selected }
            .pressAction(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) { leading() }
        if (trailing.isNotBlank()) {
            Text(
                trailing,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(start = 10.dp)
                    .widthIn(max = 140.dp),
            )
        }
    }
}

private fun ContextChipKind.icon(): ImageVector = when (this) {
    ContextChipKind.FILE -> Icons.AutoMirrored.Outlined.InsertDriveFile
    ContextChipKind.CONVERSATION -> Icons.AutoMirrored.Outlined.Chat
    ContextChipKind.COMMAND -> Icons.Outlined.Terminal
    ContextChipKind.SKILL -> Icons.Outlined.AutoAwesome
    ContextChipKind.ATTACHMENT -> Icons.Outlined.AttachFile
    ContextChipKind.MESSAGE -> Icons.Outlined.FormatQuote
    ContextChipKind.PASTE -> Icons.Outlined.ContentPaste
    ContextChipKind.AGENT -> Icons.Outlined.Psychology
}

/** 斜杠命令参数联想项（上游 mode/model/effort suggestion panel 对齐）。 */
data class ArgSuggestion(
    val value: String,
    val label: String,
    val desc: String = "",
)

data class ConversationPick(
    val id: Long,
    val title: String,
    val subtitle: String = "",
)

data class Attachment(
    val name: String,
    val uri: String,
    val video: com.andmx.llm.VideoAttachment? = null,
)

/** $ 技能联想项（解耦自 agent 层 SkillInstaller，Composer 只认这个）。 */
data class SkillSuggestion(
    val name: String,
    val path: String,
)

/** @ 提及联想项（子代理 / 会话 / 插件命令 / 文件浏览入口）。 */
enum class MentionKind { AGENT, SESSION, PLUGIN, FILE, FILE_BROWSER }

data class MentionSuggestion(
    val kind: MentionKind,
    val label: String,
    val subtitle: String = "",
    val payload: String = "",
    val conversationId: Long = 0L,
)

internal const val DEFAULT_PLACEHOLDER =
    "向 AndMX 提问，@ 提及文件，/ 使用命令或子智能体，\$ 使用技能，# 关联对话"

internal fun composerPlaceholder(flat: Boolean, isLoading: Boolean, guide: Boolean): String = when {
    isLoading && guide -> tr("继续输入，发送后引导当前这一轮")
    isLoading -> tr("继续输入，发送后加入队列，本轮结束后再跑")
    flat -> DEFAULT_PLACEHOLDER
    else -> "继续这个任务，@ 提及文件，/ 使用命令，\$ 使用技能"
}
