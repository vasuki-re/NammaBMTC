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
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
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

@Composable
fun BusMapView(
    modifier: Modifier = Modifier,
    busMarkers: List<MapMarkerData> = emptyList(),
    stopPositions: List<LatLng> = emptyList(),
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
            isTilesScaledToDpi = true
            clipToPadding = true
            clipToOutline = true
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 9.0
            maxZoomLevel = 20.0
            controller.setZoom(16.0)
            controller.setCenter(GeoPoint(12.9716, 77.5946))
        }
    }
    DisposableEffect(mapView) {
        mapView.onResume()
        onDispose {
            mapView.onPause()
            mapView.onDetach()
        }
    }

    LaunchedEffect(focusPosition) {
        if (focusPosition != null &&
            focusPosition.latitude in 11.0..15.5 &&
            focusPosition.longitude in 75.0..80.0
        ) {
            mapView.controller.animateTo(
                GeoPoint(focusPosition.latitude, focusPosition.longitude),
                16.0,
                800L
            )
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

            if (validStops.size >= 2) {
                val geoPoints = validStops.map { GeoPoint(it.latitude, it.longitude) }
                val polyline = Polyline(map).apply {
                    setPoints(geoPoints)
                    outlinePaint.color = android.graphics.Color.rgb(37, 99, 235)
                    outlinePaint.strokeWidth = 9f
                    outlinePaint.isAntiAlias = true
                }
                map.overlays.add(polyline)

                val stopDrawable = rememberStopMarkerDrawable(context)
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

                if (focusPosition == null && busMarkers.isEmpty() && geoPoints.isNotEmpty()) {
                    var minLat = Double.MAX_VALUE
                    var maxLat = -Double.MAX_VALUE
                    var minLon = Double.MAX_VALUE
                    var maxLon = -Double.MAX_VALUE
                    for (p in geoPoints) {
                        if (p.latitude < minLat) minLat = p.latitude
                        if (p.latitude > maxLat) maxLat = p.latitude
                        if (p.longitude < minLon) minLon = p.longitude
                        if (p.longitude > maxLon) maxLon = p.longitude
                    }
                    if (minLat < maxLat && minLon < maxLon) {
                        val bbox = BoundingBox(maxLat + 0.01, maxLon + 0.01, minLat - 0.01, minLon - 0.01)
                        map.zoomToBoundingBox(bbox, true, 80)
                    }
                }
            }

            val validBuses = busMarkers.filter {
                it.position.latitude in 11.0..15.5 && it.position.longitude in 75.0..80.0
            }

            validBuses.forEach { data ->
                val busMarker = Marker(map).apply {
                    position = GeoPoint(data.position.latitude, data.position.longitude)
                    icon = createBusMarkerDrawable(context, data.heading)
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

            map.invalidate()
        }
    )
}

private fun rememberStopMarkerDrawable(context: Context): Drawable {
    val density = context.resources.displayMetrics.density
    val size = (14 * density).toInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = android.graphics.Color.WHITE
    }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        color = android.graphics.Color.rgb(15, 23, 42)
    }

    val radius = (size / 2f) - (2f * density)
    val center = size / 2f
    canvas.drawCircle(center, center, radius, fillPaint)
    canvas.drawCircle(center, center, radius, strokePaint)

    return BitmapDrawable(context.resources, bitmap)
}

private fun createBusMarkerDrawable(context: Context, heading: Float): Drawable {
    val density = context.resources.displayMetrics.density
    val size = (60 * density).toInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val center = size / 2f

    val crimsonColor = android.graphics.Color.rgb(190, 24, 93)
    val darkSlate = android.graphics.Color.rgb(15, 23, 42)
    val outerCircleRadius = 18f * density

    canvas.save()
    canvas.rotate(heading, center, center)

    val pointerPath = Path().apply {
        moveTo(center, 2f * density)
        lineTo(center - (6f * density), 13f * density)
        lineTo(center + (6f * density), 13f * density)
        close()
    }
    val pointerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = crimsonColor
    }
    canvas.drawPath(pointerPath, pointerPaint)
    canvas.restore()

    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = android.graphics.Color.WHITE
    }
    val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * density
        color = crimsonColor
    }
    canvas.drawCircle(center, center, outerCircleRadius, bgPaint)
    canvas.drawCircle(center, center, outerCircleRadius, ringPaint)

    val busPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = darkSlate
    }

    val busWidth = 15f * density
    val busHeight = 17f * density
    val busLeft = center - (busWidth / 2f)
    val busTop = center - (busHeight / 2f) + (0.5f * density)

    val wheelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = darkSlate
    }
    canvas.drawRoundRect(
        busLeft - (0.5f * density),
        busTop + busHeight - (4f * density),
        busLeft + (3f * density),
        busTop + busHeight + (1.5f * density),
        1.5f * density,
        1.5f * density,
        wheelPaint
    )
    canvas.drawRoundRect(
        busLeft + busWidth - (3f * density),
        busTop + busHeight - (4f * density),
        busLeft + busWidth + (0.5f * density),
        busTop + busHeight + (1.5f * density),
        1.5f * density,
        1.5f * density,
        wheelPaint
    )

    canvas.drawRoundRect(
        busLeft,
        busTop,
        busLeft + busWidth,
        busTop + busHeight,
        3.5f * density,
        3.5f * density,
        busPaint
    )

    val windshieldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = android.graphics.Color.WHITE
    }
    val winWidth = (busWidth - (4f * density)) / 2f
    val winHeight = 5f * density
    val winTop = busTop + (2.5f * density)
    canvas.drawRoundRect(
        busLeft + (1.5f * density),
        winTop,
        busLeft + (1.5f * density) + winWidth,
        winTop + winHeight,
        1.5f * density,
        1.5f * density,
        windshieldPaint
    )
    canvas.drawRoundRect(
        busLeft + (2.5f * density) + winWidth,
        winTop,
        busLeft + busWidth - (1.5f * density),
        winTop + winHeight,
        1.5f * density,
        1.5f * density,
        windshieldPaint
    )

    val headlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = android.graphics.Color.rgb(245, 158, 11)
    }
    val lightY = busTop + busHeight - (3f * density)
    canvas.drawCircle(busLeft + (3f * density), lightY, 1.3f * density, headlightPaint)
    canvas.drawCircle(busLeft + busWidth - (3f * density), lightY, 1.3f * density, headlightPaint)

    val bumperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = android.graphics.Color.WHITE
    }
    canvas.drawLine(
        busLeft + (5.5f * density),
        lightY,
        busLeft + busWidth - (5.5f * density),
        lightY,
        bumperPaint
    )

    return BitmapDrawable(context.resources, bitmap)
}
