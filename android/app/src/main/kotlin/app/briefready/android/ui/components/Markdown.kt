package app.briefready.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/*
 * Just enough Markdown for the documents the server builds (brief, spec, proposal):
 * headings, bullet and numbered lists, quotes, rules, tables as plain rows, **bold** and *italic*.
 */

private sealed interface Block {
    data class Heading(val level: Int, val text: String) : Block
    data class Bullet(val text: String, val marker: String, val depth: Int) : Block
    data class Quote(val text: String) : Block
    data class Para(val text: String) : Block
    data object Rule : Block
}

private fun parse(markdown: String): List<Block> {
    val out = mutableListOf<Block>()
    val para = StringBuilder()
    fun flush() {
        if (para.isNotBlank()) out += Block.Para(para.toString().trim())
        para.clear()
    }
    for (raw in markdown.lines()) {
        val line = raw.trimEnd()
        val trimmed = line.trimStart()
        val depth = (line.length - trimmed.length) / 2
        when {
            trimmed.isEmpty() -> flush()
            trimmed.startsWith("#") -> {
                flush()
                val level = trimmed.takeWhile { it == '#' }.length
                out += Block.Heading(level, trimmed.drop(level).trim())
            }
            trimmed.matches(Regex("^(-{3,}|\\*{3,}|_{3,})$")) -> { flush(); out += Block.Rule }
            trimmed.matches(Regex("^\\|?\\s*:?-{2,}.*")) -> Unit // table divider row
            trimmed.startsWith("|") -> {
                flush()
                val cells = trimmed.trim('|').split("|").map { it.trim() }.filter { it.isNotEmpty() }
                out += Block.Bullet(cells.joinToString("  ·  "), "", depth)
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ") -> {
                flush(); out += Block.Bullet(trimmed.drop(2), "•", depth)
            }
            Regex("^\\d+[.)]\\s").containsMatchIn(trimmed) -> {
                flush()
                val marker = trimmed.substringBefore(' ')
                out += Block.Bullet(trimmed.substringAfter(' '), marker, depth)
            }
            trimmed.startsWith(">") -> { flush(); out += Block.Quote(trimmed.trimStart('>').trim()) }
            else -> { if (para.isNotEmpty()) para.append(' '); para.append(trimmed) }
        }
    }
    flush()
    return out
}

/** **bold**, *italic* and `code` inside a line. */
private fun inline(text: String): AnnotatedString = buildAnnotatedString {
    val pattern = Regex("\\*\\*(.+?)\\*\\*|\\*(.+?)\\*|_(.+?)_|`(.+?)`")
    var at = 0
    for (m in pattern.findAll(text)) {
        append(text.substring(at, m.range.first))
        val (bold, italic, underscore, code) = m.destructured
        when {
            bold.isNotEmpty() -> { pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold)); append(bold); pop() }
            italic.isNotEmpty() || underscore.isNotEmpty() -> { pushStyle(SpanStyle(fontStyle = FontStyle.Italic)); append(italic.ifEmpty { underscore }); pop() }
            else -> append(code)
        }
        at = m.range.last + 1
    }
    append(text.substring(at))
}

@Composable
fun MarkdownText(markdown: String, modifier: Modifier = Modifier) {
    val blocks = remember(markdown) { parse(markdown) }
    val type = MaterialTheme.typography
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { b ->
            when (b) {
                is Block.Heading -> Text(
                    inline(b.text),
                    style = when (b.level) { 1 -> type.headlineSmall; 2 -> type.titleLarge; else -> type.titleMedium },
                    modifier = Modifier.padding(top = if (b.level <= 2) 10.dp else 4.dp),
                )
                is Block.Para -> Text(inline(b.text), style = type.bodyMedium)
                is Block.Quote -> Text(inline(b.text), style = type.bodyMedium.copy(fontStyle = FontStyle.Italic), color = muted, modifier = Modifier.padding(start = 12.dp))
                is Block.Rule -> RowDivider()
                is Block.Bullet -> Row(Modifier.padding(start = (b.depth * 14).dp)) {
                    if (b.marker.isNotEmpty()) {
                        Text(b.marker, style = type.bodyMedium, color = muted, modifier = Modifier.width(22.dp))
                    }
                    Text(inline(b.text), style = type.bodyMedium)
                }
            }
        }
    }
}
