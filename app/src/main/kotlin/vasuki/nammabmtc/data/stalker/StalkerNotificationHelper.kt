package vasuki.nammabmtc.data.stalker

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import vasuki.nammabmtc.MainActivity
import vasuki.nammabmtc.R

class StalkerNotificationHelper(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun ensureChannels() {
        val liveChannel =
            NotificationChannel(
                CHANNEL_LIVE_ID,
                "Bus Stalker Live Status",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Ongoing ETA updates while stalking a bus"
                setShowBadge(false)
            }

        val alertsChannel =
            NotificationChannel(
                CHANNEL_ALERTS_ID,
                "Bus Stalker Stop & Arrival Alerts",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Alerts when a stalked bus reaches stops or arrives at your target"
            }

        notificationManager.createNotificationChannel(liveChannel)
        notificationManager.createNotificationChannel(alertsChannel)
    }

    fun buildOngoingNotification(state: StalkerState): Notification {
        ensureChannels()
        val target = state.target
        val title =
            when (target) {
                is StalkerTarget.Vehicle -> {
                    val route =
                        target.routeNo
                            ?.takeIf { it.isNotBlank() }
                            ?.let { " · $it" }
                            .orEmpty()
                    "Stalking ${target.vehicleRegNo}$route"
                }

                is StalkerTarget.Route -> {
                    val bus =
                        state.trackedVehicleRegNo
                            ?.takeIf { it.isNotBlank() }
                            ?.let { " · $it" }
                            .orEmpty()
                    "Stalking ${target.routeNo}$bus"
                }

                null -> {
                    "Bus Stalker Active"
                }
            }

        val etaPart =
            when (val mins = state.etaMinutesToTarget) {
                null -> state.statusText.ifBlank { "Checking live bus ETA..." }
                0 -> "Arriving now at ${target?.targetStationName.orEmpty()}"
                1 -> "In ~1 min to ${target?.targetStationName.orEmpty()}"
                else -> "In ~$mins mins to ${target?.targetStationName.orEmpty()}"
            }

        val detailLines =
            buildList {
                add(etaPart)
                state.stopsRemaining?.let { remaining ->
                    if (remaining > 0) {
                        add("$remaining stop${if (remaining == 1) "" else "s"} away")
                    }
                }
                state.currentStopName?.takeIf { it.isNotBlank() }?.let {
                    add("Current: $it")
                }
                state.etaClockTime?.takeIf { it.isNotBlank() }?.let {
                    add("ETA: $it")
                }
            }
        val expandedText = detailLines.joinToString(" · ")

        val stopIntent =
            Intent(appContext, BusStalkerService::class.java).apply {
                action = BusStalkerService.ACTION_STOP
            }
        val stopPendingIntent =
            PendingIntent.getService(
                appContext,
                REQ_STOP,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val contentPendingIntent = buildContentIntent(target)

        return NotificationCompat
            .Builder(appContext, CHANNEL_LIVE_ID)
            .setSmallIcon(R.drawable.ic_notification_logo)
            .setContentTitle(title)
            .setContentText(etaPart)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedText))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "Stop", stopPendingIntent)
            .build()
    }

    fun postAlert(
        title: String,
        body: String,
        target: StalkerTarget?,
        silentUpdate: Boolean = false,
    ) {
        if (!hasPostPermission()) return
        ensureChannels()

        val notification =
            NotificationCompat
                .Builder(appContext, CHANNEL_ALERTS_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setSilent(silentUpdate)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(buildContentIntent(target))
                .build()

        NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID_ALERT, notification)
    }

    fun clearAlerts() {
        notificationManager.cancel(NOTIFICATION_ID_ALERT)
    }

    fun cancelOngoing() {
        notificationManager.cancel(NOTIFICATION_ID_ONGOING)
    }

    private fun buildContentIntent(target: StalkerTarget?): PendingIntent {
        val intent =
            Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                when (target) {
                    is StalkerTarget.Vehicle -> {
                        putExtra(EXTRA_STALK_MODE, StalkerMode.VEHICLE.name)
                        putExtra(EXTRA_VEHICLE_ID, target.vehicleId)
                        putExtra(EXTRA_VEHICLE_REG_NO, target.vehicleRegNo)
                    }

                    is StalkerTarget.Route -> {
                        putExtra(EXTRA_STALK_MODE, StalkerMode.ROUTE.name)
                        putExtra(EXTRA_ROUTE_NO, target.routeNo)
                        putExtra(EXTRA_ROUTE_PARENT_ID, target.routeParentId)
                        putExtra(EXTRA_DIRECTION, target.direction)
                    }

                    null -> {
                        Unit
                    }
                }
            }
        return PendingIntent.getActivity(
            appContext,
            REQ_CONTENT,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun hasPostPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    companion object {
        const val CHANNEL_LIVE_ID = "stalker_live"
        const val CHANNEL_ALERTS_ID = "stalker_alerts"
        const val NOTIFICATION_ID_ONGOING = 4001
        const val NOTIFICATION_ID_ALERT = 4002
        const val EXTRA_STALK_MODE = "extra_stalk_mode"
        const val EXTRA_VEHICLE_ID = "extra_stalk_vehicle_id"
        const val EXTRA_VEHICLE_REG_NO = "extra_stalk_vehicle_reg_no"
        const val EXTRA_ROUTE_NO = "extra_stalk_route_no"
        const val EXTRA_ROUTE_PARENT_ID = "extra_stalk_route_parent_id"
        const val EXTRA_DIRECTION = "extra_stalk_direction"
        private const val REQ_STOP = 4101
        private const val REQ_CONTENT = 4102
    }
}
