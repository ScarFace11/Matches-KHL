package com.example.hokkeynapominanie

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ProgressBar
import android.widget.VideoView
import java.util.Locale

/**
 * Official KHL broadcast player. The API's raw m3u8 links require the webcaster
 * player's cookies/authorization, so streams with an iframe are played through
 * the official web player embedded in a WebView. JavaScript is enabled only for
 * that wrapper, and navigation outside KHL/webcaster hosts is blocked.
 */
class VideoActivity : Activity() {

    companion object {
        private const val EXTRA_TITLE = "video_title"
        private const val EXTRA_M3U8 = "video_m3u8"
        private const val EXTRA_IFRAME = "video_iframe"
        private const val REFERRER_BASE = "https://www.khl.ru/"

        fun start(context: Context, title: String, m3u8: String, iframe: String) {
            context.startActivity(
                Intent(context, VideoActivity::class.java)
                    .putExtra(EXTRA_TITLE, title)
                    .putExtra(EXTRA_M3U8, m3u8)
                    .putExtra(EXTRA_IFRAME, iframe)
            )
        }
    }

    private lateinit var mainLayout: LinearLayout
    private lateinit var playerHost: FrameLayout
    private lateinit var fullscreenHost: FrameLayout
    private var webView: WebView? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var overlay: View? = null
    private var loading = false
    private var retryAction: (() -> Unit)? = null
    private var fallbackUrl = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        Palette.applyTheme(this)
        setTheme(if (Palette.isDark) R.style.Theme_Hokkey_Dark else R.style.Theme_Hokkey)
        super.onCreate(savedInstanceState)
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val m3u8 = intent.getStringExtra(EXTRA_M3U8).orEmpty()
        val iframe = normalizeIframe(intent.getStringExtra(EXTRA_IFRAME).orEmpty())
        fallbackUrl = iframe.ifBlank { m3u8 }

        mainLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(android.graphics.Color.BLACK)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Palette.SURFACE)
            val h = Ui.dp(this@VideoActivity, 10)
            val v = Ui.dp(this@VideoActivity, 6)
            setPadding(h, v, h, v)
        }
        val back = ImageView(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(Palette.TEXT)
            background = Ui.rounded(this@VideoActivity, Palette.SURFACE, 22, Palette.BORDER)
            val pad = Ui.dp(this@VideoActivity, 10)
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@VideoActivity, 44), Ui.dp(this@VideoActivity, 44))
            contentDescription = getString(R.string.back_desc)
            isClickable = true
            setOnClickListener { finish() }
        }
        Ui.pressEffect(back)
        header.addView(back)
        header.addView(
            Ui.label(this, title.ifBlank { getString(R.string.video_title) }, 15, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                (layoutParams as LinearLayout.LayoutParams).leftMargin = Ui.dp(this@VideoActivity, 10)
                maxLines = 2
            }
        )
        mainLayout.addView(header)

        playerHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            setBackgroundColor(android.graphics.Color.BLACK)
        }
        mainLayout.addView(playerHost)

        val root = FrameLayout(this).apply {
            addView(
                mainLayout,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            )
        }
        fullscreenHost = FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            visibility = View.GONE
        }
        root.addView(
            fullscreenHost,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        setContentView(root)
        Ui.applyLightStatusBar(this)

        when {
            iframe.isNotBlank() -> playIframe(iframe)
            m3u8.isNotBlank() -> playHls(m3u8)
            else -> showError()
        }
    }

    override fun onPause() {
        webView?.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (customView != null) {
            exitFullscreen()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        exitFullscreen()
        webView?.destroy()
        webView = null
        super.onDestroy()
    }

    private fun playIframe(url: String) {
        val uri = Uri.parse(url)
        if (uri.scheme != "https" || !isAllowedHost(uri.host)) {
            showError()
            return
        }
        retryAction = { playIframe(url) }
        webView?.destroy()
        playerHost.removeAllViews()
        loading = true
        showLoading()

        val web = createWebView()
        webView = web
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(web, true)
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val target = request.url
                if (isAllowedHost(target.host) && target.scheme == "https") return false
                if (request.isForMainFrame) openExternally(target)
                return true
            }

            override fun onPageFinished(view: WebView, pageUrl: String) {
                if (loading) {
                    loading = false
                    hideOverlay()
                }
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                if (request.isForMainFrame || isPlayerRequest(request.url)) showError()
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse
            ) {
                if (request.isForMainFrame && errorResponse.statusCode >= 400) showError()
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                fullscreenHost.addView(
                    view,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
                fullscreenHost.visibility = View.VISIBLE
            }

            override fun onHideCustomView() {
                exitFullscreen()
            }
        }
        playerHost.addView(
            web,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        web.loadDataWithBaseURL(REFERRER_BASE, playerHtml(url), "text/html", "utf-8", null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView = WebView(this).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        setBackgroundColor(android.graphics.Color.BLACK)
    }

    /** Wraps the official iframe exactly like the API's iframe_code, including its referrer postMessage. */
    private fun playerHtml(src: String): String {
        val safe = src.replace("&", "&amp;").replace("\"", "&quot;")
        return """<!doctype html>
<html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
<style>html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden}iframe{width:100%;height:100%;border:0;display:block}</style>
</head><body>
<iframe id="player" allow="encrypted-media; autoplay; fullscreen; picture-in-picture" allowfullscreen frameborder="0" scrolling="no" src="$safe"></iframe>
<script>
var f=document.getElementById('player');
f.addEventListener('load',function(){
  try{f.contentWindow.postMessage({referrer:'$REFERRER_BASE',prevPageUrl:''},new URL(f.src).origin);}catch(e){}
});
</script>
</body></html>"""
    }

    private fun playHls(url: String) {
        retryAction = { playHls(url) }
        webView?.destroy()
        webView = null
        playerHost.removeAllViews()
        val video = VideoView(this)
        playerHost.addView(
            video,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        val controller = MediaController(this)
        controller.setAnchorView(video)
        video.setMediaController(controller)
        showLoading()
        video.setOnPreparedListener { media ->
            hideOverlay()
            media.isLooping = false
            video.start()
        }
        video.setOnErrorListener { _, _, _ ->
            showError()
            true
        }
        video.setVideoURI(Uri.parse(url))
        video.requestFocus()
    }

    private fun isAllowedHost(host: String?): Boolean {
        val h = host?.lowercase(Locale.US) ?: return false
        return h == "khl.ru" || h.endsWith(".khl.ru") ||
            h == "webcaster.pro" || h.endsWith(".webcaster.pro")
    }

    private fun isPlayerRequest(uri: Uri): Boolean =
        isAllowedHost(uri.host) && uri.path?.startsWith("/iframe/") == true

    private fun openExternally(uri: Uri) {
        if (uri.scheme != "http" && uri.scheme != "https") return
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
    }

    private fun exitFullscreen() {
        val view = customView ?: return
        fullscreenHost.removeView(view)
        fullscreenHost.visibility = View.GONE
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
    }

    private fun showLoading() {
        removeOverlay()
        val box = Ui.vertical(this).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
        box.addView(ProgressBar(this))
        box.addView(
            Ui.label(this, getString(R.string.video_loading), 13, color = Palette.ON_BLACK).apply {
                marginTop(10, this@VideoActivity)
                gravity = Gravity.CENTER
                Ui.pulse(this)
            }
        )
        val layer = FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            isClickable = true
        }
        layer.addView(
            box,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        overlay = layer
        playerHost.addView(
            layer,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
    }

    private fun showError() {
        loading = false
        removeOverlay()
        val box = Ui.vertical(this).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            val p = Ui.dp(this@VideoActivity, 20)
            setPadding(p, p, p, p)
        }
        box.addView(
            Ui.label(this, getString(R.string.video_error), 14, color = Palette.ON_BLACK).apply {
                gravity = Gravity.CENTER
            }
        )
        val buttons = Ui.horizontal(this).apply {
            gravity = Gravity.CENTER
            marginTop(14, this@VideoActivity)
        }
        retryAction?.let { retry ->
            buttons.addView(
                Ui.actionButton(
                    this,
                    getString(R.string.retry),
                    null,
                    Palette.YELLOW,
                    Palette.ON_YELLOW
                ) {
                    retry()
                }
            )
        }
        if (fallbackUrl.isNotBlank()) {
            val open = Ui.actionButton(
                this,
                getString(R.string.video_open_browser),
                null,
                Palette.SURFACE,
                Palette.TEXT
            ) {
                openExternally(Uri.parse(fallbackUrl))
            }
            if (buttons.childCount > 0) {
                (open.layoutParams as LinearLayout.LayoutParams).leftMargin = Ui.dp(this@VideoActivity, 8)
            }
            buttons.addView(open)
        }
        box.addView(buttons)
        val layer = FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            isClickable = true
        }
        layer.addView(
            box,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        overlay = layer
        playerHost.addView(
            layer,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        Ui.enhanceClicks(box)
        Ui.reveal(box)
    }

    private fun hideOverlay() = removeOverlay()

    private fun removeOverlay() {
        overlay?.let { playerHost.removeView(it) }
        overlay = null
    }

    /** The API returns protocol-relative iframe URLs; force https. */
    private fun normalizeIframe(url: String): String {
        val trimmed = url.trim()
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://") -> "https://" + trimmed.removePrefix("http://")
            else -> trimmed
        }
    }
}
