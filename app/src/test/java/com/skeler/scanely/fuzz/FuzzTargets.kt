package com.skeler.scanely.fuzz

import com.skeler.scanely.core.pdftools.html2pdf.ArchiveLimits
import com.skeler.scanely.core.pdftools.html2pdf.HtmlInputException
import com.skeler.scanely.core.pdftools.html2pdf.MhtmlReader
import com.skeler.scanely.core.pdftools.html2pdf.SafeUnzip
import com.skeler.scanely.core.pdftools.organize.PageRanges
import com.skeler.scanely.core.pdftools.pdf2office.exact.GlyphFont
import com.skeler.scanely.core.pdftools.pdf2office.exact.ListLabel
import com.skeler.scanely.core.text.MarkdownParser
import java.io.File
import java.nio.file.Files

/*
 * Jazzer entry points (scripts/fuzz.sh) for parsers that read input the app does not control:
 * model output, fonts inside PDFs, user archives. BarcodeContentParser is left out: it calls
 * android.net.Uri, which the JVM's android.jar stubs only throw from. The byte[] signature keeps
 * Jazzer's API off the build. Anything that escapes a target is a finding: the parsers promise to
 * either succeed or raise their own refusal type, and never to write outside their folder.
 */

private fun text(data: ByteArray) = String(data, Charsets.UTF_8)

object MarkdownFuzz {
    @JvmStatic
    fun fuzzerTestOneInput(data: ByteArray) {
        val source = text(data)
        MarkdownParser.looksLikeMarkdown(source)
        MarkdownParser.parse(source)
        MarkdownParser.unwrapAddedFence(source.take(source.length / 2), source.drop(source.length / 2))
    }
}

object PageRangesFuzz {
    @JvmStatic
    fun fuzzerTestOneInput(data: ByteArray) {
        if (data.size < 2) return
        val pages = ((data[0].toInt() and 0xff) shl 8 or (data[1].toInt() and 0xff)) + 1
        PageRanges.parse(String(data, 2, data.size - 2, Charsets.UTF_8), pages)
    }
}

object GlyphFontFuzz {
    @JvmStatic
    fun fuzzerTestOneInput(data: ByteArray) {
        GlyphFont.parse(data)
    }
}

object ListLabelFuzz {
    @JvmStatic
    fun fuzzerTestOneInput(data: ByteArray) {
        val half = data.size / 2
        val first = ListLabel.parse(String(data, 0, half, Charsets.UTF_8))
        ListLabel.parse(String(data, half, data.size - half, Charsets.UTF_8), first)
    }
}

/** Archive readers: refusals are fine; a file outside the target folder is not. */
private inline fun inSandbox(data: ByteArray, read: (input: File, into: File) -> Unit) {
    val root = Files.createTempDirectory("fuzz").toFile()
    try {
        val input = File(root, "input").apply { writeBytes(data) }
        val into = File(root, "out")
        try {
            read(input, into)
        } catch (_: HtmlInputException) {
            // the reader's own refusal
        }
        val escaped = root.walk().filter { it != root && it != input && it != into }
            .map { it.canonicalFile }
            .firstOrNull { !it.path.startsWith(into.canonicalPath + File.separator) }
        check(escaped == null) { "wrote outside its folder: $escaped" }
    } finally {
        root.deleteRecursively()
    }
}

private val SMALL = ArchiveLimits(maxEntries = 64, maxTotalBytes = 1L shl 20, maxEntryBytes = 1L shl 18)

object SafeUnzipFuzz {
    @JvmStatic
    fun fuzzerTestOneInput(data: ByteArray) = inSandbox(data) { input, into -> SafeUnzip.extract(input, into, SMALL) }
}

object MhtmlFuzz {
    @JvmStatic
    fun fuzzerTestOneInput(data: ByteArray) = inSandbox(data) { input, into -> MhtmlReader.read(input, into, SMALL) }
}
