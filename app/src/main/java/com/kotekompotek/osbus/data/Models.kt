package com.kotekompotek.osbus.data

import com.kotekompotek.osbus.R

data class City(
    val id: Int,
    val name: String,
    val host: String,
    val lat: Double,
    val lon: Double,
    val zoom: Int,
)

data class BusStop(
    val id: Long,
    val name: String,
    val lat: Double,
    val lon: Double,
    val routeIds: List<Long>,
)

data class RouteSummary(
    val id: Long,
    val typeId: Long,
    val name: String,
)

enum class TransportType(val label: String, val iconRes: Int) {
    BUS("автобус", R.drawable.ic_transport_bus),
    TROLLEYBUS("троллейбус", R.drawable.ic_transport_trolleybus),
    TRAM("трамвай", R.drawable.ic_transport_tram),
    MINIBUS("маршрутка", R.drawable.ic_transport_minibus),
    UNKNOWN("транспорт", R.drawable.ic_transport_unknown),
}

fun transportTypeFor(typeId: Long, routeName: String = "", cityId: Int = 0): TransportType {
    if (typeId == 1L) return TransportType.BUS
    if (typeId == 2L) return TransportType.TROLLEYBUS
    if (typeId == 3L) return TransportType.TRAM
    if (typeId == 4L) return TransportType.MINIBUS
    if (typeId == 5L) return TransportType.BUS
    val name = routeName.trim()
    if (name.all { it.isDigit() } && name.length >= 3) return TransportType.MINIBUS
    return TransportType.BUS
}

data class BusPos(
    val deviceId: Long,
    val routeId: Long,
    val directionIndex: Int,
    val lat: Double,
    val lon: Double,
    val bearing: Double,
    val timestampMs: Long = 0L,
    val smoothLat: Double = lat,
    val smoothLon: Double = lon,
)

data class RouteDirection(
    val index: Int,
    val line: List<Pair<Double, Double>>,
    val distanceMeters: Double,
    val stopIds: List<Long>,
    val stopOffsets: List<Double>,
)

data class RouteDetail(
    val id: Long,
    val name: String,
    val typeId: Long,
    val directions: List<RouteDirection>,
)

data class Arrival(
    val routeId: Long,
    val etaMinutes: Int,
    val timestampEpochSec: Long?,
    val fromOnay: Boolean,
)

data class StopArrivalRow(
    val routeId: Long,
    val routeName: String,
    val eta: String,
    val etaMinutes: Int?,
    val fromOnay: Boolean,
    val distanceMeters: Int?,
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class TrackedRouteList(
    val name: String,
    val routeIds: List<Long>,
    val createdAt: Long = System.currentTimeMillis(),
)

val CITIES = listOf(
    City(10, "Усть-Каменогорск", "oskemenbus.kz", 49.9500, 82.6147, 12),
)

const val CITY_DETECT_RADIUS_METERS = 50_000.0

fun detectCity(lat: Double, lon: Double): City? {
    var best: City? = null
    var bestDist = Double.MAX_VALUE
    for (c in CITIES) {
        val d = GeoCalc.distance(lat, lon, c.lat, c.lon)
        if (d < bestDist) {
            bestDist = d
            best = c
        }
    }
    return if (best != null && bestDist <= CITY_DETECT_RADIUS_METERS) best else null
}
