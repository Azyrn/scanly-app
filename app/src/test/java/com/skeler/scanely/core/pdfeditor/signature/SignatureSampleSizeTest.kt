package com.skeler.scanely.core.pdfeditor.signature

import org.junit.Assert.assertEquals
import org.junit.Test

class SignatureSampleSizeTest {
    @Test
    fun `camera pages are subsampled but never below the extractor's working size`() {
        assertEquals(2, SignatureExtractor.sampleSizeFor(4000, 3000)) // 2000 px longest
        assertEquals(4, SignatureExtractor.sampleSizeFor(6000, 8000)) // 2000 px longest
        assertEquals(2, SignatureExtractor.sampleSizeFor(2800, 100)) // exactly 1400
        assertEquals(1, SignatureExtractor.sampleSizeFor(2799, 100))
    }

    @Test
    fun `small and unknown images decode as they are`() {
        assertEquals(1, SignatureExtractor.sampleSizeFor(800, 600))
        assertEquals(1, SignatureExtractor.sampleSizeFor(-1, -1))
    }
}
