package app.pwhs.blockads.service.tailscale

enum class TaildropTransferStatus {
    PREPARING,
    SENDING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class TaildropTransferTask(
    val transferId: String,
    val peerId: Long,
    val peerName: String,
    val fileName: String,
    val sourceUri: String,
    val bytesSent: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val status: TaildropTransferStatus = TaildropTransferStatus.PREPARING,
    val errorMessage: String? = null,
    val startedAtMs: Long = System.currentTimeMillis(),
) {
    val isActive: Boolean
        get() = status == TaildropTransferStatus.PREPARING || status == TaildropTransferStatus.SENDING

    val progress: Float?
        get() = if (totalBytes > 0L) (bytesSent.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null

    val progressPercent: Int
        get() = progress?.let { (it * 100f).toInt().coerceIn(0, 100) } ?: 0
}
