package dev.dsh.pocket

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A deliberately small Markdown renderer for chat messages.
 *
 * It covers headings, paragraphs, fenced and inline code, emphasis, quotes,
 * lists, rules and pipe tables (including left/centre/right alignment). Unknown
 * syntax is shown literally, which is safer than dropping text. Keeping this in
 * Compose avoids a heavyweight WebView or parser dependency in an offline APK.
 */
internal sealed interface MarkdownBlock {
    data class Paragraph(val text: String) : MarkdownBlock
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Code(val language: String, val text: String) : MarkdownBlock
    data class Bullet(val items: List<String>) : MarkdownBlock
    data class Ordered(val start: Int, val items: List<String>) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class Table(val headers: List<String>, val alignments: List<MarkdownAlign>,
                     val rows: List<List<String>>) : MarkdownBlock
    object Rule : MarkdownBlock
}

internal enum class MarkdownAlign { LEFT, CENTER, RIGHT }

private val heading = Regex("^(#{1,6})\\s+(.*)$")
private val bullet = Regex("^\\s*[-*+]\\s+(.*)$")
private val ordered = Regex("^\\s*(\\d+)[.)]\\s+(.*)$")
private val rule = Regex("^\\s*([-*_])(?:\\s*\\1){2,}\\s*$")
private val tableDivider = Regex("^:?-{3,}:?$")

/** Split a pipe-table row, allowing an omitted leading/trailing pipe. */
private fun tableCells(line: String): List<String>? {
    val value = line.trim()
    if (!value.contains('|')) return null
    val body = value.removePrefix("|").removeSuffix("|")
    val cells = body.split('|').map { it.trim() }
    return cells.takeIf { it.isNotEmpty() }
}

private fun tableAlignments(cells: List<String>): List<MarkdownAlign>? {
    if (cells.isEmpty() || cells.any { !tableDivider.matches(it) }) return null
    return cells.map {
        when {
            it.startsWith(":") && it.endsWith(":") -> MarkdownAlign.CENTER
            it.endsWith(":") -> MarkdownAlign.RIGHT
            else -> MarkdownAlign.LEFT
        }
    }
}

internal fun parseMarkdown(text: String): List<MarkdownBlock> {
    val blocks = ArrayList<MarkdownBlock>()
    val paragraph = StringBuilder()
    val quote = StringBuilder()
    val bullets = ArrayList<String>()
    val numbered = ArrayList<String>()
    var orderedStart = 1
    var fence: String? = null
    var code = StringBuilder()
    var language = ""

    fun flushParagraph() {
        if (paragraph.isNotEmpty()) {
            blocks.add(MarkdownBlock.Paragraph(paragraph.toString().trim()))
            paragraph.clear()
        }
    }
    fun flushQuote() {
        if (quote.isNotEmpty()) {
            blocks.add(MarkdownBlock.Quote(quote.toString().trim()))
            quote.clear()
        }
    }
    fun flushBullets() {
        if (bullets.isNotEmpty()) {
            blocks.add(MarkdownBlock.Bullet(bullets.toList()))
            bullets.clear()
        }
    }
    fun flushOrdered() {
        if (numbered.isNotEmpty()) {
            blocks.add(MarkdownBlock.Ordered(orderedStart, numbered.toList()))
            numbered.clear()
        }
    }
    fun flushLists() { flushBullets(); flushOrdered() }
    fun flushText() { flushParagraph(); flushQuote(); flushLists() }

    val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    var index = 0
    while (index < lines.size) {
        val raw = lines[index]
        if (fence != null) {
            if (raw.trimStart().startsWith(fence!!)) {
                blocks.add(MarkdownBlock.Code(language, code.toString().trimEnd('\n')))
                fence = null; code = StringBuilder(); language = ""
            } else code.append(raw).append('\n')
            index++
            continue
        }
        val line = raw.trimEnd()
        if (line.trimStart().startsWith("```") || line.trimStart().startsWith("~~~")) {
            flushText()
            val marker = line.trimStart().take(3)
            fence = marker
            language = line.trimStart().removePrefix(marker).trim().take(30)
            code = StringBuilder()
            index++
            continue
        }
        if (line.isBlank()) { flushText(); index++; continue }
        val headingMatch = heading.matchEntire(line)
        if (headingMatch != null) {
            flushText()
            blocks.add(MarkdownBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2]))
            index++
            continue
        }
        if (rule.matches(line)) { flushText(); blocks.add(MarkdownBlock.Rule); index++; continue }
        if (line.trimStart().startsWith(">")) {
            flushParagraph(); flushLists()
            quote.append(line.trimStart().removePrefix(">").trimStart()).append('\n')
            index++
            continue
        }

        // A table needs a header row followed immediately by a divider row. This
        // lookahead is why the parser walks lines by index instead of a bare loop.
        val headerCells = tableCells(line)
        val dividerCells = if (index + 1 < lines.size) tableCells(lines[index + 1].trimEnd()) else null
        val alignments = dividerCells?.let(::tableAlignments)
        if (headerCells != null && alignments != null && headerCells.size == alignments.size) {
            flushText()
            val rows = ArrayList<List<String>>()
            index += 2
            while (index < lines.size) {
                val candidate = lines[index].trimEnd()
                if (candidate.isBlank()) break
                val cells = tableCells(candidate) ?: break
                if (tableAlignments(cells) != null) break
                rows.add((0 until headerCells.size).map { cells.getOrElse(it) { "" } })
                index++
            }
            blocks.add(MarkdownBlock.Table(headerCells, alignments, rows))
            continue
        }

        val bulletMatch = bullet.matchEntire(line)
        if (bulletMatch != null) {
            flushParagraph(); flushQuote(); flushOrdered()
            bullets.add(bulletMatch.groupValues[1])
            index++
            continue
        }
        val orderedMatch = ordered.matchEntire(line)
        if (orderedMatch != null) {
            flushParagraph(); flushQuote(); flushBullets()
            if (numbered.isEmpty()) orderedStart = orderedMatch.groupValues[1].toIntOrNull() ?: 1
            numbered.add(orderedMatch.groupValues[2])
            index++
            continue
        }
        flushQuote(); flushLists()
        if (paragraph.isNotEmpty()) paragraph.append('\n')
        paragraph.append(line.trim())
        index++
    }
    if (fence != null) blocks.add(MarkdownBlock.Code(language, code.toString().trimEnd('\n')))
    flushText()
    return blocks
}

@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    val blocks = parseMarkdown(text)
    val colors = LocalPocketColors.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Paragraph -> InlineMarkdown(block.text, style, color, colors)
                is MarkdownBlock.Heading -> Text(
                    inlineMarkdown(block.text, style.copy(
                        fontSize = when (block.level) { 1 -> 24.sp; 2 -> 21.sp; 3 -> 18.sp; else -> 16.sp },
                        fontWeight = FontWeight.SemiBold)),
                    color = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurface else color)
                is MarkdownBlock.Code -> CodeBlock(block.language, block.text)
                is MarkdownBlock.Quote -> Row(Modifier.fillMaxWidth()) {
                    Box(Modifier
                        .padding(end = 10.dp)
                        .width(3.dp)
                        .height(if (block.text.contains('\n')) 48.dp else 22.dp)
                        .background(colors.quoteBar, RoundedCornerShape(2.dp)))
                    Column(Modifier.weight(1f)) {
                        InlineMarkdown(block.text, style.copy(fontStyle = FontStyle.Italic),
                            colors.textSecondary, colors)
                    }
                }
                is MarkdownBlock.Bullet -> ListBlock(block.items, false, 0, style, color, colors)
                is MarkdownBlock.Ordered -> ListBlock(block.items, true, block.start, style, color, colors)
                is MarkdownBlock.Table -> MarkdownTable(block, style, color, colors)
                MarkdownBlock.Rule -> HorizontalDivider(color = colors.divider)
            }
        }
    }
}

@Composable
private fun InlineMarkdown(text: String, style: TextStyle, color: Color,
                           colors: PocketColors, modifier: Modifier = Modifier) {
    val annotated = inlineMarkdown(text, style, colors)
    SelectionContainer(modifier) {
        Text(annotated, style = style,
            color = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurface else color)
    }
}

@Composable
private fun ListBlock(items: List<String>, ordered: Boolean, start: Int, style: TextStyle,
                      color: Color, colors: PocketColors) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEachIndexed { index, item ->
            Row(Modifier.fillMaxWidth()) {
                Text(if (ordered) (start + index).toString() + "." else "•",
                    style = style, color = colors.textSecondary, modifier = Modifier.padding(end = 8.dp))
                Box(Modifier.weight(1f)) {
                    InlineMarkdown(item, style, color, colors)
                }
            }
        }
    }
}

@Composable
private fun MarkdownTable(table: MarkdownBlock.Table, style: TextStyle, color: Color, colors: PocketColors) {
    // Cell-level scrolling keeps a wide table readable without making the whole
    // transcript horizontally scrollable.
    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        Column(Modifier.widthIn(min = 280.dp)) {
            TableRow(table.headers, table.alignments, style, color, colors, header = true)
            table.rows.forEach { row ->
                TableRow(row, table.alignments, style, color, colors, header = false)
            }
        }
    }
}

@Composable
private fun TableRow(cells: List<String>, alignments: List<MarkdownAlign>, style: TextStyle,
                     color: Color, colors: PocketColors, header: Boolean) {
    Row(Modifier.fillMaxWidth()) {
        cells.forEachIndexed { index, cell ->
            val alignment = when (alignments.getOrElse(index) { MarkdownAlign.LEFT }) {
                MarkdownAlign.LEFT -> TextAlign.Start
                MarkdownAlign.CENTER -> TextAlign.Center
                MarkdownAlign.RIGHT -> TextAlign.End
            }
            Surface(color = if (header) colors.tableHeader else colors.tableCell,
                border = BorderStroke(0.5.dp, colors.tableBorder),
                modifier = Modifier.widthIn(min = 110.dp, max = 260.dp)) {
                InlineMarkdown(
                    if (header) "**" + cell + "**" else cell,
                    style.copy(textAlign = alignment),
                    color,
                    colors,
                    Modifier.fillMaxWidth().padding(8.dp),
                )
            }
        }
    }
}

@Composable
private fun CodeBlock(language: String, text: String) {
    val colors = LocalPocketColors.current
    Column(Modifier.fillMaxWidth().background(colors.codeBackground, RoundedCornerShape(10.dp)).padding(10.dp)) {
        if (language.isNotBlank()) Text(language, color = colors.codeMuted,
            style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(bottom = 6.dp))
        SelectionContainer {
            Text(text, color = colors.codeText, fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.horizontalScroll(rememberScrollState()))
        }
    }
}

internal fun inlineMarkdown(text: String, base: TextStyle,
                            colors: PocketColors = LightPocketColors): AnnotatedString = buildAnnotatedString {
    pushStyle(base.toSpanStyle())
    appendMarkdown(this, text, colors)
    pop()
}

/** Parses the inline subset recursively; unmatched delimiters remain literal text. */
private fun appendMarkdown(builder: AnnotatedString.Builder, text: String, colors: PocketColors) {
    var i = 0
    while (i < text.length) {
        if (text[i] == '\\' && i + 1 < text.length) {
            builder.append(text[i + 1]); i += 2; continue
        }
        if (text.startsWith("`", i)) {
            val end = text.indexOf('`', i + 1)
            if (end > i + 1) {
                builder.pushStyle(SpanStyle(background = colors.inlineCodeBg, fontFamily = FontFamily.Monospace))
                builder.append(text.substring(i + 1, end))
                builder.pop(); i = end + 1; continue
            }
        }
        if (text.startsWith("**", i) || text.startsWith("__", i)) {
            val marker = text.substring(i, i + 2)
            val end = text.indexOf(marker, i + 2)
            if (end > i + 2) {
                builder.pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                appendMarkdown(builder, text.substring(i + 2, end), colors)
                builder.pop(); i = end + 2; continue
            }
        }
        if (text.startsWith("~~", i)) {
            val end = text.indexOf("~~", i + 2)
            if (end > i + 2) {
                builder.pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                appendMarkdown(builder, text.substring(i + 2, end), colors)
                builder.pop(); i = end + 2; continue
            }
        }
        if (text[i] == '*' || text[i] == '_') {
            val marker = text[i]
            val end = text.indexOf(marker, i + 1)
            if (end > i + 1) {
                builder.pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                appendMarkdown(builder, text.substring(i + 1, end), colors)
                builder.pop(); i = end + 1; continue
            }
        }
        if (text[i] == '[') {
            val close = text.indexOf(']', i + 1)
            if (close > i + 1 && close + 1 < text.length && text[close + 1] == '(') {
                val end = text.indexOf(')', close + 2)
                if (end > close + 2) {
                    val url = text.substring(close + 2, end)
                    builder.pushStyle(SpanStyle(color = colors.primary, textDecoration = TextDecoration.Underline))
                    builder.addStringAnnotation("URL", url, builder.length, builder.length + (close - i - 1))
                    builder.append(text.substring(i + 1, close))
                    builder.pop(); i = end + 1; continue
                }
            }
        }
        builder.append(text[i]); i++
    }
}
