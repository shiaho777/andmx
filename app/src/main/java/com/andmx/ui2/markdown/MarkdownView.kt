package com.andmx.ui2.markdown

import com.andmx.ui2.settings.tr

import android.net.Uri
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Image
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.automirrored.outlined.WrapText
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.andmx.ui2.theme.pressAction
import kotlinx.coroutines.delay
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.andmx.ui2.theme.AndMXType
import com.andmx.ui2.theme.Chrome
import com.andmx.ui2.theme.blockSurface
import com.andmx.ui2.theme.workspaceLinkColor
import com.andmx.ui2.theme.LocalMotion

data class MarkdownHighlight(
    val start: Int,
    val endExclusive: Int,
    val isCurrent: Boolean = false,
)

@Composable
fun MarkdownView(
    markdown: String,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
    contentColor: Color = Color.Unspecified,
    bodySizeSp: Float = 0f,
    highlightRanges: List<MarkdownHighlight> = emptyList(),
    selectionActions: com.andmx.ui2.chat.SelectionActions? = null,
) {
    val parser = remember { IncrementalMarkdown.Parser() }
    val positioned = remember(markdown, streaming) {
        val blocks = if (streaming) {
            val incremental = parser.update(markdown)
            incremental.frozen + incremental.tail
        } else {
            MarkdownEngine.parseWithOffsets(markdown)
                .map { IncrementalMarkdown.PositionedBlock(it.block, it.startOffset) }
        }
        mergeAdjacentQuotes(blocks)
    }
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val textColor = if (contentColor == Color.Unspecified) {
        MaterialTheme.colorScheme.onSurface
    } else {
        contentColor
    }
    val linkColor = workspaceLinkColor()
    val mutedColor = textColor.copy(alpha = 0.82f)
    val reading = com.andmx.ui2.theme.LocalReadingFont.current
    val bodyStyle = if (bodySizeSp > 0f) {
        MaterialTheme.typography.bodyLarge.copy(
            fontFamily = reading,
            fontSize = bodySizeSp.sp,
            lineHeight = (bodySizeSp * 1.6f).sp,
        )
    } else {
        MaterialTheme.typography.bodyLarge.copy(fontFamily = reading)
    }

    val body = @Composable {
        Column(modifier = modifier.fillMaxWidth()) {
            positioned.forEachIndexed { index, positionedBlock ->
                val block = positionedBlock.node
                if (index > 0) Spacer(Modifier.height(if (block is MdBlock.Heading) 16.dp else 10.dp))
                androidx.compose.runtime.key(positionedBlock.key) {
                    when (block) {
                        is MdBlock.Heading -> {
                            val style = when (block.level) {
                                1 -> MaterialTheme.typography.headlineSmall
                                2 -> MaterialTheme.typography.titleLarge
                                3 -> MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp)
                                else -> MaterialTheme.typography.titleMedium
                            }
                            MarkdownText(
                                raw = block.text,
                                style = style.copy(fontWeight = FontWeight.Bold, fontFamily = reading),
                                color = textColor,
                                linkColor = linkColor,
                                highlightRanges = blockHighlights(block.text, highlightRanges, positionedBlock.key),
                            )
                        }

                        is MdBlock.Paragraph -> {
                            val paragraph = if (streaming && index == positioned.lastIndex) {
                                remember(block.text) { streamingParagraph(block.text) }
                            } else block.text
                            val images = remember(paragraph) { MarkdownImages.parseImageOnlyParagraph(paragraph) }
                            if (images != null) {
                                MarkdownImageParagraph(images, bodyStyle, textColor, linkColor)
                            } else {
                                MarkdownText(
                                    raw = paragraph,
                                    style = bodyStyle,
                                    color = textColor,
                                    linkColor = linkColor,
                                    highlightRanges = blockHighlights(block.text, highlightRanges, positionedBlock.key),
                                )
                            }
                        }

                        is MdBlock.Code -> {
                            val lang = block.lang.trim().lowercase()
                            val card = if (!streaming && lang == "andmx-ui") {
                                remember(block.code) { InteractiveCardSpec.parse(block.code) }
                            } else null
                            when {
                                lang == "mermaid" && !streaming -> MermaidBlock(block.code)
                                card != null -> InteractiveCard(card)
                                else -> CodeBlock(
                                    code = block.code,
                                    language = block.lang,
                                    isDark = isDark,
                                    lightweight = streaming,
                                )
                            }
                        }

                        is MdBlock.List -> {
                            Column {
                                block.items.forEachIndexed { i, item ->
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 1.dp),
                                    ) {
                                        Text(
                                            text = if (block.ordered) "${i + 1}. " else "• ",
                                            style = bodyStyle,
                                            color = mutedColor,
                                        )
                                        MarkdownText(
                                            raw = item,
                                            style = bodyStyle,
                                            color = textColor,
                                            linkColor = linkColor,
                                            modifier = Modifier.weight(1f),
                                            highlightRanges = blockHighlights(item, highlightRanges, positionedBlock.key),
                                        )
                                    }
                                }
                            }
                        }

                        is MdBlock.Quote -> {
                            Row(Modifier.height(IntrinsicSize.Min)) {
                                Box(
                                    Modifier
                                        .width(3.dp)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                                )
                                Spacer(Modifier.width(8.dp))
                                MarkdownText(
                                    raw = block.text,
                                    style = bodyStyle,
                                    color = mutedColor,
                                    linkColor = linkColor,
                                    modifier = Modifier.weight(1f),
                                    highlightRanges = blockHighlights(block.text, highlightRanges, positionedBlock.key),
                                )
                            }
                        }

                        is MdBlock.Table -> MarkdownTable(block, bodyStyle, textColor, linkColor)

                        is MdBlock.Math -> if (streaming) {
                            Text(block.tex, style = bodyStyle, color = textColor)
                        } else {
                            MathBlock(block.tex, block.display)
                        }
                    }
                }
            }
        }
    }
    if (selectionActions != null) {
        com.andmx.ui2.chat.SelectableWithToolbar(actions = selectionActions) { body() }
    } else {
        SelectionContainer { body() }
    }
}

private fun blockHighlights(
    raw: String,
    highlights: List<MarkdownHighlight>,
    blockStart: Int,
): List<MarkdownHighlight> {
    if (highlights.isEmpty()) return emptyList()
    val local = highlights.mapNotNull { h ->
        val s = h.start - blockStart
        val e = h.endExclusive - blockStart
        if (e > 0 && s < raw.length) {
            MarkdownHighlight(s.coerceAtLeast(0), e.coerceAtMost(raw.length), h.isCurrent)
        } else null
    }
    if (local.isEmpty()) return emptyList()
    val (plain, map) = InlineParser.renderMap(raw)
    if (plain == raw) return local
    val out = ArrayList<MarkdownHighlight>(local.size)
    for (h in local) {
        val needle = raw.substring(h.start, h.endExclusive)
        val idx = plain.indexOf(needle, ignoreCase = true)
        if (idx >= 0) {
            out += MarkdownHighlight(idx, idx + needle.length, h.isCurrent)
            continue
        }
        val ranges = InlineParser.mapRanges(listOf(h.start until h.endExclusive), map, plain.length)
        ranges.firstOrNull()?.let { out += MarkdownHighlight(it.first, it.last + 1, h.isCurrent) }
    }
    return out
}

@Composable
private fun MarkdownImageParagraph(
    images: List<MarkdownImages.ImageRef>,
    bodyStyle: TextStyle,
    textColor: Color,
    linkColor: Color,
) {
    Column(Modifier.fillMaxWidth()) {
        images.forEachIndexed { i, ref ->
            if (i > 0) Spacer(Modifier.height(6.dp))
            androidx.compose.runtime.key(ref.url) {
                MarkdownImageCard(ref, bodyStyle, textColor, linkColor)
            }
        }
    }
}

@Composable
private fun MarkdownImageCard(
    ref: MarkdownImages.ImageRef,
    bodyStyle: TextStyle,
    textColor: Color,
    linkColor: Color,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var bitmap by remember(ref.url) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(ref.url) { mutableStateOf(false) }
    LaunchedEffect(ref.url) {
        failed = false
        bitmap = MarkdownImageLoader.load(context, ref.url)
        if (bitmap == null) failed = true
    }
    val onClick = { openImageTarget(ref.url, uriHandler) }
    val current = bitmap
    when {
        current != null -> Image(
            bitmap = current,
            contentDescription = ref.alt,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onClick),
        )
        failed -> MarkdownText(
            raw = "![${ref.alt}](${ref.url})",
            style = bodyStyle,
            color = textColor,
            linkColor = linkColor,
        )
        else -> ImageShimmerPlaceholder(onClick)
    }
}

@Composable
private fun ImageShimmerPlaceholder(onClick: () -> Unit) {
    val infinite = rememberInfiniteTransition(label = "md-image")
    val shift by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = LocalMotion.current.shimmerSweep,
        label = "md-image-shift",
    )
    val base = MaterialTheme.colorScheme.surfaceContainerHighest
    val highlight = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    Box(
        Modifier
            .fillMaxWidth()
            .height(160.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(base, highlight, base),
                    start = Offset(shift * 1400f - 400f, 0f),
                    end = Offset(shift * 1400f, 160f),
                ),
            )
            .clickable(onClick = onClick),
    )
}

private fun openImageTarget(url: String, uriHandler: androidx.compose.ui.platform.UriHandler) {
    val local = localFilePath(url)
    if (local != null) {
        com.andmx.ui2.chat.ChatActionBus.openFile(local)
    } else {
        runCatching { uriHandler.openUri(if (url.contains("://")) url else Uri.fromFile(java.io.File(url)).toString()) }
    }
}

private fun mergeAdjacentQuotes(
    blocks: List<IncrementalMarkdown.PositionedBlock>,
): List<IncrementalMarkdown.PositionedBlock> {
    if (blocks.size < 2) return blocks
    val out = ArrayList<IncrementalMarkdown.PositionedBlock>(blocks.size)
    for (b in blocks) {
        val quote = b.node as? MdBlock.Quote
        val lastQuote = out.lastOrNull()?.node as? MdBlock.Quote
        if (quote != null && lastQuote != null) {
            out[out.lastIndex] = IncrementalMarkdown.PositionedBlock(
                MdBlock.Quote(lastQuote.text + "\n" + quote.text),
                out.last().key,
            )
        } else {
            out.add(b)
        }
    }
    return out
}

@Suppress("DEPRECATION")
@Composable
fun MarkdownText(
    raw: String,
    style: TextStyle,
    color: Color,
    linkColor: Color,
    modifier: Modifier = Modifier,
    highlightRanges: List<MarkdownHighlight> = emptyList(),
) {
    val codeBackground = MaterialTheme.colorScheme.primary.copy(alpha = .09f)
    val currentHighlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val otherHighlight = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f)
    val annotated = remember(raw, color, linkColor, codeBackground, highlightRanges, currentHighlight, otherHighlight) {
        val base = InlineParser.parse(raw, color, linkColor, codeBackground)
        if (highlightRanges.isEmpty()) {
            base
        } else {
            buildAnnotatedString {
                append(base)
                highlightRanges.forEach { h ->
                    val start = h.start.coerceIn(0, base.length)
                    val end = h.endExclusive.coerceIn(start, base.length)
                    if (end > start) {
                        addStyle(
                            SpanStyle(background = if (h.isCurrent) currentHighlight else otherHighlight),
                            start,
                            end,
                        )
                    }
                }
            }
        }
    }
    val hasLink = remember(annotated) {
        annotated.getStringAnnotations(InlineParser.UrlAnnotationTag, 0, annotated.length).any()
    }
    if (hasLink) {
        LinkAwareText(
            annotated = annotated,
            style = style,
            color = color,
            modifier = modifier,
        )
    } else {
        Text(
            text = annotated,
            style = style,
            color = color,
            modifier = modifier,
        )
    }
}

@Composable
private fun LinkAwareText(
    annotated: AnnotatedString,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var menuUrl by remember { mutableStateOf<String?>(null) }

    fun open(url: String) {
        val local = localFilePath(url)
        if (local != null) {
            com.andmx.ui2.chat.ChatActionBus.openFile(local)
        } else {
            runCatching { uriHandler.openUri(url) }
        }
    }

    Box {
        BasicText(
            text = annotated,
            style = style.copy(color = color),
            modifier = modifier.pointerInput(annotated) {
                detectTapGestures(
                    onTap = { position ->
                        val textLayout = layout ?: return@detectTapGestures
                        val offset = textLayout.getOffsetForPosition(position)
                        annotated.getStringAnnotations(
                            InlineParser.UrlAnnotationTag,
                            offset,
                            offset,
                        ).firstOrNull()?.let { open(it.item) }
                    },
                    onLongPress = { position ->
                        val textLayout = layout ?: return@detectTapGestures
                        val offset = textLayout.getOffsetForPosition(position)
                        menuUrl = annotated.getStringAnnotations(
                            InlineParser.UrlAnnotationTag,
                            offset,
                            offset,
                        ).firstOrNull()?.item
                    },
                )
            },
            onTextLayout = { layout = it },
        )
        DropdownMenu(
            expanded = menuUrl != null,
            onDismissRequest = { menuUrl = null },
        ) {
            DisableSelection {
                val url = menuUrl ?: return@DisableSelection
                DropdownMenuItem(
                    text = {
                        Text(tr(if (localFilePath(url) != null) "打开文件" else "在浏览器中打开"))
                    },
                    onClick = {
                        menuUrl = null
                        open(url)
                    },
                )
                DropdownMenuItem(
                    text = { Text(tr("复制链接")) },
                    onClick = {
                        menuUrl = null
                        clipboard.setText(AnnotatedString(url))
                    },
                )
            }
        }
    }
}

@Composable
private fun MarkdownTable(
    block: MdBlock.Table,
    bodyStyle: TextStyle,
    textColor: Color,
    linkColor: Color,
) {
    val columns = block.header.size
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.4f)),
    ) {
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .height(IntrinsicSize.Min)
                .padding(2.dp),
        ) {
            repeat(columns) { col ->
                Column(
                    Modifier
                        .widthIn(min = 88.dp, max = 260.dp)
                        .padding(horizontal = 8.dp),
                ) {
                    MarkdownText(
                        raw = block.header.getOrElse(col) { "" },
                        style = bodyStyle.copy(fontWeight = FontWeight.SemiBold, fontSize = (bodyStyle.fontSize.value * 0.92f).sp),
                        color = textColor,
                        linkColor = linkColor,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                    )
                    block.rows.forEach { row ->
                        MarkdownText(
                            raw = row.getOrElse(col) { "" },
                            style = bodyStyle.copy(fontSize = (bodyStyle.fontSize.value * 0.92f).sp),
                            color = textColor,
                            linkColor = linkColor,
                            modifier = Modifier.padding(vertical = 5.dp),
                        )
                    }
                }
                if (col < columns - 1) {
                    Box(
                        Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                    )
                }
            }
        }
    }
}

/** mermaid 代码块：渲染按钮 + 复制源码；图形经 assets/mermaid.min.js + WebView 离线渲染。 */
@Composable
private fun MermaidBlock(code: String) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var showDiagram by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.4f))
            .padding(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Mermaid 图表"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { showDiagram = true }) { Text(tr("查看图")) }
            TextButton(onClick = {
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(code))
            }) { Text(tr("复制")) }
        }
        if (showDiagram) {
            MermaidDiagramDialog(code = code, onDismiss = { showDiagram = false })
        }
        Text(
            code,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = AndMXType.micro.fontSize,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Mermaid 渲染对话框：WebView + assets/mermaid.min.js 离线渲染；渲染失败回退源码。 */
@Composable
private fun MermaidDiagramDialog(code: String, onDismiss: () -> Unit) {
    var renderError by remember { mutableStateOf<String?>(null) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { DisableSelection { Text(tr("Mermaid 图表")) } },
        text = {
            DisableSelection {
            if (renderError != null) {
                Column {
                    Text(tr("渲染失败：$renderError"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.padding(6.dp))
                    Text(
                        code,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = AndMXType.micro.fontSize),
                        modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    )
                }
            } else {
                androidx.compose.ui.viewinterop.AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 240.dp, max = 480.dp),
                    factory = { ctx ->
                        android.webkit.WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.useWideViewPort = true
                            setBackgroundColor(android.graphics.Color.TRANSPARENT)
                            addJavascriptInterface(
                                object {
                                    @android.webkit.JavascriptInterface
                                    fun onError(message: String) {
                                        post { renderError = message }
                                    }
                                },
                                "AndroidMermaid",
                            )
                            loadDataWithBaseURL(
                                "file:///android_asset/",
                                mermaidHtml(code),
                                "text/html",
                                "utf-8",
                                null,
                            )
                        }
                    },
                )
            }
            }
        },
        confirmButton = { DisableSelection { TextButton(onClick = onDismiss) { Text(tr("关闭")) } } },
    )
}

private fun mermaidHtml(code: String): String {
    val encoded = android.util.Base64.encodeToString(
        code.toByteArray(Charsets.UTF_8),
        android.util.Base64.NO_WRAP,
    )
    return """<!DOCTYPE html><html><head>
<meta name="viewport" content="width=device-width, initial-scale=1">
<script src="mermaid.min.js"></script>
<style>body{margin:0;padding:12px;background:transparent}#d{text-align:center}.err{color:#c00;font:12px monospace;white-space:pre-wrap}</style>
</head><body><div id="d">渲染中…</div>
<script>
try {
  var src = decodeURIComponent(escape(atob("$encoded")));
  mermaid.initialize({startOnLoad:false, theme:'neutral', securityLevel:'strict'});
  mermaid.render('mmd', src).then(function(r){
    document.getElementById('d').innerHTML = r.svg;
    var s = document.querySelector('#d svg');
    if (s) { s.removeAttribute('height'); s.style.maxWidth='100%'; s.style.height='auto'; }
  }).catch(function(e){ AndroidMermaid.onError(String(e && e.message || e)); });
} catch (e) { AndroidMermaid.onError(String(e && e.message || e)); }
</script></body></html>"""
}

@Composable
fun CodeBlock(
    code: String,
    language: String,
    isDark: Boolean,
    lightweight: Boolean = false,
) {
    val config = LocalCodePreviewConfig.current
    val theme = config.themeFor(isDark)
    CodeBlockThemed(
        code = code,
        language = language,
        theme = theme,
        showLineNumbers = config.showLineNumbers && !lightweight,
        wrapLongLines = config.wrapLongLines || lightweight,
        fontSize = config.fontSize,
        lightweight = lightweight,
        collapsible = !lightweight,
    )
}

@Composable
fun CodeBlockThemed(
    code: String,
    theme: CodeTheme,
    showLineNumbers: Boolean,
    wrapLongLines: Boolean,
    fontSize: Int,
    lightweight: Boolean = false,
    language: String = "",
    lineNumberStart: Int = 1,
    highlightRange: IntRange? = null,
    collapsible: Boolean = false,
) = com.andmx.ui2.theme.CodeDensity {
    var wrapOverride by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val wrap = wrapOverride ?: wrapLongLines
    val clipboard = LocalClipboardManager.current
    var expanded by rememberSaveable(code) { mutableStateOf(false) }
    var copied by remember(code) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }
    val lineCount = remember(code) { code.count { it == '\n' } + 1 }
    val canFold = collapsible && lineCount > 24
    val renderedCode = remember(code, canFold, expanded) {
        if (canFold && !expanded) code.lineSequence().take(16).joinToString("\n") else code
    }
    val renderedLines = if (canFold && !expanded) 16 else lineCount
    val highlighted = remember(renderedCode, theme, lightweight, highlightRange) {
        val base = if (lightweight) {
            AnnotatedString(renderedCode)
        } else {
            CodeHighlight.highlight(renderedCode, theme)
        }
        if (highlightRange == null) {
            base
        } else {
            androidx.compose.ui.text.buildAnnotatedString {
                append(base)
                var offset = 0
                renderedCode.split('\n').forEachIndexed { index, line ->
                    if (index + 1 in highlightRange) {
                        addStyle(
                            androidx.compose.ui.text.SpanStyle(background = theme.keyword.copy(alpha = 0.14f)),
                            offset,
                            offset + line.length,
                        )
                    }
                    offset += line.length + 1
                }
            }
        }
    }
    val muted = lerp(theme.foreground, theme.background, .21f)
    val header = lerp(theme.background, theme.foreground, .045f)
    val codeStyle = MaterialTheme.typography.bodyMedium.copy(
        fontFamily = FontFamily.Monospace,
        fontSize = fontSize.sp,
        lineHeight = (fontSize * 1.5f).sp,
        letterSpacing = 0.sp,
    )
    val sizeMotion = LocalMotion.current.contentSize()
    Column(
        Modifier.fillMaxWidth()
            .blockSurface(color = theme.background, shape = Chrome.panel, outline = lerp(theme.background, theme.foreground, .12f))
            .then(if (canFold) Modifier.animateContentSize(sizeMotion) else Modifier),
    ) {
        DisableSelection {
            Row(
                Modifier.fillMaxWidth().background(header).padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Code, null, Modifier.size(18.dp), tint = muted)
                Spacer(Modifier.width(7.dp))
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = language.ifBlank { tr("代码") },
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.labelMedium,
                        color = theme.foreground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!lightweight) {
                        Text(
                            tr("$lineCount 行"),
                            Modifier.padding(start = 8.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = muted,
                        )
                    }
                }
                Box(
                    Modifier.size(40.dp).clip(Chrome.inset)
                        .semantics { selected = wrap }
                        .pressAction(.92f) { wrapOverride = !wrap },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.WrapText, tr("自动换行"),
                        Modifier.background(if (wrap) theme.foreground.copy(alpha = .12f) else Color.Transparent, Chrome.control)
                            .padding(6.dp).size(18.dp),
                        tint = if (wrap) theme.foreground else muted,
                    )
                }
                Box(
                    Modifier.size(40.dp).clip(Chrome.inset).pressAction(.92f) {
                        clipboard.setText(AnnotatedString(code))
                        copied = true
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                        tr(if (copied) "已复制" else "复制代码"),
                        Modifier.size(17.dp),
                        tint = if (copied) theme.foreground else muted,
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth()
                .then(if (wrap) Modifier else Modifier.horizontalScroll(rememberScrollState()))
                .padding(horizontal = 12.dp, vertical = 12.dp),
        ) {
            var numbers by remember(renderedLines, lineNumberStart, wrap, showLineNumbers) {
                mutableStateOf(
                    if (showLineNumbers) (lineNumberStart until lineNumberStart + renderedLines).joinToString("\n") else "",
                )
            }
            if (showLineNumbers) {
                val digits = (lineNumberStart + renderedLines - 1).toString().length
                val gutter = with(LocalDensity.current) { (digits * fontSize * .65f).sp.toDp() }
                DisableSelection {
                    Text(
                        text = numbers, style = codeStyle, color = muted, textAlign = TextAlign.End,
                        softWrap = false, modifier = Modifier.width(gutter),
                    )
                }
                Spacer(Modifier.width(12.dp))
            }
            Text(
                text = highlighted, style = codeStyle, color = theme.foreground,
                onTextLayout = { layout ->
                    if (showLineNumbers && wrap) {
                        var number = lineNumberStart
                        numbers = buildString {
                            for (line in 0 until layout.lineCount) {
                                if (line > 0) append('\n')
                                val offset = layout.getLineStart(line)
                                if (offset == 0 || renderedCode[offset - 1] == '\n') append(number++)
                            }
                        }
                    }
                },
            )
        }
        if (canFold) {
            DisableSelection {
                Row(
                    Modifier.fillMaxWidth().background(header).pressAction { expanded = !expanded }
                        .heightIn(min = 44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                ) {
                    Icon(
                        if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                        null, Modifier.size(18.dp), tint = theme.foreground,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        if (expanded) tr("收起代码") else tr("展开代码") + " · " + tr("$lineCount 行"),
                        style = MaterialTheme.typography.labelMedium,
                        color = theme.foreground,
                    )
                }
            }
        }
    }
}

private fun localFilePath(target: String): String? {
    if (target.startsWith("#") || target.startsWith("mailto:")) return null
    if (target.startsWith("file://")) return decodePercentPath(target.removePrefix("file://"))
    if (target.contains("://")) return null
    return decodePercentPath(target)
}

private fun decodePercentPath(value: String): String = buildString {
    var i = 0
    while (i < value.length) {
        if (value[i] == '%' && i + 2 < value.length) {
            val code = value.substring(i + 1, i + 3).toIntOrNull(16)
            if (code != null) {
                append(code.toChar())
                i += 3
                continue
            }
        }
        append(value[i])
        i++
    }
}
