package android.print

/*
 * Why this file sits in the platform's package: HTML to PDF drives WebView's
 * PrintDocumentAdapter itself (onLayout, then onWrite to our own file) instead of going through
 * the system print dialog. The adapter reports back through LayoutResultCallback and
 * WriteResultCallback, whose constructors the SDK stubs declare package-private; on the device they
 * are public but @hide @UnsupportedAppUsage (frameworks/base PrintDocumentAdapter.java), which puts
 * them on the hidden-API list apps may still call. A subclass declared in package android.print is
 * the only way to name those constructors at compile time. Keep this file to exactly that: two
 * subclasses that forward to lambdas. A device that refuses the constructors throws a LinkageError
 * when one is created; HtmlRenderer turns that into a tool failure.
 */

/** Forwards a layout result: true when the adapter laid the document out. */
class LayoutCallback(private val onResult: (Boolean) -> Unit) : PrintDocumentAdapter.LayoutResultCallback() {
    override fun onLayoutFinished(info: PrintDocumentInfo?, changed: Boolean) = onResult(true)

    override fun onLayoutFailed(error: CharSequence?) = onResult(false)

    override fun onLayoutCancelled() = onResult(false)
}

/** Forwards a write result: the page ranges written, or null when writing failed or was cancelled. */
class WriteCallback(private val onResult: (Array<PageRange>?) -> Unit) : PrintDocumentAdapter.WriteResultCallback() {
    override fun onWriteFinished(pages: Array<PageRange>?) = onResult(pages ?: emptyArray())

    override fun onWriteFailed(error: CharSequence?) = onResult(null)

    override fun onWriteCancelled() = onResult(null)
}
