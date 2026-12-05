package com.skeler.scanely.settings.data.provider

import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import com.skeler.scanely.core.ai.custom.EndpointCredentialsMigration

val Context.settingsDataStore by preferencesDataStore(
    name = "settings",
    produceMigrations = { listOf(EndpointCredentialsMigration()) }
)
