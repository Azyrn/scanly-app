package com.skeler.scanely.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TableRowsCacheTest {
    private val table = "| Item | Qty |\n| --- | --- |\n| Tiles | 4 |"

    @Test
    fun `the CSV export reuses the rows availability parsed for the same content`() {
        val shown = ExportContent(table, isMarkdown = true)
        val forAvailability = tableRows(shown)
        val forExport = tableRows(ExportContent(table, isMarkdown = true))
        assertSame(forAvailability, forExport)
        assertEquals(listOf(listOf("Item", "Qty"), listOf("Tiles", "4")), forExport)
    }

    @Test
    fun `changed content is parsed again`() {
        val before = tableRows(ExportContent(table, isMarkdown = true))
        val after = tableRows(ExportContent("$table\n| Grout | 2 |", isMarkdown = true))
        assertNotSame(before, after)
        assertEquals(listOf("Grout", "2"), after.last())
        // The flag and the table source are part of the key too.
        assertNotSame(after, tableRows(ExportContent("$table\n| Grout | 2 |", isMarkdown = false)))
    }

    @Test
    fun `structured table source still wins and plain text still disables CSV`() {
        val structured = ExportContent("Item Qty\nTiles 4", tableSource = table)
        assertEquals(listOf("Tiles", "4"), tableRows(structured).last())
        assertTrue(unavailableFormats(structured).isEmpty())
        assertEquals(setOf(TextExportFormat.CSV), unavailableFormats(ExportContent("just a sentence")))
    }
}
