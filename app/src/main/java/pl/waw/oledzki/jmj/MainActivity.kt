// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.LeadingIconTab
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The three always-visible destinations: duty → run → map. */
private enum class Dest(val labelRes: Int, val iconRes: Int) {
    SLUZBA(R.string.tab_sluzba, R.drawable.ic_tab_badge),
    KURS(R.string.tab_kurs, R.drawable.ic_tab_route),
    MAPA(R.string.tab_mapa, R.drawable.ic_tab_navigation),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Edge-to-edge is mandatory from targetSdk 35; Scaffold pads for the bars and, in landscape, the
        // camera cutout (safeDrawing; its default systemBars leaves the cutout uncovered). The UI, map
        // and bar icons all follow the system light/dark setting; there's no in-app toggle.
        val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Scaffold(Modifier.fillMaxSize(), contentWindowInsets = WindowInsets.safeDrawing) { padding ->
                    // Saveable, so a rotation or the system killing the app mid-route doesn't
                    // drop the driver back on the first tab with the duty and run forgotten.
                    var dest by rememberSaveable { mutableStateOf(Dest.SLUZBA) }
                    // A duty confirmed within the last 12h (a shift's worth) is still the duty on a fresh start.
                    val context = LocalContext.current
                    var selection by rememberSaveable { mutableStateOf(loadSelection(context)) }
                    // The active run (its index in the whole day) and the runs of the duty or of the
                    // picked shift, shown on the Kurs tab as "N/M". activeLeg auto-advances from the
                    // map at each terminus, within those runs.
                    var activeLeg by rememberSaveable { mutableStateOf<Int?>(null) }
                    var legFirst by rememberSaveable { mutableIntStateOf(0) }
                    var legCount by rememberSaveable { mutableStateOf<Int?>(null) }
                    // While the duty is being re-picked ("zmień", another date), the tabs show their names
                    // again. Back (undo) or leaving the duty tab brings the old duty and run back unchanged,
                    // unless just the date changed (redated): then leaving takes the duty on the new date.
                    var changing by rememberSaveable { mutableStateOf(false) }
                    var redated by rememberSaveable { mutableStateOf<BrigadeSelection?>(null) }
                    // A newly confirmed duty is remembered for the next 12h; a different one resets the run.
                    fun pick(it: BrigadeSelection) {
                        saveSelection(context, it)
                        if (it != selection) { activeLeg = null; legCount = null }
                        selection = it; changing = false
                    }
                    // Back walks the flow leftwards (map → run → duty) and exits only from the first tab.
                    // Screens claim Back first for their own undo (e.g. "zmień" on the duty tab), so that
                    // is undone before Back can leave the app.
                    BackHandler(enabled = dest != Dest.SLUZBA) { dest = Dest.entries[dest.ordinal - 1] }

                    // Bumped by pull-to-refresh on the duty tab to ask Play for an update again.
                    var updateChecks by rememberSaveable { mutableIntStateOf(0) }

                    Column(Modifier.padding(padding)) {
                        UpdateBanner(updateChecks)
                        WelcomeGate {
                            val sel = selection.takeUnless { changing }
                            val leg = activeLeg.takeUnless { changing }
                            val count = legCount
                            PrimaryTabRow(selectedTabIndex = dest.ordinal) {
                                Dest.entries.forEach { d ->
                                    // Once picked, a tab shows its value ("504/010A", "3/7") instead of its
                                    // name; the icon says which is which, and the bare value fits narrow phones.
                                    val label = when {
                                        d == Dest.SLUZBA && sel != null -> sel.label
                                        d == Dest.KURS && leg != null && count != null -> "${leg - legFirst + 1}/$count"
                                        else -> stringResource(d.labelRes)
                                    }
                                    // Icon inline with the label keeps the row 48dp tall (a stacked Tab is 72dp).
                                    LeadingIconTab(
                                        selected = dest == d,
                                        // Leaving the duty tab takes a new date or abandons any other re-pick
                                        // (the form starts as the confirmed duty on return).
                                        onClick = {
                                            if (d != dest) { redated?.let(::pick); changing = false; redated = null }
                                            dest = d
                                        },
                                        text = { Text(label) },
                                        icon = { Icon(painterResource(d.iconRes), contentDescription = null) },
                                    )
                                }
                            }
                            // The duty tab marks its date field instead (see DateField).
                            if (dest != Dest.SLUZBA) sel?.let { OtherDayBar(it.date) }
                            Box(Modifier.fillMaxSize()) {
                                when (dest) {
                                    // Picking a duty jumps to the run picker, resetting the run if the duty changed.
                                    Dest.SLUZBA -> BrigadeSelectScreen(
                                        selection,
                                        onChanging = { c, r -> changing = c; redated = r },
                                        onRefresh = { updateChecks++ },
                                    ) { pick(it); redated = null; dest = Dest.KURS }
                                    Dest.KURS -> if (sel != null)
                                        SegmentSelectScreen(sel) { index, legs ->
                                            activeLeg = index; legFirst = legs.first; legCount = legs.count(); dest = Dest.MAPA
                                        }
                                    else Hint(R.string.hint_pick_sluzba)
                                    Dest.MAPA -> if (sel != null && leg != null)
                                        MapScreen(sel, leg, lastLeg = count?.let { legFirst + it - 1 } ?: Int.MAX_VALUE, onLegChange = { activeLeg = it })
                                    else Hint(R.string.hint_pick_kurs)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Days from today to the duty's [date], or null when it's the duty being driven now: today's, or
 * yesterday's in the small hours, when a duty running past midnight still belongs to it.
 */
internal fun otherDay(date: LocalDate, now: LocalDateTime = LocalDateTime.now()): Long? {
    val days = ChronoUnit.DAYS.between(now.toLocalDate(), date)
    return days.takeUnless { it == 0L || it == -1L && now.hour < NIGHT_END_HOUR }
}

/** Duties end by then (night lines run until about 5:00); before it, yesterday's duty may still be on. */
private const val NIGHT_END_HOUR = 6

/** "Dziś", "Jutro", "Pojutrze", "Wczoraj" or else the weekday, for [date]. */
@Composable
internal fun dayName(date: LocalDate): String = when (ChronoUnit.DAYS.between(LocalDate.now(), date)) {
    0L -> stringResource(R.string.day_today)
    1L -> stringResource(R.string.day_tomorrow)
    2L -> stringResource(R.string.day_after_tomorrow)
    -1L -> stringResource(R.string.day_yesterday)
    else -> date.dayOfWeek.getDisplayName(TextStyle.FULL_STANDALONE, Locale.forLanguageTag("pl")).replaceFirstChar { it.uppercase() }
}

/** An orange "Jutro (2026-12-10)" under the tabs, so a duty looked up ahead isn't taken for today's. */
@Composable
private fun OtherDayBar(date: LocalDate) {
    otherDay(date) ?: return
    val name = dayName(date)
    val dark = isSystemInDarkTheme()
    Surface(
        color = if (dark) ComposeColor(0xFF8A4B00) else ComposeColor(0xFFFFB74D),
        contentColor = if (dark) ComposeColor(0xFFFFDCBE) else ComposeColor(0xFF3A1D00),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("$name ($date)", Modifier.padding(vertical = 6.dp), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Hint(textRes: Int) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(painterResource(R.drawable.ic_logo), contentDescription = null, Modifier.width(140.dp))
        Text(stringResource(textRes), style = MaterialTheme.typography.bodyLarge)
    }
}
