// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/*
 * One palette for the whole app, from the logo: dark slate and bus yellow. Each colour means one thing everywhere:
 *   primary (slate)     what to tap: buttons, the selected tab, links, icons
 *   secondary (yellow)  "this one": the run in progress, selected chips, a duty for another day, NŻ, search hits
 *   tertiary (green)    good news: a break, ahead of the timetable (there as AheadColor)
 *   error (red)         something's wrong, or late (there as LateColor). Red is kept for that alone (the map's
 *                       route is violet), never for chrome, so it never reads as an alarm where there is none.
 * Surfaces are neutral slate too, so a colour on screen always means one of the above.
 */
private val Light = lightColorScheme(
    primary = Color(0xFF24292E), onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE3EA), onPrimaryContainer = Color(0xFF191C1E),
    secondary = Color(0xFF7C5800), onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFD66B), onSecondaryContainer = Color(0xFF271900),
    tertiary = Color(0xFF1B6D35), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD3F2D9), onTertiaryContainer = Color(0xFF00391A),
    // Solid, not M3's salmon tint: errorContainer is only the problem strips (GPS off, offline), and they should look it.
    errorContainer = Color(0xFFBA1A1A), onErrorContainer = Color.White,
    background = Color(0xFFF8F9FB), onBackground = Color(0xFF191C1E),
    surface = Color(0xFFF8F9FB), onSurface = Color(0xFF191C1E),
    surfaceVariant = Color(0xFFDDE3EA), onSurfaceVariant = Color(0xFF41484F),
    surfaceTint = Color(0xFF24292E),
    surfaceBright = Color(0xFFF8F9FB), surfaceDim = Color(0xFFD8DADC),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF2F3F5),
    surfaceContainer = Color(0xFFECEEF0), surfaceContainerHigh = Color(0xFFE6E8EA),
    surfaceContainerHighest = Color(0xFFE1E2E4),
    inverseSurface = Color(0xFF2E3133), inverseOnSurface = Color(0xFFEFF1F3), inversePrimary = Color(0xFFC1C7CE),
    outline = Color(0xFF71787E), outlineVariant = Color(0xFFC1C7CE),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFDDE3EA), onPrimary = Color(0xFF191C1E),
    primaryContainer = Color(0xFF41484F), onPrimaryContainer = Color(0xFFE1E2E4),
    secondary = Color(0xFFFABD00), onSecondary = Color(0xFF422C00),
    secondaryContainer = Color(0xFF5E4200), onSecondaryContainer = Color(0xFFFFDF9E),
    tertiary = Color(0xFF66D98A), onTertiary = Color(0xFF003914),
    tertiaryContainer = Color(0xFF1E4D2B), onTertiaryContainer = Color(0xFFC8EBD1),
    error = Color(0xFFFF5252),   // brighter than M3's pink, so it reads at a glance
    errorContainer = Color(0xFF93000A), onErrorContainer = Color.White,
    background = Color(0xFF111416), onBackground = Color(0xFFE1E2E4),
    surface = Color(0xFF111416), onSurface = Color(0xFFE1E2E4),
    surfaceVariant = Color(0xFF41484F), onSurfaceVariant = Color(0xFFC1C7CE),
    surfaceTint = Color(0xFFDDE3EA),
    surfaceBright = Color(0xFF37393C), surfaceDim = Color(0xFF111416),
    surfaceContainerLowest = Color(0xFF0C0F11), surfaceContainerLow = Color(0xFF191C1E),
    surfaceContainer = Color(0xFF1D2022), surfaceContainerHigh = Color(0xFF272A2C),
    surfaceContainerHighest = Color(0xFF323537),
    inverseSurface = Color(0xFFE1E2E4), inverseOnSurface = Color(0xFF2E3133), inversePrimary = Color(0xFF24292E),
    outline = Color(0xFF8B9198), outlineVariant = Color(0xFF41484F),
)

/** The ± deviation's background, under white text: the same strong green and red in both themes. */
val AheadColor = Color(0xFF2E7D32)
val LateColor = Color(0xFFC62828)

/** Cards, chips, fields and big buttons all share the card's corners. */
private val Corners = RoundedCornerShape(12.dp)
private val AppShapes = Shapes(extraSmall = Corners, small = Corners, medium = Corners)

/*
 * Four text levels, each M3 role used for one thing only:
 *   value  titleLarge, bold   what the driver looks for: line and brigade numbers, run times, the duty's span,
 *                             the next stop, the big button
 *   title  titleMedium        a section's heading
 *   body   bodyLarge          names, stops, messages (Text's default)
 *   meta   bodyMedium, muted  labels, captions, tags, hours
 * Two exceptions: the ± deviation over the map, bigger still, as it's read at a glance while driving; and a run's
 * arrival time, value-sized but regular and muted, so the departure beside it stands out.
 */
private val AppTypography = Typography().run { copy(titleLarge = titleLarge.copy(fontWeight = FontWeight.Bold)) }

@Composable
fun JmjTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = if (isSystemInDarkTheme()) Dark else Light,
    shapes = AppShapes,
    typography = AppTypography,
    content = content,
)

/** The screen's one main action, full width and tall enough for a gloved thumb. */
@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, modifier.fillMaxWidth().height(80.dp), enabled, shape = MaterialTheme.shapes.medium) {
        Text(text, style = MaterialTheme.typography.titleLarge)
    }

/** The meta level's colour, for labels and captions. */
val muted @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant

/** Padding around a screen's content, and the gap between its cards. */
val ScreenPadding = 16.dp
val CardGap = 8.dp

/**
 * A full-width strip above a screen's content (update offer, another day's duty, a map problem): at least
 * TextButton's 48dp touch target tall, so it keeps its height with or without the action; long text wraps once.
 */
@Composable
fun Strip(
    text: String,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    bold: Boolean = false,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Surface(color = color, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = ScreenPadding, end = 8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text, Modifier.weight(1f).padding(vertical = 4.dp),
                fontWeight = if (bold) FontWeight.Bold else null, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            // The action in the strip's own text colour: readable on any strip, red included.
            if (action != null) TextButton(onClick = onAction, colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current)) {
                Text(action, maxLines = 1, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** A section's heading inside a screen's list ("Wybierz brygadę", "Wybierz kurs"). */
@Composable
fun SectionTitle(text: String) =
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))

/** Something in the middle of an otherwise empty screen: a spinner, a hint, what went wrong. */
@Composable
fun Centered(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize().padding(ScreenPadding), contentAlignment = Alignment.Center) { content() }
}

/** A message for [Centered]: the screen's body text, centred, muted. */
@Composable
fun CenteredText(text: String) = Text(text, color = muted, textAlign = TextAlign.Center)
