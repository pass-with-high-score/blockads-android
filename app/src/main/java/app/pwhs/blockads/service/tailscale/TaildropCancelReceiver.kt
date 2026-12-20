package app.pwhs.blockads.service.tailscale

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.koin.core.context.GlobalContext

class TaildropCancelReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_CANCEL_TRANSFER) return
        GlobalContext.getOrNull()?.getOrNull<TaildropTransferManager>()?.cancelCurrent()
    }

    companion object {
        const val ACTION_CANCEL_TRANSFER = "app.pwhs.blockads.ACTION_CANCEL_TAILDROP_TRANSFER"
    }
}
