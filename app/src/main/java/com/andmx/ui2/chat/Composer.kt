package com.andmx.ui2.chat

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
import com.andmx.ui2.theme.windowWidthDp
import ui.feice.mochi.shape.MochiRoundedRectangle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.material.icons.outlined.Check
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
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

/**
 * 对话输入区。
 *
 *
 * `+` 菜单：
 * 添加附件 / 插入 @ / 插入 # / 插入 /
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Composer(
    value: String,
    onValueChange: (String) -> Unit,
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
    contextHeader: (@Composable () -> Unit)? = null,
    onManageModels: (() -> Unit)? = null,
    draftId: Long = 0L,
    inputFocusRequester: FocusRequester = remember { FocusRequester() },
) {
    val motion = LocalMotion.current
    val canSend = value.isNotBlank() || attachments.isNotEmpty() || contextChips.isNotEmpty()
    var modelMenuOpen by remember { mutableStateOf(false) }
    LaunchedEffect(modelMenuToken) {
        if (modelMenuToken > 0) modelMenuOpen = true
    }
    var inputFocused by remember { mutableStateOf(false) }
    var editFull by remember(draftId) { mutableStateOf(false) }
    var editing by remember(draftId) { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    var restoreFocus by remember(draftId) { mutableStateOf(false) }
    val fieldValue = if (editing.text == value) editing else TextFieldValue(value, TextRange(value.length))
    SideEffect { if (editing != fieldValue) editing = fieldValue }
    if (editFull) DraftEditor(fieldValue, attachments.size, { updated ->
        editing = updated
        if (updated.text != value) onValueChange(updated.text)
    }) {
        editFull = false
        restoreFocus = true
    }
    LaunchedEffect(editFull, restoreFocus) {
        if (!editFull && restoreFocus) {
            inputFocusRequester.requestFocus()
            restoreFocus = false
        }
    }
    val focusAmount by animateFloatAsState(
        targetValue = if (inputFocused) 1f else 0f,
        animationSpec = motion.fastEffects,
        label = "composerFocus",
    )
    val borderColor = lerp(
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = .42f),
        MaterialTheme.colorScheme.primary.copy(alpha = .55f),
        focusAmount,
    )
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
                        editing = TextFieldValue(next, TextRange(start + 1))
                        onValueChange(next)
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

        val composerShape = MochiRoundedRectangle((30f - 10f * focusAmount).dp)
        MochiSurface(
            modifier = Modifier.fillMaxWidth().border(2.dp, borderColor, composerShape),
            shape = composerShape,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                if (contextHeader != null) {
                    contextHeader()
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 6.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f),
                    )
                }
                VoiceCapsuleBar(voiceState)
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

                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    val replies = contextChips.filter { it.kind == ContextChipKind.MESSAGE }
                    if (replies.isNotEmpty()) {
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
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        BasicTextField(
                            value = fieldValue,
                            onValueChange = {
                                editing = it
                                if (it.text != value) {
                                    historyBrowse = null
                                    onValueChange(it.text)
                                }
                            },
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            maxLines = 8,
                            decorationBox = { inner ->
                                Box(Modifier.fillMaxWidth().padding(start = 4.dp, top = 11.dp, bottom = 10.dp)) {
                                    if (value.isEmpty() && contextChips.isEmpty() && attachments.isEmpty()) {
                                        val hint = if (!inputFocused && !isLoading && inputHistory.isNotEmpty()) {
                                            tr("继续这个任务…")
                                        } else placeholder
                                        Text(
                                            hint,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    inner()
                                }
                            },
                            modifier = Modifier
                                .focusRequester(inputFocusRequester)
                                .weight(1f)
                                .onFocusChanged { inputFocused = it.isFocused }
                                .heightIn(min = 44.dp, max = 168.dp),
                        )
                        if (inputFocused || value.isNotEmpty()) {
                            CircleIcon(Icons.Outlined.OpenInFull, "全屏编辑") { editFull = true }
                        }
                        if (inputHistory.isNotEmpty()) {
                            InputHistoryMenu(history = inputHistory, onPick = onPickHistory)
                        }
                    }
                }

                if (isLoading && steeringPending) {
                    SteerBar(
                        pending = true,
                        onCancel = onCancelSteer,
                        onGuide = {},
                    )
                    Spacer(Modifier.size(6.dp))
                }

                ExtensionSlotHost(ExtensionSlotIds.COMPOSER_STATUS, Modifier.fillMaxWidth())

                val contextActions: @Composable RowScope.() -> Unit = {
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
                }
                val modelActions: @Composable RowScope.() -> Unit = {
                    if (planOverlayActive) {
                        PlanOverlayChip(onExit = onExitPlanMode)
                    }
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
                }
                val sendActions: @Composable RowScope.() -> Unit = {
                    if (!workbench.slim) VoiceMicButton(voiceState)
                    SendStopButton(
                        isLoading = isLoading,
                        canSend = canSend,
                        guideFollowUps = guideFollowUps,
                        onSend = onSend,
                        onStop = onStop,
                    )
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                    val minToolbarWidth = 136.dp + 86.dp * scale +
                        (if (isLoading && canSend) 44.dp else 0.dp)
                    if (maxWidth >= minToolbarWidth && !planOverlayActive) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            contextActions()
                            modelActions()
                            sendActions()
                        }
                    } else {
                        Column {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                content = modelActions,
                            )
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                contextActions()
                                Spacer(Modifier.weight(1f))
                                sendActions()
                            }
                        }
                    }
                }
            }
        }
    }
}

// ── turnSteer 引导条（运行中把草稿注入当前轮）────────────────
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
    Box {
        CircleIcon(Icons.Outlined.History, tr("历史提示词")) { expanded = true }
        ContentMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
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
    CircleIcon(Icons.Outlined.Add, tr("添加上下文")) { sheet.show() }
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
            MochiListCard(colors = rows) {
                PlusMenuItem(Icons.Outlined.Image, tr("添加图片"), tr("从相册或文件选择图片")) {
                    sheet.hide()
                    onAddAttachment()
                }
                if (onAddVideo != null) {
                    PlusMenuItem(Icons.Outlined.Videocam, tr("添加视频"), tr("每条消息最多 20 MiB 视频")) {
                        sheet.hide()
                        onAddVideo()
                    }
                }
                PlusMenuItem(
                    Icons.AutoMirrored.Outlined.InsertDriveFile,
                    tr("添加文档给模型"),
                    tr("文本/代码/JSON 等可读文档会直接内联为上下文"),
                ) {
                    sheet.hide()
                    onAddDocument()
                }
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
    val panelShape = Chrome.panel
    val motion = LocalMotion.current

    Box(modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
            modifier = Modifier
                .fillMaxWidth()
                .clip(Chrome.control)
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
                modifier = Modifier.weight(1f),
                label = "composerModel",
            ) { label ->
                Text(
                    tr(label.ifBlank { "选择模型" }),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (label.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Icon(
                Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
        }

        if (expanded) {
            val density = LocalDensity.current
            val position = remember(density) {
                with(density) { ComposerMenuPosition(12.dp.roundToPx(), 4.dp.roundToPx()) }
            }
            val width = minOf(320.dp, (windowWidthDp() - 24.dp).coerceAtLeast(0.dp))
            Popup(
                popupPositionProvider = position,
                onDismissRequest = { onExpandedChange(false) },
                properties = PopupProperties(focusable = true),
            ) {
                Box(
                    Modifier
                        .width(width)
                        .clip(panelShape)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, panelShape)
                        .background(MaterialTheme.colorScheme.surface),
                ) {
                    Column(Modifier.heightIn(max = 320.dp)) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            if (query.isEmpty()) {
                                Text(tr("搜索模型…"),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface,
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        HorizontalDivider()
                        Row(Modifier.weight(1f, fill = false)) {
                            if (showProviderRail) {
                                Column(
                                    Modifier
                                        .widthIn(min = 100.dp, max = 112.dp)
                                        .verticalScroll(rememberScrollState())
                                        .background(MaterialTheme.colorScheme.surfaceContainerLow),
                                ) {
                                    enabledProviders.forEach { p ->
                                        val selected = p.id == focusProviderId
                                        val active = p.id == activeProviderId
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(
                                                    if (selected) {
                                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                                    } else {
                                                        MaterialTheme.colorScheme.surfaceContainerLow
                                                    },
                                                )
                                                .pressAction {
                                                    focusProviderId = p.id
                                                    query = ""
                                                }
                                                .padding(horizontal = 10.dp, vertical = 10.dp),
                                        ) {
                                            if (active) {
                                                Box(
                                                    Modifier
                                                        .size(6.dp)
                                                        .clip(CircleShape)
                                                        .background(MaterialTheme.colorScheme.primary),
                                                )
                                                Spacer(Modifier.width(6.dp))
                                            } else {
                                                Spacer(Modifier.width(12.dp))
                                            }
                                            Text(
                                                tr(p.name.ifBlank { tr("未命名") }),
                                                style = MaterialTheme.typography.labelMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                            val focus = if (showProviderRail) {
                                enabledProviders.firstOrNull { it.id == focusProviderId }
                                    ?: enabledProviders.firstOrNull()
                            } else {
                                enabledProviders.firstOrNull()
                            }
                            val models = (focus?.models?.keys?.toList() ?: emptyList())
                                .filter { query.isBlank() || it.contains(query, ignoreCase = true) }
                            Column(
                                Modifier
                                    .weight(1f)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                if (models.isEmpty()) {
                                    Text(
                                        tr(
                                            when {
                                                focus == null && enabledProviders.isEmpty() -> tr("暂无供应商")
                                                focus == null -> tr("选择供应商")
                                                else -> tr("该供应商暂无模型")
                                            },
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                                models.forEach { mid ->
                                    val isSelected =
                                        focus?.id == activeProviderId && mid == selectedModel
                                    val display = focus?.models?.get(mid)?.displayName
                                        ?.takeIf { it.isNotBlank() } ?: mid
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(
                                                if (isSelected) {
                                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                                } else {
                                                    MaterialTheme.colorScheme.surface
                                                },
                                            )
                                            .pressAction {
                                                if (focus != null) {
                                                    onSwitchModel(focus.id, mid)
                                                    onExpandedChange(false)
                                                }
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                    ) {
                                        if (isSelected) {
                                            Icon(
                                                Icons.Outlined.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                            Spacer(Modifier.width(8.dp))
                                        }
                                        Text(
                                            display,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                        ModelEffortControl(reasoning, effort, onSelectEffort)
                        if (onManageModels != null) {
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(tr("管理模型"), style = MaterialTheme.typography.bodyMedium) },
                                onClick = {
                                    onExpandedChange(false)
                                    onManageModels()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

// ── 思考级别 ──────────────────────────────────────────────────────────────

private class ComposerMenuPosition(
    private val margin: Int,
    private val gap: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = if (layoutDirection == LayoutDirection.Ltr) {
            anchorBounds.right - popupContentSize.width
        } else {
            anchorBounds.left
        }
        val above = anchorBounds.top - popupContentSize.height - gap
        val below = anchorBounds.bottom + gap
        val y = if (above >= margin || anchorBounds.top >= windowSize.height - anchorBounds.bottom) {
            above
        } else {
            below
        }
        return IntOffset(
            x.coerceIn(margin, maxOf(margin, windowSize.width - popupContentSize.width - margin)),
            y.coerceIn(margin, maxOf(margin, windowSize.height - popupContentSize.height - margin)),
        )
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
private fun SendStopButton(
    isLoading: Boolean,
    canSend: Boolean,
    guideFollowUps: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val motion = LocalMotion.current
    val colors = MaterialTheme.colorScheme
    if (isLoading) {
        MochiMorphBox(
            shape = MochiExpressiveShapes.Square,
            pressedShape = MochiExpressiveShapes.Circle,
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onStop()
            },
            colors = MochiMorphBoxDefaults.colors(colors.errorContainer, colors.onErrorContainer),
            modifier = Modifier.size(46.dp),
        ) {
            Icon(Icons.Outlined.Stop, tr("停止生成"), Modifier.size(22.dp), tint = colors.onErrorContainer)
        }
    }
    if (!isLoading || canSend) {
        MochiMorphBox(
            shape = if (canSend) MochiExpressiveShapes.Circle else MochiExpressiveShapes.Square,
            pressedShape = MochiExpressiveShapes.Cookie4Sided,
            onClick = if (canSend) {
                {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onSend()
                }
            } else null,
            colors = MochiMorphBoxDefaults.colors(
                if (canSend) colors.primary else colors.surfaceContainerHigh,
                if (canSend) colors.onPrimary else colors.onSurfaceVariant,
            ),
            modifier = Modifier.size(46.dp).then(
                if (canSend) Modifier else Modifier.semantics(mergeDescendants = true) {
                    role = Role.Button
                    disabled()
                },
            ),
        ) {
            AnimatedContent(
                targetState = isLoading && !guideFollowUps,
                transitionSpec = { motion.crossfade() },
                label = "sendAction",
            ) { queued ->
                val description = when {
                    queued -> tr("加入队列")
                    isLoading -> tr("发送后续消息")
                    else -> tr("发送")
                }
                Icon(
                    if (queued) Icons.AutoMirrored.Outlined.PlaylistAdd else Icons.Outlined.ArrowUpward,
                    description,
                    tint = if (canSend) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

// ── 共用小件 ──────────────────────────────────────────────────────────────

@Composable
private fun CircleIcon(icon: ImageVector, desc: String, onClick: () -> Unit) {
    ActionIcon(onClick = onClick, modifier = Modifier.size(44.dp), style = MochiButtonStyle.Tonal) {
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
