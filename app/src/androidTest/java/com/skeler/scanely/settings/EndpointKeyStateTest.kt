package com.skeler.scanely.settings

import android.os.Bundle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.test.junit4.createComposeRule
import com.skeler.scanely.ui.components.rememberSyncedTextFieldState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class EndpointKeyStateTest {
    @get:Rule val compose = createComposeRule()

    @Test fun endpointKeyIsExcludedFromActivityState() {
        val state = SaveableStateRegistry(null) { true }
        compose.setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides state) {
                rememberSyncedTextFieldState("ordinary", {})
                rememberSyncedTextFieldState("endpoint-secret", {}, saveable = false)
            }
        }
        compose.runOnIdle {
            val saved = flatten(state.performSave())
            assertTrue(saved, saved.contains("ordinary"))
            assertFalse(saved.contains("endpoint-secret"))
        }
    }
}

// performSave() returns a map whose toString() names only the object, so read the values themselves.
private fun flatten(value: Any?): String = when (value) {
    is Map<*, *> -> value.entries.joinToString(",", "{", "}") { "${it.key}=${flatten(it.value)}" }
    is Iterable<*> -> value.joinToString(",", "[", "]") { flatten(it) }
    is Array<*> -> value.joinToString(",", "[", "]") { flatten(it) }
    is Bundle -> value.keySet().joinToString(",", "{", "}") { "$it=${flatten(@Suppress("DEPRECATION") value.get(it))}" }
    else -> value.toString()
}
