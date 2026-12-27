package com.example.hokkeynapominanie

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import java.time.LocalDate
import java.time.ZoneId

/**
 * Compact 3x1 widget. Starts on the nearest match (live or next upcoming).
 * Swipe left/right on the widget or use the corner arrows to walk past and future matches.
 */
class HockeyWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { appWidgetManager.updateAppWidget(it, buildViews(context, it)) }
        WidgetUpdater.requestRefresh(context)
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        // A freshly added widget starts from the nearest match.
        MatchStore.setWidgetMatchId(context, 0L)
        WidgetUpdater.requestRefresh(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetUpdater.cancel(context)
    }

    companion object {
        const val ACTION_PREV = "com.example.hokkeynapominanie.WIDGET_PREV"
        const val ACTION_NEXT = "com.example.hokkeynapominanie.WIDGET_NEXT"

        /** Past matches plus upcoming ones, in chronological order, without duplicates. */
        fun matchList(context: Context): List<Match> {
            val byId = LinkedHashMap<Long, Match>()
            MatchStore.loadHistory(context).forEach { byId[it.id] = it }
            MatchStore.loadMatches(context).forEach { byId[it.id] = it }
            return byId.values.sortedBy { it.startAt }
        }

        /** Index of the live match, otherwise the next upcoming match, otherwise the last one. */
        fun nearestIndex(list: List<Match>, now: Long = System.currentTimeMillis()): Int {
            if (list.isEmpty()) return -1
            val live = list.indexOfFirst { it.state == "in_progress" }
            if (live >= 0) return live
            val upcoming = list.indexOfFirst { it.startAt > now }
            if (upcoming >= 0) return upcoming
            return list.lastIndex
        }

        /** Index of the saved match or the nearest one. */
        fun selectedIndex(context: Context, list: List<Match>): Int {
            if (list.isEmpty()) return -1
            val selectedId = MatchStore.widgetMatchId(context)
            if (selectedId != 0L) {
                val found = list.indexOfFirst { it.id == selectedId }
                if (found >= 0) return found
            }
            return nearestIndex(list)
        }

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, HockeyWidgetProvider::class.java))
            if (ids.isEmpty()) return
            ids.forEach { id -> manager.updateAppWidget(id, buildViews(context, id)) }
            manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_flipper)
        }

        fun buildViews(context: Context, widgetId: Int): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_hockey)

            val service = Intent(context, MatchWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                data = Uri.parse("khlwidget://match/$widgetId")
            }
            views.setRemoteAdapter(R.id.widget_flipper, service)
            views.setPendingIntentTemplate(R.id.widget_flipper, openApp(context))

            val list = matchList(context)
            val navVisibility = if (list.size > 1) View.VISIBLE else View.GONE
            views.setViewVisibility(R.id.widget_prev, navVisibility)
            views.setViewVisibility(R.id.widget_next, navVisibility)

            if (list.isNotEmpty()) {
                val index = selectedIndex(context, list)
                views.setDisplayedChild(R.id.widget_flipper, index)
                bindNav(context, views, index, list.size)
            }
            return views
        }

        private fun openApp(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            return PendingIntent.getActivity(
                context,
                7100,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun bindNav(context: Context, views: RemoteViews, index: Int, size: Int) {
            val prevIntent = Intent(context, WidgetNavReceiver::class.java).apply {
                action = ACTION_PREV
                putExtra(WidgetNavReceiver.EXTRA_INDEX, index)
                putExtra(WidgetNavReceiver.EXTRA_SIZE, size)
            }
            val nextIntent = Intent(context, WidgetNavReceiver::class.java).apply {
                action = ACTION_NEXT
                putExtra(WidgetNavReceiver.EXTRA_INDEX, index)
                putExtra(WidgetNavReceiver.EXTRA_SIZE, size)
            }
            views.setOnClickPendingIntent(
                R.id.widget_prev,
                PendingIntent.getBroadcast(
                    context, 7101, prevIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            views.setOnClickPendingIntent(
                R.id.widget_next,
                PendingIntent.getBroadcast(
                    context, 7102, nextIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
        }
    }
}

/** Supplies match pages to the swipeable widget. */
class MatchWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        MatchViewsFactory(applicationContext)
}

class MatchViewsFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {
    private var matches: List<Match> = emptyList()
    private var team: Team? = null

    override fun onCreate() {
        reload()
    }

    override fun onDataSetChanged() {
        reload()
    }

    private fun reload() {
        team = MatchStore.loadTeam(context)
        matches = if (team == null) emptyList() else HockeyWidgetProvider.matchList(context)
    }

    override fun onDestroy() {
        matches = emptyList()
    }

    override fun getCount(): Int {
        if (team == null) return 1
        return if (matches.isEmpty()) 1 else matches.size
    }

    override fun getViewAt(position: Int): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_hockey_item)
        views.setOnClickFillInIntent(R.id.widget_item_root, Intent())

        val t = team
        if (t == null) {
            bindEmpty(context, views, null, context.getString(R.string.widget_no_team), teamB = null)
            return views
        }
        if (matches.isEmpty()) {
            views.setTextViewText(R.id.widget_name_a, t.name)
            bindEmpty(context, views, t, context.getString(R.string.widget_no_matches), teamB = null)
            return views
        }
        val match = matches.getOrNull(position) ?: return views
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()

        views.setTextViewText(R.id.widget_name_a, match.teamA.name)
        views.setTextViewText(R.id.widget_name_b, match.teamB.name)
        bindTeam(context, views, false, match.teamA)
        bindTeam(context, views, true, match.teamB)

        val date = MatchFormat.startZoned(match, zone).toLocalDate()
        val today = LocalDate.now(zone)
        val dateText = when {
            date == today -> context.getString(R.string.widget_chip_today)
            date == today.plusDays(1) -> context.getString(R.string.widget_chip_tomorrow)
            else -> MatchFormat.dateShort(date)
        }
        val counter = if (matches.size > 1) " · ${position + 1}/${matches.size}" else ""

        when {
            match.state == "in_progress" -> {
                views.setTextColor(R.id.widget_score, 0xFFC5221F.toInt())
                views.setTextColor(R.id.widget_subtitle, 0xFFC5221F.toInt())
                views.setTextViewText(R.id.widget_score, MatchFormat.scoreText(match))
                views.setTextViewText(
                    R.id.widget_subtitle,
                    context.getString(R.string.widget_live_short) + counter
                )
            }
            match.state == "finished" || match.startAt <= now -> {
                views.setTextColor(R.id.widget_score, 0xFF1A1A1A.toInt())
                views.setTextColor(R.id.widget_subtitle, 0xFF8A8F98.toInt())
                views.setTextViewText(R.id.widget_score, MatchFormat.scoreText(match))
                views.setTextViewText(R.id.widget_subtitle, dateText + counter)
            }
            else -> {
                views.setTextColor(R.id.widget_score, 0xFF1A1A1A.toInt())
                views.setTextColor(R.id.widget_subtitle, 0xFF8A8F98.toInt())
                views.setTextViewText(R.id.widget_score, MatchFormat.time(match))
                views.setTextViewText(R.id.widget_subtitle, dateText + counter)
            }
        }
        return views
    }

    private fun bindEmpty(context: Context, views: RemoteViews, teamA: Team?, text: String, teamB: Team?) {
        views.setTextViewText(R.id.widget_name_b, "")
        views.setTextViewText(R.id.widget_score, "—")
        views.setTextColor(R.id.widget_score, 0xFF1A1A1A.toInt())
        views.setTextColor(R.id.widget_subtitle, 0xFF8A8F98.toInt())
        views.setTextViewText(R.id.widget_subtitle, text)
        bindTeam(context, views, false, teamA)
        bindTeam(context, views, true, teamB)
    }

    private fun bindTeam(context: Context, views: RemoteViews, second: Boolean, team: Team?) {
        val logoId = if (second) R.id.widget_logo_b else R.id.widget_logo_a
        val letterId = if (second) R.id.widget_letter_b else R.id.widget_letter_a
        if (team == null) {
            views.setViewVisibility(logoId, View.GONE)
            views.setViewVisibility(letterId, View.GONE)
            return
        }
        val bitmap = TeamLogos.loadSync(context.applicationContext, team, allowNetwork = false)
        if (bitmap != null) {
            views.setImageViewBitmap(logoId, bitmap)
            views.setViewVisibility(logoId, View.VISIBLE)
            views.setViewVisibility(letterId, View.GONE)
        } else {
            views.setViewVisibility(logoId, View.GONE)
            views.setViewVisibility(letterId, View.VISIBLE)
            val letter = team.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: ""
            views.setTextViewText(letterId, letter)
        }
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = matches.getOrNull(position)?.id ?: -1L
    override fun hasStableIds(): Boolean = true
}

/** Handles the widget's corner arrows and remembers the selected match. */
class WidgetNavReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_INDEX = "widget_index"
        const val EXTRA_SIZE = "widget_size"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val list = HockeyWidgetProvider.matchList(appContext)
        val size = list.size
        if (size <= 0) return
        val current = if (intent.hasExtra(EXTRA_INDEX)) {
            Math.floorMod(intent.getIntExtra(EXTRA_INDEX, 0), size)
        } else {
            HockeyWidgetProvider.selectedIndex(appContext, list)
        }
        val next = when (intent.action) {
            HockeyWidgetProvider.ACTION_PREV -> (current - 1 + size) % size
            HockeyWidgetProvider.ACTION_NEXT -> (current + 1) % size
            else -> return
        }
        MatchStore.setWidgetMatchId(appContext, list[next].id)
        HockeyWidgetProvider.updateAll(appContext)
    }
}

/** Fetches fresh matches for the widget, saves them, and schedules the next refresh. */
class WidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val appContext = context.applicationContext
        Thread {
            try {
                val team = MatchStore.loadTeam(appContext)
                if (team != null) {
                    val live = MatchStore.loadMatches(appContext).any { it.state == "in_progress" }
                    if (!live || MatchStore.loadHistory(appContext).isEmpty()) {
                        runCatching { KhlApi.fetchHistory(team.id) }.onSuccess { list ->
                            MatchStore.saveHistory(appContext, list)
                        }
                    }
                    runCatching { KhlApi.fetchMatches(team.id) }.onSuccess { list ->
                        MatchStore.saveMatches(appContext, list)
                        list.take(6).forEach { m ->
                            TeamLogos.loadSync(appContext, m.teamA, allowNetwork = true)
                            TeamLogos.loadSync(appContext, m.teamB, allowNetwork = true)
                        }
                    }
                }
                HockeyWidgetProvider.updateAll(appContext)
                WidgetUpdater.scheduleNext(appContext)
            } finally {
                pending.finish()
            }
        }.start()
    }
}

object WidgetUpdater {
    private const val REQUEST_CODE = 7201

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, WidgetRefreshReceiver::class.java)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun requestRefresh(context: Context) {
        val appContext = context.applicationContext
        appContext.sendBroadcast(Intent(appContext, WidgetRefreshReceiver::class.java))
    }

    fun cancel(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(pendingIntent(context))
    }

    fun scheduleNext(context: Context) {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext)
        val ids = manager.getAppWidgetIds(
            ComponentName(appContext, HockeyWidgetProvider::class.java)
        )
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pending = pendingIntent(appContext)
        alarmManager.cancel(pending)
        if (ids.isEmpty()) return
        if (MatchStore.loadTeam(appContext) == null) return

        val matches = MatchStore.loadMatches(appContext)
        val now = System.currentTimeMillis()
        val live = matches.any { it.state == "in_progress" }
        if (live) {
            // Live match: refresh the score, clock and period every minute.
            alarmManager.set(AlarmManager.RTC_WAKEUP, now + 60_000L, pending)
        } else {
            val next = matches
                .filter { it.startAt > now }
                .minByOrNull { it.startAt }
            if (next != null) {
                val at = next.startAt + 30_000L
                if (at > now) {
                    runCatching {
                        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
                    }
                }
            }
        }
    }
}
