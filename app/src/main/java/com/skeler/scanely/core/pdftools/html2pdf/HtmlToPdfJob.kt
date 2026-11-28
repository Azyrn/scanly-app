package com.skeler.scanely.core.pdftools.html2pdf

import android.content.Context
import android.util.Log
import com.skeler.scanely.R
import com.skeler.scanely.core.pdfeditor.engine.PdfPageReader
import com.skeler.scanely.core.pdftools.MIME_PDF
import com.skeler.scanely.core.pdftools.ToolException
import com.skeler.scanely.core.pdftools.ToolFailure
import com.skeler.scanely.core.pdftools.ToolJobInput
import com.skeler.scanely.core.pdftools.ToolNote
import com.skeler.scanely.core.pdftools.ToolOutput
import com.skeler.scanely.core.pdftools.ToolResult
import com.skeler.scanely.core.pdftools.ToolWorkspace
import com.skeler.scanely.core.pdftools.isOutOfSpace
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "HtmlToPdfJob"

/** The result the tool screen shows, and the render's measurements for the fidelity harness. */
data class HtmlToPdfOutcome(val result: ToolResult, val report: HtmlRenderReport)

/**
 * HTML to PDF, on the phone and offline: the page (a picked .html, a .zip of a page and its files,
 * an .mhtml archive, or pasted markup) is loaded in an offscreen WebView whose every request is
 * answered from the picked file or the app's fonts, then printed with WebView's own print path, so
 * the PDF keeps real, selectable text, embedded fonts and the page's print styles.
 */
@Singleton
class HtmlToPdfJob @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val workspace: ToolWorkspace,
    private val renderer: HtmlRenderer,
    private val pageReader: PdfPageReader
) {

    /** [slowResourcesMs] is for the harness's readiness fixture only. */
    suspend fun convert(input: ToolJobInput, options: HtmlToPdfOptions, slowResourcesMs: Long = 0): HtmlToPdfOutcome {
        val pasted = options.pastedHtml?.takeIf { it.isNotBlank() }
        val source = input.files.firstOrNull()
        val inputBytes = source?.sizeBytes ?: pasted?.length?.toLong() ?: nothingToConvert()
        // Unpacked archives and the PDF itself; a printed page rarely outweighs its pictures.
        workspace.requireSpace(inputBytes * SPACE_FACTOR + SPACE_FLOOR_BYTES)
        input.onProgress(null)
        val work = File(input.run, "html-${System.nanoTime()}")
        val output = File(input.run, ToolWorkspace.safeFileName(baseName(pasted, source?.displayName)) + PDF_EXTENSION)
        var delivered = false
        try {
            val prepared = prepare(source?.file, source?.displayName, pasted, work)
            currentCoroutineContext().ensureActive()
            val report = print(prepared, options, output, slowResourcesMs)
            val result = ToolResult(
                outputs = listOf(ToolOutput(output, output.name, MIME_PDF, output.length())),
                inputBytes = inputBytes,
                notes = notes(report, prepared.kind)
            )
            delivered = true
            return HtmlToPdfOutcome(result, report)
        } catch (e: IOException) {
            Log.w(TAG, "HTML to PDF failed writing (${e.javaClass.simpleName})")
            val failure = if (e.isOutOfSpace()) ToolFailure.LowStorage else ToolFailure.Failed(e.javaClass.simpleName)
            throw ToolException(failure, e)
        } finally {
            withContext(Dispatchers.IO) { work.deleteRecursively() }
            if (!delivered) output.delete()
        }
    }

    private fun nothingToConvert(): Nothing = throw ToolException(ToolFailure.Failed("nothing to convert"))

    /** The picked file's name, or a fixed one for pasted markup. */
    private fun baseName(pasted: String?, displayName: String?): String =
        if (pasted != null || displayName == null) {
            PASTED_BASE_NAME
        } else {
            displayName.substringBeforeLast(
                '.'
            ).ifBlank { displayName }
        }

    /** Renders and prints [prepared] into [output], which must then open with a page or more. */
    private suspend fun print(
        prepared: PreparedHtml,
        options: HtmlToPdfOptions,
        output: File,
        slowMs: Long
    ): HtmlRenderReport {
        val assets = AssetSource { path -> runCatching { context.assets.open(path) }.getOrNull() }
        val server = HtmlServer(prepared.site, assets, slowMs)
        val report = renderer.render(server, prepared.site.entryUrl, options, output)
        currentCoroutineContext().ensureActive()
        val pages = pageReader.pageCount(output) ?: 0
        if (pages <= 0) throw ToolException(ToolFailure.BrokenOutput("printed pdf does not open"))
        Log.w(
            TAG,
            "Printed $pages pages from ${prepared.kind}; ${report.blocked.size} blocked, ${report.missing.size} missing"
        )
        return report
    }

    /** A zip or archive that can't be read safely, or holds no page, is damaged input. */
    private suspend fun prepare(file: File?, displayName: String?, pasted: String?, work: File): PreparedHtml =
        withContext(Dispatchers.IO) {
            val job = currentCoroutineContext()
            try {
                HtmlInputs.prepare(file, displayName ?: PASTED_BASE_NAME, pasted, work) { job.ensureActive() }
            } catch (e: HtmlInputException) {
                Log.w(TAG, "HTML input refused: ${e.message}")
                throw ToolException(ToolFailure.Damaged, e)
            }
        }

    private fun notes(report: HtmlRenderReport, kind: HtmlInputKind): List<ToolNote> = buildList {
        val skipped = report.blocked.size + report.navigationsBlocked.size
        if (skipped > 0) add(ToolNote(R.plurals.pdf_tool_html_to_pdf_note_blocked, skipped, plural = true))
        if (report.missing.isNotEmpty()) {
            val res = if (kind == HtmlInputKind.ZIP || kind == HtmlInputKind.MHTML) {
                R.plurals.pdf_tool_html_to_pdf_note_missing_archive
            } else {
                R.plurals.pdf_tool_html_to_pdf_note_missing
            }
            add(ToolNote(res, report.missing.size, plural = true))
        }
        val unsettled = setOf(RenderIssue.LOAD_TIMEOUT, RenderIssue.PREPARE_TIMEOUT, RenderIssue.SETTLE_TIMEOUT)
        if (report.issues.any { it in unsettled }) add(ToolNote(R.string.pdf_tool_html_to_pdf_note_slow))
        if (RenderIssue.ONE_PAGE_TOO_LONG in report.issues) add(ToolNote(R.string.pdf_tool_html_to_pdf_note_too_long))
    }

    private companion object {
        const val PDF_EXTENSION = ".pdf"
        const val PASTED_BASE_NAME = "pasted-html"
        const val SPACE_FACTOR = 4L
        const val SPACE_FLOOR_BYTES = 8L * 1024 * 1024
    }
}
