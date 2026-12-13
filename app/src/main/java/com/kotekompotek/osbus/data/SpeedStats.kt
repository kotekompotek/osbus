package com.kotekompotek.osbus.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.LinkedList

class BusSpeedStats(context: Context) {

    private data class SpeedSample(
        val timestampMs: Long,
        val lat: Double,
        val lon: Double,
    )

    private data class BusKey(
        val deviceId: Long,
        val routeId: Long,
        val directionIndex: Int,
    )

    private data class EtaCorrection(
        val predictedMinutes: Int,
        val actualMinutes: Double,
        val timestampMs: Long,
    )

    private val maxSamples = 20
    private val maxAgeMs = 60 * 60 * 1000L
    private val history = HashMap<BusKey, LinkedList<SpeedSample>>()
    private val etaCorrections = HashMap<Long, LinkedList<EtaCorrection>>()
    private val file = File(context.filesDir, "bus_speed_stats.json")
    private val etaFile = File(context.filesDir, "bus_eta_corrections.json")
    private var speedMultiplier = 1.0

    init {
        load()
        loadEta()
        computeMultiplier()
    }

    private fun keyFor(deviceId: Long, routeId: Long, directionIndex: Int) =
        BusKey(deviceId, routeId, directionIndex)

    fun addPosition(deviceId: Long, routeId: Long, directionIndex: Int, lat: Double, lon: Double) {
        val key = keyFor(deviceId, routeId, directionIndex)
        val list = history.getOrPut(key) { LinkedList() }
        list.add(SpeedSample(System.currentTimeMillis(), lat, lon))
        while (list.size > maxSamples) list.removeFirst()
        trimOld(key)
    }

    fun recordEtaCorrection(routeId: Long, predictedMinutes: Int, actualMinutes: Double) {
        val list = etaCorrections.getOrPut(routeId) { LinkedList() }
        list.add(EtaCorrection(predictedMinutes, actualMinutes, System.currentTimeMillis()))
        while (list.size > 30) list.removeFirst()
        computeMultiplier()
    }

    private fun computeMultiplier() {
        var totalPred = 0.0
        var totalActual = 0.0
        for (list in etaCorrections.values) {
            for (c in list) {
                if (c.predictedMinutes > 0) {
                    totalPred += c.predictedMinutes
                    totalActual += c.actualMinutes
                }
            }
        }
        speedMultiplier = if (totalPred > 0) (totalActual / totalPred).coerceIn(0.5, 2.0) else 1.0
    }

    fun predictPosition(
        deviceId: Long, routeId: Long, directionIndex: Int,
        elapsedMs: Long,
    ): Pair<Double, Double>? {
        val key = keyFor(deviceId, routeId, directionIndex)
        val list = history[key]
        val avgSpeed = (if (list != null) avgSpeedMps(list) else null) ?: globalAvgSpeedMps() ?: return null
        val last = list?.last ?: return null
        val bearingRad = if (list.size >= 2) {
            val prev = list[list.size - 2]
            val dLon = Math.toRadians(last.lon - prev.lon)
            val lat1 = Math.toRadians(prev.lat)
            val lat2 = Math.toRadians(last.lat)
            kotlin.math.atan2(dLon * kotlin.math.cos(lat1), lat2 - lat1)
        } else 0.0
        val adjustedElapsed = (elapsedMs * speedMultiplier).toLong()
        val distM = avgSpeed * (adjustedElapsed / 1000.0)
        val dLat = distM * kotlin.math.cos(bearingRad) / GeoCalc.EARTH_R
        val dLon = distM * kotlin.math.sin(bearingRad) / (GeoCalc.EARTH_R * kotlin.math.cos(Math.toRadians(last.lat)))
        return Pair(last.lat + Math.toDegrees(dLat), last.lon + Math.toDegrees(dLon))
    }

    fun recordCorrection(
        deviceId: Long, routeId: Long, directionIndex: Int,
        actualLat: Double, actualLon: Double,
    ) {
        addPosition(deviceId, routeId, directionIndex, actualLat, actualLon)
    }

    fun avgSpeedKmh(deviceId: Long, routeId: Long, directionIndex: Int): Double {
        val key = keyFor(deviceId, routeId, directionIndex)
        val list = history[key] ?: return 25.0
        val mps = avgSpeedMps(list) ?: return 25.0
        return mps * 3.6
    }

    private fun avgSpeedMps(list: LinkedList<SpeedSample>?): Double? {
        if (list == null || list.size < 2) return null
        var totalDist = 0.0
        var totalTime = 0.0
        for (i in 1 until list.size) {
            val a = list[i - 1]
            val b = list[i]
            totalDist += GeoCalc.distance(a.lat, a.lon, b.lat, b.lon)
            totalTime += (b.timestampMs - a.timestampMs) / 1000.0
        }
        if (totalTime <= 0) return null
        return totalDist / totalTime
    }

    private fun globalAvgSpeedMps(): Double? {
        var totalDist = 0.0
        var totalTime = 0.0
        for (list in history.values) {
            for (i in 1 until list.size) {
                val a = list[i - 1]
                val b = list[i]
                totalDist += GeoCalc.distance(a.lat, a.lon, b.lat, b.lon)
                totalTime += (b.timestampMs - a.timestampMs) / 1000.0
            }
        }
        if (totalTime <= 0) return null
        return (totalDist / totalTime).coerceIn(1.0, 40.0)
    }

    private fun trimOld(key: BusKey) {
        val list = history[key] ?: return
        val cutoff = System.currentTimeMillis() - maxAgeMs
        while (list.isNotEmpty() && list.first.timestampMs < cutoff) list.removeFirst()
    }

    fun fileSizeBytes(): Long = if (file.exists()) file.length() else 0L
    fun etaFileSizeBytes(): Long = if (etaFile.exists()) etaFile.length() else 0L

    fun clearAll() {
        history.clear()
        etaCorrections.clear()
        speedMultiplier = 1.0
        file.delete()
        etaFile.delete()
    }

    fun clearEtaCorrections() {
        etaCorrections.clear()
        speedMultiplier = 1.0
        etaFile.delete()
    }

    fun save() {
        try {
            val obj = JSONObject()
            for ((key, list) in history) {
                if (list.isEmpty()) continue
                val arr = JSONArray()
                for (s in list) {
                    arr.put(JSONObject().apply {
                        put("t", s.timestampMs)
                        put("lat", s.lat)
                        put("lon", s.lon)
                    })
                }
                obj.put("${key.deviceId}_${key.routeId}_${key.directionIndex}", arr)
            }
            file.writeText(obj.toString())
        } catch (_: Exception) {}
        try {
            val obj = JSONObject()
            for ((routeId, list) in etaCorrections) {
                if (list.isEmpty()) continue
                val arr = JSONArray()
                for (c in list) {
                    arr.put(JSONObject().apply {
                        put("pred", c.predictedMinutes)
                        put("actual", c.actualMinutes)
                        put("t", c.timestampMs)
                    })
                }
                obj.put(routeId.toString(), arr)
            }
            etaFile.writeText(obj.toString())
        } catch (_: Exception) {}
    }

    private fun load() {
        try {
            if (!file.exists()) return
            val obj = JSONObject(file.readText())
            for (keyStr in obj.keys()) {
                val parts = keyStr.split("_")
                if (parts.size != 3) continue
                val key = BusKey(parts[0].toLong(), parts[1].toLong(), parts[2].toInt())
                val arr = obj.getJSONArray(keyStr)
                val list = LinkedList<SpeedSample>()
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    list.add(SpeedSample(item.getLong("t"), item.getDouble("lat"), item.getDouble("lon")))
                }
                history[key] = list
            }
        } catch (_: Exception) {}
    }

    private fun loadEta() {
        try {
            if (!etaFile.exists()) return
            val obj = JSONObject(etaFile.readText())
            for (keyStr in obj.keys()) {
                val routeId = keyStr.toLongOrNull() ?: continue
                val arr = obj.getJSONArray(keyStr)
                val list = LinkedList<EtaCorrection>()
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    list.add(EtaCorrection(item.getInt("pred"), item.getDouble("actual"), item.getLong("t")))
                }
                etaCorrections[routeId] = list
            }
        } catch (_: Exception) {}
    }
}
