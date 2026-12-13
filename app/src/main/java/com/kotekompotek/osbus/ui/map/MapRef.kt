package com.kotekompotek.osbus.ui.map

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import com.kotekompotek.osbus.data.BusPos
import com.kotekompotek.osbus.data.BusStop
import com.kotekompotek.osbus.data.GeoCalc
import com.kotekompotek.osbus.data.RouteDirection
import com.kotekompotek.osbus.ui.Focus
import com.kotekompotek.osbus.ui.FollowMode
import com.kotekompotek.osbus.ui.UiState
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.ITileSource
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.views.overlay.Overlay

object TileSources {
    private val osmBase = arrayOf(
        "https://a.tile.openstreetmap.org",
        "https://b.tile.openstreetmap.org",
        "https://c.tile.openstreetmap.org",
    )

    val OPEN_STREET_MAP = object : OnlineTileSourceBase(
        "OPEN_STREET_MAP", 0, 19, 256, "png", osmBase,
    ) {
        override fun getTileURLString(pMapTileIndex: Long): String {
            return baseUrl + "/" + MapTileIndex.getZoom(pMapTileIndex) +
                    "/" + MapTileIndex.getX(pMapTileIndex) +
                    "/" + MapTileIndex.getY(pMapTileIndex) + ".png"
        }
    }

    private val darkMatrix = ColorMatrix(floatArrayOf(
        -1f, 0f, 0f, 0f, 255f,
        0f, -1f, 0f, 0f, 255f,
        0f, 0f, -1f, 0f, 255f,
        0f, 0f, 0f, 1f, 0f,
    ))
    val DARK_FILTER = ColorMatrixColorFilter(darkMatrix)
}

class MapRef(
    private val context: Context,
    private val onStopTap: (BusStop) -> Unit,
    private val onBusTap: (BusPos) -> Unit,
    private val onMapTap: () -> Unit = {},
    private val onMapScroll: () -> Unit = {},
) {

    private var mapView: MapView? = null
    private lateinit var stopsOverlay: StopsOverlay
    private lateinit var busesOverlay: BusesOverlay
    private lateinit var myLocationOverlay: MyLocationOverlay
    private var zoomOverlayRef: ZoomGestureOverlay? = null
    private val routePolylines = ArrayList<Polyline>()

    private var dark = false
    private var centeredCityId: Int? = null
    private var lastFocusUid: Long? = null
    private var currentSource: ITileSource? = null
    private var darkApplied = false
    private var compassOverlay: CompassOverlay? = null
    private var lastFollowMode: FollowMode = FollowMode.NONE
    private var orientationResetPending = false
    private var suppressScrollCallback = false
    private var suppressToken = 0
    private var lastCenterLat = 0.0
    private var lastCenterLon = 0.0

    private fun programmaticScrollMove(durationMs: Long) {
        val token = ++suppressToken
        suppressScrollCallback = true
        zoomTickerHandler.postDelayed(
            { if (suppressToken == token) suppressScrollCallback = false },
            durationMs,
        )
    }

    fun map(): MapView? = mapView

    private var zoomAnimator: android.animation.ValueAnimator? = null
    private val zoomTickerHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var zoomTicker: Runnable? = null

    fun animateZoomBy(delta: Double) {
        stopZoomContinuous()
        val mv = mapView ?: return
        zoomAnimator?.cancel()
        val from = mv.zoomLevelDouble
        val to = (from + delta).coerceIn(mv.minZoomLevel, mv.maxZoomLevel)
        if (to == from) return
        val anim = android.animation.ValueAnimator.ofFloat(from.toFloat(), to.toFloat()).apply {
            duration = 260
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { mv.controller.setZoom((it.animatedValue as Float).toDouble()) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (zoomAnimator === animation) zoomAnimator = null
                }
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    if (zoomAnimator === animation) zoomAnimator = null
                }
            })
            start()
        }
        zoomAnimator = anim
    }

    fun startZoomContinuous(direction: Double) {
        stopZoomContinuous()
        zoomAnimator?.cancel()
        zoomAnimator = null
        val mv = mapView ?: return
        if (direction == 0.0) return
        val rate = 2.4
        var last = android.os.SystemClock.elapsedRealtime()
        val ticker = object : Runnable {
            override fun run() {
                val now = android.os.SystemClock.elapsedRealtime()
                val dt = (now - last).toDouble() / 1000.0
                last = now
                if (dt > 0 && zoomTicker === this) {
                    val cur = mv.zoomLevelDouble
                    val next = (cur + direction * rate * dt).coerceIn(mv.minZoomLevel, mv.maxZoomLevel)
                    mv.controller.setZoom(next)
                }
                if (zoomTicker === this) {
                    zoomTickerHandler.postDelayed(this, 16)
                }
            }
        }
        zoomTicker = ticker
        last = android.os.SystemClock.elapsedRealtime()
        zoomTickerHandler.post(ticker)
    }

    fun stopZoomContinuous() {
        zoomTicker?.let { zoomTickerHandler.removeCallbacks(it) }
        zoomTicker = null
    }

    fun resetCompass() {
        orientationResetPending = true
        val mv = mapView ?: return
        val current = mv.mapOrientation
        if (current == 0f) {
            mv.setMapOrientation(0f)
            return
        }
        var d = (-current) % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        if (d == 0f) {
            mv.setMapOrientation(0f)
            return
        }
        val end = current + d
        val animator = android.animation.ValueAnimator.ofFloat(current, end)
        animator.duration = 300
        animator.interpolator = android.view.animation.DecelerateInterpolator()
        animator.addUpdateListener { mv.setMapOrientation(it.animatedValue as Float) }
        animator.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                mv.setMapOrientation(0f)
            }
            override fun onAnimationCancel(animation: android.animation.Animator) {
                mv.setMapOrientation(0f)
            }
        })
        animator.start()
    }

    fun create(): MapView {
        Configuration.getInstance().userAgentValue = "OSBus/1.0 (Android bus tracker; com.kotekompotek.osbus)"
        val mv = MapView(context).apply {
            setTileSource(TileSources.OPEN_STREET_MAP)
            setMultiTouchControls(true)
            setBuiltInZoomControls(false)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 3.0
            maxZoomLevel = 21.0
            controller.setZoom(13.0)
        }
        val density = context.resources.displayMetrics.density
        stopsOverlay = StopsOverlay(density, { dark }, onStopTap)
        var tileDataRestore: Boolean? = null
        val rotationOverlay = SmoothRotationOverlay(mv) { active ->
            if (active) {
                tileDataRestore = runCatching { mv.tileProvider.useDataConnection() }.getOrDefault(true)
                runCatching { mv.setUseDataConnection(false) }
            } else {
                tileDataRestore?.let { runCatching { mv.setUseDataConnection(it) } }
                tileDataRestore = null
                mv.invalidate()
            }
        }
        rotationOverlay.isEnabled = true
        val zoomOverlay = ZoomGestureOverlay(density)
        zoomOverlayRef = zoomOverlay
        mv.overlays.add(zoomOverlay)
        stopsOverlay.isZooming = { zoomOverlay.isZooming }
        busesOverlay = BusesOverlay(density, onBusTap)
        busesOverlay.isZooming = { zoomOverlay.isZooming }
        myLocationOverlay = MyLocationOverlay(density)

        val tapOverlay = MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean {
                if (zoomOverlay.isZooming) return false
                onMapTap()
                return true
            }
            override fun longPressHelper(p: GeoPoint?): Boolean = false
        })

        compassOverlay = CompassOverlay(density)

        mv.overlays.add(tapOverlay)
        mv.overlays.add(stopsOverlay)
        mv.overlays.add(busesOverlay)
        mv.overlays.add(myLocationOverlay)
        mv.overlays.add(compassOverlay)
        mv.overlays.add(rotationOverlay)

        mv.addMapListener(object : org.osmdroid.events.MapListener {
            override fun onScroll(event: org.osmdroid.events.ScrollEvent?): Boolean {
                if (!suppressScrollCallback) onMapScroll()
                return false
            }
            override fun onZoom(event: org.osmdroid.events.ZoomEvent?): Boolean = false
        })

        mapView = mv
        return mv
    }

    fun apply(state: UiState, isDark: Boolean) {
        val mv = mapView ?: return
        dark = isDark

        stopsOverlay.sizeMultiplier = { state.stopMarkerSize }
        busesOverlay.sizeMultiplier = { state.busMarkerSize }

        val city = state.city
        if (city != null && centeredCityId != city.id) {
            centeredCityId = city.id
            mv.controller.setZoom(city.zoom.toDouble())
            mv.controller.setCenter(GeoPoint(city.lat, city.lon))
        }

        if (currentSource !== TileSources.OPEN_STREET_MAP) {
            currentSource = TileSources.OPEN_STREET_MAP
            mv.setTileSource(TileSources.OPEN_STREET_MAP)
        }

        if (isDark && !darkApplied) {
            try {
                mv.overlayManager.tilesOverlay.setColorFilter(TileSources.DARK_FILTER)
                darkApplied = true
            } catch (_: Exception) {}
        } else if (!isDark && darkApplied) {
            try {
                mv.overlayManager.tilesOverlay.setColorFilter(null)
                darkApplied = false
            } catch (_: Exception) {}
        }

        stopsOverlay.stops = state.stops
        stopsOverlay.highlightStopIds = state.selectedRoute?.directions
            ?.flatMap { it.stopIds }?.toSet() ?: emptySet()
        stopsOverlay.selectedStopId = state.selectedStop?.id

        val trackedRouteIdSet = state.trackedRouteIds
        stopsOverlay.highlightRouteIds = trackedRouteIdSet

        busesOverlay.buses = state.mapBuses
        busesOverlay.labelProvider = { id ->
            state.routes.find { it.id == id }?.name ?: id.toString()
        }
        busesOverlay.routeTypeProvider = { id ->
            val route = state.routes.find { it.id == id }
            com.kotekompotek.osbus.data.transportTypeFor(route?.typeId ?: 0L, route?.name ?: "", state.city?.id ?: 0)
        }
        busesOverlay.highlightRouteIds =
            state.selectedRoute?.let { setOf(it.id) } ?: emptySet()
        busesOverlay.multiTrackedIds = trackedRouteIdSet

        myLocationOverlay.location = state.myLocation
        myLocationOverlay.accuracyMeters = state.myAccuracy

        rebuildRouteLines(mv, state.selectedRoute?.directions ?: emptyList(), state, trackedRouteIdSet)

        compassOverlay?.let { co ->
            co.northHeading = mv.mapOrientation.toDouble()
            co.isVisible = state.followMode == FollowMode.COMPASS
        }

        when (state.followMode) {
            FollowMode.NONE -> {
                compassOverlay?.isVisible = false
                if (orientationResetPending) {
                    mv.setMapOrientation(0f)
                    orientationResetPending = false
                }
                if (lastFollowMode == FollowMode.COMPASS || lastFollowMode == FollowMode.FOLLOW) {
                    lastCenterLat = 0.0
                    lastCenterLon = 0.0
                }
            }
            FollowMode.FOLLOW -> {
                compassOverlay?.isVisible = false
                state.focus?.let { f ->
                    if (lastFocusUid != f.uid) {
                        lastFocusUid = f.uid
                        val targetZoom = if (f.isLocationFocus) zoomForMeters(mv, 300.0, f.lat) else mv.zoomLevelDouble
                        programmaticScrollMove(650)
                        mv.controller.animateTo(GeoPoint(f.lat, f.lon), targetZoom, 500L)
                        lastCenterLat = f.lat
                        lastCenterLon = f.lon
                    }
                }
                if (state.myLocation != null) {
                    val lat = state.myLocation.lat
                    val lon = state.myLocation.lon
                    val dist = GeoCalc.distance(lastCenterLat, lastCenterLon, lat, lon)
                    if (dist > 10.0 || lastCenterLat == 0.0) {
                        programmaticScrollMove(800)
                        mv.controller.animateTo(GeoPoint(lat, lon))
                        lastCenterLat = lat
                        lastCenterLon = lon
                    }
                }
            }
            FollowMode.COMPASS -> {
                val heading = state.compassHeading
                mv.setMapOrientation(-heading)
                compassOverlay?.let { co ->
                    co.northHeading = heading.toDouble()
                    co.isVisible = true
                }
                if (state.myLocation != null) {
                    val lat = state.myLocation.lat
                    val lon = state.myLocation.lon
                    val dist = GeoCalc.distance(lastCenterLat, lastCenterLon, lat, lon)
                    if (dist > 10.0 || lastCenterLat == 0.0) {
                        programmaticScrollMove(800)
                        mv.controller.animateTo(GeoPoint(lat, lon))
                        lastCenterLat = lat
                        lastCenterLon = lon
                    }
                }
            }
        }
        lastFollowMode = state.followMode

        if (state.followMode == FollowMode.NONE) {
            state.focus?.let { f ->
                if (lastFocusUid != f.uid) {
                    lastFocusUid = f.uid
                    val targetZoom = if (f.isLocationFocus) zoomForMeters(mv, 300.0, f.lat) else mv.zoomLevelDouble
                    programmaticScrollMove(650)
                    mv.controller.animateTo(GeoPoint(f.lat, f.lon), targetZoom, 500L)
                }
            }
        }

        mv.invalidate()
    }

    private fun zoomForMeters(mv: MapView, meters: Double, lat: Double): Double {
        val screenHeight = mv.height.toDouble()
        if (screenHeight <= 0 || meters <= 0) return 15.0
        val metersPerPixel = meters / (screenHeight * 0.4)
        val zoom = kotlin.math.log2(156543.03 * kotlin.math.cos(Math.toRadians(lat)) / metersPerPixel)
        return zoom.coerceIn(5.0, 19.0)
    }

    private val routeColors = intArrayOf(
        Color.rgb(0x0E, 0x7D, 0xE0),
        Color.rgb(0xE8, 0x59, 0x0C),
        Color.rgb(0x2F, 0x9E, 0x44),
        Color.rgb(0xC2, 0x25, 0x5C),
        Color.rgb(0x6A, 0x4C, 0x93),
    )

    private fun rebuildRouteLines(
        mv: MapView,
        dirs: List<RouteDirection>,
        state: UiState,
        trackedRouteIds: Set<Long>,
    ) {
        val density = context.resources.displayMetrics.density

        for (p in routePolylines) {
            try { mv.overlays.remove(p) } catch (_: Exception) {}
        }
        routePolylines.clear()

        if (dirs.isEmpty() || state.selectedRoute == null) return

        dirs.forEachIndexed { i, d ->
            if (d.line.isEmpty()) return@forEachIndexed
            val poly = Polyline()
            poly.setPoints(d.line.map { GeoPoint(it.first, it.second) })
            poly.outlinePaint.color = routeColors[i % routeColors.size]
            poly.outlinePaint.strokeWidth = 6f * density
            routePolylines.add(poly)
        }

        val insertAt = 1
        for (j in routePolylines.size - 1 downTo 0) {
            mv.overlays.add(insertAt, routePolylines[j])
        }
    }
}

class CompassOverlay(
    private val density: Float,
) : Overlay() {

    var northHeading: Double = 0.0
    var isVisible: Boolean = false

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(200, 40, 44, 52)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = Color.argb(100, 120, 120, 120)
    }
    private val northPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.rgb(0xE8, 0x59, 0x0C)
    }
    private val southPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textSize = 9f * density
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow || !isVisible) return
        val cx = canvas.width - 36f * density
        val cy = 90f * density
        val radius = 18f * density

        canvas.drawCircle(cx, cy, radius + 2f * density, borderPaint)
        canvas.drawCircle(cx, cy, radius, bgPaint)

        canvas.save()
        canvas.rotate(-northHeading.toFloat(), cx, cy)
        val arrowSize = radius * 0.55f
        val northPath = Path()
        northPath.moveTo(cx, cy - arrowSize)
        northPath.lineTo(cx - arrowSize * 0.45f, cy)
        northPath.lineTo(cx + arrowSize * 0.45f, cy)
        northPath.close()
        canvas.drawPath(northPath, northPaint)

        val southPath = Path()
        southPath.moveTo(cx, cy + arrowSize)
        southPath.lineTo(cx - arrowSize * 0.45f, cy)
        southPath.lineTo(cx + arrowSize * 0.45f, cy)
        southPath.close()
        canvas.drawPath(southPath, southPaint)
        canvas.restore()

        textPaint.color = Color.WHITE
        canvas.drawText("С", cx, cy - radius - 5f * density, textPaint)
    }
}

private class SmoothRotationOverlay(
    private val mapView: MapView,
    private val onGestureChanged: (Boolean) -> Unit = {},
) : Overlay() {

    companion object {
        const val TAG = "ONAY_ROT"
        private const val MIN_ROT_DELTA_DEG = 0.5f
    }

    private var gestureActive = false
    private var totalDeg = 0f
    private var baseOrientation = 0f
    private var baseZoom = 0.0
    private var prevAngle = Double.NaN
    private var startDist = 1f

    private var pendingOrientation: Float? = null
    private var pendingZoom: Double? = null
    private var frameScheduled = false

    private val choreographer: Choreographer = Choreographer.getInstance()
    private val frameCallback: Choreographer.FrameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameScheduled = false
            pendingOrientation?.let { mapView.setMapOrientation(it) }
            pendingZoom?.let { mapView.controller.setZoom(it) }
            pendingOrientation = null
            pendingZoom = null
        }
    }

    private fun scheduleApply() {
        if (!frameScheduled) {
            frameScheduled = true
            choreographer.postFrameCallback(frameCallback)
        }
    }

    private fun lineAngleDeg(event: MotionEvent): Double =
        Math.toDegrees(
            Math.atan2(
                (event.getY(0) - event.getY(1)).toDouble(),
                (event.getX(0) - event.getX(1)).toDouble(),
            )
        )

    private fun fingerDist(event: MotionEvent): Float {
        val dx = event.getX(0) - event.getX(1)
        val dy = event.getY(0) - event.getY(1)
        return Math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()
    }

    private fun reAnchorAngle(event: MotionEvent): Double {
        val removed = event.actionIndex
        if (event.pointerCount < 3) return Double.NaN
        val idx = (0 until event.pointerCount).filter { it != removed }
        if (idx.size < 2) return Double.NaN
        return Math.toDegrees(
            Math.atan2(
                (event.getY(idx[0]) - event.getY(idx[1])).toDouble(),
                (event.getX(idx[0]) - event.getX(idx[1])).toDouble(),
            )
        ) + mapView.mapOrientation
    }

    private fun endGesture() {
        gestureActive = false
        onGestureChanged(false)
        Log.d(TAG, "ROT_STOP deg=$totalDeg")
    }

    override fun onTouchEvent(event: MotionEvent, mapView: MapView): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (!gestureActive && event.pointerCount >= 2) {
                    gestureActive = true
                    totalDeg = 0f
                    prevAngle = lineAngleDeg(event) + mapView.mapOrientation
                    startDist = fingerDist(event).coerceAtLeast(1f)
                    baseOrientation = mapView.mapOrientation
                    baseZoom = mapView.zoomLevelDouble
                    onGestureChanged(true)
                    Log.d(TAG, "ROT_START ori=$baseOrientation zoom=$baseZoom")
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (gestureActive && event.pointerCount >= 2) {
                    val ang = lineAngleDeg(event) + mapView.mapOrientation
                    if (!prevAngle.isNaN()) {
                        var delta = ang - prevAngle
                        if (delta >= 180.0) delta -= 360.0
                        if (delta < -180.0) delta += 360.0
                        if (Math.abs(delta) >= MIN_ROT_DELTA_DEG) {
                            totalDeg += delta.toFloat()
                            val o = (baseOrientation + totalDeg) % 360f
                            pendingOrientation = if (o < 0f) o + 360f else o
                        }
                    }
                    prevAngle = ang
                    val factor = fingerDist(event) / startDist
                    val z = baseZoom + Math.log(factor.toDouble()) / Math.log(2.0)
                    pendingZoom = z.coerceIn(mapView.minZoomLevel, mapView.maxZoomLevel)
                    scheduleApply()
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (gestureActive) {
                    if (event.pointerCount >= 3) {
                        val a = reAnchorAngle(event)
                        if (!a.isNaN()) prevAngle = a
                    } else {
                        endGesture()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (gestureActive) endGesture()
            }
        }
        return gestureActive || event.pointerCount >= 2
    }
}
