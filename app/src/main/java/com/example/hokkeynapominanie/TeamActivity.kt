package com.example.hokkeynapominanie

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Team details: info, season stats and full roster with photos and player stats. */
class TeamActivity : Activity() {

    companion object {
        private const val EXTRA_TEAM_ID = "team_id"
        private const val EXTRA_TEAM_NAME = "team_name"

        fun start(context: Context, teamId: Int, teamName: String) {
            context.startActivity(
                Intent(context, TeamActivity::class.java)
                    .putExtra(EXTRA_TEAM_ID, teamId)
                    .putExtra(EXTRA_TEAM_NAME, teamName)
            )
        }
    }

    private enum class Screen { ROSTER, PLAYER, COMPARE, PICKER }

    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private val executor = Executors.newSingleThreadExecutor()
    private val teamsExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var teamId = 0
    private var teamName = ""
    private var teamInfo: TeamInfo? = null
    private var teamPlayers: List<PlayerStat> = emptyList()
    private var clubs: List<Team> = emptyList()
    @Volatile
    private var clubsRequested = false
    private var pickerGeneration = 0
    private var rosterScrollY = 0
    private var screen = Screen.ROSTER
    private var compareBase: PlayerStat? = null
    private var compareOther: PlayerStat? = null
    private var compareOtherTeam = ""
    private var pickerClubId = 0
    private var pickerPosition = 0
    private var pickerQuery = ""

    private fun applyEffects(animate: Boolean = true) {
        Ui.enhanceClicks(content)
        if (animate) Ui.reveal(content)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Palette.applyTheme(this)
        setTheme(if (Palette.isDark) R.style.Theme_Hokkey_Dark else R.style.Theme_Hokkey)
        super.onCreate(savedInstanceState)
        teamId = intent.getIntExtra(EXTRA_TEAM_ID, 0)
        teamName = intent.getStringExtra(EXTRA_TEAM_NAME).orEmpty()
        clubs = withCurrentClub(MatchStore.loadTeams(this))
        pickerClubId = teamId

        content = Ui.vertical(this).apply {
            val p = Ui.dp(this@TeamActivity, 16)
            setPadding(p, p, p, Ui.dp(this@TeamActivity, 84))
        }
        scroll = ScrollView(this).apply {
            setBackgroundColor(Palette.BACKGROUND)
            addView(content)
            isFillViewport = true
        }
        val root = FrameLayout(this).apply { setBackgroundColor(Palette.BACKGROUND) }
        root.addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(Ui.floatingBack(this) { handleBack() }, Ui.floatingBackParams(this))
        setContentView(root)
        Ui.applyLightStatusBar(this)

        renderHeader(null)
        content.addView(
            Ui.label(this, getString(R.string.team_loading), 14, color = Palette.TEXT_SECONDARY)
                .apply { marginTop(32, this@TeamActivity); gravity = Gravity.CENTER; Ui.pulse(this) }
        )
        load()
        prefetchClubs()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (screen == Screen.ROSTER) super.onBackPressed() else handleBack()
    }

    private fun handleBack() {
        when (screen) {
            Screen.ROSTER -> finish()
            Screen.PLAYER -> showRosterFromBack()
            Screen.COMPARE -> compareBase?.let { renderPlayerPage(it, animate = false) } ?: finish()
            Screen.PICKER -> {
                pickerGeneration++
                renderComparePage(animate = false)
            }
        }
    }

    override fun onDestroy() {
        pickerGeneration++
        executor.shutdownNow()
        teamsExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun withCurrentClub(list: List<Team>): List<Team> {
        val current = list.firstOrNull { it.id == teamId }
            ?: Team(teamId, teamName.ifBlank { getString(R.string.team_title) }, "", "")
        return listOf(current) + list.filter { it.id != teamId }
    }

    private fun prefetchClubs() {
        if (clubs.size > 1 || clubsRequested || teamId == 0) return
        clubsRequested = true
        teamsExecutor.execute {
            val teams = runCatching { KhlApi.fetchTeams() }.getOrDefault(emptyList())
            if (teams.isEmpty()) {
                clubsRequested = false
                return@execute
            }
            MatchStore.saveTeams(this, teams)
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                clubs = withCurrentClub(teams)
                if (screen == Screen.PICKER && compareBase != null) {
                    val y = scroll.scrollY
                    renderPickerPage(animate = false)
                    scroll.post { if (screen == Screen.PICKER) scroll.scrollTo(0, y) }
                }
            }
        }
    }

    private fun displayTeamName(): String =
        teamInfo?.name?.ifBlank { teamName } ?: teamName.ifBlank { getString(R.string.team_title) }

    private fun pageHeader(title: String, subtitle: String?) {
        content.removeAllViews()
        content.addView(Ui.label(this, title, 26, bold = true))
        if (!subtitle.isNullOrBlank()) {
            content.addView(
                Ui.label(this, subtitle, 13, color = Palette.TEXT_SECONDARY)
                    .apply { marginTop(3, this@TeamActivity) }
            )
        }
    }

    private fun chipStyle(chip: TextView, selected: Boolean) {
        chip.background = if (selected) {
            Ui.rounded(this, Palette.YELLOW, 12)
        } else {
            Ui.rounded(this, Palette.SURFACE, 12, Palette.BORDER)
        }
        chip.setTextColor(if (selected) Palette.ON_YELLOW else Palette.TEXT_SECONDARY)
        Ui.pressEffect(chip)
    }

    private fun playerChip(text: String, selected: Boolean, onClick: () -> Unit): TextView =
        Ui.roundedLabel(
            this,
            text,
            if (selected) Palette.YELLOW else Palette.SURFACE,
            if (selected) Palette.ON_YELLOW else Palette.TEXT_SECONDARY,
            size = 13,
            hPad = 12,
            vPad = 7,
            radius = 12
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = Ui.dp(this@TeamActivity, 8) }
            isClickable = true
            setOnClickListener { onClick() }
            Ui.pressEffect(this)
        }

    private fun load() {
        screen = Screen.ROSTER
        if (teamId == 0) {
            renderError()
            return
        }
        executor.execute {
            val infoResult = runCatching { KhlApi.fetchTeamInfo(teamId) }
            val players = runCatching { KhlApi.fetchTeamPlayers(teamId, useCache = true) }
                .getOrDefault(emptyList())
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                infoResult.onSuccess { info ->
                    teamInfo = info
                    teamPlayers = players
                    render(info, players)
                }.onFailure { renderError() }
            }
        }
    }

    private fun renderHeader(info: TeamInfo?) {
        content.removeAllViews()
        val row = Ui.horizontal(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val titles = Ui.vertical(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titles.addView(Ui.label(this, info?.name?.ifBlank { teamName } ?: teamName.ifBlank { getString(R.string.team_title) }, 24, bold = true))
        val subtitle = listOfNotNull(
            info?.location?.takeIf { it.isNotBlank() },
            info?.arenaName?.takeIf { it.isNotBlank() }
        ).joinToString(" · ")
        if (subtitle.isNotBlank()) {
            titles.addView(
                Ui.label(this, subtitle, 13, color = Palette.TEXT_SECONDARY)
                    .apply { marginTop(3, this@TeamActivity) }
            )
        }
        row.addView(titles)
        content.addView(row)
    }

    private fun renderError() {
        screen = Screen.ROSTER
        renderHeader(null)
        scroll.scrollTo(0, 0)
        val p = Ui.dp(this, 16)
        val card = Ui.vertical(this).apply {
            background = Ui.cardBackground(this@TeamActivity)
            setPadding(p, p, p, p)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        card.addView(
            Ui.label(this, getString(R.string.error_team), 14, color = Palette.TEXT_SECONDARY)
                .apply { gravity = Gravity.CENTER }
        )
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
                marginTop(12, this@TeamActivity)
                isClickable = true
                setOnClickListener {
                    renderHeader(null)
                    content.addView(
                        Ui.label(this@TeamActivity, getString(R.string.team_loading), 14, color = Palette.TEXT_SECONDARY)
                            .apply { marginTop(32, this@TeamActivity); gravity = Gravity.CENTER; Ui.pulse(this) }
                    )
                    load()
                }
            }
        )
        content.addView(card.apply { marginTop(18, this@TeamActivity) })
        applyEffects()
    }

    private fun render(info: TeamInfo, players: List<PlayerStat>, animate: Boolean = true) {
        screen = Screen.ROSTER
        renderHeader(info)
        if (animate) scroll.scrollTo(0, 0)

        // Team card
        val p = Ui.dp(this, 16)
        val teamCard = Ui.vertical(this).apply {
            background = Ui.cardBackground(this@TeamActivity)
            elevation = Ui.dp(this@TeamActivity, 1).toFloat()
            setPadding(p, p, p, p)
        }
        val top = Ui.horizontal(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val logo = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@TeamActivity, 64), Ui.dp(this@TeamActivity, 64))
            background = Ui.circle(Palette.CHIP)
            clipToOutline = true
        }
        val letter = TextView(this).apply {
            text = info.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Palette.TEXT)
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val logoImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
        }
        logo.addView(letter)
        logo.addView(logoImage)
        TeamLogos.load(this, Team(info.id, info.name, info.location, info.image), logoImage) {
            logoImage.visibility = View.VISIBLE
            letter.visibility = View.GONE
        }
        top.addView(logo)
        val texts = Ui.vertical(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            (layoutParams as LinearLayout.LayoutParams).leftMargin = Ui.dp(this@TeamActivity, 14)
        }
        texts.addView(Ui.label(this, info.name, 21, bold = true))
        if (info.location.isNotBlank()) {
            texts.addView(
                Ui.label(this, info.location, 14, color = Palette.TEXT_SECONDARY)
                    .apply { marginTop(2, this@TeamActivity) }
            )
        }
        if (info.founded > 0) {
            texts.addView(
                Ui.label(this, getString(R.string.team_founded, info.founded), 12, color = Palette.TEXT_SECONDARY)
                    .apply { marginTop(2, this@TeamActivity) }
            )
        }
        top.addView(texts)
        teamCard.addView(top)

        if (info.arenaName.isNotBlank() || info.coachName.isNotBlank()) {
            teamCard.addView(divider())
            if (info.arenaName.isNotBlank()) {
                val arena = listOf(info.arenaName, info.arenaCity)
                    .filter { it.isNotBlank() }.distinct().joinToString(", ")
                teamCard.addView(
                    infoRow(getString(R.string.team_arena), arena)
                        .apply { marginTop(10, this@TeamActivity) }
                )
            }
            if (info.coachName.isNotBlank()) {
                teamCard.addView(
                    infoRow(getString(R.string.team_coach), info.coachName)
                        .apply { marginTop(8, this@TeamActivity) }
                )
            }
        }
        content.addView(teamCard.apply { marginTop(16, this@TeamActivity) })

        // Team stats
        if (info.stats.isNotEmpty()) {
            content.addView(sectionTitle(getString(R.string.team_stats)))
            val card = card()
            info.stats.forEachIndexed { index, s ->
                if (index > 0) card.addView(divider())
                val row = Ui.horizontal(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    if (index > 0) marginTop(10, this@TeamActivity)
                }
                row.addView(
                    Ui.label(this, s.label, 14, color = Palette.TEXT_SECONDARY).apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                )
                row.addView(Ui.label(this, s.a, 14, bold = true))
                card.addView(row)
            }
            content.addView(card.apply { marginTop(10, this@TeamActivity) })
        }

        // Roster grouped by role
        content.addView(sectionTitle(getString(R.string.team_squad)))
        if (players.isEmpty()) {
            content.addView(
                Ui.label(this, getString(R.string.team_no_players), 14, color = Palette.TEXT_SECONDARY)
                    .apply { marginTop(10, this@TeamActivity) }
            )
            applyEffects(animate)
            return
        }
        val goalies = players.filter { it.roleKey == "goaltender" }
            .sortedWith(compareByDescending<PlayerStat> { it.games }.thenBy { it.number })
        val defenders = players.filter { it.roleKey == "defensemen" }
            .sortedWith(compareByDescending<PlayerStat> { it.points }.thenByDescending { it.goals })
        val forwards = players.filter { it.roleKey == "forward" }
            .sortedWith(compareByDescending<PlayerStat> { it.points }.thenByDescending { it.goals })
        val others = players.filter { it.roleKey != "goaltender" && it.roleKey != "defensemen" && it.roleKey != "forward" }

        if (goalies.isNotEmpty()) addPlayerGroup(getString(R.string.team_goalkeepers), goalies)
        if (defenders.isNotEmpty()) addPlayerGroup(getString(R.string.team_defenders), defenders)
        if (forwards.isNotEmpty()) addPlayerGroup(getString(R.string.team_forwards), forwards)
        if (others.isNotEmpty()) addPlayerGroup(getString(R.string.team_squad), others)
        applyEffects(animate)
    }

    private fun showRosterFromBack() {
        val info = teamInfo
        if (info == null) {
            finish()
            return
        }
        render(info, teamPlayers, animate = false)
        scroll.scrollTo(0, 0)
        scroll.post { scroll.scrollTo(0, rosterScrollY) }
    }

    private fun addPlayerGroup(title: String, list: List<PlayerStat>) {
        content.addView(
            Ui.label(this, "$title · ${list.size}", 16, bold = true)
                .apply { marginTop(18, this@TeamActivity) }
        )
        val card = card()
        list.forEachIndexed { index, player ->
            if (index > 0) card.addView(divider())
            card.addView(playerRow(player).apply {
                if (index > 0) marginTop(10, this@TeamActivity)
            })
        }
        content.addView(card.apply { marginTop(8, this@TeamActivity) })
    }

    private fun playerRow(p: PlayerStat): LinearLayout {
        val row = Ui.horizontal(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            setOnClickListener { openPlayer(p) }
        }

        val avatar = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@TeamActivity, 46), Ui.dp(this@TeamActivity, 46))
            background = Ui.circle(Palette.CHIP)
            clipToOutline = true
        }
        val letter = TextView(this).apply {
            text = p.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Palette.TEXT)
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val photo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
        }
        avatar.addView(letter)
        avatar.addView(photo)
        if (p.image.isNotBlank()) {
            photo.visibility = View.VISIBLE
            RemoteImages.load(p.image, photo) {
                photo.visibility = View.GONE
                letter.visibility = View.VISIBLE
            }
            letter.visibility = View.GONE
        }
        row.addView(avatar)

        val info = Ui.vertical(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            (layoutParams as LinearLayout.LayoutParams).leftMargin = Ui.dp(this@TeamActivity, 10)
            (layoutParams as LinearLayout.LayoutParams).rightMargin = Ui.dp(this@TeamActivity, 8)
        }
        val number = if (p.number > 0) "#${p.number} " else ""
        info.addView(
            Ui.label(this, number + p.name, 15, bold = true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
        )
        val roleText = roleText(p)
        val personal = mutableListOf<String>()
        if (p.country.isNotBlank()) personal.add(p.country)
        if (p.age > 0) personal.add("${p.age} ${yearsWord(p.age)}")
        if (p.height > 0) personal.add("${p.height} см")
        if (p.weight > 0) personal.add("${p.weight} кг")
        val meta = listOf(roleText).filter { it.isNotBlank() } +
            listOf(personal.joinToString(" · ")).filter { it.isNotBlank() }
        if (meta.isNotEmpty()) {
            info.addView(
                Ui.label(this, meta.joinToString("\n"), 11, color = Palette.TEXT_SECONDARY)
                    .apply { marginTop(3, this@TeamActivity) }
            )
        }
        row.addView(info)

        val right = Ui.vertical(this).apply { gravity = Gravity.END }
        if (p.isGoalie) {
            val pct = p.savePercent
            if (pct != null) {
                right.addView(
                    Ui.label(this, "$pct%", 15, bold = true).apply { gravity = Gravity.END }
                )
                right.addView(
                    Ui.label(this, "отражено", 10, color = Palette.TEXT_SECONDARY)
                        .apply { gravity = Gravity.END }
                )
            } else {
                right.addView(
                    Ui.label(this, "${p.games} игр", 13, bold = true).apply { gravity = Gravity.END }
                )
            }
            right.addView(
                Ui.label(
                    this,
                    "${p.games} игр · ${p.wins} побед · ${p.shutouts} на ноль",
                    10,
                    color = Palette.TEXT_SECONDARY
                ).apply { gravity = Gravity.END; marginTop(2, this@TeamActivity) }
            )
        } else {
            right.addView(
                Ui.label(this, "${p.points} очк.", 15, bold = true).apply { gravity = Gravity.END }
            )
            right.addView(
                Ui.label(
                    this,
                    "${p.goals}+${p.assists} · ${p.games} игр",
                    10,
                    color = Palette.TEXT_SECONDARY
                ).apply { gravity = Gravity.END; marginTop(2, this@TeamActivity) }
            )
        }
        row.addView(right)
        return row
    }

    private fun roleText(p: PlayerStat): String = when {
        p.role.isNotBlank() -> p.role.replaceFirstChar { it.uppercase() }
        p.roleKey == "goaltender" -> getString(R.string.team_goalkeepers).dropLast(2) + "ь"
        p.roleKey == "defensemen" -> "Защитник"
        p.roleKey == "forward" -> "Нападающий"
        else -> ""
    }

    // ---------- Player page ----------

    private fun openPlayer(p: PlayerStat) {
        rosterScrollY = scroll.scrollY
        renderPlayerPage(p)
    }

    private fun renderPlayerPage(p: PlayerStat, animate: Boolean = true) {
        screen = Screen.PLAYER
        content.removeAllViews()

        val pad = Ui.dp(this, 18)
        val hero = Ui.vertical(this).apply {
            background = Ui.cardBackground(this@TeamActivity)
            elevation = Ui.dp(this@TeamActivity, 1).toFloat()
            setPadding(pad, pad, pad, pad)
        }
        val head = Ui.horizontal(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(avatarView(p, 96, 32f))

        val titles = Ui.vertical(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            (layoutParams as LinearLayout.LayoutParams).leftMargin = Ui.dp(this@TeamActivity, 16)
        }
        if (p.number > 0) {
            titles.addView(
                Ui.roundedLabel(
                    this,
                    "#${p.number}",
                    Palette.YELLOW,
                    Palette.ON_YELLOW,
                    size = 12,
                    hPad = 9,
                    vPad = 3,
                    radius = 8
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }
            )
        }
        titles.addView(
            Ui.label(this, p.name, 22, bold = true).apply {
                marginTop(6, this@TeamActivity)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
        )
        val sub = listOf(roleText(p), displayTeamName()).filter { it.isNotBlank() }.joinToString(" · ")
        if (sub.isNotBlank()) {
            titles.addView(
                Ui.label(this, sub, 13, color = Palette.TEXT_SECONDARY)
                    .apply { marginTop(3, this@TeamActivity) }
            )
        }
        head.addView(titles)
        hero.addView(head)

        val facts = mutableListOf<String>()
        if (p.country.isNotBlank()) facts.add(p.country)
        if (p.age > 0) facts.add("${p.age} ${yearsWord(p.age)}")
        if (p.height > 0) facts.add("${p.height} см")
        if (p.weight > 0) facts.add("${p.weight} кг")
        if (facts.isNotEmpty()) {
            val factRow = Ui.horizontal(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginTop(16, this@TeamActivity)
            }
            facts.forEachIndexed { index, fact ->
                val chip = Ui.roundedLabel(this, fact, Palette.CHIP, Palette.TEXT, size = 12, hPad = 4, vPad = 6, radius = 12).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (index > 0) leftMargin = Ui.dp(this@TeamActivity, 6)
                    }
                }
                factRow.addView(chip)
            }
            hero.addView(factRow)
        }
        content.addView(hero)

        content.addView(
            Ui.actionButton(
                this,
                "Сравнить с другим игроком",
                null,
                Palette.YELLOW,
                Palette.ON_YELLOW
            ) { openCompare(p) }.apply { marginTop(12, this@TeamActivity) }
        )

        content.addView(sectionTitle("Статистика сезона"))
        val tiles = Ui.horizontal(this).apply { marginTop(10, this@TeamActivity) }
        val tileItems = if (p.isGoalie) {
            listOf(
                Triple(p.savePercent?.let { "$it%" } ?: "—", "% бросков", true),
                Triple(p.games.toString(), "Игры", false),
                Triple(p.wins.toString(), "Победы", false)
            )
        } else {
            listOf(
                Triple(p.points.toString(), "Очки", true),
                Triple(p.goals.toString(), "Голы", false),
                Triple(p.assists.toString(), "Передачи", false)
            )
        }
        tileItems.forEachIndexed { index, (value, label, accent) ->
            val tile = Ui.vertical(this).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                background = if (accent) {
                    Ui.rounded(this@TeamActivity, Palette.YELLOW, 16)
                } else {
                    Ui.cardBackground(this@TeamActivity, radius = 16)
                }
                val h = Ui.dp(this@TeamActivity, 8)
                val v = Ui.dp(this@TeamActivity, 12)
                setPadding(h, v, h, v)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index > 0) leftMargin = Ui.dp(this@TeamActivity, 8)
                }
            }
            val fg = if (accent) Palette.ON_YELLOW else Palette.TEXT
            val fgSecondary = if (accent) Palette.ON_YELLOW else Palette.TEXT_SECONDARY
            tile.addView(
                Ui.label(this, value, 22, bold = true, color = fg)
                    .apply { gravity = Gravity.CENTER }
            )
            tile.addView(
                Ui.label(this, label, 11, color = fgSecondary)
                    .apply { gravity = Gravity.CENTER; marginTop(2, this@TeamActivity) }
            )
            tiles.addView(tile)
        }
        content.addView(tiles)

        val stats = mutableListOf<Pair<String, String>>()
        stats.add("Игры" to p.games.toString())
        if (p.isGoalie) {
            stats.add("Победы" to p.wins.toString())
            stats.add("Поражения" to p.losses.toString())
            stats.add("Отражено бросков" to p.saves.toString())
            stats.add("Пропущено шайб" to p.goalsAgainst.toString())
            stats.add("Матчи на ноль" to p.shutouts.toString())
            p.savePercent?.let { stats.add("Процент отражённых бросков" to "$it%") }
        } else {
            stats.add("Голы" to p.goals.toString())
            stats.add("Передачи" to p.assists.toString())
            stats.add("Очки" to p.points.toString())
            stats.add("Плюс/минус" to if (p.plusMinus > 0) "+${p.plusMinus}" else p.plusMinus.toString())
        }
        stats.addAll(p.details)
        content.addView(infoCard(stats).apply { marginTop(10, this@TeamActivity) })

        val bio = mutableListOf<Pair<String, String>>()
        if (p.country.isNotBlank()) bio.add("Страна" to p.country)
        if (p.birthday > 0) {
            val date = SimpleDateFormat("d MMMM yyyy", Locale("ru")).format(Date(p.birthday * 1000))
            bio.add("Дата рождения" to date)
        }
        if (p.age > 0) bio.add("Возраст" to "${p.age} ${yearsWord(p.age)}")
        if (p.height > 0) bio.add("Рост" to "${p.height} см")
        if (p.weight > 0) bio.add("Вес" to "${p.weight} кг")
        if (bio.isNotEmpty()) {
            content.addView(sectionTitle("Личные данные"))
            content.addView(infoCard(bio).apply { marginTop(10, this@TeamActivity) })
        }

        scroll.scrollTo(0, 0)
        applyEffects(animate)
    }

    // ---------- Player comparison ----------

    private data class CompareRow(val label: String, val left: String, val right: String, val winner: Int)

    private fun avatarView(p: PlayerStat, sizeDp: Int, textSp: Float): FrameLayout {
        val avatar = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@TeamActivity, sizeDp), Ui.dp(this@TeamActivity, sizeDp))
            background = Ui.circle(Palette.CHIP)
            clipToOutline = true
        }
        val letter = TextView(this).apply {
            text = p.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
            textSize = textSp
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Palette.TEXT)
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val photo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
        }
        avatar.addView(letter)
        avatar.addView(photo)
        if (p.image.isNotBlank()) {
            photo.visibility = View.VISIBLE
            letter.visibility = View.GONE
            RemoteImages.load(p.image, photo) {
                photo.visibility = View.GONE
                letter.visibility = View.VISIBLE
            }
        }
        return avatar
    }

    private fun playerHeaderColumn(p: PlayerStat, team: String): LinearLayout {
        val col = Ui.vertical(this).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(avatarView(p, 64, 22f))
        val num = if (p.number > 0) "#${p.number} " else ""
        col.addView(
            Ui.label(this, num + p.name, 14, bold = true).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                marginTop(6, this@TeamActivity)
            }
        )
        val sub = listOf(roleText(p), team).filter { it.isNotBlank() }.joinToString(" · ")
        if (sub.isNotBlank()) {
            col.addView(
                Ui.label(this, sub, 11, color = Palette.TEXT_SECONDARY).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    marginTop(2, this@TeamActivity)
                }
            )
        }
        return col
    }

    private fun openCompare(base: PlayerStat) {
        compareBase = base
        compareOther = null
        compareOtherTeam = ""
        renderComparePage()
    }

    private fun openCompareWith(base: PlayerStat, other: PlayerStat, otherTeam: String) {
        pickerGeneration++
        compareBase = base
        compareOther = other
        compareOtherTeam = otherTeam
        renderComparePage()
    }

    private fun renderComparePage(animate: Boolean = true) {
        val base = compareBase ?: run {
            showRosterFromBack()
            return
        }
        val other = compareOther
        screen = Screen.COMPARE
        pageHeader("Сравнение игроков", "Сравнение статистики игроков")

        val pad = Ui.dp(this, 16)
        val headerCard = Ui.vertical(this).apply {
            background = Ui.cardBackground(this@TeamActivity)
            elevation = Ui.dp(this@TeamActivity, 1).toFloat()
            setPadding(pad, pad, pad, pad)
        }
        val header = Ui.horizontal(this).apply { gravity = Gravity.TOP }
        header.addView(playerHeaderColumn(base, displayTeamName()))
        header.addView(
            Ui.roundedLabel(
                this,
                "VS",
                Palette.YELLOW,
                Palette.ON_YELLOW,
                size = 12,
                hPad = 8,
                vPad = 6,
                radius = 10
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    leftMargin = Ui.dp(this@TeamActivity, 4)
                    rightMargin = Ui.dp(this@TeamActivity, 4)
                    topMargin = Ui.dp(this@TeamActivity, 22)
                }
            }
        )
        if (other != null) {
            header.addView(playerHeaderColumn(other, compareOtherTeam))
        } else {
            val placeholder = Ui.vertical(this).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val circle = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(this@TeamActivity, 64), Ui.dp(this@TeamActivity, 64))
                background = Ui.circle(Palette.CHIP)
            }
            circle.addView(
                Ui.label(this, "?", 26, bold = true, color = Palette.TEXT_SECONDARY).apply {
                    gravity = Gravity.CENTER
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
            )
            placeholder.addView(circle)
            placeholder.addView(
                Ui.label(this, "Выберите игрока", 12, color = Palette.TEXT_SECONDARY).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    marginTop(4, this@TeamActivity)
                }
            )
            header.addView(placeholder)
        }
        headerCard.addView(header)
        content.addView(headerCard.apply { marginTop(14, this@TeamActivity) })

        content.addView(
            Ui.actionButton(
                this,
                if (other == null) "Выбрать игрока" else "Сменить игрока",
                null,
                Palette.YELLOW,
                Palette.ON_YELLOW
            ) { openPicker(base) }.apply { marginTop(12, this@TeamActivity) }
        )

        if (other != null) {
            content.addView(
                Ui.label(this, "Лучший показатель в строке подсвечен жёлтым", 11, color = Palette.TEXT_SECONDARY)
                    .apply { marginTop(14, this@TeamActivity); gravity = Gravity.CENTER_HORIZONTAL }
            )
            val rowsCard = card()
            comparisonRows(base, other).forEachIndexed { index, row ->
                if (index > 0) rowsCard.addView(divider())
                rowsCard.addView(comparisonRowView(row))
            }
            content.addView(rowsCard.apply { marginTop(10, this@TeamActivity) })
        } else {
            content.addView(
                Ui.label(
                    this,
                    "Подберём игроков той же позиции или из другого клуба — статистика появится рядом.",
                    13,
                    color = Palette.TEXT_SECONDARY
                ).apply {
                    marginTop(16, this@TeamActivity)
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            )
        }

        scroll.scrollTo(0, 0)
        applyEffects(animate)
    }

    private fun comparisonRows(base: PlayerStat, other: PlayerStat): List<CompareRow> {
        val rows = mutableListOf<CompareRow>()
        fun add(
            label: String,
            lv: String,
            rv: String,
            ln: Double? = null,
            rn: Double? = null,
            lowerBetter: Boolean = false
        ) {
            var win = 0
            if (ln != null && rn != null && ln != rn) {
                val leftBetter = if (lowerBetter) ln < rn else ln > rn
                win = if (leftBetter) -1 else 1
            }
            rows.add(CompareRow(label, lv, rv, win))
        }
        fun signed(v: Int) = if (v > 0) "+$v" else v.toString()
        add(
            "Игры",
            base.games.toString(),
            other.games.toString(),
            base.games.toDouble(),
            other.games.toDouble()
        )
        val anySkater = !base.isGoalie || !other.isGoalie
        val anyGoalie = base.isGoalie || other.isGoalie
        if (anySkater) {
            fun sv(p: PlayerStat, v: Int) = if (p.isGoalie) "—" else v.toString()
            fun sd(p: PlayerStat, v: Int) = if (p.isGoalie) null else v.toDouble()
            add("Голы", sv(base, base.goals), sv(other, other.goals), sd(base, base.goals), sd(other, other.goals))
            add("Передачи", sv(base, base.assists), sv(other, other.assists), sd(base, base.assists), sd(other, other.assists))
            add("Очки", sv(base, base.points), sv(other, other.points), sd(base, base.points), sd(other, other.points))
            add(
                "Плюс/минус",
                if (base.isGoalie) "—" else signed(base.plusMinus),
                if (other.isGoalie) "—" else signed(other.plusMinus),
                sd(base, base.plusMinus),
                sd(other, other.plusMinus)
            )
        }
        if (anyGoalie) {
            fun gv(p: PlayerStat, v: Int) = if (p.isGoalie) v.toString() else "—"
            fun gd(p: PlayerStat, v: Int) = if (p.isGoalie) v.toDouble() else null
            add("Победы", gv(base, base.wins), gv(other, other.wins), gd(base, base.wins), gd(other, other.wins))
            add(
                "Поражения",
                gv(base, base.losses),
                gv(other, other.losses),
                gd(base, base.losses),
                gd(other, other.losses),
                lowerBetter = true
            )
            add("Отражено бросков", gv(base, base.saves), gv(other, other.saves), gd(base, base.saves), gd(other, other.saves))
            add(
                "Пропущено шайб",
                gv(base, base.goalsAgainst),
                gv(other, other.goalsAgainst),
                gd(base, base.goalsAgainst),
                gd(other, other.goalsAgainst),
                lowerBetter = true
            )
            add("Матчи на ноль", gv(base, base.shutouts), gv(other, other.shutouts), gd(base, base.shutouts), gd(other, other.shutouts))
            val sp1 = base.savePercent
            val sp2 = other.savePercent
            add(
                "% отражённых бросков",
                sp1?.let { "$it%" } ?: "—",
                sp2?.let { "$it%" } ?: "—",
                if (base.isGoalie) sp1?.toDouble() else null,
                if (other.isGoalie) sp2?.toDouble() else null
            )
        }
        add("Возраст", if (base.age > 0) base.age.toString() else "—", if (other.age > 0) other.age.toString() else "—")
        add("Рост, см", if (base.height > 0) base.height.toString() else "—", if (other.height > 0) other.height.toString() else "—")
        add("Вес, кг", if (base.weight > 0) base.weight.toString() else "—", if (other.weight > 0) other.weight.toString() else "—")
        val rightDetails = other.details.toMap()
        base.details.forEach { (title, lv) ->
            val rv = rightDetails[title] ?: return@forEach
            add(title, lv, rv)
        }
        return rows
    }

    private fun comparisonRowView(row: CompareRow): LinearLayout {
        val line = Ui.horizontal(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            val h = Ui.dp(this@TeamActivity, 4)
            val v = Ui.dp(this@TeamActivity, 4)
            setPadding(h, v, h, v)
        }
        line.addView(
            Ui.label(this, row.label, 12, color = Palette.TEXT_SECONDARY).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                maxLines = 2
            }
        )
        fun cell(text: String, win: Boolean): TextView {
            val l = Ui.label(
                this,
                text,
                14,
                bold = win,
                color = if (text == "—") Palette.TEXT_SECONDARY else Palette.TEXT
            ).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                layoutParams = LinearLayout.LayoutParams(Ui.dp(this@TeamActivity, 74), LinearLayout.LayoutParams.WRAP_CONTENT)
                val h = Ui.dp(this@TeamActivity, 4)
                val v = Ui.dp(this@TeamActivity, 4)
                setPadding(h, v, h, v)
                if (win) background = Ui.rounded(this@TeamActivity, Palette.YELLOW_SOFT, 8)
            }
            return l
        }
        line.addView(cell(row.left, row.winner == -1))
        line.addView(cell(row.right, row.winner == 1))
        return line
    }

    // ---------- Comparison player picker ----------

    private fun openPicker(base: PlayerStat) {
        compareBase = base
        pickerClubId = teamId
        pickerPosition = 0
        pickerQuery = ""
        renderPickerPage()
    }

    private fun renderPickerPage(animate: Boolean = true) {
        val base = compareBase ?: run {
            showRosterFromBack()
            return
        }
        if (clubs.none { it.id == pickerClubId }) {
            pickerClubId = clubs.firstOrNull()?.id ?: teamId
        }
        screen = Screen.PICKER
        val pageGen = ++pickerGeneration
        pageHeader("Игрок для сравнения", "Сравнение с ${base.name}")

        val search = EditText(this).apply {
            hint = "Поиск по фамилии"
            textSize = 14f
            setSingleLine(true)
            setTextColor(Palette.TEXT)
            setHintTextColor(Palette.TEXT_SECONDARY)
            background = Ui.rounded(this@TeamActivity, Palette.SURFACE, 12, Palette.BORDER)
            val h = Ui.dp(this@TeamActivity, 14)
            val v = Ui.dp(this@TeamActivity, 10)
            setPadding(h, v, h, v)
            setText(pickerQuery)
            setSelection(text.length)
        }
        content.addView(search.apply { marginTop(14, this@TeamActivity) })

        content.addView(
            Ui.label(this, "Клуб", 11, color = Palette.TEXT_SECONDARY)
                .apply { marginTop(14, this@TeamActivity) }
        )
        val clubSpinner = Spinner(this).apply {
            adapter = object : ArrayAdapter<String>(
                this@TeamActivity,
                android.R.layout.simple_spinner_item,
                clubs.map { it.name }
            ) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val tv = super.getView(position, convertView, parent) as TextView
                    tv.setTextColor(Palette.TEXT)
                    tv.textSize = 14f
                    val h = Ui.dp(this@TeamActivity, 12)
                    val v = Ui.dp(this@TeamActivity, 8)
                    tv.setPadding(h, v, h, v)
                    return tv
                }

                override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val tv = super.getDropDownView(position, convertView, parent) as TextView
                    tv.setTextColor(Palette.TEXT)
                    tv.textSize = 14f
                    val h = Ui.dp(this@TeamActivity, 14)
                    val v = Ui.dp(this@TeamActivity, 10)
                    tv.setPadding(h, v, h, v)
                    return tv
                }
            }.apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
        }
        content.addView(
            clubSpinner,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = Ui.dp(this@TeamActivity, 4) }
        )

        content.addView(
            Ui.label(this, "Позиция", 11, color = Palette.TEXT_SECONDARY)
                .apply { marginTop(14, this@TeamActivity) }
        )
        val positionRow = Ui.horizontal(this)
        content.addView(
            HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(positionRow)
                marginTop(8, this@TeamActivity)
            }
        )

        val status = Ui.label(this, "Загружаем состав…", 13, color = Palette.TEXT_SECONDARY)
            .apply { marginTop(12, this@TeamActivity) }
        content.addView(status)
        val listBox = Ui.vertical(this).apply {
            background = Ui.cardBackground(this@TeamActivity)
            val h = Ui.dp(this@TeamActivity, 12)
            val v = Ui.dp(this@TeamActivity, 4)
            setPadding(h, v, h, v)
        }
        content.addView(listBox.apply { marginTop(10, this@TeamActivity) })

        val positionLabels = listOf(
            "Та же позиция (${roleText(base)})",
            "Вратари",
            "Защитники",
            "Нападающие",
            "Все позиции"
        )
        val positionRoles = listOf(base.roleKey, "goaltender", "defensemen", "forward", "")

        var roster: List<PlayerStat> = emptyList()
        var loadedClubId = -1
        var loadingRoster = false
        var listRequest = 0

        fun renderList() {
            listBox.removeAllViews()
            if (loadingRoster) {
                listBox.visibility = View.GONE
                status.visibility = View.VISIBLE
                status.text = "Загружаем состав…"
                return
            }
            val roleFilter = positionRoles.getOrElse(pickerPosition) { "" }
            val query = pickerQuery.trim().lowercase()
            var filtered = roster.filter { p ->
                p.id != base.id &&
                    (roleFilter.isBlank() || p.roleKey == roleFilter) &&
                    (query.isBlank() || p.name.lowercase().contains(query))
            }
            filtered = if (roleFilter == "goaltender") {
                filtered.sortedByDescending { it.games }
            } else {
                filtered.sortedWith(compareByDescending<PlayerStat> { it.points }.thenByDescending { it.goals })
            }
            if (filtered.isEmpty()) {
                listBox.visibility = View.GONE
                status.visibility = View.VISIBLE
                status.text = when {
                    roster.isEmpty() -> "В составе этого клуба нет данных игроков."
                    pickerPosition == 0 ->
                        "Игроков той же позиции не найдено. Попробуйте выбрать другую позицию."
                    else -> "Игроки не найдены."
                }
                return
            }
            status.visibility = View.GONE
            listBox.visibility = View.VISIBLE
            val selectedClubName = clubs.firstOrNull { it.id == pickerClubId }?.name ?: ""
            filtered.forEachIndexed { index, p ->
                if (index > 0) listBox.addView(divider())
                val row = Ui.horizontal(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val v = Ui.dp(this@TeamActivity, 8)
                    setPadding(0, v, 0, v)
                    isClickable = true
                    setOnClickListener { openCompareWith(base, p, selectedClubName) }
                }
                row.addView(avatarView(p, 40, 16f))
                val texts = Ui.vertical(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    (layoutParams as LinearLayout.LayoutParams).leftMargin = Ui.dp(this@TeamActivity, 10)
                    (layoutParams as LinearLayout.LayoutParams).rightMargin = Ui.dp(this@TeamActivity, 8)
                }
                val num = if (p.number > 0) "#${p.number} " else ""
                texts.addView(Ui.label(this, num + p.name, 14, bold = true))
                val meta = listOfNotNull(
                    roleText(p).takeIf { it.isNotBlank() },
                    p.country.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                if (meta.isNotBlank()) {
                    texts.addView(
                        Ui.label(this, meta, 11, color = Palette.TEXT_SECONDARY).apply {
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        }
                    )
                }
                row.addView(texts)
                val rightText = if (p.isGoalie) {
                    p.savePercent?.let { "$it%" } ?: "${p.games} игр"
                } else {
                    "${p.points} очк."
                }
                row.addView(Ui.label(this, rightText, 13, bold = true))
                listBox.addView(row)
            }
            Ui.enhanceClicks(listBox)
        }

        fun loadClub(club: Team) {
            pickerClubId = club.id
            if (loadedClubId == club.id) {
                if (!loadingRoster) renderList()
                return
            }
            val cached = KhlApi.cachedTeamPlayers(club.id)
            if (cached != null) {
                roster = cached
                loadedClubId = club.id
                loadingRoster = false
                renderList()
                return
            }
            roster = emptyList()
            loadingRoster = true
            loadedClubId = club.id
            val request = ++listRequest
            renderList()
            executor.execute {
                val list = runCatching { KhlApi.fetchTeamPlayers(club.id, useCache = true) }
                    .getOrDefault(emptyList())
                mainHandler.post {
                    if (request != listRequest || pageGen != pickerGeneration || isFinishing || isDestroyed) return@post
                    roster = list
                    loadingRoster = false
                    renderList()
                }
            }
        }

        val positionChips = positionLabels.mapIndexed { index, label ->
            playerChip(label, index == pickerPosition) {}.also { positionRow.addView(it) }
        }
        fun refreshPositionChips() {
            positionChips.forEachIndexed { index, chip -> chipStyle(chip, index == pickerPosition) }
        }
        positionChips.forEachIndexed { index, chip ->
            chip.setOnClickListener {
                if (pickerPosition != index) {
                    pickerPosition = index
                    refreshPositionChips()
                    renderList()
                }
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                pickerQuery = s?.toString().orEmpty()
                renderList()
            }

            override fun afterTextChanged(s: Editable?) {}
        })

        val initialClubIndex = clubs.indexOfFirst { it.id == pickerClubId }.coerceAtLeast(0)
        clubSpinner.setSelection(initialClubIndex, false)
        clubSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val club = clubs.getOrNull(position) ?: return
                loadClub(club)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        refreshPositionChips()
        val initialClub = clubs.getOrNull(initialClubIndex)
        if (initialClub != null) {
            loadClub(initialClub)
        } else {
            listBox.visibility = View.GONE
            status.text = "Не удалось загрузить список клубов."
        }
        scroll.scrollTo(0, 0)
        applyEffects(animate)
    }

    private fun yearsWord(age: Int): String {
        val m10 = age % 10
        val m100 = age % 100
        return when {
            m10 == 1 && m100 != 11 -> "год"
            m10 in 2..4 && m100 !in 12..14 -> "года"
            else -> "лет"
        }
    }

    private fun infoRow(title: String, value: String, titleWidthDp: Int = 112): LinearLayout {
        val row = Ui.horizontal(this).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(
            Ui.label(this, title, 13, color = Palette.TEXT_SECONDARY).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(this@TeamActivity, titleWidthDp), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
        )
        row.addView(
            Ui.label(this, value, 13, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        return row
    }

    private fun infoCard(rows: List<Pair<String, String>>): LinearLayout {
        val box = card()
        rows.forEachIndexed { index, (title, value) ->
            if (index > 0) box.addView(divider())
            box.addView(infoRow(title, value, titleWidthDp = 170).apply {
                if (index > 0) marginTop(6, this@TeamActivity)
            })
        }
        return box
    }

    private fun card(): LinearLayout {
        val p = Ui.dp(this, 14)
        return Ui.vertical(this).apply {
            background = Ui.cardBackground(this@TeamActivity)
            elevation = Ui.dp(this@TeamActivity, 1).toFloat()
            setPadding(p, p, p, p)
        }
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(Palette.DIVIDER)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            Ui.dp(this@TeamActivity, 1)
        ).apply { topMargin = Ui.dp(this@TeamActivity, 10) }
    }

    private fun sectionTitle(text: String): LinearLayout {
        val row = Ui.horizontal(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            marginTop(22, this@TeamActivity)
        }
        row.addView(
            View(this).apply {
                background = Ui.rounded(this@TeamActivity, Palette.YELLOW, 3)
                layoutParams = LinearLayout.LayoutParams(
                    Ui.dp(this@TeamActivity, 4),
                    Ui.dp(this@TeamActivity, 20)
                )
            }
        )
        row.addView(
            Ui.label(this, text, 19, bold = true).apply {
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.leftMargin = Ui.dp(this@TeamActivity, 10)
                layoutParams = lp
            }
        )
        return row
    }
}
