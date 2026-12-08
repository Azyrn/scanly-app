package com.skeler.scanely.core.pdftools.html2pdf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Reading what the user picked: zips (and their traps), MHTML archives, single pages, pasted markup. */
class HtmlInputsTest {

    @get:Rule val folder = TemporaryFolder()

    private fun zip(vararg entries: Pair<String, ByteArray>): File {
        val file = folder.newFile("in-${System.nanoTime()}.zip")
        ZipOutputStream(file.outputStream()).use { out ->
            for ((name, bytes) in entries) {
                out.putNextEntry(ZipEntry(name))
                out.write(bytes)
                out.closeEntry()
            }
        }
        return file
    }

    @Test
    fun `zip entries that would land outside the folder are refused`() {
        for (name in listOf("../evil.html", "a/../../evil.html", "/etc/evil.html", "C:/evil.html", "..\\evil.html")) {
            val archive = zip(name to "x".toByteArray())
            assertThrows(name, HtmlInputException::class.java) {
                SafeUnzip.extract(archive, folder.newFolder())
            }
        }
    }

    @Test
    fun `an entry over its byte cap stops the unpacking whatever its header claims`() {
        val archive = zip("index.html" to ByteArray(10_000))
        assertThrows(HtmlInputException::class.java) {
            SafeUnzip.extract(archive, folder.newFolder(), ArchiveLimits(maxEntryBytes = 1_000))
        }
        val many = zip(*(1..5).map { "p$it.html" to "x".toByteArray() }.toTypedArray())
        assertThrows(HtmlInputException::class.java) {
            SafeUnzip.extract(many, folder.newFolder(), ArchiveLimits(maxEntries = 3))
        }
    }

    /** Found by fuzzing: the central directory opens, then the entry itself fails to read. */
    @Test
    fun `an entry that cannot be read is refused as damaged input`() {
        val name = "index.html"
        val brokenHeader = zip(name to "<p>hi".toByteArray()).apply {
            writeBytes(readBytes().also { it[0] = 'X'.code.toByte() })
        }
        val brokenData = zip(name to "<p>${"hello ".repeat(2_000)}".toByteArray()).apply {
            writeBytes(readBytes().also { bytes -> for (i in 30 + name.length until 60 + name.length) bytes[i] = 0x7F })
        }
        for (archive in listOf(brokenHeader, brokenData)) {
            assertThrows(archive.name, HtmlInputException::class.java) {
                SafeUnzip.extract(archive, folder.newFolder())
            }
        }
    }

    /** Found by fuzzing: a file and a folder of the same name cannot both be unpacked. */
    @Test
    fun `entries that clash as file and folder are refused as damaged input`() {
        val x = "x".toByteArray()
        for (archive in listOf(zip("a/b.html" to x, "a" to x), zip("a" to x, "a/b.html" to x))) {
            assertThrows(HtmlInputException::class.java) {
                SafeUnzip.extract(archive, folder.newFolder())
            }
        }
    }

    @Test
    fun `macOS and Windows litter is skipped`() {
        val archive = zip("__MACOSX/._index.html" to "x".toByteArray(), "site/.DS_Store" to "x".toByteArray(),
            "site/index.html" to "<p>hi".toByteArray())
        assertEquals(listOf("site/index.html"), SafeUnzip.extract(archive, folder.newFolder()))
    }

    @Test
    fun `the page printed is index html nearest the top, else the shallowest page`() {
        assertEquals("site/index.html", SafeUnzip.chooseEntry(listOf("site/about.html", "site/index.html", "site/x/index.htm")))
        assertEquals("report.html", SafeUnzip.chooseEntry(listOf("img/a.png", "report.html", "parts/b.html")))
        assertEquals("a.html", SafeUnzip.chooseEntry(listOf("b.html", "a.html")))
        assertEquals("deep/index.html", SafeUnzip.chooseEntry(listOf("deep/index.html", "deep/x.html")))
        assertNull(SafeUnzip.chooseEntry(listOf("img/a.png")))
    }

    @Test
    fun `a zip is recognised by its bytes even when it is called page html`() {
        val archive = zip("index.html" to "<p>hi".toByteArray())
        assertEquals(HtmlInputKind.ZIP, HtmlInputs.kindOf("page.html", archive))
        val page = folder.newFile("p.html").apply { writeText("<!doctype html><p>MIME-Version: 1.0</p>") }
        assertEquals(HtmlInputKind.HTML, HtmlInputs.kindOf("p.html", page))
    }

    @Test
    fun `an MHTML archive is split into decoded parts named by location and id`() {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0, 1, 2, 3)
        val b64 = java.util.Base64.getMimeEncoder().encodeToString(png)
        val text = listOf(
            "From: <Saved by Blink>",
            "MIME-Version: 1.0",
            "Content-Type: multipart/related;",
            "\ttype=\"text/html\";",
            "\tboundary=\"----MultipartBoundary--abc----\"",
            "",
            "preamble",
            "------MultipartBoundary--abc----",
            "Content-Type: text/html",
            "Content-ID: <frame-1@mhtml.blink>",
            "Content-Transfer-Encoding: quoted-printable",
            "Content-Location: https://example.org/page.html",
            "",
            "<html><body><p class=3D\"x\">caf=C3=A9 long line that is wrapped=",
            " here</p><img src=3D\"img/a.png\"></body></html>",
            "------MultipartBoundary--abc----",
            "Content-Type: image/png",
            "Content-Transfer-Encoding: base64",
            "Content-Location: https://example.org/img/a.png",
            "",
            b64,
            "------MultipartBoundary--abc------",
            ""
        ).joinToString("\r\n")
        val file = folder.newFile("page.mhtml").apply { writeText(text, Charsets.ISO_8859_1) }
        assertEquals(HtmlInputKind.MHTML, HtmlInputs.kindOf("page.mhtml", file))

        val prepared = HtmlInputs.prepare(file, "page.mhtml", null, folder.newFolder())
        val site = prepared.site
        assertEquals("https://example.org/page.html", site.entryUrl)
        val html = site.resolve("https://example.org/page.html")!!
        assertEquals("<html><body><p class=\"x\">café long line that is wrapped here</p><img src=\"img/a.png\"></body></html>",
            html.file.readText(Charsets.UTF_8))
        assertArrayEquals(png, site.resolve("https://example.org/img/a.png")!!.file.readBytes())
        assertEquals("image/png", site.resolve("https://example.org/img/a.png#frag")!!.mimeType)
        assertEquals("text/html", site.resolve("cid:frame-1@mhtml.blink")!!.mimeType)
        assertNull(site.resolve("https://example.org/other.png"))
    }

    @Test
    fun `a binary MHTML part keeps its bytes and line breaks except the one before the boundary`() {
        val text = "MIME-Version: 1.0\nContent-Type: multipart/related; boundary=b\n\n--b\nContent-Type: text/html\n\n<p>\n" +
            "--b\nContent-Type: text/css\n" +
            "Content-Location: https://x.test/a.css\n\nline1\r\nline2\n\n--b--\n"
        val file = folder.newFile("a.mht").apply { writeText(text) }
        val part = HtmlInputs.prepare(file, "a.mht", null, folder.newFolder()).site.resolve("https://x.test/a.css")!!
        assertEquals("line1\r\nline2\n", part.file.readText())
    }

    @Test
    fun `quoted printable and base64 decode leniently`() {
        val qp = ByteArrayOutputStream()
        MimeDecoding.quotedPrintable("a=3Db=\r\nc=XYd=".byteInputStream(), qp)
        assertEquals("a=bc=XYd=", qp.toString(Charsets.ISO_8859_1.name()))
        val b64 = ByteArrayOutputStream()
        MimeDecoding.base64("SGVs\r\nbG8h\n".byteInputStream(), b64)
        assertEquals("Hello!", b64.toString(Charsets.UTF_8.name()))
        val padded = ByteArrayOutputStream()
        MimeDecoding.base64("SGk=".byteInputStream(), padded)
        assertEquals("Hi", padded.toString(Charsets.UTF_8.name()))
    }

    @Test
    fun `a single page is served under its own name and pasted markup as pasted html`() {
        val page = folder.newFile("in-1-Report 2024.html").apply { writeText("<p>x") }
        val single = HtmlInputs.prepare(page, "Report 2024.html", null, folder.newFolder())
        assertEquals(HtmlInputKind.HTML, single.kind)
        assertEquals("$LOCAL_ORIGIN/doc/Report%202024.html", single.site.entryUrl)
        assertTrue(single.site.resolve(single.site.entryUrl)!!.file.isFile)

        val pasted = HtmlInputs.prepare(null, "x", "<h1>Hi</h1>", folder.newFolder())
        assertEquals(HtmlInputKind.PASTED, pasted.kind)
        assertEquals("<h1>Hi</h1>", pasted.site.resolve(pasted.site.entryUrl)!!.file.readText())
        assertEquals("notes.txt.html", HtmlInputs.pageName("notes.txt"))
    }

    @Test
    fun `a folder site serves its files by path, ignoring queries and case, and never above its root`() {
        val root = folder.newFolder("site")
        File(root, "css").mkdirs()
        File(root, "css/Style.CSS").writeText("p{}")
        File(root, "index.html").writeText("<p>")
        File(root, "docs").mkdirs()
        File(root, "docs/index.html").writeText("<p>")
        folder.newFile("secret.txt").writeText("no")
        val site = DirectorySite(root, "index.html")
        val doc = "$LOCAL_ORIGIN/doc/"
        assertEquals("text/css", site.resolve("${doc}css/Style.CSS?v=3")!!.mimeType)
        assertTrue(site.resolve("${doc}css/style.css")!!.file.isFile)
        assertTrue(site.resolve("${doc}docs/")!!.file.path.endsWith("docs/index.html"))
        assertNull(site.resolve("${doc}../secret.txt"))
        assertNull(site.resolve("${doc}%2e%2e/secret.txt"))
        assertNull(site.resolve("$LOCAL_ORIGIN/secret.txt"))
        assertTrue(site.isLocal("${doc}missing.png"))
        assertFalse(site.isLocal("https://cdn.example.com/x.js"))
    }
}
