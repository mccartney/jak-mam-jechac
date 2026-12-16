// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import android.location.Location
import org.json.JSONObject
import org.maplibre.android.geometry.LatLng
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sin

private const val M_PER_DEG_LAT = 111_320.0
// The last metres before the final stop are framed close up.
private const val ARRIVAL_M = 150.0
// The bus's heading at the final stop is taken over this many metres.
private const val ARRIVAL_HEADING_M = 20.0

/**
 * Local equirectangular projection of (lat, lon) to [x, y] metres about [ref]. Shared with
 * [DayPath] so a leg anchored at the day's origin gets bit-identical arcs.
 */
internal fun xy(lat: Double, lon: Double, ref: LatLng) = doubleArrayOf(
    (lon - ref.longitude) * M_PER_DEG_LAT * cos(Math.toRadians(ref.latitude)),
    (lat - ref.latitude) * M_PER_DEG_LAT,
)

/**
 * A trip's path and its stops. Given a position, finds the stop just behind and
 * just ahead along the path and describes how to frame them.
 *
 * Geometry uses a local equirectangular projection (metres) anchored at the
 * path's first point, or at the [DayPath]'s origin when one is passed to [fromGeoJson] —
 * accurate enough across a single bus line's extent.
 */
class RouteFraming private constructor(
    private val path: List<DoubleArray>,   // [x, y] metres, projected from the shape
    private val cum: DoubleArray,           // cumulative metres along the path at each vertex
    private val stops: List<LatLng>,
    private val stopArc: DoubleArray,       // metres along the path for each stop
    private val ref: LatLng,
    private val finalStageStart: Int,       // stop index at which the terminus cluster begins
) {
    /** How to frame the trip between the previous and next stop. */
    data class Selection(
        val target: LatLng,      // centre of the road between prev/next — goes to screen centre
        val bearing: Double,     // compass bearing prev→next, so travel points up
        val spanMeters: Double,  // extent of the road along travel (vertical fit)
        val crossMeters: Double, // extent of the road across travel (horizontal fit)
        val key: Int,            // index of the next stop; identifies the current segment
    )

    /** Straight-line metres from a position to the final stop ("arrived" when small). */
    fun distToEnd(location: Location): Double {
        val end = stops.lastOrNull() ?: return 0.0
        val p = xy(location.latitude, location.longitude, ref); val q = xy(end.latitude, end.longitude, ref)
        return hypot(p[0] - q[0], p[1] - q[1])
    }

    /** Metres along this leg's path to the point nearest (lat, lon) — a full-path projection. */
    fun arcOf(lat: Double, lon: Double): Double = projectArc(path, cum, ref, lat, lon).first

    /**
     * Frames by the nearest point of the whole trip. A road driven out and back is the same
     * place on both passes, so this can't tell them apart; prefer [select] by arc when the
     * position along the trip is known (the [TripCursor] tracks it in order, with heading).
     */
    fun select(lat: Double, lon: Double): Selection? = select(arcOf(lat, lon))

    /** Frames the bus at [arc] metres along the trip's path. */
    fun select(arc: Double): Selection? = segmentAt(arc)?.let(::frameSegment)

    /**
     * Which segment a position [arc] metres along the path falls in — the [Selection.key]
     * [frameSegment] would produce, without the cost of boxing the path. Null with < 2 stops.
     *
     * Final stage: once the next stop is the first of the terminus cluster (the trailing
     * run of stops sharing the last stop's name), frame the whole remaining tail — the
     * rest of the stops plus any shape beyond the last stop — as one steady window
     * instead of the usual prev→next pair. While still approaching that first cluster stop
     * we keep the preceding stop in view (e.g. Centrum + every Dw. Centralny); once it's
     * behind us we drop it and frame only the cluster (first such stop → last). For the last
     * [ARRIVAL_M] we frame only those metres, as where to park matters then. Three sentinel
     * keys, all past every real stop index, so the camera re-frames once on entry, once
     * when the preceding stop drops off and once on arrival, and holds still in between.
     */
    fun segmentAt(arc: Double): Int? {
        if (stops.size < 2) return null
        var k = stopArc.indexOfFirst { it > arc }
        if (k < 0) k = stops.lastIndex     // past the last stop
        if (k == 0) k = 1                  // before the first stop
        if (finalStageStart <= stops.lastIndex && arc >= stopArc.last() - ARRIVAL_M) return stops.size + 2
        if (k >= finalStageStart) return if (k == finalStageStart) stops.size else stops.size + 1
        return k
    }

    /**
     * Index of the stop ahead of a position [arc] metres along the path: the first stop before
     * the trip starts, the last once past it. Null with no stops.
     */
    fun stopAhead(arc: Double): Int? {
        if (stops.isEmpty()) return null
        return stopArc.indexOfFirst { it > arc }.takeIf { it >= 0 } ?: stops.lastIndex
    }

    /** How to frame the segment [key] (from [segmentAt]): prev→next stop, or the final stage. */
    fun frameSegment(key: Int): Selection {
        if (key == stops.size + 2) {   // up is the way the bus stands at the stop
            val end = stopArc.last()
            return frame(pointAt(end - ARRIVAL_HEADING_M), pointAt(end), (end - ARRIVAL_M).coerceAtLeast(0.0), end, key)
        }
        if (key >= stops.size) {
            val startIdx = if (key == stops.size) (finalStageStart - 1).coerceAtLeast(0) else finalStageStart
            return frame(stops[startIdx], stops.last(), stopArc[startIdx], cum.last(), key)
        }
        return frame(
            stops[key - 1], stops[key],
            minOf(stopArc[key - 1], stopArc[key]), maxOf(stopArc[key - 1], stopArc[key]),
            key,
        )
    }

    /**
     * Frames the road from [from] to [to], boxing every path vertex whose arc lies in
     * [lo]..[hi] — not just the straight chord: a hairpin or loop between close stops
     * bulges far past the chord and the bus rides that bulge, so chord-only framing would
     * push the puck off-screen. The box is travel-up (along = up, cross = sideways);
     * [key] identifies the framed segment so the camera only re-frames when it changes.
     */
    private fun frame(from: LatLng, to: LatLng, lo: Double, hi: Double, key: Int): Selection {
        val dx = (to.longitude - from.longitude) * M_PER_DEG_LAT * cos(Math.toRadians(from.latitude))
        val dy = (to.latitude - from.latitude) * M_PER_DEG_LAT
        var bearing = Math.toDegrees(atan2(dx, dy))
        if (bearing < 0) bearing += 360.0

        val theta = Math.toRadians(bearing)
        val sinT = sin(theta); val cosT = cos(theta)
        var alongMin = Double.MAX_VALUE; var alongMax = -Double.MAX_VALUE
        var crossMin = Double.MAX_VALUE; var crossMax = -Double.MAX_VALUE
        fun include(p: DoubleArray) {
            val along = p[0] * sinT + p[1] * cosT
            val cross = p[0] * cosT - p[1] * sinT
            alongMin = minOf(alongMin, along); alongMax = maxOf(alongMax, along)
            crossMin = minOf(crossMin, cross); crossMax = maxOf(crossMax, cross)
        }
        include(xy(from.latitude, from.longitude, ref))
        include(xy(to.latitude, to.longitude, ref))
        for (p in slice(lo, hi)) include(xy(p.latitude, p.longitude, ref))

        val alongC = (alongMin + alongMax) / 2
        val crossC = (crossMin + crossMax) / 2
        // Rotate the box centre back to east/north (this rotation is its own inverse)…
        val east = alongC * sinT + crossC * cosT
        val north = alongC * cosT - crossC * sinT
        // …then to lat/lon, matching xy()'s equirectangular scaling about ref.
        val target = LatLng(
            ref.latitude + north / M_PER_DEG_LAT,
            ref.longitude + east / (M_PER_DEG_LAT * cos(Math.toRadians(ref.latitude))),
        )
        return Selection(target, bearing, alongMax - alongMin, crossMax - crossMin, key)
    }

    /**
     * The stretch of shape that runs past the final stop — the manoeuvre to where the next
     * trip starts. Begins at the final stop and follows the path to its end; empty when the
     * shape ends at the terminus (nothing to draw).
     */
    fun tailBeyondLastStop(): List<LatLng> {
        val endArc = stopArc.lastOrNull() ?: return emptyList()
        val tail = ArrayList<LatLng>()
        tail += stops.last()
        for (i in path.indices) if (cum[i] > endArc + 1.0) tail += toLatLng(path[i])
        return if (tail.size >= 2) tail else emptyList()
    }

    /** Metres along the path to the stop ahead of [arc] (as [stopAhead]), or the path's end past the last. */
    fun nextStopArc(arc: Double): Double = stopArc.firstOrNull { it > arc } ?: cum.last()

    /** The stretch of path between [from] and [to] metres along it, cut exactly at both ends. */
    fun slice(from: Double, to: Double): List<LatLng> {
        val lo = from.coerceIn(0.0, cum.last()); val hi = to.coerceIn(lo, cum.last())
        val out = arrayListOf(pointAt(lo))
        for (i in path.indices) if (cum[i] > lo && cum[i] < hi) out += toLatLng(path[i])
        out += pointAt(hi)
        return out
    }

    /** The point [arc] metres along the path (clamped to its ends). */
    private fun pointAt(arc: Double): LatLng {
        val i = cum.indexOfFirst { it >= arc }
        if (i <= 0) return toLatLng(if (i == 0) path.first() else path.last())
        val t = (arc - cum[i - 1]) / (cum[i] - cum[i - 1])
        val a = path[i - 1]; val b = path[i]
        return toLatLng(doubleArrayOf(a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1])))
    }

    private fun toLatLng(p: DoubleArray) = LatLng(
        ref.latitude + p[1] / M_PER_DEG_LAT,
        ref.longitude + p[0] / (M_PER_DEG_LAT * cos(Math.toRadians(ref.latitude))),
    )

    companion object {
        /**
         * Zoom that makes a [spanMeters] gap fill [fraction] of a [heightDp]-tall
         * viewport, given the map's current [zoom] and its [metersPerPixel] at that
         * zoom. Pure (no map/Android state) so the framing maths can be unit-tested;
         * clamped to MapLibre's sane street-level range.
         */
        fun zoomForSpan(
            zoom: Double,
            metersPerPixel: Double,
            spanMeters: Double,
            heightDp: Double,
            fraction: Double,
        ): Double {
            val mppWanted = spanMeters / (fraction * heightDp)
            return (zoom + ln(metersPerPixel / mppWanted) / ln(2.0)).coerceIn(11.0, 18.0)
        }

        /**
         * Builds the framing straight from a trip's GeoJSON (line + stops). [finalStageStart]
         * is the index of the first stop in the terminus cluster; the default disables the
         * final-stage framing (used by tests that exercise the plain prev→next behaviour).
         * [origin] is the projection origin: pass the [DayPath]'s so arcs along this trip match
         * the cursor's exactly (defaults to the path's first point).
         */
        fun fromGeoJson(
            routeGeoJson: String,
            stopsGeoJson: String,
            finalStageStart: Int = Int.MAX_VALUE,
            origin: LatLng? = null,
        ): RouteFraming {
            val pathLL = readLineString(routeGeoJson)
            val stops = readPoints(stopsGeoJson)
            val ref = origin ?: pathLL.first()
            val path = ArrayList<DoubleArray>(pathLL.size)
            val cum = DoubleArray(pathLL.size)
            for ((i, ll) in pathLL.withIndex()) {
                path += xy(ll.latitude, ll.longitude, ref)
                if (i > 0) cum[i] = cum[i - 1] +
                    hypot(path[i][0] - path[i - 1][0], path[i][1] - path[i - 1][1])
            }
            return RouteFraming(path, cum, stops, orderedStopArcs(path, cum, ref, stops), ref, finalStageStart)
        }

        /**
         * Projects (lat,lon) onto the path: returns (arc, dist) where arc is the metres
         * from the path start to the closest point, and dist is how far off it lies.
         */
        private fun projectArc(
            path: List<DoubleArray>, cum: DoubleArray, ref: LatLng, lat: Double, lon: Double,
        ): Pair<Double, Double> {
            val p = xy(lat, lon, ref)
            var best = Double.MAX_VALUE
            var bestArc = 0.0
            for (i in 0 until path.size - 1) {
                val (arc, d) = onSegment(path, cum, i, p)
                if (d < best) { best = d; bestArc = arc }
            }
            return bestArc to best
        }

        /** (arc, dist) of the point of segment [i] closest to [p] (projected metres). */
        private fun onSegment(path: List<DoubleArray>, cum: DoubleArray, i: Int, p: DoubleArray): Pair<Double, Double> {
            val a = path[i]; val b = path[i + 1]
            val abx = b[0] - a[0]; val aby = b[1] - a[1]
            val len2 = abx * abx + aby * aby
            val t = if (len2 == 0.0) 0.0
                else (((p[0] - a[0]) * abx + (p[1] - a[1]) * aby) / len2).coerceIn(0.0, 1.0)
            return cum[i] + t * hypot(abx, aby) to hypot(p[0] - (a[0] + t * abx), p[1] - (a[1] + t * aby))
        }

        /**
         * Each stop's arc along the path, keeping the stops in trip order. A trip that drives a
         * road out and back passes a stop twice, and the nearer pass can be the wrong one (a
         * stop served on the way back lands on the outbound pass). So instead of each stop's
         * nearest point, take the in-order placement (stop i on a segment no earlier than stop
         * i-1's) with the least total distance — exact, by dynamic programming over segments.
         */
        private fun orderedStopArcs(
            path: List<DoubleArray>, cum: DoubleArray, ref: LatLng, stops: List<LatLng>,
        ): DoubleArray {
            val segs = path.size - 1
            if (segs < 1 || stops.isEmpty()) return DoubleArray(stops.size)
            val pts = stops.map { xy(it.latitude, it.longitude, ref) }
            // cost[s]: least total distance for stops 0..i with stop i on segment s;
            // from[i][s]: where stop i-1 then sits (the best segment at or before s).
            val from = Array(stops.size) { IntArray(segs) }
            var cost = DoubleArray(segs) { onSegment(path, cum, it, pts[0]).second }
            for (i in 1 until stops.size) {
                val next = DoubleArray(segs)
                var best = Double.MAX_VALUE; var bestSeg = 0
                for (s in 0 until segs) {
                    if (cost[s] < best) { best = cost[s]; bestSeg = s }
                    next[s] = best + onSegment(path, cum, s, pts[i]).second
                    from[i][s] = bestSeg
                }
                cost = next
            }
            var s = cost.indices.minBy { cost[it] }
            val arcs = DoubleArray(stops.size)
            for (i in stops.indices.reversed()) {
                arcs[i] = onSegment(path, cum, s, pts[i]).first
                s = from[i][s]
            }
            return arcs
        }

        private fun readLineString(geoJson: String): List<LatLng> {
            val coords = JSONObject(geoJson).getJSONObject("geometry").getJSONArray("coordinates")
            return (0 until coords.length()).map {
                val c = coords.getJSONArray(it); LatLng(c.getDouble(1), c.getDouble(0))
            }
        }

        private fun readPoints(geoJson: String): List<LatLng> {
            val feats = JSONObject(geoJson).getJSONArray("features")
            return (0 until feats.length()).map {
                val c = feats.getJSONObject(it).getJSONObject("geometry").getJSONArray("coordinates")
                LatLng(c.getDouble(1), c.getDouble(0))
            }
        }
    }
}
