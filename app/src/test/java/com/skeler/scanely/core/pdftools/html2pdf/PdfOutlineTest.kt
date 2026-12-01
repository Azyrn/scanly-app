package com.skeler.scanely.core.pdftools.html2pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PdfOutlineTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun placesHeadingsInOrderIgnoringCaseAndSpaces() {
        val headings = listOf(
            OutlineHeading(1, "Intro"),
            OutlineHeading(2, "Hidden in print"),
            OutlineHeading(1, "Chapter  Two"),
            OutlineHeading(2, "Intro")
        )
        val pages = listOf("INTRO\nbody", "more", "chapter two\nintro again")
        val placed = PdfOutline.place(headings, pages)
        assertEquals(listOf(0, 2, 2), placed.map { it.page })
        assertEquals(listOf("Intro", "Chapter  Two", "Intro"), placed.map { it.title })
    }

    @Test
    fun aTableOfContentsDoesNotCaptureTheHeading() {
        val headings = listOf(OutlineHeading(1, "Contents", 0.0), OutlineHeading(1, "Two", 0.8))
        val pages = listOf("Contents\nOne 2\nTwo 5", "One", "x", "y", "Two")
        assertEquals(listOf(0, 4), PdfOutline.place(headings, pages).map { it.page })
    }

    @Test
    fun appendsOutlineAsIncrementalUpdate() {
        val file = tmp.newFile("a.pdf")
        file.writeBytes(minimalPdf())
        val before = file.readBytes()
        val ok = PdfOutline.write(
            file,
            listOf(OutlineEntry(1, "Été", 0), OutlineEntry(2, "Sub", 1), OutlineEntry(1, "B", 1))
        )
        assertTrue(ok)
        val after = file.readBytes()
        assertTrue(after.copyOfRange(0, before.size).contentEquals(before))
        val text = String(after, Charsets.ISO_8859_1)
        assertTrue(text.contains("/Outlines 5 0 R /PageMode /UseOutlines>>"))
        assertTrue(text.contains("<FEFF00C9007400E9>"))
        assertTrue(text.contains("/Dest [4 0 R /XYZ null null null]"))
        System.getProperty("outline.out")?.let { java.io.File(it).writeBytes(after) }
        assertTrue(text.trimEnd().endsWith("%%EOF"))
        // A second run finds an outline already there and leaves the file alone.
        assertFalse(PdfOutline.write(file, listOf(OutlineEntry(1, "x", 0))))
    }

    private fun minimalPdf(): ByteArray {
        val objs = listOf(
            "<</Type /Catalog\n/Pages 2 0 R>>",
            "<</Type /Pages\n/Count 2\n/Kids [3 0 R 4 0 R]>>",
            "<</Type /Page\n/Parent 2 0 R\n/MediaBox [0 0 612 792]>>",
            "<</Type /Page\n/Parent 2 0 R\n/MediaBox [0 0 612 792]>>"
        )
        val sb = StringBuilder("%PDF-1.4\n")
        val offsets = ArrayList<Int>()
        objs.forEachIndexed { i, o ->
            offsets += sb.length
            sb.append("${i + 1} 0 obj\n$o\nendobj\n")
        }
        val xref = sb.length
        sb.append("xref\n0 5\n0000000000 65535 f \n")
        offsets.forEach { sb.append("%010d 00000 n \n".format(it)) }
        sb.append("trailer\n<</Size 5\n/Root 1 0 R>>\nstartxref\n$xref\n%%EOF")
        return sb.toString().toByteArray(Charsets.ISO_8859_1)
    }

    @Test
    fun aHyphenatedLineStillMatches() {
        val placed = PdfOutline.place(listOf(OutlineHeading(1, "nulla pariatur.", 0.9)), listOf("nulla pariatur.", "x", "nulla pa-\nriatur."))
        assertEquals(listOf(2), placed.map { it.page })
    }
}
