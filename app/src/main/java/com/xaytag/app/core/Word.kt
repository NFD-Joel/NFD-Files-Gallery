package com.xaytag.app.core

import java.io.BufferedInputStream
import java.io.InputStream

class Picture(val mime: String, val bytes: ByteArray)

/** Eine gelesene Word-Datei. [width] und die Ränder sind Punkte auf dem Papier. [note] sagt, was fehlt. */
class WordFile(val body: String, val css: String, val width: Int, val height: Int, val margins: List<Int>, val pictures: Map<String, Picture>, val note: String?) {
    /**
     * Fertige Seite für die Anzeige. Beim Lesen passt sich der Text der Breite des Handys an,
     * sonst sieht es aus wie auf dem Papier. Kein Skript, und nachgeladen werden nur die Bilder aus der Datei.
     */
    fun page(reading: Boolean): String {
        val wide = Math.round(width * 96 / 72f); val (t, r, b, l) = margins
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; img-src $PICTURES; style-src 'unsafe-inline'\">" +
            "<meta name=\"viewport\" content=\"width=${if (reading) "device-width,initial-scale=1" else "$wide"}\"><style>$BASE$css" +
            (if (reading) "body{padding:14px 18px 40px}.pb{border-top:1px dashed #9a9ca2;margin:18px 0}table,col{width:auto!important}table.w{min-width:100%}td,th{min-width:2.6em}img{max-width:100%;height:auto}"
            else "body{width:${width}pt;padding:${t}pt ${r}pt ${b}pt ${l}pt}.pb{height:14px;background:#d9dadd;margin:24pt -${r}pt 24pt -${l}pt}img{max-width:100%}") +
            "@page{size:${width}pt ${height}pt;margin:${t}pt ${r}pt ${b}pt ${l}pt}@media print{body{padding:0;width:auto}.pb{height:0;margin:0;border:0;background:none;break-after:page}.tw{overflow:visible}}</style></head><body>$body</body></html>"
    }
    companion object {
        const val PICTURES = "https://word.invalid/"
        private const val BASE = "*{box-sizing:border-box}html{-webkit-text-size-adjust:none}body{margin:0;background:#fff;color:#000;overflow-wrap:break-word}p,h1,h2,h3,h4,h5,h6{margin:0;font-weight:normal;font-size:inherit;min-height:1em}" +
            "table{border-collapse:collapse;margin:0 0 2pt}td,th{vertical-align:top;font-weight:normal;text-align:left}.tw{overflow-x:auto}.m{display:inline-block;text-indent:0;white-space:pre}.t{display:inline-block;min-width:2.2em}a{color:#0b57d0}" +
            ".box{border:1px solid #c9cacd;padding:4pt 6pt;margin:4pt 0}.no{display:inline-block;border:1px dashed #9a9ca2;color:#5c5e63;padding:6pt 8pt;font-size:9pt}.hf{color:#5c5e63;margin:0 0 10pt}.fn{border-top:1px solid #9a9ca2;margin-top:18pt;padding-top:6pt;font-size:9pt}pre{white-space:pre-wrap;font:inherit;margin:0}math{font-size:1.1em}"
    }
}

/** Erkennt am Inhalt, was es ist. Viele Dateien heißen .doc und sind etwas anderes. */
fun readWord(input: InputStream): WordFile {
    val s = BufferedInputStream(input, 65536); s.mark(16)
    val head = ByteArray(8); var n = 0; while (n < 8) { val r = s.read(head, n, 8 - n); if (r < 0) break; n += r }
    s.reset()
    return when {
        head[0] == 0x50.toByte() && head[1] == 0x4B.toByte() -> Docx(readParts(s)).read()
        head[0] == 0xD0.toByte() && head[1] == 0xCF.toByte() -> { val b = s.readNBytes(100_000_001); if (b.size > 100_000_000) throw WordError("This document is too large."); readOldWord(b) }
        String(head, Charsets.ISO_8859_1).startsWith("{\\rtf") -> throw WordError("This is an RTF file, not a Word file. It can't be shown yet.")
        else -> throw WordError("This is not a Word file, or it is damaged.")
    }
}

private class Style(val based: String?, val name: String, val p: Node?, val r: Node?, val table: Node?)
private class Level(val start: Int, val format: String, val text: String, val p: Node?, val r: Node?)
private typealias Props = Map<String, String>

private class Docx(private val parts: Map<String, ByteArray>) {
    private val styles = HashMap<String, Style>(); private var normal: String? = null; private var baseP: Node? = null; private var baseR: Node? = null
    private val lists = HashMap<String, Pair<String, HashMap<Int, Level>>>(); private val restart = HashMap<String, Map<Int, Int>>(); private val counts = HashMap<String, IntArray>(); private val used = HashSet<String>()
    private val classes = LinkedHashMap<String, String>()
    private val pictures = LinkedHashMap<String, Picture>()
    private val fonts = HashMap<String, String>()
    private var rels: Map<String, Node> = emptyMap(); private var folder = "word/"
    private val notes = StringBuilder(); private var noteCount = 0; private var foot = emptyMap<String, Node>(); private var end = emptyMap<String, Node>(); private var footRels: Map<String, Node> = emptyMap(); private var endRels: Map<String, Node> = emptyMap()
    private var missing = 0; private var section: Node? = null; private var firstHead: Node? = null; private var before: String? = null; private var depth = 0
    /** Absatzformat aus der Tabellenvorlage, gilt in ihren Zellen. */
    private var cellP: List<Node> = emptyList()

    private fun xml(name: String) = parts[name]?.let { runCatching { readXml(it) }.getOrNull() }
    private fun relsOf(part: String) = xml(part.substringBeforeLast('/', "") .let { if (it.isEmpty()) "" else "$it/" } + "_rels/" + part.substringAfterLast('/') + ".rels")?.kids.orEmpty().filter { it["Id"] != null }.associateBy { it["Id"]!! }
    private fun near(target: String) = if (target.startsWith("/")) target.drop(1) else { val p = ArrayList((folder + target).split('/')); var i = 0; while (i < p.size) if (p[i] == ".." && i > 0) { p.removeAt(i); p.removeAt(--i) } else i++; p.joinToString("/") }

    fun read(): WordFile {
        val main = relsOf("").values.firstOrNull { it["Type"].orEmpty().endsWith("/officeDocument") }?.get("Target")?.removePrefix("/") ?: "word/document.xml"
        val body = parts[main] ?: throw WordError("This is not a Word file, or it is damaged.")
        folder = main.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        rels = relsOf(main); val mine = rels
        fun part(type: String) = mine.values.firstOrNull { it["Type"].orEmpty().endsWith("/$type") }?.get("Target")?.let(::near)
        part("theme")?.let(::xml)?.let { t -> for (k in listOf("major", "minor")) t.find("a:${k}Font")?.kid("a:latin")?.get("typeface")?.let { fonts[k] = it } }
        part("styles")?.let(::xml)?.let { s ->
            s.kid("w:docDefaults")?.let { baseP = it.kid("w:pPrDefault")?.kid("w:pPr"); baseR = it.kid("w:rPrDefault")?.kid("w:rPr") }
            for (x in s.all("w:style")) { val id = x["w:styleId"] ?: continue; styles[id] = Style(x.value("w:basedOn"), x.value("w:name").orEmpty(), x.kid("w:pPr"), x.kid("w:rPr"), x); if (x["w:type"] == "paragraph" && yes(x["w:default"] ?: "0")) normal = id }
        }
        part("numbering")?.let(::xml)?.let { x ->
            val kinds = x.all("w:abstractNum").associate { a -> a["w:abstractNumId"] to a.all("w:lvl").associateTo(HashMap()) { (it["w:ilvl"]?.toIntOrNull() ?: 0) to level(it) } }
            for (m in x.all("w:num")) {
                val id = m["w:numId"] ?: continue; val a = m.value("w:abstractNumId"); val l = HashMap(kinds[a] ?: continue)
                for (o in m.all("w:lvlOverride")) o.kid("w:lvl")?.let { l[o["w:ilvl"]?.toIntOrNull() ?: 0] = level(it) }
                restart[id] = m.all("w:lvlOverride").mapNotNull { o -> o.value("w:startOverride")?.toIntOrNull()?.let { (o["w:ilvl"]?.toIntOrNull() ?: 0) to it } }.toMap(); lists[id] = a.orEmpty() to l
            }
        }
        fun noteParts(type: String, tag: String) = part(type).let { p -> (p?.let(::xml)?.all(tag).orEmpty().filter { it["w:type"] == null }.associateBy { it["w:id"].orEmpty() }) to (p?.let(::relsOf) ?: emptyMap()) }
        noteParts("footnotes", "w:footnote").let { foot = it.first; footRels = it.second }; noteParts("endnotes", "w:endnote").let { end = it.first; endRels = it.second }
        val out = StringBuilder()
        readXml(body, "w:body") { n ->
            if (n.name == "w:sectPr") see(n) else out.append(block(n))
            if (out.length > 60_000_000) throw WordError("This document is too large.")
        }
        // Kopf und Fuß stehen einmal da, nicht auf jeder Seite.
        fun edge(kind: String): String {
            val r = (firstHead ?: section)?.all("w:${kind}Reference")?.let { l -> l.firstOrNull { it["w:type"] == "default" } ?: l.firstOrNull() }?.get("r:id")?.let { mine[it] }?.get("Target")?.let(::near) ?: return ""
            val x = xml(r) ?: return ""
            rels = relsOf(r); val h = x.kids.joinToString("") { block(it) }; rels = mine
            // Ein leerer Kopf oder nur eine Seitenzahl bringt am Bildschirm nichts
            return if ("<img" !in h && h.replace(Regex("<[^>]*>|&#160;"), "").none { it.isLetter() }) "" else "<div class=\"hf\">$h</div>"
        }
        val top = edge("header"); val low = edge("footer")
        val s = section; fun pt(v: String?, or: Int) = v?.toDoubleOrNull()?.let { Math.round(it / 20).toInt() }?.takeIf { it in 0..3000 } ?: or
        val size = s?.kid("w:pgSz"); val mar = s?.kid("w:pgMar")
        val html = top + out + (if (notes.isEmpty()) "" else "<div class=\"fn\">$notes</div>") + low
        val css = classes.entries.joinToString("") { ".${it.value}{${it.key}}" } + "body{" + rcss(run(baseR, emptyMap()).let { if ("sz" in it) it else it + ("sz" to "20") }.let { it + styled(normal) { s -> s.r }.fold(it) { a, r -> run(r, a) } }) + "}"
        return WordFile(html, css, pt(size?.get("w:w"), 595).coerceIn(150, 3000), pt(size?.get("w:h"), 842).coerceIn(150, 3000), listOf(pt(mar?.get("w:top"), 72), pt(mar?.get("w:right"), 72), pt(mar?.get("w:bottom"), 72), pt(mar?.get("w:left"), 72)).map { it.coerceAtMost(200) }, pictures, if (missing > 0) (if (missing == 1) "One item" else "$missing items") + " can't be shown here, such as a chart or an old drawing." else null)
    }
    private fun level(l: Node) = Level(l.value("w:start")?.toIntOrNull() ?: 1, l.value("w:numFmt") ?: "decimal", l.value("w:lvlText").orEmpty(), l.kid("w:pPr"), l.kid("w:rPr"))
    private fun see(s: Node) { if (section == null) section = s; if (firstHead == null && s.kids.any { it.name == "w:headerReference" || it.name == "w:footerReference" }) firstHead = s }

    // Formate

    private fun yes(v: String?) = v == null || v != "0" && v != "false" && v != "off" && v != "none"
    private fun cls(css: String) = if (css.isEmpty()) "" else " class=\"${classes.getOrPut(css) { "c${classes.size}" }}\""
    private fun hex(v: String?) = v?.takeIf { it.length == 6 && it.all { c -> c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' } }
    private fun num(v: String?) = v?.toDoubleOrNull()?.takeIf { it in -100000.0..100000.0 }
    private fun pt(twips: Double) = "%.1fpt".format(java.util.Locale.ROOT, twips / 20)
    /** Eine Formatvorlage mit allem, worauf sie aufbaut, die Grundlage zuerst. */
    private fun styled(id: String?, get: (Style) -> Node?): List<Node> { val l = ArrayList<Node>(); var i = id; var n = 0; while (i != null && n++ < 20) { val s = styles[i] ?: break; get(s)?.let { l.add(0, it) }; i = s.based }; return l }

    /** Zeichenformat auf [old] draufgelegt. */
    private fun run(r: Node?, old: Props): Props {
        if (r == null || r.kids.isEmpty()) return old
        val m = LinkedHashMap(old)
        for (k in r.kids) { val v = k["w:val"]; when (k.name) {
            "w:b", "w:i", "w:strike", "w:dstrike", "w:caps", "w:smallCaps", "w:vanish" -> m[k.name.drop(2)] = if (yes(v)) "1" else "0"
            "w:u" -> m["u"] = if (yes(v ?: "single")) "1" else "0"
            "w:color" -> if (v == "auto") m.remove("color") else hex(v)?.let { m["color"] = it }
            "w:highlight" -> HIGHLIGHT[v].let { if (it == null) m.remove("mark") else m["mark"] = it }
            "w:shd" -> hex(k["w:fill"]).let { if (it == null) m.remove("fill") else m["fill"] = it }
            "w:sz" -> num(v)?.takeIf { it in 2.0..800.0 }?.let { m["sz"] = it.toString() }
            "w:vertAlign" -> m["va"] = v.orEmpty()
            "w:rFonts" -> (k["w:asciiTheme"]?.let { fonts[if (it.startsWith("major")) "major" else "minor"] } ?: k["w:ascii"] ?: k["w:hAnsi"])?.let { m["font"] = it }
        } }
        return m
    }
    private fun rcss(m: Props) = buildString {
        if (m["b"] == "1") append("font-weight:bold;"); if (m["i"] == "1") append("font-style:italic;")
        val line = listOfNotNull("underline".takeIf { m["u"] == "1" }, "line-through".takeIf { m["strike"] == "1" || m["dstrike"] == "1" }); if (line.isNotEmpty()) append("text-decoration:${line.joinToString(" ")};")
        m["color"]?.let { append("color:#$it;") }; (m["mark"] ?: m["fill"])?.let { append("background:#$it;") }
        val small = m["va"] == "superscript" || m["va"] == "subscript"
        m["sz"]?.toDoubleOrNull()?.let { append("font-size:${"%.1f".format(java.util.Locale.ROOT, it / 2 * if (small) 0.65 else 1.0)}pt;") }
        if (small) append(if (m["va"] == "superscript") "vertical-align:super;line-height:0;" else "vertical-align:sub;line-height:0;")
        if (m["caps"] == "1") append("text-transform:uppercase;"); if (m["smallCaps"] == "1") append("font-variant:small-caps;"); if (m["vanish"] == "1") append("display:none;")
        m["font"]?.filter { it.isLetterOrDigit() || it == ' ' || it == '-' }?.take(60)?.takeIf { it.isNotBlank() }?.let { f ->
            val l = f.lowercase(); append("font-family:'$f',${if (listOf("courier", "consolas", "mono", "lucida console").any { it in l }) "monospace" else if (listOf("times", "cambria", "georgia", "garamond", "serif", "roman", "book", "palatino", "century").any { it in l } && "sans" !in l && "gothic" !in l) "serif" else "sans-serif"};")
        }
    }
    /** Absatzformat: jede Angabe überschreibt die vorige, Abstände je Seite einzeln. */
    private fun par(l: List<Node>): Props {
        val m = LinkedHashMap<String, String>()
        for (p in l) for (k in p.kids) when (k.name) {
            "w:jc" -> k["w:val"]?.let { m["jc"] = it }
            "w:ind" -> { for ((a, b) in listOf("w:left" to "left", "w:start" to "left", "w:right" to "right", "w:end" to "right")) k[a]?.let { m[b] = it }; k["w:firstLine"]?.let { m["first"] = it }; k["w:hanging"]?.let { m["first"] = "-$it" } }
            "w:spacing" -> for (a in listOf("before", "after", "line", "lineRule")) k["w:$a"]?.let { m[a] = it }
            "w:shd" -> hex(k["w:fill"])?.let { m["fill"] = it }
            "w:pageBreakBefore" -> m["break"] = if (yes(k["w:val"])) "1" else "0"
            "w:contextualSpacing" -> m["near"] = if (yes(k["w:val"])) "1" else "0"
            "w:outlineLvl" -> k["w:val"]?.let { m["level"] = it }
            "w:bidi" -> if (yes(k["w:val"])) m["rtl"] = "1"
            "w:pBdr" -> for (s in SIDES) k.kid("w:$s")?.let { m["b-$s"] = border(it) }
            "w:numPr" -> { k.value("w:numId")?.let { m["num"] = it }; k.value("w:ilvl")?.let { m["lvl"] = it } }
        }
        return m
    }
    private fun border(b: Node): String {
        val v = b["w:val"] ?: "none"; if (v == "nil" || v == "none") return "none"
        val w = ((num(b["w:sz"]) ?: 4.0) / 8).coerceIn(0.5, 6.0)
        return "%.1fpt %s #%s".format(java.util.Locale.ROOT, if (v == "double") maxOf(w, 2.2) else w, when (v) { "double" -> "double"; "dotted" -> "dotted"; "dashed", "dashSmallGap" -> "dashed"; else -> "solid" }, hex(b["w:color"]) ?: "000000")
    }

    // Inhalt

    private fun block(n: Node, base: Props = emptyMap()): String {
        if (depth > 60) return ""
        depth++
        try { return when (n.name) {
            "w:p" -> paragraph(n, base)
            "w:tbl" -> { before = null; table(n) }
            "w:sdt" -> n.kid("w:sdtContent")?.kids.orEmpty().joinToString("") { block(it, base) }
            "w:ins", "w:moveTo", "w:customXml", "w:smartTag" -> n.kids.joinToString("") { block(it, base) }
            "mc:AlternateContent" -> n.kid("mc:Choice")?.kids.orEmpty().joinToString("") { block(it, base) }
            "m:oMathPara", "m:oMath" -> math(n)
            "w:altChunk" -> { missing++; "" }
            else -> ""
        } } finally { depth-- }
    }

    private fun paragraph(n: Node, base: Props): String {
        val own = n.kid("w:pPr"); val id = own?.value("w:pStyle") ?: normal
        own?.kid("w:sectPr")?.let(::see)
        val chain = styled(id) { it.p }; val first = par(listOfNotNull(baseP) + cellP + chain + listOfNotNull(own))
        val list = first["num"]?.takeIf { it != "0" }?.let { k -> lists[k]?.let { k to it } }
        // Bei Überschriften steht die Stufe manchmal nur in der Liste
        val lvl = first["lvl"]?.toIntOrNull()?.coerceIn(0, 8) ?: 0; val level = list?.second?.second?.get(lvl)
        val p = if (level?.p == null) first else par(listOfNotNull(baseP) + cellP + chain.filter { it.kid("w:numPr") == null } + level.p + chain.filter { it.kid("w:numPr") != null }.map(::noInd) + listOfNotNull(own))
        var chars = run(baseR, base); for (r in styled(id) { it.r }) chars = run(r, chars)
        val name = styles[id]?.name.orEmpty().lowercase()
        val css = StringBuilder()
        when (p["jc"]) { "center" -> css.append("text-align:center;"); "right", "end" -> css.append("text-align:right;"); "both", "distribute" -> css.append("text-align:justify;") }
        num(p["left"])?.takeIf { it != 0.0 }?.let { css.append("margin-left:${if (it > 0) "min(${pt(it)},22vw)" else pt(maxOf(it, -400.0))};") }
        num(p["right"])?.takeIf { it > 0 }?.let { css.append("margin-right:min(${pt(it)},22vw);") }
        val hang = num(p["first"]) ?: 0.0; if (hang != 0.0) css.append("text-indent:${pt(hang)};")
        val tight = p["near"] == "1" && before == id
        num(p["before"])?.takeIf { it > 0 && !tight }?.let { css.append("margin-top:${pt(it)};") }
        num(p["after"])?.takeIf { it > 0 && p["near"] != "1" }?.let { css.append("margin-bottom:${pt(it)};") }
        num(p["line"])?.takeIf { it > 0 }?.let { css.append(if (p["lineRule"] == "exact" || p["lineRule"] == "atLeast") "line-height:max(${pt(it)},1.05em);" else "line-height:${"%.2f".format(java.util.Locale.ROOT, it / 240 * 1.17)};") }
        p["fill"]?.let { css.append("background:#$it;") }; for (s in SIDES) p["b-$s"]?.let { css.append("border-$s:$it;padding-$s:2pt;") }
        if (p["rtl"] == "1") css.append("direction:rtl;")
        before = id
        val tag = (p["level"]?.toIntOrNull()?.takeIf { it in 0..5 } ?: Regex("heading ([1-6])").matchEntire(name)?.groupValues?.get(1)?.toInt()?.minus(1))?.let { "h${it + 1}" } ?: "p"
        val out = StringBuilder(); if (p["break"] == "1") out.append("<div class=\"pb\"></div>")
        val mark = if (list != null && level != null) marker(list.first, list.second.first, list.second.second, lvl, level, run(level.r, run(own?.kid("w:rPr"), chars)), if (hang < 0) -hang else 360.0) else ""
        val text = inline(n, chars)
        out.append("<$tag${cls(css.toString() + rcss(chars))}>").append(mark).append(if (text.isEmpty() && mark.isEmpty()) "&#160;" else text).append("</$tag>")
        // Seitenumbrüche und Rahmen dürfen nicht im Absatz stecken
        return if ('\u0001' in out) out.toString().replace("\u0001", "</$tag><div class=\"pb\"></div><$tag${cls(css.toString() + rcss(chars))}>") else out.toString()
    }
    private fun noInd(p: Node) = Node(p.name, p.attrs).also { it.kids += p.kids }

    private fun marker(num: String, kind: String, all: Map<Int, Level>, lvl: Int, l: Level, chars: Props, width: Double): String {
        val c = counts.getOrPut(kind) { IntArray(9) { Int.MIN_VALUE } }
        if (used.add(num)) restart[num]?.forEach { (i, s) -> if (i in 0..8) c[i] = s - 1 }
        c[lvl] = if (c[lvl] == Int.MIN_VALUE) l.start else c[lvl] + 1
        for (i in lvl + 1..8) c[i] = Int.MIN_VALUE
        val s = if (l.format == "bullet") l.text.map(::symbol).joinToString("").ifEmpty { "•" } else Regex("%([1-9])").replace(l.text) { m -> val i = m.groupValues[1].toInt() - 1; count(if (c[i] == Int.MIN_VALUE) all[i]?.start ?: 1 else c[i], all[i]?.format ?: "decimal") }
        if (l.format == "none" && s.isBlank()) return ""
        // Zeichen aus Symbol-Schriften sind schon übersetzt, die Schrift selbst gibt es hier nicht
        return "<span${cls(rcss(if (l.format == "bullet") chars - "font" else chars).ifEmpty { "color:inherit;" }).replace("\"c", "\"m c")} style=\"min-width:${pt(width)}\">${escape(s)}&#160;</span>"
    }

    private fun inline(n: Node, chars: Props): String { val out = StringBuilder(); for (k in n.kids) inline1(k, chars, out); return out.toString() }
    private fun inline1(k: Node, chars: Props, out: StringBuilder) {
        if (depth > 60) return
        depth++
        try { when (k.name) {
            "w:r" -> run1(k, chars, out)
            "w:hyperlink" -> {
                val to = k["r:id"]?.let { rels[it] }?.get("Target") ?: k["w:anchor"]?.let { "#$it" }
                val safe = to?.takeIf { it.startsWith("https://") || it.startsWith("http://") || it.startsWith("mailto:") || it.startsWith("#") }
                if (safe != null) out.append("<a href=\"${escape(safe)}\">"); out.append(inline(k, chars)); if (safe != null) out.append("</a>")
            }
            "w:bookmarkStart" -> k["w:name"]?.takeIf { it != "_GoBack" }?.let { out.append("<a id=\"${escape(it)}\"></a>") }
            "w:ins", "w:moveTo", "w:smartTag", "w:fldSimple", "w:customXml", "w:dir", "w:bdo" -> out.append(inline(k, chars))
            "w:sdt" -> k.kid("w:sdtContent")?.let { out.append(inline(it, chars)) }
            "m:oMath", "m:oMathPara" -> out.append(math(k))
            "mc:AlternateContent" -> alternate(k, out)
        } } finally { depth-- }
    }
    private fun run1(r: Node, chars: Props, out: StringBuilder) {
        val pr = r.kid("w:rPr"); var c = chars; pr?.value("w:rStyle")?.let { id -> for (s in styled(id) { it.r }) c = run(s, c) }; c = run(pr, c)
        if (c["vanish"] == "1") return
        val t = StringBuilder()
        for (k in r.kids) when (k.name) {
            "w:t" -> t.append(escape(k.text).replace("  ", "&#160; "))
            "w:tab", "w:ptab" -> t.append("<span class=\"t\"> </span>")
            "w:br" -> t.append(if (k["w:type"] == "page") "\u0001" else "<br>")
            "w:cr" -> t.append("<br>"); "w:noBreakHyphen" -> t.append("‑"); "w:softHyphen" -> t.append("&shy;")
            "w:sym" -> k["w:char"]?.toIntOrNull(16)?.let { t.append(escape(symbol(it.toChar()))) }
            "w:drawing" -> t.append(drawing(k)); "w:pict", "w:object" -> t.append(old(k)); "mc:AlternateContent" -> alternate(k, t)
            "w:footnoteReference" -> note(k["w:id"], foot, footRels, t); "w:endnoteReference" -> note(k["w:id"], end, endRels, t)
        }
        if (t.isEmpty()) return
        val css = if (c == chars) "" else rcss(c)
        if (css.isEmpty() || '\u0001' in t) out.append(t) else out.append("<span${cls(css)}>").append(t).append("</span>")
    }
    private fun alternate(k: Node, out: StringBuilder) {
        val a = k.kid("mc:Choice"); val b = k.kid("mc:Fallback")
        // Das Neue zuerst, wenn hier etwas davon zu sehen wäre. Sonst das, was Word für alte Programme beilegt.
        val use = if (a != null && (a.find("w:txbxContent") != null || a.find("a:blip") != null)) a else b ?: a ?: return
        for (x in use.kids) when (x.name) { "w:drawing" -> out.append(drawing(x)); "w:pict", "w:object" -> out.append(old(x)); else -> inline1(x, emptyMap(), out) }
    }
    private fun note(id: String?, from: Map<String, Node>, r: Map<String, Node>, out: StringBuilder) {
        val n = from[id ?: return] ?: return; val i = ++noteCount
        out.append("<a id=\"nr$i\"></a><sup><a href=\"#nn$i\">$i</a></sup>")
        val mine = rels; rels = r; val was = before; val h = n.kids.joinToString("") { block(it) }; rels = mine; before = was
        notes.append("<div id=\"nn$i\"><a href=\"#nr$i\">$i</a> ").append(h).append("</div>")
    }

    private fun drawing(d: Node): String {
        val box = d.kids.firstOrNull() ?: return ""; val e = box.kid("wp:extent")
        fun px(v: String?) = v?.toDoubleOrNull()?.let { Math.round(it / 9525).toInt() }?.takeIf { it in 1..6000 }
        val w = px(e?.get("cx")); val h = px(e?.get("cy")); val alt = box.kid("wp:docPr")?.get("descr").orEmpty()
        d.find("w:txbxContent")?.let { return frame(it, w) }
        val pics = ArrayList<Node>(); fun walk(n: Node) { if (n.name == "a:blip") pics += n else n.kids.forEach(::walk) }; walk(d)
        if (pics.isEmpty()) { if (d.find("c:chart") != null || d.find("dgm:relIds") != null) { missing++; return "<span class=\"no\">${if (d.find("c:chart") != null) "Chart" else "Diagram"}${if (alt.isEmpty()) "" else ": ${escape(alt)}"}</span>" }; return "" }
        val side = if (box.name == "wp:anchor" && box.kids.any { it.name == "wp:wrapSquare" || it.name == "wp:wrapTight" || it.name == "wp:wrapThrough" } && (w ?: 999) < 330) (if (box.find("wp:align")?.text == "right") "right" else "left") else null
        return pics.joinToString("") { p -> image(p["r:embed"], if (pics.size == 1) w else null, if (pics.size == 1) h else null, alt, side) }
    }
    private fun frame(content: Node, w: Int?) = "<span class=\"box\" style=\"display:inline-block;text-indent:0;max-width:100%${if (w != null) ";width:${w}px" else ""}\">" + content.kids.joinToString("") { block(it) }.replace(Regex("<(/?)(?:p|h[1-6])(?=[ >])"), "<$1div") + "</span>"
    private fun old(n: Node): String {
        n.find("w:txbxContent")?.let { return frame(it, null) }
        val i = n.find("v:imagedata") ?: return ""
        val s = (n.find("v:shape") ?: n.find("v:rect"))?.get("style").orEmpty().split(';').associate { it.substringBefore(':').trim() to it.substringAfter(':', "").trim() }
        fun px(v: String?) = v?.let { x -> Regex("([0-9.]+)(pt|in|px)?").matchEntire(x) }?.let { m -> m.groupValues[1].toDoubleOrNull()?.times(when (m.groupValues[2]) { "pt" -> 96 / 72.0; "in" -> 96.0; else -> 1.0 }) }?.toInt()?.takeIf { it in 1..6000 }
        return image(i["r:id"], px(s["width"]), px(s["height"]), i["o:title"].orEmpty(), null)
    }
    private fun image(id: String?, w: Int?, h: Int?, alt: String, side: String?): String {
        val path = id?.let { rels[it] }?.takeIf { it["TargetMode"] != "External" }?.get("Target")?.let(::near); val b = path?.let { parts[it] }; val mime = b?.let(::pictureType)
        if (b == null || mime == null) { missing++; return "<span class=\"no\">Picture${if (alt.isEmpty()) "" else ": ${escape(alt)}"}</span>" }
        val key = pictures.entries.firstOrNull { it.value.bytes === b }?.key ?: "p${pictures.size}".also { pictures[it] = Picture(mime, b) }
        return "<img src=\"${WordFile.PICTURES}$key\" alt=\"${escape(alt)}\"${if (w != null) " width=\"$w\"" else ""}${if (h != null) " height=\"$h\"" else ""}${if (side != null) " style=\"float:$side;margin:${if (side == "left") "2pt 9pt 4pt 0" else "2pt 0 4pt 9pt"}\"" else ""}>"
    }

    private class Cell(val n: Node, val col: Int, val span: Int, val merge: String?) { var rows = 1 }
    private fun table(t: Node): String {
        val pr = t.kid("w:tblPr"); val chain = styled(pr?.value("w:tblStyle")) { it.table }; val look = pr?.kid("w:tblLook")
        val bits = look?.get("w:val")?.toIntOrNull(16) ?: 0x04A0
        fun on(k: String, bit: Int) = look?.get("w:$k")?.let { yes(it) } ?: (bits and bit != 0)
        val lines = HashMap<String, String>(); for (b in chain.mapNotNull { it.kid("w:tblPr")?.kid("w:tblBorders") } + listOfNotNull(pr?.kid("w:tblBorders"))) for (k in b.kids) lines[k.name.drop(2).replace("start", "left").replace("end", "right")] = border(k)
        val grid = t.kid("w:tblGrid")?.all("w:gridCol").orEmpty().map { num(it["w:w"]) ?: 0.0 }
        fun rowsOf(n: Node): List<Node> = n.kids.flatMap { k -> when (k.name) { "w:tr" -> listOf(k); "w:sdt" -> k.kid("w:sdtContent")?.let(::rowsOf).orEmpty(); "w:ins", "w:customXml" -> rowsOf(k); else -> emptyList() } }
        fun cellsOf(n: Node): List<Node> = n.kids.flatMap { k -> when (k.name) { "w:tc" -> listOf(k); "w:sdt" -> k.kid("w:sdtContent")?.let(::cellsOf).orEmpty(); "w:customXml" -> cellsOf(k); else -> emptyList() } }
        val trs = rowsOf(t)
        val rows = trs.map { tr ->
            var c = tr.kid("w:trPr")?.value("w:gridBefore")?.toIntOrNull()?.coerceIn(0, 60) ?: 0
            cellsOf(tr).map { tc -> val q = tc.kid("w:tcPr"); val span = (q?.value("w:gridSpan")?.toIntOrNull() ?: 1).coerceIn(1, 60); val v = q?.kid("w:vMerge"); Cell(tc, c, span, if (v == null) null else v["w:val"] ?: "continue").also { c += span } }
        }
        // Senkrecht verbundene Zellen zählen
        for (i in rows.indices) for (c in rows[i]) if (c.merge == "restart") { var j = i + 1; while (j < rows.size && rows[j].any { it.col == c.col && it.merge == "continue" }) { c.rows++; j++ } }
        val cols = rows.maxOfOrNull { r -> r.lastOrNull()?.let { it.col + it.span } ?: 0 } ?: 0
        val out = StringBuilder("<div class=\"tw\"><table"); val tw = grid.sum()
        val center = pr?.value("w:jc") == "center"
        out.append(cls((if (tw > 0) "width:${pt(tw)};" else "") + (if (center) "margin-left:auto;margin-right:auto;" else "display:table;")).let { if (tw > 5400) it.replace("\"c", "\"w c") else it }).append(">")
        if (tw > 0) out.append("<colgroup>").append(grid.joinToString("") { "<col style=\"width:${pt(it)}\">" }).append("</colgroup>")
        val special = chain.flatMap { it.all("w:tblStylePr") }
        rows.forEachIndexed { i, r ->
            out.append("<tr>"); if ((r.firstOrNull()?.col ?: 0) > 0) out.append("<td colspan=\"${r[0].col}\"></td>")
            for (c in r) {
                if (c.merge == "continue") continue
                val head = i == 0 && on("firstRow", 0x20); val foot = i == rows.lastIndex && rows.size > 1 && on("lastRow", 0x40); val band = i - if (on("firstRow", 0x20)) 1 else 0
                val kinds = listOfNotNull((if (band % 2 == 0) "band1Horz" else "band2Horz").takeIf { !head && !on("noHBand", 0x200) }, "firstCol".takeIf { c.col == 0 && on("firstColumn", 0x80) }, "lastCol".takeIf { c.col + c.span == cols && on("lastColumn", 0x100) }, "lastRow".takeIf { foot }, "firstRow".takeIf { head })
                val mine = kinds.flatMap { k -> special.filter { it["w:type"] == k } }
                val q = c.n.kid("w:tcPr"); val css = StringBuilder()
                val fill = (chain.map { it.kid("w:tcPr") } + mine.map { it.kid("w:tcPr") } + q).mapNotNull { it?.kid("w:shd") }.lastOrNull()?.let { hex(it["w:fill"]) }; if (fill != null) css.append("background:#$fill;")
                for (s in SIDES) {
                    val edge = when (s) { "top" -> i == 0; "bottom" -> i + c.rows >= rows.size; "left" -> c.col == 0; else -> c.col + c.span >= cols }
                    var b = lines[if (edge) s else if (s == "top" || s == "bottom") "insideH" else "insideV"]
                    for (x in mine.mapNotNull { it.kid("w:tcPr")?.kid("w:tcBorders") } + listOfNotNull(q?.kid("w:tcBorders"))) (x.kid("w:$s") ?: if (s == "left") x.kid("w:start") else if (s == "right") x.kid("w:end") else null)?.let { b = border(it) }
                    if (b != null && b != "none") css.append("border-$s:$b;")
                }
                val mar = (chain.map { it.kid("w:tblPr")?.kid("w:tblCellMar") } + pr?.kid("w:tblCellMar") + q?.kid("w:tcMar")).filterNotNull()
                fun pad(s: String, alt: String, or: Double) = mar.mapNotNull { num((it.kid("w:$s") ?: it.kid("w:$alt"))?.get("w:w")) }.lastOrNull()?.coerceIn(0.0, 1000.0) ?: or
                css.append("padding:${pt(pad("top", "top", 0.0))} ${pt(pad("right", "end", 108.0))} ${pt(pad("bottom", "bottom", 0.0))} ${pt(pad("left", "start", 108.0))};")
                when (q?.value("w:vAlign")) { "center" -> css.append("vertical-align:middle;"); "bottom" -> css.append("vertical-align:bottom;") }
                var base: Props = emptyMap(); for (x in chain.map { it.kid("w:rPr") } + mine.map { it.kid("w:rPr") }) base = run(x, base)
                out.append("<td${cls(css.toString())}${if (c.span > 1) " colspan=\"${c.span}\"" else ""}${if (c.rows > 1) " rowspan=\"${c.rows}\"" else ""}>")
                before = null; val was = cellP; cellP = chain.mapNotNull { it.kid("w:pPr") } + mine.mapNotNull { it.kid("w:pPr") }
                for (k in c.n.kids) out.append(block(k, base)); cellP = was; out.append("</td>")
            }
            out.append("</tr>")
        }
        before = null
        return out.append("</table></div>").toString()
    }

    companion object {
        val SIDES = listOf("top", "left", "bottom", "right")
        val HIGHLIGHT = mapOf("yellow" to "FFFF00", "green" to "00FF00", "cyan" to "00FFFF", "magenta" to "FF00FF", "blue" to "0000FF", "red" to "FF0000", "darkBlue" to "000080", "darkCyan" to "008080", "darkGreen" to "008000", "darkMagenta" to "800080", "darkRed" to "800000", "darkYellow" to "808000", "darkGray" to "808080", "lightGray" to "C0C0C0", "black" to "000000", "white" to "FFFFFF")
    }
}

/** Zeichen aus Symbol und Wingdings, die es in normalen Schriften anders gibt. */
private fun symbol(c: Char): String = when (c.code and 0xFF.takeIf { c.code in 0xF000..0xF0FF }.let { it ?: 0xFFFF }) {
    0xB7 -> "•"; 0xA7 -> "▪"; 0x6F -> if (c.code in 0xF000..0xF0FF) "☐" else "◦"; 0xFC -> "✓"; 0xFB -> "✗"; 0xA8 -> "☐"; 0xFE -> "☑"; 0xFD -> "☒"; 0xD8 -> "➢"; 0xE0 -> "→"; 0xDF -> "←"; 0x76 -> if (c.code in 0xF000..0xF0FF) "❖" else "v"; 0x4A -> if (c.code in 0xF000..0xF0FF) "☺" else "J"
    else -> if (c.code in 0xE000..0xF8FF) "•" else c.toString()
}

private fun count(n: Int, format: String): String {
    fun letters(x: Int): String = if (x <= 0) "" else ('a' + (x - 1) % 26).toString().repeat(minOf((x - 1) / 26 + 1, 20))
    fun roman(x: Int): String { if (x !in 1..3999) return "$x"; var r = x; return listOf(1000 to "m", 900 to "cm", 500 to "d", 400 to "cd", 100 to "c", 90 to "xc", 50 to "l", 40 to "xl", 10 to "x", 9 to "ix", 5 to "v", 4 to "iv", 1 to "i").joinToString("") { (v, s) -> s.repeat(r / v).also { r %= v } } }
    return when (format) { "lowerLetter" -> letters(n); "upperLetter" -> letters(n).uppercase(); "lowerRoman" -> roman(n); "upperRoman" -> roman(n).uppercase(); "decimalZero" -> n.toString().padStart(2, '0'); "bullet" -> "•"; "none" -> ""; else -> "$n" }
}

/** Was der Browser zeigen kann, am Anfang der Datei erkannt. Alte Word-Zeichnungen (EMF, WMF) kann er nicht. */
fun pictureType(b: ByteArray): String? {
    fun at(i: Int, s: String) = b.size >= i + s.length && s.indices.all { b[i + it] == s[it].code.toByte() }
    return when { at(1, "PNG") -> "image/png"; b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "image/jpeg"; at(0, "GIF8") -> "image/gif"; at(0, "BM") -> "image/bmp"; at(0, "RIFF") && at(8, "WEBP") -> "image/webp"; else -> null }
}

// Das alte Format (.doc bis Word 2003)

private class Compound(val b: ByteArray) {
    fun u16(i: Int) = if (i < 0 || i + 2 > b.size) throw WordError(BROKEN) else (b[i].toInt() and 255) or ((b[i + 1].toInt() and 255) shl 8)
    fun i32(i: Int) = u16(i) or (u16(i + 2) shl 16)
    private val size = 1 shl u16(30).also { if (it !in 7..14) throw WordError(BROKEN) }; private val small = 1 shl u16(32).also { if (it !in 4..10) throw WordError(BROKEN) }
    private fun off(s: Int) = (s + 1) * size.toLong()
    private val fat: IntArray; private val streams = HashMap<String, Pair<Int, Int>>(); private val mini: ByteArray; private val miniFat: IntArray
    init {
        val at = ArrayList<Int>(); for (i in 0 until 109) i32(76 + i * 4).let { if (it >= 0) at += it }
        var d = i32(68); var n = 0; while (d >= 0 && n++ < 10000) { val o = off(d).toInt(); for (i in 0 until size / 4 - 1) i32(o + i * 4).let { if (it >= 0) at += it }; d = i32(o + size - 4) }
        fat = IntArray(at.size * (size / 4)); at.forEachIndexed { k, s -> val o = off(s); if (o + size <= b.size) for (i in 0 until size / 4) fat[k * (size / 4) + i] = i32((o + i * 4).toInt()) }
        val dir = chain(i32(48), Int.MAX_VALUE); var root = 0 to 0
        for (o in 0 until dir.size - 127 step 128) {
            val l = (dir[o + 64].toInt() and 255) + ((dir[o + 65].toInt() and 255) shl 8); if (l !in 2..64) continue
            fun i(k: Int) = (0..3).sumOf { (dir[o + k + it].toInt() and 255) shl (8 * it) }
            val e = i(116) to i(120); if (dir[o + 66].toInt() == 5) root = e else streams[String(dir, o, l - 2, Charsets.UTF_16LE)] = e
        }
        mini = if (root.second > 0) chain(root.first, root.second) else ByteArray(0)
        val mf = if (i32(60) >= 0) chain(i32(60), Int.MAX_VALUE) else ByteArray(0); miniFat = IntArray(mf.size / 4) { k -> (0..3).sumOf { (mf[k * 4 + it].toInt() and 255) shl (8 * it) } }
    }
    private fun chain(first: Int, length: Int): ByteArray {
        val o = java.io.ByteArrayOutputStream(); var s = first; var n = 0
        while (s >= 0 && s < fat.size && n++ <= fat.size && o.size() < length) { val p = off(s); if (p >= b.size) break; o.write(b, p.toInt(), minOf(size.toLong(), b.size - p).toInt()); s = fat[s] }
        return o.toByteArray().let { if (it.size > length) it.copyOf(length) else it }
    }
    fun has(n: String) = n in streams
    fun stream(n: String): ByteArray? {
        val (first, length) = streams[n] ?: return null; if (length < 0) throw WordError(BROKEN)
        if (length >= i32(56)) return chain(first, length)
        val o = java.io.ByteArrayOutputStream(); var s = first; var k = 0
        while (s >= 0 && s < miniFat.size && k++ <= miniFat.size && o.size() < length) { val p = s.toLong() * small; if (p >= mini.size) break; o.write(mini, p.toInt(), minOf(small.toLong(), mini.size - p).toInt()); s = miniFat[s] }
        return o.toByteArray().let { if (it.size > length) it.copyOf(length) else it }
    }
}
private const val BROKEN = "This is not a Word file, or it is damaged."
private const val LOCKED = "This document is protected with a password. That isn't supported yet."

/** Nur der Text. Formate, Bilder und Tabellenlinien bräuchten beim alten Format ein Vielfaches an Arbeit. */
private fun readOldWord(b: ByteArray): WordFile {
    val c = try { Compound(b) } catch (e: IndexOutOfBoundsException) { throw WordError(BROKEN) }
    // Verschlüsselte .docx stecken auch in dieser Hülle
    if (c.has("EncryptedPackage")) throw WordError(LOCKED)
    val w = c.stream("WordDocument") ?: throw WordError(BROKEN)
    fun u16(x: ByteArray, i: Int) = if (i < 0 || i + 2 > x.size) throw WordError(BROKEN) else (x[i].toInt() and 255) or ((x[i + 1].toInt() and 255) shl 8)
    fun i32(x: ByteArray, i: Int) = u16(x, i) or (u16(x, i + 2) shl 16)
    if (u16(w, 0) != 0xA5EC || u16(w, 2) < 0xC1) throw WordError("This document is from a very old version of Word and can't be shown.")
    val flags = u16(w, 10); if (flags and 0x100 != 0) throw WordError(LOCKED)
    val t = c.stream(if (flags and 0x200 != 0) "1Table" else "0Table") ?: throw WordError(BROKEN)
    val most = i32(w, 0x4C); var at = i32(w, 0x1A2); val end = at.toLong() + i32(w, 0x1A6)
    while (at < end && at < t.size && t[at].toInt() == 1) at += 3 + u16(t, at + 1)
    if (at !in t.indices || t[at].toInt() != 2) throw WordError(BROKEN)
    val n = (i32(t, at + 1) - 4) / 12; at += 5; if (n !in 1..2_000_000) throw WordError(BROKEN)
    val s = StringBuilder(); val cp = java.nio.charset.Charset.forName("windows-1252")
    for (i in 0 until n) {
        val from = i32(t, at + i * 4); val to = minOf(i32(t, at + i * 4 + 4), most); if (to <= from) continue
        val fc = i32(t, at + (n + 1) * 4 + i * 8 + 2); val tight = fc and 0x40000000 != 0; val o = (fc and 0x3FFFFFFF) / if (tight) 2 else 1; val l = (to - from).toLong() * if (tight) 1 else 2
        if (o < 0 || o + l > w.size) throw WordError(BROKEN)
        s.append(String(w, o, l.toInt(), if (tight) cp else Charsets.UTF_16LE))
    }
    val out = StringBuilder("<p>"); var field = 0; var cells = false
    for (i in s.indices) { val ch = s[i]; when {
        // Felder: der Befehl davor bleibt weg, das Ergebnis bleibt stehen
        ch == '\u0013' -> field++; ch == '\u0014' -> field = maxOf(0, field - 1); ch == '\u0015' -> if (s.lastIndexOf('\u0014', i) < s.lastIndexOf('\u0013', i)) field = maxOf(0, field - 1)
        field > 0 -> {}
        ch == '\r' -> { out.append("</p><p>"); cells = false }
        ch == '\u0007' -> if (cells) { out.append("</p><p>"); cells = false } else { out.append("<span class=\"t\"> </span>"); cells = true }
        ch == '\u000B' -> out.append("<br>"); ch == '\u000C' -> out.append("</p><div class=\"pb\"></div><p>"); ch == '\t' -> out.append("<span class=\"t\"> </span>"); ch == '\u001E' -> out.append('‑')
        ch < ' ' -> {}
        else -> { cells = false; out.append(escape(ch.toString())) }
    } }
    out.append("</p>")
    return WordFile(out.toString(), "body{font:11pt sans-serif}p{margin-bottom:5pt}", 595, 842, listOf(72, 72, 72, 72), emptyMap(), "Old Word format (.doc): only the text is shown, without pictures and formatting.")
}
