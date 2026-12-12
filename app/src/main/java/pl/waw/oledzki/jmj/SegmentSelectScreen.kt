// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** One emission of the line, worked out for the selection. */
private class Loaded(val data: LineData, val day: List<Trip>?, val shifts: List<DutyPiece>, val likely: Boolean)

private fun dutyFlow(context: Context, selection: BrigadeSelection): Flow<Loaded> =
    // The cached line at once, then again if the background re-check brought a newer one.
    lineFlow(context, selection.line).map { d ->
        // null: the feed has no timetable on that date; empty: the brigade doesn't run then.
        val day = d.brigadeDay(selection.date, selection.brigade)
        // The shifts the duty tab just fetched: cached only, so this never waits on the network.
        val dayType = d.resolveServiceId(selection.date)?.substringAfterLast(':')
        val shiftDay = if (day.isNullOrEmpty() || dayType == null) null
            else fetchShifts(context, selection.date, dayType, online = false)
        val pieces = shiftDay?.let { dutyPieces(day!!, it.of(selection.line, selection.brigade)) }.orEmpty()
        Loaded(d, day, pieces, shiftDay?.isLikely(selection.line, selection.brigade) == true && !pieces.atDepot)
    }

/** The picked shift; one that can't be laid onto the day (no shifts at hand, or not this timetable) is the whole duty. */
private fun pickedPiece(selection: BrigadeSelection, trips: List<Trip>, shifts: List<DutyPiece>): DutyPiece =
    shifts.firstOrNull { it.letter == selection.shift } ?: wholeDuty(trips)

/**
 * The map opened with no leg picked: picks the one in progress or the next up ([nowIndex]), as if tapped
 * in the list, or shows [otherwise] while there is none (another date, or the duty is over).
 */
@Composable
fun PickNowSegment(
    selection: BrigadeSelection,
    otherwise: @Composable () -> Unit,
    onConfirm: (index: Int, legs: IntRange) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var none by remember(selection) { mutableStateOf(false) }
    var failed by remember(selection) { mutableStateOf(false) }
    LaunchedEffect(selection, lifecycle) {
        // Again on every return to the app: retries a failed load, and the clock has moved on (see SegmentList).
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            none = false; failed = false
            // A cached copy without the date or the brigade may be an old one: wait for the re-check.
            val loaded = dutyFlow(context, selection).catch { failed = true }.firstOrNull { !it.day.isNullOrEmpty() }
            val piece = loaded?.day?.let { pickedPiece(selection, it, loaded.shifts) }
            while (piece != null) {
                val now = nowIndex(piece.trips, selection.date)
                if (now != null) return@repeatOnLifecycle onConfirm(piece.legs.first + now, piece.legs)
                none = true
                delay(60_000)
            }
            none = true
        }
    }
    when {
        failed -> Centered { CenteredText(stringResource(R.string.segment_error)) }
        none -> otherwise()
        else -> Centered { CircularProgressIndicator() }
    }
}

/**
 * Second step: the chosen brigade runs several legs across the day (depot pull-out,
 * revenue runs, pull-in). The driver taps the leg they're on; if the date is today,
 * the leg in progress (or next up) is highlighted as a hint from the current time. With one
 * driver's shift picked, only its legs are listed, cut at the stops where it takes over and hands
 * over. [onConfirm] gets the leg's index in the whole day, and the legs of the shift.
 */
@Composable
fun SegmentSelectScreen(
    selection: BrigadeSelection,
    modifier: Modifier = Modifier,
    onConfirm: (index: Int, legs: IntRange) -> Unit,
) {
    val context = LocalContext.current
    var data by remember { mutableStateOf<LineData?>(null) }
    var chain by remember { mutableStateOf<List<Trip>?>(null) }
    var shifts by remember { mutableStateOf<List<DutyPiece>>(emptyList()) }
    var likely by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(selection) {
        loading = true; failed = false; shifts = emptyList()
        dutyFlow(context, selection).catch {
            failed = true
        }.onCompletion {
            if (it == null) loading = false
        }.collect { r ->
            shifts = r.shifts; likely = r.likely; chain = r.day; data = r.data
            // A cached copy without the date may be an old one: wait for the re-check before saying so.
            if (r.day != null) loading = false
        }
    }

    val d = data
    val trips = chain
    when {
        loading -> Centered(modifier) { CircularProgressIndicator() }
        failed -> Centered(modifier) { CenteredText(stringResource(R.string.segment_error)) }
        d != null && trips == null -> Centered(modifier) { CenteredText(stringResource(R.string.segment_no_date)) }
        d == null || trips.isNullOrEmpty() -> Centered(modifier) { CenteredText(stringResource(R.string.segment_empty)) }
        else -> {
            val piece = pickedPiece(selection, trips, shifts)
            SegmentList(selection, d, piece, shifts, likely, modifier) { onConfirm(piece.legs.first + it, piece.legs) }
        }
    }
}

@Composable
private fun SegmentList(
    selection: BrigadeSelection,
    data: LineData,
    piece: DutyPiece,
    shifts: List<DutyPiece>,
    likely: Boolean,
    modifier: Modifier,
    onConfirm: (Int) -> Unit,
) {
    val trips = piece.trips
    // Re-read the clock on every return to the app and each minute while it's shown: the screen
    // may sit backgrounded for hours, and a sleeping phone's delay() timer doesn't tick.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val now by produceState(nowIndex(trips, selection.date), trips, selection.date, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { value = nowIndex(trips, selection.date); delay(60_000) }
        }
    }
    val overnight = trips.any { t -> t.departure?.let { clockTime(it).second > 0 } == true }
    fun stopName(id: String?): String = id?.let { data.stops[it]?.name } ?: "—"

    // One scrolling list, so an expanded summary never squeezes the runs: the duty, its summary, then the runs.
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(CardGap),
    ) {
        item("duty") {
            val shift = when {
                piece.letter == null -> null
                likely -> stringResource(R.string.segment_shift_likely, piece.letter)
                else -> stringResource(R.string.segment_shift, piece.letter)
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    listOfNotNull("${selection.line}/${selection.brigade}", shift, "${dayName(selection.date)} (${selection.date})").joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                )
                if (selection.shift != null && piece.letter == null) Text(
                    stringResource(R.string.segment_shift_unmatched, selection.shift),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        item("summary") {
            // Ahead of time it's the point of opening the duty; today the driver wants the run list.
            DutySummaryCard(piece, shifts.takeIf { piece.letter == null }.orEmpty(), selection.line, ::stopName,
                expandedByDefault = selection.date != LocalDate.now())
        }
        item("title") {
            SectionTitle(stringResource(R.string.select_segment))
        }
        trips.forEachIndexed { i, trip ->
            if (i > 0) breakMinutes(trips[i - 1], trip)?.let { min ->
                item { BreakRow(min) }
            }
            item {
                SegmentRow(
                    trip = trip,
                    otherLine = trip.line?.takeIf { it != selection.line },
                    origin = stopName(trip.stops.firstOrNull()?.stopId),
                    destination = stopName(trip.stops.lastOrNull()?.stopId),
                    isNow = i == now,
                    overnight = overnight,
                    onClick = { onConfirm(i) },
                )
            }
        }
    }
}

@Composable
private fun SegmentRow(
    trip: Trip,
    otherLine: String?,
    origin: String,
    destination: String,
    isNow: Boolean,
    overnight: Boolean,
    onClick: () -> Unit,
) {
    // Depot moves only, by variant prefix. GTFS `exceptional` is no guide to "no passengers":
    // it also flags ordinary passenger runs on a non-standard variant (TX-…).
    val tag = when {
        trip.isPullOut -> stringResource(R.string.segment_pullout)
        trip.isPullIn -> stringResource(R.string.segment_pullin)
        // A leg of a multi-line brigade run as another line: the driver sets that number on the sign.
        otherLine != null -> stringResource(R.string.segment_other_line, otherLine)
        else -> null
    }
    // The run in progress in yellow, like the selected chips on the duty tab: "this one".
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = if (isNow) CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer) else CardDefaults.cardColors(),
    ) {
        // Departure on the left, arrival on the right, where the run goes in between. Equal-width
        // digits, so the stops line up from card to card.
        val timeStyle = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum")
        val departure = @Composable {
            Box {
                // Past midnight the times carry a "+1": keep its room on the duty's other cards too.
                if (overnight) Text(
                    buildAnnotatedString { appendTime("24:00") },
                    Modifier.alpha(0f).clearAndSetSemantics {},
                    style = timeStyle,
                )
                Text(buildAnnotatedString { appendTime(trip.departure) }, style = timeStyle)
            }
        }
        // Lighter than the departure, the one the driver has to keep.
        val arrival = @Composable {
            Text(
                buildAnnotatedString { appendTime(trip.arrival) },
                style = timeStyle,
                fontWeight = FontWeight.Normal,
                color = muted,
            )
        }
        val route = @Composable {
            // Wraps as a whole tag when the two don't fit side by side.
            if (tag != null || isNow) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isNow) Text(
                    stringResource(R.string.segment_now),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (tag != null) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (trip.isPullOut || trip.isPullIn) Icon(Depot, contentDescription = null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(tag, style = MaterialTheme.typography.bodyMedium, color = muted)
                }
            }
            // Destination always on its own line, led by a drawn arrow: the "→" glyph sits at a
            // different height in every OEM font. The icon fills the first line's box, so it stays
            // level with that line even when a long name wraps.
            val style = MaterialTheme.typography.bodyLarge
            Text(origin, style = style)
            Row {
                val line = with(LocalDensity.current) { style.lineHeight.toDp() }
                Icon(
                    ArrowRight,
                    contentDescription = null,
                    modifier = Modifier.size(line * 1.4f, line).padding(start = 2.dp, end = 6.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(destination, style = style)
            }
        }
        val padding = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
        // With the system font enlarged the times would squeeze the stop names to a few letters a line: they go above.
        if (LocalDensity.current.fontScale >= 1.3f) Column(padding) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { departure(); arrival() }
            route()
        } else Row(
            padding,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            departure()
            Column(Modifier.weight(1f)) { route() }
            arrival()
        }
    }
}

/** The layover between two legs: a small, untappable pill in its own colour, so it reads as a gap, not a leg.
 * Just the length: its ends are the legs either side. */
@Composable
private fun BreakRow(minutes: Int) {
    val (bg, fg) = breakColors()
    Surface(color = bg, contentColor = fg, shape = CircleShape) {
        Row(
            Modifier.padding(start = 8.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Coffee, contentDescription = null, Modifier.size(16.dp))
            Text(stringResource(R.string.segment_break, minutes), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Background and content colour of a break: the theme's green (tertiary), as a break is good news. */
@Composable
internal fun breakColors(): Pair<Color, Color> =
    MaterialTheme.colorScheme.run { tertiaryContainer to onTertiaryContainer }

/**
 * Minutes between [prev] reaching its last stop and [next] leaving its first, or null when it's
 * 3 minutes or less: a short turnaround at the terminus isn't worth a row of its own.
 */
internal fun breakMinutes(prev: Trip, next: Trip): Int? {
    val from = prev.arrival?.let(::hhmmToMinutes) ?: return null
    val to = next.departure?.let(::hhmmToMinutes) ?: return null
    return (to - from).takeIf { it > 3 }
}

/** A leg time as a clock reads it, after midnight with a small raised "+1" (flight-timetable style). */
private fun AnnotatedString.Builder.appendTime(hhmm: String?) {
    val (clock, days) = hhmm?.let(::clockTime) ?: ("--:--" to 0)
    append(clock)
    if (days > 0) withStyle(SpanStyle(fontSize = 0.6.em, baselineShift = BaselineShift.Superscript)) { append("+$days") }
}

/**
 * The leg running "now" (highlighted and tagged "teraz"), or null when the current time says
 * nothing about [date]: the first leg not yet finished (arrival >= now), i.e. the one in
 * progress or the next up, of today's duty or of yesterday's while it's still running past
 * midnight (GTFS times go beyond 24:00, so 00:15 is its 24:15). Null once the duty is over.
 */
internal fun nowIndex(trips: List<Trip>, date: LocalDate, now: LocalDateTime = LocalDateTime.now()): Int? {
    val today = now.toLocalDate()
    if (date != today && date != today.minusDays(1)) return null
    val nowMin = ChronoUnit.MINUTES.between(date.atStartOfDay(), now)
    return trips.indexOfFirst { (it.arrival?.let(::hhmmToMinutes) ?: Int.MAX_VALUE) >= nowMin }.takeIf { it >= 0 }
}
