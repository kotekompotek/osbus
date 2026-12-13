package com.kotekompotek.osbus.ui.map

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import androidx.compose.ui.graphics.toArgb
import com.kotekompotek.osbus.data.BusPos
import com.kotekompotek.osbus.data.BusStop
import com.kotekompotek.osbus.data.GeoCalc
import com.kotekompotek.osbus.ui.theme.OnayBlue
import com.kotekompotek.osbus.ui.theme.TrolleyColor
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import kotlin.math.max

class StopsOverlay(
    private val density: Float,
    private val isDark: () -> Boolean,
    private val onStopTap: (BusStop) -> Unit,
) : Overlay() {

    var stops: List<BusStop> = emptyList()
    var highlightStopIds: Set<Long> = emptySet()
    var highlightRouteIds: Set<Long> = emptySet()
    var selectedStopId: Long? = null
    var sizeMultiplier: () -> Float = { 1f }
    var isZooming: () -> Boolean = { false }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textSize = 11f * density
        setShadowLayer(1.5f * density, 0f, 1f, Color.argb(150, 0, 0, 0))
    }
    private val hlPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tmp = Point()

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow || stops.isEmpty()) return
        val t0 = SystemClock.elapsedRealtimeNanos()
        val proj = mapView.projection
        val w = canvas.width
        val h = canvas.height
        val zoom = mapView.zoomLevelDouble
        val dark = isDark()
        val labelMode = zoom >= 15.5
        val labelAtMost = 40
        val mapRotation = mapView.mapOrientation

        dotPaint.color = OnayBlue.toArgb()
        ringPaint.color = if (dark) Color.rgb(30, 34, 38) else Color.WHITE
        textPaint.color = if (dark) Color.rgb(228, 230, 233) else Color.rgb(32, 34, 36)
        hlPaint.color = TrolleyColor.toArgb()
        hlPaint.alpha = 220

        val radius = 5.5f * density * sizeMultiplier()
        var drawnLabels = 0
        var selectedStop: BusStop? = null
        for (s in stops) {
            if (s.id == selectedStopId) {
                selectedStop = s
                continue
            }
            proj.toPixels(GeoPoint(s.lat, s.lon), tmp)

            val highlighted = s.id in highlightStopIds
            if (highlighted) {
                canvas.drawCircle(tmp.x.toFloat(), tmp.y.toFloat(), radius + 3f * density, ringPaint)
                canvas.drawCircle(tmp.x.toFloat(), tmp.y.toFloat(), radius + 2f * density, hlPaint)
            } else {
                canvas.drawCircle(tmp.x.toFloat(), tmp.y.toFloat(), radius, ringPaint)
                canvas.drawCircle(tmp.x.toFloat(), tmp.y.toFloat(), max(radius - 1.5f * density, 1f), dotPaint)
            }

            if (labelMode && drawnLabels < labelAtMost) {
                canvas.save()
                if (mapRotation != 0f) canvas.rotate(-mapRotation, tmp.x.toFloat(), tmp.y.toFloat())
                canvas.drawText(s.name, tmp.x.toFloat() + 8f * density, tmp.y.toFloat() - 6f * density, textPaint)
                canvas.restore()
                drawnLabels++
            }
        }
        if (selectedStop != null) {
            proj.toPixels(GeoPoint(selectedStop.lat, selectedStop.lon), tmp)
            val selRadius = radius * 1.8f
            val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.rgb(0xE8, 0x59, 0x0C)
                alpha = 60
            }
            canvas.drawCircle(tmp.x.toFloat(), tmp.y.toFloat(), selRadius + 6f * density, outerPaint)
            ringPaint.color = Color.rgb(0xE8, 0x59, 0x0C)
            canvas.drawCircle(tmp.x.toFloat(), tmp.y.toFloat(), selRadius + 2f * density, ringPaint)
            dotPaint.color = Color.rgb(0xE8, 0x59, 0x0C)
            canvas.drawCircle(tmp.x.toFloat(), tmp.y.toFloat(), selRadius, dotPaint)
            ringPaint.color = if (dark) Color.rgb(30, 34, 38) else Color.WHITE
            canvas.drawCircle(tmp.x.toFloat(), tmp.y.toFloat(), selRadius, ringPaint)
            dotPaint.color = Color.rgb(0xE8, 0x59, 0x0C)
            canvas.drawCircle(tmp.x.toFloat(), tmp.y.toFloat(), max(selRadius - 2f * density, 1f), dotPaint)
            canvas.save()
            if (mapRotation != 0f) canvas.rotate(-mapRotation, tmp.x.toFloat(), tmp.y.toFloat())
            textPaint.color = Color.rgb(0xE8, 0x59, 0x0C)
            canvas.drawText(selectedStop.name, tmp.x.toFloat() + 10f * density, tmp.y.toFloat() - 8f * density, textPaint)
            textPaint.color = if (dark) Color.rgb(228, 230, 233) else Color.rgb(32, 34, 36)
            canvas.restore()
        }
        val us = (SystemClock.elapsedRealtimeNanos() - t0) / 1000
        if (us > 4000 && SystemClock.elapsedRealtime() - lastStopsLogMs > 250) {
            lastStopsLogMs = SystemClock.elapsedRealtime()
            Log.d("ONAY_STOPS", "draw_us=$us stops=${stops.size}")
        }
    }

    private var lastStopsLogMs = 0L

    private fun stopAt(e: MotionEvent, mapView: MapView): BusStop? {
        val proj = mapView.projection
        val radiusPx = 60f * density
        var best: BusStop? = null
        var bestD = radiusPx * radiusPx
        for (s in stops) {
            proj.toPixels(GeoPoint(s.lat, s.lon), tmp)
            val dx = e.x - tmp.x
            val dy = e.y - tmp.y
            val d = dx * dx + dy * dy
            if (d < bestD) {
                bestD = d
                best = s
            }
        }
        return best
    }

    override fun onSingleTapConfirmed(e: MotionEvent, mapView: MapView): Boolean {
        if (isZooming()) return false
        val s = stopAt(e, mapView) ?: return false
        onStopTap(s)
        return true
    }
}

class BusesOverlay(
    private val density: Float,
    private val onBusTap: (BusPos) -> Unit,
) : Overlay() {

    var buses: List<BusPos> = emptyList()
    var highlightRouteIds: Set<Long> = emptySet()
    var multiTrackedIds: Set<Long> = emptySet()
    var labelProvider: (Long) -> String = { it.toString() }
    var sizeMultiplier: () -> Float = { 1f }
    var routeTypeProvider: (Long) -> com.kotekompotek.osbus.data.TransportType = { com.kotekompotek.osbus.data.TransportType.BUS }
    var isZooming: () -> Boolean = { false }

    private data class BusState(
        val fromLat: Double, val fromLon: Double,
        val toLat: Double, val toLon: Double,
        val startTimeMs: Long,
    )
    private val busStates = HashMap<Long, BusState>()
    private val refreshPeriodMs = 8_000L

    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val circleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textSize = 10f * density
        typeface = android.graphics.Typeface.create(
            android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD
        )
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val tmp = Point()

    private fun getDrawPosition(b: BusPos): Pair<Double, Double> {
        val now = System.currentTimeMillis()
        val existing = busStates[b.deviceId]
        if (existing == null || existing.toLat != b.lat || existing.toLon != b.lon) {
            val fromLat: Double
            val fromLon: Double
            if (existing != null) {
                val elapsed = (now - existing.startTimeMs).toDouble()
                val t = (elapsed / refreshPeriodMs).coerceIn(0.0, 1.0)
                fromLat = existing.fromLat + (existing.toLat - existing.fromLat) * t
                fromLon = existing.fromLon + (existing.toLon - existing.fromLon) * t
            } else {
                fromLat = b.lat
                fromLon = b.lon
            }
            busStates[b.deviceId] = BusState(fromLat, fromLon, b.lat, b.lon, now)
            return Pair(fromLat, fromLon)
        }
        val elapsed = (now - existing.startTimeMs).toDouble()
        val t = (elapsed / refreshPeriodMs).coerceIn(0.0, 1.0)
        return Pair(
            existing.fromLat + (existing.toLat - existing.fromLat) * t,
            existing.fromLon + (existing.toLon - existing.fromLon) * t,
        )
    }

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow || buses.isEmpty()) return
        val drawT0 = SystemClock.elapsedRealtimeNanos()
        val proj = mapView.projection
        val w = canvas.width
        val h = canvas.height
        val radius = 12f * density * sizeMultiplier()
        val mapRotation = mapView.mapOrientation

        for (b in buses) {
            val (drawLat, drawLon) = getDrawPosition(b)
            proj.toPixels(GeoPoint(drawLat, drawLon), tmp)

            val cx = tmp.x.toFloat()
            val cy = tmp.y.toFloat()

            val isHighlighted = b.routeId in highlightRouteIds

            val tt = routeTypeProvider(b.routeId)
            circlePaint.color = when {
                isHighlighted -> Color.rgb(0xE8, 0x59, 0x0C)
                else -> when (tt) {
                    com.kotekompotek.osbus.data.TransportType.BUS -> OnayBlue.toArgb()
                    com.kotekompotek.osbus.data.TransportType.TRAM -> Color.rgb(0x2F, 0x9E, 0x44)
                    com.kotekompotek.osbus.data.TransportType.MINIBUS -> Color.rgb(0x6A, 0x4C, 0x93)
                    com.kotekompotek.osbus.data.TransportType.TROLLEYBUS -> Color.rgb(0xE8, 0xC8, 0x0C)
                    com.kotekompotek.osbus.data.TransportType.UNKNOWN -> OnayBlue.toArgb()
                }
            }
            circleStrokePaint.color = if (b.routeId in multiTrackedIds)
                Color.rgb(0x2F, 0x9E, 0x44) else Color.WHITE

            canvas.drawCircle(cx, cy, radius, circlePaint)
            canvas.drawCircle(cx, cy, radius, circleStrokePaint)

            val label = labelProvider(b.routeId)
            textPaint.textSize = 9f * density * sizeMultiplier()
            canvas.save()
            if (mapRotation != 0f) canvas.rotate(-mapRotation, cx, cy)
            canvas.drawText(label, cx, cy - (textPaint.ascent() + textPaint.descent()) / 2, textPaint)
            canvas.restore()

            canvas.save()
            canvas.rotate(b.bearing.toFloat(), cx, cy)
            arrowPaint.color = Color.WHITE
            val arrowPath = Path()
            val arrowY = cy - radius - 1f * density
            val arrowSize = 5f * density
            arrowPath.moveTo(cx, arrowY - arrowSize * 1.5f)
            arrowPath.lineTo(cx - arrowSize, arrowY)
            arrowPath.lineTo(cx + arrowSize, arrowY)
            arrowPath.close()
            canvas.drawPath(arrowPath, arrowPaint)
            canvas.restore()
        }
        mapView.postInvalidateDelayed(500)
        val drawUs = (SystemClock.elapsedRealtimeNanos() - drawT0) / 1000
        if (SystemClock.elapsedRealtime() - lastBusLogMs > 800) {
            lastBusLogMs = SystemClock.elapsedRealtime()
            Log.d("ONAY_BUS", "bus_count=${buses.size} draw_us=$drawUs")
        }
    }

    private var lastBusLogMs = 0L

    private fun busAt(e: MotionEvent, mapView: MapView): BusPos? {
        val proj = mapView.projection
        val r2 = 50f * density
        val rr = r2 * r2
        for (b in buses) {
            val (lat, lon) = getDrawPosition(b)
            proj.toPixels(GeoPoint(lat, lon), tmp)
            val dx = e.x - tmp.x
            val dy = e.y - tmp.y
            if (dx * dx + dy * dy <= rr) return b
        }
        return null
    }

    override fun onSingleTapConfirmed(e: MotionEvent, mapView: MapView): Boolean {
        if (isZooming()) return false
        val b = busAt(e, mapView) ?: return false
        onBusTap(b)
        return true
    }
}

class MyLocationOverlay(
    private val density: Float,
) : Overlay() {

    var location: com.kotekompotek.osbus.ui.LocationData? = null
    var accuracyMeters: Float = 50f

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val accPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = OnayBlue.toArgb()
        alpha = 40
    }
    private val accBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = OnayBlue.toArgb()
        alpha = 80
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val tmp = Point()

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow) return
        val loc = location ?: return
        val proj = mapView.projection
        proj.toPixels(GeoPoint(loc.lat, loc.lon), tmp)
        val cx = tmp.x.toFloat()
        val cy = tmp.y.toFloat()

        val zoom = mapView.zoomLevelDouble
        val metersPerPixel = 156543.03 * kotlin.math.cos(Math.toRadians(loc.lat)) / (1 shl zoom.toInt())
        val radiusPx = (accuracyMeters / metersPerPixel).toFloat()

        canvas.drawCircle(cx, cy, radiusPx, accPaint)
        canvas.drawCircle(cx, cy, radiusPx, accBorderPaint)
        dotPaint.color = OnayBlue.toArgb()
        canvas.drawCircle(cx, cy, 7f * density, dotPaint)
        ringPaint.color = Color.WHITE
        canvas.drawCircle(cx, cy, 7f * density, ringPaint)
    }
}

class ZoomGestureOverlay(private val density: Float) : Overlay() {

    private var firstTapTime = 0L
    private var firstTapX = 0f
    private var firstTapY = 0f
    var isZooming = false
        private set
    private var zoomStartY = 0f
    private var zoomStartLevel = 0.0

    private companion object {
        const val DOUBLE_TAP_TIMEOUT = 350L
        const val TAP_SLOP = 80f * 2
        const val ZOOM_SENSITIVITY = 0.008
    }

    override fun onDoubleTapEvent(e: MotionEvent, mapView: MapView): Boolean {
        return false
    }

    override fun onSingleTapConfirmed(e: MotionEvent, mapView: MapView): Boolean {
        return false
    }

    override fun onTouchEvent(event: MotionEvent, mapView: MapView): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val now = System.currentTimeMillis()
                if (isZooming) {
                    isZooming = false
                    return false
                }
                val dx = event.x - firstTapX
                val dy = event.y - firstTapY
                if (now - firstTapTime < DOUBLE_TAP_TIMEOUT && dx * dx + dy * dy < TAP_SLOP) {
                    isZooming = true
                    zoomStartY = event.y
                    zoomStartLevel = mapView.zoomLevelDouble
                    firstTapTime = 0L
                    return true
                }
                firstTapTime = now
                firstTapX = event.x
                firstTapY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (isZooming) {
                    val dy = event.y - zoomStartY
                    val newZoom = zoomStartLevel + dy * ZOOM_SENSITIVITY
                    mapView.controller.setZoom(newZoom.coerceIn(mapView.minZoomLevel, mapView.maxZoomLevel))
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isZooming) {
                    isZooming = false
                    return true
                }
            }
        }
        return false
    }
}
