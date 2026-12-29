package com.andmx.ui2.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.dialog
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.andmx.R
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.Chrome
import com.andmx.ui2.theme.LocalMotion
import com.andmx.ui2.theme.PrimaryAction
import kotlinx.coroutines.delay
import ui.feice.mochi.basic.MochiSurface
import ui.feice.mochi.effect.content.MochiCounterText
import ui.feice.mochi.navigation.MochiNavHost
import ui.feice.mochi.navigation.MochiPageTransition
import ui.feice.mochi.navigation.mochiNavSharedElement
import ui.feice.mochi.navigation.rememberMochiNavigator
import ui.feice.mochi.shape.MochiRoundedRectangle
import ui.feice.mochi.theme.MochiTheme

private const val ChatRoute = "chat"
internal const val DraftSource = "draft-input"

internal fun Modifier.draftTextTransition() =
    fillMaxWidth().mochiNavSharedElement("draft-text", contentScale = ContentScale.Fit)

internal class DraftInput(
    val field: TextFieldValue,
    val focus: FocusRequester,
    val update: (TextFieldValue) -> Unit,
    val expand: () -> Unit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DraftEditorHost(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    draftId: Long = 0L,
    attachments: Int = 0,
    content: @Composable ColumnScope.(DraftInput) -> Unit,
) {
    val navigator = rememberMochiNavigator(ChatRoute)
    val route = "editor/$draftId"
    val focus = remember { FocusRequester() }
    var editing by remember(draftId) { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val field = if (editing.text == value) editing else TextFieldValue(value, TextRange(value.length))
    SideEffect { if (editing != field) editing = field }
    fun update(page: String, next: TextFieldValue) {
        if (navigator.current != page) return
        val changed = next.text != editing.text
        editing = next
        if (changed) onValueChange(next.text)
    }

    val expanded = navigator.current == route
    val imeVisible = WindowInsets.isImeVisible
    var editorHadKeyboard by remember(draftId) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(navigator.current, draftId, imeVisible) {
        when {
            expanded -> editorHadKeyboard = editorHadKeyboard == true || imeVisible
            navigator.canPop -> navigator.popToRootImmediately()
            editorHadKeyboard != null -> {
                val refocus = imeVisible || editorHadKeyboard == false
                editorHadKeyboard = null
                editing = editing.copy(composition = null)
                if (refocus) focus.requestFocus()
            }
        }
    }
    val input = DraftInput(field, focus, { update(ChatRoute, it) }) {
        if (!navigator.canPop) {
            editing = editing.copy(composition = null)
            navigator.push(route, MochiPageTransition.MaterialContainerTransform, from = DraftSource)
        }
    }
    MochiNavHost(
        navigator = navigator,
        defaultTransition = MochiPageTransition.MaterialContainerTransform,
        modifier = Modifier.fillMaxSize(),
        windowGlass = false,
        durationScale = if (LocalMotion.current.enterMs == 0) 0f else 1f,
    ) { page ->
        when (page) {
            ChatRoute -> Column(if (expanded) modifier.clearAndSetSemantics {} else modifier) {
                content(input)
            }
            route -> DraftEditor(
                value = field,
                attachments = attachments,
                change = { update(page, it) },
                close = { navigator.pop() },
                expanded = expanded,
            )
        }
    }
}

@Composable
internal fun DraftEditor(
    value: TextFieldValue,
    attachments: Int,
    change: (TextFieldValue) -> Unit,
    close: () -> Unit,
    expanded: Boolean = true,
) {
    val focus = remember { FocusRequester() }
    val motion = LocalMotion.current
    val header = remember { Animatable(if (motion.enterMs == 0) 1f else 0f) }
    LaunchedEffect(expanded) {
        if (expanded) delay(motion.fastMs.toLong())
        header.animateTo(if (expanded) 1f else 0f, if (expanded) motion.defaultSpatial else motion.fastEffects)
    }
    val palette = MaterialTheme.colorScheme
    val length = value.text.length
    val overflow = length > DraftStore.MAX_CHARS
    Surface(Modifier.fillMaxSize().semantics { dialog() }, color = palette.background) {
        Column(
            Modifier.safeDrawingPadding().widthIn(max = Chrome.maxReadingWidth)
                .fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().clipToBounds().graphicsLayer {
                    translationY = size.height * (header.value - 1f)
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("编辑草稿"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                PrimaryAction(onClick = close) { Text(tr("完成")) }
            }
            MochiSurface(
                modifier = Modifier.fillMaxWidth().weight(1f),
                shape = MochiRoundedRectangle(28.dp),
                color = palette.surface,
            ) {
                BasicTextField(
                    value = value,
                    onValueChange = change,
                    modifier = Modifier.fillMaxSize().padding(18.dp).focusRequester(focus),
                    textStyle = MochiTheme.textStyles.body.copy(color = palette.onSurface),
                    cursorBrush = SolidColor(palette.primary),
                    decorationBox = { editor ->
                        Box(Modifier.wrapContentHeight(Alignment.Top).draftTextTransition()) {
                            if (value.text.isEmpty()) {
                                Text(tr("输入需求、代码或错误信息"), style = MochiTheme.textStyles.body, color = palette.onSurfaceVariant)
                            }
                            editor()
                        }
                    },
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    when {
                        overflow -> tr("超出部分不会保存到草稿")
                        attachments > 0 -> pluralStringResource(R.plurals.draft_attachment_notice, DraftStore.MAX_DRAFTS, attachments, DraftStore.MAX_DRAFTS)
                        else -> pluralStringResource(R.plurals.draft_retention_notice, DraftStore.MAX_DRAFTS, DraftStore.MAX_DRAFTS)
                    },
                    color = if (overflow) palette.error else palette.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                MochiCounterText(
                    value = length.toLong(),
                    color = if (overflow) palette.error else palette.primary,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    format = { "$it / ${DraftStore.MAX_CHARS}" },
                )
            }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
