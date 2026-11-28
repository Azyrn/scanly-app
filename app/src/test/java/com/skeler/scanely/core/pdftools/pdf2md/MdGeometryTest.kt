package com.skeler.scanely.core.pdftools.pdf2md

import com.skeler.scanely.core.pdfeditor.engine.PdfiumChar
import com.skeler.scanely.core.pdfeditor.engine.PdfiumPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MdGeometryTest {
    @Test
    fun narrowGutterKeepsConsecutiveLinesInTheirSourceColumn() {
        fun line(x: Float, y: Float): MdItem.Text {
            val span = MdSpan("one line of prose", false, false, false, null, false, x, x + 80f, 10f)
            return MdItem.Text(MdLine(listOf(span), x, y - 8f, x + 80f, y + 2f, y, 10f, false, false, -1))
        }
        val left = List(3) { line(12f, 50f + it * 12f) }
        val right = List(3) { line(96f, 50f + it * 12f) }
        assertEquals(left + right, MdOrder.order(left + right, false))
    }

    @Test
    fun narrowWordSpacesSetByTheFontRecoverAnUnmarkedGap() {
        val chars = listOf(
            glyph('a', 10f),
            glyph(' ', 15f),
            glyph('b', 16.3f),
            glyph(' ', 21.3f),
            glyph('c', 22.6f),
            glyph('d', 28.9f)
        )
        val layout = DocumentConverter.layout(PdfiumPage(100f, 100f, chars))
        assertEquals("a b c d", MdLines.lines(layout, emptyList()).single().text)
    }

    @Test
    fun oversizedInkSuppliesReadableTypeSizeAndInvisibleTextUsesANeutralFace() {
        val chars = listOf(glyph('a', 10f, size = 0.12f), glyph('b', 15.3f, size = 0.12f))
        val line = MdLines.lines(DocumentConverter.layout(PdfiumPage(100f, 100f, chars)), emptyList()).single()
        assertEquals("ab", line.text)
        assertTrue(line.sizePt > 5f)

        val hidden = listOf(glyph('a', 10f, flags = 4), glyph('b', 15f, flags = 4))
        val search = MdLines.lines(DocumentConverter.layout(PdfiumPage(100f, 100f, hidden)), emptyList())
        assertFalse(search.single().allMono)
    }

    private fun glyph(c: Char, x: Float, size: Float = 10f, flags: Int = 0): PdfiumChar =
        PdfiumChar(
            c.code, x, 50f, x, 48f, x + 5f, 55f, size, 1f, 0f, 0f, 1f, "Courier", 32,
            400, 0, flags, if (flags == 0) 0 else 3
        )
}
