package com.skeler.scanely.core.pdftools.pdf2md

import org.junit.Assert.assertEquals
import org.junit.Test

class MdFurnitureTest {
    private fun line(text: String, y: Float, x: Float = 60f, bold: Boolean = false, rotated: Boolean = false): MdLine {
        val right = x + if (rotated) 10f else 200f
        val span = MdSpan(text, bold, false, false, null, false, x, right, 10f)
        return MdLine(listOf(span), x, y, right, y + if (rotated) 90f else 10f, y + 9f, 10f, false, rotated, -1)
    }

    private fun remaining(vararg margin: MdLine, edgeText: Boolean = false): List<String> {
        val body = MdBlock.Text(0, List(8) { line("Body paragraph", 145f + 13f * it) }, null)
        val blocks = margin.mapTo(mutableListOf<MdBlock>()) { MdBlock.Text(0, listOf(it), null) }
        blocks += body
        val page = MdPageBlocks(0, 600f, 800f, blocks, false)
        MdFurniture.remove(listOf(page), edgeText)
        return blocks.filterIsInstance<MdBlock.Text>().filter { it !== body }.map { it.text }
    }

    @Test
    fun singlePageInvoiceKeepsItsLetterheadAndPaymentDetails() {
        val heading = "North Street Supplies"
        val footer = "Bank: Example Credit Union   IBAN: XX00 1234"
        assertEquals(listOf(heading, footer), remaining(line(heading, 20f), line(footer, 760f)))
    }

    @Test
    fun theRemoveHeadersAndFootersSwitchDropsAOnePageInvoicesLetterheadAndFooter() {
        val heading = "North Street Supplies"
        val footer = "Bank: Example Credit Union   IBAN: XX00 1234"
        val invoice = arrayOf(line(heading, 20f), line(footer, 760f))
        assertEquals(listOf(heading, footer), remaining(*invoice, edgeText = false))
        assertEquals(emptyList<String>(), remaining(*invoice, edgeText = true))
    }

    @Test
    fun singlePageExcerptDropsItsFolioAndRotatedDownloadStamp() {
        val stamp = line("Downloaded from the archive", 300f, x = 20f, rotated = true)
        assertEquals(emptyList<String>(), remaining(line("58", 758f), stamp))
    }

    @Test
    fun onlyStandaloneFolioFormsAreRemoved() {
        for (folio in listOf("Page 3", "3 of 12", "- 7 -", "xviii")) {
            assertEquals(folio, emptyList<String>(), remaining(line(folio, 750f)))
        }
        for (note in listOf("An essay on printing 57", "Page 1 of 1", "Civil")) {
            assertEquals(listOf(note), remaining(line(note, 750f)))
        }
    }

    @Test
    fun aWideGapBelowABodyParagraphDoesNotTurnItIntoAFooter() {
        val sentence = "The final paragraph explains how to apply for the next course"
        assertEquals(listOf(sentence), remaining(line(sentence, 711f)))
    }

    @Test
    fun onlyRecognizedStampsAtTheSideEdgeAreRemoved() {
        val stamp = line("arXiv:2401.12345v2", 300f, x = 20f, rotated = true)
        val label = line("Temperature", 300f, x = 20f, rotated = true)
        val interior = line("Downloaded from the archive", 300f, x = 200f, rotated = true)
        assertEquals(listOf(label.text, interior.text), remaining(stamp, label, interior))
    }
}
