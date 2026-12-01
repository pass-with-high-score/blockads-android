package app.pwhs.blockadstv.data.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class PortDirection { OUTBOUND, INBOUND }

enum class PortProtocol { ANY, TCP, UDP }

enum class PortAction { ALLOW, BLOCK }

/**
 * One port permission. An empty [packageName] applies the rule to every app;
 * otherwise the rule only governs the app owning that package.
 */
@Entity(
    tableName = "port_rules",
    indices = [Index(value = ["packageName"]), Index(value = ["presetId"])]
)
data class PortRule(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String = "",
    val direction: PortDirection = PortDirection.OUTBOUND,
    val protocol: PortProtocol = PortProtocol.ANY,
    val portStart: Int,
    val portEnd: Int = portStart,
    val action: PortAction = PortAction.BLOCK,
    val isEnabled: Boolean = true,
    val presetId: String = "",
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis()
) {
    val portRange: String
        get() = if (portStart == portEnd) portStart.toString() else "$portStart-$portEnd"

    fun covers(port: Int): Boolean = port in portStart..portEnd

    companion object {
        const val ALL_APPS = ""
    }
}
