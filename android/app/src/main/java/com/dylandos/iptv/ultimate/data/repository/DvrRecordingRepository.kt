package com.dylandos.iptv.ultimate.data.repository

import com.dylandos.iptv.ultimate.data.db.dao.DvrRecordingDao
import com.dylandos.iptv.ultimate.data.db.entity.DvrRecordingEntity
import com.dylandos.iptv.ultimate.ui.screens.dvr.DvrRecording
import com.dylandos.iptv.ultimate.ui.screens.dvr.ScheduledRecording
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * DYLANDOS IPTV ULTIMATE — DVR Recording Repository
 *
 * Application-scoped singleton that holds all DVR recording state.
 * Injects DvrRecordingDao to persist completed recordings across process death.
 *
 * On start: loads all Room rows into the in-memory list.
 * On stop:  Room row is updated to COMPLETED status.
 * On delete: Row is removed from Room.
 * Active (in-progress) recordings are memory-only during the session.
 */
@Singleton
class DvrRecordingRepository @Inject constructor(
    private val dvrDao: DvrRecordingDao
) {
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _recordings  = mutableListOf<DvrRecording>()
    private val _scheduled   = mutableListOf<ScheduledRecording>()

    /** Snapshot flow — emits a new snapshot whenever recordings change. */
    private val _recordingsFlow = MutableStateFlow<List<DvrRecording>>(emptyList())
    val recordingsFlow: StateFlow<List<DvrRecording>> = _recordingsFlow.asStateFlow()

    private val _scheduledFlow = MutableStateFlow<List<ScheduledRecording>>(emptyList())
    val scheduledFlow: StateFlow<List<ScheduledRecording>> = _scheduledFlow.asStateFlow()

    init {
        // Restore completed recordings from Room on startup
        repoScope.launch {
            val persisted = dvrDao.getAll()
            persisted.forEach { entity ->
                _recordings.add(entity.toDvrRecording())
            }
            emitSnapshot()
        }
    }

    // ── Completed/Active snapshots ────────────────────────────────────────────

    fun getActiveRecordings(): List<DvrRecording>    = _recordings.filter { it.isActive }
    fun getCompletedRecordings(): List<DvrRecording> = _recordings.filter { !it.isActive }.sortedByDescending { it.stopTimeMs }
    fun getScheduledRecordings(): List<ScheduledRecording> = _scheduled.sortedBy { it.scheduledStartMs }
    fun activeCount(): Int = _recordings.count { it.isActive }

    // ── Mutation helpers ──────────────────────────────────────────────────────

    fun addRecording(rec: DvrRecording) {
        _recordings.add(rec)
        emitSnapshot()
        // Persist immediately as RECORDING so crash recovery can detect orphans
        repoScope.launch { dvrDao.insert(rec.toEntity("RECORDING")) }
    }

    fun stopRecording(id: String): Boolean {
        val idx = _recordings.indexOfFirst { it.id == id && it.isActive }
        if (idx == -1) return false
        val stopTime = System.currentTimeMillis()
        val stopped  = _recordings[idx].copy(isActive = false, stopTimeMs = stopTime)
        _recordings[idx] = stopped
        emitSnapshot()
        // Update Room row to COMPLETED
        repoScope.launch {
            dvrDao.updateStatus(
                id           = id,
                status       = "COMPLETED",
                endTimeMs    = stopTime,
                fileSizeBytes= stopped.fileSizeBytes
            )
        }
        return true
    }

    fun deleteRecording(id: String) {
        _recordings.removeAll { it.id == id }
        emitSnapshot()
        repoScope.launch { dvrDao.deleteById(id) }
    }

    /**
     * Called by RecordingService once the permanent output URI/path is known.
     * Stores the content:// URI (SAF/OTG) or absolute file path so DVR playback works.
     */
    fun updateFilePath(id: String, filePath: String) {
        val idx = _recordings.indexOfFirst { it.id == id }
        if (idx >= 0) {
            _recordings[idx] = _recordings[idx].copy(filePath = filePath)
            emitSnapshot()
        }
        repoScope.launch { dvrDao.updateFilePath(id, filePath) }
    }

    /**
     * Called by RecordingService every 30 s to update the live file size of an active recording.
     * Updates both the in-memory list and Room so the Completed tab shows accurate sizes.
     */
    fun updateFileSizeBytes(id: String, bytes: Long) {
        val idx = _recordings.indexOfFirst { it.id == id }
        if (idx >= 0 && bytes > 0) {
            _recordings[idx] = _recordings[idx].copy(fileSizeBytes = bytes)
            emitSnapshot()
        }
        repoScope.launch { dvrDao.updateFileSizeBytes(id, bytes) }
    }

    fun addScheduled(rec: ScheduledRecording) {
        _scheduled.add(rec)
        emitScheduledSnapshot()
    }

    fun removeScheduled(id: String) {
        _scheduled.removeAll { it.id == id }
        emitScheduledSnapshot()
    }

    private fun emitSnapshot() {
        _recordingsFlow.value = _recordings.toList()
    }

    private fun emitScheduledSnapshot() {
        _scheduledFlow.value = _scheduled.toList()
    }

    // ── Entity mapping ────────────────────────────────────────────────────────

    private fun DvrRecordingEntity.toDvrRecording() = DvrRecording(
        id           = id,
        channelName  = channelName,
        channelId    = channelId,
        streamUrl    = streamUrl,
        filePath     = filePath,
        startTimeMs  = startTimeMs,
        stopTimeMs   = if (endTimeMs > 0L) endTimeMs else null,
        fileSizeBytes= fileSizeBytes,
        isActive     = status == "RECORDING"
    )

    private fun DvrRecording.toEntity(statusStr: String) = DvrRecordingEntity(
        id           = id,
        channelName  = channelName,
        channelId    = channelId,
        streamUrl    = streamUrl,
        filePath     = filePath,
        startTimeMs  = startTimeMs,
        endTimeMs    = stopTimeMs ?: 0L,
        fileSizeBytes= fileSizeBytes,
        status       = statusStr
    )
}
