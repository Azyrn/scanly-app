package com.skeler.scanely.core.reports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

/** A report names what went wrong and where, never arbitrary text, paths or file names. */
class FailureReporterTest {
    @Test fun `the type is the deepest cause's class, and its message is never used`() {
        val error = IllegalStateException("/sdcard/Download/salary.pdf", IOException("contract.docx: no space"))
        assertEquals("IOException", FailureReporter.rootType(error))
    }

    @Test fun `the frame is the first one in Scanly's own code`() {
        val error = RuntimeException("x")
        error.stackTrace = arrayOf(
            StackTraceElement("java.util.ArrayList", "get", null, 1),
            StackTraceElement("com.skeler.scanely.core.pdftools.office2pdf.docx.DocxToPdfJob", "convert", null, 2)
        )
        assertEquals("DocxToPdfJob.convert", FailureReporter.appFrame(error))
    }

    @Test fun `anything outside a field's characters is replaced, and length is capped`() {
        val cleaned = FailureReporter.safe("Could not open salary.pdf", Regex("[^A-Za-z0-9_.$]"), 80)
        assertFalse(cleaned.contains(' '))
        assertEquals(10, FailureReporter.safe("a".repeat(50), Regex("[^a]"), 10).length)
    }

    @Test fun `only fixed diagnostics leave the device`() {
        val message = "You cannot access the Navigator's state until the Navigator is attached"
        assertEquals(message, FailureReporter.diagnosticMessage(IllegalStateException(message)))
        assertNull(FailureReporter.diagnosticMessage(IllegalStateException("$message /sdcard/salary.pdf")))
        assertNull(FailureReporter.diagnosticMessage(IOException("customer@example.com")))
    }

    @Test fun `obfuscated crashes retain five code locations without file names`() {
        val crash = IllegalStateException()
        crash.stackTrace = Array(7) { StackTraceElement("tu", "l", "private.pdf", it + 1) }
        assertEquals((1..5).map { "tu.l:$it" }, FailureReporter.topFrames(crash))
    }

    @Test fun `screen drops every path and query argument`() {
        assertEquals("DocChat", FailureReporter.screenName("app.Destination.DocChat/123?file=resume.pdf"))
        assertEquals("Home", FailureReporter.screenName("app.Destination.Home?name=private"))
        assertEquals("Startup", FailureReporter.screenName(null))
    }
}
