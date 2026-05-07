package com.dylandos.iptv.ultimate.service

import android.app.*
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import androidx.documentfile.provider.DocumentFile
import com.dylandos.iptv.ultimate.data.repository.DvrRecordingRepository
import com.dylandos.iptv.ultimate.data.util.StorageDetector
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import javax.inject.Inject

/**
 * DYLANDOS IPTV ULTIMATE — DVR Recording Service
 *
 * Foreground service supporting two recording backends:
 *
 *   LibVLC :sout (stream-copy) — used for all DIRECT recordings.
 *     :sout=#std{access=file,mux=ts,dst=<path>} writes MPEG-TS with no re-encoding
 *     (equivalent to ffmpeg -c copy). Output path resolved via resolveOutputFile():
 *       1. OTG/USB via StorageDetector.findOtgPath()  [No SAF needed!]
 *       2. Primary external getExternalFilesDir(DVR)
 *       3. Internal filesDir/DVR  (Firestick last resort)
 *
 *   LibVLC TEE mode — used when the player is ALREADY streaming the same URL.
 *     Piggy-backs on the existing connection via PlayerRecordingBridge to avoid
 *     opening a duplicate stream (kills single-connection servers).
 *
 * Supports up to 3 simultaneous recordings (slots 1-3).
 *
 * Actions:
 *   START_RECORDING  — extras: recording_id, stream_url, channel_name, slot (1-3)
 *   STOP_RECORDING   — extras: recording_id
 *   STOP_ALL         — stops all active recordings and the service
 */
@AndroidEntryPoint
class RecordingService : Service() {

    @Inject lateinit var dvrRepo: DvrRecordingRepository

    companion object {
        // Must match DylandosApp.CHANNEL_RECORDING — foreground service requires exact ID match on API 26+
        const val CHANNEL_ID       = "recording_channel"
        const val NOTIFICATION_ID  = 9001

        const val ACTION_START     = "START_RECORDING"
        const val ACTION_STOP      = "STOP_RECORDING"
        const val ACTION_STOP_ALL  = "STOP_ALL"

        const val EXTRA_RECORDING_ID  = "recording_id"
        const val EXTRA_STREAM_URL    = "stream_url"
        const val EXTRA_CHANNEL_NAME  = "channel_name"
        const val EXTRA_STORAGE_URI   = "storage_uri"
        const val EXTRA_SLOT          = "slot"           // 1, 2, or 3
        const val EXTRA_PROVIDER_NAME = "provider_name" // server hostname — used for per-provider subfolders

        const val MAX_CONCURRENT_RECORDINGS = 3
    }

    // Each slot holds a LibVLC instance + MediaPlayer for one recording.
    // In TEE mode (isTeeMode=true) the player itself owns the VLC instance, so
    // libVLC and mediaPlayer are null — the slot tracks metadata + file only.
    private data class RecordingSlot(
        val recordingId: String,
        val channelName: String,
        val startTimeMs: Long,
        val outputPath: String,          // absolute file path (OTG or internal)
        val permanentUri: String,        // same as outputPath for non-SAF recordings
        val libVLC: LibVLC?,
        val mediaPlayer: MediaPlayer?,
        val pfd: ParcelFileDescriptor? = null,   // kept for SAF TEE compat
        val sizeJob: Job? = null,                // coroutine polling file size every 30s
        val isTeeMode: Boolean = false,          // true = player owns the VLC + :sout
        val streamUrl: String = ""               // original stream URL (used by stale watchdog to restart)
    )

    private val slots = mutableMapOf<String, RecordingSlot>()  // recordingId → slot
    /** Service-scoped coroutine scope — cancelled in onDestroy() to prevent leaks. */
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val id           = intent.getStringExtra(EXTRA_RECORDING_ID) ?: return START_NOT_STICKY
                val url          = intent.getStringExtra(EXTRA_STREAM_URL)   ?: return START_NOT_STICKY
                val channelName  = intent.getStringExtra(EXTRA_CHANNEL_NAME) ?: "Channel"
                val storageUri   = intent.getStringExtra(EXTRA_STORAGE_URI)  // nullable — OTG/SAF path
                val providerName = intent.getStringExtra(EXTRA_PROVIDER_NAME)  // nullable — server hostname

                if (slots.size >= MAX_CONCURRENT_RECORDINGS) {
                    Timber.w("DVR: max $MAX_CONCURRENT_RECORDINGS concurrent recordings reached, ignoring $id")
                    return START_NOT_STICKY
                }

                startForeground(NOTIFICATION_ID, buildNotification())
                doStartRecording(id, url, channelName, storageUri, providerName)
            }

            ACTION_STOP -> {
                val id = intent.getStringExtra(EXTRA_RECORDING_ID) ?: return START_NOT_STICKY
                doStopRecording(id)
                if (slots.isEmpty()) stopSelf()
            }

            ACTION_STOP_ALL -> {
                doStopAll()
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        doStopAll()
        serviceScope.cancel()   // cancel all size-polling coroutines
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ── Recording logic ───────────────────────────────────────────────────────

    private fun doStartRecording(id: String, url: String, channelName: String, storageUriString: String?, providerName: String? = null) {
        try {
            // Resolve the best available output directory using the 4-tier priority chain.
            // resolveOutputFile() uses StorageDetector.findOtgPath() first — this is the
            // Firestick OTG Fix: bypasses the broken FireOS SAF picker entirely.
            val outputDir = resolveOutputFile(channelName, storageUriString, providerName)
            if (outputDir == null) {
                Timber.e("DVR: could not resolve any output path — aborting recording $id")
                dvrRepo.updateFilePath(id, "")
                return
            }

            // Sanitize filename
            val safe = channelName.replace(Regex("[^A-Za-z0-9_\\-]"), "_").take(40)
            val date = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val fileName = "${safe}_${date}.ts"
            val outputAbsPath = "${outputDir.absolutePath}/$fileName"

            // Require at least 500 MB free before starting
            val freeBytes = outputDir.freeSpace
            if (freeBytes < 500L * 1024L * 1024L) {
                Timber.e("DVR: insufficient storage — ${freeBytes / 1024 / 1024}MB free on ${outputDir.absolutePath}")
                dvrRepo.updateFilePath(id, "")
                return
            }

            Timber.i("DVR START: $channelName → $outputAbsPath  (freeGB=${"%.2f".format(freeBytes / 1_073_741_824f)})")
            dvrRepo.updateFilePath(id, outputAbsPath)

            // ── TEE check: if PlayerScreen is already streaming this URL, piggy-back on
            // its existing connection instead of opening a second one.
            if (PlayerRecordingBridge.isPlayingUrl(url)) {
                Timber.i("DVR TEE: $channelName — player already streaming, requesting #duplicate")
                PlayerRecordingBridge.postTeeRequest(
                    PlayerRecordingBridge.TeeRequest(
                        recordingId = id,
                        outputPath  = outputAbsPath,
                        pfd         = null
                    )
                )
                slots[id] = RecordingSlot(
                    recordingId  = id,
                    channelName  = channelName,
                    startTimeMs  = System.currentTimeMillis(),
                    outputPath   = outputAbsPath,
                    permanentUri = outputAbsPath,
                    libVLC       = null,
                    mediaPlayer  = null,
                    sizeJob      = startSizePolling(id, outputAbsPath),
                    isTeeMode    = true,
                    streamUrl    = url
                )
                serviceScope.launch {
                    while (isActive && slots.containsKey(id)) {
                        delay(3_000L)
                        if (!slots.containsKey(id)) break
                        if (PlayerRecordingBridge.currentPlaybackUrl == null) {
                            // Player exited while TEE recording was active.
                            // Instead of stopping the recording, promote it to a DIRECT
                            // LibVLC :sout recording so it continues in the background.
                            val teeSlot = slots[id] ?: break
                            Timber.i("DVR TEE watchdog: player exited — promoting $id to DIRECT mode")
                            promoteTeeToDirect(id, teeSlot, url)
                            break
                        }
                    }
                }
                updateNotification()
                return
            }

            // ── DIRECT recording via LibVLC :sout (stream-copy, no re-encode) ──────────
            // :sout=#std{access=file,mux=ts} writes MPEG-TS — equivalent to ffmpeg -c copy.
            // No "display" sink — this is a headless background service (no video surface).
            val vlc = LibVLC(this, arrayListOf(
                "--network-caching=3000",
                "--live-caching=3000",
                "--clock-jitter=0",
                "--clock-synchro=0",
                "--no-drop-late-frames",
                "--aout=android_audiotrack",
                "--no-stats"
            ))

            val mp = MediaPlayer(vlc)

            val media = Media(vlc, Uri.parse(url)).apply {
                addOption(":network-caching=3000")
                addOption(":live-caching=3000")
                addOption(":clock-jitter=0")
                addOption(":clock-synchro=0")
                addOption(":sout=#std{access=file,mux=ts,dst=$outputAbsPath}")
                addOption(":sout-keep")
            }

            mp.media = media
            media.release()
            mp.play()

            slots[id] = RecordingSlot(
                recordingId  = id,
                channelName  = channelName,
                startTimeMs  = System.currentTimeMillis(),
                outputPath   = outputAbsPath,
                permanentUri = outputAbsPath,
                libVLC       = vlc,
                mediaPlayer  = mp,
                sizeJob      = startSizePolling(id, outputAbsPath),
                streamUrl    = url
            )

            // Start stale watchdog — restarts recording if file stops growing for 60 s
            startStaleWatchdog(id)

            updateNotification()
            Timber.i("DVR: LibVLC :sout recording started, active slots = ${slots.size}")

        } catch (e: Exception) {
            Timber.e(e, "DVR: failed to start recording for $channelName")
        }
    }

    private fun doStopRecording(id: String) {
        val slot = slots.remove(id) ?: return
        slot.sizeJob?.cancel()   // stop the 30s polling loop
        stopStaleWatchdog(id)    // cancel stale watchdog

        when {
            slot.isTeeMode -> {
                // TEE mode: PlayerScreen owns VLC. Signal it to reload without :sout.
                PlayerRecordingBridge.postTeeStop(id)
                slot.pfd?.let { pfd ->
                    try { pfd.close() } catch (e: Exception) { Timber.w(e, "DVR TEE: error closing SAF pfd") }
                }
                Timber.i("DVR TEE STOP: ${slot.channelName}")
            }
            else -> {
                // Direct LibVLC :sout recording
                try {
                    slot.mediaPlayer?.stop()
                    slot.mediaPlayer?.release()
                    slot.libVLC?.release()
                    slot.pfd?.let { pfd ->
                        try { pfd.close() } catch (e: Exception) { Timber.w(e, "DVR: error closing pfd") }
                    }
                    Timber.i("DVR VLC STOP: ${slot.channelName}, file: ${slot.outputPath}")
                } catch (e: Exception) {
                    Timber.e(e, "DVR: error stopping slot $id")
                }
            }
        }
        if (slots.isNotEmpty()) updateNotification()
    }

    private fun doStopAll() {
        slots.keys.toList().forEach { doStopRecording(it) }
    }

    /**
     * Promotes a TEE-mode recording slot to a fully independent DIRECT LibVLC recording.
     * Called by the TEE watchdog when it detects the player has exited.
     *
     * The TEE recording's :sout chain was owned by the player's MediaPlayer; once the
     * player calls mp.stop() the chain halts. This method opens a fresh LibVLC instance
     * inside RecordingService so the recording continues uninterrupted in the background,
     * writing a new segment file (suffix _cont.ts).
     *
     * Up to 3 simultaneous recordings (including the promoted slot) remain supported.
     */
    private fun promoteTeeToDirect(id: String, slot: RecordingSlot, streamUrl: String) {
        try {
            slot.sizeJob?.cancel()
            // Derive a continuation filename alongside the original segment
            val outputDir = java.io.File(slot.outputPath).parentFile
            if (outputDir == null || (!outputDir.exists() && !outputDir.mkdirs())) {
                Timber.e("DVR promote: cannot access output dir for $id — stopping")
                slots.remove(id)
                dvrRepo.updateFilePath(id, slot.outputPath)
                dvrRepo.stopRecording(id)
                if (slots.isEmpty()) stopSelf()
                return
            }
            val safe    = slot.channelName.replace(Regex("[^A-Za-z0-9_\\-]"), "_").take(40)
            val stamp   = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val newPath = "${outputDir.absolutePath}/${safe}_${stamp}_cont.ts"

            // Start a new headless LibVLC :sout recording — no display sink needed
            val vlc = LibVLC(this, arrayListOf(
                "--network-caching=3000",
                "--live-caching=3000",
                "--clock-jitter=0",
                "--clock-synchro=0",
                "--no-drop-late-frames",
                "--aout=android_audiotrack",
                "--no-stats"
            ))
            val mp    = MediaPlayer(vlc)
            val media = Media(vlc, Uri.parse(streamUrl)).apply {
                addOption(":network-caching=3000")
                addOption(":live-caching=3000")
                addOption(":sout=#std{access=file,mux=ts,dst=$newPath}")
                addOption(":sout-keep")
            }
            mp.media = media
            media.release()
            mp.play()

            // Replace the dead TEE slot with the new DIRECT slot
            slots[id] = slot.copy(
                outputPath   = newPath,
                permanentUri = newPath,
                libVLC       = vlc,
                mediaPlayer  = mp,
                sizeJob      = startSizePolling(id, newPath),
                isTeeMode    = false
            )
            dvrRepo.updateFilePath(id, newPath)
            updateNotification()
            Timber.i("DVR promoted TEE→DIRECT for '${ slot.channelName }': $newPath")
        } catch (e: Exception) {
            Timber.e(e, "DVR: promoteTeeToDirect failed for $id")
            // Fallback: clean stop so slot doesn't stay zombie
            slots.remove(id)
            dvrRepo.updateFilePath(id, slot.outputPath)
            dvrRepo.stopRecording(id)
            if (slots.isEmpty()) stopSelf()
        }
    }

    // ── File size polling ─────────────────────────────────────────────────────

    /**
     * Launches a coroutine that polls the recording file size every 30 seconds.
     * Updates DvrRecordingRepository so the Active/Completed tabs show live size.
     * Works for both FFmpegKit direct recordings and LibVLC TEE recordings
     * since both write to absolute file paths (no SAF PFDs required for OTG recordings
     * when using the new resolveOutputFile() / StorageDetector approach).
     *
     * Runs until the slot is removed from [slots] or the service is destroyed.
     * The returned Job is stored in RecordingSlot.sizeJob and cancelled on stop.
     */
    private fun startSizePolling(
        id: String,
        outputPath: String
    ): Job = serviceScope.launch {
        while (isActive && slots.containsKey(id)) {
            delay(30_000L)
            if (!isActive || !slots.containsKey(id)) break
            try {
                val bytes = File(outputPath).length()
                if (bytes > 0L) {
                    dvrRepo.updateFileSizeBytes(id, bytes)
                    Timber.v("DVR size poll: $id = ${bytes / 1_048_576}MB")
                }
            } catch (e: Exception) {
                Timber.w("DVR: size poll failed for $id: ${e.message}")
            }
        }
    }

    // ── Stale recording watchdog ──────────────────────────────────────────────

    /**
     * Monitors a recording every 10 seconds and checks whether the output file
     * is still growing. If the file size hasn't changed for 60 seconds the stream
     * has stalled — the watchdog stops the current VLC instance, waits 3 seconds,
     * then restarts the recording into a new continuation segment file.
     *
     * This fixes the DVR freeze described in the deep-dive guide where recordings
     * silently stop writing data after ~1 minute without error feedback.
     */
    private val watchdogJobs = mutableMapOf<String, kotlinx.coroutines.Job>()

    private fun startStaleWatchdog(id: String) {
        watchdogJobs[id]?.cancel()
        watchdogJobs[id] = serviceScope.launch {
            var lastSize  = -1L
            var staleCount = 0

            while (isActive && slots.containsKey(id)) {
                delay(10_000L)
                if (!isActive || !slots.containsKey(id)) break

                val slot = slots[id] ?: break
                if (slot.isTeeMode) {
                    // TEE mode: file written by player — not our responsibility to restart
                    continue
                }

                try {
                    val currentSize = File(slot.outputPath).length()
                    if (currentSize == lastSize) {
                        staleCount++
                        Timber.w("DVR watchdog [$id]: file not growing (stale=$staleCount/6) — ${slot.channelName}")
                        if (staleCount >= 6) {
                            // 60 seconds with no new bytes → restart
                            Timber.e("DVR watchdog [$id]: stream stalled — restarting recording for ${slot.channelName}")
                            restartStaledRecording(id, slot)
                            staleCount = 0
                        }
                    } else {
                        staleCount = 0
                        lastSize = currentSize
                    }
                } catch (e: Exception) {
                    Timber.w("DVR watchdog [$id]: size check error — ${e.message}")
                }
            }

            watchdogJobs.remove(id)
        }
    }

    private fun stopStaleWatchdog(id: String) {
        watchdogJobs.remove(id)?.cancel()
    }

    /**
     * Restarts a stalled recording into a new continuation file.
     * The original slot is stopped cleanly; a new direct VLC :sout session begins.
     */
    private fun restartStaledRecording(id: String, slot: RecordingSlot) {
        try {
            // Stop the frozen VLC instance
            slot.sizeJob?.cancel()
            runCatching { slot.mediaPlayer?.stop() }
            runCatching { slot.mediaPlayer?.release() }
            runCatching { slot.libVLC?.release() }
            slots.remove(id)

            val streamUrl = slot.streamUrl
            val outputDir = File(slot.outputPath).parentFile ?: run {
                Timber.e("DVR watchdog: cannot find parent dir for ${slot.outputPath}")
                return
            }

            // Brief pause to let the server reset
            serviceScope.launch {
                delay(3_000L)

                val safe  = slot.channelName.replace(Regex("[^A-Za-z0-9_\\-]"), "_").take(40)
                val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(java.util.Date())
                val newPath = "${outputDir.absolutePath}/${safe}_${stamp}_restart.ts"

                val vlc = LibVLC(this@RecordingService, arrayListOf(
                    "--network-caching=3000",
                    "--live-caching=3000",
                    "--clock-jitter=0",
                    "--clock-synchro=0",
                    "--no-drop-late-frames",
                    "--aout=android_audiotrack",
                    "--no-stats"
                ))

                val mp    = MediaPlayer(vlc)
                val media = Media(vlc, android.net.Uri.parse(streamUrl)).apply {
                    addOption(":network-caching=3000")
                    addOption(":live-caching=3000")
                    addOption(":sout=#std{access=file,mux=ts,dst=$newPath}")
                    addOption(":sout-keep")
                }
                mp.media = media
                media.release()
                mp.play()

                slots[id] = slot.copy(
                    outputPath   = newPath,
                    permanentUri = newPath,
                    libVLC       = vlc,
                    mediaPlayer  = mp,
                    sizeJob      = startSizePolling(id, newPath),
                    isTeeMode    = false
                )
                dvrRepo.updateFilePath(id, newPath)
                startStaleWatchdog(id)
                updateNotification()
                Timber.i("DVR watchdog [$id]: restarted → $newPath")
            }
        } catch (e: Exception) {
            Timber.e(e, "DVR watchdog: restart failed for $id")
        }
    }

    // ── Output path resolution ─────────────────────────────────────────────────

    /**
     * Resolves the best available output DIRECTORY for recording using a 4-tier
     * priority chain. Returns null only if ALL paths are unavailable (extremely rare).
     *
     * Priority:
     *   1. OTG/removable external via StorageDetector.findOtgPath()
     *      → /storage/XXXX-XXXX/Android/data/<pkg>/files  (NO SAF, NO permissions!)
     *   2. Primary external app dir via getExternalFilesDir("DVR")
     *   3. SAF tree URI (if user previously selected one) — converts to File via absolute path
     *   4. Internal filesDir/DVR (last resort — very limited space on Firestick)
     *
     * The returned File is the PARENT DIRECTORY. Callers append the filename.
     * [storageUriString] is the value passed in the intent (SAF tree URI or absolute path).
     * It is only checked as priority 3 — OTG is always attempted first.
     */
    private fun resolveOutputFile(channelName: String, storageUriString: String?, providerName: String? = null): File? {
        // Sanitize provider name for use as a subfolder: strip protocol/port, keep hostname only,
        // replace any non-alphanumeric chars with underscores, cap at 32 chars.
        val safeProvider = providerName
            ?.removePrefix("https://")?.removePrefix("http://")
            ?.substringBefore(":")?.substringBefore("/")
            ?.replace(Regex("[^A-Za-z0-9._\\-]"), "_")
            ?.take(32)
            ?.takeIf { it.isNotBlank() }

        // Adds DVR/<provider> subfolder under a base directory (provider subfolder only when present).
        fun File.dvrSubDir(): File {
            val base = File(this, "DVR")
            return if (safeProvider != null) File(base, safeProvider) else base
        }

        // ── Priority 1: OTG / removable external via StorageDetector ─────────────
        // This is the Firestick DVR OTG Fix — bypasses broken SAF entirely.
        // The app already owns /storage/XXXX/Android/data/<pkg>/files — no dialog needed.
        val otgDir = StorageDetector.findOtgPath(this)
        if (otgDir != null) {
            val dvrDir = otgDir.dvrSubDir()
            if (dvrDir.exists() || dvrDir.mkdirs()) {
                Timber.i("DVR resolveOutputFile → OTG: ${dvrDir.absolutePath}")
                return dvrDir
            }
        }

        // ── Priority 2: Primary external getExternalFilesDir ──────────────────────
        val primaryExternal = getExternalFilesDir(null)
        if (primaryExternal != null) {
            val dvrDir = primaryExternal.dvrSubDir()
            if (dvrDir.exists() || dvrDir.mkdirs()) {
                Timber.i("DVR resolveOutputFile → Primary external: ${dvrDir.absolutePath}")
                return dvrDir
            }
        }

        // ── Priority 3: SAF / previously selected path ────────────────────────────
        // Only used if user explicitly chose a custom folder and OTG is not available.
        if (!storageUriString.isNullOrBlank()) {
            try {
                if (storageUriString.startsWith("/")) {
                    // Absolute path (already resolved by DvrStorageViewModel)
                    val dir = File(storageUriString).dvrSubDir()
                    if (dir.exists() || dir.mkdirs()) {
                        Timber.i("DVR resolveOutputFile → SAF absolute: ${dir.absolutePath}")
                        return dir
                    }
                } else if (storageUriString.startsWith("content://")) {
                    // SAF content URI — fall back to internal temp (FFmpeg can't write to SAF URIs)
                    Timber.w("DVR: SAF content:// URI cannot be used directly with FFmpeg — using internal fallback")
                }
            } catch (e: Exception) {
                Timber.w(e, "DVR: SAF path resolution failed, using internal fallback")
            }
        }

        // ── Priority 4: Internal app files (very limited on Firestick — 8GB total) ─
        val internalDvr = filesDir.dvrSubDir()
        if (internalDvr.exists() || internalDvr.mkdirs()) {
            Timber.w("DVR resolveOutputFile → Internal (last resort): ${internalDvr.absolutePath}")
            return internalDvr
        }

        Timber.e("DVR resolveOutputFile: ALL paths failed — cannot record!")
        return null
    }

    // ── SAF helpers (kept for PlayerRecordingBridge TEE mode compat) ──────────

    private fun createSafRecordingFile(parent: DocumentFile?, fileName: String): DocumentFile? {
        if (parent == null) return null
        parent.findFile(fileName)?.let { existing -> runCatching { existing.delete() } }
        val mimeCandidates = listOf("video/mp2t", "video/mp2ts", "application/octet-stream")
        for (mime in mimeCandidates) {
            val created = runCatching { parent.createFile(mime, fileName) }.getOrNull()
            if (created != null) return created
        }
        return null
    }

    // ── Notification ──────────────────────────────────────────────────────────

    private fun buildNotification(): Notification {
        val stopAllIntent = PendingIntent.getService(
            this, 0,
            Intent(this, RecordingService::class.java).apply { action = ACTION_STOP_ALL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val activeCount  = slots.size
        val namesPreview = slots.values.take(2).joinToString(", ") { it.channelName }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("DYLANDOS DVR — $activeCount recording${if (activeCount != 1) "s" else ""} active")
            .setContentText(namesPreview.ifEmpty { "Starting…" })
            .addAction(android.R.drawable.ic_media_pause, "Stop All", stopAllIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun createNotificationChannel() {
        // The "recording_channel" is already created in DylandosApp.createNotificationChannels().
        // This is a safety net in case the service is started before Application.onCreate().
        val existing = getSystemService(NotificationManager::class.java)
            .getNotificationChannel(CHANNEL_ID)
        if (existing != null) return   // already exists — do not recreate
        val channel = NotificationChannel(
            CHANNEL_ID,
            "DVR Recordings",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "DYLANDOS IPTV DVR active recording notifications"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}
