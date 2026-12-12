// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import androidx.compose.material3.CardDefaults
import androidx.compose.foundation.layout.RowScope
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Lets the driver pick date → line → brigade before the map opens. The date is the source
 * of truth (the feed's calendar gives its day-type, holidays included). Line and brigade
 * are chosen from the brigades.json index — a searchable line list, then tappable brigade chips — so there
 * is no error-prone free-text entry. A brigade split into drivers' shifts (A/B/C) then offers
 * those as chips too, the whole duty ("Całość") being the default.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrigadeSelectScreen(
    current: BrigadeSelection?,
    modifier: Modifier = Modifier,
    /** Whether the form is a re-pick of [current], and the duty it's moved to when only the date changed. */
    onChanging: (changing: Boolean, redated: BrigadeSelection?) -> Unit,
    onRefresh: () -> Unit,
    onConfirm: (BrigadeSelection) -> Unit,
) {
    val context = LocalContext.current
    // The form starts as the confirmed duty, so it always matches the tabs.
    var date by rememberSaveable { mutableStateOf(current?.date ?: LocalDate.now()) }
    // "Dziś" stays today when the day changes (the app left open, or restored, overnight), unless a duty
    // is confirmed: that one keeps its date, as a night duty runs past midnight.
    val today = currentHour().toLocalDate()
    var lastToday by rememberSaveable { mutableStateOf(today) }
    LaunchedEffect(today) {
        if (current == null && date == lastToday) date = today
        lastToday = today
    }
    var line by rememberSaveable { mutableStateOf(current?.line.orEmpty()) }
    var brigade by rememberSaveable { mutableStateOf(current?.brigade.orEmpty()) }
    var shift by rememberSaveable { mutableStateOf(current?.shift) }
    var query by rememberSaveable { mutableStateOf("") }
    // Most lines are plain numbers, so the search opens on the number pad; the button shows the current mode, a tap switches.
    var numpad by rememberSaveable { mutableStateOf(true) }
    // "zmień" stashes the line/brigade/shift it cleared, so Back can undo it until another line is picked.
    var previous by rememberSaveable { mutableStateOf<Triple<String, String, String?>?>(null) }
    BackHandler(enabled = previous != null) {
        previous?.let { (l, b, s) -> line = l; brigade = b; shift = s }
        previous = null; query = ""
    }
    var showPicker by remember { mutableStateOf(false) }
    var showAttributions by remember { mutableStateOf(false) }

    // The line/brigade index, cached on disk (see brigadesFlow).
    var index by remember { mutableStateOf<BrigadeIndex?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { brigadesFlow(context).catch { failed = true }.collect { index = it } }

    // Pull down past the top of the list to re-download the index (and check for an app update);
    // the form is left as it is.
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    fun refresh() = scope.launch {
        onRefresh()
        refreshing = true
        failed = false
        brigadesFlow(context, force = true).catch { failed = true }.collect { index = it }
        refreshing = false
    }

    val day = index?.dayType(date) ?: ServiceDay.of(date).code

    // The date's drivers' shifts, re-checked on every visit: tomorrow's appear in the afternoon.
    var shiftDay by remember { mutableStateOf<ShiftDay?>(null) }
    LaunchedEffect(date, day) { shiftDay = null; shiftDay = fetchShifts(context, date, day) }
    val listed = shiftDay?.of(line, brigade).orEmpty()
    // The listed shifts laid onto the brigade's day, offered only once they line up with the
    // timetable: null while checking, empty when they don't. Loads the line the run picker needs next anyway.
    val spans by produceState<List<DutyPiece>?>(null, listed, line, brigade, date) {
        value = null
        value = if (listed.size < 2) emptyList()
        else runCatching { fetchLine(context, line).brigadeDay(date, brigade)?.let { dutyPieces(it, listed) } }.getOrNull().orEmpty()
    }

    val loaded = index?.lines
    val selected = loaded?.firstOrNull { it.line == line }

    // A shift the (re)checked day no longer has falls back to the whole duty; one not
    // checked yet (or offline, with no shifts at hand) is kept for the run picker to check.
    val offered = spans?.mapNotNull { it.letter }.orEmpty()
    val chosen = if (shiftDay == null || spans == null) shift else shift.takeIf { it in offered }

    // Any edit away from the confirmed duty ("zmień", another date) is a re-pick until it's
    // confirmed, undone, or the tab is left; the tabs show their names meanwhile. When only the
    // date changed, to a day the brigade runs too, leaving the tab takes the new date, no "Dalej" needed.
    val draft = BrigadeSelection(line, brigade, date, shift)
    val redated = current?.takeIf { it.line == line && it.brigade == brigade && it.date != date }
        ?.takeIf { selected != null && brigade in selected.brigades(day) }
        ?.let { BrigadeSelection(line, brigade, date, chosen) }
    LaunchedEffect(draft, current, redated) { onChanging(current != null && draft != current, redated) }
    // Each shown line with where the query hit it (null when there's no query).
    val filtered = remember(loaded, query) {
        val all = loaded.orEmpty().sortedWith(lineOrder)
        val q = query.trim()
        if (q.isEmpty()) all.map { it to null } else all.mapNotNull { info -> info.match(q)?.let { info to it } }
    }

    // The whole screen is one scrollable list inside the pull-to-refresh box, so pulling
    // down from the very top (over the date field) re-downloads the index.
    Column(modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { refresh() },
            modifier = Modifier.weight(1f),
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(ScreenPadding),
                verticalArrangement = Arrangement.spacedBy(CardGap),
            ) {
                item("date") { DateRow(date, today, index, onPick = { date = it }, onCalendar = { showPicker = true }) }

                when {
                    loaded == null && !failed -> item("loading") {
                        Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    loaded == null -> item("error") {
                        Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                            CenteredText(stringResource(R.string.lines_error))
                        }
                    }
                    selected == null -> {
                        item("search") {
                            // Coming from "Zmień" the driver is about to type, so focus the field (and open the keyboard).
                            val focus = remember { FocusRequester() }
                            LaunchedEffect(Unit) { if (previous != null) focus.requestFocus() }
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                placeholder = { Text(stringResource(R.string.line_search_hint)) },
                                singleLine = true,
                                leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                                trailingIcon = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                                            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.clear_search))
                                        }
                                        TextButton(onClick = { numpad = !numpad }) { Text(if (numpad) "123" else "ABC") }
                                    }
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = if (numpad) KeyboardType.Number else KeyboardType.Text),
                                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                            )
                        }
                        items(filtered, key = { it.first.line }) { (info, hit) ->
                            LineRow(info, hit) { line = info.line; brigade = ""; shift = null; previous = null }
                        }
                    }
                    else -> {
                        fun confirm(shift: String?) = onConfirm(BrigadeSelection(line, brigade, date, shift))
                        brigadeItems(
                            info = selected,
                            day = day,
                            brigade = brigade,
                            // Tapping a brigade completes the duty, so it moves straight on to the run picker,
                            // unless it's split into shifts: then a shift chip does. "Dalej" stays for confirming
                            // a changed date (or the same duty again, keeping the run).
                            onBrigade = { b ->
                                brigade = b; shift = null
                                if (shiftDay?.of(line, b).orEmpty().size < 2) confirm(null)
                            },
                            onChangeLine = { previous = Triple(line, brigade, shift); line = ""; brigade = ""; shift = null; numpad = true },
                            onConfirm = { confirm(chosen) },
                            shiftRow = if (listed.size < 2) null else {
                                {
                                    ShiftRow(offered, chosen, spans == null, shiftDay?.isLikely(line, brigade) == true && spans?.atDepot != true) {
                                        shift = it; confirm(it)
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }

        // Required data/map credits, reachable from the very first screen: pinned under the
        // list and muted, so they're always there but don't compete with the form.
        TextButton(
            onClick = { showAttributions = true },
            colors = ButtonDefaults.textButtonColors(contentColor = muted),
            modifier = Modifier.align(Alignment.CenterHorizontally),
        ) {
            Icon(painterResource(R.drawable.ic_info), contentDescription = null, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.attributions_link), style = MaterialTheme.typography.labelMedium)
        }
    }

    if (showAttributions) {
        AttributionsDialog(feedVersion = index?.feedVersion) { showAttributions = false }
    }

    if (showPicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = remember(index) { feedDates(index) },
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    // The picker reports UTC midnight; read it back in UTC to avoid an off-by-one day.
                    pickerState.selectedDateMillis?.let {
                        date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    showPicker = false
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        ) { DatePicker(state = pickerState) }
    }
}

/** Only the dates the feed has a timetable for; any date until the index has loaded. */
@OptIn(ExperimentalMaterial3Api::class)
private fun feedDates(index: BrigadeIndex?): SelectableDates {
    val days = index?.days?.takeIf { it.isNotEmpty() } ?: return object : SelectableDates {}
    val years = days.keys.mapNotNullTo(HashSet()) { it.take(4).toIntOrNull() }
    return object : SelectableDates {
        override fun isSelectableDate(utcTimeMillis: Long) =
            Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate().toString() in days
        override fun isSelectableYear(year: Int) = year in years
    }
}

/**
 * The date as presets: "Dziś", "Jutro", "Pojutrze" — the last one taken by any other day picked from the
 * calendar button beside them. The chosen one is yellow; one the feed has no timetable for is disabled, as in the calendar.
 */
@Composable
private fun DateRow(date: LocalDate, today: LocalDate, index: BrigadeIndex?, onPick: (LocalDate) -> Unit, onCalendar: () -> Unit) {
    val presets = listOf(today, today.plusDays(1), date.takeIf { it < today || it > today.plusDays(1) } ?: today.plusDays(2))
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(CardGap)) {
        val days = index?.days.orEmpty()
        presets.forEach { d ->
            val enabled = days.isEmpty() || d.toString() in days || d == date
            // A holiday's day-type ("NdS" on a weekday), so its brigades aren't taken for the weekday's.
            val holiday = days[d.toString()]?.takeIf { it != ServiceDay.of(d).code }
            DateCard(d == date, { onPick(d) }, Modifier.weight(1f), enabled) { DateLabel(d, today, holiday) }
        }
        DateCard(false, onCalendar, Modifier.width(56.dp)) {
            Icon(painterResource(R.drawable.ic_calendar), stringResource(R.string.other_date))
        }
    }
}

@Composable
private fun DateLabel(date: LocalDate, today: LocalDate, holiday: String?) {
    // Shrinks to fit a long weekday ("Poniedziałek") in a third of the row.
    val title = MaterialTheme.typography.titleMedium
    Text(dayName(date, today), style = title, fontWeight = FontWeight.Bold, maxLines = 1, autoSize = TextAutoSize.StepBased(maxFontSize = title.fontSize))
    // The weekday, unless the line above already names it ("Środa" rather than "Jutro").
    val relative = ChronoUnit.DAYS.between(today, date) in -1L..2L
    val day = if (relative) "${SHORT_DAYS[date.dayOfWeek.ordinal]} ${date.format(DAY_MONTH)}" else date.format(DAY_MONTH)
    Text(holiday?.let { "$day · $it" } ?: day)
}

private val SHORT_DAYS = listOf("pn", "wt", "śr", "cz", "pt", "sb", "nd")
private val DAY_MONTH = DateTimeFormatter.ofPattern("dd.MM")

@Composable
private fun DateCard(selected: Boolean, onClick: () -> Unit, modifier: Modifier, enabled: Boolean = true, content: @Composable ColumnScope.() -> Unit) =
    OutlinedCard(
        onClick,
        modifier.fillMaxHeight().semantics { this.selected = selected },
        enabled = enabled,
        colors = if (selected) CardDefaults.outlinedCardColors(MaterialTheme.colorScheme.secondaryContainer) else CardDefaults.outlinedCardColors(),
    ) {
        Column(
            Modifier.fillMaxSize().padding(vertical = 10.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }

/**
 * A choice already made on this tab (the line): its label, the value big with what it means
 * beside it, and "zmień". Tapping anywhere changes it.
 */
@Composable
private fun ChoiceCard(label: String, onClick: () -> Unit, value: @Composable RowScope.() -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyMedium, color = muted)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically, content = value)
            }
            Text(stringResource(R.string.change_line), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun LineRow(info: LineInfo, hit: LineMatch?, onClick: () -> Unit) {
    // A faint tint behind the matched letters.
    val style = SpanStyle(background = MaterialTheme.colorScheme.secondaryContainer)
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(highlight(info.line, listOfNotNull(hit?.line), style), style = MaterialTheme.typography.titleLarge)
            Text(highlight(info.name, hit?.name.orEmpty(), style), Modifier.weight(1f))
        }
    }
}

/** Chosen line (tap to change), the day's brigades as chips, then the confirm button. */
private fun LazyListScope.brigadeItems(
    info: LineInfo,
    day: String,
    brigade: String,
    onBrigade: (String) -> Unit,
    onChangeLine: () -> Unit,
    onConfirm: () -> Unit,
    shiftRow: (@Composable () -> Unit)?,
) {
    val brigades = info.brigades(day).sortedWith(brigadeOrder)
    item("chosen") {
        ChoiceCard(stringResource(R.string.select_line), onChangeLine) {
            Text(info.line, style = MaterialTheme.typography.titleLarge)
            Text(info.name, Modifier.weight(1f))
        }
    }
    item("brigades") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionTitle(stringResource(R.string.select_brigade))
            if (brigades.isEmpty()) {
                Text(stringResource(R.string.no_brigades), color = muted)
            } else {
                ChipGrid(brigades, columns = null, selected = { it == brigade }, onClick = onBrigade) { Text(it, maxLines = 1) }
            }
        }
    }
    if (shiftRow != null && brigade in brigades) item("shifts") { shiftRow() }
    item("confirm") {
        BigButton(stringResource(R.string.select_confirm), Modifier.padding(top = 8.dp), enabled = brigade in brigades, onClick = onConfirm)
    }
}

/**
 * The brigade's drivers' shifts as chips, "Całość" (the whole duty, [chosen] null) first; tapping
 * one confirms. While the shifts are being checked against the timetable, a spinner; if they
 * don't line up, a note instead. [likely]: taken from the last same-day-type date, so marked.
 */
@Composable
private fun ShiftRow(offered: List<String>, chosen: String?, checking: Boolean, likely: Boolean, onShift: (String?) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle(stringResource(R.string.select_shift))
        when {
            checking -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            offered.isEmpty() -> Text(stringResource(R.string.shift_unmatched), color = muted)
            else -> {
                // All in one row: "Całość" and a few letters.
                val shifts = listOf(null) + offered
                ChipGrid(shifts, columns = shifts.size, selected = { it == chosen }, onClick = onShift) {
                    Text(it ?: stringResource(R.string.shift_whole), maxLines = 1)
                }
                if (likely) Text(stringResource(R.string.shift_likely), style = MaterialTheme.typography.bodyMedium, color = muted)
            }
        }
    }
}

/**
 * Chips in equal columns across the full width, so their edges line up with the cards and the button
 * above and below: [columns] of them, or (null) as many as fit at [CHIP_MIN_WIDTH]. 48dp tall, filling
 * the touch target FilterChip reserves anyway, with the label centred at the value level.
 */
@Composable
private fun <T> ChipGrid(
    items: List<T>,
    columns: Int?,
    selected: (T) -> Boolean,
    onClick: (T) -> Unit,
    label: @Composable (T) -> Unit,
) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val n = columns ?: ((maxWidth + CardGap) / (CHIP_MIN_WIDTH + CardGap)).toInt().coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(CardGap)) {
        items.chunked(n).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(CardGap)) {
                row.forEach { item ->
                    FilterChip(
                        selected = selected(item),
                        onClick = { onClick(item) },
                        label = {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                ProvideTextStyle(MaterialTheme.typography.titleLarge) { label(item) }
                            }
                        },
                        modifier = Modifier.weight(1f).height(48.dp),
                    )
                }
                repeat(n - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** A brigade chip's narrowest: room for "745" at the value level. */
private val CHIP_MIN_WIDTH = 64.dp

// Lines and brigades: real numbers first in numeric order (1, 2, … 10, …), then any
// alphanumeric ids (e.g. "M1", zero-padded depot brigades) after, alphabetically.
internal val lineOrder =
    compareBy<LineInfo>({ it.line.toIntOrNull() == null }, { it.line.toIntOrNull() ?: 0 }, { it.line })
// Search folds case and Polish letters ("bialo" finds "Biało"), char for char, so indices
// in the folded text are indices in the original (used to highlight the hit).
private const val PL = "ąćęłńóśźż"
private const val ASCII = "acelnoszz"
private fun Char.fold() = lowercaseChar().let { c -> PL.indexOf(c).let { if (it < 0) c else ASCII[it] } }
private fun String.fold() = String(CharArray(length) { this[it].fold() })
private fun Char.isGap() = this == '-' || isWhitespace()
private fun String.bare() = filterNot { it.isGap() }
private val SPACES = Regex("[\\s\\p{Z}]+")   // runs of isWhitespace() chars, incl. no-break space

/** Where a query hit: the matched part of the line number and/or each matched part of the name. */
internal data class LineMatch(val line: IntRange?, val name: List<IntRange>)

// Abbreviations used in the names (folded), each with the full words it stands for, so
// "plac" finds "Pl." and "dworzec" finds "Dw.".
private val ABBREVIATIONS = mapOf(
    "pl." to listOf("plac"),
    "al." to listOf("aleja", "aleje", "alei"),
    "dw." to listOf("dworzec"),
    "os." to listOf("osiedle"),
    "cm." to listOf("cmentarz"),
    "pld." to listOf("poludnie", "poludniowy", "poludniowa"),
    "pln." to listOf("polnoc", "polnocny", "polnocna"),
    "gl." to listOf("glowny", "glowna"),
    "zach." to listOf("zachod", "zachodni", "zachodnia"),
)

/** The first hit of query word [w] in the folded [name]: as a substring, or an abbreviation it spells out. */
private fun wordHit(name: String, w: String): IntRange? {
    name.indexOf(w).let { if (it >= 0) return it until it + w.length }
    for ((abbr, words) in ABBREVIATIONS) {
        if (words.none { it.startsWith(w) }) continue
        var at = name.indexOf(abbr)
        while (at > 0 && name[at - 1].isLetter()) at = name.indexOf(abbr, at + 1)   // whole words only
        if (at >= 0) return at until at + abbr.length
    }
    return null
}

/**
 * Line numbers match by prefix ignoring dashes and spaces, so "l3" or "l 3" finds "L-3".
 * Names match when every word of the query is found in them, in any order ("pl trz" finds
 * "Pl. Trzech Krzyży"), a word also finding an abbreviation it spells out ("plac" finds "Pl.").
 * A word the name lacks may instead be the line number, so "108 stegny" finds 108 to Stegny.
 * Null when nothing matches.
 */
internal fun LineInfo.match(query: String): LineMatch? {
    val q = query.fold()
    val lineHit = lineHit(q)
    val folded = name.fold()
    var wordLineHit: IntRange? = null
    val nameHits = mutableListOf<IntRange>()
    for (w in q.split(SPACES).filter { it.isNotEmpty() }) {
        val hit = wordHit(folded, w)
        if (hit != null) nameHits += hit
        else wordLineHit = lineHit(w) ?: return lineHit?.let { LineMatch(it, emptyList()) }
    }
    val line = lineHit ?: wordLineHit
    return if (line == null && nameHits.isEmpty()) null else LineMatch(line, nameHits)
}

/** The part of the line number that folded query [q] is a prefix of, ignoring gaps; null if it isn't one. */
private fun LineInfo.lineHit(q: String): IntRange? {
    val bare = q.bare()
    if (bare.isEmpty() || !line.fold().bare().startsWith(bare)) return null
    var n = 0   // the hit runs up to the original char that completes the bare prefix
    return 0..line.indexOfFirst { !it.isGap() && ++n == bare.length }
}
internal fun LineInfo.matches(query: String) = match(query) != null

/** [text] with each of [hits] given [style]. */
private fun highlight(text: String, hits: List<IntRange>, style: SpanStyle) = buildAnnotatedString {
    append(text)
    hits.forEach { addStyle(style, it.first, it.last + 1) }
}
internal val brigadeOrder =
    compareBy<String>({ it.toIntOrNull() == null }, { it.toIntOrNull() ?: 0 }, { it })

/** The last confirmed selection, persisted so the form survives restarts within a shift. */
private const val SELECTION_PREFS = "sluzba"
private const val KEY_DATE = "date"
private const val KEY_LINE = "line"
private const val KEY_BRIGADE = "brigade"
private const val KEY_SHIFT = "shift"   // absent for the whole duty (and in selections saved before shifts)
private const val KEY_SAVED_AT = "savedAt"
private const val REMEMBER_MS = 12L * 60 * 60 * 1000   // 12h: roughly one shift

internal fun saveSelection(context: Context, selection: BrigadeSelection) {
    context.getSharedPreferences(SELECTION_PREFS, Context.MODE_PRIVATE).edit()
        .putString(KEY_DATE, selection.date.toString())
        .putString(KEY_LINE, selection.line)
        .putString(KEY_BRIGADE, selection.brigade)
        .putString(KEY_SHIFT, selection.shift)   // null removes it
        .putLong(KEY_SAVED_AT, System.currentTimeMillis())
        .apply()
}

/** The persisted selection, or null if there is none or it's older than [REMEMBER_MS]. */
internal fun loadSelection(context: Context): BrigadeSelection? {
    val prefs = context.getSharedPreferences(SELECTION_PREFS, Context.MODE_PRIVATE)
    val savedAt = prefs.getLong(KEY_SAVED_AT, 0L)
    if (!isRemembered(savedAt, System.currentTimeMillis())) return null
    val date = prefs.getString(KEY_DATE, null) ?: return null
    return BrigadeSelection(
        line = prefs.getString(KEY_LINE, "").orEmpty(),
        brigade = prefs.getString(KEY_BRIGADE, "").orEmpty(),
        date = LocalDate.parse(date),
        shift = prefs.getString(KEY_SHIFT, null),
    )
}

/** Whether a selection saved at [savedAt] (epoch ms, 0 = never) is still within [REMEMBER_MS] of [now]. */
internal fun isRemembered(savedAt: Long, now: Long): Boolean = savedAt != 0L && now - savedAt <= REMEMBER_MS
