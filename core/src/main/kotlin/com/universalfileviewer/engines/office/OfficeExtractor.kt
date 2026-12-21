package com.universalfileviewer.engines.office

import com.universalfileviewer.core.fileaccess.SafeByteReader
import com.universalfileviewer.engines.archive.ArchiveEntry
import com.universalfileviewer.engines.archive.ArchiveException
import com.universalfileviewer.engines.archive.ZipArchive
import com.universalfileviewer.engines.structured.ParseLimits
import com.universalfileviewer.engines.structured.StructuredParseException
import com.universalfileviewer.engines.structured.XmlCData
import com.universalfileviewer.engines.structured.XmlElement
import com.universalfileviewer.engines.structured.XmlParser
import com.universalfileviewer.engines.structured.XmlText

enum class OfficeKind { DOCUMENT, SPREADSHEET, PRESENTATION }

sealed interface OfficeBlock {
    /** [heading] is 0 for body text, 1..9 for headings. */
    class Para(val text: String, val heading: Int = 0) : OfficeBlock
    /** [rowNumbers] holds the spreadsheet row of each row (empty for tables in text documents). */
    class Table(val rows: List<List<String>>, val rowNumbers: List<Int> = emptyList()) : OfficeBlock
}

/** A sheet, a slide, or the whole body of a text document. */
class OfficePage(val title: String, val blocks: List<OfficeBlock>)

class OfficeDocument(val kind: OfficeKind, val pages: List<OfficePage>, val warnings: List<String>)

class OfficeException(message: String) : Exception(message)

/**
 * Text and table extraction from Office Open XML (DOCX, XLSX, PPTX) and OpenDocument (ODT, ODS, ODP)
 * packages. This reads text only: images, layout, fonts and colours are not rendered. Parts are read
 * through [ZipArchive.readEntry] with a hard size cap, and the XML is parsed by the bounded parser
 * (no entity expansion), so malformed or hostile files fail safely.
 */
object OfficeExtractor {
    val SUPPORTED_IDS = setOf("docx", "xlsx", "pptx", "odt", "ods", "odp")
    private const val MAX_PART_BYTES = 12 * 1024 * 1024
    private const val MAX_ROWS = 5000
    private const val MAX_COLS = 100
    private const val MAX_BLOCKS = 20_000
    private const val MAX_TEXT = 20_000

    fun extract(reader: SafeByteReader, formatId: String): OfficeDocument {
        val listing = ZipArchive.list(reader)
        if (listing.problem != null && listing.entries.isEmpty()) throw OfficeException(listing.problem)
        val parts = Parts(reader, listing.entries)
        val warnings = ArrayList<String>()
        try {
            return when (formatId) {
                "docx" -> docx(parts, warnings)
                "xlsx" -> xlsx(parts, warnings)
                "pptx" -> pptx(parts, warnings)
                "odt" -> odf(parts, warnings, OfficeKind.DOCUMENT)
                "ods" -> odf(parts, warnings, OfficeKind.SPREADSHEET)
                "odp" -> odf(parts, warnings, OfficeKind.PRESENTATION)
                else -> throw OfficeException("Unsupported format $formatId")
            }
        } catch (e: StructuredParseException) {
            throw OfficeException("The document XML is damaged: ${e.message}")
        } catch (e: ArchiveException) {
            throw OfficeException(e.message ?: "Could not read the document")
        }
    }

    private class Parts(val reader: SafeByteReader, val entries: List<ArchiveEntry>) {
        fun has(path: String) = entries.any { it.path == path }
        fun paths(prefix: String, suffix: String) = entries.map { it.path }.filter { it.startsWith(prefix) && it.endsWith(suffix) }
        fun xml(path: String): XmlElement? {
            val e = entries.firstOrNull { it.path == path } ?: return null
            val d = ZipArchive.readEntry(reader, e, MAX_PART_BYTES)
            if (d.truncated) throw OfficeException("The part $path is larger than ${MAX_PART_BYTES / 1024 / 1024} MiB and cannot be read safely")
            return XmlParser.parse(String(d.bytes, Charsets.UTF_8), ParseLimits()).root
        }
    }

    // ---- XML helpers (matching on local names so any namespace prefix works) ---------------------

    private fun local(n: String) = n.substringAfter(':')
    private fun XmlElement.l() = local(name)
    private fun XmlElement.elems() = children.filterIsInstance<XmlElement>()
    private fun XmlElement.attr(localName: String) = attributes.firstOrNull { local(it.name) == localName }?.value
    private fun XmlElement.descendants(localName: String, out: MutableList<XmlElement> = ArrayList()): List<XmlElement> {
        for (c in elems()) { if (c.l() == localName) out += c; c.descendants(localName, out) }
        return out
    }
    private fun XmlElement.directText() = children.joinToString("") { when (it) { is XmlText -> it.text; is XmlCData -> it.text; else -> "" } }
    private fun clip(s: String) = if (s.length > MAX_TEXT) s.take(MAX_TEXT) + "…" else s

    // ---- DOCX ----------------------------------------------------------------------------------

    private fun docx(parts: Parts, warnings: MutableList<String>): OfficeDocument {
        val root = parts.xml("word/document.xml") ?: throw OfficeException("word/document.xml is missing")
        val body = root.elems().firstOrNull { it.l() == "body" } ?: throw OfficeException("The document has no body")
        val blocks = ArrayList<OfficeBlock>()
        fun walk(container: XmlElement) {
            for (c in container.elems()) {
                if (blocks.size >= MAX_BLOCKS) { warnings += "Only the first $MAX_BLOCKS blocks are shown"; return }
                when (c.l()) {
                    "p" -> blocks += wordPara(c)
                    "tbl" -> blocks += OfficeBlock.Table(c.elems().filter { it.l() == "tr" }.take(MAX_ROWS).map { tr ->
                        tr.elems().filter { it.l() == "tc" }.map { tc -> tc.elems().filter { it.l() == "p" }.joinToString("\n") { wordText(it) } }
                    })
                    "sdt" -> c.elems().firstOrNull { it.l() == "sdtContent" }?.let { walk(it) }
                }
            }
        }
        walk(body)
        warnings += "Text and tables only: images, headers, footers and formatting are not shown."
        return OfficeDocument(OfficeKind.DOCUMENT, listOf(OfficePage("Document", blocks)), warnings)
    }

    private fun wordText(p: XmlElement): String {
        val sb = StringBuilder()
        fun walk(e: XmlElement) {
            for (c in e.elems()) when (c.l()) {
                "t" -> sb.append(c.directText())
                "tab" -> sb.append('\t')
                "br", "cr" -> sb.append('\n')
                else -> walk(c)
            }
        }
        walk(p)
        return clip(sb.toString())
    }

    private fun wordPara(p: XmlElement): OfficeBlock.Para {
        val style = p.elems().firstOrNull { it.l() == "pPr" }?.elems()?.firstOrNull { it.l() == "pStyle" }?.attr("val").orEmpty()
        val level = Regex("^[Hh]eading\\s?(\\d)$").find(style)?.groupValues?.get(1)?.toIntOrNull() ?: if (style == "Title") 1 else 0
        return OfficeBlock.Para(wordText(p), level)
    }

    // ---- XLSX ----------------------------------------------------------------------------------

    private fun xlsx(parts: Parts, warnings: MutableList<String>): OfficeDocument {
        val wb = parts.xml("xl/workbook.xml") ?: throw OfficeException("xl/workbook.xml is missing")
        val rels = HashMap<String, String>()
        parts.xml("xl/_rels/workbook.xml.rels")?.descendants("Relationship")?.forEach { r ->
            val id = r.attr("Id"); val t = r.attr("Target")
            if (id != null && t != null) rels[id] = if (t.startsWith("/")) t.trimStart('/') else "xl/" + t
        }
        val shared = parts.xml("xl/sharedStrings.xml")?.elems()?.filter { it.l() == "si" }?.map { si ->
            val sb = StringBuilder()
            fun walk(e: XmlElement) { for (c in e.elems()) when (c.l()) { "t" -> sb.append(c.directText()); "rPh" -> {}; else -> walk(c) } }
            walk(si); clip(sb.toString())
        } ?: emptyList()

        val pages = ArrayList<OfficePage>()
        for (s in wb.descendants("sheet")) {
            val path = rels[s.attr("id") ?: ""] ?: continue
            val sheet = parts.xml(path) ?: continue
            pages += OfficePage(s.attr("name") ?: "Sheet ${pages.size + 1}", listOf(sheetTable(sheet, shared, warnings, s.attr("name") ?: path)))
        }
        if (pages.isEmpty()) throw OfficeException("The workbook has no readable sheets")
        warnings += "Values only: formulas show their last saved result, and dates appear as serial numbers."
        return OfficeDocument(OfficeKind.SPREADSHEET, pages, warnings)
    }

    private fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) { if (ch in 'A'..'Z') n = n * 26 + (ch - 'A' + 1) else if (ch in 'a'..'z') n = n * 26 + (ch - 'a' + 1) else break }
        return n - 1
    }

    private fun sheetTable(sheet: XmlElement, shared: List<String>, warnings: MutableList<String>, label: String): OfficeBlock.Table {
        val data = sheet.elems().firstOrNull { it.l() == "sheetData" }
        val rows = ArrayList<List<String>>()
        val numbers = ArrayList<Int>()
        var cut = false
        var auto = 0
        for (row in data?.elems().orEmpty().filter { it.l() == "row" }) {
            auto++
            val rowNo = row.attr("r")?.toIntOrNull() ?: auto
            auto = rowNo
            if (rows.size >= MAX_ROWS) { cut = true; break }
            val cells = ArrayList<String>()
            var next = 0
            for (c in row.elems().filter { it.l() == "c" }) {
                val idx = c.attr("r")?.let { colIndex(it) }?.takeIf { it >= 0 } ?: next
                if (idx >= MAX_COLS) { cut = true; continue }
                while (cells.size < idx) cells += ""
                cells += cellValue(c, shared)
                next = idx + 1
            }
            if (cells.any { it.isNotEmpty() }) { rows += cells; numbers += rowNo }
        }
        if (cut) warnings += "Sheet '$label' is cut to $MAX_ROWS rows and $MAX_COLS columns"
        return OfficeBlock.Table(rows, numbers)
    }

    private fun cellValue(c: XmlElement, shared: List<String>): String {
        val v = c.elems().firstOrNull { it.l() == "v" }?.directText().orEmpty()
        return when (c.attr("t")) {
            "s" -> v.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
            "inlineStr" -> clip(c.descendants("t").joinToString("") { it.directText() })
            "b" -> if (v == "1") "TRUE" else "FALSE"
            else -> clip(v)
        }
    }

    // ---- PPTX ----------------------------------------------------------------------------------

    private fun pptx(parts: Parts, warnings: MutableList<String>): OfficeDocument {
        val slides = parts.paths("ppt/slides/slide", ".xml").sortedBy { Regex("(\\d+)\\.xml$").find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
        if (slides.isEmpty()) throw OfficeException("The presentation has no slides")
        val pages = slides.mapIndexed { i, path ->
            val root = parts.xml(path)
            val paras = root?.descendants("p").orEmpty().map { p ->
                val sb = StringBuilder()
                fun walk(e: XmlElement) { for (c in e.elems()) when (c.l()) { "t" -> sb.append(c.directText()); "br" -> sb.append('\n'); else -> walk(c) } }
                walk(p); clip(sb.toString())
            }.filter { it.isNotBlank() }
            OfficePage("Slide ${i + 1}", paras.mapIndexed { n, t -> OfficeBlock.Para(t, if (n == 0) 1 else 0) })
        }
        warnings += "Slide text only, in file order: layout, images and speaker notes are not shown."
        return OfficeDocument(OfficeKind.PRESENTATION, pages, warnings)
    }

    // ---- OpenDocument ----------------------------------------------------------------------------

    private fun odf(parts: Parts, warnings: MutableList<String>, kind: OfficeKind): OfficeDocument {
        val root = parts.xml("content.xml") ?: throw OfficeException("content.xml is missing")
        val body = root.elems().firstOrNull { it.l() == "body" }?.elems()?.firstOrNull() ?: throw OfficeException("The document has no body")
        val doc = when (kind) {
            OfficeKind.DOCUMENT -> {
                val blocks = ArrayList<OfficeBlock>()
                odfBlocks(body, blocks)
                OfficeDocument(kind, listOf(OfficePage("Document", blocks)), warnings)
            }
            OfficeKind.SPREADSHEET -> {
                val pages = body.elems().filter { it.l() == "table" }.map { t -> OfficePage(t.attr("name") ?: "Sheet", listOf(odsTable(t, warnings))) }
                if (pages.isEmpty()) throw OfficeException("The spreadsheet has no sheets")
                OfficeDocument(kind, pages, warnings)
            }
            OfficeKind.PRESENTATION -> {
                val pages = body.elems().filter { it.l() == "page" }.mapIndexed { i, pg ->
                    val paras = (pg.descendants("p") + pg.descendants("h")).map { odfText(it) }.filter { it.isNotBlank() }
                    OfficePage(pg.attr("name") ?: "Slide ${i + 1}", paras.mapIndexed { n, t -> OfficeBlock.Para(t, if (n == 0) 1 else 0) })
                }
                if (pages.isEmpty()) throw OfficeException("The presentation has no slides")
                OfficeDocument(kind, pages, warnings)
            }
        }
        warnings += "Text and tables only: images and formatting are not shown."
        return doc
    }

    private fun odfText(e: XmlElement): String {
        val sb = StringBuilder()
        fun walk(x: XmlElement) {
            for (c in x.children) when (c) {
                is XmlText -> sb.append(c.text)
                is XmlCData -> sb.append(c.text)
                is XmlElement -> when (c.l()) {
                    "s" -> sb.append(" ".repeat((c.attr("c")?.toIntOrNull() ?: 1).coerceIn(1, 200)))
                    "tab" -> sb.append('\t')
                    "line-break" -> sb.append('\n')
                    else -> walk(c)
                }
                else -> {}
            }
        }
        walk(e)
        return clip(sb.toString())
    }

    private fun odfBlocks(container: XmlElement, out: MutableList<OfficeBlock>) {
        for (c in container.elems()) {
            if (out.size >= MAX_BLOCKS) return
            when (c.l()) {
                "h" -> out += OfficeBlock.Para(odfText(c), (c.attr("outline-level")?.toIntOrNull() ?: 1).coerceIn(1, 9))
                "p" -> out += OfficeBlock.Para(odfText(c))
                "list", "list-item", "section" -> odfBlocks(c, out)
                "table" -> out += odsTable(c, ArrayList(), limitRows = true)
            }
        }
    }

    private fun odsTable(t: XmlElement, warnings: MutableList<String>, limitRows: Boolean = false): OfficeBlock.Table {
        val rows = ArrayList<List<String>>()
        val numbers = ArrayList<Int>()
        var rowNo = 0
        var cut = false
        fun rowsOf(e: XmlElement): List<XmlElement> = e.elems().flatMap { if (it.l() == "table-row") listOf(it) else if (it.l().startsWith("table-row-group") || it.l() == "table-header-rows") rowsOf(it) else emptyList() }
        for (row in rowsOf(t)) {
            val rowRepeat = (row.attr("number-rows-repeated")?.toIntOrNull() ?: 1).coerceIn(1, 10)
            val cells = ArrayList<String>()
            for (c in row.elems().filter { it.l() == "table-cell" || it.l() == "covered-table-cell" }) {
                val times = (c.attr("number-columns-repeated")?.toIntOrNull() ?: 1).coerceIn(1, 50)
                val text = c.elems().filter { it.l() == "p" }.joinToString("\n") { odfText(it) }.ifEmpty { c.attr("value").orEmpty() }
                repeat(times) { if (cells.size < MAX_COLS) cells += text else cut = true }
            }
            while (cells.isNotEmpty() && cells.last().isEmpty()) cells.removeAt(cells.size - 1)
            repeat(rowRepeat) {
                rowNo++
                if (cells.isNotEmpty()) {
                    if (rows.size >= MAX_ROWS) cut = true else { rows += cells; numbers += rowNo }
                }
            }
        }
        if (cut) warnings += "A table is cut to $MAX_ROWS rows and $MAX_COLS columns"
        return OfficeBlock.Table(rows, if (limitRows) emptyList() else numbers)
    }
}
