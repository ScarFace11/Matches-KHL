package com.example.hokkeynapominanie

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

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
    val iframeUrl: String = ""
)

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

data class NewsItem(
    val id: Long,
    val date: Long,
    val title: String,
    val image: String,
    val bodyHtml: String,
    val outerUrl: String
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
    val weight: Int = 0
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
    private val playersCache = mutableMapOf<Int, List<PlayerStat>>()

    /** Folder for saved API responses; shown when the network is unavailable. */
    @Volatile
    var cacheDir: File? = null

    fun fetchTeams(): List<Team> {
        val arr = JSONArray(get(BASE + "teams_v2.json"))
        val result = mutableListOf<Team>()
        for (i in 0 until arr.length()) {
            val t = arr.getJSONObject(i).optJSONObject("team") ?: continue
            val team = parseTeam(t)
            if (team.id != 0 && team.name.isNotBlank()) result.add(team)
        }
        return result.sortedBy { it.name.lowercase() }
    }

    fun fetchMatches(teamId: Int): List<Match> {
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
        // Live matches: fetch game clock from detailed event data.
        val withLive = result.map { m ->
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
        return withLive.sortedBy { it.startAt }
    }

    fun fetchHistory(teamId: Int): List<Match> {
        val nowSec = System.currentTimeMillis() / 1000
        val url = BASE + "events_v2?q%5Bteam_a_or_team_b_in%5D%5B%5D=" + teamId +
            "&q%5Bstart_at_lt_time_from_unixtime%5D=" + nowSec +
            "&order_direction=desc"
        val arr = JSONArray(get(url))
        val result = mutableListOf<Match>()
        for (i in 0 until arr.length()) {
            val e = arr.getJSONObject(i).optJSONObject("event") ?: continue
            val match = parseEvent(e) ?: continue
            if (match.state == "finished") result.add(match)
        }
        return result.sortedByDescending { it.startAt }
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
                val statArr = p.optJSONArray("stats")
                if (statArr != null) {
                    for (j in 0 until statArr.length()) {
                        val s = statArr.optJSONObject(j) ?: continue
                        val key = s.optString("id")
                        val value = s.optDouble("val", 0.0)
                        if (key.isNotBlank()) stats[key] = value
                    }
                }
                fun n(key: String): Int = stats[key]?.let { Math.round(it).toInt() } ?: 0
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
                    weight = p.optInt("weight", 0)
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
        val tables = JSONArray(get(BASE + "tables_v2.json"))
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

    fun fetchNews(teamId: Int): List<NewsItem> {
        val root = JSONObject(get(BASE + "team_v2.json?id=" + teamId))
        val team = root.optJSONObject("team") ?: return emptyList()
        val feed = team.optJSONArray("feed_items") ?: return emptyList()
        val result = mutableListOf<NewsItem>()
        for (i in 0 until feed.length()) {
            val o = feed.optJSONObject(i) ?: continue
            val title = str(o, "title")
            if (title.isBlank()) continue
            result.add(
                NewsItem(
                    id = o.optLong("id", 0L),
                    date = o.optLong("date", 0L),
                    title = title,
                    image = str(o, "image"),
                    bodyHtml = str(o, "body"),
                    outerUrl = str(o, "outer_url")
                )
            )
        }
        return result.sortedByDescending { it.date }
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

    private data class LiveDetails(
        val scoreA: Int?,
        val scoreB: Int?,
        val period: Int?,
        val clockSeconds: Int?,
        val hasVideo: Boolean,
        val m3u8Url: String,
        val iframeUrl: String
    )

    private fun fetchLiveDetails(eventId: Long): LiveDetails? {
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
            iframeUrl = str(e, "iframe_url")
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

    private fun get(url: String): String {
        var lastError: Exception? = null
        repeat(3) { attempt ->
            try {
                val text = getOnce(url)
                saveToCache(url, text)
                return text
            } catch (e: Exception) {
                lastError = e
                // VPN tunnels can drop a handshake/connection; retry the request.
                if (attempt < 2) runCatching { Thread.sleep(500L * (attempt + 1)) }
            }
        }
        // No internet: return the last saved answer if there is one.
        readFromCache(url)?.let { return it }
        throw lastError ?: IllegalStateException("Request failed")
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
            connectTimeout = 15000
            readTimeout = 15000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
