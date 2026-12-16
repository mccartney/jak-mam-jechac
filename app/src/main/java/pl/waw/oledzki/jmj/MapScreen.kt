// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponent
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.engine.LocationEngine
import org.maplibre.android.location.engine.LocationEngineCallback
import org.maplibre.android.location.engine.LocationEngineDefault
import org.maplibre.android.location.engine.LocationEngineRequest
import org.maplibre.android.location.engine.LocationEngineResult
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.location.permissions.PermissionsManager
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.random.Random

// OpenFreeMap's "Liberty" vector style — no API key, no usage limits. In system dark mode (less glare
// in a dark cab at night) VersaTiles' "colorful-dark", also keyless: OpenFreeMap's own dark styles
// were too faint ("dark") or too sparse ("fiord") to read the streets at a glance.
private const val LIGHT_STYLE = "https://tiles.openfreemap.org/styles/liberty"
private const val DARK_STYLE = "https://tiles.versatiles.org/assets/styles/colorful-dark/style.json"
// Only a background (each style's own colour): drawn under the route while the style isn't cached yet.
private fun bareStyle(dark: Boolean) =
    """{"version":8,"sources":{},"layers":[{"id":"bg","type":"background","paint":{"background-color":"${if (dark) "#282725" else "#f8f4f0"}"}}]}"""
// How long the map waits for a style it hasn't cached before drawing the route on the bare background.
private const val STYLE_WAIT_MS = 2000L
private val WARSAW = LatLng(52.2297, 21.0122)

// Style layers we strip after load to keep the driver's street view readable:
//  • rail-in-tunnel (no depth filter) clutters underground stations like Dw. Centralny;
//  • building-3d is a fill-extrusion that renders in a depth pass painting over our flat
//    ground-level route line, so the route line can vanish "under" a building (again, Dw.
//    Centralny). Dropping the extrusion leaves the flat `building` footprint — which sits
//    below the route — for context.
// The list holds both styles' ids (Liberty's, then colorful-dark's tunnel rail — it has no 3D buildings);
// removeLayer is a no-op for an id the loaded style doesn't have.
private val HIDDEN_STYLE_LAYERS = listOf(
    "tunnel_major_rail",
    "tunnel_major_rail_hatching",
    "tunnel_transit_rail",
    "tunnel_transit_rail_hatching",
    "building-3d",
) + listOf("rail", "rail-service", "subway", "minorrail").flatMap {
    listOf("tunnel-transport-$it", "tunnel-transport-$it:outline")
}

// How much to enlarge the location puck over its default size.
private const val PUCK_SCALE = 1.3f
// Startup zoom, shown only until the route loads (then we frame the whole line) or the
// first GPS fix lets us frame the stops.
private const val DRIVER_ZOOM = 15.5
// Screen-edge margin (dp) when framing the whole route before the first GPS fix.
private const val ROUTE_BOUNDS_PADDING_DP = 32
// Fraction of the screen height the previous→next stop span should occupy
// (3/4 → previous stop at 7/8·h, next stop at 1/8·h).
private const val FRAME_FRACTION = 0.75
// Straight-line metres to the leg's final stop within which the manual "next run" button and the terminus's hint show.
private const val TERMINUS_RADIUS = 500.0
private const val CAMERA_ANIM_MS = 800
// Battery: an uncapped map redraws at the display rate (60–120 Hz) whenever anything moves,
// and with a fix every second the puck animation is effectively always running. The puck
// animates at most this often; the map as a whole (incl. camera moves) renders at most this often.
private const val PUCK_ANIMATION_FPS = 10
private const val MAP_MAX_FPS = 30
private const val ROUTE_SOURCE_ID = "route"
private const val ROUTE_LAYER_ID = "route-line"
private const val PASSED_SOURCE_ID = "route-passed"
private const val PASSED_LAYER_ID = "route-passed-line"
private const val LATER_SOURCE_ID = "route-later"
private const val LATER_LAYER_ID = "route-later-line"
private const val TAIL_SOURCE_ID = "route-tail"
private const val TAIL_LAYER_ID = "route-tail-line"
private const val STOPS_SOURCE_ID = "stops"
private const val STOPS_LAYER_ID = "stops-circles"
private const val PREVIEW_SOURCE_ID = "route-preview"
private const val PREVIEW_LAYER_ID = "route-preview-line"

// Violet for the run itself; green marks the terminus — the final stop and the bit of shape
// past it where the next trip starts. Not red: red reads as an alert, and red-vs-green is the
// pair colour-blind drivers confuse; not blue: the location puck is blue. The upcoming trip,
// previewed at the seam, is a muted grey, drawn beneath the violet so the active run
// always reads on top. Only the way to the next stop is solid violet: what's been driven fades
// to faint, and what comes after the next stop to half-faint, both beneath the solid line — so at
// a turn-around or loop (331 into Osmańska-DHL and back) the road to take *now* is the one that
// stands out. The deep violet barely shows on the near-black dark basemap, so dark mode uses a
// lighter one.
private const val ROUTE_COLOR = "#6A1B9A"
private const val ROUTE_COLOR_DARK = "#C27CFF"
private const val TERMINUS_GREEN = "#1B8A3A"
private const val PREVIEW_GREY = "#9AA0A6"
// A hint shows this many metres early, so it's there while the bus still stands at the stop before.
private const val HINT_AHEAD_M = 30.0
// The faded parts are solid colours, the route colour mixed into the (muted) basemap background by
// this share — not see-through: an out-and-back drawn twice over itself would stack up nearly solid.
private const val PASSED_SHADE = 0.3f
private const val LATER_SHADE = 0.55f
private const val MAP_BG = "#F5F4F2"
private const val MAP_BG_DARK = "#272726"

// DEBUG: on-device GPS-spoofing apps won't reach our fused LocationEngine (see the
// gps-spoofing memory), so we can feed a looping fake track instead of the real engine —
// cycling through the leg's fake track, one fix per second. Hidden developer toggle, no UI; the
// value is the epoch-seconds the fake track stays on *until*, so it self-disarms. Enable for
// an hour with
//   adb shell settings put global jmj_fake_loc $(date -d '+1 hour' +%s)   (…0 = off now).
private const val FAKE_LOCATION_SETTING = "jmj_fake_loc"

// A couple of lines have hand-placed fake spots; every other line gets a track generated
// from the trip's own geometry (see [generateFakeTrack]).
private val FAKE_POINTS_BY_LINE = mapOf(
    "131" to listOf(
        doubleArrayOf(52.229545, 21.009889),
        doubleArrayOf(52.228323, 21.004010),
        doubleArrayOf(52.228328, 21.001824),
        doubleArrayOf(52.229336, 21.003154),
        doubleArrayOf(52.229423, 21.004364),
        doubleArrayOf(52.182308, 21.068533),
    ),
    "118" to listOf(
        doubleArrayOf(52.232530, 21.037441),
    ),
)
private const val FAKE_HOLD_S = 7          // seconds each hand-placed spot is held
private const val FAKE_SPEED_MPS = 8.0     // generated track: ~30 km/h between stops…
private const val FAKE_DWELL_S = 10        // …and this long standing at each stop

/**
 * The hidden developer fake-GPS flag. Settings.Global keeps no timestamp of its own, so the
 * value *is* the epoch-seconds the fake track expires at; fake GPS is used until then, then
 * self-disarms. Read fresh so toggling via adb takes effect on the next leg.
 */
private fun fakeLocationEnabled(context: Context): Boolean {
    val expiresAtSec = Settings.Global.getLong(context.contentResolver, FAKE_LOCATION_SETTING, 0L)
    return System.currentTimeMillis() < expiresAtSec * 1000L
}

/**
 * The fake-GPS track to loop for a given trip: a hand-placed list for the lines that have one
 * (see [FAKE_POINTS_BY_LINE]), otherwise generated from the trip's geometry.
 */
private fun fakeTrackFor(line: String, data: LineData, trip: Trip): List<DoubleArray> =
    FAKE_POINTS_BY_LINE[line]?.flatMap { p -> List(FAKE_HOLD_S) { p } } ?: generateFakeTrack(data, trip)

/**
 * A default fake track, one point per second: pick three random consecutive stops and drive
 * along the trip's shape from the first to the third at [FAKE_SPEED_MPS], standing
 * [FAKE_DWELL_S] at each of them. Falls back to the first stop alone when there isn't enough
 * geometry.
 */
private fun generateFakeTrack(data: LineData, trip: Trip): List<DoubleArray> {
    val shape = data.shapes[trip.shape].orEmpty()
    val stops = trip.stopIds.mapNotNull { data.stops[it] }
    if (stops.size < 3 || shape.size < 2) {
        val s = stops.firstOrNull() ?: return emptyList()
        return listOf(doubleArrayOf(s.lat, s.lon))
    }
    val i = Random.nextInt(stops.size - 2)             // window: stops i, i+1, i+2
    // Each stop's vertex searched from the previous one on, so a loop can't send us backwards.
    val at = (0..2).runningFold(0) { from, k -> nearestVertex(shape, stops[i + k], from) }.drop(1)
    val track = ArrayList<DoubleArray>()
    fun dwell(v: Int) = repeat(FAKE_DWELL_S) { track += doubleArrayOf(shape[v].latitude, shape[v].longitude) }
    dwell(at[0])
    for (k in 0..1) {
        track += walk(shape.subList(at[k], at[k + 1] + 1), FAKE_SPEED_MPS)
        dwell(at[k + 1])
    }
    return track
}

/** Index of the shape vertex closest to [stop], searching from [from] on (degree-space is fine over a single trip). */
private fun nearestVertex(shape: List<LatLng>, stop: Stop, from: Int = 0): Int {
    var best = Double.MAX_VALUE; var bi = from
    for (j in from until shape.size) {
        val d = hypot(shape[j].latitude - stop.lat, shape[j].longitude - stop.lon)
        if (d < best) { best = d; bi = j }
    }
    return bi
}

/** Points every [step] metres along a polyline, from its start up to (not including) its end. */
private fun walk(pts: List<LatLng>, step: Double): List<DoubleArray> {
    val out = ArrayList<DoubleArray>()
    var d = 0.0                                        // metres into the current segment
    for (j in 0 until pts.size - 1) {
        val a = pts[j]; val b = pts[j + 1]
        val len = xy(b.latitude, b.longitude, a).let { hypot(it[0], it[1]) }
        while (d < len) {
            val t = d / len
            out += doubleArrayOf(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t)
            d += step
        }
        d -= len
    }
    return out
}

// Nothing to draw (e.g. a depot move with no shape) — keeps source ids stable. Not an empty
// LineString: MapLibre rejects that, and a source that starts out rejected stays blank even
// after it is given real data later.
private const val EMPTY_FC = """{"type":"FeatureCollection","features":[]}"""

/**
 * One leg of the brigade's day, ready to render: GeoJSON for the layers and framing for the
 * camera (null if the leg has no drawable shape).
 */
private class Leg(
    val routeGeoJson: String?,
    val stopsGeoJson: String?,
    val tailGeoJson: String?,   // shape past the final stop, drawn green (null/empty if none)
    val framing: RouteFraming?,
    val fakeTrack: List<DoubleArray>,   // DEBUG: looped when fake GPS is on
    val stops: List<LegStop>,           // aligned with the framing's stops (the ones with a name)
    val line: String,
    val stopIds: List<String>,          // aligned likewise
    val terminusStart: Int,             // index of the first stop named like the last one
)

/**
 * The whole day-chain: the renderable legs, the [DayPath] the [TripCursor] tracks position
 * along to advance between them, and the feed version it came from (for attribution).
 */
private class RoutePlan(val legs: List<Leg>, val dayPath: DayPath?, val feedVersion: String?)

@Composable
fun MapScreen(
    selection: BrigadeSelection,
    activeLeg: Int,
    lastLeg: Int,   // the picked shift's last run: the map doesn't advance (or preview) past it
    onLegChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // Read once: a dark-mode switch recreates the activity (and so this map) with the new value.
    val dark = isSystemInDarkTheme()
    val routeColor = Color.parseColor(if (dark) ROUTE_COLOR_DARK else ROUTE_COLOR)
    val mapBg = Color.parseColor(if (dark) MAP_BG_DARK else MAP_BG)
    val shades = RouteShades(
        routeColor,
        passed = ColorUtils.blendARGB(mapBg, routeColor, PASSED_SHADE),
        later = ColorUtils.blendARGB(mapBg, routeColor, LATER_SHADE),
    )

    // Drivers navigate by glancing at the map — keep the screen awake while it's shown.
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    var locationGranted by remember {
        mutableStateOf(PermissionsManager.areLocationPermissionsGranted(context))
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result -> locationGranted = result.values.any { it } }

    LaunchedEffect(Unit) {
        if (!locationGranted) {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
        }
    }
    // Re-check on every resume: the driver may grant the permission (or turn location on) from
    // system settings, which the in-app dialog callback above never sees. Flipping this true
    // re-keys the location effect below, which then starts the engine and follows the puck.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                locationGranted = PermissionsManager.areLocationPermissionsGranted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // The system-wide location switch, tracked live: the driver may flip it from the quick
    // settings shade, which doesn't pause us, so a resume check alone would miss it.
    var locationOn by remember { mutableStateOf(isLocationOn(context)) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { locationOn = isLocationOn(context) }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(LocationManager.MODE_CHANGED_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED,   // system broadcasts still arrive
        )
        onDispose { context.unregisterReceiver(receiver) }
    }

    val mapView = rememberMapViewWithLifecycle()

    // A load that failed for want of a network: the strip offers a retry, and the network coming
    // back retries by itself.
    var routeFailed by remember { mutableStateOf(false) }
    var styleFailed by remember { mutableStateOf(false) }
    var routeAttempt by remember { mutableIntStateOf(0) }
    var styleAttempt by remember { mutableIntStateOf(0) }
    fun retry() {
        if (routeFailed) routeAttempt++
        if (styleFailed) styleAttempt++
    }
    DisposableEffect(context) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = retry()
        }
        connectivity.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
        onDispose { connectivity.unregisterNetworkCallback(callback) }
    }

    // The whole brigade-day chain from S3, cached to disk for dead zones: the cached copy at once,
    // then again if the background re-check brought a newer one.
    var plan by remember { mutableStateOf<RoutePlan?>(null) }
    LaunchedEffect(selection, routeAttempt) {
        routeFailed = false
        lineFlow(context, selection.line)
            .catch { Log.w("JMJ", "couldn't load line ${selection.line}", it); routeFailed = true }
            .collect { plan = buildRoute(it, selection) }
    }
    var hints by remember { mutableStateOf(emptyList<Hint>()) }
    LaunchedEffect(Unit) {
        hintsFlow(context).catch { Log.w("JMJ", "couldn't load the hints", it) }.collect { hints = it }
    }
    // The active leg is controlled by the parent (the Kurs tab shows it); auto-advance
    // at a terminus reports the new index up via onLegChange.
    val leg = plan?.legs?.getOrNull(activeLeg)

    // Holds the map + loaded style once both are ready, so the location effect
    // below can react to permission being granted at any time.
    var ready by remember { mutableStateOf<Pair<MapLibreMap, Style>?>(null) }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    LaunchedEffect(map, styleAttempt) {
        val m = map ?: return@LaunchedEffect
        fun show(json: String) = m.setStyle(Style.Builder().fromJson(mutedStyle(json))) { style ->
            HIDDEN_STYLE_LAYERS.forEach { style.removeLayer(it) }
            ready = m to style
        }
        // Cached, the style draws at once, network or not. Not cached yet, the bare background
        // carries the route, the stops and the puck until it downloads, or for good offline.
        val bare = if (ready == null) launch { delay(STYLE_WAIT_MS); show(bareStyle(dark)) } else null
        val json = styleFlow(context, if (dark) DARK_STYLE else LIGHT_STYLE, if (dark) "dark" else "light")
            .catch {}.firstOrNull()
        bare?.cancel()
        styleFailed = json == null
        show(json ?: bareStyle(dark))
    }

    // Until the first GPS fix arrives we frame the whole route; once it does, the location
    // callback drives the camera into the current position and we stop re-framing the line.
    var hasFix by remember { mutableStateOf(false) }

    var showAttributions by remember { mutableStateOf(false) }
    // The manual "next run" button only appears as we near the current run's terminus (the
    // same proximity that previews the next trip), and hides as soon as it's used.
    var nearTerminus by remember { mutableStateOf(false) }
    // The camera the GPS framing last chose. If the driver drags/zooms the map away from it,
    // a "my location" button brings it back now instead of waiting for the next stop.
    var lastFrame by remember { mutableStateOf<CameraPosition?>(null) }
    var movedByUser by remember { mutableStateOf(false) }
    // The stop ahead and the ± against the timetable, for the strip above the map.
    var nextStop by remember { mutableStateOf<NextStop?>(null) }
    // The hint for where the bus is now, on a card beside the map so it covers nothing.
    var hint by remember { mutableStateOf<Hint?>(null) }

    Column(modifier) {
        when {
            !locationGranted -> LocationBanner(R.string.map_no_permission) {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                )
            }
            !locationOn -> LocationBanner(R.string.map_location_off) {
                context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
        }
        when {
            routeFailed -> Banner(R.string.map_offline_route, R.string.map_retry, ::retry)
            styleFailed -> Banner(R.string.map_offline_basemap, R.string.map_retry, ::retry)
        }
        nextStop?.let { NextStopBar(it) }
        MapAndHint(Modifier.weight(1f), hint) {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = {
                mapView.apply {
                    getMapAsync { m ->
                        setMaximumFps(MAP_MAX_FPS)   // renderer exists once the map is ready
                        // The compass as one of our map buttons: neutral disc, slate needle, at the FABs' 16dp margin.
                        val margin = (16 * resources.displayMetrics.density).toInt()
                        m.uiSettings.setCompassImage(ContextCompat.getDrawable(context, R.drawable.ic_compass)!!)
                        m.uiSettings.setCompassMargins(0, margin, margin, 0)
                        m.cameraPosition =
                            CameraPosition.Builder().target(WARSAW).zoom(DRIVER_ZOOM).build()
                        m.addOnCameraMoveStartedListener { reason ->
                            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                                movedByUser = true
                            }
                        }
                        map = m   // the style is set by the effect above
                    }
                }
            })
            AttributionBadge(Modifier.align(Alignment.BottomStart).padding(8.dp)) {
                showAttributions = true
            }
            // Bottom-right, stacked: the top-right corner belongs to MapLibre's compass, which
            // is visible whenever the map is rotated (i.e. almost always, with travel-up framing).
            Column(
                Modifier.align(Alignment.BottomEnd).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.End,
            ) {
                val frame = lastFrame
                if (movedByUser && frame != null) {
                    FloatingActionButton(onClick = {
                        movedByUser = false
                        ready?.first?.animateCamera(CameraUpdateFactory.newCameraPosition(frame), CAMERA_ANIM_MS)
                    }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Icon(painterResource(R.drawable.ic_my_location), stringResource(R.string.map_recenter))
                    }
                }
                // Manual override at the terminus: jump to the next run if the auto-advance hasn't
                // (or shouldn't) fire. Only near the terminus, and gone once tapped — no double-tap.
                if (nearTerminus && activeLeg + 1 < (plan?.legs?.size ?: 0) && activeLeg < lastLeg) {
                    ExtendedFloatingActionButton(
                        onClick = { nearTerminus = false; onLegChange(activeLeg + 1) },
                        containerColor = MaterialTheme.colorScheme.primary,
                    ) { Text(stringResource(R.string.map_next_trip)) }
                }
            }
            if (showAttributions) {
                AttributionsDialog(feedVersion = plan?.feedVersion) { showAttributions = false }
            }
        }
    }

    // (Re)draw whenever the style is ready or the active leg changes.
    LaunchedEffect(ready, leg) {
        val (map, style) = ready ?: return@LaunchedEffect
        val current = leg ?: return@LaunchedEffect
        setRoute(style, current, shades)
        // No GPS yet → show the whole route line so the driver sees where the run goes. Once a
        // fix lands, the location callback below zooms into position and this stops applying.
        if (!hasFix && mapView.width > 0 && mapView.height > 0) {
            current.routeGeoJson?.let { routeBounds(it) }?.let { bounds ->
                val pad = (ROUTE_BOUNDS_PADDING_DP * context.resources.displayMetrics.density).toInt()
                map.getCameraForLatLngBounds(bounds, intArrayOf(pad, pad, pad, pad))?.let {
                    map.moveCamera(CameraUpdateFactory.newCameraPosition(it))
                }
            }
        }
    }

    // Read by the location callback, which isn't restarted when the hints arrive.
    val latestHints by rememberUpdatedState(hints)
    // Once the map is ready and permission is granted, start our own location updates:
    // move the puck, re-frame the camera, and auto-advance to the next leg at the terminus.
    // Re-keyed on activeLeg so each leg gets a fresh framing + advancer.
    // Also re-keyed on locationOn: updates requested while location was off never resume by
    // themselves once it's switched back on.
    DisposableEffect(ready, plan, activeLeg, lastLeg, locationGranted, locationOn) {
        // The "next run" button belongs to the leg it was shown for. After an auto-advance it
        // would otherwise linger until the next fix, and a tap then would skip a whole run.
        nearTerminus = false
        // The strip stays across a leg change (the next fix updates it, and clearing it would make
        // the map jump in height at every terminus), but goes once no fix can refresh it.
        if (!locationGranted || !locationOn) { nextStop = null; hint = null }
        val (map, style) = ready ?: return@DisposableEffect onDispose {}
        val p = plan ?: return@DisposableEffect onDispose {}
        if (!locationGranted) return@DisposableEffect onDispose {}
        val current = p.legs.getOrNull(activeLeg) ?: return@DisposableEffect onDispose {}
        // One cursor over the whole day, seeded at the leg the driver picked; it advances
        // across termini from position + heading alone (no clock). Re-seeded whenever
        // activeLeg changes, since this effect is keyed on it.
        val cursor = p.dayPath?.let { TripCursor(it, activeLeg) }
        updatePreview(style, p, null)            // start with no preview until the cursor asks for one
        var lastPreview: Int? = null

        val component = enableLocation(map, style, context)
        val engine = LocationEngineDefault.getDefaultLocationEngine(context)
        // MapLibre's projection works in logical (dp) pixels; View height is physical.
        val density = context.resources.displayMetrics.density
        // The framing only changes when we cross a stop, so keep the camera still
        // while travelling between the same pair (and it doesn't fight GPS jitter).
        var lastSegment = -1
        var lastHeight = 0          // …or when a hint's card takes or gives back some of the map
        var lastWidth = 0
        var drawnArc = Double.NaN   // where the driven/ahead split was last drawn
        val callback = object : LocationEngineCallback<LocationEngineResult> {
            override fun onSuccess(result: LocationEngineResult) {
                val location = result.lastLocation ?: return
                hasFix = true   // stop whole-route framing; GPS drives the camera from here
                component.forceLocationUpdate(location)
                var legArc: Double? = null   // where along this leg, if the cursor matched the fix
                if (cursor != null) {
                    val st = cursor.update(
                        location.latitude, location.longitude,
                        if (location.hasBearing()) location.bearing.toDouble() else null,
                    )
                    // The shift ends with its last run: the next driver's runs are neither previewed
                    // nor advanced to, the cursor just holds this one.
                    val preview = st.previewTrip?.takeIf { it <= lastLeg }
                    if (preview != lastPreview) {
                        updatePreview(style, p, preview); lastPreview = preview
                    }
                    if (st.activeTrip != activeLeg && st.activeTrip <= lastLeg) {
                        onLegChange(st.activeTrip)   // parent re-passes; the cursor re-seeds on the new leg
                        return
                    }
                    // Past the shift's last run the cursor's arc is into the next driver's run, not this one.
                    legArc = st.tripArc.takeIf { st.activeTrip == activeLeg }
                }
                // Manual "next run" button shows once we're within reach of this leg's final
                // stop — straight from the active leg's geometry, so it appears reliably at the
                // terminus even when the day-cursor is momentarily unsure (e.g. a detour).
                val framing = current.framing ?: run { nextStop = null; hint = null; return }
                nearTerminus = framing.distToEnd(location) <= TERMINUS_RADIUS
                // Frame from the cursor's place along the trip: it tracks the bus in order and by
                // heading, so it knows which pass of a road driven out and back we're on, and it
                // spares a second full-path projection. The nearest point of the whole trip can't
                // tell the passes apart; it's only the off-route fallback.
                val arc = legArc ?: framing.arcOf(location.latitude, location.longitude)
                // Solid only to the next stop. Only from the cursor: off route, the nearest point can
                // land on the wrong pass of an out-and-back, so the split just holds.
                if (legArc != null && !(Math.abs(legArc - drawnArc) < 1.0)) {
                    drawnArc = legArc
                    showProgress(style, framing, legArc)
                }
                nextStop = framing.stopAhead(arc)?.let(current.stops::getOrNull)?.let { stop ->
                    val due = stop.minute?.let { selection.date.atStartOfDay().plusMinutes(it.toLong()) }
                    NextStop(stop.name, stop.post, stop.onRequest, due)
                }
                hint = framing.stopAhead(arc + HINT_AHEAD_M)?.let {
                    latestHints.at(current.line, current.stopIds, it, current.terminusStart, nearTerminus)
                }
                val key = framing.segmentAt(arc) ?: return
                val height = mapView.height
                val width = mapView.width
                // Same segment in the same view → leave the camera put.
                if (key == lastSegment && height == lastHeight && width == lastWidth) return
                val sel = framing.frameSegment(key)
                if (height == 0 || width == 0 || sel.spanMeters <= 0.0) return
                lastSegment = key; lastHeight = height; lastWidth = width
                val frame = frameStops(map, sel, height / density, width / density)
                lastFrame = frame
                movedByUser = false   // the new stop's framing takes the camera back anyway
                map.animateCamera(CameraUpdateFactory.newCameraPosition(frame), CAMERA_ANIM_MS)
            }

            override fun onFailure(exception: Exception) = Unit
        }
        if (fakeLocationEnabled(context) && current.fakeTrack.isNotEmpty()) {
            // Tick a synthetic fix every second, cycling through this leg's fake track, into the
            // same callback the real engine would use — so the puck, framing and leg-advance all run.
            val track = current.fakeTrack
            val handler = Handler(Looper.getMainLooper())
            val tick = object : Runnable {
                override fun run() {
                    val now = System.currentTimeMillis()
                    val n = ((now / 1000) % track.size).toInt()
                    fun fix(p: DoubleArray) = Location("fake").apply { latitude = p[0]; longitude = p[1]; time = now }
                    val loc = fix(track[n])
                    // Heading like a real fix: only while moving, and not across the loop's jump back.
                    if (n > 0) fix(track[n - 1]).takeIf { it.distanceTo(loc) > 0.5f }?.let { loc.bearing = it.bearingTo(loc) }
                    callback.onSuccess(LocationEngineResult.create(loc))
                    handler.postDelayed(this, 1000L - now % 1000)
                }
            }
            handler.post(tick)
            onDispose { handler.removeCallbacks(tick) }
        } else {
            requestLocationUpdates(engine, callback)
            onDispose { engine.removeLocationUpdates(callback) }
        }
    }
}

/** The map with the hint's card, if there is one, taking some of its room: below it, or beside it when the screen lies on its side. */
@Composable
private fun MapAndHint(modifier: Modifier, hint: Hint?, map: @Composable BoxScope.() -> Unit) {
    // The map always sits in the same place in the tree: it must not be rebuilt when a hint comes or goes.
    if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) Row(modifier) {
        Box(Modifier.weight(1f), content = map)
        hint?.let { HintCard(it, Modifier.width(360.dp).fillMaxHeight()) }
    } else Column(modifier) {
        Box(Modifier.weight(1f), content = map)
        hint?.let { HintCard(it) }
    }
}

private fun isLocationOn(context: Context) =
    LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java))

/** A strip above the map saying why there's no position, with a shortcut to the fixing setting. */
@Composable
private fun LocationBanner(textRes: Int, onOpenSettings: () -> Unit) = Banner(textRes, R.string.map_open_settings, onOpenSettings)

/** A strip above the map saying what's missing, with what to do about it. */
@Composable
private fun Banner(textRes: Int, actionRes: Int, onAction: () -> Unit) =
    Strip(stringResource(textRes), MaterialTheme.colorScheme.errorContainer, action = stringResource(actionRes), onAction = onAction)

@SuppressLint("MissingPermission") // gated on locationGranted by the caller
private fun requestLocationUpdates(
    engine: LocationEngine,
    callback: LocationEngineCallback<LocationEngineResult>,
) {
    val request = LocationEngineRequest.Builder(1000L)
        .setPriority(LocationEngineRequest.PRIORITY_HIGH_ACCURACY)
        .setMaxWaitTime(2000L)
        .build()
    engine.requestLocationUpdates(request, callback, Looper.getMainLooper())
    engine.getLastLocation(callback)
}

@SuppressLint("MissingPermission") // gated on locationGranted by the caller
private fun enableLocation(map: MapLibreMap, style: Style, context: Context): LocationComponent {
    val component = map.locationComponent
    if (!component.isLocationComponentActivated) {
        component.activateLocationComponent(
            LocationComponentActivationOptions.builder(context, style)
                .useDefaultLocationEngine(false)       // we feed locations ourselves
                .locationComponentOptions(
                    // A bigger puck so the driver spots it at a glance on the move. The icon
                    // scales between these two across the zoom range; raise both to enlarge it
                    // uniformly (defaults are 0.6 / 1.0).
                    LocationComponentOptions.builder(context)
                        .minZoomIconScale(PUCK_SCALE)
                        .maxZoomIconScale(PUCK_SCALE)
                        // Battery: no extra animations re-rendering the map between fixes.
                        .compassAnimationEnabled(false)
                        .accuracyAnimationEnabled(false)
                        .build(),
                )
                .build(),
        )
    }
    component.isLocationComponentEnabled = true
    component.cameraMode = CameraMode.NONE          // custom framing drives the camera
    // Arrow follows the GPS bearing (direction of travel). Not COMPASS: that keeps the
    // magnetometer running and redraws the map on every heading wobble — a battery drain,
    // and a compass is unreliable in a metal bus anyway.
    component.renderMode = RenderMode.GPS
    component.setMaxAnimationFps(PUCK_ANIMATION_FPS)
    return component
}

/**
 * Camera centred on the road between the previous and next stop, with travel pointing
 * up. Zoom is derived from MapLibre's own metres-per-pixel so the road fills
 * [FRAME_FRACTION] of the screen; we fit both its along-travel extent (height) and its
 * cross-travel extent (width) and take the looser (more zoomed-out) of the two, so a
 * hairpin that bulges sideways stays fully on screen.
 */
private fun frameStops(
    map: MapLibreMap, sel: RouteFraming.Selection, heightDp: Float, widthDp: Float,
): CameraPosition {
    val mppNow = map.projection.getMetersPerPixelAtLatitude(sel.target.latitude)
    val z = map.cameraPosition.zoom
    val zoom = minOf(
        RouteFraming.zoomForSpan(z, mppNow, sel.spanMeters, heightDp.toDouble(), FRAME_FRACTION),
        RouteFraming.zoomForSpan(z, mppNow, sel.crossMeters, widthDp.toDouble(), FRAME_FRACTION),
    )
    return CameraPosition.Builder()
        .target(sel.target)
        .zoom(zoom)
        .bearing(sel.bearing)
        .tilt(0.0)
        .build()
}

/**
 * Builds the selected brigade's whole day from its line: resolve the day's service via the
 * feed calendar, take the brigade's chain, and build a renderable leg for each trip.
 * Returns null (map stays bare) if anything is missing, rather than crashing.
 */
private fun buildRoute(data: LineData, selection: BrigadeSelection): RoutePlan? {
    val chain = data.brigadeDay(selection.date, selection.brigade)?.takeIf { it.isNotEmpty() } ?: return null
    // The whole day as one arc-indexed path (depot moves with no shape collapse to a point);
    // trip index == leg index, so the cursor's active trip is directly the active leg.
    val dayPath = runCatching {
        DayPath.build(chain.map { data.shapes[it.shape].orEmpty() })
    }.getOrNull()
    val legs = chain.map { trip ->
        val line = trip.line ?: selection.line
        val terminusStart = data.finalClusterStart(trip)
        val route = data.tripLineGeoJson(trip)
        val stops = data.tripStopsGeoJson(trip)
        // A depot move may carry no shape; fromGeoJson throws on an empty path, so leave it undrawable.
        val framing = runCatching {
            RouteFraming.fromGeoJson(route, stops, terminusStart, origin = dayPath?.ref)
        }.getOrNull()
        val tail = framing?.tailBeyondLastStop().orEmpty()
        Leg(
            routeGeoJson = if (framing != null) route else null,
            stopsGeoJson = if (framing != null) stops else null,
            tailGeoJson = if (tail.size >= 2) lineStringGeoJson(tail) else null,
            framing = framing,
            fakeTrack = fakeTrackFor(line, data, trip),
            // Same filter as tripStopsGeoJson, so indices match the framing's stops.
            stops = trip.stops.mapNotNull { st ->
                data.stops[st.stopId]?.let { LegStop(it.name, postNumber(st.stopId), (st.dep ?: st.arr)?.let(::hhmmToMinutes), st.onRequest) }
            },
            line = line,
            stopIds = trip.stopIds.filter { it in data.stops },
            terminusStart = terminusStart,
        )
    }
    return RoutePlan(legs, dayPath, data.feedVersion)
}

/** Bounds enclosing a GeoJSON LineString Feature's coordinates, or null if it has too few. */
private fun routeBounds(geoJson: String): LatLngBounds? {
    val coords = JSONObject(geoJson).getJSONObject("geometry").getJSONArray("coordinates")
    if (coords.length() < 2) return null
    val points = (0 until coords.length()).map {
        val c = coords.getJSONArray(it); LatLng(c.getDouble(1), c.getDouble(0))
    }
    return LatLngBounds.Builder().includes(points).build()
}

/** A GeoJSON LineString Feature for a polyline (used for the green terminus tail). */
private fun lineStringGeoJson(points: List<LatLng>): String {
    val coords = points.joinToString(",") { "[${it.longitude},${it.latitude}]" }
    return """{"type":"Feature","geometry":{"type":"LineString","coordinates":[$coords]}}"""
}

/** The route colour, and its faded shades for the stretch driven already and the one after the next stop. */
private class RouteShades(val route: Int, val passed: Int, val later: Int)

/** Adds the route + tail + stop layers the first time, then just swaps their data on later legs. */
private fun setRoute(style: Style, leg: Leg, shades: RouteShades) {
    val color = shades.route
    val route = leg.routeGeoJson ?: EMPTY_FC
    val tail = leg.tailGeoJson ?: EMPTY_FC
    val stops = leg.stopsGeoJson ?: EMPTY_FC
    val existing = style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE_ID)
    if (existing == null) {
        addRoutePreview(style, EMPTY_FC)     // beneath the route line, so the active run reads on top
        addFadedRoute(style, PASSED_SOURCE_ID, PASSED_LAYER_ID, shades.passed)   // likewise beneath,
        addFadedRoute(style, LATER_SOURCE_ID, LATER_LAYER_ID, shades.later)      // nearer ahead on top
        addRouteShape(style, route, color)
        addRouteTail(style, tail)   // above the route line, below the stops
        addRouteStops(style, stops, color)
    } else {
        existing.setGeoJson(route)
        style.getSourceAs<GeoJsonSource>(PASSED_SOURCE_ID)?.setGeoJson(EMPTY_FC)
        style.getSourceAs<GeoJsonSource>(LATER_SOURCE_ID)?.setGeoJson(EMPTY_FC)
        style.getSourceAs<GeoJsonSource>(TAIL_SOURCE_ID)?.setGeoJson(tail)
        style.getSourceAs<GeoJsonSource>(STOPS_SOURCE_ID)?.setGeoJson(stops)
    }
}

/**
 * Sets the previewed next trip's shape (drawn grey beneath the active run while the
 * cursor is near the seam), or clears it when [previewTrip] is null.
 */
private fun updatePreview(style: Style, plan: RoutePlan, previewTrip: Int?) {
    val geo = previewTrip?.let { plan.legs.getOrNull(it)?.routeGeoJson } ?: EMPTY_FC
    style.getSourceAs<GeoJsonSource>(PREVIEW_SOURCE_ID)?.setGeoJson(geo)
}

/**
 * Splits the active run at the bus ([arc]) and at the next stop: driven so far goes faint, the
 * way to the next stop stays solid, and the rest of the run after it goes half-faint.
 */
private fun showProgress(style: Style, framing: RouteFraming, arc: Double) {
    val next = framing.nextStopArc(arc)
    fun set(id: String, from: Double, to: Double) =
        style.getSourceAs<GeoJsonSource>(id)?.setGeoJson(lineStringGeoJson(framing.slice(from, to)))
    set(PASSED_SOURCE_ID, 0.0, arc)
    set(ROUTE_SOURCE_ID, arc, next)
    set(LATER_SOURCE_ID, next, Double.MAX_VALUE)
}

/** A faded copy of the route line, for the parts of the run that aren't the way to go now. */
private fun addFadedRoute(style: Style, sourceId: String, layerId: String, color: Int) {
    style.addSource(GeoJsonSource(sourceId, EMPTY_FC))
    style.addLayer(
        LineLayer(layerId, sourceId).withProperties(
            PropertyFactory.lineColor(color),
            PropertyFactory.lineWidth(6f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ),
    )
}

/** Draws the upcoming trip faintly (grey), as a heads-up at the terminus seam. */
private fun addRoutePreview(style: Style, geoJson: String) {
    style.addSource(GeoJsonSource(PREVIEW_SOURCE_ID, geoJson))
    style.addLayer(
        LineLayer(PREVIEW_LAYER_ID, PREVIEW_SOURCE_ID).withProperties(
            PropertyFactory.lineColor(Color.parseColor(PREVIEW_GREY)),
            PropertyFactory.lineWidth(5f),
            PropertyFactory.lineOpacity(0.7f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ),
    )
}

/** Draws the trip's shape as a line on the map. */
private fun addRouteShape(style: Style, geoJson: String, color: Int) {
    style.addSource(GeoJsonSource(ROUTE_SOURCE_ID, geoJson))
    style.addLayer(
        LineLayer(ROUTE_LAYER_ID, ROUTE_SOURCE_ID).withProperties(
            PropertyFactory.lineColor(color),
            PropertyFactory.lineWidth(6f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ),
    )
}

/** Draws the bit of shape past the final stop (the next-trip manoeuvre) in the terminus colour. */
private fun addRouteTail(style: Style, geoJson: String) {
    style.addSource(GeoJsonSource(TAIL_SOURCE_ID, geoJson))
    style.addLayer(
        LineLayer(TAIL_LAYER_ID, TAIL_SOURCE_ID).withProperties(
            PropertyFactory.lineColor(Color.parseColor(TERMINUS_GREEN)),
            PropertyFactory.lineWidth(6f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ),
    )
}

/**
 * Marks each stop of the trip with a circle on top of the route line: fixed stops are a
 * solid route-coloured dot, request stops (`role:request`) a hollow white one with a route-coloured ring, and the
 * final stop (`role:final`) is painted the terminus colour.
 */
private fun addRouteStops(style: Style, geoJson: String, routeColor: Int) {
    val role = Expression.get("role")
    val route = Expression.color(routeColor)
    val white = Expression.color(Color.WHITE)
    style.addSource(GeoJsonSource(STOPS_SOURCE_ID, geoJson))
    style.addLayer(
        CircleLayer(STOPS_LAYER_ID, STOPS_SOURCE_ID).withProperties(
            PropertyFactory.circleRadius(6f),
            PropertyFactory.circleColor(
                Expression.match(
                    role, route,
                    Expression.stop("final", Expression.color(Color.parseColor(TERMINUS_GREEN))),
                    Expression.stop("request", white),
                ),
            ),
            PropertyFactory.circleStrokeColor(
                Expression.match(role, white, Expression.stop("request", route)),
            ),
            PropertyFactory.circleStrokeWidth(3f),
        ),
    )
}

/** Creates a [MapView] tied to the current lifecycle, forwarding the callbacks it requires. */
@Composable
private fun rememberMapViewWithLifecycle(): MapView {
    val context = LocalContext.current
    // MapLibre must be initialised before any MapView is constructed.
    val mapView = remember {
        MapLibre.getInstance(context)
        // Render into a TextureView, not the default SurfaceView. A SurfaceView owns a
        // separate window whose surface lifecycle is independent of the Compose view
        // tree, so when this AndroidView is re-mounted (navigate map → back → map) the
        // surface can fail to recreate in time and the map shows blank. TextureView
        // draws inside the normal view hierarchy and survives re-mounting reliably.
        val options = MapLibreMapOptions.createFromAttributes(context, null).textureMode(true)
        MapView(context, options).apply { onCreate(null) }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        // addObserver brings a newly-added observer up to the host's current state, so
        // a map mounted into an already-resumed activity (navigated here from the
        // brigade screen) still receives ON_START/ON_RESUME and starts rendering.
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            // Leaving the map tab disposes this while the activity is still resumed, so the map
            // never saw ON_PAUSE/ON_STOP. onDestroy doesn't stop it for us: without onStop
            // MapLibre's connectivity receiver (and any sensor listener) stays registered,
            // leaking this MapView on every visit.
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }
    return mapView
}
