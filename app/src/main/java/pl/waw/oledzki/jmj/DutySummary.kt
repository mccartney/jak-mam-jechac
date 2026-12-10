// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em

val Trip.isPullOut: Boolean get() = varCode.startsWith("TD")
val Trip.isPullIn: Boolean get() = varCode.startsWith("TZ")
private val Trip.isDepotMove: Boolean get() = isPullOut || isPullIn
// A depot run that calls only at the depot and its first/last stop carries no passengers.
private val Trip.withPassengers: Boolean get() = stops.size > 2

/**
 * One driver's part of the duty, as driven: [trips] are the day's [legs] cut at the handovers.
 * [takeOver]/[handOver]: when it starts/ends with a handover rather than at the depot.
 * The whole duty is a piece with no [letter].
 */
data class DutyPiece(val letter: String?, val legs: IntRange, val trips: List<Trip>, val takeOver: String?, val handOver: String?) {
    val start: String get() = takeOver ?: trips.first().departure!!
    val end: String get() = handOver ?: trips.last().arrival!!
    val driving: Int get() = trips.sumOf { minutes(it.departure, it.arrival) }
}

/** Split only at the depot (a dodatek's two peaks): the timetable alone fixes it, so no guess even from a likely file. */
internal val List<DutyPiece>.atDepot: Boolean get() = all { it.takeOver == null && it.handOver == null }

internal fun wholeDuty(chain: List<Trip>) = DutyPiece(null, chain.indices, chain, null, null)

/** The day's shifts as pieces, or null when they don't line up with the timetable ([splitShifts]). */
internal fun dutyPieces(chain: List<Trip>, shifts: List<Shift>): List<DutyPiece>? =
    splitShifts(chain, shifts)?.zip(shifts) { span, s ->
        val trips = span.trips(chain)
        DutyPiece(s.letter, span.legs, trips, s.from.takeUnless { trips.first().isPullOut }, s.to.takeUnless { trips.last().isPullIn })
    }

private fun minutes(from: String?, to: String?): Int =
    if (from == null || to == null) 0 else hhmmToMinutes(to) - hhmmToMinutes(from)

/** What a peak's driving is made of, in order, as a driver would tell it. */
internal sealed interface Step {
    /**
     * Kółka out from [stops]`[0]` and back on [line] (null: the duty's own; "331/165" when it changes
     * line on the way), counted in [halves]: 7 is 3,5 kółka. Usually A ↔ B, sometimes a loop via
     * two termini (N32: Centrum → Lotnisko Chopina → Przyloty → Centrum).
     */
    data class Kolka(val line: String?, val stops: List<String>, val halves: Int = 2) : Step
    /** [n] runs [a] → [b] that make no kółko: part-routes, positioning runs. */
    data class Run(val line: String?, val a: String, val b: String, val n: Int = 1) : Step
    /** Two kółka taken in turn ("na zmianę", e.g. 175 and 128 from Pl. Piłsudskiego), with their totals. */
    data class Alternating(val first: Kolka, val second: Kolka) : Step
}

private fun Step.Kolka.sameAs(o: Step.Kolka) = line == o.line && (stops == o.stops || stops.size == 2 && stops.toSet() == o.stops.toSet())

/**
 * A peak's steps ([peaks]), depot runs left out. [name] maps stop ids to names: a terminus has
 * a post per direction.
 */
internal fun steps(trips: List<Trip>, ownLine: String, name: (String) -> String): List<Step> {
    val runs = trips.filter { !it.isDepotMove && it.stops.isNotEmpty() }
    fun from(t: Trip) = name(t.stops.first().stopId)
    fun to(t: Trip) = name(t.stops.last().stopId)
    fun lineOf(ts: List<Trip>) = ts.map { it.line ?: ownLine }.distinct().takeUnless { it == listOf(ownLine) }?.joinToString("/")
    // The shortest chain of 2–3 runs, each starting where the last ended, back to its start.
    fun kolko(i: Int) = (2..3).firstOrNull { k ->
        val c = runs.subList(i, minOf(i + k, runs.size))
        c.size == k && to(c.last()) == from(c[0]) && c.dropLast(1).none { to(it) == from(c[0]) } &&
            (1 until k).all { from(c[it]) == to(c[it - 1]) }
    }
    val out = mutableListOf<Step>()
    var i = 0
    while (i < runs.size) {
        val k = kolko(i)
        if (k != null) out += Step.Kolka(lineOf(runs.subList(i, i + k)), runs.subList(i, i + k).map(::from)).also { i += k }
        else out += Step.Run(lineOf(listOf(runs[i])), from(runs[i]), to(runs[i])).also { i++ }
    }
    return alternating(merged(out))
}

/** Back-to-back kółka add up; a single run between a kółko's two termini next to it is half a kółko (3,5 kółka). */
private fun merged(steps: List<Step>): List<Step> = steps.fold(mutableListOf()) { out, s ->
    val last = out.lastOrNull()
    fun half(k: Step.Kolka, r: Step.Run) = r.n == 1 && r.line == k.line && k.stops.size == 2 && setOf(r.a, r.b) == k.stops.toSet()
    when {
        last is Step.Kolka && s is Step.Kolka && last.sameAs(s) -> out[out.lastIndex] = last.copy(halves = last.halves + s.halves)
        last is Step.Run && s is Step.Run && last.copy(n = 1) == s -> out[out.lastIndex] = last.copy(n = last.n + 1)
        last is Step.Kolka && s is Step.Run && half(last, s) -> out[out.lastIndex] = last.copy(halves = last.halves + 1)
        last is Step.Run && s is Step.Kolka && half(s, last) -> out[out.lastIndex] = s.copy(halves = s.halves + 1)
        else -> out += s
    }
    out
}

/** Two kółka taken in turn, at least twice each (175 ↔ 128 all day), as one step with their totals. */
private fun alternating(steps: List<Step>): List<Step> {
    val out = mutableListOf<Step>()
    var i = 0
    while (i < steps.size) {
        val a = steps[i] as? Step.Kolka
        val b = steps.getOrNull(i + 1) as? Step.Kolka
        var j = i + 2
        if (a != null && b != null && !a.sameAs(b)) {
            while (j < steps.size && (steps[j] as? Step.Kolka)?.sameAs(steps[j - 2] as Step.Kolka) == true) j++
        }
        if (j - i >= 4) {
            val turns = steps.subList(i, j).map { it as Step.Kolka }
            fun total(parity: Int) = turns.filterIndexed { n, _ -> n % 2 == parity }.sumOf { it.halves }
            out += Step.Alternating(a!!.copy(halves = total(0)), b!!.copy(halves = total(1)))
            i = j
        } else out += steps[i++]
    }
    return out
}

/** The piece split at its depot visits: a dodatek's two peaks, each from a pull-out to a pull-in. */
internal fun peaks(trips: List<Trip>): List<List<Trip>> {
    val cuts = (1 until trips.size).filter { trips[it - 1].isPullIn && trips[it].isPullOut }
    return (listOf(0) + cuts + trips.size).zipWithNext { a, b -> trips.subList(a, b) }
}

/**
 * A peak's steps in three parts, always in this order: [wjazd], the runs from the depot onto the
 * line up to the first kółko (null unless the peak starts with the pull-out); the [main] part;
 * [zjazd], the runs after the last kółko back towards the depot (null unless it ends with the
 * pull-in). Without any kółko all runs are the main part. A shift taking over or handing over on
 * the road has that in its main part.
 */
internal data class Sections(val wjazd: List<Step>?, val main: List<Step>, val zjazd: List<Step>?)

internal fun sections(peak: List<Trip>, ownLine: String, name: (String) -> String): Sections {
    val steps = steps(peak, ownLine, name)
    val edges = steps.any { it !is Step.Run }
    val wjazd = if (peak.first().isPullOut) steps.takeWhile { edges && it is Step.Run } else null
    val rest = steps.drop(wjazd.orEmpty().size)
    val zjazd = if (peak.last().isPullIn) rest.takeLastWhile { edges && it is Step.Run } else null
    return Sections(wjazd, rest.dropLast(zjazd.orEmpty().size), zjazd)
}

/** "17h24m", "45m", "2h". */
internal fun duration(min: Int): String = when {
    min < 60 -> "${min}m"
    min % 60 == 0 -> "${min / 60}h"
    else -> "${min / 60}h${min % 60}m"
}

/** A clock time for running text: "01:24 (+1)" after midnight. */
private fun clock(hhmm: String): String = clockTime(hhmm).let { (c, days) -> if (days > 0) "$c (+$days)" else c }

/** "1 kółko", "3 kółka", "7 kółek", "3,5 kółka". */
internal fun kolkaCount(halves: Int): String {
    val n = halves / 2
    return when {
        halves % 2 == 1 -> "$n,5 kółka"
        n == 1 -> "1 kółko"
        n % 10 in 2..4 && n % 100 !in 12..14 -> "$n kółka"
        else -> "$n kółek"
    }
}

// The card's text lives here rather than in strings.xml so the tests can read it as the driver
// does (the app is Polish only).

/** The card's first line: the span, no "(+1)" after midnight, which is plain from the hours. */
internal fun spanText(piece: DutyPiece) = "Służba ${clockTime(piece.start).first} – ${clockTime(piece.end).first}"

/** Under it, quieter: how long the duty is, and how much of it is driving. */
internal fun hoursText(piece: DutyPiece) = "${duration(minutes(piece.start, piece.end))}, jazda ${duration(piece.driving)}"

/** One line of the expanded card: a shift's [Title] (a dodatek's peaks), a section's [Heading], or an [Item] in it. */
internal sealed interface Line {
    val text: String
    data class Title(override val text: String) : Line
    data class Heading(override val text: String) : Line
    data class Item(override val text: String, val mark: Mark) : Line
}

/** What an item is about, drawn in place of its bullet point. */
internal enum class Mark { Depot, Loop, Route, Handover, Clock }

/**
 * The expanded card: per peak (a dodatek has two, each its own shift), Wjazd, Główna część and
 * Zjazd ([sections]); then, for a duty handed over on the road, the [shifts]. [name] maps stop ids
 * to names.
 */
internal fun summaryLines(piece: DutyPiece, shifts: List<DutyPiece>, ownLine: String, name: (String) -> String): List<Line> = buildList {
    fun on(line: String?) = line?.let { "linia $it, " }.orEmpty()
    fun tag(line: String?) = line?.let { " (linia $it)" }.orEmpty()     // after a hop in the wjazd or zjazd
    fun passengers(t: Trip) = if (t.withPassengers) "z pasażerami" else "bez pasażerów"
    fun stop(st: StopTime) = name(st.stopId)
    fun kolka(k: Step.Kolka) = on(k.line) + kolkaCount(k.halves) + " " + k.stops.joinToString(if (k.stops.size == 2) " ↔ " else " – ")
    fun section(title: String, items: List<Line.Item>) {
        if (items.isEmpty()) return
        add(Line.Heading(title))
        addAll(items)
    }
    val peaks = peaks(piece.trips)
    peaks.forEachIndexed { p, peak ->
        val first = peak.first()
        val last = peak.last()
        val takeOver = piece.takeOver.takeIf { p == 0 }
        val handOver = piece.handOver.takeIf { p == peaks.lastIndex }
        if (peaks.size > 1) add(Line.Title("Zmiana ${piece.letter ?: ('A' + p)} · ${clock(takeOver ?: first.departure!!)} – ${clock(handOver ?: last.arrival!!)}"))
        val (wjazd, main, zjazd) = sections(peak, ownLine, name)
        // The way out and the way back each as one chain: zajezdnia → PKP Włochy (bez pasażerów) → Stegny.
        fun hop(r: Step) = (r as Step.Run).let { " → ${it.b}" + tag(it.line) }
        if (wjazd != null) section(
            "Wjazd",
            listOf(Line.Item("zajezdnia → ${stop(first.stops.last())} (${passengers(first)})" + wjazd.joinToString("") { hop(it) }, Mark.Depot)),
        )
        section(
            "Główna część",
            listOfNotNull(takeOver?.let { Line.Item("przejęcie o ${clock(it)}, ${stop(first.stops.first())}", Mark.Handover) }) +
                main.map { s ->
                    when (s) {
                        is Step.Kolka -> Line.Item(kolka(s), Mark.Loop)
                        is Step.Alternating -> Line.Item("na zmianę: ${kolka(s.first)} i ${kolka(s.second)}", Mark.Loop)
                        is Step.Run -> Line.Item(on(s.line) + (if (s.n > 1) "${s.n} × " else "") + "${s.a} → ${s.b}", Mark.Route)
                    }
                } +
                listOfNotNull(handOver?.let { Line.Item("zmiana o ${clock(it)}, ${stop(last.stops.last())}", Mark.Handover) }),
        )
        if (zjazd != null) section(
            "Zjazd",
            listOf(
                Line.Item(
                    (zjazd.firstOrNull()?.let { (it as Step.Run).a } ?: stop(last.stops.first())) + zjazd.joinToString("") { hop(it) } +
                        " → zajezdnia" + if (last.withPassengers) " (z pasażerami)" else "",
                    Mark.Depot,
                ),
            ),
        )
    }
    // Handovers on the road; a dodatek's shifts are its peaks above.
    if (shifts.size > 1 && peaks.size == 1) section(
        "Zmiany",
        shifts.map { s ->
            Line.Item("${s.letter}  ${clock(s.start)} – ${clock(s.end)}" + s.handOver?.let { ", " + stop(s.trips.last().stops.last()) }.orEmpty(), Mark.Clock)
        },
    )
}

/**
 * The duty at a glance, above the run list, for checking it ahead of time: span and driving
 * time, a bar of the day, then [summaryLines]. Collapsed to the span and the bar when
 * [expandedByDefault] is false (today: the driver is about to drive).
 */
@Composable
fun DutySummaryCard(
    piece: DutyPiece,
    shifts: List<DutyPiece>,
    ownLine: String,
    stopName: (String?) -> String,
    expandedByDefault: Boolean,
) {
    var expanded by rememberSaveable(expandedByDefault) { mutableStateOf(expandedByDefault) }
    Card(
        Modifier.fillMaxWidth().clickable { expanded = !expanded },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(spanText(piece), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val style = MaterialTheme.typography.bodySmall
                        val grey = MaterialTheme.colorScheme.onSurfaceVariant
                        Icon(Clock, contentDescription = null, Modifier.padding(end = 4.dp).size(with(LocalDensity.current) { style.lineHeight.toDp() }), tint = grey)
                        Text(hoursText(piece), style = style, color = grey)
                    }
                }
                Icon(
                    if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.summary_details),
                )
            }
            DayBar(piece, marks = shifts.drop(1).mapNotNull { it.takeOver })
            if (!expanded) return@Column
            // A stop's name stays on one line: "Rondo Unii Europejskiej → Os. Górczewska" may wrap at the arrow, never inside "Os. Górczewska".
            val lines = summaryLines(piece, shifts, ownLine) { stopName(it).replace(' ', '\u00A0') }
            Column {
                lines.forEachIndexed { i, line ->
                    // A heading sits right on its items and well clear of the section above, so each section reads as one block.
                    val previous = lines.getOrNull(i - 1)
                    val top = Modifier.padding(
                        top = when {
                            previous == null -> 4.dp
                            line is Line.Item -> if (previous is Line.Heading) 2.dp else 6.dp
                            line is Line.Heading && previous is Line.Title -> 4.dp
                            else -> 12.dp
                        },
                    )
                    when (line) {
                        is Line.Title -> Text(line.text, top, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        is Line.Heading -> Text(line.text, top, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        is Line.Item -> ItemText(line, top)
                    }
                }
            }
        }
    }
}

/** [ArrowRight] and [ArrowLeftRight] in place of the glyphs, in the accent colour, one text slot wide. */
private val arrows = mapOf("→" to ArrowRight, "↔" to ArrowLeftRight).mapValues { (_, icon) ->
    InlineTextContent(Placeholder(1.4.em, 1.em, PlaceholderVerticalAlign.TextCenter)) {
        Icon(icon, contentDescription = null, Modifier.fillMaxSize(), tint = MaterialTheme.colorScheme.primary)
    }
}

private val marks = mapOf(Mark.Depot to Depot, Mark.Loop to Loop, Mark.Route to Route, Mark.Handover to Handover, Mark.Clock to Clock)

/** The item's [Mark] where a bullet would be, level with its first line, then the text. */
@Composable
private fun ItemText(item: Line.Item, modifier: Modifier) = Row(modifier) {
    val style = LocalTextStyle.current
    val line = with(LocalDensity.current) { style.lineHeight.toDp() }
    Icon(
        marks.getValue(item.mark),
        contentDescription = null,
        modifier = Modifier.padding(end = 8.dp).size(line),
        tint = MaterialTheme.colorScheme.primary,
    )
    Text(
        buildAnnotatedString {
            // An arrow stays on the line of the stop it points to: "… Europejskiej / → zajezdnia".
            item.text.replace("→ ", "→\u00A0").replace("↔ ", "↔\u00A0").forEach { c ->
                if (c.toString() in arrows) appendInlineContent(c.toString(), c.toString()) else append(c)
            }
        },
        inlineContent = arrows,
    )
}

/**
 * The piece's day as a bar from start to end: each run a block (depot runs lighter), layovers in the
 * break green to scale and always visible, so the runs can be counted and a dodatek's midday gap or a
 * long layover stands out at a glance. [marks]: the handovers between shifts.
 */
@Composable
private fun DayBar(piece: DutyPiece, marks: List<String>) {
    val work = MaterialTheme.colorScheme.primary
    val mark = MaterialTheme.colorScheme.error
    val pause = breakColors().first         // the gaps are breaks, coloured as in the list below
    val start = hhmmToMinutes(piece.start)
    val total = (hhmmToMinutes(piece.end) - start).coerceAtLeast(1).toFloat()
    Canvas(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp))) {
        fun x(hhmm: String) = (hhmmToMinutes(hhmm) - start) / total * size.width
        drawRect(pause)
        val half = 1.dp.toPx()                  // a 1-min turnaround still shows as a 2 dp gap
        piece.trips.forEach { t ->
            val a = x(t.departure ?: return@forEach) + half
            val b = x(t.arrival ?: return@forEach) - half
            if (b > a) drawRect(if (t.isDepotMove) work.copy(alpha = 0.4f) else work, Offset(a, 0f), Size(b - a, size.height))
        }
        val w = 3.dp.toPx()
        marks.forEach { drawRect(mark, Offset(x(it) - w / 2, 0f), Size(w, size.height)) }
    }
}
