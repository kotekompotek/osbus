package com.kotekompotek.osbus.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.kotekompotek.osbus.data.RouteSummary
import com.kotekompotek.osbus.data.TransportType
import com.kotekompotek.osbus.data.transportTypeFor
import com.kotekompotek.osbus.ui.AppViewModel
import com.kotekompotek.osbus.ui.map.MapRef
import org.osmdroid.views.MapView

private val naturalRegex = Regex("(\\d+)([а-яa-z]*)", RegexOption.IGNORE_CASE)

fun naturalSortKey(name: String): String {
    val sb = StringBuilder()
    naturalRegex.findAll(name).forEach { m ->
        val num = m.groupValues[1].toLongOrNull() ?: 0L
        sb.append("%06d".format(num))
        sb.append(m.groupValues[2].lowercase())
    }
    return sb.toString().ifEmpty { name.lowercase() }
}

@Composable
fun MapScreen(vm: AppViewModel) {
    val state by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val mapRef = remember {
        MapRef(
            context,
            vm::selectStop,
            { vm.selectRouteFromBus(it.routeId) },
            { vm.minimizeStopSheet(); vm.minimizeRouteSheet() },
            { vm.stopFollowing() },
        )
    }
    val lifecycleOwner = LocalLifecycleOwner.current

    val dark = when (state.themeMode) {
        com.kotekompotek.osbus.data.ThemeMode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
        com.kotekompotek.osbus.data.ThemeMode.LIGHT -> false
        com.kotekompotek.osbus.data.ThemeMode.DARK -> true
    }

    if (state.showSettings) {
        BackHandler { vm.closeSettings() }
    }

    if (state.searchQuery.isNotEmpty()) {
        BackHandler { vm.setQuery("") }
    }

    if (state.showTrackingPanel) {
        BackHandler { vm.closeTrackingPanel() }
    }

    if (state.selectedStop != null || state.selectedRoute != null) {
        BackHandler {
            if (state.selectedStop != null && state.stopSheetExpanded) {
                vm.minimizeStopSheet()
            } else if (state.selectedRoute != null && state.routeSheetExpanded) {
                vm.minimizeRouteSheet()
            } else {
                vm.clearSelection()
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        AndroidViewCompat(mapRef)

        DisposableEffect(lifecycleOwner, mapRef) {
            val obs = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> {
                        mapRef.map()?.onResume()
                        vm.refreshNow()
                    }
                    Lifecycle.Event.ON_PAUSE -> mapRef.map()?.onPause()
                    else -> {}
                }
            }
            lifecycleOwner.lifecycle.addObserver(obs)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(obs)
                mapRef.map()?.onDetach()
            }
        }

        LaunchedEffect(
            state.stops, state.selectedRoute, state.mapBuses,
            state.myLocation, state.myAccuracy, state.focus,
            state.routes, state.trackedRouteIds, dark,
            state.followMode, state.compassHeading,
        ) {
            mapRef.apply(state, dark)
        }

        SearchPanel(state = state, vm = vm)

        if (state.loading && state.stops.isEmpty() && state.error == null) {
            LoadingCard()
        }
        val err = state.error
        if (err != null && state.stops.isEmpty()) {
            ErrorCard(err, { vm.retry() })
        }

        Controls(state = state, vm = vm, mapRef = mapRef)

        TrackingPanel(state = state, vm = vm)

        if (state.selectedStop != null && state.stopSheetExpanded) {
            StopSheet(state = state, vm = vm)
        }

        AnimatedVisibility(
            visible = state.selectedStop != null && !state.stopSheetExpanded,
            modifier = Modifier.align(Alignment.BottomStart),
            enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { it }),
        ) {
            MinimizedStopBar(state = state, vm = vm)
        }

        if (state.selectedRoute != null && state.routeSheetExpanded) {
            RouteSheet(state = state, vm = vm)
        }

        AnimatedVisibility(
            visible = state.selectedRoute != null && !state.routeSheetExpanded,
            modifier = Modifier.align(Alignment.BottomStart),
            enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { it }),
        ) {
            MinimizedRouteBar(state = state, vm = vm)
        }
    }
}

@Composable
private fun BoxScope.MinimizedRouteBar(state: com.kotekompotek.osbus.ui.UiState, vm: AppViewModel) {
    val route = state.selectedRoute ?: return
    Surface(
        modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(start = 60.dp, end = 96.dp, bottom = 16.dp)
            .shadow(6.dp, RoundedCornerShape(12.dp))
            .clickable { vm.expandRouteSheet() },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.DirectionsBus,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                route.name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "\u2022 ${state.mapBuses.size} на линии",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
            )
            Spacer(Modifier.weight(1f))
            Icon(
                Icons.Default.ArrowUpward,
                contentDescription = "Развернуть",
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun AndroidViewCompat(mapRef: MapRef) {
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { mapRef.create() },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun BoxScope.LoadingCard() {
    Surface(
        modifier = Modifier
            .align(Alignment.Center)
            .padding(24.dp),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 3.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.5.dp,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(16.dp))
            Text(
                "Загрузка данных Oskemenbus\u2026",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun BoxScope.ErrorCard(message: String, onRetry: () -> Unit) {
    Surface(
        modifier = Modifier
            .align(Alignment.Center)
            .padding(24.dp),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        shadowElevation = 3.dp,
    ) {
        Column(
            Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                Icons.Outlined.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(32.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "Не удалось получить данные",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f),
            )
            Spacer(Modifier.height(16.dp))
            FloatingActionButton(
                onClick = onRetry,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(16.dp),
            ) {
                Text(
                    "Повторить",
                    Modifier.padding(horizontal = 20.dp),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun BoxScope.Controls(state: com.kotekompotek.osbus.ui.UiState, vm: AppViewModel, mapRef: MapRef) {
    Column(
        Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 16.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.End,
    ) {
        HoldZoomFab(
            icon = Icons.Default.Add,
            contentDescription = "Приблизить",
            zoomDirection = 1.0,
            mapRef = mapRef,
        )
        Spacer(Modifier.height(8.dp))
        HoldZoomFab(
            icon = Icons.Default.Remove,
            contentDescription = "Отдалить",
            zoomDirection = -1.0,
            mapRef = mapRef,
        )
        Spacer(Modifier.height(8.dp))
        FloatingActionButton(
            onClick = {
                vm.resetCompass()
                mapRef.resetCompass()
            },
            shape = CircleShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.primary,
        ) {
            Icon(
                Icons.Default.Explore,
                contentDescription = "Компас — north",
            )
        }
        Spacer(Modifier.height(8.dp))
        FloatingActionButton(
            onClick = { vm.centerOnMe() },
            shape = CircleShape,
            containerColor = when (state.followMode) {
                com.kotekompotek.osbus.ui.FollowMode.FOLLOW -> MaterialTheme.colorScheme.primary
                com.kotekompotek.osbus.ui.FollowMode.COMPASS -> MaterialTheme.colorScheme.tertiary
                com.kotekompotek.osbus.ui.FollowMode.NONE -> MaterialTheme.colorScheme.surfaceContainerHigh
            },
            contentColor = when (state.followMode) {
                com.kotekompotek.osbus.ui.FollowMode.FOLLOW -> MaterialTheme.colorScheme.onPrimary
                com.kotekompotek.osbus.ui.FollowMode.COMPASS -> MaterialTheme.colorScheme.onTertiary
                com.kotekompotek.osbus.ui.FollowMode.NONE -> MaterialTheme.colorScheme.primary
            },
        ) {
            Icon(
                when (state.followMode) {
                    com.kotekompotek.osbus.ui.FollowMode.COMPASS -> Icons.Default.Navigation
                    else -> Icons.Default.MyLocation
                },
                contentDescription = when (state.followMode) {
                    com.kotekompotek.osbus.ui.FollowMode.FOLLOW -> "Следование за местоположением"
                    com.kotekompotek.osbus.ui.FollowMode.COMPASS -> "Следование по компасу"
                    com.kotekompotek.osbus.ui.FollowMode.NONE -> "Моё местоположение"
                },
            )
            if (state.waitingForLocation) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.5.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        FloatingActionButton(
            onClick = { vm.toggleTrackingPanel() },
            shape = CircleShape,
            containerColor = if (state.trackedRouteIds.isNotEmpty())
                MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (state.trackedRouteIds.isNotEmpty())
                MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.primary,
        ) {
            BadgeBox(count = state.trackedRouteIds.size) {
                Icon(Icons.Default.Star, contentDescription = "Отслеживание")
            }
        }
        Spacer(Modifier.height(8.dp))
        FloatingActionButton(
            onClick = { vm.openSettings() },
            shape = CircleShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.primary,
        ) {
            Icon(Icons.Default.Settings, contentDescription = "Настройки")
        }
    }
}

@Composable
private fun HoldZoomFab(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    zoomDirection: Double,
    mapRef: MapRef,
) {
    val scope = rememberCoroutineScope()
    Box(
        modifier = Modifier
            .size(56.dp)
            .shadow(6.dp, CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    var longPress = false
                    val pressJob = scope.launch {
                        delay(180)
                        longPress = true
                        mapRef.startZoomContinuous(zoomDirection)
                    }
                    try {
                        val up = waitForUpOrCancellation()
                        if (up != null && !longPress) mapRef.animateZoomBy(zoomDirection)
                    } finally {
                        pressJob.cancel()
                        mapRef.stopZoomContinuous()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun BadgeBox(count: Int, content: @Composable () -> Unit) {
    Box {
        content()
        if (count > 0) {
            Surface(
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ) {
                Text(
                    count.toString(),
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchPanel(state: com.kotekompotek.osbus.ui.UiState, vm: AppViewModel) {
    val q = state.searchQuery
    val ql = q.trim().lowercase()
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    var searchFocused by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }

    val density = LocalDensity.current
    val isImeVisible = WindowInsets.ime.getBottom(density) > 0

    BackHandler(enabled = searchFocused) {
        focusManager.clearFocus()
        if (q.isNotEmpty()) vm.setQuery("")
    }

    val routeHits = remember(state.routes, ql) {
        if (ql.isEmpty()) emptyList()
        else state.routes.filter { it.name.lowercase().contains(ql) }
            .sortedBy { naturalSortKey(it.name) }
            .take(12)
    }
    val stopHits = remember(state.stops, ql) {
        if (ql.isEmpty()) emptyList()
        else state.stops.filter { it.name.lowercase().contains(ql) }
            .sortedBy { naturalSortKey(it.name) }
            .take(12)
    }
    val historyRoutes = remember(state.routes, state.searchHistory) {
        val byId = state.routes.associateBy { it.id }
        state.searchHistory.mapNotNull { byId[it] }
    }

    LaunchedEffect(ql, historyRoutes.isEmpty(), searchFocused, isImeVisible) {
        expanded = searchFocused && isImeVisible && (ql.isNotEmpty() || historyRoutes.isNotEmpty())
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(
                start = 16.dp, end = 16.dp,
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp,
            ),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(4.dp, RoundedCornerShape(28.dp)),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(12.dp))
                OutlinedTextField(
                    value = q,
                    onValueChange = { vm.setQuery(it) },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester)
                        .onFocusChanged { searchFocused = it.isFocused },
                    placeholder = {
                        Text(
                            "Поиск автобусов и остановок",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedBorderColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        cursorColor = MaterialTheme.colorScheme.primary,
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                )
                if (q.isNotEmpty()) {
                    IconButton(onClick = { vm.setQuery("") }) {
                        Icon(Icons.Default.Close, contentDescription = "Очистить")
                    }
                }
            }
        }

        AnimatedVisibility(visible = expanded, enter = fadeIn(), exit = fadeOut()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .shadow(6.dp, RoundedCornerShape(20.dp)),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                if (ql.isEmpty()) {
                    LazyColumn(Modifier.padding(vertical = 8.dp)) {
                        item {
                            Text(
                                "Недавние",
                                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        items(historyRoutes.size) { i -> RouteRow(historyRoutes[i], vm, state.city?.id ?: 0) }
                    }
                } else if (routeHits.isEmpty() && stopHits.isEmpty()) {
                    Text(
                        "Ничего не найдено",
                        Modifier.padding(20.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    LazyColumn(Modifier.padding(vertical = 8.dp)) {
                        items(routeHits.size) { i -> RouteRow(routeHits[i], vm, state.city?.id ?: 0) }
                        items(stopHits.size) { i -> StopRow(stopHits[i], vm) }
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteRow(r: RouteSummary, vm: AppViewModel, cityId: Int = 0) {
    val tt = transportTypeFor(r.typeId, r.name, cityId)
    val focusManager = LocalFocusManager.current
    val onOpen = {
        focusManager.clearFocus()
        vm.selectRoute(r.id)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onOpen() }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AssistChip(
            onClick = { onOpen() },
            label = { Text(r.name) },
            leadingIcon = {
                Icon(
                    painter = painterResource(tt.iconRes),
                    contentDescription = tt.label,
                    modifier = Modifier.size(18.dp),
                )
            },
            shape = RoundedCornerShape(12.dp),
            colors = AssistChipDefaults.assistChipColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                labelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                leadingIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            "Маршрут \u2022 ${tt.label}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StopRow(stop: com.kotekompotek.osbus.data.BusStop, vm: AppViewModel) {
    val focusManager = LocalFocusManager.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable {
                focusManager.clearFocus()
                vm.selectStop(stop)
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Default.Place,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(stop.name, style = MaterialTheme.typography.bodyLarge)
            Text(
                "${stop.routeIds.size} маршрутов",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BoxScope.MinimizedStopBar(state: com.kotekompotek.osbus.ui.UiState, vm: AppViewModel) {
    val stop = state.selectedStop ?: return
    Surface(
        modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(start = 60.dp, end = 96.dp, bottom = 16.dp)
            .shadow(6.dp, RoundedCornerShape(12.dp))
            .clickable { vm.expandStopSheet() },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.Place,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                stop.name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "\u2022 ${state.stopRows.size} маршрутов",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
            )
            Spacer(Modifier.weight(1f))
            Icon(
                Icons.Default.ArrowUpward,
                contentDescription = "Развернуть",
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StopSheet(state: com.kotekompotek.osbus.ui.UiState, vm: AppViewModel) {
    val stop = state.selectedStop ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val listCap = (LocalConfiguration.current.screenHeightDp * 0.4f).dp
    LaunchedEffect(stop) {
        sheetState.partialExpand()
    }
    ModalBottomSheet(
        onDismissRequest = { vm.minimizeStopSheet() },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier.padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Default.Place,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(stop.name, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { vm.clearSelection() }) {
                    Icon(Icons.Default.Close, contentDescription = "Закрыть")
                }
            }
            Text(
                "Ближайшие автобусы",
                Modifier.padding(horizontal = 24.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            if (state.stopLoading && state.stopRows.isEmpty()) {
                Box(
                    Modifier.fillMaxWidth().heightIn(max = listCap).padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = listCap)) {
                items(state.stopRows.size) { i ->
                    val row = state.stopRows[i]
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { vm.selectRouteFromStop(row.routeId) }
                            .padding(horizontal = 24.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                row.routeName,
                                Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                row.eta,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            if (!row.fromOnay) {
                                Text(
                                    "расчётная оценка",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                        }
                        row.distanceMeters?.let {
                            Text(
                                if (it >= 1000) String.format("%.1f км", it / 1000.0) else "$it м",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RouteSheet(state: com.kotekompotek.osbus.ui.UiState, vm: AppViewModel) {
    val route = state.selectedRoute ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val listCap = (LocalConfiguration.current.screenHeightDp * 0.4f).dp
    LaunchedEffect(route) {
        sheetState.partialExpand()
    }
    ModalBottomSheet(
        onDismissRequest = { vm.minimizeRouteSheet() },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier.padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.DirectionsBus,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            route.name,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    "Маршрут на карте",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { vm.minimizeRouteSheet() }) {
                    Icon(Icons.Default.ArrowDropDown, contentDescription = "Свернуть")
                }
            }
            Text(
                "Автобусов на линии: ${state.mapBuses.size}",
                Modifier.padding(horizontal = 24.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            if (state.mapBuses.isEmpty()) {
                Box(
                    Modifier.fillMaxWidth().heightIn(max = listCap).padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Нет данных о движении автобусов",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = listCap)) {
                    items(state.mapBuses.size) { i ->
                        val b = state.mapBuses[i]
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Default.DirectionsBus,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                "Борт ${b.deviceId}",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Spacer(Modifier.weight(1f))
                            val dist = state.myLocation?.let { (lat, lon) ->
                                com.kotekompotek.osbus.data.GeoCalc.distance(lat, lon, b.lat, b.lon)
                            }
                            Text(
                                if (dist == null) "направление ${b.directionIndex + 1}"
                                else if (dist >= 1000) String.format("%.1f км", dist / 1000.0)
                                else "${dist.toInt()} м",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrackingPanel(state: com.kotekompotek.osbus.ui.UiState, vm: AppViewModel) {
    var showSaveDialog by remember { mutableStateOf(false) }
    var saveName by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }

    val sortedRoutes = remember(state.routes) {
        state.routes.sortedBy { naturalSortKey(it.name) }
    }
    val filteredRoutes = remember(sortedRoutes, query) {
        if (query.isBlank()) sortedRoutes
        else sortedRoutes.filter { it.name.contains(query, ignoreCase = true) }
    }

    val transition = updateTransition(targetState = state.showTrackingPanel, label = "tracking")
    val slide by transition.animateFloat(label = "trackingSlide") { if (it) 0f else 1f }
    val dim by transition.animateFloat(label = "trackingDim") { if (it) 1f else 0f }
    var sheetHeight by remember { mutableStateOf(0) }

    if (transition.currentState || transition.targetState) {
        Box(
            modifier = Modifier.fillMaxSize(),
        ) {
            Surface(
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = dim },
                color = Color.Black.copy(alpha = 0.4f),
                onClick = { vm.closeTrackingPanel() },
            ) {}
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .clickable(enabled = false) {}
                    .graphicsLayer { translationY = sheetHeight.toFloat() * slide }
                    .onGloballyPositioned { sheetHeight = it.size.height }
                    .background(
                        MaterialTheme.colorScheme.surfaceContainerLow,
                        RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
                    )
                    .padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
            ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Star, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text("Отслеживание маршрутов", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { vm.closeTrackingPanel() }) {
                    Icon(Icons.Default.Close, contentDescription = "Закрыть")
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                placeholder = { Text("Поиск маршрута...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Очистить")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                ),
            )

            Spacer(Modifier.height(8.dp))

            AnimatedVisibility(
                visible = transition.currentState,
                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
            ) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                items(filteredRoutes.size, key = { filteredRoutes[it].id }) { i ->
                    val route = filteredRoutes[i]
                    val tracked = route.id in state.trackedRouteIds
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { vm.toggleRouteTracking(route.id) }
                            .padding(horizontal = 24.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.Star,
                            contentDescription = null,
                            tint = if (tracked) MaterialTheme.colorScheme.primary
                                   else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        val tt = transportTypeFor(route.typeId, route.name, state.city?.id ?: 0)
                        Icon(
                            painter = painterResource(tt.iconRes),
                            contentDescription = tt.label,
                            modifier = Modifier.size(20.dp),
                            tint = when (tt) {
                                TransportType.BUS -> MaterialTheme.colorScheme.primary
                                TransportType.TRAM -> Color(0xFF2F9E44)
                                TransportType.MINIBUS -> Color(0xFF6A4C93)
                                TransportType.TROLLEYBUS -> Color(0xFFE8C80C)
                                TransportType.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(route.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        if (tracked) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    "✓",
                                    Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        }
                    }
                }
            }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { showSaveDialog = true },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Сохранить")
                }
                OutlinedButton(
                    onClick = { vm.clearAllTracked() },
                ) {
                    Text("Очистить")
                }
            }

            AnimatedVisibility(
                visible = transition.currentState && state.savedLists.isNotEmpty(),
                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
            ) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "Сохранённые списки",
                    Modifier.padding(horizontal = 24.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 200.dp)) {
                    items(state.savedLists.size, key = { state.savedLists[it].name }) { i ->
                        val list = state.savedLists[i]
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { vm.loadTrackedList(list) }
                                .padding(horizontal = 24.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Default.DirectionsBus,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(list.name, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "${list.routeIds.size} маршрутов",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { vm.deleteTrackedList(list.name) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Удалить")
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("Сохранить список") },
            text = {
                OutlinedTextField(
                    value = saveName,
                    onValueChange = { saveName = it },
                    placeholder = { Text("Название списка") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.saveTrackedList(saveName)
                    saveName = ""
                    showSaveDialog = false
                }) { Text("Сохранить") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text("Отмена") }
            },
        )
    }
}
