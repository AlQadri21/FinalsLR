package com.finals.lr.scheduler

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.time.Instant

interface ScheduleAlarm {
    fun schedule(at: Instant)
    fun cancel()
}

class AlarmManagerScheduleAlarm(
    context: Context,
) : ScheduleAlarm {
    private val appContext = context.applicationContext
    private val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    override fun schedule(at: Instant) {
        val pendingIntent = receiverIntent(PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        val triggerAtMillis = at.toEpochMilli()
        alarmManager.setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            triggerAtMillis,
            pendingIntent,
        )
    }

    override fun cancel() {
        receiverIntent(PendingIntent.FLAG_NO_CREATE)?.let { existing ->
            alarmManager.cancel(existing)
            existing.cancel()
        }
    }

    private fun receiverIntent(flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(
            appContext,
            REQUEST_CODE,
            Intent(appContext, ScheduledRunReceiver::class.java),
            flags or PendingIntent.FLAG_IMMUTABLE,
        )

    private companion object {
        const val REQUEST_CODE = 9402
    }
}
