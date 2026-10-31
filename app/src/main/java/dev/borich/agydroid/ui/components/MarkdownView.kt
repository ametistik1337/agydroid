package dev.borich.agydroid.ui.components

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Functions
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import coil.request.ImageRequest
import java.io.File
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.borich.agydroid.ui.theme.BorderDark
import dev.borich.agydroid.ui.theme.GeminiAmber
import dev.borich.agydroid.ui.theme.GeminiBlue
import dev.borich.agydroid.ui.theme.GeminiCyan
import dev.borich.agydroid.ui.theme.GeminiPurple
import dev.borich.agydroid.ui.theme.LocalAppColors
import dev.borich.agydroid.ui.theme.SurfaceVariantDark
import dev.borich.agydroid.ui.theme.TextMuted
import dev.borich.agydroid.ui.theme.TextPrimary
import dev.borich.agydroid.ui.theme.TextSecondary

enum class AlertType(val title: String) {
    NOTE("Note"),
    TIP("Tip"),
    IMPORTANT("Important"),
    WARNING("Warning"),
    CAUTION("Caution")
}

data class TableData(
    val headers: List<String>,
    val alignments: List<TextAlign>,
    val rows: List<List<String>>
)

sealed class MarkdownBlock {
    data class CodeBlock(val code: String, val language: String) : MarkdownBlock()
    data class MermaidDiagram(val code: String) : MarkdownBlock()
    data class MathBlock(val latex: String) : MarkdownBlock()
    data class Image(val source: String, val alt: String = "") : MarkdownBlock()
    data class Heading(val text: String, val level: Int) : MarkdownBlock()
    data class Alert(val type: AlertType, val text: String) : MarkdownBlock()
    data class BlockQuote(val text: String) : MarkdownBlock()
    data class BulletItem(val text: String, val indentLevel: Int, val isTask: Boolean = false, val isChecked: Boolean = false) : MarkdownBlock()
    data class NumberedItem(val number: String, val text: String, val indentLevel: Int = 0) : MarkdownBlock()
    data class Table(val tableData: TableData) : MarkdownBlock()
    object Divider : MarkdownBlock()
    data class Paragraph(val text: String) : MarkdownBlock()
}

@Composable
fun StreamingCursor(
    modifier: Modifier = Modifier,
    width: Dp = 2.dp,
    height: Dp = 14.dp
) {
    val colors = LocalAppColors.current
    val infiniteTransition = rememberInfiniteTransition(label = "cursorPulse")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 0.2f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cursorAlpha"
    )
    Box(
        modifier = modifier
            .size(width = width, height = height)
            .background(colors.accent.copy(alpha = alpha))
    )
}

@Composable
fun MarkdownContent(
    content: String,
    modifier: Modifier = Modifier,
    isUser: Boolean = false,
    isStreaming: Boolean = false,
    onImageClick: ((source: String, alt: String) -> Unit)? = null
) {
    val colors = LocalAppColors.current
    val blocks = remember(content) { parseMarkdownBlocks(content) }
    val inlinePrimary = if (isUser) Color.White else colors.textPrimary
    var localPreviewImage by remember { mutableStateOf<Pair<String, String>?>(null) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        blocks.forEachIndexed { index, block ->
            when (block) {
                is MarkdownBlock.Image -> {
                    ImageBlockView(
                        source = block.source,
                        alt = block.alt,
                        onClick = {
                            if (onImageClick != null) {
                                onImageClick(block.source, block.alt)
                            } else {
                                localPreviewImage = Pair(block.source, block.alt)
                            }
                        }
                    )
                }
                is MarkdownBlock.CodeBlock -> {
                    CodeBlockView(code = block.code, language = block.language)
                }
                is MarkdownBlock.MermaidDiagram -> {
                    MermaidCardView(code = block.code)
                }
                is MarkdownBlock.MathBlock -> {
                    MathBlockView(latex = block.latex)
                }
                is MarkdownBlock.Table -> {
                    TableView(tableData = block.tableData)
                }
                is MarkdownBlock.Alert -> {
                    AlertCardView(alert = block)
                }
                is MarkdownBlock.Heading -> {
                    val fontSize = when (block.level) {
                        1 -> 20.sp
                        2 -> 17.sp
                        3 -> 15.sp
                        else -> 14.sp
                    }
                    val inlineText = parseMarkdownInline(block.text, primaryColor = inlinePrimary, accentColor = colors.accent)
                    Text(
                        text = inlineText,
                        color = inlinePrimary,
                        fontSize = fontSize,
                        fontWeight = FontWeight.Bold,
                        lineHeight = (fontSize.value * 1.3).sp,
                        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                    )
                }
                is MarkdownBlock.BlockQuote -> {
                    BlockQuoteView(quote = block.text)
                }
                is MarkdownBlock.BulletItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indentLevel * 16).dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        if (block.isTask) {
                            if (block.isChecked) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Done",
                                    tint = Color(0xFF10B981),
                                    modifier = Modifier
                                        .size(16.dp)
                                        .padding(top = 2.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.RadioButtonUnchecked,
                                    contentDescription = "Pending",
                                    tint = colors.textMuted,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .padding(top = 2.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = parseMarkdownInline(block.text, primaryColor = inlinePrimary, accentColor = colors.accent),
                                color = if (block.isChecked) colors.textSecondary else inlinePrimary,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                textDecoration = if (block.isChecked) TextDecoration.LineThrough else TextDecoration.None,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            Text(
                                text = "•",
                                color = colors.accent,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(end = 8.dp)
                            )
                            Text(
                                text = parseMarkdownInline(block.text, primaryColor = inlinePrimary, accentColor = colors.accent),
                                color = inlinePrimary,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                is MarkdownBlock.NumberedItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indentLevel * 16).dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "${block.number}. ",
                            color = colors.accent,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(end = 4.dp)
                        )
                        Text(
                            text = parseMarkdownInline(block.text, primaryColor = inlinePrimary, accentColor = colors.accent),
                            color = inlinePrimary,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                is MarkdownBlock.Divider -> {
                    HorizontalDivider(
                        color = colors.border,
                        thickness = 1.dp,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
                is MarkdownBlock.Paragraph -> {
                    if (block.text.isNotBlank()) {
                        Text(
                            text = parseMarkdownInline(block.text, primaryColor = inlinePrimary, accentColor = colors.accent),
                            color = inlinePrimary,
                            fontSize = 14.sp,
                            lineHeight = 20.5.sp
                        )
                    }
                }
                else -> {}
            }
        }
        if (isStreaming) {
            StreamingCursor(
                modifier = Modifier.padding(start = 2.dp, top = 2.dp),
                height = 14.dp
            )
        }
    }

    localPreviewImage?.let { (src, alt) ->
        FullScreenImageDialog(
            source = src,
            alt = alt,
            onDismiss = { localPreviewImage = null }
        )
    }
}

@Composable
fun ImageBlockView(
    source: String,
    alt: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val imageModel = remember(source) { ImageShareSaveHelper.resolveImageSource(context, source) }

    val cleanLabel = remember(source, alt) {
        when {
            alt.isNotBlank() -> alt
            source.startsWith("data:image/") -> "сгенерированное изображение"
            source.contains("/") -> source.substringAfterLast('/').substringBefore('?')
            else -> "изображение"
        }
    }

    val ext = remember(source) {
        when {
            source.startsWith("data:image/") -> source.substringAfter("data:image/").substringBefore(";").uppercase()
            source.contains(".") -> source.substringBefore('?').substringAfterLast('.').uppercase()
            else -> "IMG"
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceVariant)
            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
            .clickable { onClick() }
    ) {
        SubcomposeAsyncImage(
            model = ImageRequest.Builder(context)
                .data(imageModel)
                .crossfade(true)
                .build(),
            contentDescription = cleanLabel,
            modifier = Modifier.fillMaxWidth()
        ) {
            val imageScope = this
            val state = painter.state
            when (state) {
                is AsyncImagePainter.State.Loading -> {
                    // Terminal plate placeholder (card_hi)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                            .background(colors.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            val infiniteTransition = rememberInfiniteTransition(label = "imgPulse")
                            val pulseAlpha by infiniteTransition.animateFloat(
                                initialValue = 0.3f,
                                targetValue = 1f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(700, easing = FastOutSlowInEasing),
                                    repeatMode = RepeatMode.Reverse
                                ),
                                label = "pulseAlpha"
                            )
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(RoundedCornerShape(3.5.dp))
                                    .background(colors.accent.copy(alpha = pulseAlpha))
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "загрузка изображения…",
                                color = colors.textMuted,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
                is AsyncImagePainter.State.Error -> {
                    // Terminal plate for error
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surfaceVariant)
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = "ошибка",
                                tint = colors.textMuted,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "не удалось загрузить изображение",
                                    color = colors.textPrimary,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (source.length <= 120 && !source.startsWith("data:image/")) {
                                    Text(
                                        text = source,
                                        color = colors.textMuted,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
                else -> {
                    // Success state with R=8dp, border and badge
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.bg)
                    ) {
                        imageScope.SubcomposeAsyncImageContent(
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 380.dp)
                        )

                        // Terminal format badge
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.bg.copy(alpha = 0.85f))
                                .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = ext.take(5),
                                color = colors.accent,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        // Bottom caption if alt text available
                        if (alt.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .fillMaxWidth()
                                    .background(colors.surface.copy(alpha = 0.88f))
                                    .border(
                                        width = 1.dp,
                                        color = colors.border,
                                        shape = RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp)
                                    )
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = alt,
                                    color = colors.textPrimary,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CodeBlockView(
    code: String,
    language: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val displayLang = if (language.isNotBlank()) language.uppercase() else "CODE"
    val highlightedCode = remember(code, language) {
        CodeHighlighter.highlight(code, language)
    }
    val lines = remember(code) { code.lines() }
    val lineCount = lines.size
    val lineNumbersText = remember(lineCount) {
        (1..lineCount).joinToString("\n")
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF090D14))
            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF111722))
                .padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(RoundedCornerShape(3.5.dp))
                        .background(colors.accent)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = displayLang,
                    color = colors.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "  •  $lineCount ${if (lineCount == 1) "строка" else "строк"}",
                    color = colors.textMuted,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            IconButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("code", code))
                    Toast.makeText(context, "Код скопирован", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.size(26.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = "Copy code",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }

        // Code Area with Line Numbers
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .padding(vertical = 10.dp)
        ) {
            // Line numbers column
            Text(
                text = lineNumbersText,
                color = Color(0xFF485568),
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 18.sp,
                textAlign = TextAlign.End,
                modifier = Modifier
                    .padding(start = 10.dp, end = 8.dp)
                    .widthIn(min = 20.dp)
            )

            // Vertical divider
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(Color(0xFF222B38))
            )

            // Syntax-highlighted code
            Box(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(scrollState)
                    .padding(start = 10.dp, end = 12.dp)
            ) {
                Text(
                    text = highlightedCode,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 18.sp
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MermaidCardView(
    code: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Diagram, 1 = Code

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF080808))
            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
    ) {
        // Tab Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF111111))
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.AccountTree,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "MERMAID",
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                // Tab switcher
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF1E1E1E))
                        .padding(2.dp)
                ) {
                    Text(
                        text = "Diagram",
                        color = if (selectedTab == 0) Color.White else colors.textMuted,
                        fontSize = 10.5.sp,
                        fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (selectedTab == 0) colors.surfaceVariant else Color.Transparent)
                            .clickable { selectedTab = 0 }
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                    Text(
                        text = "Code",
                        color = if (selectedTab == 1) Color.White else colors.textMuted,
                        fontSize = 10.5.sp,
                        fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (selectedTab == 1) colors.surfaceVariant else Color.Transparent)
                            .clickable { selectedTab = 1 }
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                IconButton(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("mermaid", code))
                        Toast.makeText(context, "Copied diagram syntax", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.size(26.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Copy code",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        if (selectedTab == 0) {
            // Interactive SVG Diagram in WebView
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                        setBackgroundColor(0xFF000000.toInt())
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        webViewClient = object : WebViewClient() {}
                    }
                },
                update = { webView ->
                    if (webView.tag != code) {
                        webView.tag = code
                        val escapedCode = code.replace("\\", "\\\\").replace("`", "\\`").replace("$", "\\$")
                        val html = """
                            <!DOCTYPE html>
                            <html>
                            <head>
                              <meta name="viewport" content="width=device-width, initial-scale=1.0, user-scalable=yes">
                              <script src="https://cdn.jsdelivr.net/npm/mermaid@10/dist/mermaid.min.js"></script>
                              <style>
                                * { box-sizing: border-box; }
                                body {
                                  background-color: #000000;
                                  margin: 0;
                                  padding: 12px;
                                  display: flex;
                                  justify-content: center;
                                  align-items: center;
                                  color: #FFFFFF;
                                  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                                }
                                .mermaid {
                                  width: 100%;
                                  text-align: center;
                                }
                                .mermaid svg {
                                  max-width: 100% !important;
                                  height: auto !important;
                                }
                              </style>
                            </head>
                            <body>
                              <pre class="mermaid">
                                $escapedCode
                              </pre>
                              <script>
                                mermaid.initialize({
                                  startOnLoad: true,
                                  theme: 'dark',
                                  themeVariables: {
                                    darkMode: true,
                                    background: '#000000',
                                    primaryColor: '#1E293B',
                                    primaryTextColor: '#FFFFFF',
                                    primaryBorderColor: '#3B82F6',
                                    lineColor: '#06B6D4',
                                    secondaryColor: '#121212',
                                    tertiaryColor: '#181818'
                                  }
                                });
                              </script>
                            </body>
                            </html>
                        """.trimIndent()
                        webView.loadDataWithBaseURL("https://localhost", html, "text/html", "UTF-8", null)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 400.dp)
            )
        } else {
            // Raw Code View
            val scrollState = rememberScrollState()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState)
                    .padding(12.dp)
            ) {
                Text(
                    text = code,
                    color = Color(0xFFE2E8F0),
                    fontSize = 12.5.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 18.sp
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MathBlockView(
    latex: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF080808))
            .border(1.dp, BorderDark, RoundedCornerShape(8.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF111111))
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Functions,
                    contentDescription = null,
                    tint = GeminiCyan,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "FORMULA",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace
                )
            }
            IconButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("latex", latex))
                    Toast.makeText(context, "Copied LaTeX", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.size(26.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = "Copy LaTeX",
                    tint = TextSecondary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }

        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    setBackgroundColor(0xFF080808.toInt())
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    webViewClient = object : WebViewClient() {}
                }
            },
            update = { webView ->
                if (webView.tag != latex) {
                    webView.tag = latex
                    val escapedLatex = latex.replace("\\", "\\\\").replace("`", "\\`").replace("$", "\\$")
                    val html = """
                        <!DOCTYPE html>
                        <html>
                        <head>
                          <meta name="viewport" content="width=device-width, initial-scale=1.0, user-scalable=yes">
                          <link rel="stylesheet" href="https://cdn.jsdelivr.net/npm/katex@0.16.8/dist/katex.min.css">
                          <script src="https://cdn.jsdelivr.net/npm/katex@0.16.8/dist/katex.min.js"></script>
                          <style>
                            * { box-sizing: border-box; }
                            body {
                              background-color: #080808;
                              margin: 0;
                              padding: 12px;
                              display: flex;
                              justify-content: center;
                              align-items: center;
                              color: #FFFFFF;
                              overflow-x: auto;
                            }
                            .katex { color: #FFFFFF !important; font-size: 1.15em !important; }
                            .katex-display { margin: 0 !important; }
                          </style>
                        </head>
                        <body>
                          <div id="math"></div>
                          <script>
                            try {
                              katex.render(`$escapedLatex`, document.getElementById('math'), {
                                displayMode: true,
                                throwOnError: false
                              });
                            } catch (e) {
                              document.getElementById('math').innerText = `$escapedLatex`;
                            }
                          </script>
                        </body>
                        </html>
                    """.trimIndent()
                    webView.loadDataWithBaseURL("https://localhost", html, "text/html", "UTF-8", null)
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp, max = 220.dp)
        )
    }
}

@Composable
fun TableView(
    tableData: TableData,
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()
    val colCount = tableData.headers.size

    val columnWidths = remember(tableData) {
        (0 until colCount).map { colIdx ->
            val headerLen = tableData.headers.getOrNull(colIdx)?.length ?: 0
            val maxRowLen = tableData.rows.maxOfOrNull { it.getOrElse(colIdx) { "" }.length } ?: 0
            val maxLen = maxOf(headerLen, maxRowLen)
            (maxLen * 9 + 48).coerceIn(100, 260).dp
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF080808))
            .border(1.dp, BorderDark, RoundedCornerShape(8.dp))
            .horizontalScroll(scrollState)
    ) {
        // Table Headers
        Row(
            modifier = Modifier
                .background(Color(0xFF141414))
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tableData.headers.forEachIndexed { colIdx, header ->
                if (colIdx > 0) {
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(BorderDark)
                    )
                }
                val align = tableData.alignments.getOrElse(colIdx) { TextAlign.Start }
                val colWidth = columnWidths.getOrElse(colIdx) { 120.dp }
                Box(
                    modifier = Modifier
                        .width(colWidth)
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = parseMarkdownInline(header),
                        color = GeminiCyan,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = align,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        HorizontalDivider(color = BorderDark, thickness = 1.dp)

        // Table Data Rows
        tableData.rows.forEachIndexed { rowIdx, rowCells ->
            val rowBg = if (rowIdx % 2 == 0) Color(0xFF080808) else Color(0xFF0F0F0F)
            Row(
                modifier = Modifier
                    .background(rowBg)
                    .height(IntrinsicSize.Min),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tableData.headers.indices.forEach { colIdx ->
                    if (colIdx > 0) {
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(BorderDark.copy(alpha = 0.5f))
                        )
                    }
                    val cellText = rowCells.getOrElse(colIdx) { "" }
                    val align = tableData.alignments.getOrElse(colIdx) { TextAlign.Start }
                    val colWidth = columnWidths.getOrElse(colIdx) { 120.dp }
                    Box(
                        modifier = Modifier
                            .width(colWidth)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = parseMarkdownInline(cellText),
                            color = TextSecondary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            textAlign = align,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
            if (rowIdx < tableData.rows.size - 1) {
                HorizontalDivider(color = BorderDark.copy(alpha = 0.4f), thickness = 0.5.dp)
            }
        }
    }
}

@Composable
fun AlertCardView(
    alert: MarkdownBlock.Alert,
    modifier: Modifier = Modifier
) {
    val (color, icon, title) = when (alert.type) {
        AlertType.NOTE -> Triple(GeminiBlue, Icons.Default.Info, "Note")
        AlertType.TIP -> Triple(Color(0xFF10B981), Icons.Default.Lightbulb, "Tip")
        AlertType.IMPORTANT -> Triple(GeminiPurple, Icons.Default.PriorityHigh, "Important")
        AlertType.WARNING -> Triple(GeminiAmber, Icons.Default.Warning, "Warning")
        AlertType.CAUTION -> Triple(Color(0xFFEF4444), Icons.Default.Report, "Caution")
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF0A0A0A))
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
            .padding(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(bottom = 6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = color,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = title.uppercase(),
                color = color,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp
            )
        }
        Text(
            text = parseMarkdownInline(alert.text),
            color = TextSecondary,
            fontSize = 13.5.sp,
            lineHeight = 19.sp
        )
    }
}

@Composable
fun BlockQuoteView(
    quote: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .padding(vertical = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(2.dp))
                .background(GeminiBlue.copy(alpha = 0.7f))
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = parseMarkdownInline(quote),
            color = TextSecondary,
            fontSize = 13.5.sp,
            fontStyle = FontStyle.Italic,
            lineHeight = 20.sp,
            modifier = Modifier.weight(1f)
        )
    }
}

fun parseMarkdownBlocks(text: String): List<MarkdownBlock> {
    val lines = text.lines()
    val blocks = mutableListOf<MarkdownBlock>()
    var i = 0

    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        // 0. Image blocks (markdown syntax, base64 data:image, standalone path/url)
        val imgMatch = Regex("""^!\[(.*?)\]\((.*?)\)$""").find(trimmed)
        if (imgMatch != null) {
            blocks.add(MarkdownBlock.Image(source = imgMatch.groupValues[2], alt = imgMatch.groupValues[1]))
            i++
            continue
        }

        if (trimmed.startsWith("data:image/") && trimmed.contains(";base64,")) {
            blocks.add(MarkdownBlock.Image(source = trimmed, alt = "image"))
            i++
            continue
        }

        if (ImageShareSaveHelper.isStandaloneImagePath(trimmed)) {
            val clean = trimmed.trim('`', '"', '\'', '<', '>', '(', ')')
            val alt = clean.substringAfterLast('/').substringBefore('?')
            blocks.add(MarkdownBlock.Image(source = clean, alt = alt))
            i++
            continue
        }

        // 1. Code blocks fenced with ``` (or ````)
        val fenceMatch = Regex("^(`{3,})\\s*([a-zA-Z0-9_-]*)").find(trimmed)
        if (fenceMatch != null) {
            val fence = fenceMatch.groupValues[1]
            val language = fenceMatch.groupValues[2].lowercase()
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith(fence)) {
                codeLines.add(lines[i])
                i++
            }
            if (i < lines.size && lines[i].trim().startsWith(fence)) {
                i++
            }
            val fullCode = codeLines.joinToString("\n")
            if (language == "mermaid") {
                blocks.add(MarkdownBlock.MermaidDiagram(fullCode))
            } else if (language == "latex" || language == "math") {
                blocks.add(MarkdownBlock.MathBlock(fullCode))
            } else {
                blocks.add(MarkdownBlock.CodeBlock(code = fullCode, language = language))
            }
            continue
        }

        // 2. Block Math ($$...$$)
        if (trimmed.startsWith("$$")) {
            val firstLineContent = trimmed.removePrefix("$$").trim()
            if (firstLineContent.endsWith("$$") && firstLineContent.length > 2) {
                blocks.add(MarkdownBlock.MathBlock(firstLineContent.removeSuffix("$$").trim()))
                i++
                continue
            }
            val mathLines = mutableListOf<String>()
            if (firstLineContent.isNotEmpty()) mathLines.add(firstLineContent)
            i++
            while (i < lines.size && !lines[i].trim().endsWith("$$")) {
                mathLines.add(lines[i])
                i++
            }
            if (i < lines.size && lines[i].trim().endsWith("$$")) {
                val lastContent = lines[i].trim().removeSuffix("$$").trim()
                if (lastContent.isNotEmpty()) mathLines.add(lastContent)
                i++
            }
            blocks.add(MarkdownBlock.MathBlock(mathLines.joinToString("\n")))
            continue
        }

        // 3. Tables (starts with line containing | followed by delimiter line)
        if (trimmed.contains("|") && i + 1 < lines.size && isTableDelimiter(lines[i + 1])) {
            val headers = splitTableRow(lines[i])
            val delimParts = splitTableRow(lines[i + 1])
            val alignments = delimParts.map { part ->
                val left = part.startsWith(":")
                val right = part.endsWith(":")
                when {
                    left && right -> TextAlign.Center
                    right -> TextAlign.End
                    else -> TextAlign.Start
                }
            }
            i += 2
            val dataRows = mutableListOf<List<String>>()
            while (i < lines.size && lines[i].trim().contains("|") && lines[i].trim().isNotEmpty()) {
                val rowCells = splitTableRow(lines[i])
                dataRows.add(rowCells)
                i++
            }
            blocks.add(MarkdownBlock.Table(TableData(headers, alignments, dataRows)))
            continue
        }

        // 4. Headings
        if (trimmed.startsWith("#")) {
            val headingMatch = Regex("^(#{1,6})\\s+(.*)$").find(trimmed)
            if (headingMatch != null) {
                val level = headingMatch.groupValues[1].length
                val title = headingMatch.groupValues[2]
                blocks.add(MarkdownBlock.Heading(text = title, level = level))
                i++
                continue
            }
        }

        // 5. Horizontal Rule
        if (trimmed.matches(Regex("^([-*_]\\s*){3,}$"))) {
            blocks.add(MarkdownBlock.Divider)
            i++
            continue
        }

        // 6. Blockquote & GitHub Alerts
        if (trimmed.startsWith(">")) {
            val quoteLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                val raw = lines[i].trim().removePrefix(">")
                quoteLines.add(if (raw.startsWith(" ")) raw.substring(1) else raw)
                i++
            }

            val firstQuote = quoteLines.firstOrNull() ?: ""
            val alertMatch = Regex("^\\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\\]", RegexOption.IGNORE_CASE).find(firstQuote)
            if (alertMatch != null) {
                val typeStr = alertMatch.groupValues[1].uppercase()
                val alertType = AlertType.valueOf(typeStr)
                val remainingFirst = firstQuote.substring(alertMatch.range.last + 1).trim()
                val bodyLines = mutableListOf<String>()
                if (remainingFirst.isNotEmpty()) bodyLines.add(remainingFirst)
                bodyLines.addAll(quoteLines.drop(1))
                blocks.add(MarkdownBlock.Alert(type = alertType, text = bodyLines.joinToString("\n")))
            } else {
                blocks.add(MarkdownBlock.BlockQuote(text = quoteLines.joinToString("\n")))
            }
            continue
        }

        // 7. Bullet list item & Task lists
        val bulletMatch = Regex("^(\\s*)[-*+]\\s+(.*)$").find(line)
        if (bulletMatch != null) {
            val indent = bulletMatch.groupValues[1].length / 2
            val rawItem = bulletMatch.groupValues[2].trim()
            val taskMatch = Regex("^\\[([ xX])\\]\\s*(.*)$").find(rawItem)

            if (taskMatch != null) {
                val isChecked = taskMatch.groupValues[1].equals("x", ignoreCase = true)
                val taskText = taskMatch.groupValues[2]
                blocks.add(
                    MarkdownBlock.BulletItem(
                        text = taskText,
                        indentLevel = indent,
                        isTask = true,
                        isChecked = isChecked
                    )
                )
            } else {
                blocks.add(
                    MarkdownBlock.BulletItem(
                        text = rawItem,
                        indentLevel = indent,
                        isTask = false,
                        isChecked = false
                    )
                )
            }
            i++
            continue
        }

        // 8. Numbered list item
        val numMatch = Regex("^(\\s*)(\\d+)\\.\\s+(.*)$").find(line)
        if (numMatch != null) {
            val indent = numMatch.groupValues[1].length / 2
            val num = numMatch.groupValues[2]
            val itemText = numMatch.groupValues[3]
            blocks.add(MarkdownBlock.NumberedItem(number = num, text = itemText, indentLevel = indent))
            i++
            continue
        }

        // 9. Empty line
        if (trimmed.isEmpty()) {
            i++
            continue
        }

        // 10. Accumulate contiguous paragraph lines
        val paragraphLines = mutableListOf(line)
        i++
        while (i < lines.size) {
            val next = lines[i]
            val nextTrimmed = next.trim()
            if (nextTrimmed.isEmpty() ||
                nextTrimmed.startsWith("```") ||
                nextTrimmed.startsWith("$$") ||
                (nextTrimmed.contains("|") && i + 1 < lines.size && isTableDelimiter(lines[i + 1])) ||
                nextTrimmed.startsWith("#") ||
                nextTrimmed.startsWith(">") ||
                Regex("^(\\s*)[-*+]\\s+").containsMatchIn(next) ||
                Regex("^(\\s*)\\d+\\.\\s+").containsMatchIn(next) ||
                nextTrimmed.matches(Regex("^([-*_]\\s*){3,}$")) ||
                Regex("""^!\[(.*?)\]\((.*?)\)$""").matches(nextTrimmed) ||
                (nextTrimmed.startsWith("data:image/") && nextTrimmed.contains(";base64,")) ||
                ImageShareSaveHelper.isStandaloneImagePath(nextTrimmed)
            ) {
                break
            }
            paragraphLines.add(next)
            i++
        }
        val rawParagraph = paragraphLines.joinToString("\n")
        blocks.addAll(splitParagraphForImages(rawParagraph))
    }

    return blocks
}

fun splitParagraphForImages(rawText: String): List<MarkdownBlock> {
    val imageRegex = Regex("""!\[(.*?)\]\((.*?)\)""")
    val result = mutableListOf<MarkdownBlock>()
    var lastIndex = 0

    for (match in imageRegex.findAll(rawText)) {
        val range = match.range
        val textBefore = rawText.substring(lastIndex, range.first).trim()
        if (textBefore.isNotEmpty()) {
            result.add(MarkdownBlock.Paragraph(textBefore))
        }
        val alt = match.groupValues[1]
        val src = match.groupValues[2]
        result.add(MarkdownBlock.Image(source = src, alt = alt))
        lastIndex = range.last + 1
    }

    if (lastIndex < rawText.length) {
        val textAfter = rawText.substring(lastIndex).trim()
        if (textAfter.isNotEmpty()) {
            result.add(MarkdownBlock.Paragraph(textAfter))
        }
    }

    return if (result.isEmpty()) listOf(MarkdownBlock.Paragraph(rawText)) else result
}

fun isTableDelimiter(line: String): Boolean {
    val t = line.trim()
    if (!t.contains("-")) return false
    val parts = t.split("|").map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.isEmpty()) return false
    return parts.all { it.matches(Regex("^:?-+:?$")) }
}

fun splitTableRow(line: String): List<String> {
    val trimmed = line.trim()
    val stripped = trimmed.removePrefix("|").removeSuffix("|")
    val cells = mutableListOf<String>()
    val current = StringBuilder()
    var inCode = false
    var i = 0
    while (i < stripped.length) {
        val c = stripped[i]
        if (c == '\\' && i + 1 < stripped.length && stripped[i + 1] == '|') {
            current.append('|')
            i += 2
            continue
        }
        if (c == '`') {
            inCode = !inCode
            current.append(c)
            i++
            continue
        }
        if (c == '|' && !inCode) {
            cells.add(current.toString().trim())
            current.clear()
            i++
            continue
        }
        current.append(c)
        i++
    }
    cells.add(current.toString().trim())
    return cells
}

fun formatMathToUnicode(latex: String): String {
    var s = latex
    // Escaped specials
    s = s.replace("\\%", "%")
         .replace("\\{", "{")
         .replace("\\}", "}")
         .replace("\\$", "$")

    // Common Greek letters
    s = s.replace(Regex("\\\\alpha(?=[_^{ ]|\\b)"), "α")
         .replace(Regex("\\\\beta(?=[_^{ ]|\\b)"), "β")
         .replace(Regex("\\\\gamma(?=[_^{ ]|\\b)"), "γ")
         .replace(Regex("\\\\delta(?=[_^{ ]|\\b)"), "δ")
         .replace(Regex("\\\\epsilon(?=[_^{ ]|\\b)"), "ε")
         .replace(Regex("\\\\zeta(?=[_^{ ]|\\b)"), "ζ")
         .replace(Regex("\\\\eta(?=[_^{ ]|\\b)"), "η")
         .replace(Regex("\\\\theta(?=[_^{ ]|\\b)"), "θ")
         .replace(Regex("\\\\lambda(?=[_^{ ]|\\b)"), "λ")
         .replace(Regex("\\\\mu(?=[_^{ ]|\\b)"), "μ")
         .replace(Regex("\\\\pi(?=[_^{ ]|\\b)"), "π")
         .replace(Regex("\\\\sigma(?=[_^{ ]|\\b)"), "σ")
         .replace(Regex("\\\\omega(?=[_^{ ]|\\b)"), "ω")
         .replace(Regex("\\\\Delta(?=[_^{ ]|\\b)"), "Δ")
         .replace(Regex("\\\\Sigma(?=[_^{ ]|\\b)"), "Σ")
         .replace(Regex("\\\\Omega(?=[_^{ ]|\\b)"), "Ω")

    // Calculus & Big Operators
    s = s.replace(Regex("\\\\int(?=[_^{ ]|\\b)"), "∫")
         .replace(Regex("\\\\sum(?=[_^{ ]|\\b)"), "∑")
         .replace(Regex("\\\\prod(?=[_^{ ]|\\b)"), "∏")
         .replace(Regex("\\\\partial(?=[_^{ ]|\\b)"), "∂")
         .replace(Regex("\\\\infty(?=[_^{ ]|\\b)"), "∞")
         .replace(Regex("\\\\sqrt\\{([^}]*)\\}"), "√($1)")
         .replace(Regex("\\\\sqrt(?=[_^{ ]|\\b)"), "√")

    // Relations & operators
    s = s.replace(Regex("\\\\(ge|geq)(?=[_^{ ]|\\b)"), "≥")
         .replace(Regex("\\\\(le|leq)(?=[_^{ ]|\\b)"), "≤")
         .replace(Regex("\\\\(ne|neq)(?=[_^{ ]|\\b)"), "≠")
         .replace(Regex("\\\\approx(?=[_^{ ]|\\b)"), "≈")
         .replace(Regex("\\\\equiv(?=[_^{ ]|\\b)"), "≡")
         .replace(Regex("\\\\pm(?=[_^{ ]|\\b)"), "±")
         .replace(Regex("\\\\times(?=[_^{ ]|\\b)"), "×")
         .replace(Regex("\\\\cdot(?=[_^{ ]|\\b)"), "·")
         .replace(Regex("\\\\div(?=[_^{ ]|\\b)"), "÷")
         .replace(Regex("\\\\to(?=[_^{ ]|\\b)|\\\\rightarrow(?=[_^{ ]|\\b)"), "→")
         .replace(Regex("\\\\leftarrow(?=[_^{ ]|\\b)"), "←")
         .replace(Regex("\\\\in(?=[_^{ ]|\\b)"), "∈")
         .replace(Regex("\\\\notin(?=[_^{ ]|\\b)"), "∉")
         .replace(Regex("\\\\subset(?=[_^{ ]|\\b)"), "⊂")
         .replace(Regex("\\\\sim(?=[_^{ ]|\\b)"), "~")

    // Formatting & LaTeX spaces
    s = s.replace(Regex("\\\\text\\{([^}]*)\\}"), "$1")
         .replace(Regex("\\\\mathbf\\{([^}]*)\\}"), "$1")
         .replace(Regex("\\\\mathit\\{([^}]*)\\}"), "$1")
         .replace(Regex("\\\\mathcal\\{([^}]*)\\}"), "$1")
         .replace(Regex("\\\\left|\\\\right"), "")
         .replace(Regex("\\\\([,!; ])"), " ")

    // Superscripts
    s = s.replace("^0", "⁰").replace("^1", "¹").replace("^2", "²").replace("^3", "³")
         .replace("^{0}", "⁰").replace("^{1}", "¹").replace("^{2}", "²").replace("^{3}", "³")
    return s.trim()
}

fun parseMarkdownInline(
    text: String,
    primaryColor: Color = TextPrimary,
    codeColor: Color = GeminiCyan,
    linkColor: Color = GeminiBlue,
    accentColor: Color = codeColor
): AnnotatedString {
    val effectiveCodeColor = if (accentColor != codeColor) accentColor else codeColor
    return buildAnnotatedString {
        var i = 0
        val len = text.length

        while (i < len) {
            // Check inline math: $formula$
            if (text[i] == '$' && (i == 0 || text[i - 1] != '\\')) {
                val endIdx = text.indexOf('$', i + 1)
                if (endIdx != -1 && endIdx > i + 1) {
                    val rawMath = text.substring(i + 1, endIdx)
                    val formattedMath = formatMathToUnicode(rawMath)
                    pushStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            fontStyle = FontStyle.Italic,
                            color = GeminiCyan,
                            background = Color(0xFF161616),
                            fontSize = 13.5.sp
                        )
                    )
                    append(" $formattedMath ")
                    pop()
                    i = endIdx + 1
                    continue
                }
            }

            // Check inline code: `code`
            if (text[i] == '`') {
                val endIdx = text.indexOf('`', i + 1)
                if (endIdx != -1) {
                    val codeContent = text.substring(i + 1, endIdx)
                    pushStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = Color(0xFF161616),
                            color = effectiveCodeColor,
                            fontSize = 12.5.sp
                        )
                    )
                    append(" $codeContent ")
                    pop()
                    i = endIdx + 1
                    continue
                }
            }

            // Check bold: **text** or __text__
            if (i + 1 < len && ((text[i] == '*' && text[i + 1] == '*') || (text[i] == '_' && text[i + 1] == '_'))) {
                val marker = text.substring(i, i + 2)
                val endIdx = text.indexOf(marker, i + 2)
                if (endIdx != -1) {
                    val boldContent = text.substring(i + 2, endIdx)
                    pushStyle(
                        SpanStyle(
                            fontWeight = FontWeight.Bold,
                            color = primaryColor
                        )
                    )
                    append(boldContent)
                    pop()
                    i = endIdx + 2
                    continue
                }
            }

            // Check italic: *text* or _text_
            if (text[i] == '*' || text[i] == '_') {
                val marker = text[i]
                val endIdx = text.indexOf(marker, i + 1)
                if (endIdx != -1 && endIdx > i + 1) {
                    val italicContent = text.substring(i + 1, endIdx)
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    append(italicContent)
                    pop()
                    i = endIdx + 1
                    continue
                }
            }

            // Check strikethrough: ~~text~~
            if (i + 1 < len && text[i] == '~' && text[i + 1] == '~') {
                val endIdx = text.indexOf("~~", i + 2)
                if (endIdx != -1) {
                    val strikeContent = text.substring(i + 2, endIdx)
                    pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                    append(strikeContent)
                    pop()
                    i = endIdx + 2
                    continue
                }
            }

            // Check markdown link: [label](url)
            if (text[i] == '[') {
                val closeBracket = text.indexOf(']', i + 1)
                if (closeBracket != -1 && closeBracket + 1 < len && text[closeBracket + 1] == '(') {
                    val closeParen = text.indexOf(')', closeBracket + 2)
                    if (closeParen != -1) {
                        val label = text.substring(i + 1, closeBracket)
                        pushStyle(
                            SpanStyle(
                                color = linkColor,
                                textDecoration = TextDecoration.Underline
                            )
                        )
                        append(label)
                        pop()
                        i = closeParen + 1
                        continue
                    }
                }
            }

            append(text[i])
            i++
        }
    }
}
