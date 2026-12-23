package com.xaytag.app.core

sealed interface Block {
    data class Heading(val level: Int, val text: String) : Block
    data class Paragraph(val text: String) : Block
    data class ListItem(val indent: Int, val marker: String, val text: String) : Block
    data class Quote(val text: String) : Block
    data class Code(val text: String) : Block
    data class Table(val rows: List<List<String>>) : Block
    data object Rule : Block
}

private val HEADING = Regex("^ {0,3}(#{1,6})\\s+(.*?)\\s*#*\\s*$")
private val LIST = Regex("^(\\s*)([-*+]|\\d{1,9}[.)])\\s+(.*)$")
private val RULE = Regex("^ {0,3}([-*_])(\\s*\\1){2,}\\s*$")
private val TASK = Regex("^\\[([ xX])]\\s+(.*)$")
private val TABLE_LINE = Regex("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$")

fun parseMarkdown(source: String): List<Block> {
    val out = mutableListOf<Block>()
    val lines = source.replace("\r\n", "\n").split("\n")
    val paragraph = mutableListOf<String>()
    fun flush() {
        if (paragraph.isNotEmpty()) out += Block.Paragraph(paragraph.joinToString("\n"))
        paragraph.clear()
    }
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        val fence = listOf("```", "~~~").firstOrNull { trimmed.startsWith(it) }
        if (fence != null) {
            flush()
            val code = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith(fence)) code += lines[i++]
            out += Block.Code(code.joinToString("\n"))
            i++
            continue
        }
        if ('|' in line && i + 1 < lines.size && '-' in lines[i + 1] && '|' in lines[i + 1] && TABLE_LINE.matches(lines[i + 1])) {
            flush()
            val rows = mutableListOf(cells(line))
            i += 2
            while (i < lines.size && '|' in lines[i]) rows += cells(lines[i++])
            out += Block.Table(rows)
            continue
        }
        val heading = HEADING.matchEntire(line)
        val item = LIST.matchEntire(line)
        when {
            trimmed.isEmpty() -> flush()
            heading != null -> {
                flush()
                out += Block.Heading(heading.groupValues[1].length, heading.groupValues[2])
            }
            RULE.matches(line) -> {
                flush()
                out += Block.Rule
            }
            item != null -> {
                flush()
                val (space, mark, text) = item.destructured
                val task = TASK.matchEntire(text)
                val marker = when {
                    task != null -> if (task.groupValues[1] == " ") "☐" else "☑"
                    mark[0].isDigit() -> mark
                    else -> "•"
                }
                out += Block.ListItem(space.replace("\t", "    ").length / 2, marker, task?.groupValues?.get(2) ?: text)
            }
            trimmed.startsWith(">") -> {
                flush()
                val quote = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) quote += lines[i++].trim().removePrefix(">").trim()
                out += Block.Quote(quote.joinToString("\n"))
                continue
            }
            else -> paragraph += trimmed
        }
        i++
    }
    flush()
    return out
}

private fun cells(line: String) = line.trim().removePrefix("|").removeSuffix("|").split("|").map { it.trim() }

data class Span(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val strike: Boolean = false,
    val link: String? = null,
)

private val INLINE = Regex(
    "`([^`]+)`" +
        "|!\\[([^]]*)]\\([^)]*\\)" +
        "|\\[([^]]+)]\\(([^)\\s]+)[^)]*\\)" +
        "|\\*\\*(.+?)\\*\\*" +
        "|(?<!\\w)__(.+?)__(?!\\w)" +
        "|~~(.+?)~~" +
        "|\\*([^*\\s](?:[^*]*[^*\\s])?)\\*" +
        "|(?<!\\w)_([^_\\s](?:[^_]*[^_\\s])?)_(?!\\w)" +
        "|(https?://[^\\s<>)]+)",
)

fun parseInline(text: String, style: Span = Span("")): List<Span> {
    val out = mutableListOf<Span>()
    var pos = 0
    for (m in INLINE.findAll(text)) {
        if (m.range.first > pos) out += style.copy(text = text.substring(pos, m.range.first))
        pos = m.range.last + 1
        val g = m.groups
        when {
            g[1] != null -> out += style.copy(text = g[1]!!.value, code = true)
            g[2] != null -> out += style.copy(text = "[Image: ${g[2]!!.value}]", italic = true)
            g[3] != null -> out += parseInline(g[3]!!.value, style.copy(link = g[4]!!.value))
            g[5] != null -> out += parseInline(g[5]!!.value, style.copy(bold = true))
            g[6] != null -> out += parseInline(g[6]!!.value, style.copy(bold = true))
            g[7] != null -> out += parseInline(g[7]!!.value, style.copy(strike = true))
            g[8] != null -> out += parseInline(g[8]!!.value, style.copy(italic = true))
            g[9] != null -> out += parseInline(g[9]!!.value, style.copy(italic = true))
            g[10] != null -> out += style.copy(text = g[10]!!.value, link = g[10]!!.value)
        }
    }
    if (pos < text.length) out += style.copy(text = text.substring(pos))
    return out
}
