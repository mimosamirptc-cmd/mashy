package com.mashy.walkers.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mashy.walkers.R
import com.mashy.walkers.ui.theme.LocalMashyDarkTheme
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.PI
import kotlin.math.cos

/**
 * Mashy maps: MapLibre + OpenFreeMap vector tiles (Liberty in
 * light mode, Dark in dark mode, following the app theme).
 * No API key, no billing account, no paid APIs. The old static
 * raster-tile implementation (Esri dark / OSM light) was removed
 * before Play release; only the MapLibre path ships.
 */

private fun upsertSource(
    style: org.maplibre.android.maps.Style,
    id: String,
    feature: Feature
) {
    val existing = style.getSourceAs<GeoJsonSource>(id)
    if (existing != null) existing.setGeoJson(feature)
    else style.addSource(GeoJsonSource(id, feature))
}
private fun upsertCollection(
    style: org.maplibre.android.maps.Style,
    id: String,
    collection: FeatureCollection
) {
    val existing = style.getSourceAs<GeoJsonSource>(id)
    if (existing != null) existing.setGeoJson(collection)
    else style.addSource(GeoJsonSource(id, collection))
}
private fun ensureLayer(
    style: org.maplibre.android.maps.Style,
    layer: org.maplibre.android.style.layers.Layer
) {
    if (style.getLayer(layer.id) == null) style.addLayer(layer)
}

/**
 * Walked route on the map, as segments separated by manual-pause
 * breaks (see RouteSegments): each segment is drawn as its own
 * line, never joined across a break. No points render an empty box.
 */
@Composable
fun RouteMap(
    segments: List<List<Pair<Double, Double>>>,
    modifier: Modifier = Modifier
) {
    if (segments.all { it.isEmpty() }) {
        Box(modifier)
        return
    }
    MapLibreRouteMap(segments, modifier)
}

/** Walk Now search area: user position + chosen radius circle. */
@Composable
fun SearchAreaMap(
    centerLat: Double,
    centerLng: Double,
    radiusKm: Int,
    modifier: Modifier = Modifier
) {
    MapLibreSearchAreaMap(centerLat, centerLng, radiusKm, modifier)
}

private const val OPENFREEMAP_LIGHT_STYLE =
    "https://tiles.openfreemap.org/styles/liberty"
private const val OPENFREEMAP_DARK_STYLE =
    "https://tiles.openfreemap.org/styles/dark"

/** Map style follows the app's dark/light choice everywhere. */
internal fun openFreeMapStyleUrl(darkTheme: Boolean): String =
    if (darkTheme) OPENFREEMAP_DARK_STYLE else OPENFREEMAP_LIGHT_STYLE

@Composable
private fun MapLibreMapView(
    modifier: Modifier,
    initialCenter: Pair<Double, Double>? = null,
    initialZoom: Double = 15.0,
    updateKey: Any? = Unit,
    configure: (MapLibreMap, org.maplibre.android.maps.Style) -> Unit
) {
    val context = LocalContext.current
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var readyMap by remember { mutableStateOf<MapLibreMap?>(null) }
    var readyStyle by remember {
        mutableStateOf<org.maplibre.android.maps.Style?>(null)
    }
    val latestConfigure by androidx.compose.runtime.rememberUpdatedState(configure)
    val styleUrl = openFreeMapStyleUrl(LocalMashyDarkTheme.current)
    val latestStyleUrl by androidx.compose.runtime.rememberUpdatedState(styleUrl)
    var appliedStyleUrl by remember { mutableStateOf<String?>(null) }
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var mapDestroyed by remember { mutableStateOf(false) }
    DisposableEffect(lifecycle, mapView) {
        var destroyed = false
        fun destroyOnce() {
            if (destroyed) return
            destroyed = true
            mapDestroyed = true
            runCatching { mapView.onPause() }
            runCatching { mapView.onStop() }
            runCatching { mapView.onDestroy() }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_CREATE -> mapView.onCreate(null)
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> destroyOnce()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            destroyOnce()
        }
    }
    // Theme changed while this map is open: reload the matching
    // style; configure re-runs on the new style (sources/layers are
    // re-added by the upsert helpers), camera is left where it is.
    LaunchedEffect(styleUrl, readyMap) {
        val map = readyMap ?: return@LaunchedEffect
        val applied = appliedStyleUrl ?: return@LaunchedEffect
        if (applied == styleUrl || mapDestroyed) return@LaunchedEffect
        appliedStyleUrl = styleUrl
        loaded = false
        failed = false
        readyStyle = null
        map.setStyle(styleUrl) { style ->
            if (mapDestroyed || latestStyleUrl != styleUrl) return@setStyle
            loaded = true
            readyStyle = style
            runCatching { latestConfigure(map, style) }
        }
    }
    LaunchedEffect(readyMap, readyStyle, updateKey) {
        val map = readyMap
        val style = readyStyle
        if (map != null && style != null) {
            runCatching { latestConfigure(map, style) }
        }
    }
    Box(
        modifier.background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        AndroidView(
            factory = {
                mapView.addOnDidFailLoadingMapListener { failed = true }
                mapView.getMapAsync { map ->
                    // Never touch a destroyed MapView: the async
                    // callback can land after disposal (fast tab
                    // switch) and native calls then crash.
                    if (mapDestroyed) return@getMapAsync
                    // Camera first: tiles render around the real
                    // centre immediately instead of a black blank.
                    initialCenter?.let { (lat, lng) ->
                        map.cameraPosition = CameraPosition.Builder()
                            .target(LatLng(lat, lng))
                            .zoom(initialZoom)
                            .build()
                    }
                    map.uiSettings.isCompassEnabled = false
                    map.uiSettings.isLogoEnabled = false
                    map.uiSettings.setAttributionMargins(8, 8, 8, 8)
                    readyMap = map
                    val requestedStyle = latestStyleUrl
                    appliedStyleUrl = requestedStyle
                    map.setStyle(requestedStyle) { style ->
                        if (mapDestroyed ||
                            latestStyleUrl != requestedStyle
                        ) return@setStyle
                        loaded = true
                        readyStyle = style
                        runCatching { latestConfigure(map, style) }
                    }
                }
                mapView
            },
            modifier = Modifier.fillMaxSize()
        )
        if (!loaded && !failed) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.loading),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        if (failed) {
            Text(
                text = stringResource(R.string.his_map_unavailable),
                modifier = Modifier.align(Alignment.Center).padding(16.dp),
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun MapLibreRouteMap(
    segments: List<List<Pair<Double, Double>>>,
    modifier: Modifier,
    fallbackCenter: Pair<Double, Double>? = null,
    waitingForGps: Boolean = false
) {
    // Flattened only for centre/ends/bounds; the line itself is
    // drawn per segment so it never joins across a manual pause.
    val points = remember(segments) { segments.flatten() }
    val route = remember(points) { points.map { LatLng(it.first, it.second) } }
    var cameraFramed by remember { mutableStateOf(false) }
    val center = route.lastOrNull()?.let { it.latitude to it.longitude }
        ?: fallbackCenter
    Box(modifier) {
        MapLibreMapView(
            modifier = Modifier.fillMaxSize(),
            initialCenter = center ?: (30.0444 to 31.2357),
            initialZoom = if (center == null) 12.0 else 16.0,
            updateKey = segments to center
        ) { map, style ->
            // Stable sources/layers: update GeoJSON in place.
            // Removing/re-adding on every GPS fix made tiles and
            // markers flicker/reload. One LineString feature per
            // segment with 2+ points; a lone point in a segment
            // draws no line (the end markers still show it when it
            // is the route's first/last point).
            val lines = segments.filter { it.size >= 2 }.map { segment ->
                Feature.fromGeometry(
                    LineString.fromLngLats(
                        segment.map { Point.fromLngLat(it.second, it.first) }
                    )
                )
            }
            if (lines.isNotEmpty() || style.getSource("route") != null) {
                upsertCollection(
                    style, "route",
                    FeatureCollection.fromFeatures(lines)
                )
                ensureLayer(style,
                    LineLayer("route-line", "route").withProperties(
                        PropertyFactory.lineColor("#00B478"),
                        PropertyFactory.lineWidth(5f)
                    )
                )
            }
            if (route.isNotEmpty()) {
                val ends = FeatureCollection.fromFeatures(
                    listOf(route.first(), route.last()).distinct().map {
                        Feature.fromGeometry(
                            Point.fromLngLat(it.longitude, it.latitude)
                        )
                    }
                )
                upsertCollection(style, "route-ends", ends)
                ensureLayer(style,
                    CircleLayer("route-end-circles", "route-ends").withProperties(
                        PropertyFactory.circleColor("#00B478"),
                        PropertyFactory.circleRadius(7f),
                        PropertyFactory.circleStrokeColor("#FFFFFF"),
                        PropertyFactory.circleStrokeWidth(2f)
                    )
                )
            } else if (center != null) {
                // MUST upsert, never addSource: configure runs on
                // style load AND every updateKey change, and adding
                // a second source with the same id crashes MapLibre
                // natively (centre-Walk crash, GPS on or off).
                upsertSource(
                    style, "route-ends",
                    Feature.fromGeometry(
                        Point.fromLngLat(center.second, center.first)
                    )
                )
                ensureLayer(style,
                    CircleLayer("route-end-circles", "route-ends").withProperties(
                        PropertyFactory.circleColor("#00B478"),
                        PropertyFactory.circleRadius(7f),
                        PropertyFactory.circleStrokeColor("#FFFFFF"),
                        PropertyFactory.circleStrokeWidth(2f)
                    )
                )
            }
            val distinct = route.distinct()
            if (!cameraFramed) when {
                distinct.size >= 2 -> {
                    val bounds = LatLngBounds.Builder().apply {
                        distinct.forEach { include(it) }
                    }.build()
                    map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 64)); cameraFramed = true
                }
                center != null -> {
                    // Live route: ease only if current point left view.
                    val visible = map.projection.visibleRegion.latLngBounds
                    if (!visible.contains(LatLng(center.first, center.second))) {
                        map.easeCamera(CameraUpdateFactory.newLatLngZoom(
                            LatLng(center.first, center.second), 16.0), 500)
                    }
                    cameraFramed = true
                }
            }
        }
        if (waitingForGps) {
            Text(
                text = stringResource(R.string.live_gps_waiting),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(12.dp)
                    .background(
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                        RoundedCornerShape(999.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}

/** Live map: renders immediately, centred on route/last-known/coarse.
 * [segments] are the route's manual-pause-separated segments. */
@Composable
fun LiveRouteMap(
    segments: List<List<Pair<Double, Double>>>,
    fallbackCenter: Pair<Double, Double>?,
    modifier: Modifier = Modifier
) {
    MapLibreRouteMap(
        segments = segments,
        modifier = modifier,
        fallbackCenter = fallbackCenter,
        waitingForGps = segments.all { it.isEmpty() } &&
            fallbackCenter == null
    )
}

/**
 * Consented Buddy live-location map: own marker (green), partner
 * marker (orange), a connector between the two real fixes, and the
 * walk route when one exists. A marker is drawn only for a fix the
 * caller actually has — this composable never invents a partner.
 * Camera follows both markers while [follow] is on; otherwise it
 * only moves on first partner appearance or [recenterNonce] change,
 * so panning the map is not fought on every location update.
 */
@Composable
fun BuddyLiveMap(
    own: Pair<Double, Double>?,
    partner: Pair<Double, Double>?,
    // Manual-pause-separated route segments; each draws its own
    // line, never joined across a break.
    routeSegments: List<List<Pair<Double, Double>>> = emptyList(),
    fallbackCenter: Pair<Double, Double>? = null,
    follow: Boolean = true,
    recenterNonce: Int = 0,
    modifier: Modifier = Modifier
) {
    val routePoints = remember(routeSegments) { routeSegments.flatten() }
    val center = own ?: partner ?: routePoints.lastOrNull()
        ?: fallbackCenter
    var lastCameraKey by remember { mutableStateOf<String?>(null) }
    var shownOwn by remember { mutableStateOf(own) }
    var shownPartner by remember { mutableStateOf(partner) }
    LaunchedEffect(own, partner) {
        val fromOwn = shownOwn; val fromPartner = shownPartner
        val steps = 8
        for (i in 1..steps) {
            val t = i.toFloat() / steps
            fun lerp(a: Pair<Double,Double>?, b: Pair<Double,Double>?) =
                if (a == null || b == null) b else
                    (a.first + (b.first-a.first)*t) to (a.second + (b.second-a.second)*t)
            shownOwn = lerp(fromOwn, own)
            shownPartner = lerp(fromPartner, partner)
            kotlinx.coroutines.delay(70)
        }
        shownOwn = own; shownPartner = partner
    }
    val own = shownOwn
    val partner = shownPartner
    Box(modifier) {
        MapLibreMapView(
            modifier = Modifier.fillMaxSize(),
            initialCenter = center ?: (30.0444 to 31.2357),
            initialZoom = if (center == null) 12.0 else 16.0,
            updateKey = listOf(
                own, partner, routeSegments.size,
                routePoints.size, routePoints.lastOrNull(),
                follow, recenterNonce
            )
        ) { map, style ->
            // Stable sources/layers updated in place (no reload).
            // One LineString feature per segment with 2+ points.
            val lines = routeSegments.filter { it.size >= 2 }
                .map { segment ->
                    Feature.fromGeometry(
                        LineString.fromLngLats(
                            segment.map {
                                Point.fromLngLat(it.second, it.first)
                            }
                        )
                    )
                }
            if (lines.isNotEmpty() ||
                style.getSource("buddy-route") != null
            ) {
                upsertCollection(
                    style, "buddy-route",
                    FeatureCollection.fromFeatures(lines)
                )
                ensureLayer(style,
                    LineLayer("buddy-route-line", "buddy-route")
                        .withProperties(
                            PropertyFactory.lineColor("#00B478"),
                            PropertyFactory.lineWidth(5f)
                        )
                )
            }
            if (own != null && partner != null) {
                val connector = LineString.fromLngLats(
                    listOf(
                        Point.fromLngLat(own.second, own.first),
                        Point.fromLngLat(partner.second, partner.first)
                    )
                )
                upsertSource(style, "buddy-connector", Feature.fromGeometry(connector))
                ensureLayer(style,
                    LineLayer("buddy-connector-line", "buddy-connector")
                        .withProperties(
                            PropertyFactory.lineColor("#FF7A00"),
                            PropertyFactory.lineWidth(3f),
                            PropertyFactory.lineOpacity(0.85f)
                        )
                )
            }
            fun addMarker(
                sourceId: String,
                layerId: String,
                point: Pair<Double, Double>,
                color: String
            ) {
                upsertSource(style, sourceId,
                    Feature.fromGeometry(Point.fromLngLat(point.second, point.first)))
                ensureLayer(style,
                    CircleLayer(layerId, sourceId).withProperties(
                        PropertyFactory.circleColor(color),
                        PropertyFactory.circleRadius(9f),
                        PropertyFactory.circleStrokeColor("#FFFFFF"),
                        PropertyFactory.circleStrokeWidth(3f)
                    )
                )
            }
            partner?.let {
                addMarker(
                    "buddy-partner", "buddy-partner-circle",
                    it, "#FF7A00"
                )
            }
            own?.let {
                addMarker("buddy-own", "buddy-own-circle", it, "#00B478")
            }

            val cameraKey = listOf(
                follow.toString(),
                recenterNonce.toString(),
                own?.let {
                    "%.5f,%.5f".format(
                        java.util.Locale.US, it.first, it.second
                    )
                } ?: "no-own",
                partner?.let {
                    "%.5f,%.5f".format(
                        java.util.Locale.US, it.first, it.second
                    )
                } ?: "no-partner"
            ).joinToString("|")
            val visibleBounds = map.projection.visibleRegion.latLngBounds
            val outsideView = listOfNotNull(own, partner).any {
                !visibleBounds.contains(LatLng(it.first, it.second))
            }
            val shouldMove = (follow && outsideView) || lastCameraKey == null ||
                lastCameraKey?.substringBefore("|") !=
                    follow.toString() ||
                lastCameraKey?.split("|")?.getOrNull(1) !=
                    recenterNonce.toString() ||
                (partner != null &&
                    lastCameraKey?.endsWith("no-partner") == true)
            if (shouldMove && center != null) {
                lastCameraKey = cameraKey
                if (own != null && partner != null && own != partner) {
                    val bounds = LatLngBounds.Builder()
                        .include(LatLng(own.first, own.second))
                        .include(LatLng(partner.first, partner.second))
                        .build()
                    map.easeCamera(
                        CameraUpdateFactory.newLatLngBounds(bounds, 72),
                        600
                    )
                } else {
                    map.easeCamera(
                        CameraUpdateFactory.newLatLngZoom(
                            LatLng(center.first, center.second),
                            if (own != null && partner != null) 17.0
                            else 16.0
                        ),
                        600
                    )
                }
            }
        }
        if (own == null && partner == null && routePoints.isEmpty() &&
            fallbackCenter == null
        ) {
            Text(
                text = stringResource(R.string.live_gps_waiting),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(12.dp)
                    .background(
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                        RoundedCornerShape(999.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
private fun MapLibreSearchAreaMap(
    centerLat: Double,
    centerLng: Double,
    radiusKm: Int,
    modifier: Modifier
) {
    val center = remember(centerLat, centerLng) { LatLng(centerLat, centerLng) }
    MapLibreMapView(
        modifier = modifier,
        initialCenter = centerLat to centerLng,
        initialZoom = when {
            radiusKm <= 1 -> 14.0
            radiusKm <= 3 -> 12.5
            else -> 11.5
        },
        updateKey = Triple(centerLat, centerLng, radiusKm)
    ) { map, style ->
        listOf("search-area-line", "search-center-dot").forEach {
            runCatching { style.removeLayer(it) }
        }
        listOf("search-area", "search-center").forEach {
            runCatching { style.removeSource(it) }
        }
        val circlePoints = (0..64).map { i ->
            val angle = i * 2.0 * PI / 64.0
            val dLat = radiusKm * 1000.0 * cos(angle) / 111320.0
            val dLng = radiusKm * 1000.0 * kotlin.math.sin(angle) /
                (111320.0 * cos(Math.toRadians(centerLat)).coerceAtLeast(0.2))
            Point.fromLngLat(centerLng + dLng, centerLat + dLat)
        }
        style.addSource(
            GeoJsonSource(
                "search-area",
                Feature.fromGeometry(LineString.fromLngLats(circlePoints))
            )
        )
        style.addLayer(
            LineLayer("search-area-line", "search-area").withProperties(
                PropertyFactory.lineColor("#00B478"),
                PropertyFactory.lineWidth(3f)
            )
        )
        style.addSource(
            GeoJsonSource(
                "search-center",
                Feature.fromGeometry(
                    Point.fromLngLat(centerLng, centerLat)
                )
            )
        )
        style.addLayer(
            CircleLayer("search-center-dot", "search-center").withProperties(
                PropertyFactory.circleColor("#00B478"),
                PropertyFactory.circleRadius(8f),
                PropertyFactory.circleStrokeColor("#FFFFFF"),
                PropertyFactory.circleStrokeWidth(2f)
            )
        )
        val zoom = when {
            radiusKm <= 1 -> 14.0
            radiusKm <= 3 -> 12.5
            else -> 11.5
        }
        map.cameraPosition = CameraPosition.Builder()
            .target(center).zoom(zoom).build()
    }
}
