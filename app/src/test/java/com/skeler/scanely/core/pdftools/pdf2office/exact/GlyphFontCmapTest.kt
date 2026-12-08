package com.skeler.scanely.core.pdftools.pdf2office.exact

import com.skeler.scanely.core.pdftools.pdf2office.exact.TrueTypeFixture.Glyph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** cmap subtables come from PDFs: hostile ones must cost bounded time, sane ones map as before. */
class GlyphFontCmapTest {

    private fun font(glyphs: Int, cmapTable: ByteArray): GlyphFont {
        val parsed = GlyphFont.parse(TrueTypeFixture.build(List(glyphs) { Glyph(null, 500) }, emptyMap(), cmapTable))
        assertNotNull(parsed)
        return parsed!!
    }

    @Test
    fun format12GroupsMapConsecutiveCodes() {
        val parsed = font(4, format12(listOf(intArrayOf(0x41, 0x43, 1))))
        assertEquals(mapOf(1 to listOf(0x41), 2 to listOf(0x42), 3 to listOf(0x43)), parsed.codePoints)
    }

    /** start - end overflowed Int, so the range guard passed and the loop ran ~2^32 times. */
    @Test(timeout = 5_000)
    fun format12GroupWhoseSpanOverflowsIsSkipped() {
        val parsed = font(4, format12(listOf(intArrayOf(Int.MIN_VALUE + 2, Int.MAX_VALUE, 1), intArrayOf(0x41, 0x41, 1))))
        assertEquals(mapOf(1 to listOf(0x41)), parsed.codePoints)
    }

    @Test(timeout = 5_000)
    fun manyFormat12GroupsOverTheWholeRangeStayBounded() {
        font(2_000, format12(List(60_000) { intArrayOf(0, 0x10FFFF, 1) }))
    }

    @Test(timeout = 5_000)
    fun manyFormat4SegmentsOverTheWholeRangeStayBounded() {
        font(2_000, format4(List(32_000) { intArrayOf(0, 0xFFFE, 1) }))
    }

    private fun format12(groups: List<IntArray>): ByteArray = cmap(bytes {
        writeShort(12); writeShort(0); writeInt(16 + 12 * groups.size); writeInt(0); writeInt(groups.size)
        groups.forEach { (start, end, glyph) -> writeInt(start); writeInt(end); writeInt(glyph) }
    }, encoding = 10)

    /** Segments of (start, end, delta) with no glyph-id array, plus the closing 0xFFFF segment. */
    private fun format4(segments: List<IntArray>): ByteArray {
        val all = segments + listOf(intArrayOf(0xFFFF, 0xFFFF, 1))
        return cmap(bytes {
            writeShort(4); writeShort(16 + 8 * all.size); writeShort(0); writeShort(all.size * 2)
            repeat(3) { writeShort(0) }
            all.forEach { writeShort(it[1]) }
            writeShort(0)
            all.forEach { writeShort(it[0]) }
            all.forEach { writeShort(it[2]) }
            all.forEach { _ -> writeShort(0) }
        }, encoding = 1)
    }

    private fun cmap(subtable: ByteArray, encoding: Int): ByteArray = bytes {
        writeShort(0); writeShort(1); writeShort(3); writeShort(encoding); writeInt(12); write(subtable)
    }

    private fun bytes(block: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).block() }.toByteArray()
}
