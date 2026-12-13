package com.kotekompotek.osbus.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

/**
 * Client for the independent public Oskemenbus web API.
 * No ONAY account or transport token is required.
 */
class OskemenClient(private val city: City) {
    companion object {
        private const val BASE_URL = "https://oskemenbus.kz/api/"
        private const val CITY_BOX =
            "\"Point1\":{\"Latitude\":50.15,\"Longitude\":82.2}," +
                "\"Point2\":{\"Latitude\":49.75,\"Longitude\":83.0}"
    }

    suspend fun listStops(): List<BusStop> = withContext(Dispatchers.IO) {
        ndjson(post("GetStops", "{" + CITY_BOX + "}")).mapNotNull { wrapper ->
            val o = wrapper.optJSONObject("result") ?: return@mapNotNull null
            val p = o.optJSONObject("Point") ?: return@mapNotNull null
            val id = o.optString("StopId").toLongOrNull() ?: return@mapNotNull null
            BusStop(
                id = id,
                name = o.optString("StopName", "Остановка"),
                lat = p.optDouble("Latitude", 0.0),
                lon = p.optDouble("Longitude", 0.0),
                routeIds = emptyList(),
            )
        }.filter { it.lat != 0.0 && it.lon != 0.0 }
    }

    suspend fun listRoutes(): List<RouteSummary> = withContext(Dispatchers.IO) {
        ndjson(post("GetRectangleRoutes", "{" + CITY_BOX + "}")).mapNotNull { wrapper ->
            val o = wrapper.optJSONObject("result") ?: return@mapNotNull null
            val id = o.optString("RouteId").toLongOrNull() ?: return@mapNotNull null
            RouteSummary(
                id = id,
                typeId = mapTransportType(o.optInt("Type", 0)),
                name = o.optString("Number", id.toString()),
            )
        }.distinctBy { it.id }
    }

    suspend fun listPositions(routeIds: List<Long>): List<BusPos> = withContext(Dispatchers.IO) {
        val wanted = routeIds.toSet()
        val now = System.currentTimeMillis()
        ndjson(post("GetRectangleVehicles", "{" + CITY_BOX + "}")).mapNotNull { wrapper ->
            val o = wrapper.optJSONObject("result") ?: return@mapNotNull null
            val p = o.optJSONObject("Point") ?: return@mapNotNull null
            val routeId = o.optString("RouteId").toLongOrNull() ?: return@mapNotNull null
            if (wanted.isNotEmpty() && routeId !in wanted) return@mapNotNull null
            val deviceId = o.optString("VehicleId").toLongOrNull() ?: return@mapNotNull null
            BusPos(
                deviceId = deviceId,
                routeId = routeId,
                directionIndex = 0,
                lat = p.optDouble("Latitude", 0.0),
                lon = p.optDouble("Longitude", 0.0),
                bearing = o.optDouble("Bearing", 0.0),
                timestampMs = now,
            )
        }.filter { it.lat != 0.0 && it.lon != 0.0 }
    }

    suspend fun stopRouteIds(stopId: Long): List<Long> = withContext(Dispatchers.IO) {
        val body = "{\"StopId\":\"$stopId\",\"Types\":null}"
        ndjson(post("GetStopRouts", body)).mapNotNull { wrapper ->
            wrapper.optJSONObject("result")?.optString("RouteId")?.toLongOrNull()
        }.distinct()
    }

    suspend fun routeDetail(id: Long): RouteDetail? = withContext(Dispatchers.IO) {
        val body = "{\"RouteId\":\"$id\"}"
        val track = runCatching { JSONObject(post("GetRouteTrack", body)) }.getOrNull() ?: return@withContext null
        val routeStops = runCatching { JSONObject(post("GetRouteStops", body)) }.getOrNull()
        val routeObj = routeStops?.optJSONObject("Route")
        val name = routeObj?.optString("Number")?.takeIf { it.isNotBlank() } ?: id.toString()
        val typeId = mapTransportType(routeObj?.optInt("Type", 0) ?: 0)

        val directions = ArrayList<RouteDirection>()
        addDirection(track, routeStops, "A", 0, directions)
        addDirection(track, routeStops, "B", 1, directions)
        if (directions.isEmpty()) return@withContext null
        RouteDetail(id = id, name = name, typeId = typeId, directions = directions)
    }

    suspend fun arrivals(stopId: Long): List<Arrival> = withContext(Dispatchers.IO) {
        val body = "{\"StopId\":\"$stopId\",\"Types\":null}"
        ndjson(post("GetScoreboard", body)).mapNotNull { wrapper ->
            val o = wrapper.optJSONObject("result") ?: return@mapNotNull null
            val routeId = o.optString("RouteId").toLongOrNull() ?: return@mapNotNull null
            val minutes = firstInt(o.optJSONArray("InfoM"))
                ?: firstInt(o.optJSONArray("Info"))?.let { (it / 60.0).roundToInt() }
                ?: return@mapNotNull null
            if (minutes < 0) return@mapNotNull null
            Arrival(routeId = routeId, etaMinutes = minutes, timestampEpochSec = null, fromOnay = true)
        }
    }

    private fun addDirection(
        track: JSONObject,
        routeStops: JSONObject?,
        suffix: String,
        index: Int,
        out: ArrayList<RouteDirection>,
    ) {
        val arr = track.optJSONArray("Points" + suffix) ?: return
        val line = ArrayList<Pair<Double, Double>>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val p = item.optJSONObject("Point") ?: continue
            val lat = p.optDouble("Latitude", 0.0)
            val lon = p.optDouble("Longitude", 0.0)
            if (lat != 0.0 && lon != 0.0) line.add(lat to lon)
        }
        if (line.size < 2) return

        val stopObjects = ArrayList<JSONObject>()
        val stopsArr = routeStops?.optJSONArray("Stops" + suffix)
        if (stopsArr != null) {
            for (i in 0 until stopsArr.length()) stopsArr.optJSONObject(i)?.let(stopObjects::add)
        }
        val stopIds = stopObjects.mapNotNull { it.optString("StopId").toLongOrNull() }
        val stopOffsets = stopObjects.map { stopObj ->
            val p = stopObj.optJSONObject("Point")
            if (p == null) 0.0 else offsetAlongLine(line, p.optDouble("Latitude", 0.0), p.optDouble("Longitude", 0.0))
        }
        out.add(RouteDirection(
            index = index,
            line = line,
            distanceMeters = lineDistance(line),
            stopIds = stopIds,
            stopOffsets = stopOffsets,
        ))
    }

    private fun lineDistance(line: List<Pair<Double, Double>>): Double {
        var total = 0.0
        for (i in 1 until line.size) {
            total += GeoCalc.distance(line[i - 1].first, line[i - 1].second, line[i].first, line[i].second)
        }
        return total
    }

    private fun offsetAlongLine(line: List<Pair<Double, Double>>, lat: Double, lon: Double): Double {
        var bestIndex = 0
        var bestDistance = Double.MAX_VALUE
        for (i in line.indices) {
            val d = GeoCalc.distance(lat, lon, line[i].first, line[i].second)
            if (d < bestDistance) {
                bestDistance = d
                bestIndex = i
            }
        }
        return lineDistance(line.take(bestIndex + 1))
    }

    private fun firstInt(arr: JSONArray?): Int? {
        if (arr == null || arr.length() == 0) return null
        return arr.optInt(0)
    }

    private fun mapTransportType(oskemenType: Int): Long = when (oskemenType) {
        0 -> 1L // bus
        1 -> 2L // trolleybus, if present
        2 -> 3L // tram
        3 -> 4L // minibus
        else -> 1L
    }

    private fun ndjson(text: String): List<JSONObject> {
        val result = ArrayList<JSONObject>()
        for (line in text.split('\n')) {
            val trimmed = line.trim()
            if (trimmed.isNotEmpty()) {
                runCatching { JSONObject(trimmed) }.onSuccess(result::add)
            }
        }
        return result
    }

    private fun post(method: String, body: String): String {
        val conn = (URL(BASE_URL + method).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("User-Agent", "OSBus/1.0")
            setRequestProperty("Origin", "https://oskemenbus.kz")
            setRequestProperty("Referer", "https://oskemenbus.kz/")
        }
        val bytes = body.toByteArray(Charsets.UTF_8)
        conn.setFixedLengthStreamingMode(bytes.size)
        conn.outputStream.use { it.write(bytes) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val response = readAll(stream).toString(Charsets.UTF_8)
        conn.disconnect()
        if (code !in 200..299) throw java.io.IOException("Oskemenbus HTTP $code")
        return response
    }

    private fun readAll(input: InputStream?): ByteArray {
        if (input == null) return ByteArray(0)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        input.close()
        return out.toByteArray()
    }
}
