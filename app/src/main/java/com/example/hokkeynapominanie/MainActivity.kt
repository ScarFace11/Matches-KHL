package com.example.hokkeynapominanie

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : Activity() {

    companion object {
        private const val SHORTCUT_NEAREST = "com.example.hokkeynapominanie.SHORTCUT_NEAREST"
        private const val SHORTCUT_TABLE = "com.example.hokkeynapominanie.SHORTCUT_TABLE"
        private const val SHORTCUT_FAVORITES = "com.example.hokkeynapominanie.SHORTCUT_FAVORITES"
        private const val NET_POLL_MS = 10_000L
        // Cap search auto-load so a query does not walk every season back to 2008.
        private const val HISTORY_AUTO_LOAD_LIMIT = 20
    }

    private enum class Tab(val labelRes: Int, val iconRes: Int) {
        HOME(R.string.tab_home, R.drawable.ic_home),
        FAVORITES(R.string.tab_favorites, R.drawable.ic_star),
        TABLE(R.string.tab_table, R.drawable.ic_table),
        HISTORY(R.string.tab_history, R.drawable.ic_history),
        SETTINGS(R.string.tab_settings, R.drawable.ic_settings)
    }

    private enum class MatchFilter(val labelRes: Int) {
        ALL(R.string.filter_all),
        HOME(R.string.filter_home),
        AWAY(R.string.filter_away)
    }

    private data class TabViews(
        val pill: FrameLayout,
        val icon: ImageView,
        val label: TextView
    )

    private data class BracketColumn(
        val title: String,
        val subtitle: String,
        val pairs: List<PlayoffPair>
    )

    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var bottomNav: LinearLayout
    private val tabViews = mutableMapOf<Tab, TabViews>()
    private var lastActiveTab: Tab? = null
    private var lastRevealKey: String? = null
    private val executor = Executors.newSingleThreadExecutor()
    private val updateExecutor = Executors.newSingleThreadExecutor()
    private val oddsExecutor = Executors.newFixedThreadPool(3)
    private val netExecutor = Executors.newSingleThreadExecutor()
    private val oddsRequested = mutableSetOf<Long>()
    private val liveRequested = mutableSetOf<Long>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val tickerHandler = Handler(Looper.getMainLooper())
    private val tickerRunnable = object : Runnable {
        override fun run() {
            updateCountdowns()
            tickerHandler.postDelayed(this, 30_000L)
        }
    }
    private val netRunnable = object : Runnable {
        override fun run() {
            checkNetwork()
            tickerHandler.postDelayed(this, NET_POLL_MS)
        }
    }
    private val countdownRefs = mutableListOf<Pair<TextView, Long>>()
    private var statusDot: View? = null
    private var statusText: TextView? = null
    private var netOnline: Boolean? = null
    private var netChecking = false
    private var pendingNearestMatch = false

    private var tab = Tab.HOME
    private var matchFilter = MatchFilter.ALL
    private var team: Team? = null
    private var matches: List<Match> = emptyList()
    private var favorites: List<Match> = emptyList()
    // Removed on the Favorites tab but kept on screen until the user leaves it.
    private val removedFavorites = mutableListOf<Match>()
    private var teams: List<Team> = emptyList()
    private var pickerMode = false
    private var loading = false
    private var teamsLoading = false
    private var errorMessage: String? = null
    private var teamsLoaded = false

    private var stage: StageInfo? = null
    private var standings: List<StandingRow> = emptyList()
    private var standingsLoading = false
    private var standingsError: String? = null
    private var standingsLoaded = false
    private var showBracket = false
    private var playoff: PlayoffBracket? = null

    private var history: List<Match> = emptyList()
    private var historyLoading = false
    private var historyError: String? = null
    private var historyLoaded = false
    private var historyHasMore = false
    private var historyCursor: HistoryCursor? = null
    private var historyAutoLoads = 0
    private var historyLoadingMore = false
    private var historyLoadMoreError = false
    private var historyQuery = ""
    private var historyListView: LinearLayout? = null

    private var lastRefreshAt = 0L
    private var updateInfo: UpdateChecker.UpdateInfo? = null
    private var updateDownloading = false
    private var updateInstalling = false
    private var updateAwaitingPermission = false
    private var updateStatus: String? = null
    private var updateHintView: TextView? = null
    private var updateButtonView: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        Palette.applyTheme(this)
        setTheme(if (Palette.isDark) R.style.Theme_Hokkey_Dark else R.style.Theme_Hokkey)
        super.onCreate(savedInstanceState)
        team = MatchStore.loadTeam(this)
        matches = MatchStore.loadMatches(this)
        favorites = MatchStore.loadFavorites(this)
        stage = MatchStore.loadStage(this)
        standings = MatchStore.loadStandings(this)
        standingsLoaded = standings.isNotEmpty()
        if (team != null) {
            history = MatchStore.loadHistory(this)
        } else {
            teams = MatchStore.loadTeams(this)
        }
        pickerMode = team == null
        if (savedInstanceState != null) {
            savedInstanceState.getString("tab")?.let { saved ->
                Tab.values().firstOrNull { it.name == saved }?.let { restored ->
                    if (!pickerMode) tab = restored
                }
            }
        }
        ReminderScheduler.ensureChannel(this)

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(this@MainActivity, 16)
            setPadding(p, p, p, p)
        }
        scroll = ScrollView(this).apply {
            setBackgroundColor(Palette.BACKGROUND)
            addView(content)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        bottomNav = buildBottomNav()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.BACKGROUND)
            addView(scroll)
            addView(bottomNav)
        }
        setContentView(root)
        Ui.applyLightStatusBar(this)

        if (MatchStore.remindersEnabled(this)) requestNotificationPermissionIfNeeded()

        updateInfo = UpdateChecker.cachedUpdate(this)
        if (savedInstanceState == null) {
            val widgetTeamId = intent.getIntExtra("team_id", 0)
            intent.removeExtra("team_id")
            standings.firstOrNull { it.id == widgetTeamId }?.let {
                TeamActivity.start(this, it.id, it.name)
            }
            applyShortcut(intent)
        }
        render()
        updateTabStyles()
        if (savedInstanceState == null && pendingNearestMatch && team != null && !pickerMode) {
            nearestMatch()?.let {
                pendingNearestMatch = false
                openMatchDetail(it)
            }
        }
        when {
            pickerMode -> loadTeams()
            tab == Tab.TABLE -> loadStandings()
            tab == Tab.HISTORY -> loadHistory()
            else -> loadHome()
        }
        checkForUpdates()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("tab", tab.name)
        super.onSaveInstanceState(outState)
    }

    private fun applyShortcut(intent: Intent?) {
        when (intent?.action) {
            SHORTCUT_NEAREST -> {
                pendingNearestMatch = true
                if (team != null) {
                    pickerMode = false
                    tab = Tab.HOME
                }
            }
            SHORTCUT_TABLE -> {
                pickerMode = false
                tab = Tab.TABLE
            }
            SHORTCUT_FAVORITES -> {
                pickerMode = false
                tab = Tab.FAVORITES
                favorites = MatchStore.loadFavorites(this)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        when (intent.action) {
            SHORTCUT_NEAREST -> {
                pendingNearestMatch = true
                if (team == null) {
                    tab = Tab.HOME
                    pickerMode = true
                    render()
                    updateTabStyles()
                    if (!teamsLoaded || teams.isEmpty()) loadTeams()
                    return
                }
                openShortcutTab(Tab.HOME)
                nearestMatch()?.let {
                    pendingNearestMatch = false
                    openMatchDetail(it)
                } ?: loadHome()
            }
            SHORTCUT_TABLE -> openShortcutTab(Tab.TABLE)
            SHORTCUT_FAVORITES -> openShortcutTab(Tab.FAVORITES)
        }
    }

    private fun openShortcutTab(target: Tab) {
        pickerMode = false
        removedFavorites.clear()
        if (target == Tab.FAVORITES) favorites = MatchStore.loadFavorites(this)
        tab = target
        scroll.scrollTo(0, 0)
        render()
        updateTabStyles()
        when (target) {
            Tab.HOME -> if (team != null) loadHome()
            Tab.FAVORITES -> Unit
            Tab.TABLE -> loadStandings()
            Tab.HISTORY -> if (team != null) loadHistory()
            Tab.SETTINGS -> Unit
        }
    }

    private fun nearestMatch(): Match? {
        matches.firstOrNull { it.state == "in_progress" }?.let { return it }
        return matches.filter { it.state != "finished" }.minByOrNull { it.startAt }
            ?: matches.minByOrNull { it.startAt }
    }

    override fun onResume() {
        super.onResume()
        removedFavorites.clear()
        tickerHandler.removeCallbacks(tickerRunnable)
        tickerHandler.postDelayed(tickerRunnable, 30_000L)
        startNetworkMonitor()
        handleUpdateOnResume()
        val freshFavorites = MatchStore.loadFavorites(this)
        val favoritesChanged = freshFavorites != favorites
        favorites = freshFavorites
        if (!pickerMode && tab == Tab.FAVORITES) {
            render()
            return
        }
        if (favoritesChanged && !pickerMode) render()
        val currentTabLoading = when (tab) {
            Tab.HOME -> loading
            Tab.FAVORITES -> false
            Tab.TABLE -> standingsLoading
            Tab.HISTORY -> historyLoading
            Tab.SETTINGS -> false
        }
        if (!pickerMode && team != null && !currentTabLoading &&
            System.currentTimeMillis() - lastRefreshAt > 30_000L
        ) {
            refreshCurrentTab()
        }
    }

    override fun onPause() {
        super.onPause()
        tickerHandler.removeCallbacks(tickerRunnable)
        tickerHandler.removeCallbacks(netRunnable)
    }

    override fun onDestroy() {
        tickerHandler.removeCallbacks(tickerRunnable)
        tickerHandler.removeCallbacks(netRunnable)
        netExecutor.shutdownNow()
        executor.shutdownNow()
        updateExecutor.shutdownNow()
        oddsExecutor.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (pickerMode && team != null) {
            pickerMode = false
            errorMessage = null
            render()
        } else if (!pickerMode && tab != Tab.HOME) {
            selectTab(Tab.HOME)
        } else {
            super.onBackPressed()
        }
    }

    // ---------- Navigation ----------

    private fun buildBottomNav(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Palette.SURFACE)
            elevation = Ui.dp(this@MainActivity, 8).toFloat()
            val h = Ui.dp(this@MainActivity, 6)
            val v = Ui.dp(this@MainActivity, 5)
            setPadding(h, v, h, v)
        }
        Tab.values().forEach { t ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                val p = Ui.dp(this@MainActivity, 3)
                setPadding(0, p, 0, p)
                isClickable = true
                setOnClickListener { selectTab(t) }
            }
            val pill = FrameLayout(this).apply {
                background = Ui.rounded(this@MainActivity, Palette.SURFACE, 14)
                layoutParams = LinearLayout.LayoutParams(
                    Ui.dp(this@MainActivity, 52), Ui.dp(this@MainActivity, 28)
                )
            }
            val icon = ImageView(this).apply {
                setImageResource(t.iconRes)
                setColorFilter(Palette.TEXT)
                layoutParams = FrameLayout.LayoutParams(
                    Ui.dp(this@MainActivity, 22), Ui.dp(this@MainActivity, 22), Gravity.CENTER
                )
                contentDescription = getString(t.labelRes)
            }
            pill.addView(icon)
            val label = Ui.label(this, getString(t.labelRes), 11).apply {
                marginTop(2, this@MainActivity)
                gravity = Gravity.CENTER
            }
            item.addView(pill)
            item.addView(label)
            bar.addView(item)
            tabViews[t] = TabViews(pill, icon, label)
        }
        Ui.enhanceClicks(bar)
        return bar
    }

    private fun updateTabStyles() {
        bottomNav.visibility = if (pickerMode) View.GONE else View.VISIBLE
        tabViews.forEach { (t, v) ->
            val active = t == tab && !pickerMode
            v.pill.background = Ui.rounded(
                this, if (active) Palette.YELLOW else Palette.SURFACE, 14
            )
            v.icon.setColorFilter(if (active) Palette.ON_YELLOW else Palette.TEXT_SECONDARY)
            v.icon.alpha = 1f
            v.label.setTextColor(if (active) Palette.TEXT else Palette.TEXT_SECONDARY)
            v.label.setTypeface(v.label.typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
        }
        val activeTab = if (pickerMode) null else tab
        if (activeTab != null && activeTab != lastActiveTab) {
            tabViews[activeTab]?.let { Ui.pop(it.icon) }
        }
        lastActiveTab = activeTab
    }

    private fun selectTab(newTab: Tab) {
        if (pickerMode) return
        if (team == null && newTab == Tab.HOME) {
            tab = Tab.HOME
            pickerMode = true
            errorMessage = null
            render()
            updateTabStyles()
            if (!teamsLoaded || teams.isEmpty()) loadTeams()
            return
        }
        if (tab == newTab) {
            scroll.smoothScrollTo(0, 0)
            return
        }
        removedFavorites.clear()
        tab = newTab
        if (newTab == Tab.FAVORITES) favorites = MatchStore.loadFavorites(this)
        scroll.scrollTo(0, 0)
        render()
        when (tab) {
            Tab.HOME -> if (team != null) loadHome()
            Tab.FAVORITES -> Unit
            Tab.TABLE -> loadStandings()
            Tab.HISTORY -> if (team != null) loadHistory()
            Tab.SETTINGS -> Unit
        }
    }

    // ---------- Rendering ----------

    private fun render() {
        val prevScroll = if (::scroll.isInitialized) scroll.scrollY else 0
        content.removeAllViews()
        countdownRefs.clear()
        updateHintView = null
        updateButtonView = null
        content.addView(statusBadgeRow())
        if (pickerMode) renderTeamPicker() else {
            when (tab) {
                Tab.HOME -> renderMatches()
                Tab.FAVORITES -> renderFavorites()
                Tab.TABLE -> renderStandings()
                Tab.HISTORY -> renderHistory()
                Tab.SETTINGS -> renderSettings()
            }
        }
        updateTabStyles()
        Ui.enhanceClicks(content)
        val revealKey = "${if (pickerMode) "picker" else tab}-${isRefreshing()}-${content.childCount}-${team?.id}-${errorMessage != null}"
        if (prevScroll == 0 && revealKey != lastRevealKey) {
            lastRevealKey = revealKey
            Ui.reveal(content)
        }
        if (prevScroll > 0) scroll.post { scroll.scrollTo(0, prevScroll) }
    }

    private fun renderIfTab(t: Tab) {
        if (tab == t && !pickerMode) render()
    }

    private fun statusBadgeRow(): LinearLayout {
        val row = Ui.horizontal(this).apply {
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = Ui.dp(this@MainActivity, 2) }
        }
        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 8), Ui.dp(this@MainActivity, 8))
            background = Ui.circle(Palette.TEXT_SECONDARY)
        }
        val label = Ui.label(this, getString(R.string.status_checking), 10, bold = true, color = Palette.TEXT_SECONDARY).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.leftMargin = Ui.dp(this@MainActivity, 5)
            layoutParams = lp
        }
        val badge = Ui.horizontal(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.rounded(this@MainActivity, Palette.SURFACE, 12, Palette.BORDER)
            val h = Ui.dp(this@MainActivity, 8)
            val v = Ui.dp(this@MainActivity, 4)
            setPadding(h, v, h, v)
            addView(dot)
            addView(label)
        }
        row.addView(badge)
        statusDot = dot
        statusText = label
        updateStatusBadge()
        return row
    }

    private fun updateStatusBadge() {
        val dot = statusDot ?: return
        val label = statusText ?: return
        val color: Int
        val text: String
        when (netOnline) {
            true -> {
                text = getString(R.string.status_online)
                color = Palette.HOME_TEXT
            }
            false -> {
                text = getString(R.string.status_offline)
                color = Palette.LIVE_TEXT
            }
            else -> {
                text = getString(R.string.status_checking)
                color = Palette.TEXT_SECONDARY
            }
        }
        dot.background = Ui.circle(color)
        label.text = text
        label.setTextColor(color)
    }

    private fun startNetworkMonitor() {
        tickerHandler.removeCallbacks(netRunnable)
        tickerHandler.post(netRunnable)
    }

    private fun checkNetwork() {
        if (netChecking) return
        val cm = getSystemService(ConnectivityManager::class.java)
        val network = cm?.activeNetwork
        val caps = if (network != null) cm.getNetworkCapabilities(network) else null
        if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            setNetworkStatus(false)
            return
        }
        netChecking = true
        netExecutor.execute {
            val ok = KhlApi.ping()
            mainHandler.post {
                netChecking = false
                if (isFinishing || isDestroyed) return@post
                setNetworkStatus(ok)
            }
        }
    }

    private fun setNetworkStatus(online: Boolean) {
        if (netOnline == online) return
        netOnline = online
        updateStatusBadge()
    }

    private fun isRefreshing(): Boolean = when (tab) {
        Tab.HOME -> loading
        Tab.FAVORITES -> false
        Tab.TABLE -> standingsLoading
        Tab.HISTORY -> historyLoading
        Tab.SETTINGS -> false
    }

    private fun header(
        title: String,
        subtitle: String?,
        showBack: Boolean,
        showRefresh: Boolean
    ): LinearLayout {
        val row = Ui.horizontal(this).apply { gravity = Gravity.CENTER_VERTICAL }

        if (showBack) {
            val size = Ui.dp(this, 44)
            val pad = Ui.dp(this, 10)
            row.addView(
                ImageView(this).apply {
                    setImageResource(R.drawable.ic_back)
                    setColorFilter(Palette.TEXT)
                    background = Ui.rounded(this@MainActivity, Palette.SURFACE, 22, Palette.BORDER)
                    elevation = Ui.dp(this@MainActivity, 1).toFloat()
                    setPadding(pad, pad, pad, pad)
                    layoutParams = LinearLayout.LayoutParams(size, size)
                    contentDescription = getString(R.string.back_desc)
                    isClickable = true
                    setOnClickListener {
                        pickerMode = false
                        errorMessage = null
                        render()
                    }
                }
            )
        }

        val titles = Ui.vertical(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            if (showBack) {
                (layoutParams as LinearLayout.LayoutParams).leftMargin = Ui.dp(this@MainActivity, 12)
            }
        }
        titles.addView(Ui.label(this, title, 26, bold = true))
        if (!subtitle.isNullOrBlank()) {
            titles.addView(
                Ui.label(this, subtitle, 13, color = Palette.TEXT_SECONDARY)
                    .apply { marginTop(3, this@MainActivity) }
            )
        }
        row.addView(titles)

        if (showRefresh) {
            val size = Ui.dp(this, 44)
            val pad = Ui.dp(this, 10)
            val refreshing = isRefreshing()
            val refresh = ImageView(this).apply {
                setImageResource(R.drawable.ic_refresh)
                setColorFilter(Palette.TEXT)
                background = Ui.rounded(this@MainActivity, Palette.SURFACE, 22, Palette.BORDER)
                elevation = Ui.dp(this@MainActivity, 1).toFloat()
                setPadding(pad, pad, pad, pad)
                layoutParams = LinearLayout.LayoutParams(size, size)
                contentDescription = getString(R.string.refresh_desc)
                alpha = if (refreshing) 0.4f else 1f
                isClickable = true
                setOnClickListener { refreshCurrentTab() }
            }
            if (refreshing) Ui.spin(refresh)
            row.addView(refresh)
        }
        return row
    }

    private fun teamBadge(t: Team, sizeDp: Int, highlight: Boolean = true): FrameLayout {
        val size = Ui.dp(this, sizeDp)
        val highlighted = highlight && t.id == team?.id
        val badge = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(size, size)
            background = Ui.circle(if (highlighted) Palette.YELLOW else Palette.CHIP)
            clipToOutline = true
        }
        val letter = TextView(this).apply {
            text = t.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
            textSize = sizeDp * 0.42f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (highlighted) Palette.ON_YELLOW else Palette.TEXT)
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val pad = Ui.dp(this, if (sizeDp >= 40) 4 else if (sizeDp >= 28) 3 else 2)
        val logo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(pad, pad, pad, pad)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
        }
        badge.addView(letter)
        badge.addView(logo)
        TeamLogos.load(this, t, logo) {
            logo.visibility = View.VISIBLE
            letter.visibility = View.GONE
        }
        return badge
    }

    private fun loadingLine(text: String): TextView =
        Ui.label(this, text, 14, color = Palette.TEXT_SECONDARY).apply {
            marginTop(24, this@MainActivity)
            gravity = Gravity.CENTER
            Ui.pulse(this)
        }

    private fun renderTeamPicker() {
        content.addView(
            header(
                getString(R.string.pick_team_title),
                getString(R.string.pick_team_subtitle),
                showBack = team != null,
                showRefresh = false
            )
        )

        if (teamsLoading && teams.isEmpty()) {
            content.addView(loadingLine(getString(R.string.loading_teams)))
            return
        }
        if (teams.isEmpty() && errorMessage != null) {
            content.addView(errorCard(errorMessage!!) { loadTeams() }.apply { marginTop(18, this@MainActivity) })
            return
        }
        teams.forEach { t ->
            content.addView(teamCard(t).apply { marginTop(10, this@MainActivity) })
        }
    }

    private fun teamCard(t: Team): LinearLayout {
        val p = Ui.dp(this, 14)
        val row = Ui.horizontal(this).apply {
            background = Ui.cardBackground(this@MainActivity)
            elevation = Ui.dp(this@MainActivity, 1).toFloat()
            setPadding(p, p, p, p)
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            setOnClickListener { selectTeam(t) }
        }
        row.addView(teamBadge(t, 44, highlight = false))
        val texts = Ui.vertical(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            (layoutParams as LinearLayout.LayoutParams).leftMargin = Ui.dp(this@MainActivity, 12)
        }
        texts.addView(Ui.label(this, t.name, 17, bold = true))
        if (t.location.isNotBlank()) {
            texts.addView(
                Ui.label(this, t.location, 13, color = Palette.TEXT_SECONDARY)
                    .apply { marginTop(1, this@MainActivity) }
            )
        }
        row.addView(texts)
        val chevronSize = Ui.dp(this, 24)
        row.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_chevron_right)
                setColorFilter(Palette.TEXT_SECONDARY)
                layoutParams = LinearLayout.LayoutParams(chevronSize, chevronSize)
                contentDescription = null
            }
        )
        return row
    }

    private fun renderSettings() {
        content.addView(
            header(
                getString(R.string.settings_title),
                getString(R.string.settings_subtitle),
                showBack = false,
                showRefresh = false
            )
        )

        content.addView(settingsSectionTitle(getString(R.string.settings_section_notifications)))

        // Reminders toggle card
        val rp = Ui.dp(this, 14)
        val remindersCard = Ui.horizontal(this).apply {
            background = Ui.cardBackground(this@MainActivity)
            elevation = Ui.dp(this@MainActivity, 1).toFloat()
            setPadding(rp, rp, rp, rp)
            gravity = Gravity.CENTER_VERTICAL
        }
        remindersCard.addView(
            Ui.iconBubble(
                this,
                R.drawable.ic_bell,
                Palette.YELLOW_SOFT,
                Palette.TEXT,
                sizeDp = 40,
                iconDp = 20
            )
        )
        val reminderTexts = Ui.vertical(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            (layoutParams as LinearLayout.LayoutParams).leftMargin = Ui.dp(this@MainActivity, 12)
            (layoutParams as LinearLayout.LayoutParams).rightMargin = Ui.dp(this@MainActivity, 8)
        }
        reminderTexts.addView(Ui.label(this, getString(R.string.reminders_title), 16, bold = true))
        reminderTexts.addView(
            Ui.label(this, getString(R.string.reminders_subtitle), 13, color = Palette.TEXT_SECONDARY)
                .apply { marginTop(2, this@MainActivity) }
        )
        remindersCard.addView(reminderTexts)
        remindersCard.addView(
            Switch(this).apply {
                isChecked = MatchStore.remindersEnabled(this@MainActivity)
                setOnCheckedChangeListener { _, isChecked ->
                    MatchStore.setRemindersEnabled(this@MainActivity, isChecked)
                    if (isChecked) requestNotificationPermissionIfNeeded()
                    ReminderScheduler.reschedule(this@MainActivity, matches)
                }
            }
        )
        content.addView(remindersCard.apply { marginTop(10, this@MainActivity) })

        // Reminder and goal notification settings
        val settingsCard = settingsCardView()
        val dayMinutes = MatchStore.reminderDayMinutes(this)
        val dayText = String.format(Locale.US, "%02d:%02d", dayMinutes / 60, dayMinutes % 60)
        settingsCard.addView(
            settingRow(getString(R.string.remind_day_time), dayText) {
                TimePickerDialog(
                    this@MainActivity,
                    { _, hour, minute ->
                        MatchStore.setReminderDayMinutes(this@MainActivity, hour * 60 + minute)
                        ReminderScheduler.reschedule(this@MainActivity, matches)
                        render()
                    },
                    dayMinutes / 60,
                    dayMinutes % 60,
                    true
                ).show()
            }
        )
        settingsCard.addView(settingDivider())
        val beforeOptions = listOf(15, 30, 60, 120, 180)
        fun beforeLabel(minutes: Int): String = when (minutes) {
            15 -> getString(R.string.remind_15_min)
            30 -> getString(R.string.remind_30_min)
            60 -> getString(R.string.remind_1_hour)
            120 -> getString(R.string.remind_2_hours)
            180 -> getString(R.string.remind_3_hours)
            else -> "$minutes мин"
        }
        val beforeMinutes = MatchStore.reminderBeforeMinutes(this)
        settingsCard.addView(
            settingRow(getString(R.string.remind_before_title), beforeLabel(beforeMinutes)) {
                val labels = beforeOptions.map { beforeLabel(it) }.toTypedArray()
                val checked = beforeOptions.indexOf(beforeMinutes)
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(R.string.remind_before_title)
                    .setSingleChoiceItems(labels, checked) { dialog, which ->
                        MatchStore.setReminderBeforeMinutes(this@MainActivity, beforeOptions[which])
                        ReminderScheduler.reschedule(this@MainActivity, matches)
                        dialog.dismiss()
                        render()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        )
        settingsCard.addView(settingDivider())
        settingsCard.addView(
            settingRow(
                getString(R.string.goal_notifications_title),
                "",
                Switch(this).apply {
                    isChecked = MatchStore.goalNotificationsEnabled(this@MainActivity)
                    setOnCheckedChangeListener { _, isChecked ->
                        MatchStore.setGoalNotificationsEnabled(this@MainActivity, isChecked)
                        if (isChecked) {
                            requestNotificationPermissionIfNeeded()
                            GoalNotifier.sync(this@MainActivity, matches)
                        } else {
                            GoalNotifier.cancel(this@MainActivity)
                        }
                    }
                }
            )
        )
        content.addView(settingsCard.apply { marginTop(10, this@MainActivity) })

        content.addView(settingsSectionTitle(getString(R.string.settings_section_appearance)))
        val appearanceCard = settingsCardView()
        appearanceCard.addView(
            settingRow(
                getString(R.string.settings_theme),
                themeLabel(MatchStore.themeMode(this))
            ) { showThemeDialog() }
        )
        content.addView(appearanceCard.apply { marginTop(10, this@MainActivity) })

        content.addView(settingsSectionTitle(getString(R.string.settings_section_about)))
        val aboutCard = settingsCardView()
        aboutCard.addView(
            settingRow(
                getString(R.string.settings_version),
                UpdateChecker.currentVersion(this)
            )
        )
        content.addView(aboutCard.apply { marginTop(10, this@MainActivity) })

        updateBanner()
    }

    private fun settingsSectionTitle(text: String): TextView =
        Ui.label(this, text, 13, bold = true, color = Palette.TEXT_SECONDARY).apply {
            marginTop(20, this@MainActivity)
            letterSpacing = 0.04f
        }

    private fun settingsCardView(): LinearLayout = Ui.vertical(this).apply {
        background = Ui.cardBackground(this@MainActivity)
        elevation = Ui.dp(this@MainActivity, 1).toFloat()
        val h = Ui.dp(this@MainActivity, 14)
        val v = Ui.dp(this@MainActivity, 4)
        setPadding(h, v, h, v)
    }

    private fun settingRow(
        title: String,
        valueText: String,
        trailing: View? = null,
        onClick: (() -> Unit)? = null
    ): LinearLayout {
        val row = Ui.horizontal(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            val v = Ui.dp(this@MainActivity, 10)
            setPadding(0, v, 0, v)
            if (onClick != null) {
                isClickable = true
                setOnClickListener { onClick() }
            }
        }
        row.addView(
            Ui.label(this, title, 15).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        if (trailing != null) {
            row.addView(trailing)
        } else {
            row.addView(
                Ui.label(this, valueText, 14, bold = true, color = Palette.TEXT_SECONDARY)
            )
        }
        return row
    }

    private fun settingDivider(): View = View(this).apply {
        setBackgroundColor(Palette.DIVIDER)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            Ui.dp(this@MainActivity, 1)
        )
    }

    private fun themeLabel(mode: String): String = getString(
        when (mode) {
            MatchStore.THEME_DARK -> R.string.theme_dark
            MatchStore.THEME_SYSTEM -> R.string.theme_system
            else -> R.string.theme_light
        }
    )

    private fun showThemeDialog() {
        val modes = listOf(MatchStore.THEME_LIGHT, MatchStore.THEME_DARK, MatchStore.THEME_SYSTEM)
        val labels = modes.map { themeLabel(it) }.toTypedArray()
        val current = MatchStore.themeMode(this)
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_theme_dialog_title)
            .setSingleChoiceItems(labels, modes.indexOf(current)) { dialog, which ->
                dialog.dismiss()
                val mode = modes[which]
                if (mode != current) {
                    MatchStore.setThemeMode(this, mode)
                    Palette.applyTheme(this)
                    recreate()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun renderMatches() {
        val currentTeam = team ?: return
        content.addView(
            header(
                getString(R.string.header_title),
                getString(R.string.header_subtitle),
                showBack = false,
                showRefresh = true
            )
        )

        // Current tournament / stage badge.
        val stageText = stage?.label
            ?: matches.firstOrNull { it.stageName.isNotBlank() }?.stageName
        if (!stageText.isNullOrBlank()) {
            val stageRow = Ui.horizontal(this).apply { gravity = Gravity.CENTER_VERTICAL }
            stageRow.addView(
                Ui.roundedLabel(
                    this,
                    stageText,
                    Palette.YELLOW_SOFT,
                    Palette.TEXT,
                    size = 12,
                    hPad = 10,
                    vPad = 6,
                    radius = 10
                )
            )
            content.addView(stageRow.apply { marginTop(12, this@MainActivity) })
        }

        // Selected team card with a yellow Yandex-style accent strip.
        val tp = Ui.dp(this, 14)
        val teamCardOuter = Ui.vertical(this).apply {
            background = Ui.cardBackground(this@MainActivity)
            elevation = Ui.dp(this@MainActivity, 1).toFloat()
            clipToOutline = true
        }
        teamCardOuter.addView(
            View(this).apply {
                setBackgroundColor(Palette.YELLOW)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    Ui.dp(this@MainActivity, 5)
                )
            }
        )
        val teamCard = Ui.horizontal(this).apply {
            setPadding(tp, tp, tp, tp)
            gravity = Gravity.CENTER_VERTICAL
        }
        teamCard.addView(teamBadge(currentTeam, 50))
        val teamTexts = Ui.vertical(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            (layoutParams as LinearLayout.LayoutParams).leftMargin = Ui.dp(this@MainActivity, 12)
        }
        teamTexts.addView(
            Ui.label(this, getString(R.string.your_team), 10, bold = true, color = Palette.TEXT_SECONDARY)
                .apply { letterSpacing = 0.08f }
        )
        teamTexts.addView(
            Ui.label(this, currentTeam.name, 19, bold = true)
                .apply { marginTop(2, this@MainActivity) }
        )
        if (currentTeam.location.isNotBlank()) {
            teamTexts.addView(
                Ui.label(this, currentTeam.location, 13, color = Palette.TEXT_SECONDARY)
                    .apply { marginTop(1, this@MainActivity) }
            )
        }
        teamCard.addView(teamTexts)
        teamCard.addView(
            Ui.roundedLabel(
                this,
                getString(R.string.change_team),
                Palette.YELLOW,
                Palette.ON_YELLOW,
                size = 13,
                hPad = 14,
                vPad = 9,
                radius = 14
            ).apply {
                isClickable = true
                setOnClickListener { openPicker() }
            }
        )
        teamCardOuter.addView(teamCard)
        content.addView(teamCardOuter.apply { marginTop(12, this@MainActivity) })

        // Upcoming matches section
        val sectionRow = Ui.horizontal(this).apply { gravity = Gravity.CENTER_VERTICAL }
        sectionRow.addView(
            View(this).apply {
                background = Ui.rounded(this@MainActivity, Palette.YELLOW, 3)
                layoutParams = LinearLayout.LayoutParams(
                    Ui.dp(this@MainActivity, 4),
                    Ui.dp(this@MainActivity, 20)
                )
            }
        )
        sectionRow.addView(
            Ui.label(this, getString(R.string.section_matches), 20, bold = true).apply {
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.leftMargin = Ui.dp(this@MainActivity, 10)
                layoutParams = lp
            }
        )
        content.addView(sectionRow.apply { marginTop(24, this@MainActivity) })

        // Home / away filter chips
        val filterRow = Ui.horizontal(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            marginTop(10, this@MainActivity)
        }
        MatchFilter.values().forEachIndexed { index, f ->
            val active = f == matchFilter
            val chip = Ui.label(
                this,
                getString(f.labelRes),
                12,
                bold = true,
                color = if (active) Palette.ON_YELLOW else Palette.TEXT_SECONDARY
            ).apply {
                background = if (active) Ui.rounded(this@MainActivity, Palette.YELLOW, 12)
                else Ui.rounded(this@MainActivity, Palette.SURFACE, 12, Palette.BORDER)
                val h = Ui.dp(this@MainActivity, 13)
                val v = Ui.dp(this@MainActivity, 7)
                setPadding(h, v, h, v)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                if (index > 0) lp.leftMargin = Ui.dp(this@MainActivity, 8)
                layoutParams = lp
                isClickable = true
                setOnClickListener {
                    if (matchFilter != f) {
                        matchFilter = f
                        render()
                    }
                }
            }
            filterRow.addView(chip)
        }
        content.addView(filterRow)

        val visibleMatches = matches.filter { m ->
            when (matchFilter) {
                MatchFilter.ALL -> true
                MatchFilter.HOME -> m.teamA.id == currentTeam.id
                MatchFilter.AWAY -> m.teamB.id == currentTeam.id
            }
        }
        when {
            matches.isEmpty() && loading -> {
                content.addView(
                    Ui.label(this, getString(R.string.loading_matches), 14, color = Palette.TEXT_SECONDARY)
                        .apply { marginTop(14, this@MainActivity); gravity = Gravity.CENTER }
                )
            }
            matches.isEmpty() && errorMessage != null -> {
                content.addView(
                    errorCard(errorMessage!!) { refreshMatches() }.apply { marginTop(12, this@MainActivity) }
                )
            }
            matches.isEmpty() -> {
                content.addView(
                    Ui.label(this, getString(R.string.no_matches), 14, color = Palette.TEXT_SECONDARY)
                        .apply { marginTop(14, this@MainActivity); gravity = Gravity.CENTER }
                )
            }
            visibleMatches.isEmpty() -> {
                content.addView(
                    Ui.label(this, getString(R.string.no_filtered_matches), 14, color = Palette.TEXT_SECONDARY)
                        .apply { marginTop(14, this@MainActivity); gravity = Gravity.CENTER }
                )
            }
            else -> {
                visibleMatches.forEach { m ->
                    content.addView(matchCard(m).apply { marginTop(10, this@MainActivity) })
                }
            }
        }

        content.addView(
            Ui.label(this, getString(R.string.footer_source), 12, color = Palette.TEXT_SECONDARY)
                .apply {
                    marginTop(20, this@MainActivity)
                    gravity = Gravity.CENTER
                }
        )
    }

    private fun matchCard(match: Match, openDetail: Boolean = false): LinearLayout {
        val zone = ZoneId.systemDefault()
        val currentTeam = team
        val start = Instant.ofEpochMilli(match.startAt).atZone(zone)
        val today = LocalDate.now(zone)
        val date = start.toLocalDate()
        val timeText = start.format(DateTimeFormatter.ofPattern("HH:mm"))
        val live = match.state == "in_progress"
        val showScore = live || match.state == "finished" ||
            ((match.scoreA ?: 0) + (match.scoreB ?: 0) > 0)
        val involvesCurrentTeam = currentTeam != null &&
            (match.teamA.id == currentTeam.id || match.teamB.id == currentTeam.id)
        val isHome = currentTeam != null && match.teamA.id == currentTeam.id
        val leadA = showScore && (match.scoreA ?: 0) > (match.scoreB ?: 0)
        val leadB = showScore && (match.scoreB ?: 0) > (match.scoreA ?: 0)

        val p = Ui.dp(this, 14)
        val card = Ui.vertical(this).apply {
            background = Ui.cardBackground(
                this@MainActivity,
                fillColor = if (live) Palette.LIVE_CARD else Palette.SURFACE,
                strokeColor = if (live) Palette.LIVE_BORDER else Palette.BORDER
            )
            elevation = Ui.dp(this@MainActivity, 1).toFloat()
            setPadding(p, p, p, p)
            if (openDetail) {
                isClickable = true
                setOnClickListener { openMatchDetail(match) }
            }
        }

        val top = Ui.horizontal(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val chipText: String
        val chipBg: Int
        val chipFg: Int
        when {
            live -> {
                chipText = getString(R.string.chip_live)
                chipBg = Palette.LIVE_BG
                chipFg = Palette.LIVE_TEXT
            }
            date == today -> {
                chipText = getString(R.string.chip_today)
                chipBg = Palette.YELLOW
                chipFg = Palette.ON_YELLOW
            }
            date == today.plusDays(1) -> {
                chipText = getString(R.string.chip_tomorrow)
                chipBg = Palette.CHIP
                chipFg = Palette.TEXT
            }
            else -> {
                chipText = formatDate(date)
                chipBg = Palette.CHIP
                chipFg = Palette.TEXT
            }
        }
        val chip = Ui.roundedLabel(this, chipText, chipBg, chipFg)
        if (live) Ui.pulse(chip, minAlpha = 0.5f)
        top.addView(chip)
        if (currentTeam != null && involvesCurrentTeam) {
            top.addView(
                Ui.label(
                    this,
                    MatchFormat.venueText(match, currentTeam),
                    12,
                    bold = true,
                    color = if (isHome) Palette.HOME_TEXT else Palette.AWAY_TEXT
                ).apply {
                    background = Ui.rounded(
                        this@MainActivity,
                        if (isHome) Palette.HOME_BG else Palette.AWAY_BG,
                        10
                    )
                    val h = Ui.dp(this@MainActivity, 9)
                    val v = Ui.dp(this@MainActivity, 5)
                    setPadding(h, v, h, v)
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    lp.leftMargin = Ui.dp(this@MainActivity, 6)
                    layoutParams = lp
                }
            )
        }
        top.addView(
            Ui.label(this, timeText, 15, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                gravity = Gravity.END
            }
        )
        card.addView(top)

        if (!live) {
            val countdown = MatchFormat.countdown(match.startAt)
            if (countdown != null) {
                val cdView = Ui.label(this, countdown, 12, bold = true, color = Palette.TEXT).apply {
                    background = Ui.rounded(this@MainActivity, Palette.CHIP, 10)
                    val h = Ui.dp(this@MainActivity, 9)
                    val v = Ui.dp(this@MainActivity, 5)
                    setPadding(h, v, h, v)
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    lp.topMargin = Ui.dp(this@MainActivity, 9)
                    layoutParams = lp
                }
                card.addView(cdView)
                countdownRefs.add(cdView to match.startAt)
            }
        }

        card.addView(
            teamRow(
                match.teamA,
                score = match.scoreA,
                showScore = showScore,
                leading = leadA
            ).apply { marginTop(12, this@MainActivity) }
        )
        card.addView(
            teamRow(
                match.teamB,
                score = match.scoreB,
                showScore = showScore,
                leading = leadB
            ).apply { marginTop(8, this@MainActivity) }
        )

        val probabilities = if (!live && !showScore) match.oddsProbabilities() else null
        if (probabilities != null) {
            card.addView(predictionBlock(match, probabilities).apply { marginTop(12, this@MainActivity) })
        }

        if (live) {
            card.addView(
                View(this).apply {
                    setBackgroundColor(Palette.LIVE_BORDER)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        Ui.dp(this@MainActivity, 1)
                    ).apply { topMargin = Ui.dp(this@MainActivity, 10) }
                }
            )
            card.addView(
                Ui.label(
                    this,
                    getString(R.string.live_now_format, MatchFormat.liveInfo(match)),
                    12,
                    bold = true,
                    color = Palette.LIVE_TEXT
                ).apply { marginTop(8, this@MainActivity) }
            )
            if (!match.isFree && (match.m3u8Url.isNotBlank() || match.iframeUrl.isNotBlank())) {
                val title = getString(R.string.live_watch) + " · " +
                    match.teamA.name + " — " + match.teamB.name
                card.addView(
                    Ui.actionButton(
                        this,
                        getString(R.string.live_watch),
                        R.drawable.ic_play,
                        Palette.YELLOW,
                        Palette.ON_YELLOW
                    ) {
                        VideoActivity.start(this, title, match.m3u8Url, match.iframeUrl)
                    }.apply { marginTop(10, this@MainActivity) }
                )
            }
        }

        BroadcastUi.section(this, BroadcastUi.links(match))?.let {
            card.addView(it.apply { marginTop(10, this@MainActivity) })
        }

        val favorite = favorites.any { it.id == match.id }
        val actions = Ui.horizontal(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            marginTop(10, this@MainActivity)
        }
        actions.addView(
            Ui.roundedLabel(
                this,
                getString(if (favorite) R.string.favorite_added else R.string.favorite_add),
                if (favorite) Palette.YELLOW else Palette.CHIP,
                if (favorite) Palette.ON_YELLOW else Palette.TEXT,
                size = 12,
                hPad = 12,
                vPad = 7,
                radius = 12
            ).apply {
                isClickable = true
                setOnClickListener { toggleFavorite(match) }
            }
        )
        if (openDetail) {
            actions.addView(
                Ui.label(this, "Подробнее ›", 12, bold = true, color = Palette.TEXT_SECONDARY).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    gravity = Gravity.END
                }
            )
        }
        card.addView(actions)
        return card
    }

    private fun toggleFavorite(match: Match) {
        if (favorites.any { it.id == match.id }) {
            favorites = favorites.filterNot { it.id == match.id }
            if (tab == Tab.FAVORITES) {
                removedFavorites.removeAll { it.id == match.id }
                removedFavorites.add(match)
            }
        } else {
            favorites = (favorites.filterNot { it.id == match.id } + match).sortedBy { it.startAt }
            removedFavorites.removeAll { it.id == match.id }
        }
        MatchStore.saveFavorites(this, favorites)
        renderIfTab(tab)
    }

    private fun openMatchDetail(match: Match) {
        val current = team
        val trackedTeamId = if (current != null &&
            (match.teamA.id == current.id || match.teamB.id == current.id)
        ) current.id else 0
        startActivity(
            Intent(this, MatchDetailActivity::class.java)
                .putExtra(MatchDetailActivity.EXTRA_EVENT_ID, match.id)
                .putExtra(MatchDetailActivity.EXTRA_TEAM_ID, trackedTeamId)
        )
    }

    private fun predictionBlock(match: Match, probs: Triple<Int, Int, Int>): LinearLayout {
        val (pA, pD, pB) = probs
        val box = Ui.vertical(this)
        val titleRow = Ui.horizontal(this).apply { gravity = Gravity.CENTER_VERTICAL }
        titleRow.addView(
            Ui.label(this, "Прогноз на победу", 12, bold = true, color = Palette.TEXT_SECONDARY).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        titleRow.addView(Ui.label(this, "коэффициенты Fonbet", 10, color = Palette.TEXT_SECONDARY))
        box.addView(titleRow)

        val bar = Ui.horizontal(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(this@MainActivity, 6)
            ).apply { topMargin = Ui.dp(this@MainActivity, 8) }
            clipToOutline = true
            background = Ui.rounded(this@MainActivity, Palette.CHIP, 3)
        }
        fun segment(pct: Int, color: Int) {
            if (pct <= 0) return
            bar.addView(View(this).apply {
                setBackgroundColor(color)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, pct.toFloat())
            })
        }
        segment(pA, Palette.YELLOW)
        if (pD > 0) segment(pD, Color.rgb(213, 217, 224))
        segment(pB, Color.rgb(143, 180, 255))
        box.addView(bar)

        val values = Ui.horizontal(this).apply {
            marginTop(6, this@MainActivity)
            gravity = Gravity.TOP
        }
        fun column(pct: Int, name: String, align: Int, big: Boolean) {
            val col = Ui.vertical(this).apply {
                gravity = align
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(Ui.label(this, "$pct%", if (big) 15 else 12, bold = true).apply { gravity = align })
            col.addView(
                Ui.label(this, name, 10, color = Palette.TEXT_SECONDARY).apply {
                    gravity = align
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
            )
            values.addView(col)
        }
        column(pA, match.teamA.name, Gravity.START, true)
        if (pD > 0) column(pD, "Ничья", Gravity.CENTER, false)
        column(pB, match.teamB.name, Gravity.END, true)
        box.addView(values)
        return box
    }

    private fun teamRow(
        t: Team,
        score: Int? = null,
        showScore: Boolean = false,
        leading: Boolean = false
    ): LinearLayout {
        val row = Ui.horizontal(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(teamBadge(t, 30))
        row.addView(
            Ui.label(this, t.name, 17, bold = leading || !showScore).apply {
                val lp = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                )
                lp.leftMargin = Ui.dp(this@MainActivity, 10)
                layoutParams = lp
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        )
        if (showScore) {
            row.addView(
                Ui.roundedLabel(
                    this,
                    (score ?: 0).toString(),
                    bg = if (leading) Palette.YELLOW else Palette.CHIP,
                    fg = if (leading) Palette.ON_YELLOW else Palette.TEXT,
                    size = 16,
                    hPad = 11,
                    vPad = 4,
                    radius = 10
                )
            )
        }
        return row
    }

    private fun renderStandings() {
        content.addView(
            header(
                getString(R.string.table_title),
                stage?.label ?: "",
                showBack = false,
                showRefresh = true
            )
        )
        val subTabs = Ui.horizontal(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            marginTop(12, this@MainActivity)
        }
        listOf(false to R.string.table_subtab_table, true to R.string.table_subtab_bracket)
            .forEachIndexed { index, (isBracket, labelRes) ->
                val active = showBracket == isBracket
                val chip = Ui.label(
                    this,
                    getString(labelRes),
                    13,
                    bold = true,
                    color = if (active) Palette.ON_YELLOW else Palette.TEXT_SECONDARY
                ).apply {
                    background = if (active) Ui.rounded(this@MainActivity, Palette.YELLOW, 12)
                    else Ui.rounded(this@MainActivity, Palette.SURFACE, 12, Palette.BORDER)
                    val h = Ui.dp(this@MainActivity, 14)
                    val v = Ui.dp(this@MainActivity, 8)
                    setPadding(h, v, h, v)
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    if (index > 0) lp.leftMargin = Ui.dp(this@MainActivity, 8)
                    layoutParams = lp
                    isClickable = true
                    setOnClickListener {
                        if (showBracket != isBracket) {
                            showBracket = isBracket
                            render()
                            if (showBracket && playoff == null && !standingsLoading) loadStandings()
                        }
                    }
                }
                subTabs.addView(chip)
            }
        content.addView(subTabs)

        if (showBracket) {
            renderPlayoffBracket()
            return
        }

        when {
            standingsLoading && standings.isEmpty() -> {
                content.addView(loadingLine(getString(R.string.loading_table)))
            }
            standings.isEmpty() && standingsError != null -> {
                content.addView(
                    errorCard(standingsError!!) { loadStandings() }.apply { marginTop(14, this@MainActivity) }
                )
            }
            standings.isEmpty() -> {
                content.addView(
                    Ui.label(this, getString(R.string.table_empty), 14, color = Palette.TEXT_SECONDARY)
                        .apply { marginTop(20, this@MainActivity); gravity = Gravity.CENTER }
                )
            }
            else -> {
                content.addView(standingsTable().apply { marginTop(14, this@MainActivity) })
                content.addView(
                    Ui.label(this, getString(R.string.table_legend), 11, color = Palette.TEXT_SECONDARY)
                        .apply { marginTop(10, this@MainActivity); gravity = Gravity.CENTER }
                )
                content.addView(
                    Ui.label(this, getString(R.string.team_tap_hint), 11, color = Palette.TEXT_SECONDARY)
                        .apply { marginTop(4, this@MainActivity); gravity = Gravity.CENTER }
                )
            }
        }
    }

    private fun renderPlayoffBracket() {
        val bracket = playoff
        if (bracket == null) {
            when {
                standingsLoading -> content.addView(
                    Ui.label(this, getString(R.string.loading_bracket), 14, color = Palette.TEXT_SECONDARY)
                        .apply { marginTop(24, this@MainActivity); gravity = Gravity.CENTER }
                )
                standingsError != null -> content.addView(
                    errorCard(standingsError!!) { loadStandings() }.apply { marginTop(14, this@MainActivity) }
                )
                else -> content.addView(
                    Ui.label(this, getString(R.string.bracket_empty), 14, color = Palette.TEXT_SECONDARY)
                        .apply { marginTop(24, this@MainActivity); gravity = Gravity.CENTER }
                )
            }
            return
        }
        content.addView(
            Ui.label(
                this,
                getString(R.string.bracket_season_format, bracket.season),
                13,
                color = Palette.TEXT_SECONDARY
            ).apply { marginTop(14, this@MainActivity) }
        )
        val west = bracket.rounds
            .filter { it.title.contains("Запад", ignoreCase = true) }
            .sortedByDescending { it.level }
        val east = bracket.rounds
            .filter { it.title.contains("Восток", ignoreCase = true) }
            .sortedByDescending { it.level }
        val finalRound = bracket.rounds.firstOrNull {
            it.level == 0 && !it.title.contains("Запад", ignoreCase = true) &&
                !it.title.contains("Восток", ignoreCase = true)
        } ?: bracket.rounds.firstOrNull { it.level == 0 }

        val columns = mutableListOf<BracketColumn>()
        var finalIndex = -1
        if (west.isNotEmpty() && east.isNotEmpty() && finalRound != null) {
            west.forEach { columns.add(bracketSideColumn(it, getString(R.string.bracket_west))) }
            finalIndex = columns.size
            columns.add(BracketColumn(getString(R.string.bracket_round_final), "", finalRound.pairs))
            east.asReversed().forEach { columns.add(bracketSideColumn(it, getString(R.string.bracket_east))) }
        } else {
            bracket.rounds.forEach { round ->
                columns.add(BracketColumn(round.title, "", round.pairs))
            }
        }

        val cardW = Ui.dp(this, 176)
        val cardH = Ui.dp(this, 68)
        val gapX = Ui.dp(this, 34)
        val pitch = cardH + Ui.dp(this, 12)
        val headerH = Ui.dp(this, 38)
        val pad = Ui.dp(this, 12)
        val colCount = columns.size
        val baseFirstCenter = pad + headerH + cardH / 2f

        fun baseCenters(count: Int): List<Float> =
            List(count) { baseFirstCenter + it * pitch }

        fun groupCenters(feeder: List<Float>, count: Int): List<Float> {
            if (count <= 0 || feeder.isEmpty()) return emptyList()
            if (feeder.size < count) {
                return List(count) { i -> feeder[minOf(feeder.size - 1, i * feeder.size / count)] }
            }
            return List(count) { i ->
                val start = i * feeder.size / count
                val end = maxOf(start + 1, (i + 1) * feeder.size / count).coerceAtMost(feeder.size)
                feeder.subList(start, end).average().toFloat()
            }
        }

        val centers = MutableList(colCount) { emptyList<Float>() }
        if (finalIndex in 1 until colCount - 1) {
            centers[0] = baseCenters(columns[0].pairs.size)
            for (i in 1 until finalIndex) centers[i] = groupCenters(centers[i - 1], columns[i].pairs.size)
            centers[colCount - 1] = baseCenters(columns[colCount - 1].pairs.size)
            for (i in colCount - 2 downTo finalIndex + 1) {
                centers[i] = groupCenters(centers[i + 1], columns[i].pairs.size)
            }
            val left = centers[finalIndex - 1].takeIf { it.isNotEmpty() }
            val right = centers[finalIndex + 1].takeIf { it.isNotEmpty() }
            centers[finalIndex] = when {
                left != null && right != null -> {
                    val c = (left.average() + right.average()).toFloat() / 2f
                    List(columns[finalIndex].pairs.size) { c }
                }
                left != null -> groupCenters(left, columns[finalIndex].pairs.size)
                right != null -> groupCenters(right, columns[finalIndex].pairs.size)
                else -> baseCenters(columns[finalIndex].pairs.size)
            }
        } else if (colCount > 0) {
            centers[0] = baseCenters(columns[0].pairs.size)
            for (i in 1 until colCount) centers[i] = groupCenters(centers[i - 1], columns[i].pairs.size)
        }

        fun columnX(c: Int): Int = pad + c * (cardW + gapX)
        val maxCenter = centers.flatten().maxOrNull() ?: 0f
        val canvasW = pad * 2 + colCount * cardW + maxOf(0, colCount - 1) * gapX
        val canvasH = maxOf(
            pad + headerH + cardH + pad,
            (maxCenter + cardH / 2f + pad).roundToInt()
        )
        val canvas = BracketLinesView(this)
        val rects = MutableList(colCount) { emptyList<RectF>() }
        for (c in 0 until colCount) {
            val x = columnX(c)
            val header = Ui.vertical(this).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = FrameLayout.LayoutParams(cardW, headerH).apply {
                    leftMargin = x
                    topMargin = pad
                }
            }
            header.addView(
                Ui.label(this, columns[c].title, 11, bold = true, color = Palette.TEXT_SECONDARY).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
            )
            if (columns[c].subtitle.isNotBlank()) {
                header.addView(
                    Ui.label(this, columns[c].subtitle, 10, color = Palette.TEXT_SECONDARY).apply {
                        gravity = Gravity.CENTER
                    }
                )
            }
            canvas.addView(header)

            val colRects = mutableListOf<RectF>()
            columns[c].pairs.forEachIndexed { p, pair ->
                val cy = centers[c].getOrNull(p) ?: baseFirstCenter
                val top = (cy - cardH / 2f).roundToInt()
                canvas.addView(playoffCardView(pair), FrameLayout.LayoutParams(cardW, cardH).apply {
                    leftMargin = x
                    topMargin = top
                })
                colRects.add(RectF(x.toFloat(), top.toFloat(), (x + cardW).toFloat(), (top + cardH).toFloat()))
            }
            rects[c] = colRects
        }

        fun connect(feeder: RectF, target: RectF) {
            val targetOnRight = target.centerX() > feeder.centerX()
            val edgeX = if (targetOnRight) feeder.right else feeder.left
            val targetX = if (targetOnRight) target.left else target.right
            val midX = (edgeX + targetX) / 2f
            val fy = feeder.centerY()
            val ty = target.centerY()
            canvas.addLine(edgeX, fy, midX, fy)
            if (fy != ty) canvas.addLine(midX, fy, midX, ty)
            canvas.addLine(midX, ty, targetX, ty)
        }

        for (c in 0 until colCount - 1) {
            val leftCount = columns[c].pairs.size
            val rightCount = columns[c + 1].pairs.size
            if (leftCount == 0 || rightCount == 0) continue
            if (leftCount >= rightCount) {
                for (t in 0 until rightCount) {
                    val start = t * leftCount / rightCount
                    val end = maxOf(start + 1, (t + 1) * leftCount / rightCount).coerceAtMost(leftCount)
                    for (f in start until end) connect(rects[c][f], rects[c + 1][t])
                }
            } else {
                for (t in 0 until leftCount) {
                    val start = t * rightCount / leftCount
                    val end = maxOf(start + 1, (t + 1) * rightCount / leftCount).coerceAtMost(rightCount)
                    for (f in start until end) connect(rects[c + 1][f], rects[c][t])
                }
            }
        }

        val horizontalScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(canvas, FrameLayout.LayoutParams(canvasW, canvasH))
        }
        content.addView(horizontalScroll.apply { marginTop(6, this@MainActivity) })
        if (finalIndex >= 0) {
            val finalCenterX = columnX(finalIndex) + cardW / 2f
            horizontalScroll.post {
                if (horizontalScroll.width > 0) {
                    horizontalScroll.scrollTo(
                        (finalCenterX - horizontalScroll.width / 2f).roundToInt().coerceAtLeast(0),
                        0
                    )
                }
            }
        }
        content.addView(
            Ui.label(this, getString(R.string.bracket_hint), 11, color = Palette.TEXT_SECONDARY)
                .apply { marginTop(2, this@MainActivity); gravity = Gravity.CENTER }
        )
    }

    private fun bracketSideColumn(round: PlayoffRound, conference: String): BracketColumn {
        val title = when (round.level) {
            3 -> getString(R.string.bracket_round_qf)
            2 -> getString(R.string.bracket_round_sf)
            1 -> getString(R.string.bracket_round_cf)
            else -> round.title
        }
        return BracketColumn(title, conference, round.pairs)
    }

    private fun playoffCardView(pair: PlayoffPair): LinearLayout {
        val card = Ui.vertical(this).apply {
            background = Ui.cardBackground(this@MainActivity, radius = 14)
            elevation = Ui.dp(this@MainActivity, 1).toFloat()
            gravity = Gravity.CENTER_VERTICAL
            val h = Ui.dp(this@MainActivity, 8)
            val v = Ui.dp(this@MainActivity, 6)
            setPadding(h, v, h, v)
            contentDescription = getString(
                R.string.bracket_open_series,
                pair.teamA.name,
                pair.teamB.name
            )
            isClickable = true
            setOnClickListener { showSeriesDialog(pair) }
        }
        fun teamLine(t: Team, score: Int, winner: Boolean): LinearLayout {
            val row = Ui.horizontal(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
            }
            row.addView(teamBadge(t, 22, highlight = winner))
            row.addView(
                Ui.label(
                    this,
                    t.name,
                    12,
                    bold = winner,
                    color = if (winner) Palette.TEXT else Palette.TEXT_SECONDARY
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        leftMargin = Ui.dp(this@MainActivity, 6)
                    }
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
            )
            row.addView(
                Ui.label(
                    this,
                    score.toString(),
                    13,
                    bold = winner,
                    color = if (winner) Palette.ON_YELLOW else Palette.TEXT_SECONDARY
                ).apply {
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        Ui.dp(this@MainActivity, 28),
                        Ui.dp(this@MainActivity, 22)
                    )
                    if (winner) background = Ui.rounded(this@MainActivity, Palette.YELLOW, 7)
                }
            )
            return row
        }
        card.addView(teamLine(pair.teamA, pair.scoreA, pair.winner == 0))
        card.addView(teamLine(pair.teamB, pair.scoreB, pair.winner == 1))
        return card
    }

    private fun showSeriesDialog(pair: PlayoffPair) {
        val tracked = team?.id?.takeIf { it == pair.teamA.id || it == pair.teamB.id } ?: 0
        var dialog: AlertDialog? = null
        val list = Ui.vertical(this).apply {
            val h = Ui.dp(this@MainActivity, 20)
            val v = Ui.dp(this@MainActivity, 6)
            setPadding(h, v, h, v)
        }
        if (pair.games.isEmpty()) {
            list.addView(
                Ui.label(this, getString(R.string.bracket_no_games), 13, color = Palette.TEXT_SECONDARY)
            )
        }
        pair.games.forEachIndexed { index, game ->
            val scoreText = game.score + if (game.ots.isNotBlank()) " ${game.ots}" else ""
            val enabled = game.eventId != 0L
            val row = Ui.label(
                this,
                getString(R.string.bracket_game_format, index + 1, scoreText),
                14,
                bold = true,
                color = if (enabled) Palette.TEXT else Palette.TEXT_SECONDARY
            ).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.rounded(this@MainActivity, Palette.CHIP, 10)
                val h = Ui.dp(this@MainActivity, 14)
                val v = Ui.dp(this@MainActivity, 10)
                setPadding(h, v, h, v)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = Ui.dp(this@MainActivity, 6) }
                if (enabled) {
                    isClickable = true
                    setOnClickListener {
                        dialog?.dismiss()
                        MatchDetailActivity.start(this@MainActivity, game.eventId, tracked)
                    }
                }
            }
            list.addView(row)
        }
        dialog = AlertDialog.Builder(this)
            .setTitle(
                getString(
                    R.string.bracket_series_title_format,
                    pair.teamA.name,
                    pair.teamB.name,
                    pair.scoreA,
                    pair.scoreB
                )
            )
            .setView(list)
            .setNegativeButton(R.string.bracket_close, null)
            .create()
        dialog.show()
    }

    private fun standingsTable(): LinearLayout {
        val card = Ui.vertical(this).apply {
            background = Ui.cardBackground(this@MainActivity)
            elevation = Ui.dp(this@MainActivity, 1).toFloat()
            val p = Ui.dp(this@MainActivity, 8)
            setPadding(p, p, p, p)
        }
        card.addView(standingsRowView(null, highlighted = false))
        standings.forEach { row ->
            card.addView(standingsRowView(row, highlighted = row.id == team?.id))
        }
        return card
    }

    private fun standingsRowView(row: StandingRow?, highlighted: Boolean): LinearLayout {
        val isHeader = row == null
        val rowView = Ui.horizontal(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            val h = Ui.dp(this@MainActivity, 6)
            val v = Ui.dp(this@MainActivity, if (isHeader) 6 else 7)
            setPadding(h, v, h, v)
            if (highlighted) {
                background = Ui.rounded(this@MainActivity, Palette.YELLOW_SOFT, 12)
            }
            if (!isHeader) {
                isClickable = true
                setOnClickListener {
                    row?.let { r -> TeamActivity.start(this@MainActivity, r.id, r.name) }
                }
            }
        }
        val numColor = if (isHeader) Palette.TEXT_SECONDARY else Palette.TEXT
        val numSize = if (isHeader) 11 else 12

        fun num(
            text: String,
            widthDp: Int,
            bold: Boolean = false,
            color: Int = numColor,
            size: Int = numSize
        ): TextView = Ui.label(this, text, size, bold = bold || isHeader, color = color).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                Ui.dp(this@MainActivity, widthDp),
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        rowView.addView(num(if (isHeader) "№" else row!!.rank.toString(), 26))
        if (isHeader) {
            rowView.addView(
                Ui.label(this, "Команда", 11, bold = true, color = Palette.TEXT_SECONDARY).apply {
                    val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    lp.leftMargin = Ui.dp(this@MainActivity, 4)
                    layoutParams = lp
                }
            )
        } else {
            val r = row!!
            val teamRow = Ui.horizontal(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = Ui.dp(this@MainActivity, 2)
                }
            }
            teamRow.addView(
                teamBadge(Team(r.id, r.name, r.location, r.image), 24, highlight = highlighted)
            )
            teamRow.addView(
                Ui.label(this, r.name, 13, bold = highlighted).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                    ).apply { leftMargin = Ui.dp(this@MainActivity, 6) }
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
            )
            rowView.addView(teamRow)
        }

        if (isHeader) {
            rowView.addView(num(getString(R.string.table_col_games), 26))
            rowView.addView(num(getString(R.string.table_col_wins), 26))
            rowView.addView(num(getString(R.string.table_col_losses), 26))
            rowView.addView(num(getString(R.string.table_col_goals), 52))
            rowView.addView(num(getString(R.string.table_col_points), 32))
        } else {
            val r = row!!
            rowView.addView(num(r.gp.toString(), 26))
            rowView.addView(num((r.w + r.otw + r.sow).toString(), 26))
            rowView.addView(num((r.l + r.otl + r.sol).toString(), 26))
            rowView.addView(num("${r.gf}-${r.ga}", 52, size = 11))
            rowView.addView(num(r.pts.toString(), 32, bold = true, color = Palette.TEXT, size = 13))
        }
        return rowView
    }

    private fun renderFavorites() {
        content.addView(
            header(
                getString(R.string.tab_favorites),
                getString(R.string.favorites_subtitle),
                showBack = false,
                showRefresh = false
            )
        )
        val items = (favorites + removedFavorites.filter { r -> favorites.none { it.id == r.id } })
            .sortedBy { it.startAt }
        if (items.isEmpty()) {
            content.addView(
                Ui.label(this, getString(R.string.favorites_empty), 14, color = Palette.TEXT_SECONDARY)
                    .apply { marginTop(20, this@MainActivity); gravity = Gravity.CENTER }
            )
        } else {
            items.forEach { m ->
                content.addView(matchCard(m, openDetail = true).apply { marginTop(10, this@MainActivity) })
            }
        }
    }

    private fun syncFavorites(fresh: List<Match>) {
        if (favorites.isEmpty() || fresh.isEmpty()) return
        val byId = fresh.associateBy { it.id }
        val updated = favorites.map { fav ->
            val f = byId[fav.id] ?: return@map fav
            f.copy(
                oddsA = f.oddsA ?: fav.oddsA,
                oddsDraw = f.oddsDraw ?: fav.oddsDraw,
                oddsB = f.oddsB ?: fav.oddsB,
                oddsUrl = f.oddsUrl.ifBlank { fav.oddsUrl },
                yandexId = f.yandexId.ifBlank { fav.yandexId },
                yandexRights = f.yandexRights || fav.yandexRights,
                khlId = if (f.khlId != 0L) f.khlId else fav.khlId,
                outerStageId = if (f.outerStageId != 0) f.outerStageId else fav.outerStageId
            )
        }
        if (updated != favorites) {
            favorites = updated
            MatchStore.saveFavorites(this, updated)
        }
    }

    private fun renderHistory() {
        content.addView(
            header(
                getString(R.string.history_title),
                getString(R.string.history_subtitle),
                showBack = false,
                showRefresh = true
            )
        )
        if (team != null) {
            val searchRow = Ui.horizontal(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginTop(12, this@MainActivity)
            }
            val input = EditText(this).apply {
                hint = getString(R.string.history_search_hint)
                setHintTextColor(Palette.TEXT_SECONDARY)
                setTextColor(Palette.TEXT)
                textSize = 14f
                isSingleLine = true
                inputType = InputType.TYPE_CLASS_TEXT
                imeOptions = EditorInfo.IME_ACTION_SEARCH
                background = Ui.rounded(this@MainActivity, Palette.SURFACE, 12, Palette.CHIP, 1)
                val h = Ui.dp(this@MainActivity, 14)
                val v = Ui.dp(this@MainActivity, 10)
                setPadding(h, v, h, v)
                setText(historyQuery)
                setSelection(historyQuery.length)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val clear = Ui.label(this, "✕", 16, bold = true, color = Palette.TEXT_SECONDARY).apply {
                gravity = Gravity.CENTER
                isClickable = true
                contentDescription = getString(R.string.history_search_clear)
                background = Ui.rounded(this@MainActivity, Palette.CHIP, 20)
                val s = Ui.dp(this@MainActivity, 40)
                layoutParams = LinearLayout.LayoutParams(s, s).apply { leftMargin = Ui.dp(this@MainActivity, 8) }
                visibility = if (historyQuery.isEmpty()) View.GONE else View.VISIBLE
                setOnClickListener { input.setText("") }
            }
            input.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString() ?: ""
                    if (q == historyQuery) return
                    historyQuery = q
                    historyAutoLoads = 0
                    historyLoadMoreError = false
                    clear.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
                    updateHistoryList()
                    if (q.isNotBlank()) autoLoadHistoryForSearch()
                }
            })
            searchRow.addView(input)
            searchRow.addView(clear)
            content.addView(searchRow)
        }
        val list = Ui.vertical(this)
        historyListView = list
        content.addView(list)
        updateHistoryList()
    }

    private fun updateHistoryList() {
        val listView = historyListView ?: return
        if (listView.parent == null) return
        val currentTeam = team ?: return
        listView.removeAllViews()
        val query = historyQuery.trim()
        when {
            historyLoading && history.isEmpty() -> {
                listView.addView(loadingLine(getString(R.string.loading_history)))
                Ui.enhanceClicks(listView)
                return
            }
            history.isEmpty() && historyError != null -> {
                listView.addView(
                    errorCard(historyError!!) { loadHistory() }.apply { marginTop(14, this@MainActivity) }
                )
                Ui.enhanceClicks(listView)
                return
            }
            history.isEmpty() -> {
                listView.addView(
                    Ui.label(this, getString(R.string.history_empty), 14, color = Palette.TEXT_SECONDARY)
                        .apply { marginTop(20, this@MainActivity); gravity = Gravity.CENTER }
                )
                Ui.enhanceClicks(listView)
                return
            }
        }
        val filtered = if (query.isEmpty()) {
            history
        } else {
            history.filter { HistorySearch.matches(it, query, currentTeam.id) }
        }
        if (query.isNotEmpty()) {
            listView.addView(
                Ui.label(this, getString(R.string.history_found, filtered.size), 12, color = Palette.TEXT_SECONDARY)
                    .apply { marginTop(10, this@MainActivity) }
            )
            val yearAgo = System.currentTimeMillis() - 365L * 24 * 60 * 60 * 1000
            val (recent, older) = filtered.partition { it.startAt >= yearAgo }
            listOf(R.string.history_recent to recent, R.string.history_older to older).forEach { (title, items) ->
                if (items.isEmpty()) return@forEach
                listView.addView(
                    Ui.label(this, getString(title), 12, bold = true, color = Palette.TEXT_SECONDARY)
                        .apply { marginTop(12, this@MainActivity) }
                )
                items.forEach { m ->
                    listView.addView(historyCard(m).apply { marginTop(10, this@MainActivity) })
                }
            }
        } else {
            filtered.forEach { m ->
                listView.addView(historyCard(m).apply { marginTop(10, this@MainActivity) })
            }
        }
        if (query.isNotEmpty() && filtered.isEmpty() && !historyLoadingMore && !historyHasMore) {
            listView.addView(
                Ui.label(this, getString(R.string.history_search_empty), 14, color = Palette.TEXT_SECONDARY)
                    .apply { marginTop(16, this@MainActivity); gravity = Gravity.CENTER }
            )
        }
        if (historyLoadingMore) {
            listView.addView(loadingLine(getString(R.string.history_loading_more)))
        } else if (historyLoadMoreError) {
            listView.addView(
                Ui.label(this, getString(R.string.history_load_more_error), 12, color = Palette.TEXT_SECONDARY)
                    .apply {
                        marginTop(10, this@MainActivity)
                        gravity = Gravity.CENTER
                        setOnClickListener { loadMoreHistory() }
                    }
            )
        }
        if (historyHasMore && !historyLoadingMore) {
            listView.addView(
                Ui.actionButton(
                    this,
                    getString(R.string.history_load_more),
                    null,
                    Palette.YELLOW,
                    Palette.ON_YELLOW
                ) { loadMoreHistory() }.apply {
                    marginTop(12, this@MainActivity)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = Ui.dp(this@MainActivity, 12) }
                }
            )
        }
        Ui.enhanceClicks(listView)
    }

    private fun refreshHistoryUi() {
        val listView = historyListView
        if (listView != null && listView.parent != null) updateHistoryList() else renderIfTab(Tab.HISTORY)
    }

    private fun historyCard(m: Match): LinearLayout {
        val currentTeam = team ?: return Ui.vertical(this)
        val start = Instant.ofEpochMilli(m.startAt).atZone(ZoneId.systemDefault())
        val result = MatchFormat.resultText(m, currentTeam.id)
        val card = Ui.vertical(this).apply {
            background = Ui.cardBackground(this@MainActivity)
            elevation = Ui.dp(this@MainActivity, 1).toFloat()
            val p = Ui.dp(this@MainActivity, 14)
            setPadding(p, p, p, p)
            isClickable = true
            setOnClickListener {
                startActivity(
                    Intent(this@MainActivity, MatchDetailActivity::class.java)
                        .putExtra(MatchDetailActivity.EXTRA_EVENT_ID, m.id)
                        .putExtra(MatchDetailActivity.EXTRA_TEAM_ID, currentTeam.id)
                )
            }
        }
        val top = Ui.horizontal(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(
            Ui.label(
                this,
                MatchFormat.dateWithYear(start.toLocalDate()) + ", " + MatchFormat.time(m),
                13,
                bold = true
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        if (result != null) {
            val win = result == "Победа"
            top.addView(
                Ui.roundedLabel(
                    this,
                    result,
                    if (win) Palette.HOME_BG else Palette.LIVE_BG,
                    if (win) Palette.HOME_TEXT else Palette.LIVE_TEXT,
                    size = 11,
                    hPad = 9,
                    vPad = 5,
                    radius = 9
                )
            )
        }
        card.addView(top)

        card.addView(
            Ui.label(
                this,
                MatchFormat.venueText(m, currentTeam),
                11,
                bold = true,
                color = Palette.TEXT_SECONDARY
            ).apply {
                background = Ui.rounded(this@MainActivity, Palette.CHIP, 9)
                val h = Ui.dp(this@MainActivity, 8)
                val v = Ui.dp(this@MainActivity, 4)
                setPadding(h, v, h, v)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.topMargin = Ui.dp(this@MainActivity, 8)
                layoutParams = lp
            }
        )

        val leadA = (m.scoreA ?: 0) > (m.scoreB ?: 0)
        val leadB = (m.scoreB ?: 0) > (m.scoreA ?: 0)
        card.addView(
            teamRow(m.teamA, score = m.scoreA, showScore = true, leading = leadA)
                .apply { marginTop(12, this@MainActivity) }
        )
        card.addView(
            teamRow(m.teamB, score = m.scoreB, showScore = true, leading = leadB)
                .apply { marginTop(8, this@MainActivity) }
        )
        return card
    }

    private fun updateBanner() {
        val info = updateInfo ?: return
        val p = Ui.dp(this, 12)
        val card = Ui.horizontal(this).apply {
            background = Ui.rounded(this@MainActivity, Palette.YELLOW_SOFT, 16)
            setPadding(p, p, p, p)
            gravity = Gravity.CENTER_VERTICAL
        }
        val texts = Ui.vertical(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(
            Ui.label(this, getString(R.string.update_available, info.version), 14, bold = true)
        )
        val hintView = Ui.label(
            this,
            updateStatus ?: getString(R.string.update_hint),
            12,
            color = Palette.TEXT_SECONDARY
        ).apply { marginTop(2, this@MainActivity) }
        texts.addView(hintView)
        updateHintView = hintView
        card.addView(texts)
        val gap = Ui.dp(this, 8)
        val buttonView = Ui.roundedLabel(
            this,
            getString(R.string.update_download),
            Palette.YELLOW,
            Palette.ON_YELLOW,
            size = 13,
            hPad = 12,
            vPad = 8,
            radius = 12
        ).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.leftMargin = gap
            layoutParams = lp
            isClickable = true
            setOnClickListener { startUpdateInstall(info) }
        }
        updateButtonView = buttonView
        card.addView(buttonView)
        card.addView(
            Ui.label(this, "✕", 14, bold = true, color = Palette.TEXT_SECONDARY).apply {
                contentDescription = getString(R.string.update_dismiss)
                val h = Ui.dp(this@MainActivity, 10)
                setPadding(h, h, h, h)
                isClickable = true
                setOnClickListener {
                    if (updateDownloading || updateInstalling) return@setOnClickListener
                    UpdateChecker.dismiss(this@MainActivity, info.version)
                    updateInfo = null
                    updateStatus = null
                    updateHintView = null
                    updateButtonView = null
                    render()
                }
            }
        )
        content.addView(card)
        (card.layoutParams as LinearLayout.LayoutParams).bottomMargin = Ui.dp(this, 12)
        updateBannerTexts()
    }

    private fun updateBannerTexts() {
        updateHintView?.text = updateStatus ?: getString(R.string.update_hint)
        val button = updateButtonView ?: return
        val busy = updateDownloading || updateInstalling
        button.text = when {
            updateDownloading -> getString(R.string.update_busy_download)
            updateInstalling -> getString(R.string.update_busy_install)
            else -> getString(R.string.update_download)
        }
        button.isClickable = !busy
        button.alpha = if (busy) 0.6f else 1f
    }

    private fun handleUpdateOnResume() {
        if (updateAwaitingPermission) {
            updateAwaitingPermission = false
            val info = updateInfo
            if (info != null && UpdateInstaller.canInstall(this)) {
                startUpdateInstall(info)
                return
            }
            updateStatus = getString(R.string.update_permission_needed)
            updateBannerTexts()
        }
        if (updateInstalling) {
            updateInstalling = false
            updateStatus = null
            updateBannerTexts()
        }
    }

    private fun startUpdateInstall(info: UpdateChecker.UpdateInfo) {
        if (updateDownloading || updateInstalling) return
        if (!UpdateInstaller.canInstall(this)) {
            updateStatus = getString(R.string.update_permission_needed)
            updateBannerTexts()
            updateAwaitingPermission = UpdateInstaller.requestInstallPermission(this)
            if (!updateAwaitingPermission) {
                updateStatus = null
                updateBannerTexts()
            }
            return
        }
        updateDownloading = true
        updateStatus = getString(R.string.update_downloading, 0)
        updateBannerTexts()
        val app = applicationContext
        updateExecutor.execute {
            val error = UpdateInstaller.downloadAndInstall(app, info.url) { pct ->
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    updateStatus = getString(R.string.update_downloading, pct)
                    updateHintView?.text = updateStatus
                }
            }
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                updateDownloading = false
                if (error == null) {
                    updateInstalling = true
                    updateStatus = getString(R.string.update_installing)
                } else {
                    updateStatus = getString(R.string.update_error) + ": " + error
                }
                updateBannerTexts()
                if (error != null) {
                    Toast.makeText(this, updateStatus, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun checkForUpdates() {
        if (!UpdateChecker.isCheckDue(this)) return
        executor.execute {
            UpdateChecker.fetchLatest(this)
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                val fresh = UpdateChecker.cachedUpdate(this)
                if (fresh != null && fresh != updateInfo) {
                    updateInfo = fresh
                    if (!updateDownloading && !updateInstalling) updateStatus = null
                    if (!pickerMode) render()
                }
            }
        }
    }

    private fun formatDate(date: LocalDate): String {
        val fmt = DateTimeFormatter.ofPattern("d MMM", Locale("ru", "RU"))
        return date.format(fmt).replace(".", "")
    }

    private fun updateCountdowns() {
        if (countdownRefs.isEmpty()) return
        val now = System.currentTimeMillis()
        countdownRefs.forEach { (view, startAt) ->
            view.text = MatchFormat.countdown(startAt, now) ?: getString(R.string.countdown_soon)
        }
    }

    private fun errorCard(message: String, onRetry: () -> Unit): LinearLayout {
        val p = Ui.dp(this, 16)
        val card = Ui.vertical(this).apply {
            background = Ui.cardBackground(this@MainActivity)
            setPadding(p, p, p, p)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        card.addView(Ui.label(this, message, 14, color = Palette.TEXT_SECONDARY).apply {
            gravity = Gravity.CENTER
        })
        card.addView(
            Ui.roundedLabel(
                this,
                getString(R.string.retry),
                Palette.YELLOW,
                Palette.ON_YELLOW,
                size = 14,
                hPad = 18,
                vPad = 10,
                radius = 12
            ).apply {
                marginTop(12, this@MainActivity)
                isClickable = true
                setOnClickListener { onRetry() }
            }
        )
        return card
    }

    // ---------- Actions ----------

    private fun openPicker() {
        pickerMode = true
        errorMessage = null
        render()
        if (!teamsLoaded || teams.isEmpty()) loadTeams()
    }

    private fun selectTeam(t: Team) {
        MatchStore.saveTeam(this, t)
        MatchStore.setWidgetIndex(this, 0)
        MatchStore.setWidgetMatchId(this, 0L)
        MatchStore.saveHistory(this, emptyList())
        team = t
        matches = emptyList()
        loading = false
        history = emptyList()
        historyLoading = false
        historyLoaded = false
        historyError = null
        historyHasMore = false
        historyCursor = null
        historyAutoLoads = 0
        historyLoadingMore = false
        historyLoadMoreError = false
        historyQuery = ""
        historyListView = null
        pickerMode = false
        tab = Tab.HOME
        matchFilter = MatchFilter.ALL
        errorMessage = null
        ReminderScheduler.reschedule(this, emptyList())
        scroll.scrollTo(0, 0)
        render()
        loadHome()
    }

    private fun refreshCurrentTab() {
        if (pickerMode) {
            loadTeams()
            return
        }
        when (tab) {
            Tab.HOME -> if (team != null) loadHome()
            Tab.FAVORITES -> {
                favorites = MatchStore.loadFavorites(this)
                render()
            }
            Tab.TABLE -> loadStandings()
            Tab.HISTORY -> if (team != null) loadHistory()
            Tab.SETTINGS -> Unit
        }
    }

    private fun loadTeams() {
        if (teamsLoading) return
        teamsLoading = true
        errorMessage = null
        render()
        executor.execute {
            val result = runCatching { KhlApi.fetchTeams() }
            mainHandler.post {
                teamsLoading = false
                result.onSuccess {
                    teams = it
                    teamsLoaded = true
                    errorMessage = null
                    MatchStore.saveTeams(this, it)
                }.onFailure {
                    if (teams.isEmpty()) errorMessage = getString(R.string.error_teams)
                }
                render()
            }
        }
    }

    private fun loadHome() {
        val currentTeam = team ?: return
        if (loading) return
        loading = true
        errorMessage = null
        if (matches.isEmpty()) renderIfTab(Tab.HOME) else renderIfTab(Tab.HOME)
        val teamId = currentTeam.id
        executor.execute {
            val result = runCatching { KhlApi.fetchMatches(teamId, withLive = false) }
            val freshStage = if (stage == null && result.isSuccess) {
                runCatching { KhlApi.fetchCurrentStage() }.getOrNull()
            } else null
            mainHandler.post {
                if (team?.id != teamId) {
                    loading = false
                    return@post
                }
                loading = false
                if (freshStage != null) {
                    stage = freshStage
                    MatchStore.saveStage(this, freshStage)
                }
                result.onSuccess { list ->
                    val oldOdds = matches.associateBy { it.id }
                    val merged = list.map { m ->
                        val old = oldOdds[m.id]
                        if (old != null && old.oddsA != null && m.oddsA == null) {
                            m.copy(oddsA = old.oddsA, oddsDraw = old.oddsDraw, oddsB = old.oddsB, oddsUrl = old.oddsUrl)
                        } else m
                    }
                    matches = merged
                    MatchStore.saveMatches(this, merged)
                    syncFavorites(merged)
                    errorMessage = null
                    ReminderScheduler.reschedule(this, merged)
                    fetchOdds()
                    fetchLiveUpdates()
                    if (pendingNearestMatch && tab == Tab.HOME && !pickerMode) {
                        pendingNearestMatch = false
                        nearestMatch()?.let { openMatchDetail(it) }
                    }
                }.onFailure {
                    if (matches.isEmpty()) errorMessage = getString(R.string.error_matches)
                }
                lastRefreshAt = System.currentTimeMillis()
                renderIfTab(Tab.HOME)
            }
        }
    }

    /** Refreshes live clock/score separately so the match list renders before these requests finish. */
    private fun fetchLiveUpdates() {
        matches.filter { it.state == "in_progress" }.forEach { m ->
            if (!liveRequested.add(m.id)) return@forEach
            oddsExecutor.execute {
                val details = runCatching { KhlApi.fetchLiveDetails(m.id) }.getOrNull()
                mainHandler.post {
                    liveRequested.remove(m.id)
                    if (details == null || isFinishing || isDestroyed) return@post
                    if (matches.none { it.id == m.id }) return@post
                    matches = matches.map {
                        if (it.id == m.id) it.copy(
                            scoreA = details.scoreA ?: it.scoreA,
                            scoreB = details.scoreB ?: it.scoreB,
                            period = details.period ?: it.period,
                            clockSeconds = details.clockSeconds,
                            hasVideo = it.hasVideo || details.hasVideo,
                            m3u8Url = it.m3u8Url.ifBlank { details.m3u8Url },
                            iframeUrl = it.iframeUrl.ifBlank { details.iframeUrl }
                        ) else it
                    }
                    MatchStore.saveMatches(this, matches)
                    renderIfTab(Tab.HOME)
                }
            }
        }
    }

    /** Loads bookmaker odds for upcoming matches and refreshes home cards as they arrive. */
    private fun fetchOdds() {
        val now = System.currentTimeMillis()
        matches.filter {
            it.oddsA == null && it.oddsB == null &&
                it.state != "finished" && it.state != "in_progress" && it.startAt > now
        }.forEach { m ->
            if (!oddsRequested.add(m.id)) return@forEach
            oddsExecutor.execute {
                val odds = runCatching { KhlApi.fetchMatchOdds(m.id) }.getOrNull()
                mainHandler.post {
                    if (odds == null) {
                        oddsRequested.remove(m.id)
                        return@post
                    }
                    if (isFinishing || isDestroyed) return@post
                    if (matches.none { it.id == m.id }) return@post
                    matches = matches.map {
                        if (it.id == m.id) it.copy(
                            oddsA = odds.teamAWin,
                            oddsDraw = odds.draw.takeIf { d -> d > 1.0 },
                            oddsB = odds.teamBWin,
                            oddsUrl = odds.url
                        ) else it
                    }
                    MatchStore.saveMatches(this, matches)
                    renderIfTab(Tab.HOME)
                }
            }
        }
    }

    private fun refreshMatches() {
        loadHome()
    }

    private fun loadStandings() {
        if (standingsLoading) return
        standingsLoading = true
        standingsError = null
        if (standings.isEmpty()) renderIfTab(Tab.TABLE)
        val cachedStage = stage
        executor.execute {
            val result = runCatching {
                val freshStage = cachedStage
                    ?: runCatching { KhlApi.fetchCurrentStage() }.getOrNull()
                    ?: throw IllegalStateException("No stage")
                freshStage to KhlApi.fetchStandings(freshStage)
            }
            mainHandler.post {
                result.onFailure {
                    standingsLoading = false
                    if (standings.isEmpty()) standingsError = getString(R.string.error_table)
                    lastRefreshAt = System.currentTimeMillis()
                    renderIfTab(Tab.TABLE)
                }.onSuccess { (freshStage, rows) ->
                    stage = freshStage
                    MatchStore.saveStage(this, freshStage)
                    standings = rows
                    MatchStore.saveStandings(this, rows)
                    TableWidgetProvider.updateAll(this)
                    standingsLoaded = true
                    standingsError = null
                    renderIfTab(Tab.TABLE)
                    // Bracket parsing is slow on a weak network; show the table while it runs.
                    executor.execute {
                        val bracket = runCatching { KhlApi.fetchPlayoffBracket() }.getOrNull()
                        mainHandler.post {
                            standingsLoading = false
                            if (bracket != null) playoff = bracket
                            lastRefreshAt = System.currentTimeMillis()
                            renderIfTab(Tab.TABLE)
                        }
                    }
                }
            }
        }
    }

    private fun loadHistory() {
        val currentTeam = team ?: return
        if (historyLoading) return
        val firstLoad = !historyLoaded
        historyLoading = true
        historyLoadingMore = false
        historyLoadMoreError = false
        historyError = null
        if (history.isEmpty()) renderIfTab(Tab.HISTORY)
        val teamId = currentTeam.id
        executor.execute {
            val result = runCatching {
                KhlApi.fetchHistoryPage(teamId, null, emptySet())
            }
            mainHandler.post {
                if (team?.id != teamId) {
                    historyLoading = false
                    return@post
                }
                historyLoading = false
                result.onSuccess { page ->
                    history = (page.matches + history)
                        .distinctBy { it.id }
                        .sortedByDescending { it.startAt }
                    if (firstLoad) {
                        historyCursor = page.next
                        historyHasMore = page.hasMore
                    } else {
                        historyHasMore = historyHasMore && page.hasMore
                    }
                    MatchStore.saveHistory(this, history)
                    syncFavorites(page.matches)
                    historyLoaded = true
                    historyError = null
                }.onFailure {
                    if (history.isEmpty()) historyError = getString(R.string.error_history)
                }
                lastRefreshAt = System.currentTimeMillis()
                refreshHistoryUi()
                autoLoadHistoryForSearch()
            }
        }
    }

    private fun loadMoreHistory() {
        val currentTeam = team ?: return
        if (historyLoading || historyLoadingMore || !historyHasMore) return
        val cursor = historyCursor ?: return
        historyLoadingMore = true
        historyLoadMoreError = false
        refreshHistoryUi()
        val teamId = currentTeam.id
        val knownIds = history.map { it.id }.toSet()
        executor.execute {
            val result = runCatching {
                KhlApi.fetchHistoryPage(teamId, cursor, knownIds)
            }
            mainHandler.post {
                if (team?.id != teamId) {
                    historyLoadingMore = false
                    return@post
                }
                historyLoadingMore = false
                result.onSuccess { page ->
                    val added = page.matches.count { it.id !in knownIds }
                    history = (history + page.matches)
                        .distinctBy { it.id }
                        .sortedByDescending { it.startAt }
                    historyCursor = page.next
                    historyHasMore = page.hasMore && added > 0
                    MatchStore.saveHistory(this, history)
                    syncFavorites(page.matches)
                    historyError = null
                }.onFailure {
                    historyLoadMoreError = true
                }
                refreshHistoryUi()
                if (!historyLoadMoreError) autoLoadHistoryForSearch()
            }
        }
    }

    private fun autoLoadHistoryForSearch() {
        if (!shouldAutoLoadHistory()) return
        historyAutoLoads++
        loadMoreHistory()
    }

    private fun shouldAutoLoadHistory(): Boolean {
        if (historyQuery.isBlank() || !historyHasMore || historyLoading || historyLoadingMore || historyLoadMoreError) {
            return false
        }
        if (historyAutoLoads >= HISTORY_AUTO_LOAD_LIMIT) return false
        val oldest = history.minOfOrNull { it.startAt } ?: return true
        // With a year, stop once loading has passed that year; otherwise only preload the last 12 months.
        val year = Regex("(?<!\\d)(19|20)\\d{2}(?!\\d)").find(historyQuery)?.value?.toIntOrNull()
            ?: return oldest >= System.currentTimeMillis() - 365L * 24 * 60 * 60 * 1000
        return Instant.ofEpochMilli(oldest).atZone(ZoneId.systemDefault()).year >= year
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 42)
        }
    }
}

private class BracketLinesView(context: Context) : FrameLayout(context) {
    private val lines = mutableListOf<FloatArray>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (Palette.isDark) Color.parseColor("#5F6672") else Color.parseColor("#A9B1BE")
        style = Paint.Style.STROKE
        strokeWidth = Ui.dp(context, 2).toFloat()
        strokeCap = Paint.Cap.ROUND
    }

    init {
        setWillNotDraw(false)
    }

    fun addLine(x1: Float, y1: Float, x2: Float, y2: Float) {
        lines.add(floatArrayOf(x1, y1, x2, y2))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (l in lines) canvas.drawLine(l[0], l[1], l[2], l[3], paint)
    }
}
