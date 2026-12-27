package com.example.hokkeynapominanie

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

data class Team(
    val id: Int,
    val name: String,
    val location: String,
    val image: String
)

data class Match(
    val id: Long,
    val startAt: Long,
    val teamA: Team,
    val teamB: Team,
    val state: String,
    val scoreA: Int? = null,
    val scoreB: Int? = null,
    val period: Int? = null,
    /** Elapsed game clock in seconds (from live text events), if known. */
    val clockSeconds: Int? = null,
    /** Host city reported by the KHL API. */
    val location: String = "",
    val stageName: String = "",
    val hasVideo: Boolean = false,
    val m3u8Url: String = "",
    val iframeUrl: String = "",
    val oddsA: Double? = null,
    val oddsDraw: Double? = null,
    val oddsB: Double? = null,
    val oddsUrl: String = "",
    val isFree: Boolean = false,
    val yandexId: String = "",
    val yandexRights: Boolean = false,
    val khlId: Long = 0L,
    val outerStageId: Int = 0
) {
    /** Win probabilities in percent (team A, draw, team B) derived from bookmaker odds. */
    fun oddsProbabilities(): Triple<Int, Int, Int>? {
        val a = oddsA ?: return null
        val b = oddsB ?: return null
        if (a <= 1.0 || b <= 1.0) return null
        val invA = 1.0 / a
        val invD = if (oddsDraw != null && oddsDraw > 1.0) 1.0 / oddsDraw else 0.0
        val invB = 1.0 / b
        val sum = invA + invD + invB
        if (sum <= 0) return null
        val pA = Math.round(invA * 100 / sum).toInt()
        val pD = Math.round(invD * 100 / sum).toInt()
        return Triple(pA, pD, (100 - pA - pD).coerceAtLeast(0))
    }
}

data class MatchOdds(
    val teamAWin: Double,
    val draw: Double,
    val teamBWin: Double,
    val url: String = ""
)

data class PlayoffGame(val score: String, val ots: String, val eventId: Long = 0L)

data class PlayoffPair(
    val teamA: Team,
    val teamB: Team,
    val scoreA: Int,
    val scoreB: Int,
    val winner: Int,
    val games: List<PlayoffGame>
)

data class PlayoffRound(val level: Int, val title: String, val pairs: List<PlayoffPair>)

data class PlayoffBracket(val season: String, val rounds: List<PlayoffRound>)

data class StageInfo(val id: Int, val title: String, val season: String) {
    val label: String get() = if (season.isBlank()) title else "$title $season"
}

data class StandingRow(
    val rank: Int,
    val id: Int,
    val name: String,
    val location: String,
    val image: String,
    val gp: Int,
    val w: Int,
    val otw: Int,
    val sow: Int,
    val sol: Int,
    val otl: Int,
    val l: Int,
    val pts: Int,
    val gf: Int,
    val ga: Int,
    val conference: String
)

data class Goal(
    val time: Int,
    val period: Int,
    val score: String,
    val status: String,
    val teamId: Int,
    val author: String,
    val authorNumber: Int,
    val assistants: List<String>
)

data class StatRow(val label: String, val a: String, val b: String)

data class VideoLink(val title: String, val m3u8: String, val iframe: String)

data class HistoryCursor(val stageId: Int, val beforeSec: Long?)

data class HistoryPage(val matches: List<Match>, val hasMore: Boolean, val next: HistoryCursor?)

data class TeamInfo(
    val id: Int,
    val name: String,
    val location: String,
    val image: String,
    val arenaName: String,
    val arenaCity: String,
    val coachName: String,
    val founded: Int,
    val stats: List<StatRow>
)

data class PlayerStat(
    val id: Long,
    val name: String,
    val number: Int,
    val roleKey: String,
    val games: Int,
    val goals: Int,
    val assists: Int,
    val points: Int,
    val plusMinus: Int,
    val wins: Int,
    val losses: Int,
    val goalsAgainst: Int,
    val saves: Int,
    val shutouts: Int,
    val image: String = "",
    val country: String = "",
    val role: String = "",
    val age: Int = 0,
    val height: Int = 0,
    val weight: Int = 0,
    val birthday: Long = 0,
    val details: List<Pair<String, String>> = emptyList()
) {
    val isGoalie: Boolean get() = roleKey == "goaltender"
    val savePercent: Int?
        get() {
            val shots = saves + goalsAgainst
            return if (shots > 0) Math.round(saves * 100.0 / shots).toInt() else null
        }
}

data class MatchDetail(
    val match: Match,
    val arenaName: String,
    val arenaCity: String,
    val periodScores: List<Pair<String, String>>,
    val goals: List<Goal>,
    val stats: List<StatRow>,
    val highlight: VideoLink?,
    val condensed: VideoLink?,
    val fullVideo: VideoLink?,
    val outerUrl: String
)

/** Open KHL mobile API (webcaster) — no API key needed. */
object KhlApi {
    private const val BASE = "https://khl.api.webcaster.pro/api/khl_mobile/"
    private const val USER_AGENT = "HokkeyNapominanie/1.0 (Android)"
    private const val PLAYERS_PAGE_SIZE = 16
    private const val EVENTS_PAGE_SIZE = 16
    private val playersCache = java.util.concurrent.ConcurrentHashMap<Int, List<PlayerStat>>()
    @Volatile
    private var teamsCache: List<Team>? = null
    @Volatile
    private var tablesCache: JSONArray? = null
    @Volatile
    private var tablesFetchedAt = 0L
    @Volatile
    private var historyStages: List<Int>? = null
    @Volatile
    private var historyStagesFetchedAt = 0L

    /** Folder for saved API responses; shown when the network is unavailable. */
    @Volatile
    var cacheDir: File? = null

    fun fetchTeams(): List<Team> {
        teamsCache?.let { return it }
        val arr = JSONArray(get(BASE + "teams_v2.json"))
        val result = mutableListOf<Team>()
        for (i in 0 until arr.length()) {
            val t = arr.getJSONObject(i).optJSONObject("team") ?: continue
            val team = parseTeam(t)
            if (team.id != 0 && team.name.isNotBlank()) result.add(team)
        }
        val sorted = result.sortedBy { it.name.lowercase() }
        if (sorted.isNotEmpty()) teamsCache = sorted
        return sorted
    }

    /** Bookmaker odds for a match (shown as win probabilities on upcoming match cards). */
    fun fetchMatchOdds(eventId: Long): MatchOdds? {
        val root = JSONObject(get(BASE + "event_v2.json?id=" + eventId))
        val b = root.optJSONObject("event")?.optJSONObject("bets") ?: return null
        val a = b.optDouble("team_a_win", 0.0)
        val d = b.optDouble("draw", 0.0)
        val bb = b.optDouble("team_b_win", 0.0)
        if (a <= 1.0 || bb <= 1.0) return null
        return MatchOdds(a, if (d > 1.0) d else 0.0, bb, str(b, "url"))
    }

    /** tables_v2.json is ~1.3 MB; reuse one download for standings and bracket. */
    private fun fetchTables(): JSONArray {
        val cached = tablesCache
        if (cached != null && System.currentTimeMillis() - tablesFetchedAt < 30_000L) return cached
        val arr = JSONArray(get(BASE + "tables_v2.json"))
        tablesCache = arr
        tablesFetchedAt = System.currentTimeMillis()
        return arr
    }

    /** Playoff bracket from the latest season that has one (tables_v2 -> stages -> playoff). */
    fun fetchPlayoffBracket(): PlayoffBracket? {
        val tables = fetchTables()
        for (si in 0 until tables.length()) {
            val season = tables.optJSONObject(si) ?: continue
            val stages = season.optJSONArray("stages") ?: continue
            val rounds = mutableListOf<PlayoffRound>()
            for (i in 0 until stages.length()) {
                val st = stages.optJSONObject(i) ?: continue
                val arr = st.optJSONArray("playoff") ?: continue
                for (j in 0 until arr.length()) {
                    val r = arr.optJSONObject(j) ?: continue
                    val pairsArr = r.optJSONArray("pairs") ?: continue
                    val pairs = mutableListOf<PlayoffPair>()
                    for (k in 0 until pairsArr.length()) {
                        val p = pairsArr.optJSONObject(k) ?: continue
                        val ta = p.optJSONObject("team_a") ?: continue
                        val tb = p.optJSONObject("team_b") ?: continue
                        val sc = p.optJSONArray("score")
                        val games = mutableListOf<PlayoffGame>()
                        p.optJSONArray("games")?.let { g ->
                            for (n in 0 until g.length()) {
                                val go = g.optJSONObject(n) ?: continue
                                games.add(
                                    PlayoffGame(
                                        score = str(go, "score"),
                                        ots = str(go, "ots"),
                                        eventId = go.optLong("event_id", 0L)
                                    )
                                )
                            }
                        }
                        pairs.add(
                            PlayoffPair(
                                teamA = parseTeam(ta),
                                teamB = parseTeam(tb),
                                scoreA = sc?.optInt(0, 0) ?: 0,
                                scoreB = sc?.optInt(1, 0) ?: 0,
                                winner = p.optInt("winner", -1),
                                games = games
                            )
                        )
                    }
                    if (pairs.isNotEmpty()) {
                        rounds.add(
                            PlayoffRound(
                                level = r.optInt("level", 0),
                                title = str(r, "title"),
                                pairs = pairs
                            )
                        )
                    }
                }
            }
            if (rounds.isNotEmpty()) {
                return PlayoffBracket(
                    season = str(season, "season"),
                    rounds = rounds.sortedByDescending { it.level }
                )
            }
        }
        return null
    }

    fun fetchMatches(teamId: Int, withLive: Boolean = true): List<Match> {
        val nowSec = System.currentTimeMillis() / 1000
        val url = BASE + "events_v2?q%5Bteam_a_or_team_b_in%5D%5B%5D=" + teamId +
            "&q%5Bstart_at_gt_time_from_unixtime%5D=" + nowSec +
            "&order_direction=asc"
        val arr = JSONArray(get(url))
        val result = mutableListOf<Match>()
        for (i in 0 until arr.length()) {
            val e = arr.getJSONObject(i).optJSONObject("event") ?: continue
            val match = parseEvent(e) ?: continue
            result.add(match)
        }
        if (!withLive) return result.sortedBy { it.startAt }
        // Live matches: fetch game clock from detailed event data.
        val detailed = result.map { m ->
            if (m.state == "in_progress") {
                val details = runCatching { fetchLiveDetails(m.id) }.getOrNull()
                if (details != null) {
                    m.copy(
                        scoreA = details.scoreA ?: m.scoreA,
                        scoreB = details.scoreB ?: m.scoreB,
                        period = details.period ?: m.period,
                        clockSeconds = details.clockSeconds,
                        hasVideo = m.hasVideo || details.hasVideo,
                        m3u8Url = m.m3u8Url.ifBlank { details.m3u8Url },
                        iframeUrl = m.iframeUrl.ifBlank { details.iframeUrl }
                    )
                } else m
            } else m
        }
        return detailed.sortedBy { it.startAt }
    }

    fun fetchHistory(teamId: Int): List<Match> =
        fetchHistoryPage(teamId, null, emptySet()).matches

    /**
     * One page (up to 16 events) of past matches, newest first. Continues from [cursor]
     * and moves to older seasons once the current stage runs out. [knownIds] skips
     * matches already loaded (the API repeats the boundary match between pages).
     */
    fun fetchHistoryPage(
        teamId: Int,
        cursor: HistoryCursor?,
        knownIds: Set<Long> = emptySet()
    ): HistoryPage {
        val nowSec = System.currentTimeMillis() / 1000
        var stageId = cursor?.stageId
        var beforeSec = cursor?.beforeSec
        val added = mutableListOf<Match>()
        var attempts = 0
        while (attempts < 60) {
            attempts++
            val url = BASE + "events_v2?q%5Bteam_a_or_team_b_in%5D%5B%5D=" + teamId +
                (if (stageId != null) "&stage_id=" + stageId else "") +
                "&q%5Bstart_at_lt_time_from_unixtime%5D=" + (beforeSec ?: nowSec) +
                "&order_direction=desc"
            val arr = JSONArray(get(url))
            val seen = knownIds.toMutableSet()
            added.forEach { seen.add(it.id) }
            var oldest: Long? = null
            var detectedStage = stageId
            for (i in 0 until arr.length()) {
                val e = arr.getJSONObject(i).optJSONObject("event") ?: continue
                if (detectedStage == null) {
                    val sid = e.optInt("stage_id", 0)
                    if (sid != 0) detectedStage = sid
                }
                val start = e.optLong("start_at", 0L)
                if (start > 0 && (oldest == null || start < oldest)) oldest = start
                val match = parseEvent(e) ?: continue
                if (match.state == "finished" && seen.add(match.id)) added.add(match)
            }
            val full = arr.length() >= EVENTS_PAGE_SIZE
            val sid = detectedStage
            if (added.isNotEmpty()) {
                val next = if (full && oldest != null && sid != null) {
                    HistoryCursor(sid, oldest / 1000 - 1)
                } else if (!full) {
                    nextStageCursor(sid)
                } else {
                    null
                }
                return HistoryPage(added.sortedByDescending { it.startAt }, next != null, next)
            }
            if (full && oldest != null && sid != null) {
                stageId = sid
                beforeSec = oldest / 1000 - 1
                continue
            }
            val next = nextStageCursor(sid) ?: return HistoryPage(emptyList(), false, null)
            stageId = next.stageId
            beforeSec = next.beforeSec
        }
        return HistoryPage(added.sortedByDescending { it.startAt }, false, null)
    }

    private fun fetchHistoryStages(): List<Int> {
        val cached = historyStages
        if (cached != null && System.currentTimeMillis() - historyStagesFetchedAt < 600_000L) return cached
        val root = JSONObject(get(BASE + "data.json"))
        val arr = root.optJSONArray("stages_v2") ?: JSONArray()
        val ids = mutableListOf<Int>()
        for (i in 0 until arr.length()) {
            val id = arr.optJSONObject(i)?.optInt("id", 0) ?: 0
            if (id != 0 && id !in ids) ids.add(id)
        }
        if (ids.isNotEmpty()) {
            historyStages = ids
            historyStagesFetchedAt = System.currentTimeMillis()
        }
        return ids
    }

    private fun nextStageCursor(stageId: Int?): HistoryCursor? {
        if (stageId == null) return null
        val stages = runCatching { fetchHistoryStages() }.getOrElse { return null }
        val index = stages.indexOf(stageId)
        if (index < 0) return null
        val nextId = stages.getOrNull(index + 1) ?: return null
        return HistoryCursor(nextId, null)
    }

    /** Old KHL photo links redirect to img.khl.ru and return 403; use the direct address. */
    private fun playerImageUrl(raw: String): String {
        val m = Regex("khl\\.ru/img/teamplayers_db/(\\d+)/(\\d+)\\.(?:jpg|jpeg|png)").find(raw)
            ?: return raw
        return "https://img.khl.ru/teamplayers/${m.groupValues[1]}/${m.groupValues[2]}/320.jpg"
    }

    fun fetchTeamInfo(teamId: Int): TeamInfo {
        val root = JSONObject(get(BASE + "team_v2.json?id=" + teamId))
        val t = root.optJSONObject("team") ?: throw IllegalStateException("Team not found")
        val arena = t.optJSONObject("arena")
        val coach = t.optJSONObject("head_coach")
        val stats = mutableListOf<StatRow>()
        val labels = listOf(
            "gp" to "Игры",
            "w" to "Победы",
            "l" to "Поражения",
            "pts" to "Очки",
            "gf" to "Забитые шайбы",
            "ga" to "Пропущенные шайбы",
            "pim" to "Штрафное время, мин"
        )
        val arr = t.optJSONArray("stats") ?: JSONArray()
        val values = mutableMapOf<String, Int>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            val value = o.optString("val").trim().toIntOrNull()
                ?: runCatching { Math.round(o.optDouble("val", 0.0)).toInt() }.getOrDefault(0)
            if (id.isNotBlank()) values[id] = value
        }
        labels.forEach { (key, title) ->
            values[key]?.let { stats.add(StatRow(title, it.toString(), "")) }
        }
        return TeamInfo(
            id = t.optInt("id", teamId),
            name = str(t, "name"),
            location = str(t, "location"),
            image = str(t, "image"),
            arenaName = str(arena, "name"),
            arenaCity = str(arena, "city"),
            coachName = str(coach, "name"),
            founded = runCatching { t.optString("foundation_year").trim().toIntOrNull() }.getOrNull() ?: 0,
            stats = stats
        )
    }

    /** Already loaded roster if this process fetched it before; avoids a worker round-trip. */
    fun cachedTeamPlayers(teamId: Int): List<PlayerStat>? = playersCache[teamId]

    /** Roster with season stats (goals, assists, points for players; saves, goals against for goalies). */
    fun fetchTeamPlayers(teamId: Int, useCache: Boolean = false): List<PlayerStat> {
        if (useCache) playersCache[teamId]?.let { return it }
        val result = mutableMapOf<Long, PlayerStat>()
        var page = 1
        while (page <= 6) {
            val url = BASE + "players_v2.json?q%5Bteam_id_eq%5D=" + teamId + "&page=" + page
            val arr = try {
                JSONArray(get(url))
            } catch (_: Exception) {
                break
            }
            if (arr.length() == 0) break
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i)?.optJSONObject("player") ?: continue
                val id = p.optLong("id", 0L)
                val name = p.optString("name").trim()
                if (id == 0L || name.isBlank()) continue
                val stats = mutableMapOf<String, Double>()
                val statTitles = mutableMapOf<String, String>()
                val statArr = p.optJSONArray("stats")
                if (statArr != null) {
                    for (j in 0 until statArr.length()) {
                        val s = statArr.optJSONObject(j) ?: continue
                        val key = s.optString("id")
                        val value = s.optDouble("val", 0.0)
                        if (key.isNotBlank()) {
                            stats[key] = value
                            s.optString("title").trim().takeIf { it.isNotBlank() }?.let { statTitles[key] = it }
                        }
                    }
                }
                fun n(key: String): Int = stats[key]?.let { Math.round(it).toInt() } ?: 0
                fun fmt(key: String, v: Double): String = when (key) {
                    "toi_avg", "time_on_ice" -> {
                        val total = Math.round(v * 60.0)
                        String.format(java.util.Locale.US, "%d:%02d", total / 60, total % 60)
                    }
                    "distance_travelled" -> String.format(java.util.Locale.US, "%.1f км", v)
                    "top_speed" -> String.format(java.util.Locale.US, "%.1f км/ч", v)
                    else -> if (v == Math.rint(v)) Math.round(v).toString()
                    else String.format(java.util.Locale.US, "%.1f", v)
                }
                val mainKeys = setOf("gp", "g", "a", "pts", "pm", "w", "l", "ga", "sv", "so")
                val details = statTitles.mapNotNull { (key, title) ->
                    val v = stats[key] ?: return@mapNotNull null
                    if (key in mainKeys) null else title to fmt(key, v)
                }
                result[id] = PlayerStat(
                    id = id,
                    name = name,
                    number = p.optInt("shirt_number", 0),
                    roleKey = p.optString("role_key"),
                    games = n("gp"),
                    goals = n("g"),
                    assists = n("a"),
                    points = n("pts"),
                    plusMinus = n("pm"),
                    wins = n("w"),
                    losses = n("l"),
                    goalsAgainst = n("ga"),
                    saves = n("sv"),
                    shutouts = n("so"),
                    image = playerImageUrl(str(p, "image")),
                    country = str(p, "country"),
                    role = str(p, "role"),
                    age = p.optInt("age", 0),
                    height = p.optInt("height", 0),
                    weight = p.optInt("weight", 0),
                    birthday = p.optLong("birthday", 0L),
                    details = details
                )
            }
            if (arr.length() < PLAYERS_PAGE_SIZE) break
            page++
        }
        val list = result.values.toList()
        if (list.isNotEmpty()) playersCache[teamId] = list
        return list
    }

    fun fetchCurrentStage(): StageInfo {
        val root = JSONObject(get(BASE + "data.json"))
        val currentId = root.optInt("current_stage_id", 0)
        val arr = root.optJSONArray("stages_v2") ?: JSONArray()
        var fallback: StageInfo? = null
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: continue
            val info = StageInfo(s.optInt("id"), str(s, "title"), str(s, "season"))
            if (info.id == currentId) return info
            if (fallback == null && info.title.isNotBlank()) fallback = info
        }
        return fallback ?: throw IllegalStateException("No current stage")
    }

    fun fetchStandings(stage: StageInfo): List<StandingRow> {
        val tables = fetchTables()
        var seasonObj: JSONObject? = null
        var firstSeason: JSONObject? = null
        for (i in 0 until tables.length()) {
            val s = tables.optJSONObject(i) ?: continue
            if (firstSeason == null) firstSeason = s
            if (str(s, "season") == stage.season) {
                seasonObj = s
                break
            }
        }
        val stages = (seasonObj ?: firstSeason)?.optJSONArray("stages") ?: JSONArray()
        var rows: JSONArray? = null
        var fallbackRows: JSONArray? = null
        for (i in 0 until stages.length()) {
            val st = stages.optJSONObject(i) ?: continue
            val regular = st.optJSONArray("regular") ?: continue
            if (fallbackRows == null) fallbackRows = regular
            if (st.optInt("id") == stage.id) {
                rows = regular
                break
            }
        }
        val arr = rows ?: fallbackRows ?: JSONArray()
        val result = mutableListOf<StandingRow>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optInt("id")
            val name = str(o, "name")
            if (id == 0 || name.isBlank()) continue
            result.add(
                StandingRow(
                    rank = i + 1,
                    id = id,
                    name = name,
                    location = str(o, "location"),
                    image = str(o, "image"),
                    gp = int(o, "gp"),
                    w = int(o, "w"),
                    otw = int(o, "otw"),
                    sow = int(o, "sow"),
                    sol = int(o, "sol"),
                    otl = int(o, "otl"),
                    l = int(o, "l"),
                    pts = int(o, "pts"),
                    gf = int(o, "gf"),
                    ga = int(o, "ga"),
                    conference = str(o, "conference")
                )
            )
        }
        return result
    }

    fun fetchMatchDetail(eventId: Long): MatchDetail {
        val root = JSONObject(get(BASE + "event_v2.json?id=" + eventId))
        val e = root.optJSONObject("event") ?: throw IllegalStateException("Event not found")
        val match = parseEvent(e) ?: throw IllegalStateException("Malformed event")
        val arena = e.optJSONObject("arena")

        val periodScores = mutableListOf<Pair<String, String>>()
        e.optJSONObject("scores")?.let { s ->
            listOf(
                "first_period" to "1-й период",
                "second_period" to "2-й период",
                "third_period" to "3-й период",
                "overtime" to "Овертайм",
                "bullitt" to "Буллиты"
            ).forEach { (key, label) ->
                val v = str(s, key)
                if (v.isNotEmpty()) periodScores.add(label to v)
            }
        }

        val goals = mutableListOf<Goal>()
        e.optJSONArray("goals")?.let { arr ->
            for (i in 0 until arr.length()) {
                val g = arr.optJSONObject(i) ?: continue
                val author = g.optJSONObject("author")
                val assistants = mutableListOf<String>()
                g.optJSONArray("assistants")?.let { a ->
                    for (j in 0 until a.length()) {
                        val name = str(a.optJSONObject(j), "name")
                        if (name.isNotBlank()) assistants.add(name)
                    }
                }
                goals.add(
                    Goal(
                        time = g.optInt("time", 0),
                        period = g.optInt("period", 0),
                        score = str(g, "score"),
                        status = str(g, "status_abbr").ifEmpty { str(g, "status") },
                        teamId = author?.optInt("team_id", 0) ?: 0,
                        author = str(author, "name"),
                        authorNumber = author?.optInt("shirt_number", 0) ?: 0,
                        assistants = assistants
                    )
                )
            }
        }

        val ta = e.optJSONObject("team_a")
        val tb = e.optJSONObject("team_b")
        val stats = mutableListOf<StatRow>()
        if (match.state != "not_yet_started" && ta != null && tb != null) {
            fun statRow(label: String, key: String) {
                val a = ta.optInt(key, -1)
                val b = tb.optInt(key, -1)
                if (a < 0 && b < 0) return
                stats.add(StatRow(label, a.coerceAtLeast(0).toString(), b.coerceAtLeast(0).toString()))
            }
            statRow("Броски", "shots_all")
            statRow("Броски в створ", "shots")
            statRow("Голы", "gf")
            statRow("Вбрасывания", "vbr")
            statRow("Силовые приёмы", "hits")
            statRow("Блокированные броски", "bls")
            statRow("Штрафное время, мин", "pim")
            val puckA = ta.optDouble("total_puck_control_time", -1.0)
            val puckB = tb.optDouble("total_puck_control_time", -1.0)
            if (puckA >= 0 && puckB >= 0) {
                stats.add(StatRow("Время в атаке", clockFromMinutes(puckA), clockFromMinutes(puckB)))
            }
        }

        val highlight = videoLink(e.optJSONObject("highlight"))
        val condensed = videoLink(e.optJSONObject("condensed_game"))
        val fullM3u8 = str(e, "m3u8_url")
        val fullIframe = str(e, "iframe_url")
        val fullVideo = if (fullM3u8.isNotEmpty() || fullIframe.isNotEmpty()) {
            VideoLink("", fullM3u8, fullIframe)
        } else null

        return MatchDetail(
            match = match,
            arenaName = str(arena, "name"),
            arenaCity = str(arena, "city"),
            periodScores = periodScores,
            goals = goals.sortedBy { it.time },
            stats = stats,
            highlight = highlight,
            condensed = condensed,
            fullVideo = fullVideo,
            outerUrl = str(e, "outer_url")
        )
    }

    data class LiveDetails(
        val scoreA: Int?,
        val scoreB: Int?,
        val period: Int?,
        val clockSeconds: Int?,
        val hasVideo: Boolean,
        val m3u8Url: String,
        val iframeUrl: String
    )

    fun fetchLiveDetails(eventId: Long): LiveDetails? {
        val root = JSONObject(get(BASE + "event_v2.json?id=" + eventId))
        val e = root.optJSONObject("event") ?: return null
        val (scoreA, scoreB) = parseScore(e.optString("score"))
        val period = e.optInt("period", -1).takeIf { it > 0 }
        var clock: Int? = null
        val textEvents = e.optJSONArray("text_events")
        if (textEvents != null) {
            for (i in 0 until textEvents.length()) {
                val sec = textEvents.optJSONObject(i)?.optInt("seconds", -1) ?: -1
                if (sec >= 0 && (clock == null || sec > clock!!)) clock = sec
            }
        }
        if (clock == null) {
            val goals = e.optJSONArray("goals")
            if (goals != null) {
                for (i in 0 until goals.length()) {
                    val sec = goals.optJSONObject(i)?.optInt("time", -1) ?: -1
                    if (sec >= 0 && (clock == null || sec > clock!!)) clock = sec
                }
            }
        }
        return LiveDetails(
            scoreA, scoreB, period, clock,
            hasVideo = e.optBoolean("has_video", false),
            m3u8Url = str(e, "m3u8_url"),
            iframeUrl = str(e, "iframe_url")
        )
    }

    private fun parseEvent(e: JSONObject): Match? {
        val a = e.optJSONObject("team_a") ?: return null
        val b = e.optJSONObject("team_b") ?: return null
        val id = e.optLong("id", 0L)
        val start = e.optLong("start_at", 0L)
        if (id == 0L || start == 0L) return null
        val (scoreA, scoreB) = parseScore(e.optString("score"))
        return Match(
            id = id,
            startAt = start,
            teamA = parseTeam(a),
            teamB = parseTeam(b),
            state = str(e, "game_state_key"),
            scoreA = scoreA,
            scoreB = scoreB,
            period = e.optInt("period", -1).takeIf { it > 0 },
            location = str(e, "location"),
            stageName = str(e, "stage_name"),
            hasVideo = e.optBoolean("has_video", false),
            m3u8Url = str(e, "m3u8_url"),
            iframeUrl = str(e, "iframe_url"),
            isFree = e.optBoolean("free", false),
            yandexId = str(e, "yandex_id"),
            yandexRights = e.optBoolean("yandex_rights", false),
            khlId = e.optLong("khl_id", 0L),
            outerStageId = e.optInt("outer_stage_id", 0)
        )
    }

    private fun parseScore(score: String?): Pair<Int?, Int?> {
        if (score.isNullOrBlank()) return null to null
        val parts = score.split(":")
        if (parts.size != 2) return null to null
        return parts[0].trim().toIntOrNull() to parts[1].trim().toIntOrNull()
    }

    private fun parseTeam(o: JSONObject): Team = Team(
        id = o.optInt("id"),
        name = str(o, "name"),
        location = str(o, "location"),
        image = str(o, "image")
    )

    private fun videoLink(o: JSONObject?): VideoLink? {
        if (o == null) return null
        val m3u8 = str(o, "m3u8_url")
        val iframe = str(o, "iframe_url")
        if (m3u8.isEmpty() && iframe.isEmpty()) return null
        return VideoLink(str(o, "name"), m3u8, iframe)
    }

    private fun str(o: JSONObject?, key: String): String {
        if (o == null || o.isNull(key)) return ""
        return o.optString(key).trim()
    }

    private fun int(o: JSONObject, key: String): Int {
        if (o.isNull(key)) return 0
        return o.optString(key).trim().toIntOrNull() ?: o.optInt(key, 0)
    }

    private fun clockFromMinutes(minutes: Double): String {
        val total = Math.round(minutes * 60.0)
        return String.format(java.util.Locale.US, "%d:%02d", total / 60, total % 60)
    }

    /** Lightweight reachability probe for the online/offline badge; never retries. */
    fun ping(timeoutMs: Int = 3500): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(BASE + "data.json").openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", USER_AGENT)
            }
            conn.responseCode in 200..599
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    private fun get(url: String): String {
        var lastError: Exception? = null
        repeat(2) { attempt ->
            val startedAt = System.currentTimeMillis()
            try {
                val text = getOnce(url)
                saveToCache(url, text)
                return text
            } catch (e: Exception) {
                lastError = e
                // Retry only fast failures (VPN handshake drops); a full timeout would just double the wait.
                if (attempt == 0 && System.currentTimeMillis() - startedAt < 3000L) {
                    runCatching { Thread.sleep(400L) }
                } else {
                    // No internet: return the last saved answer if there is one.
                    return readFromCache(url) ?: throw (lastError ?: IllegalStateException("Request failed"))
                }
            }
        }
        return readFromCache(url) ?: throw (lastError ?: IllegalStateException("Request failed"))
    }

    private fun cacheFile(url: String): File? {
        val dir = cacheDir ?: return null
        val key = MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(dir, key + ".json")
    }

    private fun saveToCache(url: String, text: String) {
        runCatching {
            val file = cacheFile(url) ?: return
            if (!file.parentFile.exists()) file.parentFile.mkdirs()
            file.writeText(text, Charsets.UTF_8)
        }
    }

    private fun readFromCache(url: String): String? = runCatching {
        val file = cacheFile(url) ?: return null
        if (file.exists()) file.readText(Charsets.UTF_8) else null
    }.getOrNull()

    private fun getOnce(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 7000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "gzip")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val raw = conn.inputStream
            val stream = if (conn.contentEncoding?.contains("gzip", ignoreCase = true) == true) {
                GZIPInputStream(raw)
            } else {
                raw
            }
            // Fully consumed streams keep the socket alive for the next request; don't disconnect on success.
            stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            runCatching { conn.disconnect() }
            throw e
        }
    }
}
