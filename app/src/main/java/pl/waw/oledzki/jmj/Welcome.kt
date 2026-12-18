// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import androidx.compose.ui.text.style.TextDecoration
import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt
import androidx.core.content.edit

private const val WELCOME_PREFS = "welcome"
private const val KEY_SEEN_VERSION = "seenVersion"

/**
 * Bump to show the screen once more to everyone, existing installs included. Each install remembers the
 * highest version it dismissed; one that saw an older version gets only [NewsScreen], new installs the lot.
 */
private const val WELCOME_VERSION = 2
private const val CONTACT_EMAIL = "jakmamjechac@a.436.pl"

/**
 * Shows [WelcomeScreen] (or [NewsScreen]) instead of [content] until this install has dismissed [WELCOME_VERSION].
 * Leaving the app without tapping through shows it again next time.
 */
@Composable
fun WelcomeGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(WELCOME_PREFS, Context.MODE_PRIVATE) }
    var seen by remember { mutableIntStateOf(prefs.getInt(KEY_SEEN_VERSION, 0)) }
    val done = { prefs.edit { putInt(KEY_SEEN_VERSION, WELCOME_VERSION) }; seen = WELCOME_VERSION }
    when {
        seen >= WELCOME_VERSION -> content()
        seen == 0 -> WelcomeScreen(done)
        else -> NewsScreen(done)
    }
}

/** What the app is for and the Służba → Kurs → Mapa flow, with the start button pinned below. */
@Composable
private fun WelcomeScreen(onDone: () -> Unit) = WelcomeFrame(onDone) {
    val uri = LocalUriHandler.current
    Image(
        painterResource(R.drawable.ic_logo), contentDescription = null,
        Modifier.width(140.dp).align(Alignment.CenterHorizontally),
    )
    Text(stringResource(R.string.welcome_intro))
    Text(stringResource(R.string.welcome_how), style = MaterialTheme.typography.titleMedium)
    Step(R.drawable.ic_tab_badge, R.string.tab_sluzba, R.string.welcome_step_sluzba)
    Step(R.drawable.ic_tab_route, R.string.tab_kurs, R.string.welcome_step_kurs)
    Step(R.drawable.ic_tab_navigation, R.string.tab_mapa, R.string.welcome_step_mapa)
    Text(stringResource(R.string.news_title), style = MaterialTheme.typography.titleMedium)
    HintExamples()
    Text(stringResource(R.string.welcome_once))
    Text(
        stringResource(R.string.welcome_about),
        style = MaterialTheme.typography.bodyMedium,
        color = muted,
    )
    Text(
        CONTACT_EMAIL,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.primary,
        textDecoration = TextDecoration.Underline,
        // No mail app installed makes openUri throw; the address stays readable anyway.
        modifier = Modifier.clickable { runCatching { uri.openUri("mailto:$CONTACT_EMAIL") } },
    )
}

/**
 * For installs that saw an older [WelcomeScreen]: what's new in 1.0, under a slate banner like the logo's.
 * It doesn't scroll: the examples shrink to fit, so the button is never below the fold, on small phones too.
 */
@Composable
private fun NewsScreen(onDone: () -> Unit) = WelcomeFrame(onDone, scroll = false) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.inverseSurface, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.news_badge),
                Modifier.background(colors.secondaryContainer, CircleShape).padding(horizontal = 12.dp, vertical = 4.dp),
                color = colors.onSecondaryContainer, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
            )
            Text(stringResource(R.string.news_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.news_subtitle))
        }
    }
    HintExamples(Modifier.weight(1f))
}

@Composable
private fun WelcomeFrame(onDone: () -> Unit, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().padding(ScreenPadding)) {
        Column(
            Modifier.weight(1f).then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
        BigButton(stringResource(R.string.welcome_start), Modifier.padding(top = 16.dp), onClick = onDone)
    }
}

/**
 * Where hint cards show up, each with a real one: laid out as on the map, then shrunk into what's left of
 * [example]'s space (or just its width, when scrolling) and tilted a little, like a photo of it.
 */
@Composable
private fun HintExamples(example: Modifier = Modifier) {
    val context = LocalContext.current
    // A tram-bus lane, then a terminus, in the order of the captions.
    val examples = remember { parseHints(context.resources.openRawResource(R.raw.welcome_hints).reader().readText()) }
    val captions = listOf(R.string.news_lane, R.string.news_terminus)
    examples.zip(captions).forEachIndexed { i, (hint, caption) ->
        Column(example.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(caption), Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium)
            Shrunk(Modifier.rotate(if (i % 2 == 0) -2f else 2f)) {
                HintCard(hint, Modifier.padding(16.dp).shadow(8.dp, MaterialTheme.shapes.medium))
            }
        }
    }
}

/** Lays [content] out 336dp wide (a card's drawing, as on a phone's map), then scales it down to fit, never up. */
@Composable
private fun Shrunk(modifier: Modifier, content: @Composable () -> Unit) = Layout(content, modifier) { measurables, constraints ->
    val card = measurables.single().measure(Constraints.fixedWidth(368.dp.roundToPx()))   // 336 + the shadow's padding
    val scale = minOf(0.8f, constraints.maxWidth / card.width.toFloat(), constraints.maxHeight / card.height.toFloat())
    layout((card.width * scale).roundToInt(), (card.height * scale).roundToInt()) {
        card.placeWithLayer(0, 0) { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, 0f) }
    }
}

/** One tab of the flow: its icon and name (as on the tab row), then what to do there. */
@Composable
private fun Step(iconRes: Int, titleRes: Int, textRes: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(painterResource(iconRes), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column {
            Text(stringResource(titleRes), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(textRes))
        }
    }
}
