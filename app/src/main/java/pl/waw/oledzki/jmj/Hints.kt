// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONArray
import org.json.JSONObject

/**
 * A card shown near certain stops: where the line stands at its terminus, where a bus lane starts. Comes
 * ready drawn from hints/ (see its README): the app knows when to show one, not what it's about, so new
 * kinds of hints need no app update.
 */
class Hint(
    val from: String?,          // between this stop and [to]; null: on trips that end at [to]
    val to: String,
    val lines: Set<String>?,    // null: every line
    val title: String,
    val height: Int,            // of the drawing, HINT_WIDTH wide; 0 if it's just the title
    val drawing: List<HintItem>,
)

sealed interface HintItem
class HintPath(val nodes: List<PathNode>, val fill: String?, val stroke: String?, val width: Float, val dash: FloatArray?) : HintItem
class HintText(val text: String, val x: Float, val y: Float, val size: Float, val color: String, val bold: Boolean, val angle: Float) : HintItem
class HintGroup(val clip: List<PathNode>, val items: List<HintItem>) : HintItem

private const val HINT_WIDTH = 336
// The newest format this app can show; hints that need a newer one ("min") are left out.
private const val HINT_FORMAT = 1
private const val HINTS_TTL_MS = 60L * 60 * 1000

/** The hints, cached like the timetable, so they show without a network too. */
fun hintsFlow(context: Context): Flow<List<Hint>> = flow {
    val cache = context.cacheDir.resolve("hints.json")
    val fresh = cache.exists() && System.currentTimeMillis() - cache.lastModified() < HINTS_TTL_MS
    emitCachedThenRefreshed(cache, "$DATA_BASE_URL/hints/hints.json", fresh) { parseHints(it.readText()) }
}.flowOn(Dispatchers.IO)

/** A hint this app can't read, or made for a newer one, is left out without losing the others. */
internal fun parseHints(json: String): List<Hint> {
    val hints = JSONObject(json).getJSONArray("hints")
    return (0 until hints.length()).mapNotNull { i ->
        runCatching { hints.getJSONObject(i).takeIf { it.getInt("min") <= HINT_FORMAT }?.let(::parseHint) }.getOrNull()
    }
}

private fun parseHint(o: JSONObject) = Hint(
    from = if (o.has("from")) o.getString("from") else null,
    to = o.getString("to"),
    lines = o.optJSONArray("lines")?.let { a -> List(a.length()) { a.getString(it) }.toSet() },
    title = o.getString("title"),
    height = o.optInt("height"),
    drawing = o.optJSONArray("items")?.let(::parseItems).orEmpty(),
)

private fun parseItems(a: JSONArray): List<HintItem> = List(a.length()) { i ->
    val o = a.getJSONObject(i)
    fun float(name: String) = o.optDouble(name, 0.0).toFloat()
    fun color(name: String) = if (o.has(name)) o.getString(name) else null
    when {
        o.has("clip") -> HintGroup(pathNodes(o.getString("clip")), parseItems(o.getJSONArray("items")))
        o.has("text") -> HintText(
            o.getString("text"), float("x"), float("y"), float("size"), o.getString("color"), o.optBoolean("bold"), float("angle"),
        )
        else -> HintPath(
            pathNodes(o.getString("d")), color("fill"), color("stroke"), float("width"),
            o.optJSONArray("dash")?.let { d -> FloatArray(d.length()) { d.getDouble(it).toFloat() } },
        )
    }
}

private fun pathNodes(d: String) = PathParser().parsePathString(d).toNodes()

/**
 * The hint for a bus of [line] on a trip over [stopIds], with stop [next] ahead. One between two stops
 * shows between them. One for the terminus shows from the last stop of another name on ([terminusStart],
 * see [finalClusterStart]): Bokserska 04 is half a minute before the trip's end at Bokserska 71. But only
 * [nearTerminus]: that stop may be kilometres back, or the depot.
 */
internal fun List<Hint>.at(
    line: String, stopIds: List<String>, next: Int, terminusStart: Int, nearTerminus: Boolean,
): Hint? = firstOrNull { h ->
    (h.lines == null || line in h.lines) &&
        if (h.from != null) next > 0 && stopIds[next - 1] == h.from && stopIds[next] == h.to
        else nearTerminus && next >= terminusStart && stopIds.last() == h.to
}

/** The colours a drawing can name, (light, dark); hints/preview.py has the same. It can also use "#RRGGBB". */
private val HintColors = listOf(
    mapOf(
        "route" to Color(0xFF6A1B9A), "onRoute" to Color(0xFFFFFFFF), "lane" to Color(0xFFF2A900), "road" to Color(0xFFC1C7CE),
        "ink" to Color(0xFF191C1E), "muted" to Color(0xFF71787E), "paper" to Color(0xFFF8F9FB), "glass" to Color(0x66C1C7CE),
    ),
    mapOf(
        "route" to Color(0xFFC27CFF), "onRoute" to Color(0xFF191C1E), "lane" to Color(0xFFF2A900), "road" to Color(0xFF41484F),
        "ink" to Color(0xFFE1E2E4), "muted" to Color(0xFF8B9198), "paper" to Color(0xFF111416), "glass" to Color(0x66C1C7CE),
    ),
)

private fun hintColor(name: String, palette: Map<String, Color>): Color =
    palette[name] ?: runCatching { Color(android.graphics.Color.parseColor(name)) }.getOrDefault(palette.getValue("ink"))

/** The hint's card: what to do, and the drawing of where. */
@Composable
fun HintCard(hint: Hint, modifier: Modifier = Modifier) {
    val palette = HintColors[if (isSystemInDarkTheme()) 1 else 0]
    val texts = rememberTextMeasurer()
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = modifier) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(hint.title, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleLarge)
            if (hint.height > 0) {
                val drawing = remember(hint) { hint.drawing.map(::Drawn) }
                Canvas(Modifier.widthIn(max = 420.dp).aspectRatio(HINT_WIDTH / hint.height.toFloat())) {
                    scale(size.width / HINT_WIDTH, pivot = Offset.Zero) { drawing.forEach { draw(it, palette, texts) } }
                }
            }
        }
    }
}

/** An item with its path built once, not on every redraw. */
private class Drawn(val item: HintItem) {
    val path = when (item) { is HintPath -> item.nodes.toPath(); is HintGroup -> item.clip.toPath(); is HintText -> null }
    val items = (item as? HintGroup)?.items?.map(::Drawn).orEmpty()
}

private fun DrawScope.draw(drawn: Drawn, palette: Map<String, Color>, texts: TextMeasurer) {
    when (val item = drawn.item) {
        is HintGroup -> clipPath(drawn.path!!) { drawn.items.forEach { draw(it, palette, texts) } }
        is HintPath -> {
            item.fill?.let { drawPath(drawn.path!!, hintColor(it, palette)) }
            item.stroke?.let {
                val dash = item.dash?.let(PathEffect::dashPathEffect)
                val cap = if (dash == null) StrokeCap.Round else StrokeCap.Butt
                drawPath(drawn.path!!, hintColor(it, palette), style = Stroke(item.width, cap = cap, join = StrokeJoin.Round, pathEffect = dash))
            }
        }
        is HintText -> {
            // Sized in the drawing's own units, so the system's font size can't push it out of its place.
            val style = TextStyle(hintColor(item.color, palette), item.size.toSp(), if (item.bold) FontWeight.Bold else FontWeight.Normal)
            val text = texts.measure(item.text, style, softWrap = false)
            rotate(item.angle, Offset(item.x, item.y)) {
                drawText(text, topLeft = Offset(item.x - text.size.width / 2f, item.y - text.firstBaseline))
            }
        }
    }
}
