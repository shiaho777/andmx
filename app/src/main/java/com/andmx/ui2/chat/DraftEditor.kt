package com.andmx.ui2.chat

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import ui.feice.mochi.anim.MochiSprings
import ui.feice.mochi.basic.MochiSurface
import ui.feice.mochi.effect.content.MochiCounterText
import ui.feice.mochi.shape.MochiRoundedRectangle
import ui.feice.mochi.theme.MochiTheme

private val DraftMotion = MochiSprings.smooth<Float>(360, visibilityThreshold = 0.008f)
private val EditorGap = 12.dp

internal class DraftTransform {
    val progress = Animatable(0f)
    var origin by mutableStateOf(Offset.Zero)
    var source by mutableStateOf(Rect.Zero)
    var bodyTop by mutableFloatStateOf(0f)
}

private fun Modifier.draftHeader(transform: DraftTransform?): Modifier {
    if (transform == null) return this
    return graphicsLayer {
        val available = (transform.bodyTop - transform.origin.y) * transform.progress.value - EditorGap.toPx()
        val fraction = (available / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
        transformOrigin = TransformOrigin(.5f, 1f)
        scaleX = fraction
        scaleY = fraction
    }
}

private fun Modifier.draftFrame(transform: DraftTransform?, scrim: Color): Modifier {
    if (transform == null) return this
    return drawWithCache {
        val amount = transform.progress.value.coerceIn(0f, 1f)
        if (amount == 0f) return@drawWithCache onDrawWithContent {}
        val source = transform.source
        if (amount == 1f || source.isEmpty) return@drawWithCache onDrawWithContent { drawContent() }
        val origin = transform.origin
        val bounds = lerp(source.translate(-origin), Rect(Offset.Zero, size), amount)
        val clip = Path().apply { addRoundRect(RoundRect(bounds, CornerRadius(24.dp.toPx() * (1f - amount)))) }
        val offset = bounds.top - (transform.bodyTop - origin.y) * (1f - amount)
        onDrawWithContent {
            drawRect(scrim, alpha = .15f * amount)
            clipPath(clip) {
                translate(top = offset) { this@onDrawWithContent.drawContent() }
            }
        }
    }
}

internal class DraftInput(
    val field: TextFieldValue,
    val focus: FocusRequester,
    val container: Modifier,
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
    var expanded by rememberSaveable(draftId) { mutableStateOf(false) }
    val transform = remember(draftId) { DraftTransform() }
    val progress = transform.progress
    val showingEditor by remember(transform) { derivedStateOf { progress.value > 0f } }
    val reduced = LocalMotion.current.enterMs == 0
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var editing by remember(draftId) { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val field = if (editing.text == value) editing else TextFieldValue(value, TextRange(value.length))
    SideEffect { if (editing != field) editing = field }
    fun update(fromEditor: Boolean, next: TextFieldValue) {
        if (expanded != fromEditor) return
        val changed = next.text != editing.text
        editing = next
        if (changed) onValueChange(next.text)
    }

    val imeVisible = WindowInsets.isImeVisible
    var editorHadKeyboard by remember(draftId) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(expanded, draftId, imeVisible) {
        when {
            expanded -> editorHadKeyboard = editorHadKeyboard == true || imeVisible
            editorHadKeyboard != null -> {
                val refocus = imeVisible || editorHadKeyboard == false
                editorHadKeyboard = null
                editing = editing.copy(composition = null)
                if (refocus) focus.requestFocus()
            }
        }
    }
    LaunchedEffect(transform, expanded, reduced) {
        val target = if (expanded) 1f else 0f
        if (reduced) progress.snapTo(target) else progress.animateTo(target, DraftMotion)
    }
    val container = Modifier.onGloballyPositioned { transform.source = it.boundsInRoot() }
        .drawWithContent { if (!showingEditor) drawContent() }
    val input = DraftInput(field, focus, container, { update(false, it) }) {
        if (!expanded) {
            editing = editing.copy(composition = null)
            expanded = true
        }
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { transform.origin = it.positionInRoot() }) {
        Column(if (expanded) modifier.clearAndSetSemantics {} else modifier) {
            content(input)
        }
        if (expanded || showingEditor) {
            DraftEditor(
                value = field,
                attachments = attachments,
                change = { update(true, it) },
                close = { expanded = false },
                transform = transform,
            )
        }
        PredictiveBackHandler(enabled = expanded) { events ->
            try {
                events.collect { if (!reduced) progress.snapTo(1f - it.progress * 0.5f) }
                expanded = false
            } catch (cancelled: CancellationException) {
                if (expanded && !reduced) scope.launch { progress.animateTo(1f, DraftMotion) }
                throw cancelled
            }
        }
    }
}

@Composable
internal fun DraftEditor(
    value: TextFieldValue,
    attachments: Int,
    change: (TextFieldValue) -> Unit,
    close: () -> Unit,
    transform: DraftTransform? = null,
) {
    val focus = remember { FocusRequester() }
    val palette = MaterialTheme.colorScheme
    val length = value.text.length
    val overflow = length > DraftStore.MAX_CHARS
    Surface(
        modifier = Modifier.fillMaxSize().semantics { dialog() }.draftFrame(transform, palette.scrim),
        color = palette.background,
    ) {
        Column(
            Modifier.safeDrawingPadding().widthIn(max = Chrome.maxReadingWidth)
                .fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(EditorGap),
        ) {
            Row(
                Modifier.fillMaxWidth().draftHeader(transform),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("编辑草稿"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                PrimaryAction(onClick = close) { Text(tr("完成")) }
            }
            MochiSurface(
                modifier = Modifier.fillMaxWidth().weight(1f).onGloballyPositioned {
                    transform?.bodyTop = it.positionInRoot().y
                },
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
                        Box(Modifier.wrapContentHeight(Alignment.Top).fillMaxWidth()) {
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
