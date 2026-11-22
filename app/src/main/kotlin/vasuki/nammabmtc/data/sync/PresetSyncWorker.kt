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

        val selectedIds = syncManager.getScheduledPresetIds()
        val targets = if (selectedIds.isNotEmpty()) {
            syncManager.presetsRepository.presets.value.filter { it.id in selectedIds }
        } else {
            syncManager.presetsRepository.presets.value.filter { it.pinned }
        }

        if (targets.isEmpty()) {
            syncManager.scheduleNextDailyRun()
            return@withContext Result.success()
        }

        try {
            val syncedCount = syncManager.syncScheduledPresets()
            if (syncedCount > 0) {
                syncManager.scheduleNextDailyRun()
                Result.success()
            } else {
                if (runAttemptCount >= 3) {
                    syncManager.scheduleNextDailyRun()
                    Result.failure()
                } else {
                    Result.retry()
                }
            }
        } catch (e: Exception) {
            if (runAttemptCount >= 3) {
                syncManager.scheduleNextDailyRun()
                Result.failure()
            } else {
                Result.retry()
            }
        }
    }
    companion object {
        const val WORK_NAME = "daily_preset_prefetch"
        const val TAG = "preset_sync"
    }
}
