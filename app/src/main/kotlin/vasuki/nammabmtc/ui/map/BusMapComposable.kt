package vasuki.nammabmtc.ui.map

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.location.Location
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.delay
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import vasuki.nammabmtc.domain.RouteGeometrySanitizer
import vasuki.nammabmtc.ui.components.ShadcnLoading
import kotlin.math.hypot
import org.maplibre.android.geometry.LatLng as MapLibreLatLng
import org.maplibre.android.geometry.LatLngBounds as MapLibreLatLngBounds

data class MapMarkerData(
    val id: String,
    val position: LatLng,
    val title: String,
    val snippet: String? = null,
    val heading: Float = 0f,
    val isBus: Boolean = true,
)

data class MapStopData(
    val id: String,
    val position: LatLng,
    val name: String,
    val v2StopId: String? = null,
    val etaText: String? = null,
)

private var cachedBusIdleBitmap: Bitmap? = null
private var cachedBusHeadingBitmap: Bitmap? = null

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
    onStopClick: ((MapStopData) -> Unit)? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val styleUri = if (isDarkTheme) STYLE_URI_DARK else STYLE_URI_LIGHT
    val surfaceArgb = MaterialTheme.colorScheme.surface.toArgb()

    val effectiveStops =
        remember(stopMarkers, stopPositions) {
            if (stopMarkers.isNotEmpty()) {
                stopMarkers
            } else {
                stopPositions.mapIndexed { index, latLng ->
                    MapStopData(id = "stop_$index", position = latLng, name = "")
                }
            }
        }
    val effectiveStopPositions =
        remember(effectiveStops) {
            effectiveStops.map { it.position }
        }

    val latestBusMarkers by rememberUpdatedState(busMarkers)
    val latestStops by rememberUpdatedState(effectiveStops)
    val latestSelectedStopId by rememberUpdatedState(selectedStopId)
    val latestRouteGeometry by rememberUpdatedState(routeGeometry)
    val latestTrackingKey by rememberUpdatedState(trackingKey)
    val latestOnMarkerClick by rememberUpdatedState(onMarkerClick)
    val latestOnStopClick by rememberUpdatedState(onStopClick)

    val mapView =
        remember {
            MapView(context).apply {
                onCreate(null)
                setBackgroundColor(surfaceArgb)
            }
        }

    val overlayState = remember(mapView) { MapOverlayState() }
    var mapLibreMap by remember(mapView) { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyle by remember(mapView) { mutableStateOf<Style?>(null) }
    var activeStyleUri by remember(mapView) { mutableStateOf<String?>(null) }
    var isMapReady by remember(mapView) { mutableStateOf(false) }
    var lastFittedRouteKey by remember(mapView) { mutableStateOf<Int?>(null) }

    DisposableEffect(mapView, lifecycleOwner) {
        var isStarted = false
        var isResumed = false
        val lowMemoryCallbacks =
            object : ComponentCallbacks2 {
                override fun onConfigurationChanged(newConfig: Configuration) = Unit

                @Suppress("OVERRIDE_DEPRECATION")
                override fun onLowMemory() {
                    mapView.onLowMemory()
                }

                override fun onTrimMemory(level: Int) {
                    if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
                        mapView.onLowMemory()
                    }
                }
            }
        context.applicationContext.registerComponentCallbacks(lowMemoryCallbacks)
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> {
                        if (!isStarted) {
                            mapView.onStart()
                            isStarted = true
                        }
                    }

                    Lifecycle.Event.ON_RESUME -> {
                        if (!isResumed) {
                            mapView.onResume()
                            isResumed = true
                        }
                    }

                    Lifecycle.Event.ON_PAUSE -> {
                        if (isResumed) {
                            mapView.onPause()
                            isResumed = false
                        }
                    }

                    Lifecycle.Event.ON_STOP -> {
                        if (isStarted) {
                            mapView.onStop()
                            isStarted = false
                        }
                    }

                    else -> {
                        Unit
                    }
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !isStarted) {
            mapView.onStart()
            isStarted = true
        }
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && !isResumed) {
            mapView.onResume()
            isResumed = true
        }

        val renderListener =
            MapView.OnDidFinishRenderingMapListener { fully ->
                if (fully && loadedStyle != null) {
                    isMapReady = true
                }
            }
        val failListener =
            MapView.OnDidFailLoadingMapListener {
                isMapReady = true
            }
        mapView.addOnDidFinishRenderingMapListener(renderListener)
        mapView.addOnDidFailLoadingMapListener(failListener)

        mapView.getMapAsync { map ->
            map.setMinZoomPreference(8.0)
            map.setMaxZoomPreference(19.0)
            map.uiSettings.apply {
                isCompassEnabled = false
                isTiltGesturesEnabled = false
                isRotateGesturesEnabled = false
                isAttributionEnabled = false
                isLogoEnabled = false
            }
            map.cameraPosition =
                CameraPosition
                    .Builder()
                    .target(MapLibreLatLng(BENGALURU_LAT, BENGALURU_LON))
                    .zoom(DEFAULT_ZOOM)
                    .build()

            map.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE &&
                    overlayState.trackingKey != null
                ) {
                    overlayState.autoFollow = false
                }
            }

            map.addOnMapClickListener { latLng ->
                val hitRadiusPx = HIT_RADIUS_DP * context.resources.displayMetrics.density
                val tapPoint = map.projection.toScreenLocation(latLng)
                val queryBox =
                    RectF(
                        tapPoint.x - hitRadiusPx,
                        tapPoint.y - hitRadiusPx,
                        tapPoint.x + hitRadiusPx,
                        tapPoint.y + hitRadiusPx,
                    )

                val busFeatures = map.queryRenderedFeatures(queryBox, LAYER_BUSES)
                if (busFeatures.isNotEmpty()) {
                    val nearestBus =
                        busFeatures.minByOrNull { feature ->
                            val point = feature.geometry() as? Point ?: return@minByOrNull Float.MAX_VALUE
                            val screen = map.projection.toScreenLocation(MapLibreLatLng(point.latitude(), point.longitude()))
                            hypot(screen.x - tapPoint.x, screen.y - tapPoint.y)
                        }
                    val busId = nearestBus?.getStringProperty(PROP_ID)
                    val matchedBus = busId?.let { id -> latestBusMarkers.firstOrNull { it.id == id } }
                    if (matchedBus != null) {
                        latestOnMarkerClick(matchedBus)
                        return@addOnMapClickListener true
                    }
                }

                val stopClick = latestOnStopClick
                if (stopClick != null) {
                    val stopFeatures = map.queryRenderedFeatures(queryBox, LAYER_STOPS)
                    if (stopFeatures.isNotEmpty()) {
                        val nearestStop =
                            stopFeatures.minByOrNull { feature ->
                                val point = feature.geometry() as? Point ?: return@minByOrNull Float.MAX_VALUE
                                val screen = map.projection.toScreenLocation(MapLibreLatLng(point.latitude(), point.longitude()))
                                hypot(screen.x - tapPoint.x, screen.y - tapPoint.y)
                            }
                        val stopId = nearestStop?.getStringProperty(PROP_ID)
                        val matchedStop = stopId?.let { id -> latestStops.firstOrNull { it.id == id } }
                        if (matchedStop != null) {
                            stopClick(matchedStop)
                            return@addOnMapClickListener true
                        }
                    }
                }

                false
            }

            mapLibreMap = map
        }

        onDispose {
            context.applicationContext.unregisterComponentCallbacks(lowMemoryCallbacks)
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.removeOnDidFinishRenderingMapListener(renderListener)
            mapView.removeOnDidFailLoadingMapListener(failListener)
            overlayState.cancelAllAnimations()
            if (isResumed) {
                mapView.onPause()
                isResumed = false
            }
            if (isStarted) {
                mapView.onStop()
                isStarted = false
            }
            mapView.onDestroy()
        }
    }

    LaunchedEffect(mapView) {
        delay(MAP_READY_TIMEOUT_MS)
        isMapReady = true
    }

    LaunchedEffect(mapLibreMap, styleUri) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (activeStyleUri == styleUri && loadedStyle != null) return@LaunchedEffect

        val isInitialLoad = loadedStyle == null
        if (isInitialLoad) {
            isMapReady = false
        }
        activeStyleUri = styleUri
        loadedStyle = null
        overlayState.resetLayerCache()

        map.setStyle(Style.Builder().fromUri(styleUri)) { style ->
            if (activeStyleUri != styleUri) return@setStyle
            ensureStyleLayers(context, style)
            loadedStyle = style
            syncRoute(style, overlayState, latestRouteGeometry, latestStops.map { it.position })
            syncStops(style, overlayState, latestStops, latestSelectedStopId)
            syncBuses(map, style, overlayState, latestBusMarkers, latestTrackingKey)
        }
    }

    LaunchedEffect(surfaceArgb) {
        mapView.setBackgroundColor(surfaceArgb)
    }

    LaunchedEffect(mapLibreMap, focusPosition, trackingKey) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (trackingKey == null && focusPosition != null && isInBengaluru(focusPosition)) {
            map.animateCamera(
                CameraUpdateFactory.newLatLngZoom(
                    MapLibreLatLng(focusPosition.latitude, focusPosition.longitude),
                    FOCUS_ZOOM,
                ),
                CAMERA_ANIMATION_MS,
            )
        }
    }

    LaunchedEffect(mapLibreMap, recenterSignal, trackingKey) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (recenterSignal == 0 || trackingKey == null) return@LaunchedEffect
        overlayState.autoFollow = true
        val position =
            overlayState.busStates.values
                .firstOrNull { isInBengaluru(it.target) }
                ?.target
                ?: return@LaunchedEffect
        map.animateCamera(
            CameraUpdateFactory.newLatLng(MapLibreLatLng(position.latitude, position.longitude)),
            CAMERA_ANIMATION_MS,
        )
    }

    LaunchedEffect(mapLibreMap, effectiveStopPositions, routeGeometry, focusPosition, trackingKey) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (trackingKey != null) {
            lastFittedRouteKey = null
            return@LaunchedEffect
        }
        val stopFitKey = computeFitKey(effectiveStopPositions)
        val fitPoints = if (routeGeometry.size >= 2) routeGeometry else effectiveStopPositions
        val effectiveFitKey = stopFitKey ?: computeFitKey(fitPoints)
        if (fitPoints.size >= 2 && focusPosition == null && effectiveFitKey != null && lastFittedRouteKey != effectiveFitKey) {
            val valid = fitPoints.filter { isInBengaluru(it) }
            if (valid.size >= 2) {
                val builder = MapLibreLatLngBounds.Builder()
                valid.forEach { builder.include(MapLibreLatLng(it.latitude, it.longitude)) }
                val bounds = builder.build()
                if (bounds.latitudeSpan > 0.0 || bounds.longitudeSpan > 0.0) {
                    lastFittedRouteKey = effectiveFitKey
                    val paddingPx = (BOUNDING_BOX_PADDING_DP * context.resources.displayMetrics.density).toInt()
                    val fitAction =
                        Runnable {
                            val safePadding =
                                minOf(
                                    paddingPx,
                                    (mapView.width / 4).coerceAtLeast(16),
                                    (mapView.height / 4).coerceAtLeast(16),
                                )
                            map.animateCamera(
                                CameraUpdateFactory.newLatLngBounds(bounds, safePadding),
                                CAMERA_ANIMATION_MS,
                            )
                        }
                    if (mapView.width > 0 && mapView.height > 0) {
                        fitAction.run()
                    } else {
                        mapView.post(fitAction)
                    }
                }
            }
        }
    }

    LaunchedEffect(mapLibreMap, loadedStyle, routeGeometry, effectiveStops, selectedStopId, busMarkers, trackingKey) {
        val map = mapLibreMap ?: return@LaunchedEffect
        val style = loadedStyle ?: return@LaunchedEffect
        syncRoute(style, overlayState, routeGeometry, effectiveStopPositions)
        syncStops(style, overlayState, effectiveStops, selectedStopId)
        syncBuses(map, style, overlayState, busMarkers, trackingKey)
    }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .clipToBounds(),
    ) {
        AndroidView(
            factory = { mapView },
            modifier = Modifier.fillMaxSize(),
        )

        AnimatedVisibility(
            visible = !isMapReady,
            enter = fadeIn(),
            exit = fadeOut(animationSpec = tween(250)),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center,
            ) {
                ShadcnLoading(text = "Loading map...")
            }
        }
    }
}

private class MapOverlayState {
    var polylinePoints: List<LatLng>? = null
    var polylineIsFallback: Boolean = false
    var stopItems: List<MapStopData>? = null
    var selectedStopId: String? = null
    val busStates = LinkedHashMap<String, BusAnimState>()
    var trackingKey: Int? = null
    var hasCentered: Boolean = false
    var autoFollow: Boolean = true

    fun resetLayerCache() {
        polylinePoints = null
        polylineIsFallback = false
        stopItems = null
        selectedStopId = null
        cancelAllAnimations()
        busStates.values.forEach {
            it.renderedPosition = it.target
        }
    }

    fun cancelAllAnimations() {
        busStates.values.forEach { cancelAnimation(it) }
    }
}

private class BusAnimState(
    var target: LatLng,
    var renderedPosition: LatLng,
    var heading: Float,
    var animator: ValueAnimator? = null,
)

private fun ensureStyleLayers(
    context: Context,
    style: Style,
) {
    if (style.getImage(IMAGE_BUS_IDLE) == null) {
        style.addImage(IMAGE_BUS_IDLE, getBusBitmap(context, includeArrow = false))
    }
    if (style.getImage(IMAGE_BUS_HEADING) == null) {
        style.addImage(IMAGE_BUS_HEADING, getBusBitmap(context, includeArrow = true))
    }

    if (style.getSource(SOURCE_ROUTE) == null) {
        style.addSource(GeoJsonSource(SOURCE_ROUTE, FeatureCollection.fromFeatures(emptyArray())))
    }
    if (style.getSource(SOURCE_STOPS) == null) {
        style.addSource(GeoJsonSource(SOURCE_STOPS, FeatureCollection.fromFeatures(emptyArray())))
    }
    if (style.getSource(SOURCE_BUSES) == null) {
        style.addSource(GeoJsonSource(SOURCE_BUSES, FeatureCollection.fromFeatures(emptyArray())))
    }

    if (style.getLayer(LAYER_ROUTE) == null) {
        style.addLayer(
            LineLayer(LAYER_ROUTE, SOURCE_ROUTE).withProperties(
                PropertyFactory.lineColor(ROUTE_COLOR),
                PropertyFactory.lineWidth(4.5f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                PropertyFactory.visibility(Property.VISIBLE),
            ),
        )
    }

    if (style.getLayer(LAYER_ROUTE_FALLBACK) == null) {
        style.addLayer(
            LineLayer(LAYER_ROUTE_FALLBACK, SOURCE_ROUTE).withProperties(
                PropertyFactory.lineColor(ROUTE_COLOR),
                PropertyFactory.lineOpacity(0.60f),
                PropertyFactory.lineWidth(3.0f),
                PropertyFactory.lineDasharray(arrayOf(3.0f, 2.0f)),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                PropertyFactory.visibility(Property.NONE),
            ),
        )
    }

    if (style.getLayer(LAYER_STOPS) == null) {
        style.addLayer(
            CircleLayer(LAYER_STOPS, SOURCE_STOPS).withProperties(
                PropertyFactory.circleRadius(4.5f),
                PropertyFactory.circleColor(android.graphics.Color.WHITE),
                PropertyFactory.circleStrokeWidth(2.5f),
                PropertyFactory.circleStrokeColor(ROUTE_COLOR),
            ),
        )
    }

    val noMatchFilter = Expression.eq(Expression.get(PROP_ID), Expression.literal(""))

    if (style.getLayer(LAYER_STOP_SELECTED_HALO) == null) {
        style.addLayer(
            CircleLayer(LAYER_STOP_SELECTED_HALO, SOURCE_STOPS)
                .withFilter(noMatchFilter)
                .withProperties(
                    PropertyFactory.circleRadius(13f),
                    PropertyFactory.circleColor(ROUTE_COLOR),
                    PropertyFactory.circleOpacity(0.24f),
                ),
        )
    }

    if (style.getLayer(LAYER_STOP_SELECTED) == null) {
        style.addLayer(
            CircleLayer(LAYER_STOP_SELECTED, SOURCE_STOPS)
                .withFilter(noMatchFilter)
                .withProperties(
                    PropertyFactory.circleRadius(6.5f),
                    PropertyFactory.circleColor(android.graphics.Color.WHITE),
                    PropertyFactory.circleStrokeWidth(3f),
                    PropertyFactory.circleStrokeColor(ROUTE_COLOR),
                ),
        )
    }

    if (style.getLayer(LAYER_BUSES) == null) {
        style.addLayer(
            SymbolLayer(LAYER_BUSES, SOURCE_BUSES).withProperties(
                PropertyFactory.iconImage(Expression.get(PROP_ICON)),
                PropertyFactory.iconRotate(Expression.get(PROP_HEADING)),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_CENTER),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
        )
    }
}

private fun syncRoute(
    style: Style,
    state: MapOverlayState,
    routeGeometry: List<LatLng>,
    stopPositions: List<LatLng>,
) {
    val isFallback = routeGeometry.size < 2
    val rawPoints = if (!isFallback) routeGeometry else stopPositions
    val valid = rawPoints.filter { isInBengaluru(it) }

    if (state.polylinePoints == valid && state.polylineIsFallback == isFallback) return
    state.polylinePoints = valid
    state.polylineIsFallback = isFallback

    val source = style.getSourceAs<GeoJsonSource>(SOURCE_ROUTE) ?: return
    val features =
        if (valid.size < 2) {
            emptyList()
        } else {
            val segments = if (isFallback) listOf(valid) else RouteGeometrySanitizer.sanitizeSegments(valid)
            segments.mapNotNull { segment ->
                if (segment.size < 2) return@mapNotNull null
                val coords = segment.map { Point.fromLngLat(it.longitude, it.latitude) }
                Feature.fromGeometry(LineString.fromLngLats(coords))
            }
        }
    source.setGeoJson(FeatureCollection.fromFeatures(features))

    style.getLayer(LAYER_ROUTE)?.setProperties(
        PropertyFactory.visibility(if (isFallback) Property.NONE else Property.VISIBLE),
    )
    style.getLayer(LAYER_ROUTE_FALLBACK)?.setProperties(
        PropertyFactory.visibility(if (isFallback) Property.VISIBLE else Property.NONE),
    )
}

private fun syncStops(
    style: Style,
    state: MapOverlayState,
    stops: List<MapStopData>,
    selectedStopId: String?,
) {
    val valid = stops.filter { isInBengaluru(it.position) }
    val geometryUnchanged =
        state.stopItems?.let { existing ->
            existing.size == valid.size &&
                existing.indices.all { i ->
                    existing[i].id == valid[i].id && existing[i].position == valid[i].position
                }
        } == true

    if (!geometryUnchanged) {
        state.stopItems = valid
        val source = style.getSourceAs<GeoJsonSource>(SOURCE_STOPS)
        if (source != null) {
            val features =
                valid.map { stop ->
                    val feature =
                        Feature.fromGeometry(
                            Point.fromLngLat(stop.position.longitude, stop.position.latitude),
                        )
                    feature.addStringProperty(PROP_ID, stop.id)
                    feature
                }
            source.setGeoJson(FeatureCollection.fromFeatures(features))
        }
    }

    if (state.selectedStopId != selectedStopId || !geometryUnchanged) {
        state.selectedStopId = selectedStopId
        val filter = Expression.eq(Expression.get(PROP_ID), Expression.literal(selectedStopId.orEmpty()))
        (style.getLayer(LAYER_STOP_SELECTED_HALO) as? CircleLayer)?.setFilter(filter)
        (style.getLayer(LAYER_STOP_SELECTED) as? CircleLayer)?.setFilter(filter)
    }
}

private fun syncBuses(
    map: MapLibreMap,
    style: Style,
    state: MapOverlayState,
    buses: List<MapMarkerData>,
    trackingKey: Int?,
) {
    val valid = buses.filter { isInBengaluru(it.position) }
    val validIds = valid.map { it.id }.toSet()

    val staleIds = state.busStates.keys.filter { it !in validIds }
    for (id in staleIds) {
        val removed = state.busStates.remove(id) ?: continue
        cancelAnimation(removed)
    }

    if (state.trackingKey != trackingKey) {
        state.trackingKey = trackingKey
        state.hasCentered = false
        state.autoFollow = true
    }

    val isTrackingMode = trackingKey != null
    val primaryId = if (isTrackingMode) valid.firstOrNull()?.id else null
    var needsImmediateUpdate = staleIds.isNotEmpty()

    for (bus in valid) {
        val existing = state.busStates[bus.id]
        if (existing == null) {
            state.busStates[bus.id] =
                BusAnimState(
                    target = bus.position,
                    renderedPosition = bus.position,
                    heading = bus.heading,
                )
            needsImmediateUpdate = true
            continue
        }

        if (existing.heading != bus.heading) {
            existing.heading = bus.heading
            needsImmediateUpdate = true
        }

        if (existing.target == bus.position) continue

        val start = existing.renderedPosition
        cancelAnimation(existing)
        existing.target = bus.position

        val shouldAnimate = isTrackingMode && bus.id == primaryId
        if (!shouldAnimate ||
            start == bus.position ||
            distanceMeters(start, bus.position) > SNAP_DISTANCE_M
        ) {
            existing.renderedPosition = bus.position
            needsImmediateUpdate = true
        } else {
            startBusAnimation(style, state, existing, start, bus.position)
        }
    }

    if (needsImmediateUpdate || state.busStates.isEmpty()) {
        publishBusesGeoJson(style, state)
    }

    if (!isTrackingMode) return

    val primary = primaryId?.let { state.busStates[it] } ?: return
    val target = primary.target
    if (!state.hasCentered) {
        state.hasCentered = true
        map.animateCamera(
            CameraUpdateFactory.newLatLngZoom(
                MapLibreLatLng(target.latitude, target.longitude),
                FOCUS_ZOOM,
            ),
            CAMERA_ANIMATION_MS,
        )
    } else if (state.autoFollow && !isBusVisible(map, target)) {
        map.animateCamera(
            CameraUpdateFactory.newLatLng(MapLibreLatLng(target.latitude, target.longitude)),
            CAMERA_ANIMATION_MS,
        )
    }
}

private fun publishBusesGeoJson(
    style: Style,
    state: MapOverlayState,
) {
    val source = style.getSourceAs<GeoJsonSource>(SOURCE_BUSES) ?: return
    val features =
        state.busStates.entries.map { (id, busState) ->
            val normalized = ((busState.heading % 360f) + 360f) % 360f
            val hasHeading = normalized > 1f && normalized < 359f
            val feature =
                Feature.fromGeometry(
                    Point.fromLngLat(busState.renderedPosition.longitude, busState.renderedPosition.latitude),
                )
            feature.addStringProperty(PROP_ID, id)
            feature.addStringProperty(PROP_ICON, if (hasHeading) IMAGE_BUS_HEADING else IMAGE_BUS_IDLE)
            feature.addNumberProperty(PROP_HEADING, if (hasHeading) normalized else 0f)
            feature
        }
    source.setGeoJson(FeatureCollection.fromFeatures(features))
}

private fun startBusAnimation(
    style: Style,
    state: MapOverlayState,
    busState: BusAnimState,
    start: LatLng,
    target: LatLng,
) {
    val animator =
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = MARKER_ANIMATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { valueAnimator ->
                val fraction = valueAnimator.animatedFraction
                val lat = start.latitude + (target.latitude - start.latitude) * fraction
                val lon = start.longitude + (target.longitude - start.longitude) * fraction
                busState.renderedPosition = LatLng(lat, lon)
                publishBusesGeoJson(style, state)
            }
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (busState.animator !== animation) return
                        busState.renderedPosition = target
                        busState.animator = null
                        publishBusesGeoJson(style, state)
                    }
                },
            )
        }
    busState.animator = animator
    animator.start()
}

private fun cancelAnimation(busState: BusAnimState) {
    busState.animator?.removeAllListeners()
    busState.animator?.removeAllUpdateListeners()
    busState.animator?.cancel()
    busState.animator = null
}

private fun computeFitKey(points: List<LatLng>): Int? {
    if (points.size < 2) return null
    val mid = points[points.size / 2]
    var hash = points.first().hashCode()
    hash = 31 * hash + mid.hashCode()
    hash = 31 * hash + points.last().hashCode()
    return 31 * hash + points.size
}

private fun isBusVisible(
    map: MapLibreMap,
    target: LatLng,
): Boolean {
    val bounds = map.projection.visibleRegion.latLngBounds
    if (bounds.latitudeNorth <= bounds.latitudeSouth || bounds.longitudeEast <= bounds.longitudeWest) {
        return true
    }
    val latMargin = bounds.latitudeSpan * 0.12
    val lonMargin = bounds.longitudeSpan * 0.12
    return target.latitude in (bounds.latitudeSouth + latMargin)..(bounds.latitudeNorth - latMargin) &&
        target.longitude in (bounds.longitudeWest + lonMargin)..(bounds.longitudeEast - lonMargin)
}

private fun distanceMeters(
    from: LatLng,
    to: LatLng,
): Double {
    val results = FloatArray(1)
    Location.distanceBetween(
        from.latitude,
        from.longitude,
        to.latitude,
        to.longitude,
        results,
    )
    return results[0].toDouble()
}

private fun isInBengaluru(position: LatLng): Boolean = position.latitude in 11.0..15.5 && position.longitude in 75.0..80.0

private fun getBusBitmap(
    context: Context,
    includeArrow: Boolean,
): Bitmap {
    val cached = if (includeArrow) cachedBusHeadingBitmap else cachedBusIdleBitmap
    if (cached != null && !cached.isRecycled) return cached

    val density = context.resources.displayMetrics.density
    val size = (44 * density).toInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val center = size / 2f

    val brandColor = android.graphics.Color.rgb(190, 24, 93)
    val iconColor = android.graphics.Color.rgb(15, 23, 42)
    val circleRadius = 14f * density

    if (includeArrow) {
        val arrowPath =
            Path().apply {
                moveTo(center, center - circleRadius - (6f * density))
                lineTo(center - (5f * density), center - circleRadius + (2f * density))
                lineTo(center + (5f * density), center - circleRadius + (2f * density))
                close()
            }
        val arrowPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = brandColor
            }
        canvas.drawPath(arrowPath, arrowPaint)
    }

    val shadowPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.argb(35, 0, 0, 0)
        }
    canvas.drawCircle(center, center + (1f * density), circleRadius + (1f * density), shadowPaint)

    val bgPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.WHITE
        }
    val ringPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.8f * density
            color = brandColor
        }
    canvas.drawCircle(center, center, circleRadius, bgPaint)
    canvas.drawCircle(center, center, circleRadius, ringPaint)

    val busPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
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
        busPaint,
    )

    val glassPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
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
        glassPaint,
    )

    if (includeArrow) {
        cachedBusHeadingBitmap = bitmap
    } else {
        cachedBusIdleBitmap = bitmap
    }
    return bitmap
}

private const val STYLE_URI_LIGHT = "https://tiles.openfreemap.org/styles/liberty"
private const val STYLE_URI_DARK = "https://tiles.openfreemap.org/styles/dark"

private const val SOURCE_ROUTE = "bmtc-route-source"
private const val SOURCE_STOPS = "bmtc-stops-source"
private const val SOURCE_BUSES = "bmtc-buses-source"

private const val LAYER_ROUTE = "bmtc-route-layer"
private const val LAYER_ROUTE_FALLBACK = "bmtc-route-fallback-layer"
private const val LAYER_STOPS = "bmtc-stops-layer"
private const val LAYER_STOP_SELECTED_HALO = "bmtc-stop-selected-halo-layer"
private const val LAYER_STOP_SELECTED = "bmtc-stop-selected-layer"
private const val LAYER_BUSES = "bmtc-buses-layer"

private const val IMAGE_BUS_IDLE = "bmtc-bus-idle"
private const val IMAGE_BUS_HEADING = "bmtc-bus-heading"

private const val PROP_ID = "id"
private const val PROP_ICON = "icon"
private const val PROP_HEADING = "heading"

private val ROUTE_COLOR = android.graphics.Color.rgb(37, 99, 235)

private const val BENGALURU_LAT = 12.9716
private const val BENGALURU_LON = 77.5946
private const val DEFAULT_ZOOM = 12.8
private const val FOCUS_ZOOM = 14.5
private const val HIT_RADIUS_DP = 18f
private const val BOUNDING_BOX_PADDING_DP = 56f
private const val CAMERA_ANIMATION_MS = 600
private const val MARKER_ANIMATION_MS = 2_000L
private const val MAP_READY_TIMEOUT_MS = 4_500L
private const val SNAP_DISTANCE_M = 1_000.0
