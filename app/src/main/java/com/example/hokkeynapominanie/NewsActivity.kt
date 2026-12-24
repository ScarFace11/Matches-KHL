package com.example.hokkeynapominanie

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Html
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Full news article from the team feed. */
class NewsActivity : Activity() {

    companion object {
        private const val EXTRA_TITLE = "news_title"
        private const val EXTRA_DATE = "news_date"
        private const val EXTRA_IMAGE = "news_image"
        private const val EXTRA_BODY = "news_body"
        private const val EXTRA_URL = "news_url"

        fun start(context: Context, item: NewsItem) {
            context.startActivity(
                Intent(context, NewsActivity::class.java)
                    .putExtra(EXTRA_TITLE, item.title)
                    .putExtra(EXTRA_DATE, item.date)
                    .putExtra(EXTRA_IMAGE, item.image)
                    .putExtra(EXTRA_BODY, item.bodyHtml)
                    .putExtra(EXTRA_URL, item.outerUrl)
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val content = Ui.vertical(this).apply {
            val p = Ui.dp(this@NewsActivity, 16)
            setPadding(p, p, p, Ui.dp(this@NewsActivity, 84))
        }

        val header = Ui.horizontal(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(Ui.label(this, getString(R.string.news_label), 26, bold = true))
        content.addView(header)

        val imageUrl = intent.getStringExtra(EXTRA_IMAGE).orEmpty()
        if (imageUrl.isNotBlank()) {
            val image = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    Ui.dp(this@NewsActivity, 200)
                )
                background = Ui.rounded(this@NewsActivity, Palette.CHIP, 18)
                clipToOutline = true
                contentDescription = null
            }
            RemoteImages.load(imageUrl, image) { image.visibility = View.GONE }
            content.addView(image.apply { marginTop(16, this@NewsActivity) })
        }

        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        content.addView(
            Ui.label(this, title, 21, bold = true).apply {
                marginTop(16, this@NewsActivity)
                setLineSpacing(Ui.dp(this@NewsActivity, 2).toFloat(), 1f)
            }
        )

        val date = intent.getLongExtra(EXTRA_DATE, 0L)
        val dateText = MatchFormat.newsDate(date)
        if (dateText.isNotBlank()) {
            content.addView(
                Ui.label(this, dateText, 12, color = Palette.TEXT_SECONDARY)
                    .apply { marginTop(8, this@NewsActivity) }
            )
        }

        val body = intent.getStringExtra(EXTRA_BODY).orEmpty()
        if (body.isNotBlank()) {
            val bodyView = TextView(this).apply {
                text = Html.fromHtml(body, Html.FROM_HTML_MODE_LEGACY)
                textSize = 15f
                setTextColor(Palette.TEXT)
                setLinkTextColor(Palette.AWAY_TEXT)
                setLineSpacing(Ui.dp(this@NewsActivity, 4).toFloat(), 1f)
            }
            content.addView(bodyView.apply { marginTop(14, this@NewsActivity) })
        }

        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (url.isNotBlank()) {
            val open = Ui.actionButton(
                this,
                getString(R.string.news_open),
                null,
                Palette.YELLOW,
                Palette.TEXT
            ) {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            }
            content.addView(open.apply { marginTop(20, this@NewsActivity) })
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Palette.BACKGROUND)
            addView(content)
            isFillViewport = true
        }
        val root = android.widget.FrameLayout(this).apply { setBackgroundColor(Palette.BACKGROUND) }
        root.addView(scroll, android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(Ui.floatingBack(this) { finish() }, Ui.floatingBackParams(this))
        setContentView(root)
        Ui.applyLightStatusBar(this)
    }
}
