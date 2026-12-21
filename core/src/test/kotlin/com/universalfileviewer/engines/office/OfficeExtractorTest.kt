package com.universalfileviewer.engines.office

import com.universalfileviewer.core.fileaccess.InMemoryByteSource
import com.universalfileviewer.core.fileaccess.SafeByteReader
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OfficeExtractorTest {
    private fun pkg(vararg parts: Pair<String, String>): SafeByteReader {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z -> for ((n, c) in parts) { z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() } }
        return SafeByteReader(InMemoryByteSource(bos.toByteArray()))
    }

    @Test fun docxParagraphsHeadingsAndTables() {
        val xml = """<w:document xmlns:w="x"><w:body>
            <w:p><w:pPr><w:pStyle w:val="Heading2"/></w:pPr><w:r><w:t>Title</w:t></w:r></w:p>
            <w:p><w:r><w:t>Hello</w:t><w:tab/><w:t>world</w:t></w:r></w:p>
            <w:tbl><w:tr><w:tc><w:p><w:r><w:t>A</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>B</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
            </w:body></w:document>"""
        val d = OfficeExtractor.extract(pkg("word/document.xml" to xml), "docx")
        val b = d.pages.single().blocks
        assertEquals(2, (b[0] as OfficeBlock.Para).heading)
        assertEquals("Hello\tworld", (b[1] as OfficeBlock.Para).text)
        assertEquals(listOf(listOf("A", "B")), (b[2] as OfficeBlock.Table).rows)
    }

    @Test fun xlsxSharedStringsNumbersAndGaps() {
        val wb = """<workbook xmlns:r="r"><sheets><sheet name="Data" sheetId="1" r:id="rId1"/></sheets></workbook>"""
        val rels = """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>"""
        val ss = """<sst><si><t>Name</t></si><si><r><t>Al</t></r><r><t>ice</t></r></si></sst>"""
        val sheet = """<worksheet><sheetData>
            <row r="1"><c r="A1" t="s"><v>0</v></c><c r="C1"><v>42</v></c></row>
            <row r="3"><c r="A3" t="s"><v>1</v></c><c r="B3" t="b"><v>1</v></c></row></sheetData></worksheet>"""
        val d = OfficeExtractor.extract(pkg("xl/workbook.xml" to wb, "xl/_rels/workbook.xml.rels" to rels, "xl/sharedStrings.xml" to ss, "xl/worksheets/sheet1.xml" to sheet), "xlsx")
        assertEquals("Data", d.pages.single().title)
        val t = d.pages.single().blocks.single() as OfficeBlock.Table
        assertEquals(listOf(listOf("Name", "", "42"), listOf("Alice", "TRUE")), t.rows)
        assertEquals(listOf(1, 3), t.rowNumbers)
    }

    @Test fun pptxSlidesInNumericOrder() {
        fun slide(t: String) = """<p:sld xmlns:p="p" xmlns:a="a"><a:p><a:r><a:t>$t</a:t></a:r></a:p></p:sld>"""
        val d = OfficeExtractor.extract(pkg("ppt/slides/slide10.xml" to slide("ten"), "ppt/slides/slide2.xml" to slide("two")), "pptx")
        assertEquals(listOf("two", "ten"), d.pages.map { (it.blocks.single() as OfficeBlock.Para).text })
    }

    @Test fun odtHeadingAndParagraph() {
        val xml = """<office:document-content xmlns:office="o" xmlns:text="t"><office:body><office:text>
            <text:h text:outline-level="1">Head</text:h><text:p>a<text:s text:c="2"/>b</text:p></office:text></office:body></office:document-content>"""
        val b = OfficeExtractor.extract(pkg("content.xml" to xml), "odt").pages.single().blocks
        assertEquals("Head", (b[0] as OfficeBlock.Para).text)
        assertEquals("a  b", (b[1] as OfficeBlock.Para).text)
    }

    @Test fun odsRowsAndRepeatedCells() {
        val xml = """<office:document-content xmlns:office="o" xmlns:table="t" xmlns:text="x"><office:body><office:spreadsheet>
            <table:table table:name="S"><table:table-row><table:table-cell table:number-columns-repeated="2"><text:p>x</text:p></table:table-cell></table:table-row></table:table>
            </office:spreadsheet></office:body></office:document-content>"""
        val t = OfficeExtractor.extract(pkg("content.xml" to xml), "ods").pages.single().blocks.single() as OfficeBlock.Table
        assertEquals(listOf(listOf("x", "x")), t.rows)
    }

    @Test fun damagedPackagesFailWithOfficeException() {
        try { OfficeExtractor.extract(pkg("word/document.xml" to "<w:document><w:body>"), "docx"); fail() }
        catch (e: OfficeException) { assertTrue(e.message!!.isNotEmpty()) }
        try { OfficeExtractor.extract(pkg("other.txt" to "x"), "docx"); fail() }
        catch (e: OfficeException) { assertTrue(e.message!!.contains("missing")) }
    }
}
