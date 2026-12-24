package com.example.hokkeynapominanie

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Schedules the day-of-match and before-start reminders for upcoming matches. */
object ReminderScheduler {
    private const val CHANNEL_ID = "match_reminders"
    private const val GOAL_CHANNEL_ID = "match_goals"
    const val ACTION_REMIND = "com.example.hokkeynapominanie.REMIND"
    const val EXTRA_TITLE = "extra_title"
    const val EXTRA_TEXT = "extra_text"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.notif_channel_description)
            }
            manager.createNotificationChannel(channel)
        }
        if (manager.getNotificationChannel(GOAL_CHANNEL_ID) == null) {
            val goals = NotificationChannel(
                GOAL_CHANNEL_ID,
                context.getString(R.string.notif_goal_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.notif_goal_channel_description)
            }
            manager.createNotificationChannel(goals)
        }
    }

    fun goalChannelId(): String = GOAL_CHANNEL_ID

    fun reschedule(context: Context, matches: List<Match>) {
        ensureChannel(context)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        // Cancel alerts scheduled for the previous list.
        MatchStore.loadScheduledCodes(context).forEach { code ->
            alarmManager.cancel(pendingIntent(context, code, "", ""))
        }

        if (!MatchStore.remindersEnabled(context)) {
            MatchStore.saveScheduledCodes(context, emptyList())
            GoalNotifier.sync(context, matches)
            return
        }

        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
        val codes = mutableListOf<Int>()
        val dayMinutes = MatchStore.reminderDayMinutes(context).coerceIn(0, 23 * 60 + 59)
        val beforeMinutes = MatchStore.reminderBeforeMinutes(context).coerceAtLeast(0)
        val dayTime = LocalTime.of(dayMinutes / 60, dayMinutes % 60)

        matches.forEach { match ->
            if (match.startAt <= now) return@forEach
            val start = Instant.ofEpochMilli(match.startAt).atZone(zone)
            val timeText = start.format(timeFormat)

            val dayTrigger = start.toLocalDate()
                .atTime(dayTime)
                .atZone(zone)
                .toInstant()
                .toEpochMilli()
            if (dayTrigger > now) {
                val code = codeFor(match.id, 1)
                val title = context.getString(R.string.notif_today_title)
                val text = context.getString(
                    R.string.notif_today_text, match.teamA.name, match.teamB.name, timeText
                )
                if (schedule(alarmManager, code, dayTrigger, context, title, text)) codes.add(code)
            }

            val hourTrigger = match.startAt - beforeMinutes * 60 * 1000L
            if (hourTrigger > now) {
                val code = codeFor(match.id, 2)
                val title = context.getString(R.string.notif_hour_title)
                val text = context.getString(
                    R.string.notif_hour_text, match.teamA.name, match.teamB.name, timeText
                )
                if (schedule(alarmManager, code, hourTrigger, context, title, text)) codes.add(code)
            }
        }
        MatchStore.saveScheduledCodes(context, codes)
        GoalNotifier.sync(context, matches)
    }

    private fun codeFor(matchId: Long, type: Int): Int =
        ((matchId % 100_000_000L) * 10L + type).toInt() and 0x7FFFFFFF

    private fun schedule(
        alarmManager: AlarmManager,
        code: Int,
        triggerAt: Long,
        context: Context,
        title: String,
        text: String
    ): Boolean = runCatching {
        val pending = pendingIntent(context, code, title, text)
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
    }.isSuccess

    private fun pendingIntent(
        context: Context,
        code: Int,
        title: String,
        text: String
    ): PendingIntent {
        val intent = Intent(context, MatchReminderReceiver::class.java).apply {
            action = ACTION_REMIND
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_TEXT, text)
        }
        return PendingIntent.getBroadcast(
            context,
            code,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

class MatchReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra(ReminderScheduler.EXTRA_TITLE) ?: return
        val text = intent.getStringExtra(ReminderScheduler.EXTRA_TEXT) ?: ""

        ReminderScheduler.ensureChannel(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val openPending = PendingIntent.getActivity(
            context,
            5001,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, "match_reminders")
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val notification = builder
            .setSmallIcon(R.drawable.ic_stat_hockey)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openPending)
            .setAutoCancel(true)
            .build()

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { manager.notify((System.currentTimeMillis() % 100000).toInt(), notification) }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            ReminderScheduler.reschedule(context, MatchStore.loadMatches(context))
        }
    }
}

/** Checks the live score once a minute and sends a notification when a goal is scored. */
object GoalNotifier {
    private const val ACTION_GOAL_CHECK = "com.example.hokkeynapominanie.GOAL_CHECK"
    private const val REQUEST_CODE = 7301
    private const val CHECK_INTERVAL_MS = 60_000L

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, GoalCheckReceiver::class.java).apply {
            action = ACTION_GOAL_CHECK
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** Arms the goal check while a match is live; cancels it otherwise. */
    fun sync(context: Context, matches: List<Match>) {
        val app = context.applicationContext
        val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pending = pendingIntent(app)
        alarmManager.cancel(pending)
        if (!MatchStore.goalNotificationsEnabled(app)) return
        val now = System.currentTimeMillis()
        val live = matches.firstOrNull { it.state == "in_progress" }
        val at = if (live != null) {
            now + CHECK_INTERVAL_MS
        } else {
            // Start checking shortly after the next match begins.
            val next = matches.filter { it.startAt > now }.minByOrNull { it.startAt } ?: return
            next.startAt + 120_000L
        }
        runCatching {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }

    fun cancel(context: Context) {
        val app = context.applicationContext
        val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(pendingIntent(app))
    }

    fun notifyGoal(context: Context, match: Match, scoringTeam: String?) {
        ReminderScheduler.ensureChannel(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val openPending = PendingIntent.getActivity(
            context,
            5002,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = context.getString(R.string.notif_goal_title)
        val score = MatchFormat.scoreText(match)
        val text = context.getString(
            R.string.notif_goal_text,
            scoringTeam ?: "",
            match.teamA.name,
            score,
            match.teamB.name
        ).trim()
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, ReminderScheduler.goalChannelId())
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val notification = builder
            .setSmallIcon(R.drawable.ic_stat_hockey)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openPending)
            .setAutoCancel(true)
            .build()
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { manager.notify((match.id % 100000).toInt() + 40000, notification) }
    }
}

class GoalCheckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext
        Thread {
            try {
                if (!MatchStore.goalNotificationsEnabled(app)) return@Thread
                val team = MatchStore.loadTeam(app) ?: return@Thread
                val fresh = runCatching { KhlApi.fetchMatches(team.id) }.getOrNull()
                if (fresh != null) {
                    val stored = MatchStore.loadMatches(app).associateBy { it.id }
                    fresh.filter { it.state == "in_progress" }.forEach { live ->
                        val old = stored[live.id]
                        val oldA = old?.scoreA ?: 0
                        val oldB = old?.scoreB ?: 0
                        val newA = live.scoreA ?: 0
                        val newB = live.scoreB ?: 0
                        if (old != null && (newA + newB) > (oldA + oldB)) {
                            val scorer = when {
                                newA > oldA && newB <= oldB -> live.teamA.name
                                newB > oldB && newA <= oldA -> live.teamB.name
                                newA > oldA -> live.teamA.name
                                else -> live.teamB.name
                            }
                            GoalNotifier.notifyGoal(app, live, scorer)
                        }
                    }
                    MatchStore.saveMatches(app, fresh)
                    HockeyWidgetProvider.updateAll(app)
                }
                val stillLive = MatchStore.loadMatches(app).any { it.state == "in_progress" }
                if (stillLive && MatchStore.goalNotificationsEnabled(app)) {
                    GoalNotifier.sync(app, MatchStore.loadMatches(app))
                } else {
                    GoalNotifier.cancel(app)
                }
            } finally {
                pending.finish()
            }
        }.start()
    }
}
