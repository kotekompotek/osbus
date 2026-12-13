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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
                AlertDialog(
                    onDismissRequest = { vm.dismissUpdate() },
                    title = { Text("Обновление OSBus") },
                    text = {
                        Text(
                            "Доступна версия ${updateInfo.versionName} (${updateInfo.versionCode})." +
                                if (updateInfo.notes.isNotBlank()) "\n\n" + updateInfo.notes.take(700) else ""
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = { vm.downloadUpdate() },
                            enabled = !state.updateDownloading,
                        ) {
                            Text(if (state.updateDownloading) "Скачивание…" else "Обновить")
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
