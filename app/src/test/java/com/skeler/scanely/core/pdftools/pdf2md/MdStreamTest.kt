package com.skeler.scanely.core.pdftools.pdf2md

import com.skeler.scanely.core.pdftools.pdf2office.LayoutBox
import org.junit.Assert.assertEquals
import org.junit.Test

class MdStreamTest {
    private fun span(text: String, x: Float, width: Float) =
        MdSpan(text, false, false, false, null, true, x, x + width, 10f)

    private fun line(y: Float, vararg spans: MdSpan) =
        MdLine(spans.toList(), spans.first().x0, y - 8, spans.last().x1, y + 2, y, 10f, false, false, -1)

    @Test
    fun regionStopsAtTheLastCellInsideAMixedLine() {
        val lines = listOf("Red", "Blue", "Green").mapIndexed { i, name ->
            line(20f + i * 12f, span(name, 10f, 25f), span(i.toString(), 60f, 5f), span("Article", 110f, 50f))
        }
        val found = requireNotNull(MdStream.region(lines, LayoutBox(0f, 0f, 90f, 60f)))
        assertEquals(listOf("Blue", "1"), found.table.rowTexts(1))
        assertEquals(listOf("Article", "Article", "Article"), found.outside.map { it.text })
    }

    @Test
    fun columnsOfWrappedProseDoNotFormAStreamTable() {
        val lines = listOf("The article", "continues on", "another line", "and finishes").mapIndexed { i, text ->
            line(20f + i * 12f, span(text, 10f, 48f), span(text, 100f, 48f))
        }
        assertEquals(emptyList<MdStream.Found>(), MdStream.find(lines))
    }

    @Test
    fun sidewaysCellsUseTheBaselineOfTheirText() {
        fun turned(text: String, x: Float, y: Float) =
            MdLine(
                listOf(span(text, y, 16f)), x - 8, 200f - y - 16, x + 2, 200f - y, 200f - y,
                10f, false, true, -1, 90
            )
        val lines = listOf("A", "B", "C").flatMapIndexed { i, label ->
            listOf(turned(label, 20f + 12 * i, 20f), turned(i.toString(), 20f + 12 * i, 80f))
        }
        val found = requireNotNull(MdStream.region(lines, LayoutBox(0f, 0f, 60f, 200f)))
        assertEquals(listOf("C", "2"), found.table.rowTexts(2))
    }

    private fun row(y: Float, vararg cells: Pair<String, Float>) =
        line(y, *cells.map { (text, x) -> span(text, x, text.length * 5f) }.toTypedArray())

    @Test
    fun anEmptyCellKeepsTheNextValueInItsOwnColumn() {
        val lines = listOf(
            row(20f, "Item" to 10f, "Q1" to 100f, "Q2" to 160f),
            row(32f, "Alpha" to 10f, "1" to 100f, "2" to 160f),
            row(44f, "Beta" to 10f, "4" to 160f),
            row(56f, "Gamma" to 10f, "5" to 100f, "6" to 160f),
            row(68f, "Delta" to 10f, "7" to 100f, "8" to 160f)
        )
        val table = MdStream.find(lines).single().table
        assertEquals(3, table.columns)
        assertEquals(listOf("Beta", "", "4"), table.rowTexts(2))
    }

    @Test
    fun aHeaderOverTwoColumnsBecomesOneSpanningCell() {
        val lines = listOf(
            row(20f, "Region" to 10f, "Sales 2024" to 115f),
            row(32f, "Name" to 10f, "Q1" to 100f, "Q2" to 160f),
            row(44f, "North" to 10f, "1" to 100f, "2" to 160f),
            row(56f, "South" to 10f, "3" to 100f, "4" to 160f),
            row(68f, "East" to 10f, "5" to 100f, "6" to 160f)
        )
        val table = MdStream.find(lines).single().table
        assertEquals(3, table.columns)
        assertEquals(listOf(1, 2), table.rows.first().map { it.colSpan })
        assertEquals(listOf("Region", "Sales 2024"), table.rowTexts(0))
    }

    @Test
    fun fullWidthNotesDoNotCancelTheColumnsOfTheRowsAroundThem() {
        val note = "Figures in thousands of euros"
        val lines = listOf(
            row(20f, "Item" to 10f, "Q1" to 100f, "Q2" to 160f),
            row(32f, "Alpha" to 10f, "1" to 100f, "2" to 160f),
            row(44f, note to 10f),
            row(56f, "Beta" to 10f, "3" to 100f, "4" to 160f),
            row(68f, note to 10f),
            row(80f, "Gamma" to 10f, "5" to 100f, "6" to 160f)
        )
        val table = MdStream.find(lines).single().table
        assertEquals(3, table.columns)
        assertEquals(listOf(3), table.rows[2].map { it.colSpan })
        assertEquals(listOf("Beta", "3", "4"), table.rowTexts(3))
    }
}
