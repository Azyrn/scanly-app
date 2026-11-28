package com.skeler.scanely.core.pdftools.html2pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.Charset

/** The interceptor's answers, the injected head, the encoding decision and the page geometry. */
class HtmlServerTest {

    @get:Rule val folder = TemporaryFolder()

    private val fontBytes = byteArrayOf(0, 1, 0, 0)
    private val assets = AssetSource { path -> if (path.endsWith(".ttf")) fontBytes.inputStream() else null }

    private fun server(html: ByteArray, slow: Long = 0): Pair<HtmlServer, String> {
        val root = folder.newFolder()
        File(root, "index.html").writeBytes(html)
        File(root, "logo.png").writeBytes(byteArrayOf(1, 2, 3))
        val site = DirectorySite(root, "index.html")
        return HtmlServer(site, assets, slow) to site.entryUrl
    }

    @Test
    fun `every request is answered locally and what was left out is recorded`() {
        val (server, entry) = server("<p>x".toByteArray())
        val doc = server.serve(entry)
        assertEquals(200, doc.status)
        assertEquals("utf-8", doc.charset)
        assertEquals("image/png", server.serve("$LOCAL_ORIGIN/doc/logo.png").mimeType)

        val external = server.serve("https://cdn.example.com/lib.js#x")
        assertTrue(external.blocked)
        assertEquals(0, external.open().readBytes().size)
        server.serve("$LOCAL_ORIGIN/doc/img/missing.png")
        assertTrue(server.serve("$LOCAL_ORIGIN/favicon.ico").blocked)
        assertEquals(listOf("https://cdn.example.com/lib.js"), server.blocked.toList())
        assertEquals(listOf("$LOCAL_ORIGIN/doc/img/missing.png"), server.missing.toList())
    }

    @Test
    fun `bundled fonts are served cross-origin and only fonts and images are held back`() {
        val (server, entry) = server("<p>x".toByteArray(), slow = 700)
        val font = server.serve("$LOCAL_ORIGIN/__scanly/fonts/LiberationSans-Regular.ttf")
        assertEquals("font/ttf", font.mimeType)
        assertEquals("*", font.headers["Access-Control-Allow-Origin"])
        assertEquals(700, server.delayFor(font))
        assertEquals(0, server.delayFor(server.serve(entry)))
        assertTrue(server.serve("$LOCAL_ORIGIN/__scanly/fonts/Unknown.ttf").blocked)
    }

    @Test
    fun `the head goes after the doctype, inside head, and the document is re-encoded as UTF-8`() {
        val page = "<!DOCTYPE html>\n<!-- c --><html lang=fr><HEAD><meta charset=windows-1252><title>Café</title></HEAD><body>"
        val (server, entry) = server(page.toByteArray(Charset.forName("windows-1252")))
        val served = server.serve(entry).open().readBytes().toString(Charsets.UTF_8)
        assertTrue(served.startsWith("<!DOCTYPE html>\n<!-- c --><html lang=fr><HEAD>" + HtmlInjection.HEAD + "<meta charset"))
        assertTrue("Café" in served)
    }

    @Test
    fun `without a head the injection goes after html, else after the prolog`() {
        assertEquals("<html>".length, HtmlInjection.insertionPoint("<html><body>x"))
        assertEquals("<!doctype html>".length, HtmlInjection.insertionPoint("<!doctype html><p>x"))
        assertEquals(0, HtmlInjection.insertionPoint("<p>x<header>"))
        // A <head> after <body> is not the document's head.
        assertEquals(0, HtmlInjection.insertionPoint("<body><head>"))
    }

    @Test
    fun `MHTML cid links are rewritten to local URLs that resolve to their parts`() {
        val text = "MIME-Version: 1.0\nContent-Type: multipart/related; boundary=b\n\n--b\nContent-Type: text/html\n" +
            "Content-Location: https://x.test/p.html\n\n<link rel=stylesheet href=\"cid:css-1@mhtml.blink\"><p>cid: stays in prose\n" +
            "--b\nContent-Type: text/css\nContent-Location: cid:css-1@mhtml.blink\n\np{background:url(cid:img-1)}\n--b--\n"
        val file = folder.newFile("a.mhtml").apply { writeText(text) }
        val site = HtmlInputs.prepare(file, "a.mhtml", null, folder.newFolder()).site
        val server = HtmlServer(site, assets)
        val html = server.serve(site.entryUrl).open().readBytes().toString(Charsets.UTF_8)
        assertTrue("href=\"$LOCAL_ORIGIN/__cid/css-1@mhtml.blink\"" in html)
        assertTrue("<p>cid: stays in prose" in html)
        val css = server.serve("$LOCAL_ORIGIN/__cid/css-1@mhtml.blink")
        assertEquals("p{background:url($LOCAL_ORIGIN/__cid/img-1)}", css.open().readBytes().toString(Charsets.ISO_8859_1))
        assertEquals(200, server.serve("$LOCAL_ORIGIN/__cid/p.html").status)
        assertTrue(server.serve("$LOCAL_ORIGIN/__cid/img-1").blocked)
        assertEquals(listOf("$LOCAL_ORIGIN/__cid/img-1"), server.missing.toList())
    }

    @Test
    fun `preconnect and dns-prefetch hints are removed, other links kept`() {
        val html = "<link rel=preconnect href=https://fonts.gstatic.com><link rel='dns-prefetch' href='//x.com'>" +
            "<link rel=\"stylesheet\" href=\"a.css\"><LINK REL=\"Preconnect Foo\" href=x>"
        assertEquals("<link rel=\"stylesheet\" href=\"a.css\">", HtmlInjection.stripConnectionHints(html))
    }

    @Test
    fun `stray control characters are removed, tabs and line breaks kept`() {
        val html = "2007 \u0001 Ordered\u007F\tto\r\nbe\u000Cprinted\u001B"
        assertEquals("2007  Ordered\tto\r\nbe\u000Cprinted", HtmlInjection.stripControlCharacters(html))
    }

    @Test
    fun `the encoding is the byte order mark, the meta, else UTF-8 when valid, else windows-1252`() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "é".toByteArray()
        assertEquals(Charsets.UTF_8, HtmlCharset.detect(bom))
        assertEquals("é", HtmlCharset.decode(bom, Charsets.UTF_8))
        assertEquals("windows-1252", HtmlCharset.detect("<meta charset=\"ISO-8859-1\">".toByteArray()).name())
        assertEquals("Shift_JIS", HtmlCharset.detect("<meta http-equiv=Content-Type content='text/html; charset=shift_jis'>".toByteArray()).name())
        assertEquals(Charsets.UTF_8, HtmlCharset.detect("<p>é</p>".toByteArray(Charsets.UTF_8)))
        assertEquals("windows-1252", HtmlCharset.detect("<p>é</p>".toByteArray(Charsets.ISO_8859_1)).name())
        assertEquals(Charsets.UTF_8, HtmlCharset.detect("<meta charset=utf-16>".toByteArray()))
        assertEquals("windows-1252", HtmlCharset.detect("x".toByteArray(), declared = "us-ascii").name())
    }

    @Test
    fun `every bundled family gets single-glyph Arabic after its Latin faces, and fonts resolve to app assets`() {
        val css = BundledFonts.css
        for (name in listOf("Times New Roman", "Arial", "Helvetica", "Courier New", "Calibri", "Cambria")) {
            val latin = css.indexOf("font-family:\"$name\";src:url(\"$LOCAL_ORIGIN/__scanly/fonts/")
            val arabic = css.indexOf("font-family:\"$name\";src:url(\"$LOCAL_ORIGIN/__scanly/fonts/NotoNaskhArabicSingle-Regular.ttf\")")
            assertTrue(name, latin in 0 until arabic)
        }
        assertEquals("html2pdf/NotoNaskhArabicSingle-Bold.ttf", BundledFonts.files["NotoNaskhArabicSingle-Bold.ttf"])
        assertEquals("com/tom_roush/pdfbox/resources/ttf/LiberationSans-Regular.ttf", BundledFonts.files["LiberationSans-Regular.ttf"])
        assertEquals("fonts/Carlito-BoldItalic.ttf", BundledFonts.files["Carlito-BoldItalic.ttf"])
        // Inline style and script bodies stay well-formed XHTML.
        val bodies = Regex("<(style|script)[^>]*>(.*?)</\\1>", RegexOption.DOT_MATCHES_ALL).findAll(HtmlInjection.HEAD)
        assertTrue(bodies.count() == 4 && bodies.none { '<' in it.groupValues[2] || '&' in it.groupValues[2] })
    }

    @Test
    fun `page geometry is in the whole points WebView prints at 72 dpi`() {
        val a4 = HtmlToPdfOptions().pageGeometry()
        assertEquals(PageGeometry(595, 841, 28), a4)
        assertEquals(28, milsToPoints(a4.marginMils))
        assertEquals(595, milsToPoints(a4.widthMils))
        val letter = HtmlToPdfOptions(paper = HtmlPaper.LETTER, landscape = true, margins = HtmlMargins.SMALL).pageGeometry()
        assertEquals(PageGeometry(792, 612, 14), letter)
        assertEquals(PageGeometry(612, 1008, 0), HtmlToPdfOptions(HtmlPaper.LEGAL, margins = HtmlMargins.NONE).pageGeometry())
        for (points in 0..1000) assertEquals(points, milsToPoints(pointsToMils(points)))
    }

    @Test
    fun `one long page fits the measured height and gives up past 200 inches`() {
        val a4 = HtmlToPdfOptions().pageGeometry()
        val tall = a4.onePage(2000.0)!!
        assertEquals(a4.widthPt, tall.widthPt)
        assertEquals(1500 + 2 * 28 + PageGeometry.ONE_PAGE_SLACK_PT, tall.heightPt)
        assertNull(a4.onePage(20_000.0))
        assertEquals(PageGeometry(595, 72, 28), a4.onePage(1.0)?.copy(heightPt = 72))
    }

    @Test
    fun `harness tokens map to options and unknown ones are ignored`() {
        val o = HtmlToPdfOptions.fromTokens(listOf("letter", "landscape", "margin-none", "onepage", "nobg", "slow=10"))
        assertEquals(HtmlToPdfOptions(HtmlPaper.LETTER, true, HtmlMargins.NONE, onePage = true, backgrounds = false), o)
        assertFalse(HtmlToPdfOptions.fromTokens(emptyList()).onePage)
    }
}
