package com.skeler.scanely.core.transcribe

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A WAV (or RF64) file's length from its header and its size on disk, the way the Worker measures it
 * (worker/src/audio.ts `wav`), so the phone and the server agree on what a recording costs and allows.
 *
 * Streaming writers cannot know the length when they write the header and leave a placeholder data
 * size: 0, 0xFFFFFFFF (always, in RF64), or 0x7FFFFFFF. Android's MediaExtractor takes it at face
 * value, so 12 seconds read as 18:38:28 and was refused as longer than the plan allows. Whenever the
 * declared size is a placeholder or more than the file holds, the bytes actually present are counted.
 */
internal object WavDuration {

    /** How much of the file's start [durationMs] needs: the header, and chunks before `data`. */
    const val HEAD_BYTES = 64 * 1024

    /** The length in milliseconds, or null when [head] is not a WAV header this can read. */
    fun durationMs(head: ByteArray, fileSize: Long): Long? {
        if (!isWave(head)) return null
        val bytes = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        var byteRate = 0L
        var offset = RIFF_HEADER
        while (offset + CHUNK_HEADER <= head.size) {
            val id = ascii(head, offset)
            val size = bytes.getInt(offset + ID).toLong() and UINT_MASK
            val body = offset + CHUNK_HEADER
            if (id == "data") return dataMs(size, fileSize - body, byteRate)
            if (id == "fmt " && body + FMT_BYTE_RATE + ID <= head.size) {
                byteRate = bytes.getInt(body + FMT_BYTE_RATE).toLong() and UINT_MASK
            }
            offset = (body + size + (size and 1)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        return null
    }

    private fun isWave(head: ByteArray): Boolean =
        head.size >= RIFF_HEADER && ascii(head, 0) in setOf("RIFF", "RF64") && ascii(head, WAVE_AT) == "WAVE"

    /** A placeholder size (0, all ones) or one larger than the file counts the bytes [present] instead. */
    private fun dataMs(declared: Long, present: Long, byteRate: Long): Long? {
        if (byteRate <= 0) return null
        val available = present.coerceAtLeast(0)
        val data = if (declared == 0L || declared == UINT_MASK || declared > available) available else declared
        return data * MS_PER_SECOND / byteRate
    }

    private fun ascii(bytes: ByteArray, at: Int): String = bytes.copyOfRange(at, at + ID).decodeToString()

    private const val ID = 4
    private const val WAVE_AT = 8
    private const val RIFF_HEADER = 12
    private const val CHUNK_HEADER = 8
    private const val FMT_BYTE_RATE = 8
    private const val UINT_MASK = 0xFFFFFFFFL
    private const val MS_PER_SECOND = 1000L
}
