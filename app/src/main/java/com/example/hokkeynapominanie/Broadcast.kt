package com.example.hokkeynapominanie

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

data class BroadcastLinks(
    val free: Boolean,
    val yandexId: String,
    val khlUrl: String,
    val m3u8Url: String,
    val iframeUrl: String,
    val title: String
) {
    val kinopoiskUrl: String
        get() = if (yandexId.isNotBlank() && yandexId != "0") "https://hd.kinopoisk.ru/sport/event/$yandexId" else ""
    val hasAny: Boolean
        get() = free || kinopoiskUrl.isNotBlank() || khlUrl.isNotBlank()
}

/** Official broadcast controls: a dropdown with official sites and a free-stream button when the API allows it. */
object BroadcastUi {
    fun links(match: Match, outerUrl: String = ""): BroadcastLinks {
        val khl = outerUrl.ifBlank {
            if (match.outerStageId > 0 && match.khlId > 0) {
                "https://www.khl.ru/game/${match.outerStageId}/${match.khlId}/preview/"
            } else ""
        }
        return BroadcastLinks(
            free = match.isFree,
            yandexId = match.yandexId,
            khlUrl = khl,
            m3u8Url = match.m3u8Url,
            iframeUrl = match.iframeUrl,
            title = match.teamA.name + " — " + match.teamB.name
        )
    }

    fun section(context: Context, links: BroadcastLinks): LinearLayout? {
        if (!links.hasAny) return null
        val box = Ui.vertical(context)
        val dropdown = Ui.vertical(context).apply { visibility = View.GONE }

        fun addSite(label: String, url: String) {
            val button = Ui.actionButton(context, label, null, Palette.SURFACE, Palette.TEXT) {
                openUrl(context, url)
            }
            button.background = Ui.rounded(context, Palette.SURFACE, 12, Palette.BORDER)
            dropdown.addView(button.apply { marginTop(8, context) })
        }
        if (links.kinopoiskUrl.isNotBlank()) addSite(context.getString(R.string.broadcast_kinopoisk), links.kinopoiskUrl)
        if (links.khlUrl.isNotBlank()) addSite(context.getString(R.string.broadcast_khl), links.khlUrl)

        if (dropdown.childCount > 0) {
            lateinit var toggle: LinearLayout
            toggle = Ui.actionButton(
                context,
                context.getString(R.string.broadcast_official_closed),
                R.drawable.ic_play,
                Palette.YELLOW,
                Palette.ON_YELLOW
            ) {
                val open = dropdown.visibility != View.VISIBLE
                dropdown.visibility = if (open) View.VISIBLE else View.GONE
                val label = toggle.getChildAt(toggle.childCount - 1) as TextView
                label.text = context.getString(if (open) R.string.broadcast_official_open else R.string.broadcast_official_closed)
            }
            box.addView(toggle)
            box.addView(dropdown)
        }

        val fallbackUrl = links.khlUrl.ifBlank { links.kinopoiskUrl }
        if (links.free && (links.m3u8Url.isNotBlank() || links.iframeUrl.isNotBlank() || fallbackUrl.isNotBlank())) {
            val freeButton = Ui.actionButton(
                context,
                context.getString(R.string.broadcast_free),
                R.drawable.ic_play,
                Palette.HOME_BG,
                Palette.HOME_TEXT
            ) {
                if (links.m3u8Url.isNotBlank() || links.iframeUrl.isNotBlank()) {
                    VideoActivity.start(
                        context,
                        context.getString(R.string.broadcast_free) + " · " + links.title,
                        links.m3u8Url,
                        links.iframeUrl
                    )
                } else {
                    openUrl(context, fallbackUrl)
                }
            }
            box.addView(freeButton.apply { marginTop(8, context) })
        }
        return if (box.childCount > 0) box else null
    }

    private fun openUrl(context: Context, url: String) {
        if (url.isBlank()) return
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }
}
