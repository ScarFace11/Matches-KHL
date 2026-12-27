package com.example.hokkeynapominanie

import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** Flexible client-side search over loaded match history (teams, dates, months, years). */
object HistorySearch {
    private val RU_MONTHS = listOf(
        listOf("январь", "января", "янв"),
        listOf("февраль", "февраля", "фев", "февр"),
        listOf("март", "марта", "мар"),
        listOf("апрель", "апреля", "апр"),
        listOf("май", "мая", "ма"),
        listOf("июнь", "июня", "июн"),
        listOf("июль", "июля", "июл"),
        listOf("август", "августа", "авг"),
        listOf("сентябрь", "сентября", "сен", "сент"),
        listOf("октябрь", "октября", "окт"),
        listOf("ноябрь", "ноября", "ноя", "нояб"),
        listOf("декабрь", "декабря", "дек")
    )
    private val EN_MONTHS = listOf(
        "january", "february", "march", "april", "may", "june",
        "july", "august", "september", "october", "november", "december"
    )

    fun matches(match: Match, query: String, currentTeamId: Int): Boolean {
        val tokens = query.lowercase(Locale.ROOT).replace('ё', 'е')
            .split(Regex("[\\s,;]+"))
            .map { it.trim('(', ')', '.', '!', '?', '«', '»') }
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return true
        val words = words(match, currentTeamId)
        return tokens.all { token -> matchesToken(words, token) }
    }

    private fun matchesToken(words: List<String>, token: String): Boolean {
        val numeric = token.all { it.isDigit() }
        return words.any { w ->
            if (numeric) w == token || (token.length >= 3 && w.startsWith(token)) else w.contains(token)
        }
    }

    private fun words(match: Match, currentTeamId: Int): List<String> {
        val zone = ZoneId.systemDefault()
        val date = Instant.ofEpochMilli(match.startAt).atZone(zone).toLocalDate()
        val day = date.dayOfMonth
        val month = date.monthValue
        val year = date.year
        val dd = String.format(Locale.US, "%02d", day)
        val mm = String.format(Locale.US, "%02d", month)
        val ru = RU_MONTHS[month - 1]
        val en = EN_MONTHS[month - 1]
        val isHome = match.teamA.id == currentTeamId
        val raw = mutableListOf(
            match.teamA.name, match.teamB.name,
            "$dd.$mm.$year", "$day.$month.$year",
            "$year-$mm-$dd", "$year-$month-$day",
            "$dd/$mm/$year", "$year/$mm/$dd",
            "$dd.$mm", "$day.$month",
            "$day", dd, "$month", mm, "$year",
            "$day ${ru[1]} $year", "$day ${ru[0]} $year",
            "${ru[0]} $year", "${ru[1]} $year",
            "$day ${en.take(3)} $year", "${en.take(3)} $year",
            ru[0], ru[1], en, en.take(3),
            if (isHome) "дома" else "в гостях",
            if (isHome) "домашний" else "гостевой"
        )
        raw.addAll(ru)
        return raw.flatMap { it.lowercase(Locale.ROOT).replace('ё', 'е').split(Regex("\\s+")) }
            .filter { it.isNotEmpty() }
    }
}
