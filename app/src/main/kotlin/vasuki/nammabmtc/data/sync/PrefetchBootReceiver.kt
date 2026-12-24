package vasuki.nammabmtc.data.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import vasuki.nammabmtc.AppContainer

class PrefetchBootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        val action = intent?.action ?: return
        val forceReschedule =
            action == Intent.ACTION_TIME_CHANGED ||
                action == Intent.ACTION_TIMEZONE_CHANGED
        if (action == Intent.ACTION_BOOT_COMPLETED || forceReschedule) {
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    AppContainer
                        .get(context.applicationContext)
                        .syncManager
                        .reconcileSchedule(forceReschedule = forceReschedule)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }
}
