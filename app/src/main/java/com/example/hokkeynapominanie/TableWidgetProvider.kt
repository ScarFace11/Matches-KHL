package com.example.hokkeynapominanie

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

/** Scrollable standings widget: all teams, logos, wins, losses, points. */
class TableWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        updateWidgets(context, appWidgetManager, appWidgetIds)
        TableWidgetRefreshReceiver.requestRefresh(context)
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        TableWidgetRefreshReceiver.requestRefresh(context)
    }

    companion object {
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, TableWidgetProvider::class.java))
            if (ids.isEmpty()) return
            updateWidgets(context, manager, ids)
            manager.notifyAppWidgetViewDataChanged(ids, R.id.tw_list)
        }

        private fun updateWidgets(context: Context, manager: AppWidgetManager, ids: IntArray) {
            ids.forEach { id ->
                val views = buildViews(context)
                val service = Intent(context, TableWidgetService::class.java).apply {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    data = Uri.parse("khlwidget://table/$id")
                }
                views.setRemoteAdapter(R.id.tw_list, service)
                views.setEmptyView(R.id.tw_list, R.id.tw_empty)
                views.setPendingIntentTemplate(R.id.tw_list, openApp(context))
                manager.updateAppWidget(id, views)
            }
        }

        fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_table)
            views.setOnClickPendingIntent(R.id.tw_title, openApp(context))
            val rows = MatchStore.loadStandings(context)
            views.setViewVisibility(R.id.tw_empty, if (rows.isEmpty()) View.VISIBLE else View.GONE)
            return views
        }

        private fun openApp(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            return PendingIntent.getActivity(
                context,
                7400,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}

/** Supplies table rows to the standings widget list. */
class TableWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        TableViewsFactory(applicationContext)
}

class TableViewsFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {
    private var rows: List<StandingRow> = emptyList()
    private var teamId: Int = 0
    private val logos = mutableMapOf<Int, android.graphics.Bitmap?>()

    override fun onCreate() {
        reload()
    }

    override fun onDataSetChanged() {
        reload()
    }

    private fun reload() {
        rows = MatchStore.loadStandings(context)
        teamId = MatchStore.loadTeam(context)?.id ?: 0
    }

    override fun onDestroy() {
        logos.clear()
    }

    override fun getCount(): Int = rows.size

    override fun getViewAt(position: Int): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_table_row)
        val row = rows.getOrNull(position) ?: return views
        views.setTextViewText(R.id.tw_row_rank, row.rank.toString())
        views.setTextViewText(R.id.tw_row_name, row.name)
        views.setTextViewText(R.id.tw_row_wins, (row.w + row.otw + row.sow).toString())
        views.setTextViewText(R.id.tw_row_losses, (row.l + row.otl + row.sol).toString())
        views.setTextViewText(R.id.tw_row_pts, row.pts.toString())

        if (row.id == teamId) {
            views.setInt(R.id.tw_item_root, "setBackgroundColor", 0xFFFFF4C2.toInt())
        } else {
            views.setInt(R.id.tw_item_root, "setBackgroundColor", 0x00000000)
        }

        val logo = if (logos.containsKey(row.id)) {
            logos[row.id]
        } else {
            // Only bundled/downloaded logos here: fetching 22 logos on the launcher's binder thread
            // times out the widget and makes it unusable.
            val bitmap = TeamLogos.loadSync(
                context,
                Team(row.id, row.name, row.location, row.image),
                allowNetwork = false
            )
            logos[row.id] = bitmap
            bitmap
        }
        if (logo != null) {
            views.setImageViewBitmap(R.id.tw_row_logo, logo)
            views.setViewVisibility(R.id.tw_row_logo, View.VISIBLE)
            views.setViewVisibility(R.id.tw_row_letter, View.GONE)
        } else {
            views.setViewVisibility(R.id.tw_row_logo, View.GONE)
            views.setViewVisibility(R.id.tw_row_letter, View.VISIBLE)
            views.setTextViewText(
                R.id.tw_row_letter,
                row.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: ""
            )
        }
        // Tapping a row opens the app (extras come from the pending intent template).
        val fillIn = Intent().apply { putExtra("team_id", row.id) }
        views.setOnClickFillInIntent(R.id.tw_item_root, fillIn)
        return views
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = rows.getOrNull(position)?.id?.toLong() ?: position.toLong()
    override fun hasStableIds(): Boolean = true
}

/** Fetches fresh standings and logos for the table widget. */
class TableWidgetRefreshReceiver : BroadcastReceiver() {
    companion object {
        fun requestRefresh(context: Context) {
            val app = context.applicationContext
            app.sendBroadcast(Intent(app, TableWidgetRefreshReceiver::class.java))
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext
        Thread {
            try {
                runCatching {
                    val stage = runCatching { KhlApi.fetchCurrentStage() }.getOrNull()
                        ?: MatchStore.loadStage(app)
                        ?: throw IllegalStateException("No stage")
                    val rows = KhlApi.fetchStandings(stage)
                    MatchStore.saveStage(app, stage)
                    MatchStore.saveStandings(app, rows)
                }
                TableWidgetProvider.updateAll(app)
            } finally {
                pending.finish()
            }
        }.start()
    }
}
