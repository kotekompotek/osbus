package com.kotekompotek.osbus.ui

import android.Manifest
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import com.kotekompotek.osbus.ui.screens.MapScreen
import com.kotekompotek.osbus.ui.screens.SettingsScreen
import com.kotekompotek.osbus.ui.theme.OnayBusTheme

class MainActivity : AppCompatActivity() {

    private val vm: AppViewModel by viewModels()

    private val locationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (DeviceLocation.checkPermission(this)) {
                vm.locationPermissionGranted()
            }
        }

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            vm.closeSettings()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        onBackPressedDispatcher.addCallback(this, backCallback)

        lifecycle.addObserver(object : LifecycleEventObserver {
            override fun onStateChanged(source: androidx.lifecycle.LifecycleOwner, event: Lifecycle.Event) {
                when (event) {
                    Lifecycle.Event.ON_CREATE -> {
                        lifecycleScope.launch {
                            vm.ui.collect { state ->
                                backCallback.isEnabled = state.showSettings
                            }
                        }
                    }
                    Lifecycle.Event.ON_RESUME -> vm.onHostResumed()
                    else -> {}
                }
            }
        })

        if (DeviceLocation.checkPermission(this)) {
            vm.locationPermissionGranted()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                )
            )
        }
        setContent { AppRoot(vm) }
    }
}

@Composable
fun AppRoot(vm: AppViewModel) {
    val state by vm.ui.collectAsStateWithLifecycle()
    OnayBusTheme(state.themeMode) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize()) {
                MapScreen(vm)
                AnimatedVisibility(
                    visible = state.showSettings,
                    enter = fadeIn() + slideInHorizontally(initialOffsetX = { it }),
                    exit = fadeOut() + slideOutHorizontally(targetOffsetX = { it }),
                ) {
                    SettingsScreen(vm)
                }
            }

            val updateInfo = state.updateInfo
            if (updateInfo != null && !state.updateDismissed) {
                val versionLine = "Доступна версия ${updateInfo.versionName} (${updateInfo.versionCode})."
                val changelogLine = updateInfo.notes.lines().firstOrNull { it.contains("Full Changelog") }
                val changelogUrl = changelogLine
                    ?.let { Regex("https?://\\S+").find(it)?.value }
                    ?: updateInfo.releaseUrl
                val visibleNotes = updateInfo.notes.lines()
                    .filterNot { it.contains("Full Changelog") }
                    .joinToString("\n")
                    .trim()
                val releaseNotes = if (visibleNotes.isNotBlank()) "\n\n" + visibleNotes.take(500) else ""
                val title = when {
                    state.updateNeedsPermission -> "Нужно разрешение"
                    state.updateReadyToInstall -> "Обновление скачано"
                    else -> "Обновление OSBus"
                }
                val message = when {
                    state.updateDownloading ->
                        versionLine + "\n\nСкачивание обновления: ${state.updateProgress}%\nПосле скачивания установка начнётся автоматически."
                    state.updateNeedsPermission ->
                        "Android требует разрешить установку приложений из OSBus.\n\n" +
                            "На открывшемся экране нажмите переключатель «Разрешить установку из этого источника» и вернитесь назад. " +
                            "Затем вернитесь в OSBus — установка продолжится автоматически. На Xiaomi/MIUI может дополнительно появиться предупреждение: отметьте «Я осознаю возможные риски» и нажмите OK."
                    state.updateReadyToInstall ->
                        versionLine + "\n\nОбновление уже скачано. Нажмите «Установить» — на Android 12+ установка обычно завершится без дополнительных окон, приложение просто перезапустится. Если Android всё же покажет системное подтверждение, подтвердите его один раз."
                    else -> versionLine + releaseNotes
                }
                AlertDialog(
                    onDismissRequest = { vm.dismissUpdate() },
                    title = { Text(title) },
                    text = {
                        Column {
                            if (state.updateDownloading) {
                                LinearProgressIndicator(
                                    progress = { state.updateProgress / 100f },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Text(message)
                            if (!state.updateDownloading && changelogUrl.isNotBlank()) {
                                Text(
                                    "Открыть changelog",
                                    color = MaterialTheme.colorScheme.primary,
                                    textDecoration = TextDecoration.Underline,
                                    modifier = Modifier
                                        .padding(top = 10.dp)
                                        .clickable { vm.openExternalUrl(changelogUrl) },
                                )
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                when {
                                    state.updateNeedsPermission -> vm.openUpdatePermissionSettings()
                                    state.updateReadyToInstall -> vm.installDownloadedUpdate()
                                    else -> vm.downloadUpdate()
                                }
                            },
                            enabled = !state.updateDownloading,
                        ) {
                            Text(
                                when {
                                    state.updateDownloading -> "Скачивание… ${state.updateProgress}%"
                                    state.updateNeedsPermission -> "Открыть настройки"
                                    state.updateReadyToInstall -> "Установить"
                                    else -> "Обновить"
                                }
                            )
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { vm.dismissUpdate() }) {
                            Text("Позже")
                        }
                    },
                )
            }
        }
    }
}
