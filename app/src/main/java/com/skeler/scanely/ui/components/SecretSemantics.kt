package com.skeler.scanely.ui.components

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString

/**
 * What a secure text field reports to accessibility while its text is hidden: one mask character per
 * character typed, never the text.
 *
 * Compose's secure fields give the accessibility tree their plain text even while it is obfuscated on
 * screen (2026-12-07: a uiautomator dump read back a hidden API key whole), so any accessibility
 * service on the phone could read a key or password. This overrides only the reported text: it is
 * applied after the field's own semantics on the same node, so focus, typing and the field's
 * show/hide button keep working for TalkBack. With [hidden] false (the user chose to show the
 * text) nothing is changed.
 */
fun Modifier.secretSemantics(state: TextFieldState, hidden: Boolean = true): Modifier {
    if (!hidden) return this
    // Read here, during composition, not inside the block: typing then recomposes and the mask keeps the text's length.
    val masked = AnnotatedString(MASK.repeat(state.text.length))
    return semantics {
        password()
        editableText = masked
    }
}

private const val MASK = "•"
