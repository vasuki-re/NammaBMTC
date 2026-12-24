package vasuki.nammabmtc.ui.map

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import vasuki.nammabmtc.domain.RouteGeometrySanitizer
import vasuki.nammabmtc.ui.components.ShadcnLoading
import com.google.android.gms.maps.model.LatLng
import java.io.File
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.infowindow.InfoWindow
import kotlin.math.abs

data class MapMarkerData(
    val id: String,
    val position: LatLng,
    val title: String,
    val snippet: String? = null,
    val heading: Float = 0f,
    val isBus: Boolean = true
)

data class MapStopData(
    val id: String,
    val position: LatLng,
    val name: String,
    val v2StopId: String? = null,
    val etaText: String? = null
)

private val busMarkerCache = HashMap<Int, Drawable>()
private var cachedStopDrawable: Drawable? = null
private var cachedSelectedStopDrawable: Drawable? = null

@Composable
fun BusMapView(
    modifier: Modifier = Modifier,
    busMarkers: List<MapMarkerData> = emptyList(),
    stopPositions: List<LatLng> = emptyList(),
    stopMarkers: List<MapStopData> = emptyList(),
    selectedStopId: String? = null,
    routeGeometry: List<LatLng> = emptyList(),
    focusPosition: LatLng? = null,
    trackingKey: Int? = null,
    recenterSignal: Int = 0,
    onMarkerClick: (MapMarkerData) -> Unit = {},
    onStopClick: ((MapStopData) -> Unit)? = null
) {
    val context = LocalContext.current
    val surfaceColor = MaterialTheme.colorScheme.surface
    val surfaceArgb = surfaceColor.toArgb()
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
            overlayManager.tilesOverlay.apply {
                loadingBackgroundColor = surfaceArgb
                loadingLineColor = android.graphics.Color.TRANSPARENT
            }
        }
    }

    val overlayState = remember(mapView) { MapOverlayState() }
    var isMapReady by remember { mutableStateOf(false) }

    DisposableEffect(mapView) {
        val handler = Handler(Looper.getMainLooper()) {
            isMapReady = true
            true
        }
        val handlers = mapView.tileProvider.tileRequestCompleteHandlers
        handlers.add(handler)

        onDispose {
            handlers.remove(handler)
        }
    }

    LaunchedEffect(mapView) {
        delay(1000L)
        isMapReady = true
    }

    LaunchedEffect(mapView, overlayState) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        mapView.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                }

                MotionEvent.ACTION_MOVE -> {
                    if (overlayState.trackingKey != null &&
                        (abs(event.x - downX) > touchSlop ||
                            abs(event.y - downY) > touchSlop)
                    ) {
                        overlayState.autoFollow = false
                    }
                }

                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (overlayState.trackingKey != null) {
                        overlayState.autoFollow = false
                    }
                }
            }
            false
        }
    }

    DisposableEffect(mapView) {
        onDispose {
            overlayState.busOverlays.values.forEach { cancelAnimation(it) }
            mapView.onDetach()
        }
    }

    LifecycleResumeEffect(mapView) {
        mapView.onResume()
        onPauseOrDispose { mapView.onPause() }
    }

    LaunchedEffect(focusPosition, trackingKey) {
        if (trackingKey == null &&
            focusPosition != null &&
            isInBengaluru(focusPosition)
        ) {
            mapView.controller.animateTo(
                GeoPoint(focusPosition.latitude, focusPosition.longitude),
                14.5,
                600L
            )
        }
    }

    LaunchedEffect(recenterSignal, trackingKey) {
        if (recenterSignal == 0 || trackingKey == null) return@LaunchedEffect
        overlayState.autoFollow = true
        val position = overlayState.busOverlays.values
            .firstOrNull { isInBengaluru(it.target) }
            ?.target
            ?: return@LaunchedEffect
        mapView.controller.animateTo(
            GeoPoint(position.latitude, position.longitude),
            mapView.zoomLevelDouble,
            600L
        )
    }

    val effectiveStops = remember(stopMarkers, stopPositions) {
        if (stopMarkers.isNotEmpty()) {
            stopMarkers
        } else {
            stopPositions.mapIndexed { index, latLng ->
                MapStopData(id = "stop_$index", position = latLng, name = "")
            }
        }
    }
    val effectiveStopPositions = remember(effectiveStops) {
        effectiveStops.map { it.position }
    }

    var lastFittedRouteKey by remember(mapView) { mutableStateOf<Int?>(null) }

    LaunchedEffect(effectiveStopPositions, routeGeometry, focusPosition, trackingKey) {
        if (trackingKey != null) {
            lastFittedRouteKey = null
            return@LaunchedEffect
        }
        val stopFitKey = if (effectiveStopPositions.size >= 2) {
            31 * (31 * effectiveStopPositions.first().hashCode() + effectiveStopPositions.last().hashCode()) + effectiveStopPositions.size
        } else null
        val fitPoints = if (routeGeometry.size >= 2) routeGeometry else effectiveStopPositions
        val effectiveFitKey = stopFitKey ?: if (fitPoints.size >= 2) {
            31 * (31 * fitPoints.first().hashCode() + fitPoints.last().hashCode()) + fitPoints.size
        } else null
        if (fitPoints.size >= 2 && focusPosition == null && effectiveFitKey != null && lastFittedRouteKey != effectiveFitKey) {
            val valid = fitPoints.filter { isInBengaluru(it) }
            if (valid.size >= 2) {
                var minLat = Double.MAX_VALUE
                var maxLat = -Double.MAX_VALUE
                var minLon = Double.MAX_VALUE
                var maxLon = -Double.MAX_VALUE
                for (point in valid) {
                    if (point.latitude < minLat) minLat = point.latitude
                    if (point.latitude > maxLat) maxLat = point.latitude
                    if (point.longitude < minLon) minLon = point.longitude
                    if (point.longitude > maxLon) maxLon = point.longitude
                }
                if (minLat < maxLat && minLon < maxLon) {
                    val bbox = BoundingBox(
                        maxLat + 0.015,
                        maxLon + 0.015,
                        minLat - 0.015,
                        minLon - 0.015
                    )
                    lastFittedRouteKey = effectiveFitKey
                    mapView.zoomToBoundingBox(bbox, true, 70)
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
    ) {
        AndroidView(
            factory = { mapView },
            modifier = Modifier.fillMaxSize(),
            update = { map ->
                map.overlayManager.tilesOverlay.apply {
                    loadingBackgroundColor = surfaceArgb
                    loadingLineColor = android.graphics.Color.TRANSPARENT
                }
                val isFallbackGeometry = routeGeometry.size < 2
                val geometry = if (!isFallbackGeometry) routeGeometry else effectiveStopPositions
                syncRoute(map, overlayState, geometry, isFallbackGeometry)
                syncStops(map, overlayState, effectiveStops, selectedStopId, context, onStopClick)
                syncBuses(map, overlayState, busMarkers, trackingKey, context, onMarkerClick)
                reorderOverlays(map, overlayState)
                map.invalidate()
            }
        )

        AnimatedVisibility(
            visible = !isMapReady,
            enter = fadeIn(),
            exit = fadeOut(animationSpec = tween(300))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) {
                ShadcnLoading(text = "Loading map...")
            }
        }
    }
}

private class MapOverlayState {
    var polylines: List<Polyline> = emptyList()
    var polylinePoints: List<LatLng>? = null
    var polylineIsFallback: Boolean = false
    var stopMarkers: List<Marker> = emptyList()
    var stopItems: List<MapStopData>? = null
    var stopMarkersById: Map<String, Marker> = emptyMap()
    var selectedStopId: String? = null
    val busOverlays = LinkedHashMap<String, BusOverlayState>()
    var trackingKey: Int? = null
    var hasCentered: Boolean = false
    var autoFollow: Boolean = true
}

private class BusOverlayState(
    val marker: Marker,
    var target: LatLng,
    var renderedPosition: LatLng,
    var animator: ValueAnimator? = null
)

private fun syncRoute(
    map: MapView,
    state: MapOverlayState,
    points: List<LatLng>,
    isFallback: Boolean
) {
    val valid = points.filter { isInBengaluru(it) }
    if (state.polylinePoints == valid && state.polylineIsFallback == isFallback) return

    state.polylines.forEach { map.overlays.remove(it) }
    state.polylines = emptyList()
    state.polylinePoints = valid
    state.polylineIsFallback = isFallback

    if (valid.size < 2) return

    val segments = if (isFallback) {
        listOf(valid)
    } else {
        RouteGeometrySanitizer.sanitizeSegments(valid)
    }

    val created = segments.mapNotNull { segment ->
        if (segment.size < 2) return@mapNotNull null
        Polyline(map).apply {
            setPoints(segment.map { GeoPoint(it.latitude, it.longitude) })
            if (isFallback) {
                outlinePaint.color = android.graphics.Color.argb(145, 37, 99, 235)
                outlinePaint.strokeWidth = 6f
                outlinePaint.pathEffect = DashPathEffect(floatArrayOf(18f, 14f), 0f)
            } else {
                outlinePaint.color = android.graphics.Color.rgb(37, 99, 235)
                outlinePaint.strokeWidth = 9f
            }
            outlinePaint.strokeCap = Paint.Cap.ROUND
            outlinePaint.strokeJoin = Paint.Join.ROUND
            outlinePaint.isAntiAlias = true
            infoWindow = null
            setOnClickListener { _, _, _ -> true }
            map.overlays.add(this)
        }
    }
    state.polylines = created
}

private fun syncStops(
    map: MapView,
    state: MapOverlayState,
    stops: List<MapStopData>,
    selectedStopId: String?,
    context: Context,
    onStopClick: ((MapStopData) -> Unit)?
) {
    val valid = stops.filter { isInBengaluru(it.position) }
    val geometryUnchanged = state.stopItems?.let { existing ->
        existing.size == valid.size && existing.indices.all { i ->
            existing[i].id == valid[i].id && existing[i].position == valid[i].position
        }
    } == true

    val stopDrawable = getCachedStopMarkerDrawable(context)
    val selectedStopDrawable = getCachedSelectedStopMarkerDrawable(context)

    if (geometryUnchanged) {
        if (state.selectedStopId != selectedStopId) {
            state.selectedStopId?.let { prevId ->
                state.stopMarkersById[prevId]?.icon = stopDrawable
            }
            selectedStopId?.let { newId ->
                state.stopMarkersById[newId]?.icon = selectedStopDrawable
            }
            state.selectedStopId = selectedStopId
        }
        state.stopItems = valid
        if (onStopClick != null) {
            valid.forEach { item ->
                state.stopMarkersById[item.id]?.setOnMarkerClickListener { m, _ ->
                    m.closeInfoWindow()
                    InfoWindow.closeAllInfoWindowsOn(map)
                    onStopClick(item)
                    true
                }
            }
        }
        return
    }

    state.stopMarkers.forEach { map.overlays.remove(it) }
    state.stopMarkers = emptyList()
    state.stopMarkersById = emptyMap()
    state.stopItems = valid
    state.selectedStopId = selectedStopId

    if (valid.isEmpty()) return

    val byId = LinkedHashMap<String, Marker>(valid.size)
    state.stopMarkers = valid.map { item ->
        val marker = Marker(map).apply {
            position = GeoPoint(item.position.latitude, item.position.longitude)
            icon = if (item.id == selectedStopId) selectedStopDrawable else stopDrawable
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            infoWindow = null
            setOnMarkerClickListener { m, _ ->
                m.closeInfoWindow()
                InfoWindow.closeAllInfoWindowsOn(map)
                onStopClick?.invoke(item)
                true
            }
        }
        byId[item.id] = marker
        map.overlays.add(marker)
        marker
    }
    state.stopMarkersById = byId
}

private fun syncBuses(
    map: MapView,
    state: MapOverlayState,
    buses: List<MapMarkerData>,
    trackingKey: Int?,
    context: Context,
    onMarkerClick: (MapMarkerData) -> Unit
) {
    val valid = buses.filter { isInBengaluru(it.position) }
    val validIds = valid.map { it.id }.toSet()

    val staleIds = state.busOverlays.keys.filter { it !in validIds }
    for (id in staleIds) {
        val overlay = state.busOverlays.remove(id) ?: continue
        cancelAnimation(overlay)
        map.overlays.remove(overlay.marker)
    }

    if (state.trackingKey != trackingKey) {
        state.trackingKey = trackingKey
        state.hasCentered = false
        state.autoFollow = true
    }

    val isTrackingMode = trackingKey != null
    val primaryId = if (isTrackingMode) valid.firstOrNull()?.id else null

    for (bus in valid) {
        val overlay = state.busOverlays[bus.id] ?: BusOverlayState(
            marker = Marker(map).apply {
                position = GeoPoint(bus.position.latitude, bus.position.longitude)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                map.overlays.add(this)
            },
            target = bus.position,
            renderedPosition = bus.position
        ).also { state.busOverlays[bus.id] = it }

        overlay.marker.title = bus.title
        overlay.marker.snippet = bus.snippet
        overlay.marker.infoWindow = null
        overlay.marker.icon = getCachedBusMarkerDrawable(context, bus.heading)
        overlay.marker.setOnMarkerClickListener { _, _ ->
            onMarkerClick(bus)
            true
        }

        if (overlay.target == bus.position) continue

        val start = overlay.renderedPosition
        cancelAnimation(overlay)
        overlay.target = bus.position

        val shouldAnimate = isTrackingMode && bus.id == primaryId
        if (!shouldAnimate ||
            start == bus.position ||
            distanceMeters(start, bus.position) > SNAP_DISTANCE_M
        ) {
            overlay.marker.position = GeoPoint(bus.position.latitude, bus.position.longitude)
            overlay.renderedPosition = bus.position
        } else {
            startBusAnimation(map, overlay, start, bus.position)
        }
    }

    if (!isTrackingMode) return

    val primary = primaryId?.let { state.busOverlays[it] } ?: return
    val target = primary.target
    if (!state.hasCentered) {
        state.hasCentered = true
        map.post {
            map.controller.animateTo(
                GeoPoint(target.latitude, target.longitude),
                14.5,
                600L
            )
        }
    } else if (state.autoFollow && !isBusVisible(map, target)) {
        map.controller.animateTo(
            GeoPoint(target.latitude, target.longitude),
            map.zoomLevelDouble,
            600L
        )
    }
}

private fun startBusAnimation(
    map: MapView,
    overlay: BusOverlayState,
    start: LatLng,
    target: LatLng
) {
    val marker = overlay.marker
    val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = MARKER_ANIMATION_MS
        interpolator = DecelerateInterpolator()
        addUpdateListener { valueAnimator ->
            val fraction = valueAnimator.animatedFraction
            val lat = start.latitude + (target.latitude - start.latitude) * fraction
            val lon = start.longitude + (target.longitude - start.longitude) * fraction
            marker.position = GeoPoint(lat, lon)
            overlay.renderedPosition = LatLng(lat, lon)
            map.invalidate()
        }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (overlay.animator !== animation) return
                marker.position = GeoPoint(target.latitude, target.longitude)
                overlay.renderedPosition = target
                overlay.animator = null
                map.invalidate()
            }
        })
    }
    overlay.animator = animator
    animator.start()
}

private fun cancelAnimation(overlay: BusOverlayState) {
    overlay.animator?.removeAllListeners()
    overlay.animator?.removeAllUpdateListeners()
    overlay.animator?.cancel()
    overlay.animator = null
}

private fun reorderOverlays(map: MapView, state: MapOverlayState) {
    val desired = ArrayList<Overlay>(state.polylines.size + state.stopMarkers.size + state.busOverlays.size)
    desired.addAll(state.polylines)
    desired.addAll(state.stopMarkers)
    state.busOverlays.values.forEach { desired.add(it.marker) }
    if (map.overlays.size == desired.size &&
        map.overlays.indices.all { map.overlays[it] === desired[it] }
    ) {
        return
    }

    map.overlays.clear()
    map.overlays.addAll(desired)
}

private fun isBusVisible(map: MapView, target: LatLng): Boolean {
    val box = map.boundingBox ?: return true
    if (box.latNorth <= box.latSouth || box.lonEast <= box.lonWest) return true

    val latMargin = (box.latNorth - box.latSouth) * 0.12
    val lonMargin = (box.lonEast - box.lonWest) * 0.12
    return target.latitude in (box.latSouth + latMargin)..(box.latNorth - latMargin) &&
        target.longitude in (box.lonWest + lonMargin)..(box.lonEast - lonMargin)
}

private fun distanceMeters(from: LatLng, to: LatLng): Double {
    val results = FloatArray(1)
    Location.distanceBetween(
        from.latitude,
        from.longitude,
        to.latitude,
        to.longitude,
        results
    )
    return results[0].toDouble()
}

private fun isInBengaluru(position: LatLng): Boolean =
    position.latitude in 11.0..15.5 && position.longitude in 75.0..80.0

private fun getCachedStopMarkerDrawable(context: Context): Drawable {
    cachedStopDrawable?.let { return it }
    val density = context.resources.displayMetrics.density
    val size = (28 * density).toInt()
    val center = size / 2f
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

    val radius = 4.5f * density
    canvas.drawCircle(center, center, radius, fillPaint)
    canvas.drawCircle(center, center, radius, strokePaint)

    val drawable = BitmapDrawable(context.resources, bitmap)
    cachedStopDrawable = drawable
    return drawable
}

private fun getCachedSelectedStopMarkerDrawable(context: Context): Drawable {
    cachedSelectedStopDrawable?.let { return it }
    val density = context.resources.displayMetrics.density
    val size = (32 * density).toInt()
    val center = size / 2f
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = android.graphics.Color.argb(60, 37, 99, 235)
    }
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = android.graphics.Color.WHITE
    }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        color = android.graphics.Color.rgb(37, 99, 235)
    }

    canvas.drawCircle(center, center, 13f * density, haloPaint)
    canvas.drawCircle(center, center, 6.5f * density, fillPaint)
    canvas.drawCircle(center, center, 6.5f * density, strokePaint)

    val drawable = BitmapDrawable(context.resources, bitmap)
    cachedSelectedStopDrawable = drawable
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

private const val MARKER_ANIMATION_MS = 2_000L
private const val SNAP_DISTANCE_M = 1_000.0
