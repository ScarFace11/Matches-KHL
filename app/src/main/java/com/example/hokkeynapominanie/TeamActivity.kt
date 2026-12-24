package com.example.hokkeynapominanie

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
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

    private lateinit var content: LinearLayout
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var teamId = 0
    private var teamName = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        teamId = intent.getIntExtra(EXTRA_TEAM_ID, 0)
        teamName = intent.getStringExtra(EXTRA_TEAM_NAME).orEmpty()

        content = Ui.vertical(this).apply {
            val p = Ui.dp(this@TeamActivity, 16)
            setPadding(p, p, p, p)
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Palette.BACKGROUND)
            addView(content)
        }
        setContentView(scroll)
        Ui.applyLightStatusBar(this)

        renderHeader(null)
        content.addView(
            Ui.label(this, getString(R.string.team_loading), 14, color = Palette.TEXT_SECONDARY)
                .apply { marginTop(32, this@TeamActivity); gravity = Gravity.CENTER }
        )
        load()
    }

    private fun load() {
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
                infoResult.onSuccess { render(it, players) }.onFailure { renderError() }
            }
        }
    }

    private fun renderHeader(info: TeamInfo?) {
        content.removeAllViews()
        val row = Ui.horizontal(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val size = Ui.dp(this, 44)
        val pad = Ui.dp(this, 10)
        row.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_back)
                background = Ui.rounded(this@TeamActivity, Palette.SURFACE, 22, Palette.BORDER)
                elevation = Ui.dp(this@TeamActivity, 1).toFloat()
                setPadding(pad, pad, pad, pad)
                layoutParams = LinearLayout.LayoutParams(size, size)
                contentDescription = getString(R.string.back_desc)
                isClickable = true
                setOnClickListener { finish() }
            }
        )
        val titles = Ui.vertical(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            (layoutParams as LinearLayout.LayoutParams).leftMargin = Ui.dp(this@TeamActivity, 12)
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
        renderHeader(null)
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
                            .apply { marginTop(32, this@TeamActivity); gravity = Gravity.CENTER }
                    )
                    load()
                }
            }
        )
        content.addView(card.apply { marginTop(18, this@TeamActivity) })
    }

    private fun render(info: TeamInfo, players: List<PlayerStat>) {
        renderHeader(info)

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
        if (info.image.isNotBlank()) {
            RemoteImages.load(info.image, logoImage) { logoImage.visibility = View.GONE }
            logoImage.visibility = View.VISIBLE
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
                teamCard.addView(infoRow(getString(R.string.team_arena), arena))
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
        val row = Ui.horizontal(this).apply { gravity = Gravity.CENTER_VERTICAL }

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
        val roleText = when {
            p.role.isNotBlank() -> p.role.replaceFirstChar { it.uppercase() }
            p.roleKey == "goaltender" -> getString(R.string.team_goalkeepers).dropLast(2) + "ь"
            p.roleKey == "defensemen" -> "Защитник"
            p.roleKey == "forward" -> "Нападающий"
            else -> ""
        }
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

    private fun yearsWord(age: Int): String {
        val m10 = age % 10
        val m100 = age % 100
        return when {
            m10 == 1 && m100 != 11 -> "год"
            m10 in 2..4 && m100 !in 12..14 -> "года"
            else -> "лет"
        }
    }

    private fun infoRow(title: String, value: String): LinearLayout {
        val row = Ui.horizontal(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            marginTop(10, this@TeamActivity)
        }
        row.addView(
            Ui.label(this, title, 13, color = Palette.TEXT_SECONDARY).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(this@TeamActivity, 112), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
        )
        row.addView(
            Ui.label(this, value, 13, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        return row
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
