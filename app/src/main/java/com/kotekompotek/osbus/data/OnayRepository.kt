package com.kotekompotek.osbus.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.ConcurrentHashMap

class OnayRepository(private val settings: SettingsStore, private val context: Context) {

    private val _stops = MutableStateFlow<List<BusStop>>(emptyList())
    val stops: StateFlow<List<BusStop>> get() = _stops

    private val _routes = MutableStateFlow<List<RouteSummary>>(emptyList())
    val routes: StateFlow<List<RouteSummary>> get() = _routes

    private val _city = MutableStateFlow<City?>(null)
    val city: StateFlow<City?> get() = _city

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> get() = _loading

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> get() = _lastError

    private val routeCache = ConcurrentHashMap<Long, RouteDetail>()
    private var client: OskemenClient? = null

    private var _speedStats: BusSpeedStats? = null
    val speedStats: BusSpeedStats
        get() {
            if (_speedStats == null) _speedStats = BusSpeedStats(context)
            return _speedStats!!
        }

    private var _lastPositions = HashMap<Long, Pair<Double, Double>>()
    private val stopsCacheFile = java.io.File(context.filesDir, "stops_cache.json")
    private val routesCacheFile = java.io.File(context.filesDir, "routes_cache.json")

    fun setBackend(cityId: Int, newToken: String): Boolean {
        val c = CITIES.find { it.id == cityId } ?: CITIES.first()
        if (client != null && _city.value?.id == c.id) return false
        client = OskemenClient(c)
        routeCache.clear()
        _city.value = c
        return true
    }

    suspend fun loadBase() {
        val cl = client ?: return
        _loading.value = true
        _lastError.value = null

        loadCachedBase()

        try {
            val stops = runCatching { cl.listStops() }.getOrElse { e ->
                _lastError.value = "Ошибка загрузки остановок: ${e.message}"
                emptyList()
            }
            val routes = runCatching { cl.listRoutes() }.getOrElse { e ->
                if (_lastError.value == null) _lastError.value = "Ошибка загрузки маршрутов: ${e.message}"
                emptyList()
            }
            _stops.value = stops
            _routes.value = routes
            if (stops.isNotEmpty() || routes.isNotEmpty()) {
                saveCachedBase(stops, routes)
            }
        } finally {
            _loading.value = false
        }
    }

    private fun loadCachedBase() {
        try {
            if (stopsCacheFile.exists()) {
                val arr = org.json.JSONArray(stopsCacheFile.readText())
                val list = ArrayList<BusStop>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val rIds = o.getJSONArray("routeIds")
                    list.add(BusStop(
                        id = o.getLong("id"),
                        name = o.getString("name"),
                        lat = o.getDouble("lat"),
                        lon = o.getDouble("lon"),
                        routeIds = (0 until rIds.length()).map { rIds.getLong(it) },
                    ))
                }
                _stops.value = list
            }
            if (routesCacheFile.exists()) {
                val arr = org.json.JSONArray(routesCacheFile.readText())
                val list = ArrayList<RouteSummary>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(RouteSummary(
                        id = o.getLong("id"),
                        typeId = o.getLong("typeId"),
                        name = o.getString("name"),
                    ))
                }
                _routes.value = list
            }
        } catch (_: Exception) {}
    }

    private fun saveCachedBase(stops: List<BusStop>, routes: List<RouteSummary>) {
        try {
            val arr = org.json.JSONArray()
            for (s in stops) {
                arr.put(org.json.JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("lat", s.lat)
                    put("lon", s.lon)
                    put("routeIds", org.json.JSONArray(s.routeIds))
                })
            }
            stopsCacheFile.writeText(arr.toString())
        } catch (_: Exception) {}
        try {
            val arr = org.json.JSONArray()
            for (r in routes) {
                arr.put(org.json.JSONObject().apply {
                    put("id", r.id)
                    put("typeId", r.typeId)
                    put("name", r.name)
                })
            }
            routesCacheFile.writeText(arr.toString())
        } catch (_: Exception) {}
    }

    fun city(): City? = _city.value

    fun routeName(id: Long): String =
        _routes.value.find { it.id == id }?.name ?: "#$id"

    suspend fun liveBuses(routeIds: List<Long>): List<BusPos> {
        val cl = client ?: run {
            Log.w("OnayBus", "liveBuses: client is null")
            return emptyList()
        }
        Log.d("OnayBus", "liveBuses: fetching for routes $routeIds")
        val buses = runCatching { cl.listPositions(routeIds) }.getOrElse { e ->
            Log.e("OnayBus", "liveBuses: network error: ${e.message}", e)
            emptyList()
        }
        Log.d("OnayBus", "liveBuses: got ${buses.size} buses for routes $routeIds")
        return smoothBuses(buses)
    }

    private fun smoothBuses(buses: List<BusPos>): List<BusPos> {
        val now = System.currentTimeMillis()
        val result = ArrayList<BusPos>()
        for (b in buses) {
            speedStats.addPosition(b.deviceId, b.routeId, b.directionIndex, b.lat, b.lon)
            val prev = _lastPositions[b.deviceId]
            if (prev != null) {
                val actualDist = GeoCalc.distance(prev.first, prev.second, b.lat, b.lon)
                val predicted = speedStats.predictPosition(
                    b.deviceId, b.routeId, b.directionIndex,
                    15_000L
                )
                if (predicted != null) {
                    val predictedDist = GeoCalc.distance(predicted.first, predicted.second, b.lat, b.lon)
                    if (actualDist > 100 && predictedDist > actualDist * 2) {
                        speedStats.recordCorrection(b.deviceId, b.routeId, b.directionIndex, b.lat, b.lon)
                    }
                }
            }
            _lastPositions[b.deviceId] = b.lat to b.lon
            val elapsed = if (b.timestampMs > 0) now - b.timestampMs else 0L
            val predicted = if (elapsed in 1..15_000) {
                speedStats.predictPosition(b.deviceId, b.routeId, b.directionIndex, elapsed)
            } else null
            result.add(
                b.copy(
                    smoothLat = predicted?.first ?: b.lat,
                    smoothLon = predicted?.second ?: b.lon,
                )
            )
        }
        return result
    }

    suspend fun stopRouteIds(stopId: Long): List<Long> {
        val cl = client ?: return emptyList()
        return runCatching { cl.stopRouteIds(stopId) }.getOrElse { emptyList() }
    }

    suspend fun routeDetail(id: Long): RouteDetail? {
        routeCache[id]?.let { return it }
        val cl = client ?: return null
        val d = runCatching { cl.routeDetail(id) }.getOrNull()
        if (d != null) routeCache[id] = d
        return d
    }

    suspend fun stopArrivals(
        stop: BusStop,
        userLat: Double?,
        userLon: Double?,
    ): List<StopArrivalRow> {
        val cl = client ?: return emptyList()
        val routeIds = if (stop.routeIds.isNotEmpty()) stop.routeIds else stopRouteIds(stop.id)
        val buses = liveBuses(routeIds)
        val byRoute = buses.groupBy { it.routeId }

        var arrivals: List<Arrival>? = null
        runCatching { cl.arrivals(stop.id) }.onSuccess { arrivals = it }

        val rows = ArrayList<StopArrivalRow>()
        if (arrivals != null && arrivals.isNotEmpty()) {
            for (a in arrivals) {
                rows.add(
                    StopArrivalRow(
                        routeId = a.routeId,
                        routeName = routeName(a.routeId),
                        eta = etaText(a.etaMinutes),
                        etaMinutes = a.etaMinutes,
                        fromOnay = true,
                        distanceMeters = distanceToBus(userLat, userLon, byRoute[a.routeId] ?: emptyList()),
                    )
                )
            }
        } else {
            for (routeBuses in byRoute.values) {
                val b = routeBuses.first()
                val rd = routeDetail(b.routeId)
                val avgSpeed = speedStats.avgSpeedKmh(b.deviceId, b.routeId, b.directionIndex)
                val eta = rd?.let { estimateEtaSpeedAware(b, it, stop, avgSpeed) }
                    ?: rd?.let { estimateEta(b, it, stop) }
                rows.add(
                    StopArrivalRow(
                        routeId = b.routeId,
                        routeName = routeName(b.routeId),
                        eta = eta?.let { etaText(it) } ?: "—",
                        etaMinutes = eta,
                        fromOnay = false,
                        distanceMeters = distanceToBus(userLat, userLon, listOf(b)),
                    )
                )
            }
            for (rid in routeIds) {
                if (rows.none { it.routeId == rid }) {
                    rows.add(
                        StopArrivalRow(
                            routeId = rid,
                            routeName = routeName(rid),
                            eta = "—",
                            etaMinutes = null,
                            fromOnay = false,
                            distanceMeters = null,
                        )
                    )
                }
            }
        }
        rows.sortWith(compareBy({ it.etaMinutes ?: Int.MAX_VALUE }, { it.routeName }))
        return rows
    }

    private fun estimateEta(bus: BusPos, rd: RouteDetail, stop: BusStop): Int? {
        var best: Int? = null
        for (d in rd.directions) {
            if (d.line.isEmpty()) continue
            val e = GeoCalc.etaMinutes(bus.lat, bus.lon, d.line, stop.lat, stop.lon)
            if (e != null && (best == null || e < best)) best = e
        }
        return best
    }

    private fun estimateEtaSpeedAware(bus: BusPos, rd: RouteDetail, stop: BusStop, avgSpeedKmh: Double): Int? {
        var best: Int? = null
        for (d in rd.directions) {
            if (d.line.isEmpty()) continue
            val e = GeoCalc.etaMinutesSpeedAware(bus.smoothLat, bus.smoothLon, d.line, stop.lat, stop.lon, avgSpeedKmh)
            if (e != null && (best == null || e < best)) best = e
        }
        return best
    }

    private fun distanceToBus(uLat: Double?, uLon: Double?, buses: List<BusPos>): Int? {
        if (uLat == null || uLon == null) return null
        return buses.minOfOrNull { GeoCalc.distance(uLat, uLon, it.smoothLat, it.smoothLon).toInt() }
    }

    private fun etaText(min: Int): String = when {
        min <= 1 -> "1 мин"
        else -> "$min мин"
    }

    fun saveSpeedStats() {
        _speedStats?.save()
    }
}
