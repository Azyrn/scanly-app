package com.skeler.scanely.core.transcribe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A WAV's length from its own bytes. Streaming writers (live recorders, ffmpeg to a pipe) cannot know
 * the length up front and leave a placeholder data size: 0, 0xFFFFFFFF, or 0x7FFFFFFF as in the
 * test recordings, which Android's MediaExtractor took at face value as 18:38:28 for 12 seconds.
 */
class WavDurationTest {
    /** 16 kHz mono 16-bit PCM: 32,000 bytes a second, with [declared] as the data chunk's size. */
    private fun header(declared: Long, riff: String = "RIFF", extraChunk: Boolean = false): ByteArray {
        val buffer = ByteBuffer.allocate(if (extraChunk) 70 else 44).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(riff.toByteArray()).putInt(-1).put("WAVE".toByteArray())
        buffer.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(16_000).putInt(32_000)
            .putShort(2).putShort(16)
        if (extraChunk) buffer.put("LIST".toByteArray()).putInt(18).put(ByteArray(18))
        buffer.put("data".toByteArray()).putInt(declared.toInt())
        return buffer.array()
    }

    @Test fun `a placeholder data size is measured by the bytes actually in the file`() {
        // .testdata/stt/2.wav: 393,734 bytes, data size 0x7FFFFFFF.
        assertEquals(12_302L, WavDuration.durationMs(header(0x7FFFFFFFL), fileSize = 393_734))
    }

    @Test fun `zero and all-ones placeholders are measured the same way`() {
        assertEquals(10_000L, WavDuration.durationMs(header(0L), fileSize = 44 + 320_000L))
        assertEquals(10_000L, WavDuration.durationMs(header(0xFFFFFFFFL), fileSize = 44 + 320_000L))
        assertEquals(10_000L, WavDuration.durationMs(header(0xFFFFFFFFL, riff = "RF64"), fileSize = 44 + 320_000L))
    }

    @Test fun `an honest size is kept, past chunks the reader skips`() {
        assertEquals(5_000L, WavDuration.durationMs(header(160_000L, extraChunk = true), fileSize = 70 + 160_000L + 2))
    }

    @Test fun `anything that is not a readable WAV header is left to the platform`() {
        assertNull(WavDuration.durationMs("ID3 not a wav at all, just bytes".toByteArray(), fileSize = 1000))
        assertNull(WavDuration.durationMs(header(100L).copyOf(30), fileSize = 1000))
    }
}
