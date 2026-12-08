// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate

/**
 * One driver's shift (zmiana A/B/C) of a brigade, from MZA's RJ files via the shift feed
 * (docs/shifts-feed.md). Times are "HH:MM" on the service day, past 24:00 after midnight.
 * [from] is when the shift takes over. At the depot that's report time, 15 min before the
 * pull-out; at a terminus it can fall in the layover.
 */
data class Shift(val letter: String, val from: String, val to: String)

/**
 * A date's shifts: its [dated] file, and the [likely] one (the last same-day-type date of each
 * depot) for brigades the dated file doesn't have. The dated file fills up depot by depot during
 * the day, so a brigade of a depot not in it yet takes the likely shifts.
 */
class ShiftDay(private val dated: Map<String, List<Shift>>, private val likely: Map<String, List<Shift>>) {
    /** The brigade's shifts, in order. */
    fun of(line: String, brigade: String): List<Shift> = find(dated, line, brigade) ?: find(likely, line, brigade).orEmpty()

    /** Its shifts are the likely ones, the dated file not having them (yet). */
    fun isLikely(line: String, brigade: String): Boolean =
        find(dated, line, brigade) == null && find(likely, line, brigade) != null

    // Brigades numbered 100+ are unique per day, so they match on any line.
    private fun find(brigades: Map<String, List<Shift>>, line: String, brigade: String): List<Shift>? {
        brigades["$line/$brigade"]?.let { return it }
        if ((brigade.toIntOrNull() ?: 0) < 100) return null
        return brigades.entries.firstOrNull { it.key.substringAfter('/') == brigade }?.value
    }
}

/** A shift file's brigades: "line/brigade" to its shifts. */
internal fun parseShifts(json: String): Map<String, List<Shift>> {
    val b = JSONObject(json).getJSONObject("brigades")
    return b.keys().asSequence().associateWith { key ->
        b.getJSONArray(key).let { a ->
            List(a.length()) { a.getJSONObject(it).run { Shift(getString("s"), getString("from"), getString("to")) } }
        }
    }
}

// Tomorrow's shifts appear in the afternoon, so re-check far more often than the timetable
// (each check is a cheap 304 while nothing changed).
private const val SHIFTS_TTL_MS = 10L * 60 * 1000

/**
 * The shifts for [date]: its dated file and the likely one for its [dayType]. Null when neither
 * is available (other depots and operators aren't in the feed at all). With [online] false only
 * the cached copies are read, so the run picker and the map never wait on the network.
 */
suspend fun fetchShifts(context: Context, date: LocalDate, dayType: String, online: Boolean = true): ShiftDay? =
    withContext(Dispatchers.IO) {
        val dir = context.cacheDir.resolve("shifts").apply { mkdirs() }
        fun load(name: String): Map<String, List<Shift>>? {
            val file = dir.resolve(name)
            val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < SHIFTS_TTL_MS
            // A dated file not published yet is a 403 from S3: the likely one covers it.
            if (online && !fresh) runCatching { file.refreshFrom("$DATA_BASE_URL/shifts/$name") }
            return file.takeIf { it.exists() }?.let { runCatching { parseShifts(it.readText()) }.getOrNull() }
        }
        val dated = load("$date.json")
        val likely = load("likely-$dayType.json")
        if (dated == null && likely == null) null else ShiftDay(dated.orEmpty(), likely.orEmpty())
    }

/** A place in a brigade's day: stop [stop] of trip [trip]. (chain size, 0) is past its end. */
data class StopPos(val trip: Int, val stop: Int) : Comparable<StopPos> {
    override fun compareTo(other: StopPos) = compareValuesBy(this, other, { it.trip }, { it.stop })
}

/** A shift laid onto the brigade's day: it takes over at [start] and hands over at [end]. */
data class ShiftSpan(val letter: String, val start: StopPos, val end: StopPos) {
    /** Its legs (indices into the day): a leg cut at a mid-trip handover belongs to both shifts. */
    val legs: IntRange get() = start.trip..(if (end.stop == 0) end.trip - 1 else end.trip)

    /** Its legs as driven: the first starts and the last ends at the handover stop. */
    fun trips(chain: List<Trip>): List<Trip> = legs.map { i ->
        val stops = chain[i].stops
        val from = if (i == start.trip) start.stop else 0
        val to = if (i == end.trip) end.stop else stops.lastIndex
        chain[i].copy(stops = stops.subList(from, to + 1))
    }
}

/**
 * Cuts the brigade's day ([LineData.brigadeDay]) into [shifts]. Null unless every shift lines up
 * with the timetable: a likely file can be out of date, and a wrong split is worse than none.
 * On the dated files of 6–7 Dec 2026 every brigade lined up.
 */
internal fun splitShifts(chain: List<Trip>, shifts: List<Shift>): List<ShiftSpan>? {
    if (shifts.isEmpty()) return null
    val cuts = (shifts.map { it.from } + shifts.last().to).map { handover(chain, hhmmToMinutes(it)) ?: return null }
    // Nothing may run after the last shift ends, and every shift must get something to drive.
    if (cuts.last() != StopPos(chain.size, 0) || cuts.zipWithNext().any { (a, b) -> a >= b }) return null
    return shifts.mapIndexed { i, s -> ShiftSpan(s.letter, cuts[i], cuts[i + 1]) }
}

/**
 * Where a shift that takes over at [min] starts: the stop departing then (a terminus's last stop
 * means the next trip), else the gap between trips it falls in (report time at the depot, or a
 * layover at a terminus). Null when it falls between two stops of a trip: not this timetable.
 */
private fun handover(chain: List<Trip>, min: Int): StopPos? {
    for ((t, trip) in chain.withIndex()) {
        val times = trip.stops.map { st -> (st.dep ?: st.arr)?.let(::hhmmToMinutes) }
        val at = times.indexOf(min)
        if (at >= 0) return if (at < trip.stops.lastIndex) StopPos(t, at) else StopPos(t + 1, 0)
        val first = times.firstOrNull { it != null } ?: continue
        if (min < first) return StopPos(t, 0)
        if (min < times.last { it != null }!!) return null
    }
    return StopPos(chain.size, 0)
}
