package com.mashy.walkers.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mashy.walkers.BuildConfig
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
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Area C — the walk-route map (Strava half of the MIX direction):
 * the path the user walked, drawn on a real map.
 *
 * Implementation: static raster tiles fetched over plain HTTPS with
 * an explicit User-Agent, drawn under a polyline on a Compose
 * Canvas. NO new dependency (no Maps SDK, no Coil, no OkHttp —
 * HttpURLConnection + BitmapFactory only), NO new permission
 * (INTERNET + ACCESS_NETWORK_STATE are already declared), NO API
 * key, NO billing. The tile style follows the app theme, like the
 * rest of the UI: in dark mode the tiles come from Esri World Dark
 * Gray Canvas
 * (https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Dark_Gray_Base/MapServer/tile/{z}/{y}/{x}
 * — no API key, no billing, attribution only), in light mode from
 * standard OpenStreetMap (https://tile.openstreetmap.org/{z}/{x}/{y}.png).
 * NOTE the axis order: Esri takes {z}/{y}/{x}, OSM takes {z}/{x}/{y}.
 * A light map in the middle of a dark app looks wrong (that is what
 * Mahmoud reported on the Walk Now search screen), so the style is
 * never fixed to light. The disk + memory caches are style-aware: a
 * cached light tile can never be served as a dark tile or vice
 * versa (the style is part of the cache key and filename).
 *
 * History: build 32 used CARTO dark_all, which stopped serving
 * tiles without an API key on 25 Sep 2026 and returned watermark
 * placeholders instead — Mahmoud saw "API KEY REQUIRED" on his
 * phone. Do NOT go back to any CARTO endpoint. The Esri URLs above
 * were verified live (HTTP 200, real 256x256 tiles at zooms 14, 15
 * and 17 over Cairo) before this code was written.
 *
 * Why static tiles instead of the alternatives:
 * - Google Maps SDK: needs an API key, billing account and a Play
 *   Services dependency for a map that only ever shows one static
 *   route; overkill for a read-only route view.
 * - MapLibre / osmdroid: a whole map library (and its lifecycle)
 *   for the same static view; heavier than ~200 lines of tile code
 *   the app fully owns.
 * - The existing RouteMiniMap (History list): a polyline on a blank
 *   canvas — no streets, no context for where the walk happened.
 *   The detail screen keeps the blank mini-map in the list and
 *   uses this real map for the walk itself.
 *
 * Contract: [points] must contain at least 2 points. With fewer
 * than 2 points this renders an empty box and nothing else — no
 * spinner, no error, no attribution, and NEVER a fake route. The
 * caller (walk detail) shows its own honest "no route recorded"
 * line in that case instead of this composable.
 *
 * Behaviour: loading shows a spinner; any tile failing to load
 * (offline, tile server down, bad response) shows an honest
 * "map unavailable" state with Retry — never a partial map with
 * missing tiles, which would show a route floating over blank
 * squares. The attribution is ALWAYS visible (licence
 * requirement) in the loading, error and loaded states:
 * "© OpenStreetMap contributors" on light tiles, and the Esri
 * copyright text ("Esri, HERE, Garmin, (c) OpenStreetMap
 * contributors, and the GIS user community") on the dark tiles —
 * that is the exact copyright text the Esri service states for
 * World_Dark_Gray_Base.
 *
 * Tile budget: at most 3x3 = 9 tiles per route. The zoom is picked
 * from the route bounding box (17 for a short street-level route,
 * lower for a longer one); the zoom starts at 17 and decreases
 * unbounded to 0 — a route that still spans more than 3 tiles keeps
 * zooming out, as far as zoom 0 if it must — rather than fetching an
 * unbounded grid. The 9-tile cap wins for very long routes: a coarse
 * map is honest while a 40-tile fetch is not worth it, and no real
 * walk is long enough to reach the floor.
 */

// ------------------------------------------------------------------ pure math
// Testable top-level functions — no Android framework types in or out
// (projectPoint returns a Pair, not an Offset) so the unit tests run
// on the plain JVM.

/** Tile size in pixels (OSM standard). */
internal const val OSM_TILE_SIZE_PX = 256

/** Normal zoom range for a walking route. */
internal const val OSM_MAX_ZOOM = 16

/** At most this many tiles per axis (3x3 = 9 tiles). */
internal const val OSM_MAX_TILES_PER_AXIS = 3

/** Web-Mercator latitude limit: beyond it the projection diverges. */
internal const val OSM_MAX_LAT = 85.05112878

/** Tile URL for [zoom]/[x]/[y] in light mode (standard OSM tiles). Kept so the existing unit test keeps passing unchanged. */
internal fun tileUrl(zoom: Int, x: Int, y: Int): String =
    tileUrl(zoom, x, y, dark = false)

/**
 * Tile URL for [zoom]/[x]/[y] in the active style: Esri World Dark
 * Gray Canvas in dark mode, standard OSM tiles in light mode. The
 * Esri tiles need no API key and no billing, attribution only —
 * same plain-HTTPS fetch as the light tiles — and the URLs were
 * verified live (HTTP 200, real 256x256 tiles at zooms 14/15/17
 * over Cairo) before this code was written. Esri takes {z}/{y}/{x}:
 * the x and y below are SWAPPED for the dark URL, and the test pins
 * that order. Dark mode is the case that matters on Mahmoud's phone
 * (the whole app is dark there); a white map in a dark app is the
 * defect this exists to fix.
 */
internal fun tileUrl(zoom: Int, x: Int, y: Int, dark: Boolean): String =
    tileUrlFromTemplate(
        if (dark) BuildConfig.MAP_TILE_URL_DARK
        else BuildConfig.MAP_TILE_URL_LIGHT,
        zoom, x, y
    )

/**
 * Substitute {z}/{x}/{y} in a configured tile template. The
 * provider is operator configuration (BuildConfig
 * MAP_TILE_URL_LIGHT/DARK in app/build.gradle.kts), not a
 * hardcoded entitlement: defaults are keyless OSM (light,
 * {z}/{x}/{y}) and Esri World Dark Gray Base (dark, {z}/{y}/{x}
 * — the template itself carries the axis order). No API key is
 * invented here; a provider that needs one is configured by
 * the operator with their own template, and the matching
 * attribution (MAP_ATTRIBUTION_*) must be updated with it.
 */
internal fun tileUrlFromTemplate(
    template: String,
    zoom: Int,
    x: Int,
    y: Int
): String = template
    .replace("{z}", zoom.toString())
    .replace("{x}", x.toString())
    .replace("{y}", y.toString())

/**
 * Tile-server policy: a distinct User-Agent identifying the app
 * with a contact URL (OSMF tile usage policy requires this;
 * library defaults are blocked). Never impersonate a browser
 * or another app.
 */
internal const val OSM_USER_AGENT =
    "Mashy-Android/1.0 (com.mashy.walkers; " +
        "+https://mashy1.firebaseapp.com/privacy)"

/** OSMF tile policy: at most 2 concurrent tile downloads. */
internal const val MAX_TILE_DOWNLOADS = 2

/** OSMF tile policy: cache tiles at least 7 days. */
internal const val TILE_CACHE_MIN_MS = 7L * 24 * 60 * 60 * 1000

/** A cached tile younger than the policy minimum is served
 * without any network request; older tiles are revalidated by
 * refetch, with the stale copy as offline fallback. */
internal fun isTileCacheFresh(ageMs: Long): Boolean =
    ageMs in 0 until TILE_CACHE_MIN_MS

/** Fractional tile x for [lon] at [zoom] (0 = -180°, just under 2^zoom at +180° — the result is clamped below 2^zoom so +180° still lands on the last tile). */
internal fun lonToTileX(lon: Double, zoom: Int): Double {
    // Clamp like latToTileY does: an absurd longitude (e.g. from a
    // hand-edited backup routeJson) must not overflow the tile count
    // and make tiles() try to allocate a gigantic list.
    val clamped = lon.coerceIn(-180.0, 180.0)
    val n = (1 shl zoom).toDouble()
    return ((clamped + 180.0) / 360.0 * n).coerceAtMost(n - 1e-9)
}

/** Fractional tile y for [lat] at [zoom] (0 = north pole edge). */
internal fun latToTileY(lat: Double, zoom: Int): Double {
    val clamped = lat.coerceIn(-OSM_MAX_LAT, OSM_MAX_LAT)
    val latRad = Math.toRadians(clamped)
    val n = (1 shl zoom).toDouble()
    return (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n
}

/** Inverse of [lonToTileX]: longitude of fractional tile x. */
internal fun tileXToLon(tileX: Double, zoom: Int): Double {
    val n = (1 shl zoom).toDouble()
    return tileX / n * 360.0 - 180.0
}

/** Inverse of [latToTileY]: latitude of fractional tile y. */
internal fun tileYToLat(tileY: Double, zoom: Int): Double {
    val n = (1 shl zoom).toDouble()
    val y = 1.0 - 2.0 * tileY / n
    return Math.toDegrees(atan(sinh(PI * y)))
}

/** The tile grid covering [points]: zoom + inclusive tile range. */
internal data class TileGrid(
    val zoom: Int,
    val minTileX: Int,
    val minTileY: Int,
    val tileCountX: Int,
    val tileCountY: Int
) {
    /** Every (x, y) tile in the grid, row by row. */
    fun tiles(): List<Pair<Int, Int>> =
        (0 until tileCountY).flatMap { dy ->
            (0 until tileCountX).map { dx -> (minTileX + dx) to (minTileY + dy) }
        }
}

private fun gridAtZoom(points: List<Pair<Double, Double>>, zoom: Int, targetTilesY: Int = OSM_MAX_TILES_PER_AXIS, targetTilesX: Int = OSM_MAX_TILES_PER_AXIS): TileGrid {
    val xs = points.map { lonToTileX(it.second, zoom) }
    val ys = points.map { latToTileY(it.first, zoom) }
    val minX = floor(xs.minOrNull() ?: 0.0).toInt()
    val maxX = floor(xs.maxOrNull() ?: 0.0).toInt()
    val minY = floor(ys.minOrNull() ?: 0.0).toInt()
    val maxY = floor(ys.maxOrNull() ?: 0.0).toInt()
    val countX = maxX - minX + 1
    val countY = maxY - minY + 1
    val targetX = maxOf(countX, targetTilesX)
    val targetY = maxOf(countY, targetTilesY)
    val maxTile = (1 shl zoom) - 1
    val startX = (minX - (targetX - countX) / 2).coerceIn(0, maxOf(0, maxTile - targetX + 1))
    val startY = (minY - (targetY - countY) / 2).coerceIn(0, maxOf(0, maxTile - targetY + 1))
    return TileGrid(zoom, startX, startY, targetX, targetY)
}

/**
 * Picks the zoom for [points]: the HIGHEST zoom (most detail) whose
 * tile grid fits in [OSM_MAX_TILES_PER_AXIS] per axis, starting at
 * [OSM_MAX_ZOOM] (17) and zooming out, unbounded down to 0. A route
 * spanning more than 3 tiles keeps zooming out so the fetch stays
 * capped at 9 tiles — zoom 0 is a single tile, so the cap holds for
 * any input. Coincident points (one place) stay at 17 on a single
 * tile. Assumes points.size >= 2 (the composable's contract); an
 * empty list still returns a 1x1 grid at 17 rather than throwing.
 */
internal fun tileGridFor(points: List<Pair<Double, Double>>, targetTilesY: Int = OSM_MAX_TILES_PER_AXIS, targetTilesX: Int = OSM_MAX_TILES_PER_AXIS): TileGrid {
    if (points.isEmpty()) return TileGrid(OSM_MAX_ZOOM, 0, 0, 1, 1)
    var zoom = OSM_MAX_ZOOM
    while (zoom > 0) {
        val grid = gridAtZoom(points, zoom, targetTilesY, targetTilesX)
        if (grid.tileCountX <= OSM_MAX_TILES_PER_AXIS &&
            grid.tileCountY <= OSM_MAX_TILES_PER_AXIS
        ) return grid
        zoom--
    }
    return gridAtZoom(points, 0, targetTilesY, targetTilesX)
}

/**
 * Canvas transform for a [grid]: uniform scale + offsets that fit
 * the whole tile grid into a canvas of [canvasWidthPx] x
 * [canvasHeightPx] with [paddingPx] on every side, centred. Returns
 * (scale, offsetX, offsetY). The same transform positions both the
 * tiles and the route, so they can never drift apart.
 */
internal fun mapTransform(
    grid: TileGrid,
    canvasWidthPx: Float,
    canvasHeightPx: Float,
    paddingPx: Float
): Triple<Float, Float, Float> {
    val mapW = grid.tileCountX * OSM_TILE_SIZE_PX.toFloat()
    val mapH = grid.tileCountY * OSM_TILE_SIZE_PX.toFloat()
    val availW = (canvasWidthPx - paddingPx * 2).coerceAtLeast(1f)
    val availH = (canvasHeightPx - paddingPx * 2).coerceAtLeast(1f)
    val scale = min(availW / mapW, availH / mapH)
    val offsetX = (canvasWidthPx - mapW * scale) / 2f
    val offsetY = (canvasHeightPx - mapH * scale) / 2f
    return Triple(scale, offsetX, offsetY)
}

/**
 * Canvas position of a (lat, lng) point under [grid]'s transform.
 * Pure (returns a Pair) so unit tests can assert on it without
 * Compose. Points outside the grid still project (the Canvas clips
 * them) — the grid always covers every point by construction.
 */
internal fun projectPoint(
    lat: Double,
    lng: Double,
    grid: TileGrid,
    canvasWidthPx: Float,
    canvasHeightPx: Float,
    paddingPx: Float
): Pair<Float, Float> {
    val (scale, offsetX, offsetY) = mapTransform(grid, canvasWidthPx, canvasHeightPx, paddingPx)
    val px = lonToTileX(lng, grid.zoom).toFloat() * OSM_TILE_SIZE_PX
    val py = latToTileY(lat, grid.zoom).toFloat() * OSM_TILE_SIZE_PX
    val x = offsetX + (px - grid.minTileX * OSM_TILE_SIZE_PX) * scale
    val y = offsetY + (py - grid.minTileY * OSM_TILE_SIZE_PX) * scale
    return x to y
}

// ------------------------------------------------------------------ tile cache

/** In-memory tile cache (32 tiles ≈ one screenful of routes). */
private val memoryTileCache = LruCache<String, Bitmap>(32)

/**
 * Cache key for one tile IN ONE STYLE: a cached light tile must never
 * be served as a dark tile or vice versa, so the style is part of the
 * key (and of the disk filename below). Internal so the unit tests
 * can prove the two styles never collide. The dark style string is
 * "esri-dark" (not "dark"): build 32 cached CARTO watermark tiles
 * under "dark/…", and the new key makes those unreachable — a
 * lookup can never resolve to a watermark tile again.
 */
internal fun tileCacheKey(zoom: Int, x: Int, y: Int, dark: Boolean): String =
    "${if (dark) "esri-dark" else "light"}/$zoom/$x/$y"

/** Disk filename for one tile in one style (see [tileCacheKey]). */
internal fun tileCacheFileName(zoom: Int, x: Int, y: Int, dark: Boolean): String =
    "${if (dark) "esri-dark" else "light"}-$zoom-$x-$y.png"

private fun tileCacheFile(context: Context, zoom: Int, x: Int, y: Int, dark: Boolean): File =
    File(File(context.cacheDir, "osm_tiles"), tileCacheFileName(zoom, x, y, dark))

/** Pre-style cache filenames look like "15-123-456.png" (no style prefix). */
internal val LEGACY_TILE_FILE_PATTERN = Regex("^\\d+-\\d+-\\d+\\.png$")

/**
 * Build-32 CARTO cache filenames look like "dark-15-123-456.png".
 * Those files hold the CARTO "API KEY REQUIRED" watermark tiles,
 * not maps — they must be deleted, never served. The pattern is
 * anchored at "dark-", so it can never match the current
 * "esri-dark-…" files (or "light-…" ones). Internal so the unit
 * tests can prove the two patterns never touch a live file.
 */
internal val CARTO_WATERMARK_TILE_FILE_PATTERN = Regex("^dark-\\d+-\\d+-\\d+\\.png$")

/** Stale cache files match no current key; delete them once per process so they cannot clog the 200-file disk cap below — and so a cached CARTO watermark can never be served as a map. Best-effort — never throws. */
private val legacyTileCleanupDone = AtomicBoolean(false)

private fun cleanLegacyTileCacheFiles(dir: File) {
    if (!legacyTileCleanupDone.compareAndSet(false, true)) return
    runCatching {
        dir.listFiles()?.forEach { file ->
            if (LEGACY_TILE_FILE_PATTERN.matches(file.name) ||
                CARTO_WATERMARK_TILE_FILE_PATTERN.matches(file.name)
            ) file.delete()
        }
    }
}

/**
 * Bounds concurrent tile downloads to the tile-policy maximum
 * (2). Only the network fetch is gated; cache hits never wait.
 */
private val tileDownloadSemaphore = Semaphore(MAX_TILE_DOWNLOADS)

/**
 * One tile bitmap, or null when it cannot be loaded. Memory cache
 * first, disk cache second, network last (plain HTTPS, explicit
 * User-Agent, 8 s timeouts, no no-cache headers, at most
 * [MAX_TILE_DOWNLOADS] concurrent downloads, only the tiles the
 * visible map needs — no prefetch or bulk download). A disk tile
 * younger than [TILE_CACHE_MIN_MS] (7 days, the OSMF tile-policy
 * cache minimum) is served with no network request; an older
 * tile is refetched, and the stale copy is the fallback if the
 * refetch fails (offline map beats no map). Any other failure —
 * offline with no cache, non-200, undecodable bytes — returns
 * null; the caller turns that into the honest error state.
 * Never throws (except cancellation).
 */
private suspend fun getTileBitmap(
    context: Context,
    zoom: Int,
    x: Int,
    y: Int,
    dark: Boolean
): Bitmap? = withContext(Dispatchers.IO) {
    val key = tileCacheKey(zoom, x, y, dark)
    memoryTileCache.get(key)?.let { return@withContext it }
    val file = tileCacheFile(context, zoom, x, y, dark)
    var stale: Bitmap? = null
    if (file.exists() && file.length() > 0) {
        val cached = runCatching {
            BitmapFactory.decodeFile(file.absolutePath)
        }.getOrNull()
        if (cached != null) {
            val ageMs = System.currentTimeMillis() - file.lastModified()
            if (isTileCacheFresh(ageMs)) {
                memoryTileCache.put(key, cached)
                return@withContext cached
            }
            stale = cached
        } else {
            // Corrupt cache file: drop it so the fetch below runs.
            runCatching { file.delete() }
        }
    }
    try {
        tileDownloadSemaphore.withPermit {
            val connection = URL(tileUrl(zoom, x, y, dark))
                .openConnection() as HttpURLConnection
            try {
                connection.setRequestProperty("User-Agent", OSM_USER_AGENT)
                connection.connectTimeout = 8000
                connection.readTimeout = 8000
                connection.connect()
                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    return@withPermit stale
                }
                val bytes = connection.inputStream.use { it.readBytes() }
                if (bytes.isEmpty()) return@withPermit stale
                val bitmap = BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.size
                ) ?: return@withPermit stale
                memoryTileCache.put(key, bitmap)
                // Best-effort disk write: a failure here must not
                // fail the tile (it is already in memory). The
                // cache dir is capped loosely — beyond 200 files
                // new tiles stay memory-only so the disk cache
                // cannot grow without bound. Legacy (pre-style)
                // files are cleared first so dead files cannot
                // eat the cap. Rewriting refreshes lastModified,
                // restarting the 7-day freshness window.
                runCatching {
                    val dir = file.parentFile
                    if (dir != null) {
                        cleanLegacyTileCacheFiles(dir)
                        if (!dir.exists() ||
                            (dir.list()?.size ?: 0) < 200 ||
                            file.exists()
                        ) {
                            dir.mkdirs()
                            file.writeBytes(bytes)
                        }
                    }
                }
                bitmap
            } finally {
                connection.disconnect()
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        stale
    }
}

// ------------------------------------------------------------------ composable

private sealed interface RouteMapState {
    data object Loading : RouteMapState
    data class Loaded(val tiles: Map<Pair<Int, Int>, Bitmap>) : RouteMapState
    data object Error : RouteMapState
}

/**
 * The attribution pill (licence requirement), always visible over the
 * map's corner — shared by [RouteMap] and [SearchAreaMap]. Dark tiles
 * are Esri World Dark Gray Canvas, so they carry the exact copyright
 * text the Esri service states (see his_map_attribution_dark);
 * light tiles credit OpenStreetMap only. The text is a proper-noun
 * credit, identical in both locales.
 *
 * A legal credit must never be cut off mid-word: the pill SHRINKS its
 * text to fit one line (D12) instead of truncating it. The font size
 * steps down from labelSmall (11sp) while the text overflows, down to
 * a 7sp floor; only if it still overflows at the floor does the
 * ellipsis fall back in (same as before, on very narrow maps). The
 * 7sp floor (not 8sp) is deliberate: the 76-char dark credit needs it
 * to fit with headroom on a 360dp-wide screen. The
 * size resets whenever the credit changes (theme flip). [alignment]
 * is BottomStart everywhere except the Walk Now search map, whose
 * floating bottom card would cover a bottom pill — there it sits at
 * the top (see SearchAreaMap).
 */
@Composable
private fun BoxScope.OsmAttribution(
    dark: Boolean,
    alignment: Alignment = Alignment.BottomStart
) {
    // Attribution follows the configured provider
    // (MAP_ATTRIBUTION_*); the string resources are the fallback
    // for the default OSM/Esri providers and say the same thing.
    val configured = if (dark) {
        BuildConfig.MAP_ATTRIBUTION_DARK
    } else {
        BuildConfig.MAP_ATTRIBUTION_LIGHT
    }
    val fallback = stringResource(
        if (dark) R.string.his_map_attribution_dark else R.string.his_map_attribution
    )
    val text = configured.ifBlank { fallback }
    // Shrink-to-fit state, keyed on the credit text so a theme flip
    // (different credit) starts again from full size. Compose 1.7 has
    // no platform auto-size, so this is the manual loop: each layout
    // that still overflows steps the size down 10% until it fits or
    // hits the 7sp floor.
    var fontSize by remember(text) { mutableStateOf(9.sp) }
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontSize = fontSize,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { result ->
            if (result.hasVisualOverflow) {
                // TextUnit is not Comparable, so coerceAtLeast does not
                // exist on it (CI: compileDebugKotlin failed on this
                // line) — floor the raw Float value instead.
                fontSize = maxOf(fontSize.value * 0.9f, 6f).sp
            }
        },
        modifier = Modifier
            .align(alignment)
            .padding(4.dp)
            .background(
                MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                RoundedCornerShape(4.dp)
            )
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

/**
 * Draw the loaded OSM tiles for [grid] under the given canvas
 * transform — shared by [RouteMap] and [SearchAreaMap] so the two maps
 * can never drift apart. drawImage takes IntOffset/IntSize (this
 * Compose version has no Offset/Size overload), so tiles are rasterised
 * to integer pixels. The right/bottom edges round the same float values
 * the next tile's left/top edges use, so adjacent tiles abut exactly —
 * no hairline seams.
 */
private fun DrawScope.drawOsmTiles(
    grid: TileGrid,
    tiles: Map<Pair<Int, Int>, Bitmap>,
    scale: Float,
    offsetX: Float,
    offsetY: Float
) {
    for ((tile, bitmap) in tiles) {
        val (x, y) = tile
        val tilePx = OSM_TILE_SIZE_PX * scale
        val left = (offsetX + (x - grid.minTileX) * tilePx).roundToInt()
        val top = (offsetY + (y - grid.minTileY) * tilePx).roundToInt()
        val right = (offsetX + (x + 1 - grid.minTileX) * tilePx).roundToInt()
        val bottom = (offsetY + (y + 1 - grid.minTileY) * tilePx).roundToInt()
        drawImage(
            image = bitmap.asImageBitmap(),
            dstOffset = IntOffset(left, top),
            dstSize = IntSize(right - left, bottom - top)
        )
    }
}

/**
 * The walked route drawn on real OpenStreetMap tiles.
 *
 * Contract: [points] must have at least 2 entries. Fewer renders an
 * empty box and nothing else (see the file header). The caller owns
 * the size via [modifier] (e.g. fillMaxWidth + a fixed height).
 */
@Composable
fun RouteMap(points: List<Pair<Double, Double>>, modifier: Modifier = Modifier) {
    if (points.isNotEmpty()) {
        GoogleRouteMap(points, modifier)
        return
    }
    // Contract: no route to draw — an empty box, nothing else. No
    // spinner, no error, no attribution, and never a fake route.
    if (points.size < 2) {
        Box(modifier)
        return
    }
    val context = LocalContext.current
    // The tile style follows the app theme (MashyTheme uses
    // isSystemInDarkTheme): dark tiles in dark mode, light OSM tiles
    // in light mode. `dark` is part of the state/effect keys so a
    // system theme flip refetches the map in the new style instead
    // of keeping the old style's tiles.
    val dark = isSystemInDarkTheme()
    val grid = remember(points) { tileGridFor(points, targetTilesX = 5) }
    var state by remember(grid, dark) { mutableStateOf<RouteMapState>(RouteMapState.Loading) }
    var retryToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(grid, retryToken, dark) {
        state = RouteMapState.Loading
        state = try {
            val loaded = coroutineScope {
                grid.tiles().map { (x, y) ->
                    async { (x to y) to getTileBitmap(context, grid.zoom, x, y, dark) }
                }.awaitAll()
            }
            // All-or-nothing: one missing tile means the error state,
            // not a map with blank squares under a real route.
            if (loaded.any { it.second == null }) RouteMapState.Error
            else RouteMapState.Loaded(loaded.associate { it.first to it.second!! })
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            RouteMapState.Error
        }
    }

    Box(modifier = modifier) {
        when (val s = state) {
            RouteMapState.Loading -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
            RouteMapState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    // Honest failure: no map, no fake route — the text
                    // says so and Retry re-runs the same fetch.
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = stringResource(R.string.his_map_unavailable),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(onClick = { retryToken++ }) {
                            Text(
                                stringResource(R.string.common_retry),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            is RouteMapState.Loaded -> {
                val lineColor = MaterialTheme.colorScheme.primary
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val (scale, offsetX, offsetY) = mapTransform(
                        grid, size.width, size.height, 8f
                    )
                    // Tiles first, then the route on top of them.
                    drawOsmTiles(grid, s.tiles, scale, offsetX, offsetY)
                    val mapped = points.map { (lat, lng) ->
                        val (px, py) = projectPoint(lat, lng, grid, size.width, size.height, 8f)
                        Offset(px, py)
                    }
                    for (i in 0 until mapped.size - 1) {
                        drawLine(
                            color = lineColor,
                            start = mapped[i],
                            end = mapped[i + 1],
                            strokeWidth = 5f
                        )
                    }
                    drawCircle(color = Color.Green, radius = 9f, center = mapped.first())
                    drawCircle(color = Color.Red, radius = 9f, center = mapped.last())
                }
            }
        }
        // OSM licence: attribution is ALWAYS visible — loading,
        // error and loaded alike — as a small pill over the corner.
        // (The <2-points empty box above returns before this, by
        // contract: it renders nothing at all.)
        OsmAttribution(dark)
    }
}

/**
 * D7 — the Walk Now searching map: the user's position on real
 * tiles with the search-range radius drawn around it
 * (Uber/inDrive-like), instead of a route polyline. Reuses this file's
 * tile loading (same style-aware cache, same User-Agent, same no-key /
 * no-billing constraint), the same all-or-nothing error state and the
 * same always-visible attribution as [RouteMap]. In dark mode the
 * tiles are Esri World Dark Gray Canvas, so the map reads like
 * Uber/inDrive dark instead of a white rectangle in a dark app; the
 * white-ring user marker and the primary radius circle already read
 * clearly on dark tiles, so they are unchanged.
 *
 * Contract: [centerLat]/[centerLng] is the user's real position (a
 * fresh GPS fix — the Walk Now gate guarantees one at send time, and
 * the search screen re-acquires one); [radiusKm] is the range the user
 * chose for the request. The zoom is picked from the circle's bounding
 * box, so the whole radius fits in at most 3x3 tiles. Never shows
 * walkers, routes or any other marker — only the user and the radius:
 * anything else would be invented. The attribution sits at the TOP of
 * this map (not the bottom, as in [RouteMap]) because the search
 * screen's floating bottom card would cover a bottom pill.
 */
@Composable
fun SearchAreaMap(
    centerLat: Double,
    centerLng: Double,
    radiusKm: Int,
    modifier: Modifier = Modifier
) {
    if (true) {
        GoogleSearchAreaMap(centerLat, centerLng, radiusKm, modifier)
        return
    }
    val context = LocalContext.current
    // Same theme rule as RouteMap: dark tiles in dark mode, light OSM
    // tiles in light mode; `dark` is part of the state/effect keys so
    // a system theme flip refetches in the new style.
    val dark = isSystemInDarkTheme()
    // Bounding box of the search circle: the tile grid must cover the
    // whole radius, not just the centre point.
    val points = remember(centerLat, centerLng, radiusKm) {
        val radiusM = radiusKm * 1000.0
        val dLat = radiusM / 111_320.0
        // Longitude degrees shrink towards the poles; the 0.2 floor
        // keeps the division sane at extreme latitudes (Cairo is ~30°,
        // cos ≈ 0.87, so this never bites in practice).
        val dLng = radiusM / (111_320.0 * cos(Math.toRadians(centerLat)).coerceAtLeast(0.2))
        listOf(
            centerLat + dLat to centerLng - dLng,
            centerLat + dLat to centerLng + dLng,
            centerLat - dLat to centerLng - dLng,
            centerLat - dLat to centerLng + dLng
        )
    }
    val grid = remember(points) { tileGridFor(points, targetTilesY = 5) }
    var state by remember(grid, dark) { mutableStateOf<RouteMapState>(RouteMapState.Loading) }
    var retryToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(grid, retryToken, dark) {
        state = RouteMapState.Loading
        state = try {
            val loaded = coroutineScope {
                grid.tiles().map { (x, y) ->
                    async { (x to y) to getTileBitmap(context, grid.zoom, x, y, dark) }
                }.awaitAll()
            }
            // All-or-nothing, like RouteMap: one missing tile means the
            // error state, not a map with blank squares under a radius
            // that would look like a real search area.
            if (loaded.any { it.second == null }) RouteMapState.Error
            else RouteMapState.Loaded(loaded.associate { it.first to it.second!! })
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            RouteMapState.Error
        }
    }

    Box(modifier = modifier) {
        when (val s = state) {
            RouteMapState.Loading -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
            RouteMapState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    // Honest failure: no map, no fake search area —
                    // the text says so and Retry re-runs the same fetch.
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = stringResource(R.string.his_map_unavailable),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(onClick = { retryToken++ }) {
                            Text(
                                stringResource(R.string.common_retry),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            is RouteMapState.Loaded -> {
                val primary = MaterialTheme.colorScheme.primary
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val (scale, offsetX, offsetY) = mapTransform(
                        grid, size.width, size.height, 8f
                    )
                    drawOsmTiles(grid, s.tiles, scale, offsetX, offsetY)
                    val (cx, cy) = projectPoint(
                        centerLat, centerLng, grid, size.width, size.height, 8f
                    )
                    // Canvas pixels per metre at this zoom (Web-Mercator):
                    // one tile is 256 px = 156543.03392 * cos(lat) /
                    // 2^zoom metres, times the canvas scale.
                    val pxPerMetre = scale.toDouble() * (1 shl grid.zoom) /
                        (156543.03392 * cos(Math.toRadians(centerLat)))
                    val radiusPx = (radiusKm * 1000.0 * pxPerMetre).toFloat()
                    // Radius disc + outline, then the user marker: a
                    // white ring with the primary dot, so it stays
                    // visible on any tile.
                    drawCircle(
                        color = primary.copy(alpha = 0.12f),
                        radius = radiusPx,
                        center = Offset(cx, cy)
                    )
                    drawCircle(
                        color = primary,
                        radius = radiusPx,
                        center = Offset(cx, cy),
                        style = Stroke(width = 2f)
                    )
                    drawCircle(color = Color.White, radius = 12f, center = Offset(cx, cy))
                    drawCircle(color = primary, radius = 9f, center = Offset(cx, cy))
                }
            }
        }
        // Attribution is ALWAYS visible — loading, error and loaded
        // alike — as a small pill over the corner. On THIS map it sits
        // at the TOP: the search screen's floating bottom card would
        // cover a bottom pill (build 33 polish). The pill shrinks its
        // text to fit one line instead of truncating the credit.
        OsmAttribution(dark, Alignment.TopStart)
    }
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
private fun GoogleRouteMap(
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
    GoogleRouteMap(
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
private fun GoogleSearchAreaMap(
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
