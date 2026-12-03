package app.pwhs.blockads.protonvpn.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.protonVpnDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "protonvpn_prefs"
)

class ProtonSessionStore internal constructor(
    private val dataStore: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.protonVpnDataStore)

    companion object {
        private val KEY_SESSION_JSON = stringPreferencesKey("session_json")
        private val json = Json { ignoreUnknownKeys = true }
    }

    val session: Flow<ProtonSession?> = dataStore.data.map { prefs ->
        prefs[KEY_SESSION_JSON]?.let { raw ->
            runCatching { json.decodeFromString<ProtonSession>(raw) }.getOrNull()
        }
    }

    suspend fun getSessionSnapshot(): ProtonSession? = session.first()

    suspend fun saveSession(session: ProtonSession) {
        dataStore.edit { prefs ->
            prefs[KEY_SESSION_JSON] = json.encodeToString(session)
        }
    }

    suspend fun clearSession() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_SESSION_JSON)
        }
    }
}
