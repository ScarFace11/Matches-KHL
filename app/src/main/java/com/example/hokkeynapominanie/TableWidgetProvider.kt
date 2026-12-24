package com.example.hokkeynapominanie

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews

/** Widget with the top rows of the KHL standings table. */
class TableWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { appWidgetManager.updateAppWidget(it, buildViews(context)) }
        TableWidgetRefreshReceiver.requestRefresh(context)
    }

    companion object {
        private val rowIds = arrayOf(
            R.id.tw_row_1, R.id.tw_row_2, R.id.tw_row_3, R.id.tw_row_4, R.id.tw_row_5
        )
        private val rankIds = arrayOf(
            R.id.tw_rank_1, R.id.tw_rank_2, R.id.tw_rank_3, R.id.tw_rank_4, R.id.tw_rank_5
        )
        private val nameIds = arrayOf(
            R.id.tw_name_1, R.id.tw_name_2, R.id.tw_name_3, R.id.tw_name_4, R.id.tw_name_5
        )
        private val ptsIds = arrayOf(
            R.id.tw_pts_1, R.id.tw_pts_2, R.id.tw_pts_3, R.id.tw_pts_4, R.id.tw_pts_5
        )

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, TableWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val views = buildViews(context)
            ids.forEach { manager.updateAppWidget(it, views) }
        }

        fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_table)
            views.setOnClickPendingIntent(R.id.tw_root, openApp(context))

            val rows = MatchStore.loadStandings(context)
            val teamId = MatchStore.loadTeam(context)?.id ?: 0

            if (rows.isEmpty()) {
                views.setViewVisibility(R.id.tw_empty, View.VISIBLE)
                rowIds.forEach { views.setViewVisibility(it, View.GONE) }
                return views
            }
            views.setViewVisibility(R.id.tw_empty, View.GONE)
            rowIds.forEachIndexed { index, rowId ->
                val row = rows.getOrNull(index)
                if (row == null) {
                    views.setViewVisibility(rowId, View.GONE)
                } else {
                    views.setViewVisibility(rowId, View.VISIBLE)
                    views.setTextViewText(rankIds[index], row.rank.toString())
                    views.setTextViewText(nameIds[index], row.name)
                    views.setTextViewText(ptsIds[index], row.pts.toString())
                    if (row.id == teamId) {
                        views.setInt(rowId, "setBackgroundColor", 0xFFFFF4C2.toInt())
                    } else {
                        views.setInt(rowId, "setBackgroundColor", 0x00000000)
                    }
                }
            }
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

/** Fetches fresh standings for the table widget. */
class TableWidgetRefreshReceiver : BroadcastReceiver() {
    companion object {
        private const val REQUEST_CODE = 7401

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
