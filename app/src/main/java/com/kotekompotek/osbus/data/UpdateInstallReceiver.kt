package com.kotekompotek.osbus.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

data class UpdateInstallResult(
    val sessionId: Int,
    val status: Int,
    val message: String?,
)

object UpdateInstallEvents {
    private val _results = MutableSharedFlow<UpdateInstallResult>(replay = 0, extraBufferCapacity = 4)
    val results: SharedFlow<UpdateInstallResult> = _results

    fun report(result: UpdateInstallResult) {
        _results.tryEmit(result)
    }
}

class UpdateInstallReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_STATUS = "com.kotekompotek.osbus.action.UPDATE_INSTALL_STATUS"
        private const val TAG = "OSBusUpdateInstall"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_STATUS) return

        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        Log.i(TAG, "install session=$sessionId status=$status message=$message")
        UpdateInstallEvents.report(UpdateInstallResult(sessionId, status, message))

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmation = getConfirmationIntent(intent)
            if (confirmation == null) {
                Log.w(TAG, "pending user action without confirmation intent")
                return
            }
            confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(confirmation)
            } catch (e: Exception) {
                Log.e(TAG, "could not open install confirmation", e)
            }
        }
    }

    private fun getConfirmationIntent(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        }
}
