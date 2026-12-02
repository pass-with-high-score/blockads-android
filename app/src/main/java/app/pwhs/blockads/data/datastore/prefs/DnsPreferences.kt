package app.pwhs.blockads.data.datastore.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.pwhs.blockads.data.entities.DnsProtocol
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class DnsPreferences(private val dataStore: DataStore<Preferences>) {

    companion object {
        val KEY_UPSTREAM_DNS = stringPreferencesKey("upstream_dns")
        val KEY_FALLBACK_DNS = stringPreferencesKey("fallback_dns")
        val KEY_DNS_PROTOCOL = stringPreferencesKey("dns_protocol")
        val KEY_DOH_URL = stringPreferencesKey("doh_url")
        val KEY_DNS_PROVIDER_ID = stringPreferencesKey("dns_provider_id")
        val KEY_DNS_RESPONSE_TYPE = stringPreferencesKey("dns_response_type")
        val KEY_SPLIT_DNS_ZONES = stringPreferencesKey("split_dns_zones")
        val KEY_BLOCK_DOH_BYPASS = booleanPreferencesKey("block_doh_bypass")
        val KEY_BLOCK_WEBRTC_LEAK = booleanPreferencesKey("block_webrtc_leak")
        val KEY_ODOH_RELAY_URL = stringPreferencesKey("odoh_relay_url")

        const val DNS_RESPONSE_NXDOMAIN = "nxdomain"
        const val DNS_RESPONSE_REFUSED = "refused"
        const val DNS_RESPONSE_CUSTOM_IP = "custom_ip"

        const val DEFAULT_UPSTREAM_DNS = "9.9.9.9"
        const val DEFAULT_FALLBACK_DNS = "94.140.14.14"
        const val DEFAULT_DNS_PROTOCOL = "PLAIN"
        const val DEFAULT_DOH_URL = "https://dns.quad9.net/dns-query"
        const val DEFAULT_ODOH_RELAY_URL = ""

        fun reset(prefs: MutablePreferences) {
            prefs.remove(KEY_UPSTREAM_DNS)
            prefs.remove(KEY_FALLBACK_DNS)
            prefs.remove(KEY_DNS_PROTOCOL)
            prefs.remove(KEY_DOH_URL)
            prefs.remove(KEY_DNS_PROVIDER_ID)
            prefs.remove(KEY_DNS_RESPONSE_TYPE)
            prefs.remove(KEY_SPLIT_DNS_ZONES)
            prefs.remove(KEY_BLOCK_DOH_BYPASS)
            prefs.remove(KEY_BLOCK_WEBRTC_LEAK)
            prefs.remove(KEY_ODOH_RELAY_URL)
        }
    }

    val upstreamDns: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_UPSTREAM_DNS] ?: DEFAULT_UPSTREAM_DNS
    }

    val fallbackDns: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_FALLBACK_DNS] ?: DEFAULT_FALLBACK_DNS
    }

    val dnsProtocol: Flow<DnsProtocol> = dataStore.data.map { prefs ->
        val protocolString = prefs[KEY_DNS_PROTOCOL] ?: DEFAULT_DNS_PROTOCOL
        try {
            DnsProtocol.valueOf(protocolString)
        } catch (_: IllegalArgumentException) {
            DnsProtocol.PLAIN
        }
    }

    val dohUrl: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_DOH_URL] ?: DEFAULT_DOH_URL
    }

    val odohRelayUrl: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_ODOH_RELAY_URL] ?: DEFAULT_ODOH_RELAY_URL
    }

    val dnsProviderId: Flow<String?> = dataStore.data.map { prefs ->
        prefs[KEY_DNS_PROVIDER_ID]
    }

    val dnsResponseType: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_DNS_RESPONSE_TYPE] ?: DNS_RESPONSE_CUSTOM_IP
    }

    val splitDnsZones: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_SPLIT_DNS_ZONES] ?: ""
    }

    suspend fun setOdohRelayUrl(url: String) {
        dataStore.edit { prefs ->
            prefs[KEY_ODOH_RELAY_URL] = url
        }
    }


    suspend fun setUpstreamDns(dns: String) {
        dataStore.edit { prefs ->
            prefs[KEY_UPSTREAM_DNS] = dns
        }
    }

    suspend fun setFallbackDns(dns: String) {
        dataStore.edit { prefs ->
            prefs[KEY_FALLBACK_DNS] = dns
        }
    }

    suspend fun setDnsProtocol(protocol: DnsProtocol) {
        dataStore.edit { prefs ->
            prefs[KEY_DNS_PROTOCOL] = protocol.name
        }
    }

    suspend fun setDohUrl(url: String) {
        dataStore.edit { prefs ->
            prefs[KEY_DOH_URL] = url
        }
    }

    suspend fun setDnsProviderId(providerId: String?) {
        dataStore.edit { prefs ->
            if (providerId == null) {
                prefs.remove(KEY_DNS_PROVIDER_ID)
            } else {
                prefs[KEY_DNS_PROVIDER_ID] = providerId
            }
        }
    }

    suspend fun setDnsResponseType(responseType: String) {
        dataStore.edit { prefs ->
            prefs[KEY_DNS_RESPONSE_TYPE] = responseType
        }
    }

    suspend fun setSplitDnsZones(zones: String) {
        dataStore.edit { prefs ->
            prefs[KEY_SPLIT_DNS_ZONES] = zones
        }
    }

    // Default on: an app-side DoH resolver would otherwise see every query
    // before the engine can filter it.
    val blockDohBypass: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_BLOCK_DOH_BYPASS] ?: true
    }

    suspend fun setBlockDohBypass(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_BLOCK_DOH_BYPASS] = enabled
        }
    }

    suspend fun getBlockDohBypassSnapshot(): Boolean =
        dataStore.data.map { it[KEY_BLOCK_DOH_BYPASS] ?: true }.first()

    val blockWebRtcLeak: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_BLOCK_WEBRTC_LEAK] ?: false
    }

    suspend fun setBlockWebRtcLeak(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_BLOCK_WEBRTC_LEAK] = enabled
        }
    }

    suspend fun getBlockWebRtcLeakSnapshot(): Boolean =
        dataStore.data.map { it[KEY_BLOCK_WEBRTC_LEAK] ?: false }.first()

    suspend fun reset() {
        dataStore.edit { reset(it) }
    }
}
