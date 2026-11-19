package vasuki.nammabmtc.data.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PresetSyncWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val syncManager = PresetSyncManager(applicationContext)
        if (!syncManager.isScheduleEnabled()) {
            return@withContext Result.success()
        }

        val result = try {
            val syncedCount = syncManager.syncScheduledPresets()
            if (syncedCount >= 0) {
                Result.success()
            } else {
                Result.retry()
            }
        } catch (e: Exception) {
            Result.retry()
        }

        syncManager.scheduleNextDailyRun()
        result
    }

    companion object {
        const val WORK_NAME = "daily_preset_prefetch"
        const val TAG = "preset_sync"
    }
}
