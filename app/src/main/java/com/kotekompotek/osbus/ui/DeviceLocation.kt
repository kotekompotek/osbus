package com.kotekompotek.osbus.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class LocationData(
    val lat: Double,
    val lon: Double,
    val accuracy: Float,
)

class DeviceLocation(context: Context) {

    private val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val _loc = MutableStateFlow<LocationData?>(null)
    val loc: StateFlow<LocationData?> get() = _loc

    private val listener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            _loc.value = LocationData(l.latitude, l.longitude, l.accuracy)
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    fun startIfPermitted() {
        synchronized(this) {
            if (!hasPermission || running) return
            running = true
            val minTime = 3000L
            val minDist = 5f
            for (p in arrayOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                try {
                    lm.requestLocationUpdates(p, minTime, minDist, listener)
                    lm.getLastKnownLocation(p)?.let { l ->
                        if (_loc.value == null) _loc.value = LocationData(l.latitude, l.longitude, l.accuracy)
                    }
                } catch (_: Exception) {}
            }
        }
    }

    fun stop() {
        if (running) {
            running = false
            lm.removeUpdates(listener)
        }
    }

    fun forceSingleFix() {
        synchronized(this) {
            if (!hasPermission) return
            val oneShot = object : LocationListener {
                override fun onLocationChanged(l: Location) {
                    _loc.value = LocationData(l.latitude, l.longitude, l.accuracy)
                }
                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }
            for (p in arrayOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                try {
                    if (lm.isProviderEnabled(p)) {
                        lm.requestSingleUpdate(p, oneShot, Looper.getMainLooper())
                    }
                } catch (_: Exception) {}
            }
        }
    }

    @Volatile private var running = false

    companion object {
        @JvmStatic
        var hasPermission: Boolean = false
        @JvmStatic
        fun checkPermission(context: Context): Boolean {
            hasPermission =
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED
            return hasPermission
        }
    }
}
