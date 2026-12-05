package com.skeler.scanely.settings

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
            val saved = state.performSave().toString()
            assertTrue(saved.contains("ordinary"))
            assertFalse(saved.contains("endpoint-secret"))
        }
    }
}
