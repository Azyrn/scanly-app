package com.skeler.scanely.core.ai.custom

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.skeler.scanely.settings.data.SettingsKeys
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyStoreException
import javax.crypto.KeyGenerator

class EndpointSettingsTest {
    private val key = KeyGenerator.getInstance("AES").generateKey()
    private val store = object : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        var writes = 0
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(data.value).also { writes++; data.value = it }
    }
    private val settings = EndpointSettings(store) { key }
    private val first = ProviderCredentials("https://a.example/v1", "first-secret", "m")

    @Test fun `changing endpoints replaces the key and URL in one encrypted write`() = runBlocking {
        settings.save(first)
        val second = first.copy(url = "https://b.example/v1", apiKey = "second-secret")
        settings.save(second)
        assertEquals(2, store.writes)
        assertEquals(EndpointSnapshot(second, enabled = true, verified = true), settings.snapshot.first())
        val ciphertext = store.data.value.asMap().values.filterIsInstance<String>().single()
        val bytes = ciphertext.hexToByteArray().decodeToString()
        assertFalse(bytes.contains(second.apiKey))
        assertFalse(bytes.contains(second.url))
        settings.clear()
        assertTrue(store.data.value.asMap().isEmpty())
    }

    @Test fun `an unavailable keystore clears legacy credentials before any later settings write`() = runBlocking {
        val prefs = mutablePreferencesOf(
            stringPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_KEY.name) to first.apiKey,
            stringPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_URL.name) to first.url,
            booleanPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_ENABLED.name) to true,
            booleanPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_VERIFIED.name) to true
        )
        val migration = EndpointCredentialsMigration { throw KeyStoreException("locked") }
        store.data.value = migration.migrate(prefs)
        store.edit { it[stringPreferencesKey("unrelated")] = "changed" }
        assertFalse(store.data.value.asMap().values.contains(first.apiKey))
        assertFalse(store.data.value.asMap().values.contains(first.url))
        assertFalse(migration.shouldMigrate(store.data.value))
        assertEquals(
            EndpointSnapshot(ProviderCredentials(), enabled = true, verified = false),
            settings.snapshot.first()
        )
        settings.save(first)
        assertFalse(migration.shouldMigrate(store.data.value))
    }

    @Test fun `existing settings migrate to ciphertext with the same endpoint and switch`() = runBlocking {
        val prefs = mutablePreferencesOf(
            stringPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_URL.name) to first.url,
            stringPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_KEY.name) to first.apiKey,
            stringPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_MODEL.name) to first.model,
            booleanPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_ENABLED.name) to true,
            booleanPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_VERIFIED.name) to true
        )
        val migration = EndpointCredentialsMigration { key }
        assertTrue(migration.shouldMigrate(prefs))
        store.data.value = migration.migrate(prefs)
        assertFalse(migration.shouldMigrate(store.data.value))
        assertFalse(store.data.value.asMap().values.contains(first.apiKey))
        assertEquals(EndpointSnapshot(first, enabled = true, verified = true), settings.snapshot.first())
    }
}
