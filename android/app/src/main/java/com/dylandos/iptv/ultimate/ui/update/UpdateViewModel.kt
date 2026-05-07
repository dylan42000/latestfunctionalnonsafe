package com.dylandos.iptv.ultimate.ui.update

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dylandos.iptv.ultimate.data.model.UpdateInfo
import com.dylandos.iptv.ultimate.data.network.UpdateChecker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import javax.inject.Inject

/**
 * DYLANDOS IPTV — OTA Update ViewModel
 *
 * Called from MainActivity on launch.  Manages the full update lifecycle:
 *   CHECK → AVAILABLE → DOWNLOADING (with progress) → INSTALL
 *
 * Update flow:
 *   1. App starts → checkForUpdate() runs in background
 *   2. If remote versionCode > local → UpdateState.AVAILABLE shown to user
 *   3. User taps "Update Now" → APK downloaded via DownloadManager
 *   4. Progress tracked via polling loop
 *   5. On completion → Android package installer launched
 */
sealed interface UpdateState {
    object Idle       : UpdateState
    object Checking   : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val info: UpdateInfo, val progressPct: Int) : UpdateState
    data class ReadyToInstall(val info: UpdateInfo, val localUri: Uri) : UpdateState
    data class Error(val message: String) : UpdateState
}

@HiltViewModel
class UpdateViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val updateChecker: UpdateChecker
) : ViewModel() {

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var downloadId: Long = -1L
    private var downloadReceiver: BroadcastReceiver? = null
    private var lastCheckElapsedMs: Long = 0L

    companion object {
        private const val CHECK_COOLDOWN_MS = 15 * 60 * 1000L
    }

    /** Called from MainActivity on start/resume — runs a silent background check. */
    fun checkOnLaunch(force: Boolean = false) {
        if (_state.value is UpdateState.Checking || _state.value is UpdateState.Downloading) return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastCheckElapsedMs < CHECK_COOLDOWN_MS) return
        lastCheckElapsedMs = now

        viewModelScope.launch {
            _state.value = UpdateState.Checking
            val info = updateChecker.checkForUpdate()
            _state.value = if (info != null) {
                UpdateState.Available(info)
            } else {
                UpdateState.Idle
            }
        }
    }

    fun checkNow() = checkOnLaunch(force = true)

    /** User tapped "Update Now" — start the APK download. */
    fun startDownload(info: UpdateInfo) {
        unregisterReceiver()
        _state.value = UpdateState.Downloading(info, 0)
        downloadId = updateChecker.enqueueDownload(context, info.apkUrl, info.versionName)
        registerCompletionReceiver(info)
        // Poll progress every second until done
        viewModelScope.launch {
            while (_state.value is UpdateState.Downloading) {
                delay(1000)
                val snapshot = updateChecker.queryDownload(context, downloadId)
                if (snapshot != null) {
                    val pct = if (snapshot.totalBytes > 0) {
                        ((snapshot.downloadedBytes * 100L) / snapshot.totalBytes).toInt().coerceIn(0, 100)
                    } else {
                        0
                    }
                    when (snapshot.status) {
                        DownloadManager.STATUS_FAILED -> {
                            _state.value = UpdateState.Error("Download failed. Check your connection.")
                            unregisterReceiver()
                        }
                        DownloadManager.STATUS_SUCCESSFUL -> {
                            // Receiver will handle this — just update progress to 100
                            _state.value = (_state.value as? UpdateState.Downloading)?.copy(progressPct = 100)
                                ?: _state.value
                        }
                        else -> {
                            _state.value = UpdateState.Downloading(info, pct)
                        }
                    }
                }
            }
        }
    }

    /** User dismissed the update dialog. */
    fun dismiss() {
        _state.value = UpdateState.Idle
    }

    /** Trigger the system installer for the downloaded APK. */
    fun installApk(context: Context, uri: Uri) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                val permissionIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(permissionIntent)
                _state.value = UpdateState.Error(
                    "Allow 'Install unknown apps' for DYLANDOS IPTV, then tap Install Now again."
                )
                return
            }

            val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                data = uri
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            Timber.e(e, "Failed to launch installer")
            _state.value = UpdateState.Error("Could not launch installer: ${e.message}")
        }
    }

    private fun registerCompletionReceiver(info: UpdateInfo) {
        downloadReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1)
                if (id != downloadId) return
                val uri = updateChecker.getDownloadUri(context, downloadId)
                if (uri != null) {
                    // Convert DownloadManager content:// URI to FileProvider URI for install
                    val apkFile = getDownloadedFile(info.versionName)
                    if (apkFile != null && !verifySha256IfProvided(apkFile, info.sha256)) {
                        _state.value = UpdateState.Error("Downloaded APK failed integrity check. Please retry update.")
                        unregisterReceiver()
                        return
                    }
                    val fileUri = if (apkFile != null) {
                        FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            apkFile
                        )
                    } else uri
                    _state.value = UpdateState.ReadyToInstall(info, fileUri)
                } else {
                    _state.value = UpdateState.Error("Download completed but file not found.")
                }
                unregisterReceiver()
            }
        }
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(downloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(downloadReceiver, filter)
        }
    }

    private fun getDownloadedFile(versionName: String): File? {
        val dir = context.getExternalFilesDir("Downloads") ?: return null
        val safeVersionName = versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val file = File(dir, "dylandos-iptv-${safeVersionName}.apk")
        return if (file.exists()) file else null
    }

    private fun verifySha256IfProvided(file: File, expectedSha256: String?): Boolean {
        if (expectedSha256.isNullOrBlank()) return true
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            val matches = actual.equals(expectedSha256.trim(), ignoreCase = true)
            if (!matches) {
                Timber.e("OTA checksum mismatch: expected=%s actual=%s", expectedSha256, actual)
            }
            matches
        } catch (e: Exception) {
            Timber.e(e, "Failed to verify OTA checksum")
            false
        }
    }

    private fun unregisterReceiver() {
        downloadReceiver?.let {
            try { context.unregisterReceiver(it) } catch (_: Exception) {}
            downloadReceiver = null
        }
    }

    override fun onCleared() {
        super.onCleared()
        unregisterReceiver()
    }
}
