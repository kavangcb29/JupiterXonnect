package dev.jupiter.xonnect.data

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.jupiter.xonnect.R
import dev.jupiter.xonnect.state.BridgeSettings
import dev.jupiter.xonnect.state.PrefsStore
import dev.jupiter.xonnect.state.RideStateStore
import dev.jupiter.xonnect.ui.MainActivity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

enum class ReminderUrgency {
    NORMAL,
    DUE_SOON,
    OVERDUE,
}

data class MaintenanceItemStatus(
    val title: String,
    val subtitle: String,
    val urgency: ReminderUrgency,
)

data class MaintenanceOverview(
    val serviceKmStatus: MaintenanceItemStatus,
    val serviceDateStatus: MaintenanceItemStatus?,
    val insuranceStatus: MaintenanceItemStatus,
    val pucStatus: MaintenanceItemStatus,
)

/**
 * Proactive odometer, service-date, insurance, and PUC expiry reminder engine (`AlarmManager` + Notifications)
 * and shared UI subtext summarizer modeled after `sameeramperera/Disha`'s `ServiceReminder`.
 */
class MaintenanceReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != ACTION_CHECK_MAINTENANCE &&
            action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        MaintenanceReminderScheduler.evaluateAndSchedule(context)
    }

    companion object {
        const val ACTION_CHECK_MAINTENANCE = "dev.jupiter.xonnect.CHECK_MAINTENANCE"
    }
}

object MaintenanceReminderScheduler {
    private const val CHANNEL_ID = "jupiter_maintenance_reminders"
    private const val NOTIF_ID_SERVICE_ODO = 12601
    private const val NOTIF_ID_SERVICE_DATE = 12602
    private const val NOTIF_ID_INSURANCE = 12603
    private const val NOTIF_ID_PUC = 12604

    private const val SERVICE_KM_AHEAD = 500.0
    private const val DATE_SOON_DAYS = 7
    private const val PREF_REMINDERS = "jupiter_xonnect_reminders"
    private const val REMINDER_HOUR_AM = 9

    fun computeOverview(
        settings: BridgeSettings,
        currentOdoKm: Double?,
        ecuServiceDue: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): MaintenanceOverview {
        val nextDueOdo = settings.lastServiceOdoKm?.let { it + settings.serviceIntervalKm }
        val remKm = if (nextDueOdo != null && currentOdoKm != null) nextDueOdo - currentOdoKm else null
        val odoStatus = when {
            ecuServiceDue -> MaintenanceItemStatus(
                title = "Cluster Service Alert",
                subtitle = if (remKm != null) "ECU wrench ON (${remKm.roundToInt()} km to target)" else "ECU wrench icon is active",
                urgency = ReminderUrgency.OVERDUE,
            )
            remKm != null && remKm <= 0.0 -> MaintenanceItemStatus(
                title = "Service Overdue",
                subtitle = "Overdue by ${(-remKm).roundToInt()} km (target ${nextDueOdo!!.roundToInt()} km)",
                urgency = ReminderUrgency.OVERDUE,
            )
            remKm != null && remKm <= SERVICE_KM_AHEAD -> MaintenanceItemStatus(
                title = "Service Due Soon",
                subtitle = "${remKm.roundToInt()} km left (due at ${nextDueOdo!!.roundToInt()} km)",
                urgency = ReminderUrgency.DUE_SOON,
            )
            remKm != null -> MaintenanceItemStatus(
                title = "Odometer On Track",
                subtitle = "${remKm.roundToInt()} km left (due at ${nextDueOdo!!.roundToInt()} km)",
                urgency = ReminderUrgency.NORMAL,
            )
            else -> MaintenanceItemStatus(
                title = "Odometer Target Unset",
                subtitle = "Tap Edit or Mark Serviced Now (${settings.serviceIntervalKm} km interval)",
                urgency = ReminderUrgency.NORMAL,
            )
        }

        val svcDateStatus = settings.nextServiceDate.trim().takeIf { it.isNotBlank() }?.let { raw ->
            evaluateDateStatus("Next Service Date", raw, dueSoonDays = DATE_SOON_DAYS, nowMs = nowMs)
        }
        val insStatus = evaluateDateStatus("Insurance", settings.insuranceExpiry, dueSoonDays = DATE_SOON_DAYS, nowMs = nowMs)
        val pucStatus = evaluateDateStatus("PUC Certificate", settings.pucExpiry, dueSoonDays = DATE_SOON_DAYS, nowMs = nowMs)
        return MaintenanceOverview(
            serviceKmStatus = odoStatus,
            serviceDateStatus = svcDateStatus,
            insuranceStatus = insStatus,
            pucStatus = pucStatus,
        )
    }

    fun evaluateDateStatus(
        label: String,
        rawDate: String,
        dueSoonDays: Int = DATE_SOON_DAYS,
        nowMs: Long = System.currentTimeMillis(),
    ): MaintenanceItemStatus {
        val clean = rawDate.trim()
        if (clean.isBlank()) {
            return MaintenanceItemStatus(
                title = "$label Not Set",
                subtitle = "Add expiry date in Edit to arm reminders",
                urgency = ReminderUrgency.NORMAL,
            )
        }
        val targetStart = parseDateDayStartMs(clean)
            ?: return MaintenanceItemStatus(
                title = "$label ($clean)",
                subtitle = "Use YYYY-MM-DD (e.g. 2027-06-15) for proactive alerts",
                urgency = ReminderUrgency.NORMAL,
            )

        val todayStart = startOfDayMs(nowMs)
        val daysDelta = ((targetStart - todayStart) / 86_400_000L).toInt()
        return when {
            daysDelta < 0 -> MaintenanceItemStatus(
                title = "$label Expired",
                subtitle = "Expired ${-daysDelta}d ago ($clean)",
                urgency = ReminderUrgency.OVERDUE,
            )
            daysDelta == 0 -> MaintenanceItemStatus(
                title = "$label Due Today",
                subtitle = "Expires today ($clean)",
                urgency = ReminderUrgency.OVERDUE,
            )
            daysDelta == 1 -> MaintenanceItemStatus(
                title = "$label Tomorrow",
                subtitle = "1 day remaining ($clean)",
                urgency = ReminderUrgency.DUE_SOON,
            )
            daysDelta <= dueSoonDays -> MaintenanceItemStatus(
                title = "$label Due Soon",
                subtitle = "$daysDelta days left ($clean)",
                urgency = ReminderUrgency.DUE_SOON,
            )
            else -> MaintenanceItemStatus(
                title = "$label Valid",
                subtitle = "$daysDelta days left ($clean)",
                urgency = ReminderUrgency.NORMAL,
            )
        }
    }

    fun evaluateAndSchedule(
        context: Context,
        settings: BridgeSettings = PrefsStore.load(context),
        overrideOdoKm: Double? = null,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val odoKm = overrideOdoKm
            ?: PrefsStore.loadTelemetrySnapshot(context)?.odometerKm
            ?: RideStateStore.state.value.telemetry.odometerKm
        val overview = computeOverview(settings, odoKm, nowMs = nowMs)
        val prefs = context.getSharedPreferences(PREF_REMINDERS, Context.MODE_PRIVATE)

        // 1. Odometer-based check (within 500 km ahead or overdue)
        val nextDueOdo = settings.lastServiceOdoKm?.let { it + settings.serviceIntervalKm }
        if (nextDueOdo != null && odoKm != null && (nextDueOdo - odoKm) <= SERVICE_KM_AHEAD) {
            val milestoneKey = "${nextDueOdo.roundToInt()}:${if (odoKm >= nextDueOdo) "overdue" else "soon"}"
            if (prefs.getString("last_odo_alert", "") != milestoneKey) {
                prefs.edit().putString("last_odo_alert", milestoneKey).apply()
                postReminderNotification(
                    context = context,
                    id = NOTIF_ID_SERVICE_ODO,
                    title = if (odoKm >= nextDueOdo) "Scooter Service Overdue" else "Scooter Service Due Soon",
                    text = overview.serviceKmStatus.subtitle,
                )
            }
        }

        // 2. Date-based checks: Service Date, Insurance, and PUC
        val dateItems = listOfNotNull(
            settings.nextServiceDate.trim().takeIf { it.isNotBlank() }?.let {
                Triple("svc_date", NOTIF_ID_SERVICE_DATE, "Service Reminder")
            } to settings.nextServiceDate,
            settings.insuranceExpiry.trim().takeIf { it.isNotBlank() }?.let {
                Triple("ins_date", NOTIF_ID_INSURANCE, "Insurance Expiry Reminder")
            } to settings.insuranceExpiry,
            settings.pucExpiry.trim().takeIf { it.isNotBlank() }?.let {
                Triple("puc_date", NOTIF_ID_PUC, "PUC Certificate Reminder")
            } to settings.pucExpiry,
        )

        var earliestAlarmMs: Long? = null
        val todayStart = startOfDayMs(nowMs)

        dateItems.forEach { (meta, rawDate) ->
            val (keyPrefix, notifId, notifTitle) = meta ?: return@forEach
            val targetStart = parseDateDayStartMs(rawDate) ?: return@forEach
            val daysLeft = ((targetStart - todayStart) / 86_400_000L).toInt()

            if (daysLeft in listOf(-7, -3, -1, 0, 1, 7) || (daysLeft <= 0 && daysLeft % 7 == 0)) {
                val stampKey = "$rawDate:$daysLeft"
                if (prefs.getString("last_$keyPrefix", "") != stampKey) {
                    val status = evaluateDateStatus(notifTitle.substringBefore(" "), rawDate, nowMs = nowMs)
                    if (nowMs >= reminderMorningAtDayMs(todayStart) || daysLeft <= 1) {
                        prefs.edit().putString("last_$keyPrefix", stampKey).apply()
                        postReminderNotification(context, notifId, status.title, status.subtitle)
                    }
                }
            }

            // Compute next proactive 9:00 AM trigger (7 days before, 1 day before, or expiry day)
            val candidateDays = listOf(-7, -1, 0).map { offset ->
                reminderMorningAtDayMs(targetStart + offset * 86_400_000L)
            }
            candidateDays.filter { it > nowMs }.minOrNull()?.let { nextTrigger ->
                earliestAlarmMs = if (earliestAlarmMs == null) nextTrigger else minOf(earliestAlarmMs!!, nextTrigger)
            }
        }

        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            context,
            12610,
            Intent(context, MaintenanceReminderReceiver::class.java).apply {
                action = MaintenanceReminderReceiver.ACTION_CHECK_MAINTENANCE
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val alarmAt = earliestAlarmMs
        if (alarmAt != null) {
            runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarmAt, pi) }
        } else {
            runCatching { am.cancel(pi) }
        }
    }

    private fun reminderMorningAtDayMs(dayStartMs: Long): Long =
        dayStartMs + REMINDER_HOUR_AM * 3_600_000L

    private fun startOfDayMs(timeMs: Long): Long = Calendar.getInstance().apply {
        timeInMillis = timeMs
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun parseDateDayStartMs(raw: String): Long? {
        val clean = raw.trim()
        if (clean.isBlank()) return null
        val patterns = listOf("yyyy-MM-dd", "dd-MM-yyyy", "dd/MM/yyyy", "yyyy/MM/dd")
        for (pat in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pat, Locale.US).apply { isLenient = false }.parse(clean)
            }.getOrNull()
            if (parsed != null) return startOfDayMs(parsed.time)
        }
        return null
    }

    private fun postReminderNotification(context: Context, id: Int, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Service, Insurance & PUC Reminders",
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
        val openIntent = PendingIntent.getActivity(
            context,
            id,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()
        runCatching { nm.notify(id, notif) }
    }
}
