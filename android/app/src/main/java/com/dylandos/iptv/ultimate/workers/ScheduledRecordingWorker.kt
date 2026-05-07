package com.dylandos.iptv.ultimate.workers

import android.content.Context
import android.content.Intent
import androidx.hilt.work.HiltWorker
import androidx.work.*
import com.dylandos.iptv.ultimate.data.repository.DvrRecordingRepository
import com.dylandos.iptv.ultimate.service.RecordingService
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import timber.log.Timber
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * DYLANDOS IPTV ULTIMATE — Scheduled Recording Worker
 *
 * Triggered by WorkManager at the scheduled recording start time.
 * Checks that a recording slot is available, then starts RecordingService.
 *
 * Schedule a recording:
 *   ScheduledRecordingWorker.schedule(
 *       context,
 *       recordingId   = uuid,
 *       streamUrl     = "http://...",
 *       channelName   = "CNN HD",
 *       channelId     = 1234,
 *       startTimeMs   = epochMs,
 *       durationMs    = 60 * 60 * 1000  // 1 hour
 *   )
 *
 * Cancel a scheduled recording:
 *   WorkManager.getInstance(context).cancelUniqueWork("scheduled_$recordingId")
 */
@HiltWorker
class ScheduledRecordingWorker @AssistedInject constructor(
    @Assisted private val context: Context,
    @Assisted params: WorkerParameters,
    private val dvrRepository: DvrRecordingRepository
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val recordingId = inputData.getString(KEY_RECORDING_ID) ?: run {
            Timber.e("ScheduledRecordingWorker: missing recording_id — aborting")
            return Result.failure()
        }
        val streamUrl   = inputData.getString(KEY_STREAM_URL) ?: run {
            Timber.e("ScheduledRecordingWorker: missing stream_url for $recordingId — aborting")
            return Result.failure()
        }
        val channelName   = inputData.getString(KEY_CHANNEL_NAME) ?: "Channel"
        val channelId     = inputData.getInt(KEY_CHANNEL_ID, -1)
        val durationMs    = inputData.getLong(KEY_DURATION_MS, 3_600_000L)
        val storageUri    = inputData.getString(KEY_STORAGE_URI)

        // Check slot availability
        val active = dvrRepository.activeCount()
        if (active >= RecordingService.MAX_CONCURRENT_RECORDINGS) {
            Timber.w("ScheduledRecordingWorker: all $active recording slots occupied — cannot start $channelName")
            notifySlotsFull(channelName)
            return Result.failure()
        }

        Timber.i("ScheduledRecordingWorker: starting $channelName ($recordingId)")

        // Start the foreground recording service
        val startIntent = Intent(context, RecordingService::class.java).apply {
            action = RecordingService.ACTION_START
            putExtra(RecordingService.EXTRA_RECORDING_ID, recordingId)
            putExtra(RecordingService.EXTRA_STREAM_URL,   streamUrl)
            putExtra(RecordingService.EXTRA_CHANNEL_NAME, channelName)
            storageUri?.let { putExtra(RecordingService.EXTRA_STORAGE_URI, it) }
        }
        context.startForegroundService(startIntent)

        // Schedule the stop worker after durationMs
        val stopRequest = OneTimeWorkRequestBuilder<StopRecordingWorker>()
            .setInitialDelay(durationMs, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(StopRecordingWorker.KEY_RECORDING_ID to recordingId))
            .addTag("stop_$recordingId")
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            "stop_$recordingId",
            ExistingWorkPolicy.REPLACE,
            stopRequest
        )

        return Result.success()
    }

    private fun notifySlotsFull(channelName: String) {
        // Simple Timber log — UI already handles "slots full" feedback via DvrViewModel
        Timber.w("ScheduledRecording: All 3 recording slots are in use. Could not record $channelName.")
    }

    companion object {
        const val KEY_RECORDING_ID = "recording_id"
        const val KEY_STREAM_URL   = "stream_url"
        const val KEY_CHANNEL_NAME = "channel_name"
        const val KEY_CHANNEL_ID   = "channel_id"
        const val KEY_DURATION_MS  = "duration_ms"
        const val KEY_STORAGE_URI  = "storage_uri"

        /**
         * Schedule a one-time recording that starts at [startTimeMs].
         * A pre-buffer of 60 seconds is subtracted so the recording starts slightly early.
         */
        fun schedule(
            context: Context,
            recordingId: String = UUID.randomUUID().toString(),
            streamUrl: String,
            channelName: String,
            channelId: Int,
            startTimeMs: Long,
            durationMs: Long,
            storageUri: String? = null
        ): String {
            val preBufferMs = 60_000L           // start 1 minute early
            val delayMs = (startTimeMs - preBufferMs - System.currentTimeMillis())
                .coerceAtLeast(0L)
            val totalDuration = durationMs + preBufferMs

            val request = OneTimeWorkRequestBuilder<ScheduledRecordingWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(
                    KEY_RECORDING_ID to recordingId,
                    KEY_STREAM_URL   to streamUrl,
                    KEY_CHANNEL_NAME to channelName,
                    KEY_CHANNEL_ID   to channelId,
                    KEY_DURATION_MS  to totalDuration,
                    KEY_STORAGE_URI  to storageUri
                ))
                .addTag("scheduled_recording")
                .addTag("scheduled_$recordingId")
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                "scheduled_$recordingId",
                ExistingWorkPolicy.REPLACE,
                request
            )

            Timber.i("Scheduled recording '$channelName' in ${delayMs / 60_000}min (id=$recordingId)")
            return recordingId
        }

        /** Cancel a scheduled recording before it starts. */
        fun cancel(context: Context, recordingId: String) {
            WorkManager.getInstance(context).cancelUniqueWork("scheduled_$recordingId")
            WorkManager.getInstance(context).cancelUniqueWork("stop_$recordingId")
            Timber.i("Cancelled scheduled recording $recordingId")
        }
    }
}

/**
 * StopRecordingWorker — sends STOP_RECORDING to RecordingService after the scheduled duration.
 * Enqueued by ScheduledRecordingWorker immediately after starting the service.
 */
@HiltWorker
class StopRecordingWorker @AssistedInject constructor(
    @Assisted private val context: Context,
    @Assisted params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val recordingId = inputData.getString(KEY_RECORDING_ID) ?: return Result.failure()
        Timber.i("StopRecordingWorker: stopping recording $recordingId")

        val stopIntent = Intent(context, RecordingService::class.java).apply {
            action = RecordingService.ACTION_STOP
            putExtra(RecordingService.EXTRA_RECORDING_ID, recordingId)
        }
        context.startService(stopIntent)

        return Result.success()
    }

    companion object {
        const val KEY_RECORDING_ID = "recording_id"
    }
}
