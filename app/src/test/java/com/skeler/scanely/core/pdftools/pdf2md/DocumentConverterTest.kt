package com.skeler.scanely.core.pdftools.pdf2md

import com.skeler.scanely.core.pdfeditor.engine.PdfStructure
import com.skeler.scanely.core.pdfeditor.engine.PdfiumLink
import com.skeler.scanely.core.pdfeditor.engine.PdfiumRule
import com.skeler.scanely.core.pdftools.pdf2office.LayoutBox
import com.skeler.scanely.core.pdftools.pdf2office.exact.Block
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactLayout
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactPageLayout
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactTable
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactTableCell
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactTableRow
import com.skeler.scanely.core.pdftools.pdf2office.exact.OfficeFamily
import com.skeler.scanely.core.pdftools.pdf2office.exact.Segment
import com.skeler.scanely.core.pdftools.pdf2office.exact.TextStyle
import com.skeler.scanely.core.pdftools.pdf2office.exact.Token
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pages built from segments as ExactLayout returns them; each test checks the written document. */
class DocumentConverterTest {

    private val height = 842f

    /** One line at [x] on baseline [top] points from the page's top, words 0.5 em per letter, one space apart. */
    private fun line(
        text: String,
        top: Float,
        x: Float = 72f,
        size: Float = 10f,
        bold: Boolean = false,
        mono: Boolean = false,
        mcid: Int = -1
    ): Segment {
        val family = if (mono) OfficeFamily.COURIER else OfficeFamily.ARIAL
        val style = TextStyle(family, arabic = false, bold = bold, italic = false, sizePt = size, argb = 0)
        var u = x
        val tokens = text.split(' ').mapIndexed { i, word ->
            if (i > 0) u += size * SPACE
            val token = Token(word, style, u, u + word.length * size * LETTER, i > 0, 0f, mcid = mcid)
            u += word.length * size * LETTER
            token
        }
        return Segment(tokens, height - top, size, false, 0)
    }

    private fun page(vararg lines: Segment): ExactPageLayout =
        ExactPageLayout(595f, height, lines.map { ExactLayout.block(listOf(it)) })

    private fun convert(
        vararg pages: ExactPageLayout,
        format: DocumentFormat = DocumentFormat.MARKDOWN,
        links: List<PdfiumLink> = emptyList()
    ): String {
        val converter = DocumentConverter()
        pages.forEach { converter.add(MdPage(it, links)) }
        return StringBuilder().also { converter.finish(it, format, "doc") }.toString()
    }

    /** A paragraph of [n] lines from [top], 13 pt apart. */
    private fun paragraph(
        top: Float,
        n: Int,
        x: Float = 72f,
        words: String = "body text runs on across the whole line of this column"
    ): Array<Segment> =
        Array(n) { line(words, top + it * PITCH, x) }

    @Test
    fun headingsParagraphsAndListsKeepTheirStructure() {
        val md = convert(
            page(
                line("Annual report", 80f, size = 20f, bold = true),
                *paragraph(110f, 3),
                line("Scope", 170f, size = 15f, bold = true),
                line("•", 195f, x = 80f), line("first item", 195f, x = 92f),
                line("•", 208f, x = 80f), line("second item", 208f, x = 92f),
                line("◦", 221f, x = 100f), line("nested item", 221f, x = 112f)
            )
        )
        val expected = "# Annual report\n\n" +
            List(3) { "body text runs on across the whole line of this column" }.joinToString(" ") + "\n\n" +
            "## Scope\n\n- first item\n- second item\n  - nested item\n"
        assertEquals(expected, md)
    }

    @Test
    fun aWordSplitAtALineEndIsJoinedAndACompoundKeepsItsHyphen() {
        // "conversion" and "well-known" appear whole elsewhere: the first split drops its hyphen, the second keeps it.
        val split = convert(
            page(
                line("a long line about the conver-", 100f),
                line("sion of a well-known and well-", 113f),
                line("known thing, conversion again here", 126f)
            )
        )
        assertEquals(
            "a long line about the conversion of a well-known and well-known thing, conversion again here\n",
            split
        )
    }

    @Test
    fun twoColumnsReadColumnByColumn() {
        val left = paragraph(100f, 4, words = "left column text fills its own width") + line("end.", 152f)
        val right = paragraph(100f, 4, x = 320f, words = "right column text fills its own width")
        val md = convert(page(*left, *right))
        val parts = md.trim().split("\n\n")
        assertEquals(md, 2, parts.size)
        assertTrue(md, parts[0].startsWith("left") && !parts[0].contains("right"))
        assertTrue(parts[1].startsWith("right"))
    }

    @Test
    fun taggedInvoiceBodyDoesNotHideItsUntaggedLetterheadAndFooter() {
        val heading = "North Street Supplies"
        val payment = "Bank: Example Credit Union IBAN: XX00 1234"
        val body = List(8) {
            line("The invoiced quantity and unit price appear on this line.", 150f + 13f * it, mcid = 0)
        }
        val blocks = (listOf(line(heading, 25f)) + body + line(payment, 807f)).map { ExactLayout.block(listOf(it)) }
        val tags = PdfStructure(arrayOf("P"), intArrayOf(-1), arrayOf(intArrayOf(0))).page(0)
        val invoice = ExactPageLayout(595f, height, blocks, tags = tags)
        val md = convert(invoice)
        assertTrue(md, heading in md && payment in md)
        val multi = convert(invoice, page(line("Second page", 200f)))
        assertTrue(multi, heading !in multi && payment !in multi)
    }

    @Test
    fun aRunningFooterOnEveryPageIsLeftOut() {
        val pages = (1..4).map { n ->
            page(*paragraph(100f, 3), line("Company confidential page $n", 810f, size = 8f))
        }
        val md = convert(*pages.toTypedArray())
        assertTrue(!md.contains("confidential"))
    }

    @Test
    fun codeKeepsItsIndentation() {
        val md = convert(
            page(
                *paragraph(100f, 2),
                line("def f(x):", 150f, mono = true),
                line("return x", 163f, x = 72f + 4 * 10f * LETTER, mono = true)
            )
        )
        assertTrue(md, md.endsWith("```\ndef f(x):\n    return x\n```\n"))
    }

    @Test
    fun markdownSyntaxInTheTextIsEscaped() {
        val md = convert(page(line("# not a heading and *not* emphasis", 100f)))
        assertEquals("\\# not a heading and \\*not\\* emphasis\n", md)
    }

    @Test
    fun bracketedReferencesKeepTheirCitedLabels() {
        val md = convert(page(line("[31] First reference.", 210f), line("[34] Next reference.", 224f)))
        assertTrue(md, "[31] First reference." in md && "[34] Next reference." in md)
    }

    @Test
    fun horizontalRulesLeaveColumnBoundariesToTheText() {
        val rows = listOf("Red", "Green", "Blue").mapIndexed { i, label ->
            val y = 200f + 14f * i
            val cell = ExactTableCell(listOf(line(label, y), line(i.toString(), y, x = 180f)))
            ExactTableRow(listOf(cell), LayoutBox(70f, y - 10f, 200f, y + 4f), 10f)
        }
        val table = ExactTable(rows, listOf(130f), LayoutBox(70f, 190f, 200f, 232f), 10f)
        val layout = ExactPageLayout(595f, height, emptyList(), tables = listOf(table))
        val rule = PdfiumRule(70f, height - 191f, 200f, height - 190f)
        val converter = DocumentConverter()
        converter.add(MdPage(layout, rules = listOf(rule)))
        val md = StringBuilder().also { converter.finish(it, DocumentFormat.MARKDOWN, "doc") }.toString()
        assertTrue(md, "| Green | 1 |" in md)
    }

    @Test
    fun wrappedLabelWithTwoAnnotationRectanglesIsOneLink() {
        val url = "https://example.org/guide"
        val lines = listOf(line("read the complete", 100f), line("field guide", 113f))
        val links = listOf(100f, 113f).map { top ->
            PdfiumLink(70f, height - top - 3f, 180f, height - top + 10f, url)
        }
        assertTrue(
            convert(page(*lines.toTypedArray()), links = links).contains("[read the complete field guide]($url)")
        )
    }

    @Test
    fun linksComeFromTheirAnnotations() {
        val link = PdfiumLink(100f, height - 105f, 140f, height - 95f, "https://example.org/a")
        val md = convert(page(line("see the guide here", 100f, x = 72f)), links = listOf(link))
        assertTrue(md, md.contains("[the guide](https://example.org/a)") || md.contains("(https://example.org/a)"))
    }

    @Test
    fun htmlHasTheSameStructure() {
        val html = convert(
            page(
                line("Title here", 80f, size = 20f, bold = true),
                line("1.", 120f, x = 80f),
                line("one", 120f, x = 92f),
                line("2.", 133f, x = 80f),
                line("two & more", 133f, x = 92f)
            ),
            format = DocumentFormat.HTML
        )
        assertTrue(html, html.contains("<h1 id=\"title-here\">Title here</h1>"))
        assertTrue(html, html.contains("<ol>\n<li>one</li>\n<li>two &amp; more</li>\n</ol>"))
        assertTrue(html.startsWith("<!doctype html>"))
    }

    @Test
    fun blocksAreSegmentsOfOneLine() {
        // Guard for the helper: ExactLayout.block keeps a one-line block as given.
        val block: Block = ExactLayout.block(listOf(line("x", 100f)))
        assertEquals(1, block.lines.size)
    }

    private companion object {
        const val LETTER = 0.5f
        const val SPACE = 0.28f
        const val PITCH = 13f
    }
}
