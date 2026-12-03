package app.pwhs.blockads.data.datastore.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class PortFirewallPreferences(private val dataStore: DataStore<Preferences>) {

    val enabled: Flow<Boolean> = dataStore.data.map { it[KEY_ENABLED] ?: false }
    val strict: Flow<Boolean> = dataStore.data.map { it[KEY_STRICT] ?: true }
    val platform: Flow<String> = dataStore.data.map { it[KEY_PLATFORM] ?: "" }
    val defaultsSeeded: Flow<Boolean> = dataStore.data.map { it[KEY_SEEDED] ?: false }

    suspend fun setEnabled(value: Boolean) = dataStore.edit { it[KEY_ENABLED] = value }

    suspend fun setStrict(value: Boolean) = dataStore.edit { it[KEY_STRICT] = value }

    suspend fun setPlatform(value: String) = dataStore.edit { it[KEY_PLATFORM] = value }

    suspend fun markDefaultsSeeded() = dataStore.edit { it[KEY_SEEDED] = true }

    suspend fun isEnabledSnapshot(): Boolean = enabled.first()

    suspend fun isStrictSnapshot(): Boolean = strict.first()

    suspend fun platformSnapshot(): String = platform.first()

    suspend fun areDefaultsSeededSnapshot(): Boolean = defaultsSeeded.first()

    private companion object {
        val KEY_ENABLED = booleanPreferencesKey("port_firewall_enabled")
        val KEY_STRICT = booleanPreferencesKey("port_firewall_strict")
        val KEY_SEEDED = booleanPreferencesKey("port_firewall_defaults_seeded")
        val KEY_PLATFORM = stringPreferencesKey("port_firewall_platform")
    }
}
