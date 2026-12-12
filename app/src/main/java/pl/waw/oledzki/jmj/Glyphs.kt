package pl.waw.oledzki.jmj

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/*
 * Small line drawings that sit in the text: a thin stroke with round ends, close to the weight of
 * body text, tinted by the caller. Arrows rather than the → and ↔ glyphs, which come out tiny or
 * off-level in OEM fonts; marks in place of bullet points, next to the words, never instead of them.
 */

private fun glyph(name: String, width: Float, height: Float, draw: PathBuilder.() -> Unit) =
    ImageVector.Builder(name, width.dp, height.dp, width, height).path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.8f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = draw,
    ).build()

/** 1.4 : 1, like the text slot it sits in. */
private fun arrow(name: String, back: PathBuilder.() -> Unit) = glyph(name, 28f, 20f) {
    moveTo(3f, 10f); horizontalLineTo(25f)
    moveTo(19.5f, 4.5f); lineTo(25f, 10f); lineTo(19.5f, 15.5f)
    back()
}

val ArrowRight = arrow("ArrowRight") {}

val ArrowLeftRight = arrow("ArrowLeftRight") {
    moveTo(8.5f, 4.5f); lineTo(3f, 10f); lineTo(8.5f, 15.5f)
}

/** The zajezdnia: a barn, gable roof and a big door. */
val Depot = glyph("Depot", 24f, 24f) {
    moveTo(3f, 10.5f); lineTo(12f, 4f); lineTo(21f, 10.5f)
    moveTo(5f, 9f); verticalLineTo(20f); horizontalLineTo(19f); verticalLineTo(9f)
    moveTo(8.5f, 20f); verticalLineTo(13.5f); horizontalLineTo(15.5f); verticalLineTo(20f)
}

/** A kółko: round and back where it started. */
val Loop = glyph("Loop", 24f, 24f) {
    moveTo(19f, 12f); arcTo(7f, 7f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 16.95f, y1 = 7.05f)
    moveTo(12.95f, 7.05f); horizontalLineTo(16.95f); verticalLineTo(3.05f)
}

/** A run that makes no kółko: from one stop to another. */
val Route = glyph("Route", 24f, 24f) {
    moveTo(7f, 12f); arcTo(2f, 2f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 7f, y1 = 11.99f)
    moveTo(21f, 12f); arcTo(2f, 2f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 21f, y1 = 11.99f)
    moveTo(7f, 12f); horizontalLineTo(17f)
}

/** A shift handed over on the road: ⇄. */
val Handover = glyph("Handover", 24f, 24f) {
    moveTo(4f, 9f); horizontalLineTo(19f); moveTo(15f, 5f); lineTo(19f, 9f); lineTo(15f, 13f)
    moveTo(20f, 15f); horizontalLineTo(5f); moveTo(9f, 11f); lineTo(5f, 15f); lineTo(9f, 19f)
}

/** A shift's hours. */
val Clock = glyph("Clock", 24f, 24f) {
    moveTo(20f, 12f); arcTo(8f, 8f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 20f, y1 = 11.99f)
    moveTo(12f, 7.5f); verticalLineTo(12f); lineTo(15f, 14f)
}

/** A break: a cup of coffee, steaming. */
val Coffee = glyph("Coffee", 24f, 24f) {
    moveTo(4.5f, 10f); horizontalLineTo(16.5f); verticalLineTo(15f)
    arcTo(4f, 4f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 12.5f, y1 = 19f); horizontalLineTo(8.5f)
    arcTo(4f, 4f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 4.5f, y1 = 15f); close()
    moveTo(16.5f, 11f); horizontalLineTo(17.5f)
    arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 17.5f, y1 = 15f); horizontalLineTo(16.5f)
    moveTo(8.5f, 4f); verticalLineTo(7f); moveTo(12.5f, 4f); verticalLineTo(7f)
}
