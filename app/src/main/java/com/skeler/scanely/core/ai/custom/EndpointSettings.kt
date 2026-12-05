package com.skeler.scanely.core.ai.custom

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.skeler.scanely.settings.data.SettingsKeys
import com.skeler.scanely.settings.data.provider.settingsDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject

internal data class EndpointSnapshot(val credentials: ProviderCredentials, val enabled: Boolean, val verified: Boolean)

class EndpointSettings internal constructor(
    private val store: DataStore<Preferences>,
    private val encryptionKey: () -> SecretKey
) {
    @Inject constructor(@ApplicationContext context: Context) : this(context.settingsDataStore, ::endpointKey)

    val enabled = store.data.map { it[enabledKey] == true }
    internal val snapshot = store.data.map { prefs ->
        val credentials = prefs[sealedKey]?.let { open(it) } ?: ProviderCredentials()
        EndpointSnapshot(credentials, prefs[enabledKey] == true, prefs[verifiedKey] == true)
    }.flowOn(Dispatchers.IO)

    suspend fun save(credentials: ProviderCredentials) {
        store.edit {
            it[sealedKey] = withKeystore { seal(credentials, encryptionKey()) }
            legacyFields.forEach { field -> it.remove(stringPreferencesKey(field.name)) }
            it[verifiedKey] = true
            it[enabledKey] = true
        }
    }

    suspend fun disable() {
        store.edit { it[enabledKey] = false }
    }

    suspend fun clear() {
        store.edit {
            legacyFields.forEach { field -> it.remove(stringPreferencesKey(field.name)) }
            it.remove(sealedKey)
            it.remove(enabledKey)
            it.remove(verifiedKey)
        }
    }

    private fun open(encoded: String): ProviderCredentials? = try {
        val data = encoded.hexToByteArray()
        withKeystore {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey(), GCMParameterSpec(TAG_BITS, data, 0, IV_BYTES))
            val plain = cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES)
            Json.decodeFromString(ProviderCredentials.serializer(), plain.decodeToString())
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

private val enabledKey = booleanPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_ENABLED.name)
private val verifiedKey = booleanPreferencesKey(SettingsKeys.CUSTOM_PROVIDER_VERIFIED.name)
private val sealedKey = stringPreferencesKey("custom_endpoint_credentials_v1")
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val TAG_BITS = 128
private const val IV_BYTES = 12
private const val KEY_ALIAS = "scanly.custom.endpoint"

@Synchronized
private fun endpointKey(): SecretKey {
    val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (keys.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
    val spec = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .build()
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
        init(spec)
        generateKey()
    }
}

private fun seal(credentials: ProviderCredentials, key: SecretKey): String {
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, key)
    check(cipher.iv.size == IV_BYTES)
    val plain = Json.encodeToString(ProviderCredentials.serializer(), credentials).encodeToByteArray()
    return (cipher.iv + cipher.doFinal(plain)).toHexString()
}

private inline fun <T> withKeystore(block: () -> T): T = try {
    block()
} catch (e: GeneralSecurityException) {
    throw IOException(e)
} catch (e: ProviderException) {
    throw IOException(e)
}

private val legacyFields = listOf(
    SettingsKeys.CUSTOM_PROVIDER_URL,
    SettingsKeys.CUSTOM_PROVIDER_KEY,
    SettingsKeys.CUSTOM_PROVIDER_MODEL,
    SettingsKeys.CUSTOM_PROVIDER_PROTOCOL,
    SettingsKeys.CUSTOM_PROVIDER_AUTH_STYLE,
    SettingsKeys.CUSTOM_PROVIDER_AUTH_HEADER
)

internal class EndpointCredentialsMigration(
    private val key: () -> SecretKey = ::endpointKey
) : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        legacyFields.any { currentData[stringPreferencesKey(it.name)] != null }

    override suspend fun migrate(currentData: Preferences): Preferences {
        val migrated = currentData.toMutablePreferences()
        fun take(field: SettingsKeys) = migrated.remove(stringPreferencesKey(field.name)).orEmpty()
        val credentials = ProviderCredentials(
            take(SettingsKeys.CUSTOM_PROVIDER_URL),
            take(SettingsKeys.CUSTOM_PROVIDER_KEY),
            take(SettingsKeys.CUSTOM_PROVIDER_MODEL),
            ProviderProtocol.fromName(take(SettingsKeys.CUSTOM_PROVIDER_PROTOCOL)),
            AuthStyle.fromName(take(SettingsKeys.CUSTOM_PROVIDER_AUTH_STYLE)),
            take(SettingsKeys.CUSTOM_PROVIDER_AUTH_HEADER)
        )
        if (credentials != ProviderCredentials()) {
            try {
                migrated[sealedKey] = withKeystore { seal(credentials, key()) }
            } catch (_: IOException) {
                // Even unrelated preference writes must never persist the old plaintext key again.
                migrated[verifiedKey] = false
            }
        }
        return migrated
    }

    override suspend fun cleanUp() = Unit
}
