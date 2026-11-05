package vasuki.nammabmtc.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.maps.model.LatLng
import java.io.File
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

data class MapMarkerData(
    val id: String,
    val position: LatLng,
    val title: String,
    val snippet: String? = null,
    val heading: Float = 0f,
    val isBus: Boolean = true
)

private val busMarkerCache = HashMap<Int, Drawable>()
private var cachedStopDrawable: Drawable? = null

@Composable
fun BusMapView(
    modifier: Modifier = Modifier,
    busMarkers: List<MapMarkerData> = emptyList(),
    stopPositions: List<LatLng> = emptyList(),
    routeGeometry: List<LatLng> = emptyList(),
    focusPosition: LatLng? = null,
    onMarkerClick: (MapMarkerData) -> Unit = {}
) {
    val context = LocalContext.current
    val mapView = remember {
        val config = Configuration.getInstance()
        config.userAgentValue = "${context.packageName}/1.0 (Android; BMTC Transit Tracker)"
        config.osmdroidBasePath = File(context.cacheDir, "osmdroid")
        config.osmdroidTileCache = File(context.cacheDir, "osmdroid/tiles")

        val openStreetMapHttps = XYTileSource(
            "OpenStreetMapHttps",
            0,
            19,
            256,
            ".png",
            arrayOf(
                "https://a.tile.openstreetmap.org/",
                "https://b.tile.openstreetmap.org/",
                "https://c.tile.openstreetmap.org/"
            )
        )

        MapView(context).apply {
            setTileSource(openStreetMapHttps)
            setMultiTouchControls(true)
            setUseDataConnection(true)
            isTilesScaledToDpi = false
            clipToPadding = true
            clipToOutline = true
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 8.0
            maxZoomLevel = 19.0
            controller.setZoom(13.8)
            controller.setCenter(GeoPoint(12.9716, 77.5946))
        }
    }

    DisposableEffect(mapView) {
        mapView.onResume()
        onDispose {
            mapView.onPause()
        }
    }

    LaunchedEffect(focusPosition) {
        if (focusPosition != null &&
            focusPosition.latitude in 11.0..15.5 &&
            focusPosition.longitude in 75.0..80.0
        ) {
            mapView.controller.animateTo(
                GeoPoint(focusPosition.latitude, focusPosition.longitude),
                14.5,
                600L
            )
        }
    }

    LaunchedEffect(stopPositions, routeGeometry) {
        val fitPoints = if (routeGeometry.size >= 2) routeGeometry else stopPositions
        if (fitPoints.size >= 2 && focusPosition == null) {
            val valid = fitPoints.filter { it.latitude in 11.0..15.5 && it.longitude in 75.0..80.0 }
            if (valid.size >= 2) {
                var minLat = Double.MAX_VALUE
                var maxLat = -Double.MAX_VALUE
                var minLon = Double.MAX_VALUE
                var maxLon = -Double.MAX_VALUE
                for (p in valid) {
                    if (p.latitude < minLat) minLat = p.latitude
                    if (p.latitude > maxLat) maxLat = p.latitude
                    if (p.longitude < minLon) minLon = p.longitude
                    if (p.longitude > maxLon) maxLon = p.longitude
                }
                if (minLat < maxLat && minLon < maxLon) {
                    val bbox = BoundingBox(maxLat + 0.015, maxLon + 0.015, minLat - 0.015, minLon - 0.015)
                    mapView.zoomToBoundingBox(bbox, true, 70)
                }
            }
        }
    }

    AndroidView(
        factory = { mapView },
        modifier = modifier
            .fillMaxSize()
            .clipToBounds(),
        update = { map ->
            map.overlays.clear()

            val validStops = stopPositions.filter {
                it.latitude in 11.0..15.5 && it.longitude in 75.0..80.0
            }

            val polylinePoints = if (routeGeometry.size >= 2) {
                routeGeometry.filter { it.latitude in 11.0..15.5 && it.longitude in 75.0..80.0 }
            } else {
                validStops
            }

            if (polylinePoints.size >= 2) {
                val geoPoints = polylinePoints.map { GeoPoint(it.latitude, it.longitude) }
                val polyline = Polyline(map).apply {
                    setPoints(geoPoints)
                    outlinePaint.color = android.graphics.Color.rgb(37, 99, 235)
                    outlinePaint.strokeWidth = 9f
                    outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
                    outlinePaint.strokeJoin = android.graphics.Paint.Join.ROUND
                    outlinePaint.isAntiAlias = true
                }
                map.overlays.add(polyline)
            }

            if (validStops.isNotEmpty()) {
                val stopDrawable = getCachedStopMarkerDrawable(context)
                validStops.forEachIndexed { index, latLng ->
                    val stopMarker = Marker(map).apply {
                        position = GeoPoint(latLng.latitude, latLng.longitude)
                        icon = stopDrawable
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        title = "Stop ${index + 1}"
                        setOnMarkerClickListener { _, _ -> false }
                    }
                    map.overlays.add(stopMarker)
                }
            }

            val validBuses = busMarkers.filter {
                it.position.latitude in 11.0..15.5 && it.position.longitude in 75.0..80.0
            }

            validBuses.forEach { data ->
                val busMarker = Marker(map).apply {
                    position = GeoPoint(data.position.latitude, data.position.longitude)
                    icon = getCachedBusMarkerDrawable(context, data.heading)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    title = data.title
                    snippet = data.snippet
                    setOnMarkerClickListener { _, _ ->
                        onMarkerClick(data)
                        true
                    }
                }
                map.overlays.add(busMarker)
            }
        }
    )
}

private fun getCachedStopMarkerDrawable(context: Context): Drawable {
    cachedStopDrawable?.let { return it }
    val density = context.resources.displayMetrics.density
    val size = (12 * density).toInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = android.graphics.Color.WHITE
    }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = android.graphics.Color.rgb(37, 99, 235)
    }

    val radius = (size / 2f) - (1.5f * density)
    canvas.drawCircle(size / 2f, size / 2f, radius, fillPaint)
    canvas.drawCircle(size / 2f, size / 2f, radius, strokePaint)

    val drawable = BitmapDrawable(context.resources, bitmap)
    cachedStopDrawable = drawable
    return drawable
}

private fun getCachedBusMarkerDrawable(context: Context, heading: Float): Drawable {
    val quantHeading = ((heading % 360f + 360f) % 360f / 15f).toInt() * 15
    busMarkerCache[quantHeading]?.let { return it }

    val density = context.resources.displayMetrics.density
    val size = (44 * density).toInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val center = size / 2f

    val brandColor = android.graphics.Color.rgb(190, 24, 93)
    val iconColor = android.graphics.Color.rgb(15, 23, 42)
    val circleRadius = 14f * density

    canvas.save()
    canvas.rotate(quantHeading.toFloat(), center, center)

    val hasHeading = quantHeading > 0 && quantHeading < 360
    if (hasHeading) {
        val arrowPath = Path().apply {
            moveTo(center, center - circleRadius - (6f * density))
            lineTo(center - (5f * density), center - circleRadius + (2f * density))
            lineTo(center + (5f * density), center - circleRadius + (2f * density))
            close()
        }
        val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = brandColor
        }
        canvas.drawPath(arrowPath, arrowPaint)
    }

    val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = android.graphics.Color.argb(35, 0, 0, 0)
    }
    canvas.drawCircle(center, center + (1f * density), circleRadius + (1f * density), shadowPaint)

    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = android.graphics.Color.WHITE
    }
    val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.8f * density
        color = brandColor
    }
    canvas.drawCircle(center, center, circleRadius, bgPaint)
    canvas.drawCircle(center, center, circleRadius, ringPaint)

    val busPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = iconColor
    }

    val bWidth = 11f * density
    val bHeight = 13f * density
    val bLeft = center - (bWidth / 2f)
    val bTop = center - (bHeight / 2f)

    canvas.drawRoundRect(
        bLeft,
        bTop,
        bLeft + bWidth,
        bTop + bHeight,
        2.5f * density,
        2.5f * density,
        busPaint
    )

    val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = android.graphics.Color.WHITE
    }
    canvas.drawRoundRect(
        bLeft + (1.5f * density),
        bTop + (1.8f * density),
        bLeft + bWidth - (1.5f * density),
        bTop + (5.5f * density),
        1.2f * density,
        1.2f * density,
        glassPaint
    )

    canvas.restore()

    val drawable = BitmapDrawable(context.resources, bitmap)
    busMarkerCache[quantHeading] = drawable
    return drawable
}
