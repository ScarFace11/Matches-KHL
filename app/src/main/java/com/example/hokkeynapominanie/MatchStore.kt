package com.example.hokkeynapominanie

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object MatchStore {
    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"
    const val THEME_SYSTEM = "system"

    private const val PREFS = "khl_prefs"
    private const val KEY_TEAM = "team_json"
    private const val KEY_TEAMS = "teams_json"
    private const val KEY_MATCHES = "matches_json"
    private const val KEY_HISTORY = "history_json"
    private const val KEY_FAVORITES = "favorites_json"
    private const val KEY_ENABLED = "reminders_enabled"
    private const val KEY_CODES = "scheduled_codes"
    private const val KEY_STAGE = "stage_json"
    private const val KEY_STANDINGS = "standings_json"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_REMIND_DAY_MIN = "remind_day_min"
    private const val KEY_REMIND_BEFORE_MIN = "remind_before_min"
    private const val KEY_GOAL_NOTIF = "goal_notif_enabled"
    private const val KEY_WIDGET_INDEX = "widget_index"
    private const val KEY_WIDGET_MATCH_ID = "widget_match_id"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadTeam(context: Context): Team? {
        val json = prefs(context).getString(KEY_TEAM, null) ?: return null
        return try {
            val team = teamFromJson(JSONObject(json))
            if (team.id == 0) null else team
        } catch (_: Exception) {
            null
        }
    }

    fun saveTeam(context: Context, team: Team) {
        prefs(context).edit().putString(KEY_TEAM, teamToJson(team).toString()).apply()
    }

    fun loadTeams(context: Context): List<Team> {
        val json = prefs(context).getString(KEY_TEAMS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(json)
            val result = mutableListOf<Team>()
            for (i in 0 until arr.length()) {
                val team = teamFromJson(arr.optJSONObject(i) ?: continue)
                if (team.id != 0 && team.name.isNotBlank()) result.add(team)
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveTeams(context: Context, teams: List<Team>) {
        val arr = JSONArray()
        teams.forEach { arr.put(teamToJson(it)) }
        prefs(context).edit().putString(KEY_TEAMS, arr.toString()).apply()
    }

    fun loadMatches(context: Context): List<Match> =
        parseMatches(prefs(context).getString(KEY_MATCHES, null))

    fun loadHistory(context: Context): List<Match> =
        parseMatches(prefs(context).getString(KEY_HISTORY, null)).sortedByDescending { it.startAt }

    fun saveHistory(context: Context, matches: List<Match>) {
        prefs(context).edit().putString(KEY_HISTORY, matchesToJson(matches)).apply()
    }

    fun loadFavorites(context: Context): List<Match> =
        parseMatches(prefs(context).getString(KEY_FAVORITES, null))

    fun saveFavorites(context: Context, matches: List<Match>) {
        prefs(context).edit().putString(KEY_FAVORITES, matchesToJson(matches)).apply()
    }

    fun isFavorite(context: Context, matchId: Long): Boolean =
        loadFavorites(context).any { it.id == matchId }

    fun addFavorite(context: Context, match: Match) {
        val list = (loadFavorites(context).filterNot { it.id == match.id } + match)
            .sortedBy { it.startAt }
        saveFavorites(context, list)
    }

    fun removeFavorite(context: Context, matchId: Long) {
        saveFavorites(context, loadFavorites(context).filterNot { it.id == matchId })
    }

    private fun parseMatches(json: String?): List<Match> {
        if (json == null) return emptyList()
        return try {
            val arr = JSONArray(json)
            val result = mutableListOf<Match>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val a = o.optJSONObject("teamA")?.let { teamFromJson(it) } ?: continue
                val b = o.optJSONObject("teamB")?.let { teamFromJson(it) } ?: continue
                val id = o.optLong("id", 0L)
                val start = o.optLong("startAt", 0L)
                if (id == 0L || start == 0L) continue
                result.add(
                    Match(
                        id = id,
                        startAt = start,
                        teamA = a,
                        teamB = b,
                        state = o.optString("state"),
                        scoreA = if (o.isNull("scoreA")) null else o.optInt("scoreA"),
                        scoreB = if (o.isNull("scoreB")) null else o.optInt("scoreB"),
                        period = if (o.isNull("period")) null else o.optInt("period"),
                        clockSeconds = if (o.isNull("clockSeconds")) null else o.optInt("clockSeconds"),
                        location = o.optString("location"),
                        stageName = o.optString("stageName"),
                        hasVideo = o.optBoolean("hasVideo", false),
                        m3u8Url = o.optString("m3u8Url"),
                        iframeUrl = o.optString("iframeUrl"),
                        oddsA = if (o.isNull("oddsA")) null else o.optDouble("oddsA"),
                        oddsDraw = if (o.isNull("oddsDraw")) null else o.optDouble("oddsDraw"),
                        oddsB = if (o.isNull("oddsB")) null else o.optDouble("oddsB"),
                        oddsUrl = o.optString("oddsUrl"),
                        isFree = o.optBoolean("isFree", false),
                        yandexId = o.optString("yandexId"),
                        yandexRights = o.optBoolean("yandexRights", false),
                        khlId = o.optLong("khlId", 0L),
                        outerStageId = o.optInt("outerStageId", 0)
                    )
                )
            }
            result.sortedBy { it.startAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveMatches(context: Context, matches: List<Match>) {
        prefs(context).edit().putString(KEY_MATCHES, matchesToJson(matches)).apply()
    }

    private fun matchesToJson(matches: List<Match>): String {
        val arr = JSONArray()
        matches.forEach { m ->
            val o = JSONObject()
                .put("id", m.id)
                .put("startAt", m.startAt)
                .put("state", m.state)
                .put("scoreA", m.scoreA ?: JSONObject.NULL)
                .put("scoreB", m.scoreB ?: JSONObject.NULL)
                .put("period", m.period ?: JSONObject.NULL)
                .put("clockSeconds", m.clockSeconds ?: JSONObject.NULL)
                .put("location", m.location)
                .put("stageName", m.stageName)
                .put("hasVideo", m.hasVideo)
                .put("m3u8Url", m.m3u8Url)
                .put("iframeUrl", m.iframeUrl)
                .put("oddsA", m.oddsA ?: JSONObject.NULL)
                .put("oddsDraw", m.oddsDraw ?: JSONObject.NULL)
                .put("oddsB", m.oddsB ?: JSONObject.NULL)
                .put("oddsUrl", m.oddsUrl)
                .put("isFree", m.isFree)
                .put("yandexId", m.yandexId)
                .put("yandexRights", m.yandexRights)
                .put("khlId", m.khlId)
                .put("outerStageId", m.outerStageId)
                .put("teamA", teamToJson(m.teamA))
                .put("teamB", teamToJson(m.teamB))
            arr.put(o)
        }
        return arr.toString()
    }

    fun loadStage(context: Context): StageInfo? {
        val json = prefs(context).getString(KEY_STAGE, null) ?: return null
        return try {
            val o = JSONObject(json)
            val id = o.optInt("id")
            val title = o.optString("title")
            if (id == 0 || title.isBlank()) null
            else StageInfo(id, title, o.optString("season"))
        } catch (_: Exception) {
            null
        }
    }

    fun saveStage(context: Context, stage: StageInfo) {
        val o = JSONObject()
            .put("id", stage.id)
            .put("title", stage.title)
            .put("season", stage.season)
        prefs(context).edit().putString(KEY_STAGE, o.toString()).apply()
    }

    fun loadStandings(context: Context): List<StandingRow> {
        val json = prefs(context).getString(KEY_STANDINGS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(json)
            val result = mutableListOf<StandingRow>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                result.add(
                    StandingRow(
                        rank = o.optInt("rank", i + 1),
                        id = o.optInt("id"),
                        name = o.optString("name"),
                        location = o.optString("location"),
                        image = o.optString("image"),
                        gp = o.optInt("gp"),
                        w = o.optInt("w"),
                        otw = o.optInt("otw"),
                        sow = o.optInt("sow"),
                        sol = o.optInt("sol"),
                        otl = o.optInt("otl"),
                        l = o.optInt("l"),
                        pts = o.optInt("pts"),
                        gf = o.optInt("gf"),
                        ga = o.optInt("ga"),
                        conference = o.optString("conference")
                    )
                )
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveStandings(context: Context, rows: List<StandingRow>) {
        val arr = JSONArray()
        rows.forEach { r ->
            arr.put(
                JSONObject()
                    .put("rank", r.rank)
                    .put("id", r.id)
                    .put("name", r.name)
                    .put("location", r.location)
                    .put("image", r.image)
                    .put("gp", r.gp)
                    .put("w", r.w)
                    .put("otw", r.otw)
                    .put("sow", r.sow)
                    .put("sol", r.sol)
                    .put("otl", r.otl)
                    .put("l", r.l)
                    .put("pts", r.pts)
                    .put("gf", r.gf)
                    .put("ga", r.ga)
                    .put("conference", r.conference)
            )
        }
        prefs(context).edit().putString(KEY_STANDINGS, arr.toString()).apply()
    }

    fun themeMode(context: Context): String =
        prefs(context).getString(KEY_THEME, THEME_LIGHT)
            ?.takeIf { it == THEME_LIGHT || it == THEME_DARK || it == THEME_SYSTEM }
            ?: THEME_LIGHT

    fun setThemeMode(context: Context, mode: String) {
        prefs(context).edit().putString(KEY_THEME, mode).apply()
    }

    fun widgetIndex(context: Context): Int =
        prefs(context).getInt(KEY_WIDGET_INDEX, 0)

    fun setWidgetIndex(context: Context, index: Int) {
        prefs(context).edit().putInt(KEY_WIDGET_INDEX, index).apply()
    }

    /** 0 means "nearest match" (live or next upcoming). */
    fun widgetMatchId(context: Context): Long =
        prefs(context).getLong(KEY_WIDGET_MATCH_ID, 0L)

    fun setWidgetMatchId(context: Context, matchId: Long) {
        prefs(context).edit().putLong(KEY_WIDGET_MATCH_ID, matchId).apply()
    }

    fun remindersEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, true)

    fun setRemindersEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** Minutes after midnight for the day-of-match reminder (default 09:00 = 540). */
    fun reminderDayMinutes(context: Context): Int =
        prefs(context).getInt(KEY_REMIND_DAY_MIN, 9 * 60)

    fun setReminderDayMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt(KEY_REMIND_DAY_MIN, minutes).apply()
    }

    /** Minutes before the start for the second reminder (default 60). */
    fun reminderBeforeMinutes(context: Context): Int =
        prefs(context).getInt(KEY_REMIND_BEFORE_MIN, 60)

    fun setReminderBeforeMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt(KEY_REMIND_BEFORE_MIN, minutes).apply()
    }

    fun goalNotificationsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_GOAL_NOTIF, true)

    fun setGoalNotificationsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_GOAL_NOTIF, enabled).apply()
    }

    fun loadScheduledCodes(context: Context): List<Int> {
        val raw = prefs(context).getString(KEY_CODES, "") ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return raw.split(",").mapNotNull { it.trim().toIntOrNull() }
    }

    fun saveScheduledCodes(context: Context, codes: List<Int>) {
        prefs(context).edit().putString(KEY_CODES, codes.joinToString(",")).apply()
    }

    private fun teamToJson(t: Team): JSONObject = JSONObject()
        .put("id", t.id)
        .put("name", t.name)
        .put("location", t.location)
        .put("image", t.image)

    private fun teamFromJson(o: JSONObject): Team = Team(
        id = o.optInt("id"),
        name = o.optString("name"),
        location = o.optString("location"),
        image = o.optString("image")
    )
}
