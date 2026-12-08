package com.skeler.scanely.ui.components

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow

/**
 * A [TextFieldState] for a field whose text the caller owns as a String (usually a view model).
 * Typing reports through [onValueChange]; text the app sets itself — a cleared search, a key
 * loaded from storage — flows back into the field.
 */
@Composable
fun rememberSyncedTextFieldState(
    value: String,
    onValueChange: (String) -> Unit,
    saveable: Boolean = true
): TextFieldState {
    val field = if (saveable) rememberTextFieldState(value) else remember { TextFieldState(value) }
    val currentValue by rememberUpdatedState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val sent = remember { SentValues() }
    LaunchedEffect(field) {
        snapshotFlow { field.text.toString() }.collect {
            if (it != currentValue) {
                sent.add(it)
                currentOnValueChange(it)
            }
        }
    }
    LaunchedEffect(field) {
        snapshotFlow { currentValue }.collect {
            if (!sent.isEcho(it) && it != field.text.toString()) field.setTextAndPlaceCursorAtEnd(it)
        }
    }
    return field
}

/**
 * What the field reported and the owner has not yet given back. Two keystrokes can both leave
 * before the first one's echo returns; written back, that echo would erase the second ("ab" became
 * "a", which silently truncated pasted-by-burst API keys). An echo is recognised and skipped; any
 * other value is the app's own and replaces the text.
 */
internal class SentValues {
    private val pending = ArrayDeque<String>()

    fun add(value: String) {
        pending.addLast(value)
        if (pending.size > MAX_PENDING) pending.removeFirst()
    }

    /** True when [value] is one this field sent: it and every older one are then settled. */
    fun isEcho(value: String): Boolean {
        val index = pending.indexOf(value)
        if (index < 0) return false
        repeat(index + 1) { pending.removeFirst() }
        return true
    }

    private companion object {
        const val MAX_PENDING = 64
    }
}
