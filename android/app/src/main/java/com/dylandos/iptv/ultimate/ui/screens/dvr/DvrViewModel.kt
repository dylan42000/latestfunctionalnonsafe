package com.dylandos.iptv.ultimate.ui.screens.dvr

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dylandos.iptv.ultimate.data.model.AccountSerializer
import com.dylandos.iptv.ultimate.data.model.SavedAccount
import com.dylandos.iptv.ultimate.DylandosApp
import com.dylandos.iptv.ultimate.data.network.XtreamRepository
import com.dylandos.iptv.ultimate.ui.screens.settings.SettingsViewModel
import com.dylandos.iptv.ultimate.ui.screens.settings.dataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import com.dylandos.iptv.ultimate.data.repository.DvrRecordingRepository
import timber.log.Timber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.inject.Inject

/**
 * DYLANDOS IPTV ULTIMATE — DVR ViewModel
 *
 * Manages recording state in memory + delegates start/stop to DvrForegroundService.
 * Recordings are held in a MutableList for the current session.
 * A future version will persist them in Room via a RecordingEntity + DAO.
 */
data class ScheduledRecording(
    val id: String = UUID.randomUUID().toString(),
    val channelName: String,
    val channelId: Int,
    val streamUrl: String,
    val programTitle: String,
    val scheduledStartMs: Long,
    val scheduledEndMs: Long,
    val preBufferMs: Long = 2 * 60_000L,
    val postBufferMs: Long = 5 * 60_000L
) {
    fun formattedTime(): String {
        val fmt = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
        return "${fmt.format(Date(scheduledStartMs))} – ${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(scheduledEndMs))}"
    }
}

data class DvrRecording(
    val id: String = UUID.randomUUID().toString(),
    val channelName: String,
    val channelId: Int,
    val streamUrl: String,
    val startTimeMs: Long = System.currentTimeMillis(),
    val stopTimeMs: Long? = null,           // null = still active
    val filePath: String = "",             // populated when recording completes
    val fileSizeBytes: Long = 0L,
    val isActive: Boolean = true
) {
    val durationMs: Long get() = (stopTimeMs ?: System.currentTimeMillis()) - startTimeMs

    fun formattedDuration(): String {
        val totalSeconds = durationMs / 1000
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return if (h > 0) "%dh %02dm" .format(h, m) else "%dm %02ds".format(m, s)
    }

    fun formattedDate(): String =
        SimpleDateFormat("MMM d, yyyy  HH:mm", Locale.getDefault()).format(Date(startTimeMs))

    fun formattedSize(): String = when {
        fileSizeBytes < 1024 * 1024 -> "< 1 MB"
        fileSizeBytes < 1024 * 1024 * 1024 -> "%.1f MB".format(fileSizeBytes / 1_048_576.0)
        else -> "%.2f GB".format(fileSizeBytes / 1_073_741_824.0)
    }
}

data class DvrUiState(
    val scheduledRecordings: List<ScheduledRecording> = emptyList(),
    val activeRecordings: List<DvrRecording> = emptyList(),
    val completedRecordings: List<DvrRecording> = emptyList(),
    val recordingAccounts: List<SavedAccount> = emptyList(),
    val activeRecordingAccountId: String = "",
    val isStorageGranted: Boolean = false,
    val storagePath: String? = null,        // OTG/SAF tree URI string
    val statusMessage: String? = null,
    /** Non-null when storage is critically low (≤500MB or ≤10% free). */
    val storageWarning: String? = null
)

@HiltViewModel
class DvrViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val xtreamRepository: XtreamRepository,
    /** Application-scoped repository — survives ViewModel recreation on navigation. */
    private val dvrRepo: DvrRecordingRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(DvrUiState())
    val uiState: StateFlow<DvrUiState> = _uiState.asStateFlow()

    init {
        // Mirror repo state into our UI state whenever recordings change
        dvrRepo.recordingsFlow.onEach { rebuildState() }.launchIn(viewModelScope)
        dvrRepo.scheduledFlow.onEach  { rebuildState() }.launchIn(viewModelScope)
        // Populate immediately from existing repo data
        rebuildState()
        // Observe the same DataStore key as Settings — stays in sync when the user changes folder there
        context.dataStore.data
            .map { prefs -> prefs[DVR_STORAGE_PATH_KEY] }
            .distinctUntilChanged()
            .onEach { path -> applyPersistedStoragePathFromStore(path) }
            .launchIn(viewModelScope)
        // Keep DVR-capable saved accounts in sync for per-recording account selection.
        context.dataStore.data
            .map { prefs ->
                val all = AccountSerializer.fromJson(
                    prefs[SettingsViewModel.KEY_SAVED_ACCOUNTS] ?: "[]"
                )
                val dvrCapable = all.filter { it.accountType == "both" || it.accountType == "dvr" }
                val activeId = prefs[SettingsViewModel.KEY_ACTIVE_ACCOUNT_ID] ?: ""
                dvrCapable to activeId
            }
            .distinctUntilChanged()
            .onEach { (accounts, activeId) ->
                _uiState.value = _uiState.value.copy(
                    recordingAccounts = accounts,
                    activeRecordingAccountId = activeId
                )
            }
            .launchIn(viewModelScope)
    }

    private fun applyPersistedStoragePathFromStore(path: String?) {
        try {
            when {
                path.isNullOrBlank() -> {
                    _uiState.value = _uiState.value.copy(storagePath = null, isStorageGranted = false)
                }
                hasPersistedWritePermission(path) -> {
                    _uiState.value = _uiState.value.copy(storagePath = path, isStorageGranted = true)
                    Timber.i("DVR: storage path active: $path")
                }
                else -> {
                    viewModelScope.launch {
                        runCatching { context.dataStore.edit { it.remove(DVR_STORAGE_PATH_KEY) } }
                    }
                    _uiState.value = _uiState.value.copy(storagePath = null, isStorageGranted = false)
                    Timber.w("DVR: SAF permission missing for stored URI, cleared")
                }
            }
        } catch (e: Exception) {
            Timber.w(e, "DVR: could not apply storage path from store")
        }
    }

    private fun rebuildState() {
        _uiState.value = _uiState.value.copy(
            scheduledRecordings  = dvrRepo.getScheduledRecordings(),
            activeRecordings    = dvrRepo.getActiveRecordings(),
            completedRecordings = dvrRepo.getCompletedRecordings()
        )
    }

    /**
     * Schedule a future recording for a guide program.
     * Uses AlarmManager to trigger RecordingService at (startTimeMs - preBufferMs).
     */
    fun scheduleRecording(
        channelName: String,
        channelId: Int,
        streamUrl: String,
        programTitle: String,
        startTimeMs: Long,
        endTimeMs: Long,
        preBufferMinutes: Int = 2,
        postBufferMinutes: Int = 5
    ) {
        val rec = ScheduledRecording(
            channelName = channelName,
            channelId = channelId,
            streamUrl = streamUrl,
            programTitle = programTitle,
            scheduledStartMs = startTimeMs,
            scheduledEndMs = endTimeMs,
            preBufferMs = preBufferMinutes * 60_000L,
            postBufferMs = postBufferMinutes * 60_000L
        )
        dvrRepo.addScheduled(rec)

        // Fire AlarmManager at (start - preBuffer)
        val triggerAtMs = (startTimeMs - rec.preBufferMs).coerceAtLeast(System.currentTimeMillis() + 1000)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return

        val intent = Intent(context, com.dylandos.iptv.ultimate.service.RecordingService::class.java).apply {
            action = com.dylandos.iptv.ultimate.service.RecordingService.ACTION_START
            putExtra(com.dylandos.iptv.ultimate.service.RecordingService.EXTRA_CHANNEL_NAME, channelName)
            putExtra(com.dylandos.iptv.ultimate.service.RecordingService.EXTRA_STREAM_URL, streamUrl)
            putExtra(com.dylandos.iptv.ultimate.service.RecordingService.EXTRA_RECORDING_ID, rec.id)
            _uiState.value.storagePath?.let { path ->
                putExtra(com.dylandos.iptv.ultimate.service.RecordingService.EXTRA_STORAGE_URI, path)
            }
            val providerHost = xtreamRepository.serverUrl
                .removePrefix("https://").removePrefix("http://")
                .substringBefore(":").substringBefore("/")
                .takeIf { it.isNotBlank() }
            if (providerHost != null) {
                putExtra(com.dylandos.iptv.ultimate.service.RecordingService.EXTRA_PROVIDER_NAME, providerHost)
            }
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pi = PendingIntent.getService(context, rec.id.hashCode(), intent, flags)

        try {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            _uiState.value = _uiState.value.copy(statusMessage = "Scheduled: $programTitle on $channelName")
            Timber.i("DVR: scheduled recording '$programTitle' on '$channelName' at ${Date(triggerAtMs)}")
        } catch (e: SecurityException) {
            alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            Timber.w("DVR: using inexact alarm (no SCHEDULE_EXACT_ALARM permission)")
            _uiState.value = _uiState.value.copy(statusMessage = "Scheduled (approx): $programTitle on $channelName")
        }
    }

    fun cancelScheduled(id: String) {
        val rec = dvrRepo.getScheduledRecordings().find { it.id == id } ?: return
        dvrRepo.removeScheduled(id)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, com.dylandos.iptv.ultimate.service.RecordingService::class.java)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pi = PendingIntent.getService(context, rec.id.hashCode(), intent, flags)
        alarmManager.cancel(pi)
        _uiState.value = _uiState.value.copy(statusMessage = "Scheduled recording cancelled")
    }

    /** Convenience overload: builds the live stream URL from XtreamRepository. */
    fun scheduleRecordingByChannelId(
        channelName: String,
        channelId: Int,
        programTitle: String,
        startTimeMs: Long,
        endTimeMs: Long
    ) {
        val streamUrl = xtreamRepository.getLiveStreamUrl(channelId, "ts")
        scheduleRecording(channelName, channelId, streamUrl, programTitle, startTimeMs, endTimeMs)
    }

    /**
     * Called by the UI after the user selects an OTG/SAF folder.
     * Takes a persistable URI permission so the OTG folder is accessible after app restart.
     * Persists the URI to DataStore so it survives app kill/restart.
     */
    fun setStoragePath(treeUri: String) {
        _uiState.value = _uiState.value.copy(storagePath = treeUri, isStorageGranted = true)
        Timber.i("DVR storage set: $treeUri")
        // Persist read+write URI permission — required so the OTG folder survives app restart.
        // Without this call, the SAF content:// URI throws SecurityException on next launch.
        try {
            val uri   = android.net.Uri.parse(treeUri)
            val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
            Timber.i("DVR: persistable URI permission granted for $treeUri")
        } catch (e: Exception) {
            Timber.w("DVR: takePersistableUriPermission failed (non-fatal): ${e.message}")
        }
        viewModelScope.launch {
            try {
                context.dataStore.edit { prefs ->
                    prefs[DVR_STORAGE_PATH_KEY] = treeUri
                }
            } catch (e: Exception) {
                Timber.w("DVR: failed to persist storage path: ${e.message}")
            }
        }
    }

    /** Called by the file-size polling loop in RecordingService. */
    fun updateFileSizeForActive(recordingId: String, bytes: Long) {
        dvrRepo.updateFileSizeBytes(recordingId, bytes)
    }

    /**
     * Convenience function for the Guide screen record button.
     */
    fun recordLiveChannel(channelName: String, streamId: Int, accountId: String? = null) {
        if (!xtreamRepository.isConnected) {
            _uiState.value = _uiState.value.copy(statusMessage = "Not connected — cannot record")
            return
        }
        val selectedAccount = resolveRecordingAccount(accountId)
        val url = if (selectedAccount != null) {
            buildLiveStreamUrlForAccount(selectedAccount, streamId)
        } else {
            // fallback to currently connected account
            xtreamRepository.getLiveStreamUrl(streamId, "ts")
        }
        startRecording(
            channelName = channelName,
            channelId = streamId,
            streamUrl = url,
            providerName = selectedAccount?.serverUrl
                ?.removePrefix("https://")
                ?.removePrefix("http://")
                ?.substringBefore(":")
                ?.substringBefore("/")
                ?.takeIf { it.isNotBlank() }
        )
    }

    private fun resolveRecordingAccount(accountId: String?): SavedAccount? {
        val accounts = _uiState.value.recordingAccounts
        if (accounts.isEmpty()) return null
        accountId?.let { explicit ->
            val match = accounts.firstOrNull { it.id == explicit }
            if (match != null) return match
        }
        val activeId = _uiState.value.activeRecordingAccountId
        return accounts.firstOrNull { it.id == activeId } ?: accounts.firstOrNull()
    }

    private fun buildLiveStreamUrlForAccount(account: SavedAccount, streamId: Int): String {
        val base = account.serverUrl.trimEnd('/')
        return "$base/live/${account.username}/${account.password}/$streamId.ts"
    }

    /**
     * Start recording a channel.
     * Sends an Intent to RecordingService (foreground service with LibVLC :sout).
     * Enforces MAX_CONCURRENT_RECORDINGS (3) at ViewModel level for UI feedback.
     * Returns the recording ID so callers can stop the recording later.
     */
    fun startRecording(
        channelName: String,
        channelId: Int,
        streamUrl: String,
        providerName: String? = null
    ): String {
        if (dvrRepo.activeCount() >= 3) {
            _uiState.value = _uiState.value.copy(statusMessage = "Max 3 simultaneous recordings reached")
            return ""
        }

        // ── Storage quota check — warn if critically low, still allow recording ──
        checkStorageQuota()

        val rec = DvrRecording(
            channelName = channelName,
            channelId = channelId,
            streamUrl = streamUrl
        )
        dvrRepo.addRecording(rec)

        // Fire intent to RecordingService — include storage URI for OTG/SAF writes
        val intent = Intent(context, com.dylandos.iptv.ultimate.service.RecordingService::class.java).apply {
            action = com.dylandos.iptv.ultimate.service.RecordingService.ACTION_START
            putExtra(com.dylandos.iptv.ultimate.service.RecordingService.EXTRA_RECORDING_ID, rec.id)
            putExtra(com.dylandos.iptv.ultimate.service.RecordingService.EXTRA_STREAM_URL, streamUrl)
            putExtra(com.dylandos.iptv.ultimate.service.RecordingService.EXTRA_CHANNEL_NAME, channelName)
            _uiState.value.storagePath?.let { path ->
                putExtra(com.dylandos.iptv.ultimate.service.RecordingService.EXTRA_STORAGE_URI, path)
            }
            // Provider subfolder: strip protocol/port from serverUrl → hostname only
            val providerHost = providerName ?: xtreamRepository.serverUrl
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore(":")
                .substringBefore("/")
                .takeIf { it.isNotBlank() }
            if (providerHost != null) {
                putExtra(com.dylandos.iptv.ultimate.service.RecordingService.EXTRA_PROVIDER_NAME, providerHost)
            }
        }
        try {
            context.startForegroundService(intent)
            Timber.i("DVR: started recording '${channelName}' id=${rec.id}")
        } catch (e: Exception) {
            Timber.e(e, "DVR: failed to start RecordingService")
            dvrRepo.deleteRecording(rec.id)
            _uiState.value = _uiState.value.copy(
                statusMessage = "Recording failed to start: ${e.message ?: "service error"}"
            )
            return ""
        }

        _uiState.value = _uiState.value.copy(statusMessage = "Recording started: $channelName")
        return rec.id
    }

    /**
     * Stop an active recording by ID.
     */
    fun stopRecording(recordingId: String) {
        val stopped = dvrRepo.stopRecording(recordingId)
        if (!stopped) return

        // Notify RecordingService
        val intent = Intent(context, com.dylandos.iptv.ultimate.service.RecordingService::class.java).apply {
            action = com.dylandos.iptv.ultimate.service.RecordingService.ACTION_STOP
            putExtra(com.dylandos.iptv.ultimate.service.RecordingService.EXTRA_RECORDING_ID, recordingId)
        }
        try {
            context.startService(intent)
        } catch (e: Exception) {
            Timber.w("DVR: could not send STOP to RecordingService: ${e.message}")
        }

        _uiState.value = _uiState.value.copy(statusMessage = "Recording stopped")
    }

    /**
     * Delete a completed recording from the list.
     * In production also delete the file via SAF DocumentFile.
     */
    fun deleteRecording(recordingId: String) {
        dvrRepo.deleteRecording(recordingId)
        _uiState.value = _uiState.value.copy(statusMessage = "Recording deleted")
    }

    fun clearStatus() {
        _uiState.value = _uiState.value.copy(statusMessage = null, storageWarning = null)
    }

    // ── Storage Quota ─────────────────────────────────────────────────────────

    /**
     * Check available storage before starting a recording.
     * Warns (via [DvrUiState.storageWarning] and a system notification) when:
     *   - Free space < 500 MB, OR
     *   - Free space < 10% of total capacity
     * Recording is NOT blocked — the user is warned and can decide.
     */
    fun checkStorageQuota() {
        try {
            val dir     = context.getExternalFilesDir(null) ?: return
            val statFs  = StatFs(dir.absolutePath)
            val free    = statFs.availableBlocksLong * statFs.blockSizeLong
            val total   = statFs.blockCountLong * statFs.blockSizeLong
            val freePct = if (total > 0) (free * 100 / total).toInt() else 100
            val lowMb   = free < 500 * 1024 * 1024     // < 500 MB
            val lowPct  = freePct < 10                  // < 10% free
            if (lowMb || lowPct) {
                val freeMb  = free / 1_048_576
                val warning = "⚠️ Low storage: ${freeMb}MB (${freePct}% free). Recording may fail!"
                Timber.w("DVR: $warning")
                _uiState.value = _uiState.value.copy(storageWarning = warning)
                postLowStorageNotification(freeMb, freePct)
            } else {
                _uiState.value = _uiState.value.copy(storageWarning = null)
            }
        } catch (e: Exception) {
            Timber.w("DVR: storage check failed: ${e.message}")
        }
    }

    private fun postLowStorageNotification(freeMb: Long, freePct: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val notification = NotificationCompat.Builder(context, DylandosApp.CHANNEL_RECORDING)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("DVR Storage Warning")
            .setContentText("Only ${freeMb}MB (${freePct}%) free. Recording may fail at capacity.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        nm.notify(DVR_STORAGE_NOTIF_ID, notification)
    }

    companion object {
        private const val DVR_STORAGE_NOTIF_ID = 9901
        /** DataStore key — stores the OTG/SAF tree URI string across app restarts. */
        val DVR_STORAGE_PATH_KEY = stringPreferencesKey("dvr_storage_path")
    }

    /**
     * Fire TV / some OEMs: [PersistedUriPermission.uri] may not [equals] the string we saved
     * (normalization, tree document id). Trust [DocumentFile.fromTreeUri] canWrite, then
     * fall back to relaxed persisted-uri matching — avoids clearing a valid USB folder.
     */
    private fun hasPersistedWritePermission(path: String): Boolean {
        val uri = runCatching { android.net.Uri.parse(path) }.getOrNull() ?: return false
        val cr = context.contentResolver
        val a = uri.toString().trimEnd('/')
        val fromPersisted = cr.persistedUriPermissions.any { perm ->
            if (!perm.isWritePermission) return@any false
            val p = perm.uri.toString().trimEnd('/')
            p == a || p.startsWith(a) || a.startsWith(p)
        }
        if (fromPersisted) return true
        return runCatching {
            val tree = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, uri)
            tree != null && tree.canWrite()
        }.getOrDefault(false)
    }
}
