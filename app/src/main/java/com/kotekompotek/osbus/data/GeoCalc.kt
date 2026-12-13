package com.kotekompotek.osbus.data

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object GeoCalc {

    const val EARTH_R = 6371000.0

    fun radians(d: Double) = d * Math.PI / 180.0

    fun distance(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val dLat = radians(bLat - aLat)
        val dLon = radians(bLon - aLon)
        val s = sin(dLat / 2) * sin(dLat / 2) +
                cos(radians(aLat)) * cos(radians(bLat)) *
                sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_R * asin(sqrt(s))
    }

    data class Proj(val alongMeters: Double, val nearestLat: Double, val nearestLon: Double)

    fun project(pLat: Double, pLon: Double, line: List<Pair<Double, Double>>): Proj? {
        if (line.isEmpty()) return null
        if (line.size == 1) {
            return Proj(0.0, line[0].first, line[0].second)
        }
        var bestAlong = 0.0
        var bestDist = Double.MAX_VALUE
        var bestLat = line[0].first
        var bestLon = line[0].second
        var cum = 0.0
        for (i in 0 until line.size - 1) {
            val (aLat, aLon) = line[i]
            val (bLat, bLon) = line[i + 1]
            val segLen = distance(aLat, aLon, bLat, bLon)
            val t = projectOnSegment(pLat, pLon, aLat, aLon, bLat, bLon, segLen)
            val projLat = aLat + t * (bLat - aLat)
            val projLon = aLon + t * (bLon - aLon)
            val d = distance(pLat, pLon, projLat, projLon)
            if (d < bestDist) {
                bestDist = d
                bestAlong = cum + t * segLen
                bestLat = projLat
                bestLon = projLon
            }
            cum += segLen
        }
        return Proj(bestAlong, bestLat, bestLon)
    }

    private fun projectOnSegment(
        pLat: Double, pLon: Double,
        aLat: Double, aLon: Double,
        bLat: Double, bLon: Double,
        segLen: Double,
    ): Double {
        if (segLen <= 0) return 0.0
        val dx = bLat - aLat
        val dy = bLon - aLon
        val ux = dx / segLen
        val uy = dy / segLen
        val t = (pLat - aLat) * ux + (pLon - aLon) * uy
        return t.coerceIn(0.0, 1.0)
    }

    fun etaMinutes(
        busLat: Double, busLon: Double,
        line: List<Pair<Double, Double>>,
        stopLat: Double, stopLon: Double,
        avgSpeedKmh: Double = 30.0,
    ): Int? {
        val pb = project(busLat, busLon, line) ?: return null
        val ps = project(stopLat, stopLon, line) ?: return null
        val remain = ps.alongMeters - pb.alongMeters
        if (remain <= 0) return null
        val speed = avgSpeedKmh * 1000 / 3600.0
        if (speed <= 0) return null
        return kotlin.math.max(0.5, (remain / speed / 60.0)).toInt().coerceAtLeast(1)
    }

    fun etaMinutesSpeedAware(
        busLat: Double, busLon: Double,
        line: List<Pair<Double, Double>>,
        stopLat: Double, stopLon: Double,
        avgSpeedKmh: Double,
    ): Int? {
        val pb = project(busLat, busLon, line) ?: return null
        val ps = project(stopLat, stopLon, line) ?: return null
        val remain = ps.alongMeters - pb.alongMeters
        if (remain <= 0) return null
        val speed = avgSpeedKmh * 1000 / 3600.0
        if (speed <= 0) return null
        return kotlin.math.max(0.5, (remain / speed / 60.0)).toInt().coerceAtLeast(1)
    }

    fun expectedPosition(
        lat: Double, lon: Double,
        bearingDeg: Double,
        distanceM: Double,
    ): Pair<Double, Double> {
        val bearingRad = Math.toRadians(bearingDeg)
        val dLat = distanceM * cos(bearingRad) / EARTH_R
        val dLon = distanceM * sin(bearingRad) / (EARTH_R * cos(Math.toRadians(lat)))
        return Pair(lat + Math.toDegrees(dLat), lon + Math.toDegrees(dLon))
    }

    fun bearing(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val dLon = radians(bLon - aLon)
        val lat1 = radians(aLat)
        val lat2 = radians(bLat)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return Math.toDegrees(atan2(y, x)).let { if (it < 0) it + 360 else it }
    }
}
