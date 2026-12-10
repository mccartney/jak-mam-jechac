// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** How much of each basemap colour's saturation is kept. */
private const val MAP_SATURATION = 0.3

// A whole JSON string that is a colour: "#rgb", "#rrggbb", "#rrggbbaa", "rgb(…)", "rgba(…)", "hsl(…)", "hsla(…)".
private val COLOR = Regex(""""(#[0-9a-fA-F]{3}|#[0-9a-fA-F]{6}|#[0-9a-fA-F]{8}|(?:rgb|hsl)a?\([^)"]*\))"""")

/**
 * The basemap style [json] in the app's quiet palette: every colour keeps its hue and lightness, so roads,
 * parks and water still read as such, but loses most of its saturation. The map then looks like the rest
 * of the app, neutral with colour only where it means something, and the route, the terminus and the
 * puck (drawn by us, not in the style) are what stands out.
 */
internal fun mutedStyle(json: String, keep: Double = MAP_SATURATION): String =
    COLOR.replace(json) { m -> parseColor(m.groupValues[1])?.let { (h, s, l, a) -> "\"${hsla(h, s * keep, l, a)}\"" } ?: m.value }

/** h in degrees, s and l in 0..1, alpha in 0..1; null for a colour it can't read (left as it is). */
private fun parseColor(c: String): List<Double>? = runCatching {
    if (c.startsWith("#")) {
        val hex = if (c.length == 4) c.drop(1).map { "$it$it" }.joinToString("") else c.drop(1)
        val v = hex.chunked(2).map { it.toInt(16) / 255.0 }
        rgbToHsl(v[0], v[1], v[2]) + (v.getOrNull(3) ?: 1.0)
    } else {
        val args = c.substringAfter('(').substringBefore(')').split(',').map { it.trim() }
        val n = args.map { it.removeSuffix("%").toDouble() }
        val alpha = n.getOrNull(3) ?: 1.0
        if (c.startsWith("hsl")) listOf(n[0], n[1] / 100, n[2] / 100, alpha)
        else rgbToHsl(n[0] / 255, n[1] / 255, n[2] / 255) + alpha
    }
}.getOrNull()

private fun rgbToHsl(r: Double, g: Double, b: Double): List<Double> {
    val hi = max(r, max(g, b)); val lo = min(r, min(g, b)); val d = hi - lo
    val l = (hi + lo) / 2
    if (d == 0.0) return listOf(0.0, 0.0, l)
    val s = d / (1 - abs(2 * l - 1))
    val h = when (hi) {
        r -> 60 * (((g - b) / d).mod(6.0))
        g -> 60 * ((b - r) / d + 2)
        else -> 60 * ((r - g) / d + 4)
    }
    return listOf(h, s, l)
}

private fun hsla(h: Double, s: Double, l: Double, a: Double) =
    String.format(Locale.ROOT, "hsla(%.1f, %.1f%%, %.1f%%, %.3f)", h, s * 100, l * 100, a)
