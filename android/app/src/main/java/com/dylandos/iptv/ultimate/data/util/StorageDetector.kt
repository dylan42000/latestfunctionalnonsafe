package com.dylandos.iptv.ultimate.data.util

import android.content.Context
import android.os.Build
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import androidx.core.content.ContextCompat
import timber.log.Timber
import java.io.File

/**
 * DYLANDOS IPTV ULTIMATE — StorageDetector
 *
 * Detects OTG/USB external storage using getExternalFilesDirs() — the key difference
 * from SAF is that the app already OWNS these directories and requires ZERO user
 * permission grants. This bypasses FireOS 8's broken ACTION_OPEN_DOCUMENT_TREE entirely.
 *
 * OTG path format on FireOS/Android 11+:
 *   /storage/XXXX-XXXX/Android/data/com.dylandos.iptv.ultimate.firestick/files
 *
 * These paths are writable by the app immediately without any permission dialogs.
 */
object StorageDetector {

    private const val TAG = "DVR_STORAGE"

    /**
     * Returns the first detected removable/OTG external storage directory that is
     * writable by the app. Returns null if no USB/OTG drive is mounted.
     *
     * This path does NOT require SAF or any runtime permission on Android 11+.
     * getExternalFilesDirs() returns app-private paths on every mounted volume.
     */
    fun findOtgPath(context: Context): File? {
        val dirs = ContextCompat.getExternalFilesDirs(context, null)
        val result = dirs?.firstOrNull { dir ->
            dir != null &&
            dir.exists() &&
            dir.canWrite() &&
            isRemovableVolume(context, dir)
        }
        if (result != null) {
            Timber.i("$TAG findOtgPath → ${result.absolutePath}")
        } else {
            Timber.d("$TAG findOtgPath → no writable OTG volume found")
        }
        return result
    }

    /**
     * Returns the primary external storage directory (emulated internal SD or
     * the built-in "external" storage on Firestick). This is always present
     * on devices with external storage and does not require permissions on API 29+.
     */
    fun findPrimaryExternalPath(context: Context): File? {
        return context.getExternalFilesDir(null)?.takeIf { it.canWrite() }
    }

    /**
     * Returns ALL detected external volumes with metadata for the storage picker UI.
     * Ordered: removable (OTG) first, then primary external.
     */
    fun listAllWritableExternalDirs(context: Context): List<ExternalDirInfo> {
        val dirs = ContextCompat.getExternalFilesDirs(context, null)
            ?: return emptyList()

        return dirs.filterNotNull()
            .filter { it.exists() && it.canWrite() }
            .map { dir ->
                ExternalDirInfo(
                    dir       = dir,
                    label     = resolveVolumeLabel(context, dir),
                    freeBytes = dir.freeSpace,
                    isOtg     = isRemovableVolume(context, dir)
                )
            }
            .sortedByDescending { it.isOtg }   // OTG first
    }

    /**
     * Returns all StorageVolume entries (system-level) for debugging or
     * displaying volume UUIDs in the settings screen.
     */
    fun listAllStorageVolumes(context: Context): List<StorageVolume> {
        val sm = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
        return sm.storageVolumes
    }

    /**
     * Logs all volume states and external file dirs to Timber — useful during
     * support sessions or QA runs.
     */
    fun debugLogVolumes(context: Context) {
        val sm = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
        sm.storageVolumes.forEachIndexed { i, vol ->
            Timber.d(
                "$TAG Volume[$i]: desc=${vol.getDescription(context)}, " +
                "removable=${vol.isRemovable}, state=${vol.state}, " +
                "primary=${vol.isPrimary}, uuid=${if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) vol.uuid else "N/A"}"
            )
        }
        ContextCompat.getExternalFilesDirs(context, null)
            ?.forEachIndexed { i, f ->
                Timber.d(
                    "$TAG ExternalFilesDir[$i]: ${f?.absolutePath}, " +
                    "exists=${f?.exists()}, canWrite=${f?.canWrite()}, " +
                    "freeGB=${"%.2f".format((f?.freeSpace ?: 0L) / 1_073_741_824f)}"
                )
            }
    }

    // ── Internal helpers ─────────────────────────────────────────────────────

    /**
     * Returns true if the given directory resides on a removable volume.
     * On API 24+ we can cross-reference via StorageManager.getStorageVolume().
     * On older APIs we fall back to the path heuristic (no "/emulated/").
     */
    private fun isRemovableVolume(context: Context, dir: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val sm = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
            val vol = runCatching { sm.getStorageVolume(dir) }.getOrNull()
            if (vol != null) return vol.isRemovable
        }
        // Heuristic for older APIs: emulated storage path contains "/emulated/"
        return !dir.absolutePath.contains("/emulated/")
    }

    /**
     * Resolves a human-readable label for the given external directory.
     * Uses StorageVolume.getDescription() when possible, falls back to "USB Drive".
     */
    private fun resolveVolumeLabel(context: Context, dir: File): String {
        return try {
            val sm = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val vol = sm.getStorageVolume(dir)
                if (vol != null) return vol.getDescription(context)
            }
            // Fallback: extract the volume ID token from the path
            val regex = Regex("/storage/([^/]+)/")
            val match = regex.find(dir.absolutePath)
            if (match != null && match.groupValues[1] != "emulated") {
                "USB Drive (${match.groupValues[1]})"
            } else {
                "External Storage"
            }
        } catch (e: Exception) {
            "USB Drive"
        }
    }

    data class ExternalDirInfo(
        val dir: File,
        val label: String,
        val freeBytes: Long,
        val isOtg: Boolean
    ) {
        val freeGB: Float get() = freeBytes / 1_073_741_824f
    }
}
