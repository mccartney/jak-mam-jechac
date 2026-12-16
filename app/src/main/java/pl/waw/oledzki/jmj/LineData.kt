// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONObject
import org.maplibre.android.geometry.LatLng
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

// Per-line JSON published by preprocess/build.py, served gzip-encoded from S3.
internal const val DATA_BASE_URL = "https://jak-mam-jechac-data.s3.eu-central-1.amazonaws.com"

/** One line's schedule data — shapes and stops deduped, referenced by id from the trips. */
data class LineData(
    val feedVersion: String,
    val calendar: Map<String, List<String>>,             // service_id -> ISO dates it runs
    val shapes: Map<String, List<LatLng>>,               // shape_id -> path
    val stops: Map<String, Stop>,                        // stop_id -> location
    val services: Map<String, Map<String, List<Trip>>>,  // service_id -> brigade -> day chain
) {
    /** The service_id that runs on [date] (holiday/boundary-correct: it's the feed's own calendar). */
    fun resolveServiceId(date: LocalDate): String? {
        val iso = date.toString()
        return calendar.entries.firstOrNull { iso in it.value }?.key
    }

    /**
     * The brigade's duty on [date]: null when the feed has no timetable then, empty when the
     * brigade doesn't run. A night duty may end away from the depot and finish in the next
     * service day: 203 ends N21/N71 at Falenica at 04:31, then drives 521 from Falenica at 04:44
     * back to the depot. Those legs, up to the pull-in, are appended here (as 28:44 etc.), and
     * also stay at the start of the next day's duty for a driver who takes over only them.
     */
    fun brigadeDay(date: LocalDate, brigade: String): List<Trip>? {
        val today = services[resolveServiceId(date) ?: return null]?.get(brigade).orEmpty()
        val next = resolveServiceId(date.plusDays(1))?.let { services[it]?.get(brigade) }.orEmpty()
        val last = today.lastOrNull() ?: return today
        val first = next.firstOrNull() ?: return today
        val end = last.arrival?.let(::hhmmToMinutes) ?: return today
        val start = first.departure?.let(::hhmmToMinutes)?.plus(DAY_MINUTES) ?: return today
        val pullIn = next.indexOfFirst { it.varCode.startsWith("TZ") }
        val continues = !first.varCode.startsWith("TD") && pullIn >= 0 && start - end in 0..MAX_HANDOVER_MIN &&
            stops[last.stopIds.last()]?.name == stops[first.stopIds.first()]?.name
        return if (continues) today + next.take(pullIn + 1).map { it.shifted(DAY_MINUTES) } else today
    }
}

private const val DAY_MINUTES = 24 * 60
// A next-morning leg counts as the night duty's tail only if it starts this soon after (the feed's are 13–40 min).
private const val MAX_HANDOVER_MIN = 120

data class Stop(val name: String, val lat: Double, val lon: Double)

/**
 * One line as shown in the picker: its number, display name, vehicle type, and the
 * brigades running on each day-type. Comes from the small brigades.json index, so the
 * picker never has to download a full (multi-MB) line file just to list brigades.
 */
data class LineInfo(
    val line: String,
    val name: String,
    val type: Int,                                  // GTFS route_type (always 3/bus here)
    val brigadesByDay: Map<String, List<String>>,   // day-type code -> brigades
) {
    fun brigades(dayType: String): List<String> = brigadesByDay[dayType].orEmpty()
}

/**
 * The picker index: the feed version (for attribution), the day-type the feed runs on each
 * date it covers (holidays included), and the lines it lists.
 */
data class BrigadeIndex(val feedVersion: String, val days: Map<String, String>, val lines: List<LineInfo>) {
    /** The feed's day-type code for [date]; the weekday rule only outside the feed's window. */
    fun dayType(date: LocalDate): String = days[date.toString()] ?: ServiceDay.of(date).code
}

/** "HH:MM" → minutes since midnight, tolerant of hours >= 24 (after-midnight trips). */
fun hhmmToMinutes(hhmm: String): Int {
    val (h, m) = hhmm.split(":")
    return h.toInt() * 60 + m.toInt()
}

private fun minutesToHhmm(min: Int): String = "%02d:%02d".format(min / 60, min % 60)

/**
 * "28:44" → ("04:44", 1): the wall-clock time and how many days past the service day it falls.
 * GTFS counts on past midnight; a driver reads a clock, so we show 04:44 with a "+1".
 */
internal fun clockTime(hhmm: String): Pair<String, Int> {
    val min = hhmmToMinutes(hhmm)
    return minutesToHhmm(min % DAY_MINUTES) to min / DAY_MINUTES
}

/**
 * One scheduled stop along a trip. A bus's arrival==departure, so both may be equal.
 * [onRequest] marks a request stop (na żądanie) on this particular trip.
 */
data class StopTime(val stopId: String, val arr: String?, val dep: String?, val onRequest: Boolean = false)

/**
 * One trip in a brigade's day. [line] is the line it runs: a brigade's vehicle can switch lines
 * mid-day (331/742 does one 165 leg), so it needn't be the line the brigade was picked on.
 */
data class Trip(
    val shape: String?,
    val head: String,
    val varCode: String,
    val stops: List<StopTime>,
    val line: String? = null,
) {
    val stopIds: List<String> get() = stops.map { it.stopId }
    /** "HH:MM" leaving the first stop / reaching the last, or null if unscheduled. */
    val departure: String? get() = stops.firstOrNull()?.let { it.dep ?: it.arr }
    val arrival: String? get() = stops.lastOrNull()?.let { it.arr ?: it.dep }

    /** The same trip with every time moved [min] later, e.g. a next-day leg on today's clock. */
    fun shifted(min: Int): Trip = copy(stops = stops.map { st ->
        st.copy(arr = st.arr?.let { minutesToHhmm(hhmmToMinutes(it) + min) }, dep = st.dep?.let { minutesToHhmm(hhmmToMinutes(it) + min) })
    })
}

// The schedule data rarely changes (schedules turn over ~every 10 days), so reuse the
// cached copies for a day rather than re-downloading them on every visit to a screen.
private const val DATA_TTL_MS = 24L * 60 * 60 * 1000

// Parsed lines kept for the process, tagged with their cache file's mtime, so the run picker
// and the map (and every revisit of either) share one multi-MB download and parse.
private val parsedLines = ConcurrentHashMap<String, Pair<Long, LineData>>()

/**
 * A line, cached to disk so a later dead zone still renders: the cached copy at once, then the
 * re-downloaded one if it changed. The cached copy is re-checked once it's older than
 * [DATA_TTL_MS] or than the brigade index, so re-downloading the index (incl. pull-to-refresh)
 * also refreshes the lines picked from it. Only waits on the network with nothing cached.
 */
fun lineFlow(context: Context, line: String): Flow<LineData> = flow {
    val cache = context.cacheDir.resolve("$line.json")
    val index = context.cacheDir.resolve("brigades.json")
    val fresh = cache.exists() &&
        System.currentTimeMillis() - cache.lastModified() < DATA_TTL_MS &&
        cache.lastModified() >= index.lastModified()
    emitCachedThenRefreshed(cache, "$DATA_BASE_URL/lines/$line.json", fresh) {
        val stamp = it.lastModified()
        parsedLines[line]?.takeIf { p -> p.first == stamp }?.second
            ?: parseLine(it.readText()).also { d -> parsedLines[line] = stamp to d }
    }
}.flowOn(Dispatchers.IO)

/** The line as cached (re-checked in the background), for a single look rather than following it. */
suspend fun fetchLine(context: Context, line: String): LineData = lineFlow(context, line).first()

/**
 * The line/brigade picker index: the cached copy at once, then the re-downloaded one if it
 * changed. [force] re-checks a fresh copy too (the pull-to-refresh gesture).
 */
fun brigadesFlow(context: Context, force: Boolean = false): Flow<BrigadeIndex> = flow {
    val cache = context.cacheDir.resolve("brigades.json")
    val fresh = !force && cache.exists() && System.currentTimeMillis() - cache.lastModified() < DATA_TTL_MS
    emitCachedThenRefreshed(cache, "$DATA_BASE_URL/brigades.json", fresh) { parseBrigades(it.readText()) }
}.flowOn(Dispatchers.IO)

/** A map style's JSON, cached like the timetable so the map draws without waiting on (or having) a network. */
fun styleFlow(context: Context, url: String, name: String): Flow<String> = flow {
    val cache = context.cacheDir.resolve("style-$name.json")
    val fresh = cache.exists() && System.currentTimeMillis() - cache.lastModified() < DATA_TTL_MS
    emitCachedThenRefreshed(cache, url, fresh) { it.readText() }
}.flowOn(Dispatchers.IO)

// Re-downloads run here rather than in the screen that asked, so leaving the screen doesn't drop
// one half-way, and the screens asking for the same file at once share it.
private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
private val refreshes = ConcurrentHashMap<String, Deferred<Result<Boolean>>>()

/**
 * Emits [cache] parsed, if there is one, then re-downloads it from [url] unless [fresh] and emits
 * it again if it changed. A failed download is an error only with nothing cached to fall back on.
 */
internal suspend fun <T> FlowCollector<T>.emitCachedThenRefreshed(cache: File, url: String, fresh: Boolean, parse: (File) -> T) {
    val had = cache.exists()
    val refresh = if (fresh) null else refreshes.getOrPut(url) {
        // Lazy, so a copy that loses the race to be put is never started.
        refreshScope.async(start = CoroutineStart.LAZY) {
            try { runCatching { cache.refreshFrom(url) } } finally { refreshes.remove(url) }
        }
    }.also { it.start() }
    if (had) emit(parse(cache))
    val changed = refresh?.await()?.getOrElse { if (had) false else throw it } ?: false
    if (changed || !had) emit(parse(cache))
}

internal fun parseBrigades(json: String): BrigadeIndex {
    val root = JSONObject(json)
    val lines = root.getJSONObject("lines")
    val infos = lines.keys().asSequence().map { line ->
        val o = lines.getJSONObject(line)
        val byDay = o.getJSONObject("brigades")
        LineInfo(
            line = line,
            name = o.optString("name"),
            type = o.optInt("type"),
            brigadesByDay = byDay.keys().asSequence().associateWith { code ->
                byDay.getJSONArray(code).let { a -> List(a.length()) { a.getString(it) } }
            },
        )
    }.toList()
    // Absent from indexes built before it was added; dayType() then falls back to the weekday.
    val days = root.optJSONObject("days")
        ?.let { d -> d.keys().asSequence().associateWith { d.getString(it) } }.orEmpty()
    return BrigadeIndex(root.optString("feedVersion"), days, infos)
}

// Identifies the app version in the bucket's access logs, which is how we see what's in use.
private val USER_AGENT =
    "JakMamJechac/${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}; Android ${Build.VERSION.RELEASE})"

/**
 * Replaces the file with [bytes] in one step (temp file + rename), so being killed mid-write
 * can't leave a truncated cache that then fails to parse offline. A read-only cache file is a
 * deliberately pinned side-load: refuse to replace it, just as a plain write would fail.
 */
private fun File.writeAtomically(bytes: ByteArray) {
    if (exists() && !canWrite()) throw IOException("$name is read-only")
    val tmp = File.createTempFile(name, ".part", parentFile)
    try {
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(this)) throw IOException("couldn't replace $name")
    } finally {
        tmp.delete()   // no-op once renamed
    }
}

/**
 * Brings this cache file up to date with [url] by a conditional GET against the S3 ETag kept
 * beside it (`<name>.etag`): an unchanged object costs a bodiless 304, on which the file is just
 * re-stamped as fresh, instead of a multi-MB re-download (e.g. the lines re-checked after a
 * pull-to-refresh of the index, within the same day's build). True if the body was replaced.
 */
internal fun File.refreshFrom(url: String): Boolean {
    val etagFile = resolveSibling("$name.etag")
    // A pinned (read-only) side-load isn't what the ETag describes, so never revalidate it.
    val etag = etagFile.takeIf { canWrite() && it.exists() }?.readText()
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 15_000
        // We ask for gzip ourselves, which disables HttpURLConnection's transparent
        // decode, so we decode the (always gzip-stored) body deterministically.
        setRequestProperty("Accept-Encoding", "gzip")
        setRequestProperty("User-Agent", USER_AGENT)
        etag?.let { setRequestProperty("If-None-Match", it) }
    }
    try {
        if (conn.responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) {
            setLastModified(System.currentTimeMillis())
            return false
        }
        val raw = conn.inputStream   // throws on an HTTP error
        val stream = if (conn.contentEncoding.equals("gzip", ignoreCase = true)) GZIPInputStream(raw) else raw
        val bytes = stream.use { it.readBytes() }
        etagFile.delete()   // never left pairing a new body with the old ETag
        writeAtomically(bytes)
        conn.getHeaderField("ETag")?.let { etagFile.writeText(it) }
        return true
    } finally {
        conn.disconnect()
    }
}

internal fun parseLine(json: String): LineData {
    val o = JSONObject(json)

    val cal = o.getJSONObject("calendar")
    val calendar = cal.keys().asSequence().associateWith { sid ->
        cal.getJSONArray(sid).let { a -> List(a.length()) { a.getString(it) } }
    }

    val sh = o.getJSONObject("shapes")
    val shapes = sh.keys().asSequence().associateWith { id ->
        sh.getJSONArray(id).let { pts ->
            List(pts.length()) { i ->
                val c = pts.getJSONArray(i)            // [lon, lat]
                LatLng(c.getDouble(1), c.getDouble(0))
            }
        }
    }

    val st = o.getJSONObject("stops")
    val stops = st.keys().asSequence().associateWith { id ->
        val s = st.getJSONObject(id)
        Stop(s.getString("n"), s.getDouble("lat"), s.getDouble("lon"))
    }

    val sv = o.getJSONObject("services")
    val services = sv.keys().asSequence().associateWith { sid ->
        val brigades = sv.getJSONObject(sid)
        brigades.keys().asSequence().associateWith { brig ->
            brigades.getJSONArray(brig).let { trips ->
                List(trips.length()) { i -> parseTrip(trips.getJSONObject(i)) }
            }
        }
    }

    return LineData(o.optString("feedVersion"), calendar, shapes, stops, services)
}

private fun parseTrip(t: JSONObject): Trip {
    val s = t.getJSONArray("stops")
    return Trip(
        // isNull, not optString: on Android optString turns the pipeline's `"shape": null` into "null".
        shape = if (t.isNull("shape")) null else t.getString("shape"),
        head = t.optString("head"),
        varCode = t.optString("var"),
        stops = List(s.length()) { parseStopTime(s.getJSONObject(it)) },
        line = t.optString("line").ifEmpty { null },   // absent from files built before it was added
    )
}

private fun parseStopTime(s: JSONObject): StopTime {
    // Compact form: "t" when arrival==departure (buses), else separate "a"/"d".
    val t = s.optString("t").ifEmpty { null }
    return StopTime(
        stopId = s.getString("s"),
        arr = t ?: s.optString("a").ifEmpty { null },
        dep = t ?: s.optString("d").ifEmpty { null },
        onRequest = s.optInt("r") == 1,
    )
}

/** A trip's path as a GeoJSON LineString Feature — feeds both the map layer and [RouteFraming]. */
fun LineData.tripLineGeoJson(trip: Trip): String {
    val coords = shapes[trip.shape].orEmpty().joinToString(",") { "[${it.longitude},${it.latitude}]" }
    return """{"type":"Feature","geometry":{"type":"LineString","coordinates":[$coords]}}"""
}

/**
 * A trip's stops as a GeoJSON Point FeatureCollection, in travel order. The final stop
 * carries `role:final` so the map can paint the terminus a distinct colour; request stops
 * carry `role:request` so they read differently from the fixed ones.
 */
fun LineData.tripStopsGeoJson(trip: Trip): String {
    val pts = trip.stops.mapNotNull { st -> stops[st.stopId]?.let { st to it } }
    val feats = pts.mapIndexed { i, (st, s) ->
        val props = when {
            i == pts.lastIndex -> ""","properties":{"role":"final"}"""
            st.onRequest -> ""","properties":{"role":"request"}"""
            else -> ""
        }
        """{"type":"Feature","geometry":{"type":"Point","coordinates":[${s.lon},${s.lat}]}$props}"""
    }.joinToString(",")
    return """{"type":"FeatureCollection","features":[$feats]}"""
}

/**
 * Index of the first stop in the terminus cluster: the trailing run of stops sharing the
 * final stop's name (e.g. both `Dw. Centralny` posts). The map switches to whole-tail
 * framing on approach to this stop. Returns the last index when the terminus is a single
 * stop. Computed over the same name-bearing stops [tripStopsGeoJson] keeps, so the index
 * lines up with [RouteFraming]'s stop list.
 */
fun LineData.finalClusterStart(trip: Trip): Int {
    val names = trip.stopIds.mapNotNull { stops[it]?.name }
    if (names.isEmpty()) return 0
    val last = names.last()
    var i = names.lastIndex
    while (i > 0 && names[i - 1] == last) i--
    return i
}
