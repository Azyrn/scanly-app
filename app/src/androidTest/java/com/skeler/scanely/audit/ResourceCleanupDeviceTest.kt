package com.skeler.scanely.audit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.print.PrintDocumentAdapter
import android.system.Os
import android.util.Log
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.skeler.scanely.core.pdfeditor.signature.SignatureExtractor
import com.skeler.scanely.core.pdftools.office2pdf.docx.DocxLayout
import com.skeler.scanely.core.pdftools.office2pdf.docx.DocxReader
import com.skeler.scanely.core.pdftools.office2pdf.xlsx.XlsxReader
import com.skeler.scanely.core.pdftools.office2pdf.xlsx.XlsxTooLargeException
import com.skeler.scanely.ui.components.printHtml
import com.skeler.scanely.ui.pdfeditor.decodeBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.abs

/** Device checks for the 2026-12 resource-cleanup audit: what only a real framework can show. */
@RunWith(AndroidJUnit4::class)
class ResourceCleanupDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "audit-test").apply { deleteRecursively(); mkdirs() }

    /** Counts what the layout does with its pages, and how many are still open when it closes. */
    private class CountingPdf : PdfDocument() {
        var started = 0
        var finished = 0
        var openAtClose = -1
        var startedAtCancel = -1

        override fun startPage(pageInfo: PageInfo): Page = super.startPage(pageInfo).also { started++ }

        override fun finishPage(page: Page) {
            super.finishPage(page)
            finished++
        }

        override fun close() {
            openAtClose = started - finished
            super.close()
        }
    }

    private fun docx(paragraphs: Int): File = File(dir, "long.docx").apply {
        val body = (1..paragraphs).joinToString("") { "<w:p><w:r><w:t>Paragraph $it of the audit document.</w:t></w:r></w:p>" }
        ZipOutputStream(outputStream()).use { out ->
            out.putNextEntry(ZipEntry("word/document.xml"))
            out.write(
                (
                    "<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document " +
                        "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>$body</w:body></w:document>"
                    ).toByteArray()
            )
            out.closeEntry()
        }
    }

    @Test
    fun wordToPdfCancelledMidPageFinishesThatPageOnlyAndKeepsTheCancellation() = runBlocking<Unit> {
        val file = docx(paragraphs = 2_000)
        val pdf = CountingPdf()
        var thrown: Throwable? = null
        ZipFile(file).use { zip ->
            val document = DocxReader().read(zip)
            val job = launch(Dispatchers.Default) {
                val self = coroutineContext[Job]!!
                try {
                    DocxLayout(zip, context.assets, document.notes).render(document, ByteArrayOutputStream(), { progress ->
                        // As the screen leaving does: the job is cancelled while a page is being filled.
                        if ((progress ?: 0f) > 0.25f && pdf.startedAtCancel < 0) {
                            pdf.startedAtCancel = pdf.started
                            self.cancel(CancellationException("cancelled by the test"))
                        }
                    }, pdf)
                } catch (e: Throwable) {
                    thrown = e
                }
            }
            job.join()
        }
        assertTrue("original cancellation propagates: $thrown", thrown is CancellationException && thrown?.message == "cancelled by the test")
        assertTrue("cancelled part way", pdf.startedAtCancel in 1 until 200)
        assertEquals("no page started after the cancellation", pdf.startedAtCancel, pdf.started)
        assertEquals("every started page finished before close", 0, pdf.openAtClose)
        note("docx cancel: started=${pdf.started} finished=${pdf.finished} openAtClose=${pdf.openAtClose}")
    }

    @Test
    fun wordToPdfFinishedRunWritesEveryPage() = runBlocking<Unit> {
        val file = docx(paragraphs = 300)
        val pdf = CountingPdf()
        val out = ByteArrayOutputStream()
        ZipFile(file).use { zip ->
            val document = DocxReader().read(zip)
            DocxLayout(zip, context.assets, document.notes).render(document, out, {}, pdf)
        }
        val bytes = out.toByteArray()
        assertEquals("%PDF", String(bytes, 0, 4))
        assertTrue(pdf.started > 1)
        assertEquals(pdf.started, pdf.finished)
        assertEquals(0, pdf.openAtClose)
        val pageObjects = Regex("/Type\\s*/Page[^s]").findAll(String(bytes, Charsets.ISO_8859_1)).count()
        assertEquals(pdf.started, pageObjects)
        note("docx ok: pages=${pdf.started} bytes=${bytes.size}")
    }

    private fun descriptorsOf(file: File): Int =
        File("/proc/self/fd").listFiles().orEmpty().count { fd ->
            runCatching { Os.readlink(fd.path) == file.canonicalPath }.getOrDefault(false)
        }

    @Test
    fun xlsxOverTheEntryLimitClosesItsZipOnEveryRejection() {
        val file = File(dir, "many.xlsx")
        ZipOutputStream(file.outputStream()).use { out ->
            repeat(20_001) { out.putNextEntry(ZipEntry("p/$it")); out.closeEntry() }
        }
        repeat(10) {
            try {
                XlsxReader.open(file).close()
                fail("expected XlsxTooLargeException")
            } catch (expected: XlsxTooLargeException) {
                assertEquals("descriptors on the rejected workbook after rejection ${it + 1}", 0, descriptorsOf(file))
            }
        }
    }

    private class CountingWebView(context: android.content.Context) : WebView(context) {
        var destroyed = 0
        var destroyedOnMain = true

        override fun destroy() {
            destroyed++
            destroyedOnMain = destroyedOnMain && android.os.Looper.myLooper() == android.os.Looper.getMainLooper()
            super.destroy()
        }
    }

    @Test
    fun printCancelledBeforeHandoffDestroysTheWebViewOnMain() = runBlocking<Unit> {
        val html = "<html><body>" + "<p>line</p>".repeat(20_000) + "</body></html>"
        withContext(Dispatchers.Main) {
            val view = CountingWebView(context)
            var submitted = 0
            val scope = CoroutineScope(Dispatchers.Main)
            // Started at once, as a tap does: the page is loading when the screen goes away.
            val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { printHtml(view, html, "audit") { submitted++ } }
            job.cancelAndJoin()
            assertEquals(0, submitted)
            assertEquals(1, view.destroyed)
            assertTrue(view.destroyedOnMain)
        }
    }

    @Test
    fun printHandedOffKeepsTheWebViewUntilFinishThenDestroysItOnce() = runBlocking<Unit> {
        withContext(Dispatchers.Main) {
            val view = CountingWebView(context)
            val adapter = CompletableDeferred<PrintDocumentAdapter>()
            withTimeout(10_000) { printHtml(view, "<p>hello</p>", "audit") { adapter.complete(it) } }
            val handed = adapter.await()
            assertEquals("the adapter owns it after handoff", 0, view.destroyed)
            handed.onStart()
            handed.onFinish()
            handed.onFinish()
            assertEquals(1, view.destroyed)
        }
    }

    @Test
    fun printWithNoPrintServiceReleasesTheWebViewAndReportsIt() = runBlocking<Unit> {
        withContext(Dispatchers.Main) {
            val view = CountingWebView(context)
            val thrown = runCatching {
                printHtml(view, "<p>hello</p>", "audit") { throw android.content.ActivityNotFoundException("no spooler") }
            }.exceptionOrNull()
            assertTrue("$thrown", thrown is android.content.ActivityNotFoundException)
            assertEquals(1, view.destroyed)
            assertTrue(view.destroyedOnMain)
        }
    }

    private fun signaturePage(width: Int, height: Int): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(20, 40, 160)
            style = Paint.Style.STROKE
            strokeWidth = width / 150f
        }
        val path = Path().apply {
            moveTo(width * 0.2f, height * 0.6f)
            cubicTo(width * 0.3f, height * 0.2f, width * 0.45f, height * 0.9f, width * 0.55f, height * 0.45f)
            cubicTo(width * 0.65f, height * 0.1f, width * 0.75f, height * 0.8f, width * 0.85f, height * 0.5f)
        }
        canvas.drawPath(path, pen)
        return File(dir, "sig-${width}x$height.jpg").apply {
            outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        }
    }

    @Test
    fun signatureDecodeIsBoundedAndTheFinalSignatureMatchesAFullDecode() = runBlocking<Unit> {
        val extractor = SignatureExtractor()
        for ((w, h) in listOf(4000 to 3000, 800 to 600)) {
            val file = signaturePage(w, h)
            val bounded = decodeBitmap(context, Uri.fromFile(file))!!
            val full = android.graphics.BitmapFactory.decodeFile(file.path)
            val expectedSample = if (w == 4000) 2 else 1
            assertEquals(w / expectedSample, bounded.width)
            assertEquals(h / expectedSample, bounded.height)
            val fromBounded = extractor.extract(bounded)!!
            val fromFull = extractor.extract(full)!!
            assertEquals(fromFull.width, fromBounded.width)
            assertEquals(fromFull.height, fromBounded.height)
            val diff = meanAlphaDifference(fromFull, fromBounded)
            note("signature ${w}x$h: intermediate ${bounded.width}x${bounded.height}, final ${fromBounded.width}x${fromBounded.height}, mean alpha diff $diff")
            assertTrue("ink alpha differs by $diff on average", diff < 4.0)
        }
    }

    private fun meanAlphaDifference(a: Bitmap, b: Bitmap): Double {
        val pa = IntArray(a.width * a.height).also { a.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        val pb = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return pa.indices.sumOf { abs(Color.alpha(pa[it]) - Color.alpha(pb[it])).toDouble() } / pa.size
    }

    // One UI drops app Log.i lines; the numbers go to a file read with run-as.
    private fun note(line: String) {
        Log.i("AuditTest", line)
        File(context.filesDir, "audit.log").appendText(line + "\n")
    }
}
