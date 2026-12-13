package com.kotekompotek.osbus.data

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.kotekompotek.osbus.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val versionName: String,
    val versionCode: Int,
    val apkUrl: String,
    val releaseUrl: String,
    val notes: String,
)

class UpdateManager(context: Context) {
    private val appContext = context.applicationContext

    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        val conn = get("https://api.github.com/repos/${BuildConfig.UPDATE_REPOSITORY}/releases/latest")
        if (conn.responseCode == 404) return@withContext null
        if (conn.responseCode !in 200..299) throw java.io.IOException("GitHub HTTP ${conn.responseCode}")
        val root = JSONObject(read(conn))
        val tag = root.optString("tag_name").removePrefix("v")
        val versionCode = tag.substringAfter('+', "0").filter { it.isDigit() }.toIntOrNull() ?: 0
        val versionName = tag.substringBefore('+')
        val assets = root.optJSONArray("assets")
        var apkUrl: String? = null
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                if (asset.optString("name").endsWith(".apk")) {
                    apkUrl = asset.optString("browser_download_url")
                    break
                }
            }
        }
        if (apkUrl.isNullOrBlank()) return@withContext null
        val newer = versionCode > BuildConfig.VERSION_CODE ||
            (versionCode == 0 && compareVersions(versionName, BuildConfig.VERSION_NAME) > 0)
        if (!newer) return@withContext null
        UpdateInfo(
            versionName = versionName,
            versionCode = versionCode,
            apkUrl = apkUrl,
            releaseUrl = root.optString("html_url"),
            notes = root.optString("body"),
        )
    }

    suspend fun download(
        info: UpdateInfo,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> },
    ): File = withContext(Dispatchers.IO) {
        val dir = File(appContext.filesDir, "updates").apply { mkdirs() }
        val out = downloadedFile(info)
        val tmp = File(dir, out.name + ".part")
        tmp.delete()
        val conn = get(info.apkUrl)
        if (conn.responseCode !in 200..299) throw java.io.IOException("Download HTTP ${conn.responseCode}")
        val total = conn.contentLengthLong
        var downloaded = 0L
        conn.inputStream.use { input ->
            FileOutputStream(tmp).use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                    downloaded += n
                    val percent = if (total > 0) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                    onProgress(percent, downloaded, total)
                }
            }
        }
        conn.disconnect()
        if (total > 0 && downloaded != total) {
            tmp.delete()
            throw java.io.IOException("APK downloaded incompletely")
        }
        out.delete()
        if (!tmp.renameTo(out)) {
            tmp.delete()
            throw java.io.IOException("Could not store downloaded APK")
        }
        onProgress(100, downloaded, total)
        out
    }

    fun cachedDownload(info: UpdateInfo): File? =
        downloadedFile(info).takeIf { it.isFile && it.length() > 0L }

    private fun downloadedFile(info: UpdateInfo): File =
        File(File(appContext.filesDir, "updates"), "osbus-${info.versionCode}.apk")

    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || appContext.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings() {
        appContext.startActivity(
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun installDownloaded(apk: File, requireUserAction: Boolean = shouldRequireUserAction()) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            installWithPackageInstaller(apk, requireUserAction)
        } else {
            installWithSystemIntent(apk)
        }
    }

    private fun shouldRequireUserAction(): Boolean =
        Build.MANUFACTURER.equals("xiaomi", ignoreCase = true) ||
            Build.BRAND.equals("xiaomi", ignoreCase = true) ||
            Build.BRAND.equals("redmi", ignoreCase = true)

    private fun installWithSystemIntent(apk: File) {
        val uri = FileProvider.getUriForFile(appContext, appContext.packageName + ".fileprovider", apk)
        appContext.startActivity(Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            setData(uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
        })
    }

    private fun installWithPackageInstaller(apk: File, requireUserAction: Boolean) {
        val installer = appContext.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(appContext.packageName)
            setSize(apk.length())
            setRequireUserAction(
                if (requireUserAction) {
                    PackageInstaller.SessionParams.USER_ACTION_REQUIRED
                } else {
                    PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                }
            )
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite("base.apk", 0L, apk.length()).use { output ->
                    apk.inputStream().use { input ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                    session.fsync(output)
                }

                val statusIntent = Intent(appContext, UpdateInstallReceiver::class.java).apply {
                    action = UpdateInstallReceiver.ACTION_STATUS
                    `package` = appContext.packageName
                }
                val pendingIntent = PendingIntent.getBroadcast(
                    appContext,
                    sessionId,
                    statusIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(pendingIntent.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
    }

    fun install(apk: File) {
        if (!canInstall()) {
            openInstallPermissionSettings()
            return
        }
        installDownloaded(apk)
    }

    private fun get(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "OSBus-Android")
        }

    private fun read(conn: HttpURLConnection): String {
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        return text
    }

    private fun compareVersions(a: String, b: String): Int {
        val aa = a.split('.')
        val bb = b.split('.')
        for (i in 0 until maxOf(aa.size, bb.size)) {
            val x = aa.getOrNull(i)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
            val y = bb.getOrNull(i)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
            if (x != y) return x.compareTo(y)
        }
        return 0
    }
}
