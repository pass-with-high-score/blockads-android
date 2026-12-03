package app.pwhs.blockads.protonvpn.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

private val Context.protonVpnDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "protonvpn_prefs"
)

class ProtonSessionStore internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val cacheDir: File? = null,
) {
    constructor(context: Context) : this(context.protonVpnDataStore, context.cacheDir)

    companion object {
        private val KEY_SESSION_JSON = stringPreferencesKey("session_json")
        private const val SERVERS_CACHE_FILE = "proton_servers_cache.json"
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
        withContext(Dispatchers.IO) {
            cacheFile()?.delete()
        }
    }

    suspend fun loadCachedServers(): List<ProtonLogicalServer> = withContext(Dispatchers.IO) {
        val file = cacheFile() ?: return@withContext emptyList()
        if (!file.exists()) return@withContext emptyList()
        runCatching {
            json.decodeFromString<List<ProtonLogicalServer>>(file.readText())
        }.getOrDefault(emptyList())
    }

    suspend fun saveCachedServers(servers: List<ProtonLogicalServer>) = withContext(Dispatchers.IO) {
        val file = cacheFile() ?: return@withContext
        runCatching {
            file.writeText(json.encodeToString(servers))
        }
    }

    private fun cacheFile(): File? = cacheDir?.let { File(it, SERVERS_CACHE_FILE) }
}
