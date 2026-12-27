package com.deadmanbp.universalremote

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class ReleaseInfo(
    val versionCode: Long,
    val versionName: String,
    val tagName: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val sha256: String,
    val notes: String
)

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class Available(val release: ReleaseInfo, val installedVersion: String) : UpdateUiState
    data class Downloading(
        val release: ReleaseInfo,
        val progressPercent: Int,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : UpdateUiState
    data class NeedInstallPermission(val apkFile: File, val release: ReleaseInfo) : UpdateUiState
    data class UpToDate(val installedVersion: String) : UpdateUiState
    data class Error(val message: String) : UpdateUiState
}

object AppUpdater {
    private const val OWNER_REPO = "DeadManBP/UniversalRemote"
    private const val VERSION_JSON_URL = "https://github.com/$OWNER_REPO/releases/latest/download/version.json"
    private const val RELEASES_API_URL = "https://api.github.com/repos/$OWNER_REPO/releases/latest"

    private const val PREFS_NAME = "remote_updater_prefs"
    private const val PREF_LAST_CHECK_AT = "last_update_check_at"
    private const val PREF_SKIP_VERSION = "skip_update_version"
    private const val AUTO_CHECK_MIN_INTERVAL_MS = 6L * 3600_000L

    private val executor = Executors.newSingleThreadExecutor()
    private val checkingOrDownloading = AtomicBoolean(false)

    @Volatile private var pendingApkFile: File? = null
    @Volatile private var pendingRelease: ReleaseInfo? = null

    var uiState by mutableStateOf<UpdateUiState>(UpdateUiState.Idle)
        private set

    fun getVersionCode(context: Context): Long {
        return runCatching {
            val info: PackageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        }.getOrDefault(1L)
    }

    fun getVersionName(context: Context): String {
        return runCatching {
            val info: PackageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            info.versionName?.takeIf { it.isNotBlank() } ?: "0.4.0"
        }.getOrDefault("0.4.0")
    }

    fun dismiss() {
        if (uiState !is UpdateUiState.Downloading) {
            uiState = UpdateUiState.Idle
        }
    }

    fun skipVersion(context: Context, versionCode: Long) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(PREF_SKIP_VERSION, versionCode)
            .apply()
        uiState = UpdateUiState.Idle
    }

    fun cleanupOldApks(context: Context) {
        executor.execute {
            runCatching {
                val dir = File(context.cacheDir, "updates")
                if (!dir.exists() || !dir.isDirectory) return@execute
                val installed = getVersionCode(context)
                dir.listFiles()?.forEach { file ->
                    if (!file.isFile) return@forEach
                    if (pendingApkFile?.absolutePath == file.absolutePath) return@forEach
                    val name = file.name
                    if (name.endsWith(".part") || System.currentTimeMillis() - file.lastModified() > 24L * 3600_000L) {
                        file.delete()
                        return@forEach
                    }
                    val ver = extractVersionFromFilename(name)
                    if (ver > 0 && ver <= installed) {
                        file.delete()
                    }
                }
            }
        }
    }

    fun onHostResume(activity: Activity) {
        val apk = pendingApkFile ?: return
        if (!apk.exists() || activity.isFinishing || activity.isDestroyed) return
        if (activity.packageManager.canRequestPackageInstalls()) {
            pendingApkFile = null
            pendingRelease = null
            uiState = UpdateUiState.Idle
            launchApkInstaller(activity, apk)
        }
    }

    fun checkForUpdates(activity: Activity, silentOnStartup: Boolean) {
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (silentOnStartup) {
            val last = prefs.getLong(PREF_LAST_CHECK_AT, 0L)
            if (System.currentTimeMillis() - last < AUTO_CHECK_MIN_INTERVAL_MS) return
        }
        if (!checkingOrDownloading.compareAndSet(false, true)) return

        if (!silentOnStartup) {
            uiState = UpdateUiState.Checking
        }

        val appContext = activity.applicationContext
        executor.execute {
            try {
                val release = fetchLatestRelease()
                prefs.edit().putLong(PREF_LAST_CHECK_AT, System.currentTimeMillis()).apply()

                val installedCode = getVersionCode(appContext)
                val installedName = getVersionName(appContext)
                val skipped = prefs.getLong(PREF_SKIP_VERSION, 0L)

                activity.runOnUiThread {
                    if (release.versionCode > installedCode) {
                        if (silentOnStartup && release.versionCode <= skipped) {
                            uiState = UpdateUiState.Idle
                        } else {
                            uiState = UpdateUiState.Available(release, installedName)
                        }
                    } else if (!silentOnStartup) {
                        uiState = UpdateUiState.UpToDate(installedName)
                    } else {
                        uiState = UpdateUiState.Idle
                    }
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    uiState = if (silentOnStartup) {
                        UpdateUiState.Idle
                    } else {
                        UpdateUiState.Error(e.message ?: "Could not check GitHub Releases for updates.")
                    }
                }
            } finally {
                checkingOrDownloading.set(false)
            }
        }
    }

    fun downloadAndInstall(activity: Activity, release: ReleaseInfo) {
        if (!checkingOrDownloading.compareAndSet(false, true)) return
        uiState = UpdateUiState.Downloading(release, 0, 0L, release.sizeBytes)

        val appContext = activity.applicationContext
        executor.execute {
            var partFile: File? = null
            try {
                val updatesDir = File(appContext.cacheDir, "updates").apply { mkdirs() }
                val finalFile = File(updatesDir, "UniversalRemote-v${release.versionCode}.apk")
                partFile = File(updatesDir, "UniversalRemote-v${release.versionCode}.apk.part")
                if (partFile.exists()) partFile.delete()

                val conn = openWithRedirects(release.apkUrl, "application/octet-stream", 15000, 30000)
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        throw IllegalStateException("Download failed (HTTP $code)")
                    }
                    val total = if (conn.contentLengthLong > 0) conn.contentLengthLong else release.sizeBytes
                    val digest = MessageDigest.getInstance("SHA-256")
                    var downloaded = 0L
                    var lastPct = -1

                    BufferedInputStream(conn.inputStream).use { input ->
                        BufferedOutputStream(FileOutputStream(partFile)).use { output ->
                            val buf = ByteArray(16384)
                            while (true) {
                                val n = input.read(buf)
                                if (n == -1) break
                                output.write(buf, 0, n)
                                digest.update(buf, 0, n)
                                downloaded += n
                                val pct = if (total > 0) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                                if (pct != lastPct) {
                                    lastPct = pct
                                    activity.runOnUiThread {
                                        uiState = UpdateUiState.Downloading(release, pct, downloaded, total)
                                    }
                                }
                            }
                            output.flush()
                        }
                    }

                    if (release.sha256.isNotBlank()) {
                        val actualHex = digest.digest().joinToString("") { "%02x".format(it) }
                        if (!actualHex.equals(release.sha256, ignoreCase = true)) {
                            partFile.delete()
                            throw IllegalStateException("Downloaded APK failed SHA-256 verification.")
                        }
                    }
                } finally {
                    conn.disconnect()
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    throw IllegalStateException("Could not save downloaded APK.")
                }

                activity.runOnUiThread {
                    if (activity.packageManager.canRequestPackageInstalls()) {
                        uiState = UpdateUiState.Idle
                        launchApkInstaller(activity, finalFile)
                    } else {
                        pendingApkFile = finalFile
                        pendingRelease = release
                        uiState = UpdateUiState.NeedInstallPermission(finalFile, release)
                    }
                }
            } catch (e: Exception) {
                partFile?.delete()
                activity.runOnUiThread {
                    uiState = UpdateUiState.Error(e.message ?: "Update download failed.")
                }
            } finally {
                checkingOrDownloading.set(false)
            }
        }
    }

    fun openUnknownSourcesSettings(activity: Activity) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${activity.packageName}")
        )
        runCatching { activity.startActivity(intent) }.onFailure {
            runCatching {
                activity.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${activity.packageName}")
                    )
                )
            }
        }
    }

    fun cancelPendingInstall() {
        pendingApkFile = null
        pendingRelease = null
        uiState = UpdateUiState.Idle
    }

    private fun launchApkInstaller(activity: Activity, apkFile: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        }.onFailure { e ->
            uiState = UpdateUiState.Error(e.message ?: "Could not open Android package installer.")
        }
    }

    private fun fetchLatestRelease(): ReleaseInfo {
        runCatching {
            val rawJson = httpGetString(VERSION_JSON_URL, "application/json")
            val obj = JSONObject(rawJson)
            val verCode = obj.optLong("versionCode", 0L)
            val verName = obj.optString("versionName", "")
            val tag = obj.optString("tagName", if (verName.isBlank()) "" else "v$verName")
            val apkUrl = obj.optString("apkUrl", "")
            val size = obj.optLong("size", 0L)
            val sha = obj.optString("sha256", "").trim().lowercase(Locale.ROOT)
            val notes = obj.optString("notes", "").trim()
            if (verCode > 0L && apkUrl.isNotBlank()) {
                return ReleaseInfo(verCode, verName, tag, apkUrl, size, sha, notes)
            }
        }

        val apiRaw = httpGetString(RELEASES_API_URL, "application/vnd.github+json")
        val rel = JSONObject(apiRaw)
        val tag = rel.optString("tag_name", "")
        val verName = tag.removePrefix("v")
        val verCode = parseVersionCodeFromTag(tag)
        val notes = rel.optString("body", "").trim()
        val assets: JSONArray? = rel.optJSONArray("assets")
        var apkUrl = ""
        var apkSize = 0L
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name", "")
                if (name.lowercase(Locale.ROOT).endsWith(".apk")) {
                    apkUrl = a.optString("browser_download_url", "")
                    apkSize = a.optLong("size", 0L)
                    break
                }
            }
        }
        if (verCode <= 0L || apkUrl.isBlank()) {
            throw IllegalStateException("No release APK found on GitHub yet.")
        }
        return ReleaseInfo(verCode, verName, tag, apkUrl, apkSize, "", notes)
    }

    private fun parseVersionCodeFromTag(tag: String): Long {
        if (tag.isBlank()) return 0L
        val tail = tag.substringAfterLast('.')
        val digits = tail.replace(Regex("[^0-9]"), "")
        return digits.toLongOrNull()?.plus(10) ?: 0L
    }

    private fun extractVersionFromFilename(filename: String): Long {
        val start = filename.indexOf("-v")
        val end = filename.indexOf(".apk")
        if (start >= 0 && end > start + 2) {
            return filename.substring(start + 2, end).replace(Regex("[^0-9]"), "").toLongOrNull() ?: 0L
        }
        return 0L
    }

    private fun httpGetString(urlStr: String, acceptHeader: String): String {
        val conn = openWithRedirects(urlStr, acceptHeader, 12000, 15000)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun openWithRedirects(
        urlStr: String,
        acceptHeader: String,
        connectMs: Int,
        readMs: Int
    ): HttpURLConnection {
        var currentUrl = urlStr
        repeat(8) {
            val url = URL(currentUrl)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = connectMs
                readTimeout = readMs
                setRequestProperty("User-Agent", "UniversalRemote-Updater/1.0")
                setRequestProperty("Cache-Control", "no-cache")
                if (acceptHeader.isNotBlank()) {
                    setRequestProperty("Accept", acceptHeader)
                }
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                code == HttpURLConnection.HTTP_MOVED_TEMP ||
                code == HttpURLConnection.HTTP_SEE_OTHER ||
                code == 307 ||
                code == 308
            ) {
                val location = conn.getHeaderField("Location")?.trim().orEmpty()
                conn.disconnect()
                if (location.isBlank()) throw IllegalStateException("Empty redirect location")
                currentUrl = URL(url, location).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many redirects")
    }
}

@Composable
fun AppUpdateDialog(activity: Activity) {
    when (val state = AppUpdater.uiState) {
        UpdateUiState.Idle -> Unit
        UpdateUiState.Checking -> {
            AlertDialog(
                onDismissRequest = {},
                containerColor = RemoteColors.CardDark,
                titleContentColor = RemoteColors.TextPrimary,
                title = { Text("Checking for Updates", fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            "Checking GitHub Releases for the latest Universal Remote build…",
                            color = RemoteColors.TextMuted,
                            fontSize = 13.sp
                        )
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = RemoteColors.GradEnd,
                            trackColor = RemoteColors.ButtonSurface
                        )
                    }
                },
                confirmButton = {}
            )
        }
        is UpdateUiState.Available -> {
            val rel = state.release
            val sizeMb = if (rel.sizeBytes > 0) String.format(Locale.US, " • %.1f MB", rel.sizeBytes / (1024.0 * 1024.0)) else ""
            AlertDialog(
                onDismissRequest = { AppUpdater.dismiss() },
                containerColor = RemoteColors.CardDark,
                titleContentColor = RemoteColors.TextPrimary,
                title = { Text("Update Available", fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Version ${rel.versionName.ifBlank { rel.tagName }}$sizeMb",
                            color = RemoteColors.GradEnd,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                        Text(
                            "Installed: ${state.installedVersion}",
                            color = RemoteColors.TextMuted,
                            fontSize = 12.sp
                        )
                        if (rel.notes.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                rel.notes,
                                color = RemoteColors.TextPrimary,
                                fontSize = 12.sp
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { AppUpdater.downloadAndInstall(activity, rel) },
                        colors = ButtonDefaults.buttonColors(containerColor = RemoteColors.GradStart)
                    ) {
                        Text("Update Now")
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { AppUpdater.skipVersion(activity, rel.versionCode) }) {
                            Text("Skip", color = RemoteColors.TextMuted)
                        }
                        TextButton(onClick = { AppUpdater.dismiss() }) {
                            Text("Later", color = RemoteColors.TextMuted)
                        }
                    }
                }
            )
        }
        is UpdateUiState.Downloading -> {
            val pct = state.progressPercent
            val mbDown = state.downloadedBytes / (1024.0 * 1024.0)
            val mbTotal = state.totalBytes / (1024.0 * 1024.0)
            val progressText = if (state.totalBytes > 0) {
                String.format(Locale.US, "%d%% (%.1f / %.1f MB)", pct, mbDown, mbTotal)
            } else {
                String.format(Locale.US, "%.1f MB downloaded…", mbDown)
            }
            AlertDialog(
                onDismissRequest = {},
                containerColor = RemoteColors.CardDark,
                titleContentColor = RemoteColors.TextPrimary,
                title = { Text("Downloading Update", fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            "Downloading ${state.release.tagName}…",
                            color = RemoteColors.TextMuted,
                            fontSize = 13.sp
                        )
                        LinearProgressIndicator(
                            progress = { (pct / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = RemoteColors.GradEnd,
                            trackColor = RemoteColors.ButtonSurface
                        )
                        Text(
                            progressText,
                            color = RemoteColors.TextPrimary,
                            fontSize = 12.sp
                        )
                    }
                },
                confirmButton = {}
            )
        }
        is UpdateUiState.NeedInstallPermission -> {
            AlertDialog(
                onDismissRequest = { AppUpdater.cancelPendingInstall() },
                containerColor = RemoteColors.CardDark,
                titleContentColor = RemoteColors.TextPrimary,
                title = { Text("Allow App Installs", fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        "Android requires permission for Universal Remote to install updates. Tap Allow in Settings, then return to this app to finish installing.",
                        color = RemoteColors.TextMuted,
                        fontSize = 13.sp
                    )
                },
                confirmButton = {
                    Button(
                        onClick = { AppUpdater.openUnknownSourcesSettings(activity) },
                        colors = ButtonDefaults.buttonColors(containerColor = RemoteColors.GradStart)
                    ) {
                        Text("Allow in Settings")
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = { AppUpdater.cancelPendingInstall() }) {
                        Text("Cancel", color = RemoteColors.TextMuted)
                    }
                }
            )
        }
        is UpdateUiState.UpToDate -> {
            AlertDialog(
                onDismissRequest = { AppUpdater.dismiss() },
                containerColor = RemoteColors.CardDark,
                titleContentColor = RemoteColors.TextPrimary,
                title = { Text("Up to Date", fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        "Universal Remote ${state.installedVersion} is already the latest version.",
                        color = RemoteColors.TextMuted,
                        fontSize = 13.sp
                    )
                },
                confirmButton = {
                    TextButton(onClick = { AppUpdater.dismiss() }) {
                        Text("OK", color = RemoteColors.GradEnd)
                    }
                }
            )
        }
        is UpdateUiState.Error -> {
            AlertDialog(
                onDismissRequest = { AppUpdater.dismiss() },
                containerColor = RemoteColors.CardDark,
                titleContentColor = RemoteColors.TextPrimary,
                title = { Text("Update Check Failed", fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        state.message,
                        color = RemoteColors.TextMuted,
                        fontSize = 13.sp
                    )
                },
                confirmButton = {
                    TextButton(onClick = { AppUpdater.dismiss() }) {
                        Text("OK", color = RemoteColors.GradEnd)
                    }
                }
            )
        }
    }
}
