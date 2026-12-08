package com.skeler.scanely.core.ai

import com.skeler.scanely.core.ai.custom.OwnSttDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscribeKeyTest {
    private val recording = "tx-abc123"
    private val xai = OwnSttDto("xai", "https://api.x.ai/v1/stt", "grok-voice-transcribe-2.0", "xai-SECRET-1")

    @Test fun `on Scanly credits a retry keeps the recording's key, so a paid transcript replays`() {
        assertEquals(recording, transcribeKey(recording, null))
    }

    @Test fun `changing the row to a key, another key or another model is a new request, not a replay`() {
        val onKey = transcribeKey(recording, xai)
        assertNotEquals(recording, onKey)
        assertEquals("a retry on the same key still replays", onKey, transcribeKey(recording, xai))
        assertNotEquals(onKey, transcribeKey(recording, xai.copy(key = "xai-SECRET-2")))
        assertNotEquals(onKey, transcribeKey(recording, xai.copy(model = "other")))
        assertNotEquals(onKey, transcribeKey("tx-other-recording", xai))
    }

    @Test fun `the key itself never appears in the idempotency header`() {
        val header = transcribeKey(recording, xai)
        assertFalse(header.contains("SECRET"))
        assertTrue(header.matches(Regex("own-[0-9a-f]{64}")))
    }
}
