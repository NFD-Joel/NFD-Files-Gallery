package com.xaytag.app.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

/** Ein Element aus einer Word-Datei. Namen mit Vorsatz wie "w:p", so schreibt sie jedes Programm. */
class Node(val name: String, val attrs: Map<String, String>) {
    val kids = ArrayList<Node>()
    var text = ""
    operator fun get(k: String): String? = attrs[k]
    fun kid(n: String): Node? = kids.firstOrNull { it.name == n }
    fun all(n: String): List<Node> = kids.filter { it.name == n }
    /** Wert des Elements [n], in Word fast immer im Attribut "w:val". */
    fun value(n: String): String? = kid(n)?.get("w:val")
    fun find(n: String): Node? { for (k in kids) { if (k.name == n) return k; k.find(n)?.let { return it } }; return null }
}

class WordError(message: String) : IOException(message)

private class Reader(private val split: String?, private val each: (Node) -> Unit) : DefaultHandler() {
    var root: Node? = null
    private val open = ArrayList<Node>(); private val chars = StringBuilder()
    override fun startElement(uri: String?, local: String?, q: String, a: Attributes) {
        if (open.size > 400) throw WordError("Too deep")
        val n = Node(q, if (a.length == 0) emptyMap() else HashMap<String, String>(a.length * 2).also { m -> for (i in 0 until a.length) m[a.getQName(i)] = a.getValue(i) })
        // Kinder von [split] werden einzeln gemeldet und nicht behalten, sonst braucht ein dickes Buch zu viel Speicher.
        if (open.isEmpty()) root = n else if (open.last().name != split) open.last().kids += n
        open += n; chars.setLength(0)
    }
    override fun characters(c: CharArray, s: Int, l: Int) { chars.append(c, s, l) }
    override fun endElement(uri: String?, local: String?, q: String) {
        val n = open.removeAt(open.lastIndex)
        if (n.kids.isEmpty()) n.text = chars.toString()
        chars.setLength(0)
        if (open.isNotEmpty() && open.last().name == split) each(n)
    }
    /** Nichts nachladen, was in der Datei steht. */
    override fun resolveEntity(p: String?, s: String?) = InputSource(StringReader(""))
}

fun readXml(b: ByteArray, split: String? = null, each: (Node) -> Unit = {}): Node {
    // Eigene Abkürzungen (DTD) braucht Word nie. Mit ihnen könnte eine kleine Datei den Speicher füllen.
    if ("<!DOCTYPE" in String(b, 0, minOf(b.size, 4096), Charsets.ISO_8859_1).replace("\u0000", "")) throw WordError("Not allowed")
    val r = Reader(split, each)
    SAXParserFactory.newInstance().newSAXParser().parse(b.inputStream(), r)
    return r.root ?: throw WordError("Empty")
}

/** Alle Teile einer Word-Datei. Was zu groß ist, wird weggelassen, damit keine präparierte Datei das Handy lahmlegt. */
fun readParts(input: InputStream, one: Int = 80_000_000, total: Long = 240_000_000): Map<String, ByteArray> {
    val out = HashMap<String, ByteArray>(); var sum = 0L; val buffer = ByteArray(65536)
    ZipInputStream(input).use { z ->
        while (true) {
            val e = z.nextEntry ?: break
            if (e.isDirectory || !(e.name.endsWith(".xml") || e.name.endsWith(".rels") || "media/" in e.name)) continue
            val b = ByteArrayOutputStream(); var big = false
            while (true) { val n = z.read(buffer); if (n < 0) break; sum += n; if (sum > total || out.size > 5000) throw WordError("This document is too large."); if (!big) b.write(buffer, 0, n); if (b.size() > one) { big = true; b.reset() } }
            if (!big) out[e.name.removePrefix("/")] = b.toByteArray()
        }
    }
    return out
}

fun escape(s: String): String {
    if (s.none { it == '<' || it == '>' || it == '&' || it == '"' || it < ' ' }) return s
    return buildString(s.length + 16) { for (c in s) when { c == '<' -> append("&lt;"); c == '>' -> append("&gt;"); c == '&' -> append("&amp;"); c == '"' -> append("&quot;"); c < ' ' && c != '\n' && c != '\t' -> {}; else -> append(c) } }
}

/** Formeln aus Word werden zu MathML. Das kann der Browser von Android selbst zeichnen. */
fun math(n: Node): String {
    fun row(x: Node?): String = "<mrow>" + x?.kids.orEmpty().joinToString("") { math(it) } + "</mrow>"
    fun chr(pr: String, k: String, or: String) = n.kid(pr)?.kid(k).let { if (it == null) or else it["m:val"].orEmpty() }
    fun op(s: String) = "<mo>${escape(s)}</mo>"
    val e = n.kid("m:e")
    return when (n.name) {
        "m:oMathPara" -> n.all("m:oMath").joinToString("") { math(it).replaceFirst("<math", "<math display=\"block\"") }
        "m:oMath" -> "<math>" + row(n) + "</math>"
        "m:r" -> {
            val s = n.all("m:t").joinToString("") { it.text }; val plain = n.kid("m:rPr")?.kid("m:nor") != null || n.kid("m:rPr")?.kid("m:sty")?.get("m:val") == "p"
            if (n.kid("m:rPr")?.kid("m:nor") != null) "<mtext>${escape(s).replace(" ", "&#160;")}</mtext>"
            else Regex("[0-9]+(?:[.,][0-9]+)*|\\p{L}+|\\s+|.").findAll(s).joinToString("") { m ->
                val t = m.value
                when { t.isBlank() -> "<mspace width=\"0.25em\"/>"; t[0].isDigit() -> "<mn>$t</mn>"; t[0].isLetter() -> if (plain) "<mi mathvariant=\"normal\">${escape(t)}</mi>" else t.map { "<mi>$it</mi>" }.joinToString(""); else -> op(t) }
            }
        }
        "m:f" -> if (n.kid("m:fPr")?.kid("m:type")?.get("m:val") == "lin") row(n.kid("m:num")) + op("/") + row(n.kid("m:den")) else "<mfrac${if (n.kid("m:fPr")?.kid("m:type")?.get("m:val") == "noBar") " linethickness=\"0\"" else ""}>" + row(n.kid("m:num")) + row(n.kid("m:den")) + "</mfrac>"
        "m:sSup" -> "<msup>" + row(e) + row(n.kid("m:sup")) + "</msup>"
        "m:sSub" -> "<msub>" + row(e) + row(n.kid("m:sub")) + "</msub>"
        "m:sSubSup" -> "<msubsup>" + row(e) + row(n.kid("m:sub")) + row(n.kid("m:sup")) + "</msubsup>"
        "m:sPre" -> "<mmultiscripts>" + row(e) + "<mprescripts/>" + row(n.kid("m:sub")) + row(n.kid("m:sup")) + "</mmultiscripts>"
        "m:rad" -> if (n.kid("m:deg")?.kids.isNullOrEmpty()) "<msqrt>" + row(e) + "</msqrt>" else "<mroot>" + row(e) + row(n.kid("m:deg")) + "</mroot>"
        "m:d" -> "<mrow>" + op(chr("m:dPr", "m:begChr", "(")) + n.all("m:e").joinToString(op(chr("m:dPr", "m:sepChr", "|"))) { row(it) } + op(chr("m:dPr", "m:endChr", ")")) + "</mrow>"
        "m:nary" -> {
            val c = "<mo largeop=\"true\">${escape(chr("m:naryPr", "m:chr", "∫"))}</mo>"; val under = n.kid("m:naryPr")?.kid("m:limLoc")?.get("m:val") == "undOvr"
            (if (under) "<munderover>" else "<msubsup>") + c + row(n.kid("m:sub")) + row(n.kid("m:sup")) + (if (under) "</munderover>" else "</msubsup>") + row(e)
        }
        "m:func" -> row(n.kid("m:fName")) + op("\u2061") + row(e)
        "m:limLow" -> "<munder>" + row(e) + row(n.kid("m:lim")) + "</munder>"
        "m:limUpp" -> "<mover>" + row(e) + row(n.kid("m:lim")) + "</mover>"
        "m:acc" -> "<mover accent=\"true\">" + row(e) + op(chr("m:accPr", "m:chr", "^").replace('\u0302', '^').replace('\u20D7', '→').replace('\u0305', '¯').replace('\u0307', '˙')) + "</mover>"
        "m:bar" -> if (n.kid("m:barPr")?.kid("m:pos")?.get("m:val") == "top") "<mover>" + row(e) + op("¯") + "</mover>" else "<munder>" + row(e) + op("_") + "</munder>"
        "m:groupChr" -> "<munder>" + row(e) + op(chr("m:groupChrPr", "m:chr", "⏟")) + "</munder>"
        "m:eqArr" -> "<mtable>" + n.all("m:e").joinToString("") { "<mtr><mtd>${row(it)}</mtd></mtr>" } + "</mtable>"
        "m:m" -> "<mtable>" + n.all("m:mr").joinToString("") { r -> "<mtr>" + r.all("m:e").joinToString("") { "<mtd>${row(it)}</mtd>" } + "</mtr>" } + "</mtable>"
        "m:t" -> escape(n.text)
        else -> if (n.name.endsWith("Pr") || n.name.startsWith("w:") && n.name != "w:ins") "" else n.kids.joinToString("") { math(it) }
    }
}
