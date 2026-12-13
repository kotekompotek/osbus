package com.kotekompotek.osbus.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private val Context.dataStore by preferencesDataStore("osbus_settings")

class SettingsStore(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val keyTheme = stringPreferencesKey("theme")
    private val keyCity = intPreferencesKey("city_id")
    private val keyToken = stringPreferencesKey("token")
    private val keySavedLists = stringPreferencesKey("saved_lists")
    private val keyStopMarkerSize = stringPreferencesKey("stop_marker_size")
    private val keyBusMarkerSize = stringPreferencesKey("bus_marker_size")
    private val keySearchHistory = stringPreferencesKey("search_history")

    val themeMode: Flow<ThemeMode> = context.dataStore.data.map { p ->
        when (p[keyTheme]) {
            "light" -> ThemeMode.LIGHT
            "dark" -> ThemeMode.DARK
            else -> ThemeMode.SYSTEM
        }
    }

    val cityId: Flow<Int> = context.dataStore.data.map { p -> p[keyCity] ?: 1 }

    val token: Flow<String> = context.dataStore.data.map { p -> p[keyToken] ?: "" }

    val stopMarkerSize: Flow<Float> = context.dataStore.data.map { p ->
        p[keyStopMarkerSize]?.toFloatOrNull() ?: 1.0f
    }

    val busMarkerSize: Flow<Float> = context.dataStore.data.map { p ->
        p[keyBusMarkerSize]?.toFloatOrNull() ?: 1.0f
    }

    private val _savedLists = MutableStateFlow<List<TrackedRouteList>>(emptyList())
    val savedLists: Flow<List<TrackedRouteList>> get() = _savedLists

    private val _searchHistory = MutableStateFlow<List<Long>>(emptyList())
    val searchHistory: Flow<List<Long>> get() = _searchHistory

    init {
        scope.launch {
            context.dataStore.data.collect { p ->
                val raw = p[keySavedLists] ?: return@collect
                try {
                    val arr = JSONArray(raw)
                    val lists = ArrayList<TrackedRouteList>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val ids = obj.getJSONArray("routeIds")
                        val routeIds = (0 until ids.length()).map { ids.getLong(it) }
                        lists.add(TrackedRouteList(
                            name = obj.getString("name"),
                            routeIds = routeIds,
                            createdAt = obj.optLong("createdAt", 0L),
                        ))
                    }
                    _savedLists.value = lists
                } catch (_: Exception) {}
            }
        }
        scope.launch {
            context.dataStore.data.collect { p ->
                val raw = p[keySearchHistory] ?: return@collect
                try {
                    val arr = JSONArray(raw)
                    val ids = (0 until arr.length()).map { arr.getLong(it) }
                    _searchHistory.value = ids
                } catch (_: Exception) {}
            }
        }
    }

    suspend fun setTheme(mode: ThemeMode) {
        context.dataStore.edit { it[keyTheme] = mode.name.lowercase() }
    }

    suspend fun setCity(id: Int) {
        context.dataStore.edit { it[keyCity] = id }
    }

    suspend fun setToken(t: String) {
        context.dataStore.edit { it[keyToken] = t.trim() }
    }

    suspend fun setStopMarkerSize(size: Float) {
        context.dataStore.edit { it[keyStopMarkerSize] = size.toString() }
    }

    suspend fun setBusMarkerSize(size: Float) {
        context.dataStore.edit { it[keyBusMarkerSize] = size.toString() }
    }

    suspend fun saveTrackedList(list: TrackedRouteList) {
        val current = _savedLists.value.toMutableList()
        current.removeAll { it.name == list.name }
        current.add(list)
        _savedLists.value = current
        persistLists(current)
    }

    suspend fun deleteTrackedList(name: String) {
        val current = _savedLists.value.toMutableList()
        current.removeAll { it.name == name }
        _savedLists.value = current
        persistLists(current)
    }

    private suspend fun persistLists(lists: List<TrackedRouteList>) {
        val arr = JSONArray()
        for (l in lists) {
            arr.put(JSONObject().apply {
                put("name", l.name)
                put("routeIds", JSONArray(l.routeIds))
                put("createdAt", l.createdAt)
            })
        }
        context.dataStore.edit { it[keySavedLists] = arr.toString() }
    }

    suspend fun addSearchHistory(routeId: Long) {
        val current = _searchHistory.value.toMutableList()
        current.removeAll { it == routeId }
        current.add(0, routeId)
        val trimmed = current.take(20)
        _searchHistory.value = trimmed
        persistSearchHistory(trimmed)
    }

    suspend fun clearSearchHistory() {
        _searchHistory.value = emptyList()
        context.dataStore.edit { it.remove(keySearchHistory) }
    }

    private suspend fun persistSearchHistory(ids: List<Long>) {
        val arr = JSONArray(ids)
        context.dataStore.edit { it[keySearchHistory] = arr.toString() }
    }
}
