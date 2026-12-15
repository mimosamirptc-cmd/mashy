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
 * Mashy maps: MapLibre + OpenFreeMap Liberty vector tiles.
 * No API key, no billing account, no paid APIs. The old static
 * raster-tile implementation (Esri dark / OSM light) was removed
 * before Play release; only the MapLibre path ships.
 */

/** Walked route on the map. Empty points render an empty box. */
@Composable
fun RouteMap(points: List<Pair<Double, Double>>, modifier: Modifier = Modifier) {
    if (points.isEmpty()) {
        Box(modifier)
        return
    }
    MapLibreRouteMap(points, modifier)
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

private const val OPENFREEMAP_STYLE =
    "https://tiles.openfreemap.org/styles/liberty"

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
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        var destroyed = false
        fun destroyOnce() {
            if (destroyed) return
            destroyed = true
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
                    map.setStyle(OPENFREEMAP_STYLE) { style ->
                        loaded = true
                        readyMap = map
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
    points: List<Pair<Double, Double>>,
    modifier: Modifier,
    fallbackCenter: Pair<Double, Double>? = null,
    waitingForGps: Boolean = false
) {
    val route = remember(points) { points.map { LatLng(it.first, it.second) } }
    val center = route.lastOrNull()?.let { it.latitude to it.longitude }
        ?: fallbackCenter
    Box(modifier) {
        MapLibreMapView(
            modifier = Modifier.fillMaxSize(),
            initialCenter = center ?: (30.0444 to 31.2357),
            initialZoom = if (center == null) 12.0 else 16.0,
            updateKey = points to center
        ) { map, style ->
            // Idempotent redraw: live route points arrive over time.
            listOf("route-line", "route-end-circles").forEach {
                runCatching { style.removeLayer(it) }
            }
            listOf("route", "route-ends").forEach {
                runCatching { style.removeSource(it) }
            }
            if (route.size >= 2) {
                val line = LineString.fromLngLats(
                    route.map { Point.fromLngLat(it.longitude, it.latitude) }
                )
                style.addSource(GeoJsonSource("route", Feature.fromGeometry(line)))
                style.addLayer(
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
                style.addSource(GeoJsonSource("route-ends", ends))
                style.addLayer(
                    CircleLayer("route-end-circles", "route-ends").withProperties(
                        PropertyFactory.circleColor("#00B478"),
                        PropertyFactory.circleRadius(7f),
                        PropertyFactory.circleStrokeColor("#FFFFFF"),
                        PropertyFactory.circleStrokeWidth(2f)
                    )
                )
            } else if (center != null) {
                style.addSource(
                    GeoJsonSource(
                        "route-ends",
                        Feature.fromGeometry(
                            Point.fromLngLat(center.second, center.first)
                        )
                    )
                )
                style.addLayer(
                    CircleLayer("route-end-circles", "route-ends").withProperties(
                        PropertyFactory.circleColor("#00B478"),
                        PropertyFactory.circleRadius(7f),
                        PropertyFactory.circleStrokeColor("#FFFFFF"),
                        PropertyFactory.circleStrokeWidth(2f)
                    )
                )
            }
            val distinct = route.distinct()
            when {
                distinct.size >= 2 -> {
                    val bounds = LatLngBounds.Builder().apply {
                        distinct.forEach { include(it) }
                    }.build()
                    map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 64))
                }
                center != null -> map.moveCamera(
                    CameraUpdateFactory.newLatLngZoom(
                        LatLng(center.first, center.second), 16.0
                    )
                )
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

/** Live map: renders immediately, centred on route/last-known/coarse. */
@Composable
fun LiveRouteMap(
    points: List<Pair<Double, Double>>,
    fallbackCenter: Pair<Double, Double>?,
    modifier: Modifier = Modifier
) {
    MapLibreRouteMap(
        points = points,
        modifier = modifier,
        fallbackCenter = fallbackCenter,
        waitingForGps = points.isEmpty() && fallbackCenter == null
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
    routePoints: List<Pair<Double, Double>> = emptyList(),
    fallbackCenter: Pair<Double, Double>? = null,
    follow: Boolean = true,
    recenterNonce: Int = 0,
    modifier: Modifier = Modifier
) {
    val center = own ?: partner ?: routePoints.lastOrNull()
        ?: fallbackCenter
    var lastCameraKey by remember { mutableStateOf<String?>(null) }
    Box(modifier) {
        MapLibreMapView(
            modifier = Modifier.fillMaxSize(),
            initialCenter = center ?: (30.0444 to 31.2357),
            initialZoom = if (center == null) 12.0 else 16.0,
            updateKey = listOf(
                own, partner, routePoints.size,
                routePoints.lastOrNull(), follow, recenterNonce
            )
        ) { map, style ->
            listOf(
                "buddy-route-line", "buddy-connector-line",
                "buddy-own-circle", "buddy-partner-circle"
            ).forEach { runCatching { style.removeLayer(it) } }
            listOf(
                "buddy-route", "buddy-connector",
                "buddy-own", "buddy-partner"
            ).forEach { runCatching { style.removeSource(it) } }

            if (routePoints.size >= 2) {
                val line = LineString.fromLngLats(
                    routePoints.map {
                        Point.fromLngLat(it.second, it.first)
                    }
                )
                style.addSource(
                    GeoJsonSource(
                        "buddy-route", Feature.fromGeometry(line)
                    )
                )
                style.addLayer(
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
                style.addSource(
                    GeoJsonSource(
                        "buddy-connector",
                        Feature.fromGeometry(connector)
                    )
                )
                style.addLayer(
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
                style.addSource(
                    GeoJsonSource(
                        sourceId,
                        Feature.fromGeometry(
                            Point.fromLngLat(point.second, point.first)
                        )
                    )
                )
                style.addLayer(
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
            val shouldMove = follow || lastCameraKey == null ||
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
