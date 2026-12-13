package com.kotekompotek.osbus.ui

import android.app.Application
import android.content.pm.PackageInstaller
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.kotekompotek.osbus.data.BusPos
import com.kotekompotek.osbus.data.BusStop
import com.kotekompotek.osbus.data.City
import com.kotekompotek.osbus.data.OnayRepository
import com.kotekompotek.osbus.data.RouteDetail
import com.kotekompotek.osbus.data.RouteSummary
import com.kotekompotek.osbus.data.SettingsStore
import com.kotekompotek.osbus.data.StopArrivalRow
import com.kotekompotek.osbus.data.ThemeMode
import com.kotekompotek.osbus.data.TrackedRouteList
import com.kotekompotek.osbus.data.UpdateInfo
import com.kotekompotek.osbus.data.UpdateInstallEvents
import com.kotekompotek.osbus.data.UpdateManager
import com.kotekompotek.osbus.data.detectCity
import java.io.File

import android.util.Log
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.content.Context
import android.content.Intent
import android.net.Uri

data class Focus(
    val lat: Double,
    val lon: Double,
    val uid: Long,
    val accuracyMeters: Float = 0f,
    val isLocationFocus: Boolean = false,
)

enum class FollowMode { NONE, FOLLOW, COMPASS }

data class UiState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val city: City? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val stops: List<BusStop> = emptyList(),
    val routes: List<RouteSummary> = emptyList(),
    val selectedStop: BusStop? = null,
    val stopRows: List<StopArrivalRow> = emptyList(),
    val stopLoading: Boolean = false,
    val selectedRoute: RouteDetail? = null,
    val routeLoading: Boolean = false,
    val mapBuses: List<BusPos> = emptyList(),
    val myLocation: LocationData? = null,
    val myAccuracy: Float = 50f,
    val focus: Focus? = null,
    val showSettings: Boolean = false,
    val searchQuery: String = "",
    val autoDetectedCity: Boolean = false,
    val detectedCityId: Int? = null,
    val routeSheetExpanded: Boolean = true,
    val gpsCityName: String? = null,
    val trackedRouteIds: Set<Long> = emptySet(),
    val savedLists: List<TrackedRouteList> = emptyList(),
    val searchHistory: List<Long> = emptyList(),
    val showTrackingPanel: Boolean = false,
    val trackingSearchQuery: String = "",
    val followMode: FollowMode = FollowMode.NONE,
    val waitingForLocation: Boolean = false,
    val stopMarkerSize: Float = 1.0f,
    val busMarkerSize: Float = 1.0f,
    val compassHeading: Float = 0f,
    val stopSheetExpanded: Boolean = true,
    val mapCacheSize: Long = 0L,
    val statsCacheSize: Long = 0L,
    val updateInfo: UpdateInfo? = null,
    val updateChecking: Boolean = false,
    val updateDownloading: Boolean = false,
    val updateProgress: Int = 0,
    val updateNeedsPermission: Boolean = false,
    val updateReadyToInstall: Boolean = false,
    val updateDismissed: Boolean = false,
    val updateError: String? = null,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {

    val settings = SettingsStore(app)
    val repository = OnayRepository(settings, app)
    val location = DeviceLocation(app)
    private val updateManager = UpdateManager(app)

    private val _ui = MutableStateFlow(UiState())
    val ui = _ui

    private var baseLoaded = false
    private var cityAutoDetected = false
    private var manualCityOverride = false
    @Volatile private var waitingForLocation = false
    private var sensorManager: SensorManager? = null
    private var orientationListener: SensorEventListener? = null
    private val smoothedHeading = floatArrayOf(0f)
    private var headingSampleCount = 0
    private var refreshJob: Job? = null
    private var pendingUpdateApk: File? = null
    private var installFallbackTried = false

    init {
        viewModelScope.launch {
            combine(settings.cityId, settings.token) { c, t -> c to t }.collect { (c, t) ->
                val changed = repository.setBackend(c, t)
                _ui.update { it.copy(city = repository.city()) }
                if (changed) {
                    baseLoaded = false
                    refreshAll()
                }
            }
        }
        viewModelScope.launch {
            settings.themeMode.collect { m ->
                _ui.update { it.copy(themeMode = m) }
            }
        }
        viewModelScope.launch {
            combine(repository.loading, repository.lastError) { l, e -> l to e }.collect { (l, e) ->
                _ui.update { it.copy(loading = l, error = e) }
            }
        }
        viewModelScope.launch {
            combine(repository.stops, repository.routes) { s, r -> s to r }.collect { (s, r) ->
                _ui.update { it.copy(stops = s, routes = r) }
            }
        }
        viewModelScope.launch {
            combine(settings.savedLists, settings.stopMarkerSize, settings.busMarkerSize) { lists, sSize, bSize ->
                Triple(lists, sSize, bSize)
            }.collect { (lists, sSize, bSize) ->
                _ui.update { it.copy(savedLists = lists, stopMarkerSize = sSize, busMarkerSize = bSize) }
            }
        }
        viewModelScope.launch {
            settings.searchHistory.collect { h ->
                _ui.update { it.copy(searchHistory = h) }
            }
        }
        viewModelScope.launch {
            location.loc.collect { ld ->
                _ui.update { it.copy(myLocation = ld, myAccuracy = ld?.accuracy ?: 50f) }
                if (ld != null && waitingForLocation) {
                    waitingForLocation = false
                    if (_ui.value.followMode == FollowMode.FOLLOW) {
                        _ui.update { it.copy(
                            waitingForLocation = false,
                            focus = Focus(ld.lat, ld.lon, System.nanoTime(), ld.accuracy, true),
                        ) }
                    } else {
                        _ui.update { it.copy(waitingForLocation = false) }
                    }
                }
                if (ld != null && !cityAutoDetected) {
                    val detected = detectCity(ld.lat, ld.lon)
                    if (detected != null) {
                        cityAutoDetected = true
                        _ui.update {
                            it.copy(
                                autoDetectedCity = true,
                                detectedCityId = detected.id,
                                gpsCityName = detected.name,
                            )
                        }
                        settings.setCity(detected.id)
                    }
                }
            }
        }
        viewModelScope.launch {
            while (true) {
                delay(8_000)
                refreshSelection()
                refreshTrackedBuses()
                refreshCacheSizes()
                repository.saveSpeedStats()
            }
        }
        viewModelScope.launch {
            UpdateInstallEvents.results.collect { result ->
                when (result.status) {
                    PackageInstaller.STATUS_SUCCESS,
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> Unit
                    else -> {
                        val apk = pendingUpdateApk
                        val canRetryWithUserAction = apk != null &&
                            !installFallbackTried &&
                            result.status == PackageInstaller.STATUS_FAILURE_ABORTED &&
                            result.message?.contains("Permission denied", ignoreCase = true) == true
                        if (canRetryWithUserAction) {
                            installFallbackTried = true
                            _ui.update {
                                it.copy(
                                    updateDownloading = false,
                                    updateReadyToInstall = true,
                                    updateError = "Прошивка не разрешила скрытую установку. Открываю системное подтверждение…",
                                )
                            }
                            runCatching { updateManager.installDownloaded(apk, requireUserAction = true) }
                                .onFailure { e ->
                                    _ui.update {
                                        it.copy(updateError = "Не удалось открыть установку: ${e.message}")
                                    }
                                }
                        } else {
                            _ui.update {
                                it.copy(
                                    updateDownloading = false,
                                    updateReadyToInstall = pendingUpdateApk != null,
                                    updateError = "Не удалось установить обновление: ${installErrorText(result.status, result.message)}",
                                )
                            }
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            delay(5_000)
            checkForUpdates(manual = false)
        }
        refreshCacheSizes()
    }

    private fun refreshAll() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            repository.loadBase()
            baseLoaded = true
            refreshSelection()
        }
    }

    private suspend fun refreshSelection() {
        val s = _ui.value
        if (s.selectedStop != null) {
            loadStop(s.selectedStop)
        } else if (s.selectedRoute != null) {
            loadRouteBuses(s.selectedRoute.id)
        }
    }

    private suspend fun refreshTrackedBuses() {
        val ids = _ui.value.trackedRouteIds.toList()
        if (ids.isEmpty()) {
            val s = _ui.value
            if (s.selectedRoute == null && s.selectedStop == null) {
                _ui.update { it.copy(mapBuses = emptyList()) }
            } else if (s.selectedRoute != null) {
                loadRouteBuses(s.selectedRoute.id)
            }
            return
        }
        val trackedBuses = repository.liveBuses(ids)
        val s = _ui.value
        if (s.selectedRoute != null) {
            val routeBuses = repository.liveBuses(listOf(s.selectedRoute.id))
            _ui.update { it.copy(mapBuses = trackedBuses + routeBuses) }
        } else {
            _ui.update { it.copy(mapBuses = trackedBuses) }
        }
    }

    fun locationPermissionGranted() {
        location.startIfPermitted()
    }

    fun retry() {
        baseLoaded = false
        refreshAll()
    }

    fun refreshNow() {
        val s = _ui.value
        if (s.selectedRoute != null || s.selectedStop != null) {
            viewModelScope.launch { refreshSelection() }
        } else if (s.trackedRouteIds.isNotEmpty()) {
            viewModelScope.launch { refreshTrackedBuses() }
        }
    }

    fun setTheme(mode: ThemeMode) {
        _ui.update { it.copy(themeMode = mode) }
        viewModelScope.launch { settings.setTheme(mode) }
    }

    fun setCity(id: Int) {
        manualCityOverride = true
        viewModelScope.launch { settings.setCity(id) }
    }

    fun setStopMarkerSize(size: Float) {
        _ui.update { it.copy(stopMarkerSize = size) }
        viewModelScope.launch { settings.setStopMarkerSize(size) }
    }

    fun setBusMarkerSize(size: Float) {
        _ui.update { it.copy(busMarkerSize = size) }
        viewModelScope.launch { settings.setBusMarkerSize(size) }
    }

    fun setToken(t: String) {
        viewModelScope.launch { settings.setToken(t) }
    }

    private fun installErrorText(status: Int, systemMessage: String?): String =
        when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> "установка отменена"
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android заблокировал установку"
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "конфликт с уже установленным пакетом"
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "эта версия несовместима с устройством"
            PackageInstaller.STATUS_FAILURE_INVALID -> "скачанный APK повреждён"
            PackageInstaller.STATUS_FAILURE_STORAGE -> "недостаточно свободной памяти"
            else -> systemMessage ?: "код ошибки $status"
        }

    fun checkForUpdates(manual: Boolean = true) {
        if (_ui.value.updateChecking || _ui.value.updateDownloading) return
        viewModelScope.launch {
            _ui.update { it.copy(updateChecking = true, updateError = null) }
            val result = runCatching { updateManager.check() }
            result.onSuccess { info ->
                Log.d("OSBusUpdate", "check manual=$manual result=${info?.versionName}/${info?.versionCode}")
                _ui.update {
                    it.copy(
                        updateChecking = false,
                        updateInfo = info,
                        updateDismissed = false,
                        updateError = if (manual && info == null) "Обновлений нет" else null,
                    )
                }
            }.onFailure { e ->
                Log.e("OSBusUpdate", "check failed manual=$manual", e)
                _ui.update {
                    it.copy(
                        updateChecking = false,
                        updateError = if (manual) "Не удалось проверить обновления: ${e.message}" else null,
                    )
                }
            }
        }
    }

    fun downloadUpdate() {
        val info = _ui.value.updateInfo ?: return
        if (_ui.value.updateDownloading) return
        viewModelScope.launch {
            _ui.update {
                it.copy(
                    updateDownloading = true,
                    updateProgress = 0,
                    updateNeedsPermission = false,
                    updateReadyToInstall = false,
                    updateError = null,
                )
            }
            try {
                val apk = updateManager.cachedDownload(info) ?: updateManager.download(info) { percent, _, _ ->
                    _ui.update { state -> state.copy(updateProgress = percent) }
                }
                pendingUpdateApk = apk
                installFallbackTried = false
                val canInstall = updateManager.canInstall()
                _ui.update {
                    it.copy(
                        updateDownloading = false,
                        updateProgress = 100,
                        updateNeedsPermission = !canInstall,
                        updateReadyToInstall = true,
                    )
                }
                if (canInstall) {
                    updateManager.installDownloaded(apk)
                }
            } catch (e: Exception) {
                pendingUpdateApk = null
                installFallbackTried = false
                _ui.update {
                    it.copy(
                        updateDownloading = false,
                        updateNeedsPermission = false,
                        updateReadyToInstall = false,
                        updateError = "Ошибка обновления: ${e.message}",
                    )
                }
            }
        }
    }

    fun installDownloadedUpdate() {
        val apk = pendingUpdateApk ?: return
        if (updateManager.canInstall()) {
            _ui.update { it.copy(updateNeedsPermission = false) }
            updateManager.installDownloaded(apk)
        } else {
            openUpdatePermissionSettings()
        }
    }

    fun openUpdatePermissionSettings() {
        _ui.update { it.copy(updateNeedsPermission = true) }
        updateManager.openInstallPermissionSettings()
    }

    fun onHostResumed() {
        val apk = pendingUpdateApk ?: return
        if (_ui.value.updateNeedsPermission && updateManager.canInstall()) {
            _ui.update { it.copy(updateNeedsPermission = false) }
            updateManager.installDownloaded(apk)
        }
    }

    fun openExternalUrl(url: String) {
        if (!url.startsWith("https://")) return
        getApplication<Application>().startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun dismissUpdate() {
        _ui.update { it.copy(updateDismissed = true, updateError = null) }
    }

    fun openSettings() {
        _ui.update { it.copy(showSettings = true) }
    }

    fun closeSettings() {
        _ui.update { it.copy(showSettings = false) }
    }

    fun setQuery(q: String) {
        _ui.update { it.copy(searchQuery = q) }
    }

    fun selectStop(stop: BusStop) {
        _ui.update {
            it.copy(
                focus = Focus(stop.lat, stop.lon, System.nanoTime()),
                selectedStop = stop,
                selectedRoute = null,
                stopRows = emptyList(),
                stopLoading = true,
                mapBuses = emptyList(),
                searchQuery = "",
                routeSheetExpanded = true,
            )
        }
        viewModelScope.launch { loadStop(stop) }
    }

    private suspend fun loadStop(stop: BusStop) {
        _ui.update { it.copy(stopLoading = true) }
        val u = _ui.value.myLocation
        val routeIds = if (stop.routeIds.isNotEmpty()) stop.routeIds else repository.stopRouteIds(stop.id)
        val effectiveStop = if (routeIds == stop.routeIds) stop else stop.copy(routeIds = routeIds)
        val rows = repository.stopArrivals(effectiveStop, u?.lat, u?.lon)
        val buses = repository.liveBuses(routeIds)
        _ui.update { it.copy(stopRows = rows, mapBuses = buses, stopLoading = false) }
    }

    fun selectRouteFromStop(routeId: Long) {
        addToSearchHistory(routeId)
        viewModelScope.launch {
            val detail = repository.routeDetail(routeId)
            _ui.update {
                it.copy(
                    selectedStop = null,
                    stopRows = emptyList(),
                    selectedRoute = detail,
                    routeLoading = false,
                    mapBuses = emptyList(),
                    searchQuery = "",
                    routeSheetExpanded = true,
                )
            }
            loadRouteBuses(routeId)
        }
    }

    fun selectRouteFromBus(routeId: Long) {
        _ui.update {
            it.copy(
                selectedStop = null,
                stopRows = emptyList(),
                selectedRoute = null,
                routeLoading = true,
                mapBuses = emptyList(),
                searchQuery = "",
                routeSheetExpanded = true,
            )
        }
        viewModelScope.launch {
            val detail = repository.routeDetail(routeId)
            _ui.update {
                it.copy(
                    selectedRoute = detail,
                    routeLoading = false,
                )
            }
            loadRouteBuses(routeId)
        }
    }

    fun selectRoute(routeId: Long) {
        addToSearchHistory(routeId)
        _ui.update {
            it.copy(
                selectedStop = null,
                stopRows = emptyList(),
                selectedRoute = null,
                routeLoading = true,
                mapBuses = emptyList(),
                searchQuery = "",
                routeSheetExpanded = true,
            )
        }
        viewModelScope.launch {
            val detail = repository.routeDetail(routeId)
            _ui.update {
                it.copy(
                    selectedRoute = detail,
                    routeLoading = false,
                )
            }
            if (detail != null) {
                val start = detail.directions.firstOrNull { it.line.isNotEmpty() }?.line?.first()
                if (start != null) {
                    _ui.update {
                        it.copy(focus = Focus(start.first, start.second, System.nanoTime()))
                    }
                }
            }
            loadRouteBuses(routeId)
        }
    }

    fun toggleRouteTracking(routeId: Long) {
        val current = _ui.value.trackedRouteIds.toMutableSet()
        if (current.contains(routeId)) {
            current.remove(routeId)
        } else {
            current.add(routeId)
            addToSearchHistory(routeId)
        }
        _ui.update { it.copy(trackedRouteIds = current) }
        viewModelScope.launch {
            delay(100)
            refreshTrackedBuses()
        }
    }

    private fun addToSearchHistory(routeId: Long) {
        viewModelScope.launch { settings.addSearchHistory(routeId) }
    }

    fun toggleTrackingPanel() {
        _ui.update { it.copy(showTrackingPanel = !it.showTrackingPanel, trackingSearchQuery = "") }
    }

    fun closeTrackingPanel() {
        _ui.update { it.copy(showTrackingPanel = false, trackingSearchQuery = "") }
    }

    fun updateTrackingSearch(query: String) {
        _ui.update { it.copy(trackingSearchQuery = query) }
    }

    fun saveTrackedList(name: String) {
        val ids = _ui.value.trackedRouteIds.toList()
        if (ids.isEmpty() || name.isBlank()) return
        viewModelScope.launch {
            settings.saveTrackedList(TrackedRouteList(name = name, routeIds = ids))
        }
    }

    fun loadTrackedList(list: TrackedRouteList) {
        _ui.update { it.copy(trackedRouteIds = list.routeIds.toSet(), showTrackingPanel = false, trackingSearchQuery = "") }
        viewModelScope.launch {
            delay(100)
            refreshTrackedBuses()
        }
    }

    fun deleteTrackedList(name: String) {
        viewModelScope.launch { settings.deleteTrackedList(name) }
    }

    fun clearAllTracked() {
        _ui.update { it.copy(trackedRouteIds = emptySet(), mapBuses = emptyList()) }
    }

    fun minimizeRouteSheet() {
        _ui.update { it.copy(routeSheetExpanded = false) }
    }

    fun expandRouteSheet() {
        _ui.update { it.copy(routeSheetExpanded = true) }
    }

    fun minimizeStopSheet() {
        _ui.update { it.copy(stopSheetExpanded = false) }
    }

    fun expandStopSheet() {
        _ui.update { it.copy(stopSheetExpanded = true) }
    }

    fun recordEtaCorrection(routeId: Long, predictedMinutes: Int, actualMinutes: Double) {
        repository.speedStats.recordEtaCorrection(routeId, predictedMinutes, actualMinutes)
    }

    fun refreshCacheSizes() {
        viewModelScope.launch {
            val app = getApplication<android.app.Application>()
            val statsFile = java.io.File(app.filesDir, "bus_speed_stats.json")
            val etaFile = java.io.File(app.filesDir, "bus_eta_corrections.json")
            val stopsCache = java.io.File(app.filesDir, "stops_cache.json")
            val routesCache = java.io.File(app.filesDir, "routes_cache.json")
            val statsSize = listOf(statsFile, etaFile, stopsCache, routesCache)
                .filter { it.exists() }.sumOf { it.length() }
            val dirs = listOf(
                java.io.File(app.getExternalFilesDir(null), "../osmdroid"),
                java.io.File(app.cacheDir, "osmdroid"),
                java.io.File(app.filesDir, "osmdroid"),
            )
            val mapSize = dirs.filter { it.exists() }.sumOf { dir ->
                dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            }
            _ui.update { it.copy(statsCacheSize = statsSize, mapCacheSize = mapSize) }
        }
    }

    fun clearStatsCache() {
        repository.speedStats.clearAll()
        val app = getApplication<android.app.Application>()
        java.io.File(app.filesDir, "bus_speed_stats.json").delete()
        java.io.File(app.filesDir, "bus_eta_corrections.json").delete()
        _ui.update { it.copy(statsCacheSize = 0L) }
    }

    fun clearMapCache() {
        viewModelScope.launch {
            try {
                val app = getApplication<android.app.Application>()
                val dirs = listOf(
                    java.io.File(app.getExternalFilesDir(null), "../osmdroid"),
                    java.io.File(app.cacheDir, "osmdroid"),
                    java.io.File(app.filesDir, "osmdroid"),
                )
                dirs.filter { it.exists() }.forEach { it.deleteRecursively() }
                _ui.update { it.copy(mapCacheSize = 0L) }
            } catch (_: Exception) {}
        }
    }

    private suspend fun loadRouteBuses(routeId: Long) {
        val routeBuses = repository.liveBuses(listOf(routeId))
        val trackedIds = _ui.value.trackedRouteIds.toList()
        val trackedBuses = if (trackedIds.isNotEmpty()) repository.liveBuses(trackedIds) else emptyList()
        _ui.update { it.copy(mapBuses = trackedBuses + routeBuses) }
    }

    fun clearSelection() {
        _ui.update {
            it.copy(
                selectedStop = null,
                stopRows = emptyList(),
                selectedRoute = null,
                routeSheetExpanded = true,
            )
        }
        viewModelScope.launch { refreshTrackedBuses() }
    }

    fun centerOnMe() {
        val current = _ui.value.followMode
        val ld = _ui.value.myLocation
        if (current == FollowMode.NONE && ld == null && waitingForLocation) {
            location.startIfPermitted()
            location.forceSingleFix()
            return
        }
        val next = when (current) {
            FollowMode.NONE -> FollowMode.FOLLOW
            FollowMode.FOLLOW -> FollowMode.COMPASS
            FollowMode.COMPASS -> FollowMode.NONE
        }
        if (next == FollowMode.COMPASS) ensureSensorRegistered()
        waitingForLocation = next == FollowMode.FOLLOW && ld == null
        _ui.update {
            it.copy(
                followMode = next,
                waitingForLocation = waitingForLocation,
                focus = if (next != FollowMode.NONE && ld != null)
                    Focus(ld.lat, ld.lon, System.nanoTime(), ld.accuracy, true)
                else it.focus,
            )
        }
        if (next != FollowMode.NONE) {
            location.startIfPermitted()
            if (ld == null) location.forceSingleFix()
        }
    }

    fun stopFollowing() {
        waitingForLocation = false
        _ui.update { it.copy(followMode = FollowMode.NONE, waitingForLocation = false) }
    }

    private fun ensureSensorRegistered() {
        if (orientationListener != null) return
        val app = getApplication<android.app.Application>()
        sensorManager = app.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val rotSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return
        val rMat = FloatArray(9)
        val orientation = FloatArray(3)
        orientationListener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (_ui.value.followMode != FollowMode.COMPASS) return
                SensorManager.getRotationMatrixFromVector(rMat, event.values)
                SensorManager.getOrientation(rMat, orientation)
                val raw = Math.toDegrees(orientation[0].toDouble()).toFloat()
                val normalized = ((raw % 360) + 360) % 360
                headingSampleCount++
                if (headingSampleCount <= 5) {
                    smoothedHeading[0] = normalized
                } else {
                    var diff = normalized - smoothedHeading[0]
                    if (diff > 180f) diff -= 360f
                    if (diff < -180f) diff += 360f
                    smoothedHeading[0] = ((smoothedHeading[0] + diff * 0.08f) % 360f + 360f) % 360f
                }
                _ui.update { it.copy(compassHeading = smoothedHeading[0]) }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        sensorManager?.registerListener(orientationListener, rotSensor, SensorManager.SENSOR_DELAY_GAME)
    }

    fun resetCompass() {
        val cur = _ui.value.followMode
        val next = if (cur == FollowMode.COMPASS) FollowMode.FOLLOW else cur
        _ui.update { it.copy(followMode = next, compassHeading = 0f) }
        if (cur == FollowMode.COMPASS) {
            headingSampleCount = 0
        }
    }

    fun onGpsCityTap() {
        val cityId = _ui.value.detectedCityId ?: return
        manualCityOverride = false
        viewModelScope.launch { settings.setCity(cityId) }
    }

    override fun onCleared() {
        super.onCleared()
        location.stop()
        repository.saveSpeedStats()
        orientationListener?.let { sensorManager?.unregisterListener(it) }
    }
}
