@file:Suppress("unused", "NOTHING_TO_INLINE")

package `is`.xyz.mpv

import android.content.Context
import android.view.Surface

/**
 * MPVLib compile-time stub for DYLANDOS IPTV ULTIMATE.
 *
 * WHY THIS FILE EXISTS
 * ────────────────────
 * The real `is.xyz.mpv.MPVLib` ships inside the prebuilt AAR from
 * https://github.com/mpv-android/mpv-android/releases (libmpv-android.aar).
 * The file is NOT committed to the repo because it is a ~30 MB binary.
 *
 * This stub provides the exact API surface that [com.dylandos.iptv.ultimate.player.MpvPlayerWrapper]
 * relies on, so the project compiles even when the AAR is absent from app/libs/.
 * At runtime:
 *   • If the real mpv-android .so is present (loaded via the AAR) the native `external`
 *     functions execute normally.
 *   • If the .so is absent, calling any `external` function throws [UnsatisfiedLinkError].
 *     MpvPlayerWrapper catches this and signals a failure via its StateFlow, which causes
 *     the app to fall back to the ExoPlayer engine automatically.
 *
 * HOW TO ADD THE REAL LIBRARY
 * ────────────────────────────
 * 1. Download `libmpv-android.aar` from the latest mpv-android GitHub release.
 * 2. Create the directory `android/app/libs/` if it doesn't exist.
 * 3. Copy the AAR to `android/app/libs/libmpv-android.aar`.
 * 4. In `android/app/build.gradle.kts`, add inside the `dependencies {}` block:
 *        implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
 * 5. DELETE this stub file (the real library provides the same class).
 * 6. Run `./gradlew clean assembleFirestickRelease assemblePremiumRelease`.
 *
 * DO NOT modify this stub unless the real API changes.
 */
@Suppress("SpellCheckingInspection")
object MPVLib {

    // ─── Event observer interface ────────────────────────────────────────────

    /**
     * Implement this interface and register via [addObserver] to receive
     * property-change callbacks and lifecycle events from the MPV engine.
     */
    interface EventObserver {
        /** Called when a String property changes value. */
        fun eventProperty(property: String)

        /** Called when any watched property changes — value may be Double, Long, Boolean, String or null. */
        fun eventProperty(property: String, value: Any?)

        /** Called for discrete MPV lifecycle events. See [mpvEventId] for constants. */
        fun event(eventId: Int)
    }

    // ─── Property format enum ────────────────────────────────────────────────

    enum class mpvFormat {
        MPV_FORMAT_NONE,
        MPV_FORMAT_STRING,
        MPV_FORMAT_OSD_STRING,
        MPV_FORMAT_FLAG,       // Boolean
        MPV_FORMAT_INT64,      // Long
        MPV_FORMAT_DOUBLE,
        MPV_FORMAT_NODE,
        MPV_FORMAT_NODE_ARRAY,
        MPV_FORMAT_NODE_MAP,
        MPV_FORMAT_BYTE_ARRAY,
    }

    // ─── Event ID constants ──────────────────────────────────────────────────

    object mpvEventId {
        const val MPV_EVENT_NONE              = 0
        const val MPV_EVENT_SHUTDOWN          = 1
        const val MPV_EVENT_LOG_MESSAGE       = 2
        const val MPV_EVENT_GET_PROPERTY_REPLY = 3
        const val MPV_EVENT_SET_PROPERTY_REPLY = 4
        const val MPV_EVENT_COMMAND_REPLY     = 5
        const val MPV_EVENT_START_FILE        = 6
        const val MPV_EVENT_END_FILE          = 7
        const val MPV_EVENT_FILE_LOADED       = 8
        const val MPV_EVENT_TRACKS_CHANGED    = 9   // deprecated in newer MPV
        const val MPV_EVENT_TRACK_SWITCHED    = 10  // deprecated in newer MPV
        const val MPV_EVENT_IDLE              = 11
        const val MPV_EVENT_PAUSE             = 12  // deprecated
        const val MPV_EVENT_UNPAUSE           = 13  // deprecated
        const val MPV_EVENT_TICK              = 14  // deprecated
        const val MPV_EVENT_SCRIPT_INPUT_DISPATCH = 15 // deprecated
        const val MPV_EVENT_CLIENT_MESSAGE    = 16
        const val MPV_EVENT_VIDEO_RECONFIG    = 17
        const val MPV_EVENT_AUDIO_RECONFIG    = 18
        const val MPV_EVENT_METADATA_UPDATE   = 19  // deprecated
        const val MPV_EVENT_SEEK              = 20
        const val MPV_EVENT_PLAYBACK_RESTART  = 21
        const val MPV_EVENT_PROPERTY_CHANGE   = 22
        const val MPV_EVENT_CHAPTER_CHANGE    = 23  // deprecated
        const val MPV_EVENT_QUEUE_OVERFLOW    = 24
        const val MPV_EVENT_HOOK              = 25
    }

    // ─── Lifecycle ───────────────────────────────────────────────────────────

    /** Create and initialize the MPV context. Call once before any other MPV function. */
    @JvmStatic external fun create(appctx: Context)

    /** Destroy the MPV context and release all native resources. */
    @JvmStatic external fun destroy()

    // ─── Surface attachment ──────────────────────────────────────────────────

    /** Attach a rendering surface to MPV for video output. */
    @JvmStatic external fun attachSurface(surface: Surface?, width: Int, height: Int)

    /** Detach the rendering surface. Call before the surface is destroyed. */
    @JvmStatic external fun detachSurface()

    // ─── Command interface ───────────────────────────────────────────────────

    /** Execute an MPV command (e.g., ["loadfile", url, "replace"]). */
    @JvmStatic external fun command(cmd: Array<String>)

    /**
     * Execute an MPV command from a single string (Lua-style).
     * @return 0 on success, negative on error.
     */
    @JvmStatic external fun commandString(cmd: String): Int

    // ─── Option / Property setters ───────────────────────────────────────────

    /** Set a playback option BEFORE loading a file. For properties use setPropertyXxx. */
    @JvmStatic external fun setOptionString(name: String, value: String)

    @JvmStatic external fun setPropertyString(name: String, value: String)
    @JvmStatic external fun setPropertyInt(name: String, value: Int)
    @JvmStatic external fun setPropertyDouble(name: String, value: Double)
    @JvmStatic external fun setPropertyBoolean(name: String, value: Boolean)

    // ─── Property getters ────────────────────────────────────────────────────

    /** Returns null if the property doesn't exist or is not a string. */
    @JvmStatic external fun getPropertyString(name: String): String?
    @JvmStatic external fun getPropertyInt(name: String): Int
    @JvmStatic external fun getPropertyDouble(name: String): Double
    @JvmStatic external fun getPropertyBoolean(name: String): Boolean

    // ─── Observer registration ───────────────────────────────────────────────

    /** Register an [EventObserver] to receive property changes and lifecycle events. */
    @JvmStatic external fun addObserver(obs: EventObserver)

    /** Unregister an [EventObserver] previously registered with [addObserver]. */
    @JvmStatic external fun removeObserver(obs: EventObserver)

    /**
     * Watch a property so its changes are delivered via [EventObserver.eventProperty].
     *
     * @param property The MPV property name (e.g., "time-pos", "pause")
     * @param format   The expected type, used for type-safe callbacks
     */
    @JvmStatic external fun observeProperty(property: String, format: mpvFormat)
}
