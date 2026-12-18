package app.pwhs.shared.data.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable
import java.util.UUID

@Entity(
    tableName = "vpn_servers",
    indices = [
        Index("provider"),
        Index("application"),
        Index("countryCode")
    ]
)
@Serializable
data class VpnServerEntry(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val provider: String,
    val application: String = "",
    val country: String = "",
    val countryCode: String = "",
    val host: String,
    val port: Int = 443,
    val protocol: String = "socks5",
    val requiresAuth: Boolean = false,
    val zeroLogging: Boolean = false,
    val auditUrl: String = "",
    val latencyMs: Long? = null,
    val availabilityPercent: Int? = null,
    val activeSessions: Int = 0,
    val isOnline: Boolean? = null,
    val lastCheckedMs: Long = 0,
    val source: String = "custom",
    val notes: String = "",
    val usernameEnc: String = "",
    val passwordEnc: String = "",
    val openVpnConfig: String = "",
    val wireGuardConfig: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val hasSavedCredentials: Boolean
        get() = usernameEnc.isNotEmpty() || passwordEnc.isNotEmpty()
}
