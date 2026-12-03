package com.skeler.scanely.ui.components

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.skeler.scanely.core.common.UriNames

/**
 * The provider's display name for [uri], queried once per uri off the main thread (a provider query
 * can block on a slow or remote document provider). Null while it loads or when the provider has
 * none, so callers keep their own fallback. A new uri cancels the old query's producer, so a slow
 * answer for an earlier pick never replaces the latest one.
 */
@Composable
fun rememberDisplayName(uri: Uri?): String? {
    val context = LocalContext.current
    return rememberResolved(uri) { UriNames.displayNameOffMain(context, it) }
}

/** [resolve] runs once per [uri]; a new uri cancels the previous call before its answer lands. */
@Composable
internal fun rememberResolved(uri: Uri?, resolve: suspend (Uri) -> String?): String? =
    produceState<String?>(initialValue = null, uri) {
        value = uri?.let { resolve(it) }
    }.value
