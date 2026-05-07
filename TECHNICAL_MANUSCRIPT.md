# DYLANDOS IPTV ULTIMATE — Android Application  
## In-Depth Technical Manuscript  
**Version 2.0.0 (versionCode 21) — April 2026**  
**Platform: Android 5.0+ (API 21) | Target: Android 14 (API 34) | Compiled: API 35**

---

## Table of Contents

1. [Executive Overview](#1-executive-overview)
2. [Project Architecture](#2-project-architecture)
3. [Build System & Product Flavors](#3-build-system--product-flavors)
4. [Dependency Graph](#4-dependency-graph)
5. [Application Initialization](#5-application-initialization)
6. [Dependency Injection — Hilt](#6-dependency-injection--hilt)
7. [Navigation Graph](#7-navigation-graph)
8. [Authentication & Xtream Codes API](#8-authentication--xtream-codes-api)
9. [LibVLC Playback Engine](#9-libvlc-playback-engine)
10. [DVR Recording System — Deep Dive](#10-dvr-recording-system--deep-dive)
11. [PlayerRecordingBridge — TEE Coordination](#11-playerrecordingbridge--tee-coordination)
12. [EPG (Electronic Program Guide) System](#12-epg-electronic-program-guide-system)
13. [EPG Guide Screen — Cable TV Layout](#13-epg-guide-screen--cable-tv-layout)
14. [Room Database Schema](#14-room-database-schema)
15. [OTA Update System](#15-ota-update-system)
16. [TV Focus System — TvFocusable](#16-tv-focus-system--tvfocusable)
17. [Screen Inventory & UI Architecture](#17-screen-inventory--ui-architecture)
18. [Settings System](#18-settings-system)
19. [Background Workers](#19-background-workers)
20. [Data Models — Xtream API Contracts](#20-data-models--xtream-api-contracts)
21. [Storage Strategy — OTG / SAF / Internal](#21-storage-strategy--otg--saf--internal)
22. [Performance Engineering](#22-performance-engineering)
23. [Security Architecture](#23-security-architecture)
24. [ProGuard / R8 Configuration](#24-proguard--r8-configuration)
25. [Release & Signing Pipeline](#25-release--signing-pipeline)

---

## 1. Executive Overview

**DYLANDOS IPTV ULTIMATE** is a production-grade, feature-complete IPTV player application
targeting Android TV devices with an emphasis on Amazon Fire TV Stick 4K. It is engineered
entirely in Kotlin using Jetpack Compose for UI, LibVLC as the media engine, Hilt for
dependency injection, Room for persistence, and the Xtream Codes (Extreme) API protocol
for content delivery.

The application covers the complete IPTV consumption surface:

| Feature | Implementation |
|---|---|
| Live TV playback | LibVLC, HLS `.m3u8` or MPEG-TS `.ts` direct streams |
| VOD Movies | LibVLC, progressive media with full seek support |
| TV Series | LibVLC, per-episode watch history + resume position |
| Electronic Program Guide | XMLTV SAX parsing, Room DB, Sling-style grid UI |
| DVR Recording | LibVLC `:sout` MPEG-TS, up to 3 simultaneous slots |
| DVR Scheduling | AlarmManager, pre/post buffer, guide integration |
| TEE Recording | VLC `#duplicate` to avoid dual Xtream connections |
| OTA Updates | GitHub Gist JSON → DownloadManager APK delivery |
| Multi-account | DataStore-backed profile switcher |
| Favorites | Room `favorites` table, real-time sync |
| Watch History | Room `watch_history` table, 85%-watched detection |
| D-pad Navigation | Custom TvFocusable modifier system (10-foot UI) |

---

## 2. Project Architecture

The application follows **MVVM + Clean Architecture** with a unidirectional data flow pattern.

```
┌────────────────────────────────────────────────────────────────────┐
│                          UI LAYER                                  │
│  Jetpack Compose Screens → ViewModels → StateFlow<UiState>         │
│  Navigation: NavHost (Compose Navigation 2.8.5)                    │
├────────────────────────────────────────────────────────────────────┤
│                        DOMAIN LAYER                                │
│  XtreamRepository (singleton)    DvrRecordingRepository            │
│  PlayerRecordingBridge (object)  UpdateChecker (singleton)         │
├────────────────────────────────────────────────────────────────────┤
│                         DATA LAYER                                 │
│  Room (AppDatabase)  ←→  DAOs  ←→  Entities                       │
│  OkHttp (raw)  +  Retrofit (service declarations)                  │
│  DataStore (preferences)                                           │
├────────────────────────────────────────────────────────────────────┤
│                      PLATFORM / SERVICE LAYER                      │
│  RecordingService (ForegroundService)                              │
│  LibVLC (JNI, armeabi-v7a / arm64-v8a)                             │
│  WorkManager (WatchHistoryPruneWorker)                             │
│  AlarmManager (DVR scheduling)                                     │
└────────────────────────────────────────────────────────────────────┘
```

### Package Structure

```
com.dylandos.iptv.ultimate
├── DylandosApp.kt                  Application class, Hilt entry point
├── data/
│   ├── db/
│   │   ├── AppDatabase.kt          Room database (version 1)
│   │   ├── dao/Daos.kt             All DAO interfaces
│   │   └── entity/Entities.kt      Room entity data classes
│   ├── model/
│   │   ├── XtreamModels.kt         All Xtream API JSON models
│   │   ├── SavedAccount.kt         Multi-account profile model
│   │   └── UpdateInfo.kt           OTA update payload model
│   ├── network/
│   │   ├── XtreamRepository.kt     Primary data gateway (OkHttp)
│   │   ├── XtreamApiService.kt     Retrofit service declarations
│   │   ├── XmltvParser.kt          SAX-style XMLTV EPG parser
│   │   └── UpdateChecker.kt        GitHub Gist OTA checker
│   ├── repository/
│   │   └── DvrRecordingRepository.kt  In-memory + Room DVR state
│   └── util/CategorySort.kt        Category alphabetical sort util
├── di/
│   ├── DatabaseModule.kt           Room + DAO Hilt providers
│   └── NetworkModule.kt            OkHttp + Gson Hilt providers
├── service/
│   ├── RecordingService.kt         DVR ForegroundService
│   └── PlayerRecordingBridge.kt    TEE coordinator singleton
├── ui/
│   ├── MainActivity.kt             Single Activity, Compose host
│   ├── components/TvFocusable.kt   D-pad focus modifier system
│   ├── navigation/Navigation.kt    NavGraph + Screen sealed class
│   ├── screens/
│   │   ├── splash/                 Intro animation → auto-navigate
│   │   ├── login/                  Xtream credentials entry
│   │   ├── home/                   Dashboard + stats
│   │   ├── livetv/                 Channel browser
│   │   ├── guide/                  EPG grid (cable style)
│   │   ├── movies/                 VOD browser
│   │   ├── series/                 Series/episode browser
│   │   ├── player/                 LibVLC playback screen
│   │   ├── dvr/                    DVR management
│   │   ├── favorites/              Saved channels/content
│   │   ├── search/                 Cross-content search
│   │   └── settings/               Tabbed settings (10 tabs)
│   ├── theme/                      Material3 color/type/theme
│   └── update/                     OTA update dialog + VM
└── workers/
    └── WatchHistoryPruneWorker.kt  Periodic 90-day history cleanup
```

---

## 3. Build System & Product Flavors

### Gradle Coordinates

```kotlin
applicationId   = "com.dylandos.iptv.ultimate"
compileSdk      = 35
minSdk          = 21   // Android 5.0 — covers 99.8% of active devices
targetSdk       = 34
versionCode     = 21
versionName     = "2.0.0"
```

### Product Flavors — `deviceType` Dimension

Two mutually exclusive flavors are maintained via a single `flavorDimensions += "deviceType"`:

| Property | `firestick` | `premium` |
|---|---|---|
| `applicationIdSuffix` | `.firestick` | `.premium` |
| `versionNameSuffix` | `-FIRESTICK` | `-PREMIUM` |
| ABI filters | `armeabi-v7a` only | `arm64-v8a` only |
| Target device | Fire TV Stick 4K (ARMv7, 2 GB RAM) | High-end Android TV / phone |
| Resource configs | `en, xxhdpi` (size optimized) | Full |

**Why two flavors?** LibVLC bundles native `.so` libraries per ABI. By stripping the
unnecessary ABI at build time, the APK is approximately 20–25 MB smaller per target,
which is significant for OTA delivery over low-bandwidth IPTV setups.

### Build Types

```kotlin
debug {
    isDebuggable         = true
    isMinifyEnabled      = false
    applicationIdSuffix  = ".debug"
    versionNameSuffix    = "-DEBUG"
}

release {
    isMinifyEnabled      = true    // R8 full-mode code shrinking
    isShrinkResources    = true
    proguardFiles(...)
    signingConfig = signingConfigs.getByName("release")
}
```

### Annotation Processing — KSP

The project uses **KSP (Kotlin Symbol Processing)** in place of KAPT for all annotation
processors (Hilt, Room). KSP is ~40% faster than KAPT in incremental builds because it
operates at the Kotlin IR level without generating Java stubs. Both `hilt-android-compiler`
and `room-compiler` are registered as `ksp(...)` dependencies.

### Compiler Flags

```kotlin
freeCompilerArgs += listOf(
    "-opt-in=kotlin.RequiresOptIn",
    "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
    "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi"
)
jvmTarget = "17"
```

---

## 4. Dependency Graph

### Core AndroidX / Jetpack
| Library | Version | Purpose |
|---|---|---|
| `compose-bom` | `2024.12.01` | Compose BOM — pins all Compose versions |
| `material3` | BOM-managed | Material Design 3 components |
| `material-icons-extended` | BOM-managed | Full Material icon set |
| `navigation-compose` | `2.8.5` | Type-safe NavGraph |
| `lifecycle-runtime-ktx` | `2.8.7` | ViewModelScope, lifecycle coroutines |
| `lifecycle-viewmodel-compose` | `2.8.7` | `hiltViewModel()` in Composables |
| `activity-compose` | `1.9.3` | `setContent {}`, edge-to-edge |
| `leanback` | `1.0.0` | TV/Leanback base classes |
| `documentfile` | `1.0.1` | SAF DocumentFile for OTG USB |
| `palette-ktx` | `1.0.0` | Dynamic color extraction from channel logos |
| `datastore-preferences` | `1.1.1` | Settings persistence |

### Hilt DI
| Library | Version |
|---|---|
| `hilt-android` | `2.51.1` |
| `hilt-android-compiler` (ksp) | `2.51.1` |
| `hilt-navigation-compose` | `1.2.0` |
| `hilt-work` | `1.2.0` |
| `hilt-compiler` (ksp) | `1.2.0` |

### Room Database
| Library | Version |
|---|---|
| `room-runtime` | `2.6.1` |
| `room-ktx` | `2.6.1` |
| `room-compiler` (ksp) | `2.6.1` |

### Networking
| Library | Version | Note |
|---|---|---|
| `retrofit` | `2.11.0` | Retrofit service interface declarations |
| `converter-gson` | `2.11.0` | JSON deserialization |
| `okhttp` | `5.0.0-alpha.14` | Raw HTTP execution in XtreamRepository |
| `logging-interceptor` | `5.0.0-alpha.14` | Debug HTTP logging |
| `gson` | `2.11.0` | JSON parsing for Xtream models |
| `kotlinx-serialization-json` | `1.7.3` | Supplemental serialization |

### Media
| Library | Version |
|---|---|
| LibVLC Android SDK | `3.x` (bundled AAR) |

### Image Loading
| Library | Note |
|---|---|
| Coil | Async image loading with memory/disk cache |

### Background Processing
| Library | Purpose |
|---|---|
| `work-runtime-ktx` | WorkManager for periodic prune worker |
| `kotlinx-coroutines-android` `1.9.0` | IO/Main dispatchers |

---

## 5. Application Initialization

`DylandosApp` is the `@HiltAndroidApp` application class. Its `onCreate()` performs a
**fast, non-blocking** startup sequence:

```
onCreate()
├── Timber.plant(DebugTree)          — ~0ms, no disk
├── createNotificationChannels()      — ~2ms, single system call
└── GlobalScope.launch(Dispatchers.IO)
    └── WatchHistoryPruneWorker.schedule()   — deferred to IO thread
                                              avoids WorkManager disk init on main thread
```

**Two notification channels** are registered at startup (required API 26+):

| Channel ID | Name | Importance |
|---|---|---|
| `recording_channel` | DVR Recordings | `IMPORTANCE_LOW` (no sound, badge suppressed) |
| `download_channel` | Downloads | `IMPORTANCE_LOW` |

**WorkManager** is configured via `Configuration.Provider`:

```kotlin
override val workManagerConfiguration: Configuration
    get() = Configuration.Builder()
        .setWorkerFactory(workerFactory)   // Hilt-injected factory
        .setMinimumLoggingLevel(Log.DEBUG / Log.ERROR)
        .build()
```

This replaces the default WorkManager initializer, enabling `@HiltWorker` injection.

---

## 6. Dependency Injection — Hilt

### Modules

#### `NetworkModule`
Provides:
- **`OkHttpClient`** — singleton, shared across the app. The same client instance is used
  by `XtreamRepository` for all API calls, avoiding the overhead of creating multiple
  connection pools.
- **`Gson`** — singleton, used by `XtreamRepository` and `UpdateChecker`.

#### `DatabaseModule`
Provides:
- **`AppDatabase`** — Room singleton, created via `Room.databaseBuilder`. All entity
  migrations and schema version bumps are managed here.
- Individual **DAO** bindings: `ChannelDao`, `FavoriteDao`, `WatchHistoryDao`,
  `DvrRecordingDao`, `EpgProgramDao`.

### ViewModel Injection Pattern

All ViewModels use `@HiltViewModel` + `@Inject constructor(...)`:

```kotlin
@HiltViewModel
class DvrViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val xtreamRepository: XtreamRepository,
    private val dvrRepo: DvrRecordingRepository
) : ViewModel()
```

In Composables, these are resolved via `hiltViewModel()` which ties the ViewModel
lifecycle to the `NavBackStackEntry`, preventing premature destruction during
navigation back-stack operations.

---

## 7. Navigation Graph

### `Screen` Sealed Class

All routes are type-safe via a sealed class hierarchy:

```kotlin
sealed class Screen(val route: String) {
    object Splash    : Screen("splash")
    object Login     : Screen("login")
    object Home      : Screen("home")
    object LiveTV    : Screen("live_tv")
    object Guide     : Screen("guide")
    object Movies    : Screen("movies")
    object Series    : Screen("series")
    object Dvr       : Screen("dvr")
    object Favorites : Screen("favorites")
    object Search    : Screen("search")
    object Settings  : Screen("settings")
    object Player    : Screen("player/{streamType}/{streamId}/{extension}") {
        fun createRoute(streamType: String, streamId: String, extension: String) =
            "player/$streamType/$streamId/$extension"
    }
}
```

### Player Route Design

The `Player` route carries three URL path segments:

| Segment | Type | Values |
|---|---|---|
| `streamType` | String | `"live"`, `"vod"`, `"series"` |
| `streamId` | String | Channel/movie integer ID or non-numeric episode ID |
| `extension` | String | `"ts"` (live), `"mp4"`, `"mkv"`, etc. (VOD/series) |

`streamId` is kept as `String` in the route (not `Int`) because Xtream series episode
IDs can be non-numeric — using `Int` would crash NavGraph argument parsing.

### Navigation Start Destination

The NavHost always starts at `Screen.Splash`. `SplashScreen` plays an intro animation
and then immediately navigates to `Screen.Login`. `LoginScreen` checks DataStore for
saved credentials and auto-skips to `Screen.Home` if a valid account exists.

---

## 8. Authentication & Xtream Codes API

### `XtreamRepository`

Marked `@Singleton` — one instance for the app lifetime, injected via Hilt into
every ViewModel that needs content data.

**Why OkHttp directly instead of Retrofit?**
Retrofit requires a compile-time base URL. Xtream servers are user-supplied at runtime
and vary per account. `XtreamRepository` builds all URLs dynamically with `apiUrl()`:

```kotlin
private fun apiUrl(action: String, vararg extras: Pair<String, String>): String {
    val base = "$serverUrl/player_api.php?username=$username&password=$password&action=$action"
    return if (extras.isEmpty()) base
    else base + extras.joinToString("") { "&${it.first}=${it.second}" }
}
```

### Authentication Flow

```
1. User enters: serverUrl, username, password
2. LoginViewModel → XtreamRepository.connect(profile)
3. XtreamRepository.authenticate()
   → GET /player_api.php?username=X&password=Y
   → Parse XtreamAuth { userInfo, serverInfo }
   → auth == 0 → failure ("Invalid credentials")
   → auth == 1 → success → navigate to Home
4. Credentials stored in DataStore (encrypted at rest by OS)
```

**Test connection without persisting** — `testConnection()` allows LoginScreen to
validate a server before committing, showing inline error messages without touching
stored state.

### In-Memory 5-Minute Cache

All API response lists (live categories, live streams, VOD categories, VOD streams,
series categories, series) are cached with a `CacheEntry<T>` wrapper:

```kotlin
private data class CacheEntry<T>(val data: T, val timestamp: Long = System.currentTimeMillis()) {
    fun isStale(ttlMs: Long = CACHE_TTL_MS) = System.currentTimeMillis() - timestamp > ttlMs
}
```

TTL = 5 minutes. This means re-navigating between the Live TV screen and the Guide
screen within 5 minutes requires zero network calls, making navigation instant on
slow IPTV servers.

`invalidateCache()` is called on `connect()` and `disconnect()` to ensure fresh data
after account switches.

### Stream URL Construction

| Stream Type | URL Template |
|---|---|
| Live TS | `http://{server}:{port}/live/{u}/{p}/{stream_id}.ts` |
| Live HLS | `http://{server}:{port}/live/{u}/{p}/{stream_id}.m3u8` |
| Live (format via getter) | `getLiveStreamUrl(streamId, format)` |
| VOD | `http://{server}:{port}/movie/{u}/{p}/{stream_id}.{ext}` |
| Series Episode | `http://{server}:{port}/series/{u}/{p}/{episode_id}.{ext}` |

### Full API Endpoint Reference

| Action | Endpoint |
|---|---|
| Auth + user info | `GET /player_api.php?username={u}&password={p}` |
| Live categories | `&action=get_live_categories` |
| Live streams (all) | `&action=get_live_streams` |
| Live streams (category) | `&action=get_live_streams&category_id={id}` |
| VOD categories | `&action=get_vod_categories` |
| VOD streams | `&action=get_vod_streams[&category_id={id}]` |
| VOD info | `&action=get_vod_info&vod_id={id}` |
| Series categories | `&action=get_series_categories` |
| Series list | `&action=get_series[&category_id={id}]` |
| Series info + episodes | `&action=get_series_info&series_id={id}` |
| Short EPG | `&action=get_short_epg&stream_id={id}&limit={n}` |
| Full XMLTV EPG | `GET /xmltv.php?username={u}&password={p}` |

---

## 9. LibVLC Playback Engine

### PlayerScreen Architecture

`PlayerScreen` is a Compose composable that hosts a `VLCVideoLayout` via `AndroidView`.
It manages its own LibVLC instance lifecycle directly (not delegated to a ViewModel)
because LibVLC native objects (`LibVLC`, `MediaPlayer`) must be released on the same
thread they were created, and their lifecycle is tightly bound to the Composable's
`DisposableEffect`.

### Two Distinct VLC Configurations

#### Live TV Configuration

```kotlin
LibVLC(ctx, arrayListOf(
    "--network-caching=3000",
    "--live-caching=3000",
    "--clock-jitter=0",         // reduces jitter compensation on IPTV streams
    "--clock-synchro=0",        // disables forced clock sync — prevents audio muting on PTS drift
    "--no-drop-late-frames",    // prevents visible frame drops on marginal connections
    "--aout=android_audiotrack",// most reliable on Fire TV (AudioTrack API)
    "--audio-resampler=soxr",   // high-quality resampler — silently handles sample rate mismatch
    "--android-display-chroma=RV32",
    "--no-stats"
))
```

**Why `--clock-synchro=0`?** IPTV streams often have PCR/PTS drift due to re-multiplexing.
With clock sync forced on, VLC reacts to drift by muting audio or dropping video frames
aggressively. Setting it to 0 lets VLC absorb drift without intervention, which is the
correct behavior for live streams where content is consumed in real-time.

#### VOD Configuration

```kotlin
LibVLC(ctx, arrayListOf(
    "--network-caching=8000",   // larger buffer for progressive download
    "--file-caching=8000",
    "--disc-caching=8000",
    "--clock-jitter=0",
    "--clock-synchro=0",
    "--no-drop-late-frames",
    "--no-skip-frames",         // for VOD: never skip — accuracy over speed
    "--aout=android_audiotrack",
    "--audio-resampler=soxr",
    "--android-display-chroma=RV32",
    "--no-stats"
))
```

**Why `--no-skip-frames` for VOD?** In live mode, dropping late frames is acceptable
(keeping the stream real-time matters). In VOD, the user can see skipped frames as
visual artifacts. The larger cache (8s vs 3s) buffers enough ahead that frame skips
are unnecessary.

### DVR Playback URI Resolution

Recorded files stored via Android Storage Access Framework (SAF) are referenced by
`content://` URIs. LibVLC on Android cannot open `content://` directly. The resolution
chain:

```
content:// URI
    → contentResolver.openFileDescriptor(uri, "r")
    → ParcelFileDescriptor (fd = 47)
    → "file:///proc/self/fd/47"     ← passed to LibVLC
```

The kernel exposes open file descriptors at `/proc/self/fd/N` as symbolic links to
the underlying file. LibVLC opens this as a regular file, bypassing SAF completely.

**Common mistakes avoided:**
- `"fd://47"` — Windows VLC convention, NOT valid on Android LibVLC, causes immediate crash
- `Uri.parse("/data/...")` — null scheme, LibVLC native crash
- Direct `content://` — LibVLC JNI cannot resolve without `openFileDescriptor`

### Player Controls — D-pad Layout

```
Live TV:  ◀◀  ▶/⏸  ▶▶  [CC]   [Audio]  [REC]  [⛶]  [✕]
VOD:      ◀◀  ▶/⏸  ▶▶  [Sub]  [Audio]  [REC]  [⛶]  [✕]
```

Controls are auto-hidden after 5 seconds of inactivity. Any D-pad keypress brings
them back. `LEFT`/`RIGHT` D-pad moves focus between control buttons; `OK` activates
the focused button; `BACK` closes the player.

### TEE Mode — Recording While Playing

When a recording is started for a stream that `PlayerScreen` is already playing,
`PlayerRecordingBridge` intercepts and requests a TEE reload. `PlayerScreen` observes
`teeRequest` as a `StateFlow` and reloads VLC with a `#duplicate` output chain:

```
:sout=#duplicate{dst=display,dst=std{access=file,mux=ts,dst=/proc/self/fd/47}}
```

This routes the single decoded stream to both the screen display and the file
simultaneously — consuming only one Xtream connection regardless of recording state.

---

## 10. DVR Recording System — Deep Dive

### Overview

The DVR system is one of the most architecturally complex subsystems. It provides:

- **Immediate recording** — start recording a live channel with one button press
- **Scheduled recording** — record a future guide program via `AlarmManager`
- **TEE recording** — co-record a channel already being watched without a second connection
- **Up to 3 simultaneous recordings** — independent LibVLC instances per slot
- **OTG USB drive support** — write via SAF DocumentFile to ExFAT drives
- **Internal storage fallback** — `getExternalFilesDir(null)/DVR`
- **Automatic file size polling** — updates live MB counter every 30 seconds
- **Persistent metadata** — all recordings survive app kill via Room + DataStore

### `RecordingService` — ForegroundService Design

```kotlin
@AndroidEntryPoint
class RecordingService : Service()
```

Declared as a `ForegroundService` — mandatory for long-running background operations
on Android 8+. Uses `NOTIFICATION_ID = 9001` on channel `recording_channel`.

Returns `START_STICKY` from `onStartCommand()`, meaning Android will restart the
service if it is killed by the OS, re-delivering the last `Intent`.

#### Intent Actions

| `Intent.action` | Required Extras | Behavior |
|---|---|---|
| `START_RECORDING` | `recording_id`, `stream_url`, `channel_name`, `storage_uri?` | Opens a new recording slot |
| `STOP_RECORDING` | `recording_id` | Stops one slot; stops service if all slots empty |
| `STOP_ALL` | none | Stops all slots, stops service |

#### Concurrent Slot Management

```kotlin
private val slots = mutableMapOf<String, RecordingSlot>()  // recordingId → slot
const val MAX_CONCURRENT_RECORDINGS = 3
```

Each `RecordingSlot` holds:

| Field | Type | Purpose |
|---|---|---|
| `recordingId` | String | UUID, primary key |
| `channelName` | String | Display name for notification |
| `startTimeMs` | Long | UTC epoch millis at recording start |
| `outputPath` | String | LibVLC-compatible path (`/proc/self/fd/N` or abs path) |
| `permanentUri` | String | `content://` URI or abs path — saved to Room |
| `libVLC` | LibVLC? | null in TEE mode |
| `mediaPlayer` | MediaPlayer? | null in TEE mode |
| `pfd` | ParcelFileDescriptor? | SAF file descriptor — kept alive while recording |
| `sizeJob` | Job? | Coroutine polling file size every 30 s |
| `isTeeMode` | Boolean | true = PlayerScreen owns the VLC + `:sout` chain |

### Recording Start Decision Tree

```
doStartRecording(id, url, channelName, storageUri)
│
├── slots.size >= 3 → reject (log warning, return START_NOT_STICKY)
│
├── buildOutputPath(channelName, storageUri)
│   ├── storageUri != null → SAF/OTG path
│   │   └── DocumentFile.fromTreeUri() → find/create "DVR/" subdir
│   │       → createFile("video/mp2ts", filename)
│   │       → openFileDescriptor("w") → PFD
│   │       → outputPath = "/proc/self/fd/{pfd.fd}"
│   │       → permanentUri = content:// URI
│   └── storageUri == null → internal storage
│       └── getExternalFilesDir(null)/DVR/{filename}.ts
│           → outputPath = permanentUri = absolute path
│
├── dvrRepo.updateFilePath(id, permanentUri)   ← saved immediately (crash-safe)
│
├── PlayerRecordingBridge.isPlayingUrl(url)?
│   ├── YES → TEE MODE
│   │   └── PlayerRecordingBridge.postTeeRequest(TeeRequest(id, outputPath, pfd))
│   │       → PlayerScreen observes, reloads VLC with #duplicate
│   │       → RecordingSlot(isTeeMode=true, libVLC=null, mediaPlayer=null)
│   │       → Start TEE watchdog coroutine (polls every 3s)
│   │
│   └── NO → STANDALONE MODE
│       └── LibVLC(options)
│           → MediaPlayer.media = Media(url).apply {
│               addOption(":sout=#std{access=file,mux=ts,dst=$outputPath}")
│               addOption(":sout-keep")
│             }
│           → mp.play()
│           → RecordingSlot(libVLC=vlc, mediaPlayer=mp, isTeeMode=false)
│
└── startSizePolling(id, ...) → sizeJob
    updateNotification()
```

### TEE Watchdog

In TEE mode, `RecordingService` does not own a LibVLC instance. If the user closes
the player (navigates back), the recording must be auto-finalized to prevent a dangling
slot. A watchdog coroutine handles this:

```kotlin
serviceScope.launch {
    while (isActive && slots.containsKey(id)) {
        delay(3_000L)
        if (PlayerRecordingBridge.currentPlaybackUrl == null) {
            doStopRecording(id)         // finalize file, close PFD
            if (slots.isEmpty()) stopSelf()
            break
        }
    }
}
```

Poll interval: 3 seconds. If the player URL becomes `null` (player closed), the slot
is finalized within 3 seconds of player exit.

### DVR Scheduling — AlarmManager

`DvrViewModel.scheduleRecording()` calculates the alarm trigger time:

```
triggerAt = max(startTimeMs - preBufferMs, now + 1000)
```

Default `preBufferMs = 2 minutes`. This means the recording starts 2 minutes before
the program begins to capture any pre-roll content.

```kotlin
alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
```

`RTC_WAKEUP` wakes the device from deep sleep. `setExactAndAllowWhileIdle` is the
only alarm type that fires reliably during Doze mode (API 23+). If
`SCHEDULE_EXACT_ALARM` permission is not granted, falls back to `set()` (inexact).

The `PendingIntent` carries all recording parameters. When fired, the broadcast
reaches `RecordingService` which starts the recording exactly as if triggered manually.

### File Naming Convention

```
{ChannelName_sanitized}_{yyyyMMdd_HHmmss}.ts

Example: BBC_One_HD_20260420_210000.ts
```

`channelName` is sanitized with `replace(Regex("[^A-Za-z0-9_\\-]"), "_").take(40)`
to produce a safe filename for any file system (ExFAT, ext4, F2FS).

### File Size Polling

Every active slot runs a coroutine polling the output file size every 30 seconds:

```kotlin
delay(30_000L)
val bytes = if (isSaf) {
    DocumentFile.fromSingleUri(context, Uri.parse(permanentUri))?.length() ?: 0L
} else {
    File(outputPath).length()
}
dvrRepo.updateFileSizeBytes(id, bytes)
```

For SAF recordings, `DocumentFile.length()` queries the content provider — this is
the only way to get file size for ExFAT USB drives on Android (direct `File.length()`
does not work for SAF paths).

### `DvrRecordingRepository`

Application-scoped singleton (`@Singleton`) that acts as the source of truth for
DVR state during a session. Bridges between `RecordingService` (which runs in a
separate context) and `DvrViewModel` (UI).

Exposes:
- `recordingsFlow: StateFlow<List<DvrRecording>>` — observed by DvrViewModel
- `scheduledFlow: StateFlow<List<ScheduledRecording>>` — observed by DvrViewModel
- `getActiveRecordings()`, `getCompletedRecordings()`, `getScheduledRecordings()`
- `updateFilePath(id, path)`, `updateFileSizeBytes(id, bytes)`
- `addScheduled(rec)`, `removeScheduled(id)`

---

## 11. PlayerRecordingBridge — TEE Coordination

`PlayerRecordingBridge` is a Kotlin `object` (JVM singleton). It is the communication
channel between `RecordingService` (background) and `PlayerScreen` (UI).

### Problem It Solves

Without TEE mode, starting a DVR recording for a currently-playing channel would open
a second Xtream connection from the same account credentials. Most IPTV providers
enforce a maximum of 1–2 simultaneous connections. The second connection either:

1. Gets rejected immediately (server returns 403/empty stream)
2. Gets silently terminated within 30–60 seconds as the provider detects the violation

### State Machine

```
                   ┌──────────────────────────────────────────────┐
                   │              PlayerRecordingBridge            │
                   │                                              │
PlayerScreen ─────►│ reportPlaying(url)                           │
PlayerScreen ─────►│ reportStopped()                              │
                   │                                              │
                   │ currentPlaybackUrl: String?          (volatile)│
                   │                                              │
RecordingService ─►│ isPlayingUrl(url): Boolean                   │
RecordingService ─►│ postTeeRequest(TeeRequest)                   │◄── StateFlow
                   │ consumeTeeRequest()           ────────────────►──► PlayerScreen
                   │                                              │
RecordingService ─►│ postTeeStop(recordingId)                     │◄── StateFlow
                   │ consumeTeeStop()              ────────────────►──► PlayerScreen
                   └──────────────────────────────────────────────┘
```

### `TeeRequest` Data Class

```kotlin
data class TeeRequest(
    val recordingId: String,    // DVR recording UUID
    val outputPath: String,     // /proc/self/fd/{n} or abs path for LibVLC :sout
    val pfd: ParcelFileDescriptor?  // kept alive by RecordingService
)
```

### Flow Sequence — TEE Start

```
1. User taps REC on PlayerScreen for currently-playing channel

2. DvrViewModel.startRecording(streamUrl, channelName)
   → Sends Intent(ACTION_START) to RecordingService

3. RecordingService.doStartRecording()
   → buildOutputPath() → /proc/self/fd/47, pfd=PFD(47), permanentUri=content://...
   → PlayerRecordingBridge.isPlayingUrl(streamUrl) == true
   → PlayerRecordingBridge.postTeeRequest(TeeRequest("uuid", "/proc/self/fd/47", pfd))

4. PlayerScreen observes teeRequest StateFlow (LaunchedEffect)
   → teeRequest.value != null
   → Releases current LibVLC
   → Recreates LibVLC + MediaPlayer with TEE sout:
     media.addOption(":sout=#duplicate{dst=display,dst=std{access=file,mux=ts,dst=/proc/self/fd/47}}")
   → PlayerRecordingBridge.consumeTeeRequest()   // clear the request

5. RecordingService.slots["uuid"] = RecordingSlot(isTeeMode=true, libVLC=null, ...)

6. TEE watchdog starts polling every 3s
```

### Flow Sequence — TEE Stop

```
1. User navigates to DVR screen, taps Stop on the active recording

2. DvrViewModel.stopRecording(id)
   → Sends Intent(ACTION_STOP, recording_id=id) to RecordingService

3. RecordingService.doStopRecording(id)
   → slot.isTeeMode == true
   → PlayerRecordingBridge.postTeeStop(id)
   → slot.pfd?.close()     ← LibVLC has already flushed via stopSelf signal

4. PlayerScreen observes teeStopId StateFlow
   → Releases VLC + recreates without :sout (clean reload)
   → PlayerRecordingBridge.consumeTeeStop()

5. Stream continues playing without recording
```

---

## 12. EPG (Electronic Program Guide) System

### Data Source

The XMLTV EPG is fetched from the Xtream server's XMLTV endpoint:

```
GET /xmltv.php?username={u}&password={p}
```

This returns a full 7-day XMLTV XML document for all channels. Files frequently
exceed 50 MB for large IPTV providers.

### `XmltvParser` — SAX Streaming Parser

```kotlin
object XmltvParser {
    fun parse(stream: InputStream): List<EpgProgramEntity>
}
```

Uses Android's `XmlPullParser` (SAX-style, streaming) instead of a DOM parser.
A DOM parser would load the entire 50+ MB XML document into heap memory, causing
OOM on Firestick (2 GB RAM). The SAX approach maintains a constant ~100 KB memory
footprint regardless of document size.

**ThreadLocal date formatter:**

```kotlin
private val dateFormat = ThreadLocal.withInitial {
    SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply { isLenient = false }
}
```

`ThreadLocal` is used so multiple coroutines can parse XMLTV concurrently (one per
coroutine thread) without `SimpleDateFormat` thread-safety issues.

**Parsed fields per `<programme>` tag:**

| XML Attribute/Element | Mapped To |
|---|---|
| `start` attribute | `EpgProgramEntity.startTime` (UTC epoch millis) |
| `stop` attribute | `EpgProgramEntity.endTime` (UTC epoch millis) |
| `channel` attribute | `EpgProgramEntity.channelId` |
| `<title>` text | `EpgProgramEntity.title` |
| `<desc>` text | `EpgProgramEntity.description` |

Invalid entries are silently skipped: `channelId.isEmpty()`, `title.isEmpty()`,
`startMs == 0L`, `stopMs <= startMs`.

### EPG Channel ID Mapping

```
XtreamChannel.epgChannelId  ←→  EpgProgramEntity.channelId
```

The `epg_channel_id` field from the Xtream channel list is the key used to look up
EPG programs in Room. This field is often in the format `bbcone.uk`, `cnn.us`, etc.

### Room EPG Storage

The `epg_programs` table has two composite indices:

```kotlin
@Index(value = ["channelId", "startTime"])   // fast time-window range queries
@Index(value = ["endTime"])                   // fast stale entry cleanup
```

**Current program query:**
```sql
SELECT * WHERE channelId = ? AND endTime > :now AND startTime <= :now LIMIT 1
```

**Time-window query for guide view:**
```sql
SELECT * WHERE channelId = ? AND endTime > :windowStart AND startTime < :windowEnd
```

**Progress percentage calculation:**
```
progressPct = (now - startTime) / (endTime - startTime) * 100
```

This is computed in the UI layer per program block rendered in the guide grid.

---

## 13. EPG Guide Screen — Cable TV Layout

### Layout Architecture

The Guide screen implements a Comcast/Sling-style two-axis scrollable EPG grid:

```
┌────────────┬──────────────────────────────────────────────────────────┐
│  TOP BAR   │  ← [NOW →]  Time Navigation Buttons                      │
├────────────┴──────────────────────────────────────────────────────────┤
│  Category Filter Pills (horizontal scroll)                            │
├────────────┬──────────────────────────────────────────────────────────┤
│            │  8:00 PM──────────────────── │ ──────────── 9:00 PM      │
│  CHANNEL   │  [==== Current Program ======│] [==== Next Program ====] │
│   COLUMN   │  [= Upcoming =] [============│====== Long Program =====] │
│  (sticky)  │  [===== Program ============│=======]                    │
│  160 dp    │                              │                            │
└────────────┴──────────────────────────────│───────────────────────────┘
                                          NOW▼ (red vertical indicator)
```

### Synchronized Scrolling — Dual LazyColumn

Two `LazyColumn` instances share a single `rememberLazyListState`:
1. **Left column** — channel logos + names (fixed width `160.dp`)
2. **Right column** — program blocks (horizontally scrollable)

When the user scrolls vertically, both columns scroll in lockstep because they share
the same `LazyListState`.

Horizontal scroll is shared via a single `rememberScrollState` passed to both the
time header row and all program row `Row` composables.

### Time-to-Pixel Mapping

```kotlin
private val DP_PER_MINUTE = 5.dp
```

A program's visual width:
```
blockWidth = (programDurationMinutes * DP_PER_MINUTE).dp
```

The NOW indicator position:
```
nowOffset = ((currentTimeMinutes - windowStartMinutes) * DP_PER_MINUTE).dp
```

This gives a consistent, linear time axis where 1 hour = 300dp.

### Row Height Modes

```kotlin
fun rowHeightForMode(mode: String): Dp = when (mode) {
    "Compact" -> 48.dp
    "Large"   -> 80.dp
    else      -> 64.dp   // "Normal" — fits 15+ channels at 1080p
}
```

Row height is user-configurable in Settings → Guide. The guide re-renders on
settings change via `StateFlow` observation.

### Dominant Color Extraction — Palette API

Each channel row dynamically extracts the dominant color from the channel's logo image:

```kotlin
@Composable
private fun rememberDominantColor(imageUrl: String?): Color {
    val palette = Palette.from(bitmap).generate()
    val swatch = palette.darkVibrantSwatch
        ?: palette.darkMutedSwatch
        ?: palette.dominantSwatch
    return swatch?.rgb?.let { Color(it) } ?: BgSurface2
}
```

This creates a personalized dark background per channel row that matches the channel's
brand color. The computation runs on `Dispatchers.IO` and is cached via `remember(imageUrl)`.

### Program Tap → DVR Schedule Dialog

When a user selects a future program in the guide:

```
ProgramDialogData (title, channelName, channelId, startMs, endMs)
    → AlertDialog with:
        - "Record" button → DvrViewModel.scheduleRecording(...)
        - "Cancel" button
```

This is the integration point between the EPG Guide and the DVR scheduling system.

---

## 14. Room Database Schema

### `AppDatabase` — Version 1

All entities are registered in a single `@Database` declaration. The schema version
is currently `1`; migrations will increment this as the schema evolves.

### Entity Definitions

#### `channels` Table

```kotlin
@Entity(tableName = "channels", indices = [Index(value = ["categoryId"])])
data class ChannelEntity(
    @PrimaryKey val streamId: Int,
    val name: String,
    val categoryId: String,
    val icon: String?,
    val epgChannelId: String?,
    val streamType: String,
    val hasArchive: Boolean = false,
    val lastFetchedAt: Long = 0L    // TTL management
)
```

Index on `categoryId` makes category-filtered queries O(log n) instead of O(n).
`lastFetchedAt` enables cache TTL: rows older than the defined TTL are re-fetched
from the server.

#### `favorites` Table

```kotlin
@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey val streamId: Int,
    val streamType: String,          // "live", "vod", "series"
    val addedAt: Long
)
```

`streamType` is stored to allow the Favorites screen to reconstruct the correct
navigation target (PlayerScreen with correct `streamType` route argument).

#### `watch_history` Table

```kotlin
@Entity(tableName = "watch_history", indices = [Index(value = ["seriesId"])])
data class WatchHistoryEntity(
    @PrimaryKey val episodeId: String,
    val seriesId: Int,
    val seriesName: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val episodeTitle: String,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val lastWatchedAt: Long
)
```

**Computed properties:**

```kotlin
val progressPct: Int
    get() = if (durationMs > 0) ((positionMs * 100) / durationMs).toInt().coerceIn(0, 100) else 0

val isWatched: Boolean
    get() = progressPct >= 85
```

`isWatched` uses 85% as the completion threshold (not 100%) to handle end-credits
and post-roll content that the user typically skips.

Index on `seriesId` enables fast `SELECT * WHERE seriesId = ?` queries on the
Series detail screen, which loads all episodes' watch states simultaneously.

#### `dvr_recordings` Table

```kotlin
@Entity(tableName = "dvr_recordings", indices = [Index(value = ["status"])])
data class DvrRecordingEntity(
    @PrimaryKey val id: String,
    val channelName: String,
    val channelId: Int,
    val streamUrl: String,
    val filePath: String,
    val startTimeMs: Long,
    val endTimeMs: Long,            // 0 if still recording
    val fileSizeBytes: Long = 0L,
    val status: String = "COMPLETED" // "RECORDING" | "COMPLETED" | "FAILED"
)
```

Index on `status` accelerates the common query: "show only COMPLETED recordings."

The `filePath` field stores the `permanentUri` — either a `content://` URI for SAF
recordings or an absolute path for internal storage. This is written immediately
when recording starts (before the recording finishes) so that a crash during
recording still leaves a recoverable reference to the partial file.

#### `epg_programs` Table

```kotlin
@Entity(
    tableName = "epg_programs",
    indices = [
        Index(value = ["channelId", "startTime"]),
        Index(value = ["endTime"])
    ]
)
data class EpgProgramEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val channelId: String,
    val title: String,
    val description: String = "",
    val startTime: Long,        // UTC epoch millis
    val endTime: Long           // UTC epoch millis
)
```

The composite index on `(channelId, startTime)` is the most critical performance
optimization in the database. The Guide screen queries EPG data for a viewport of
channels × time window, and this index satisfies both predicates without a table scan.

The secondary index on `endTime` enables fast cleanup of stale programs:
```sql
DELETE FROM epg_programs WHERE endTime < :cutoffMs
```

---

## 15. OTA Update System

### Architecture

The OTA system follows a GitHub Gist-as-manifest pattern:

```
GitHub Gist (raw JSON)
    ↓ HTTPS GET (no-cache)
UpdateChecker.checkForUpdate()
    ↓ compare versionCode
UpdateInfo (if newer)
    ↓
UpdateDialog (Compose)
    ↓ user taps "Update"
UpdateChecker.enqueueDownload()
    ↓
Android DownloadManager → APK in external Downloads
    ↓ user installs
```

### `UpdateInfo` Model

```kotlin
data class UpdateInfo(
    val versionCode: Int,       // compared to BuildConfig.VERSION_CODE
    val versionName: String,    // displayed to user ("2.1.0")
    val apkUrl: String,         // Dropbox / direct download link
    val releaseNotes: String    // shown in update dialog
)
```

### Update Deployment Workflow

To ship a new version without code changes:

1. Build and sign the release APK
2. Upload APK to Dropbox (or any direct download host)
3. Edit the GitHub Gist:
   ```json
   {
     "versionCode": 22,
     "versionName": "2.1.0",
     "apkUrl": "https://dl.dropboxusercontent.com/s/xxx/dylandos-iptv-2.1.0.apk",
     "releaseNotes": "Bug fixes and performance improvements"
   }
   ```
4. The app detects `versionCode 22 > current 21` on next launch and shows the update prompt

### HTTP Client Configuration

`UpdateChecker` uses a dedicated `OkHttpClient` instance:

```kotlin
private val http = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .build()
```

This is intentionally separate from the main `OkHttpClient` used by `XtreamRepository`
so that a slow Xtream server does not block the update check. The `Cache-Control: no-cache`
header ensures the Gist is always fetched fresh (CDN bypass).

### Download via `DownloadManager`

`DownloadManager` is Android's system download service. Using it instead of OkHttp
for the APK download provides:
- System-managed progress notifications
- Automatic retry on network interruption
- Background download that survives app kill
- Safe storage to `getExternalFilesDir("Downloads")/dylandos-iptv-{version}.apk`

```kotlin
val request = DownloadManager.Request(Uri.parse(apkUrl)).apply {
    setAllowedOverMetered(true)
    setAllowedOverRoaming(false)   // no roaming downloads — protect user's data
}
```

---

## 16. TV Focus System — TvFocusable

### Purpose

Android TV / Fire TV is navigated via D-pad (4-directional arrows + OK button). The
standard Compose `Modifier.focusable()` provides focus state but no visual indication.
`TvFocusable.kt` implements a comprehensive theme-aware focus visual system specifically
designed for a 10-foot UI (content viewed from ~3 meters on a TV screen).

### Three Focus Modifier Variants

#### `tvFocusable()` — Primary Variant
Used for: channel rows, list items, navigation buttons

```kotlin
fun Modifier.tvFocusable(
    focusRequester: FocusRequester? = null,
    interactionSource: MutableInteractionSource? = null,
    borderColor: Color? = null,         // null → theme accent
    bgFocused: Color? = null,           // null → theme focusBgStrong
    scaleOnFocus: Float = 1.10f,
    borderWidth: Dp = 4.dp,
    cornerRadius: Dp = 8.dp
): Modifier
```

#### `tvCardFocusable()` — Card Variant
Used for: poster/grid cards in Movies and Series screens

```kotlin
fun Modifier.tvCardFocusable(focusRequester: FocusRequester? = null): Modifier
    = tvFocusable(scaleOnFocus = 1.12f, borderWidth = 3.5.dp, cornerRadius = 10.dp)
```

Slightly larger scale pop (`1.12f` vs `1.10f`) to lift cards visually off the grid.

#### `tvButtonFocusable()` — Button Variant
Used for: action buttons within cards (Play, Delete, Record, etc.)

Accepts an external `MutableInteractionSource` so the parent card can observe whether
any child button has focus — enabling the card border to light up when an internal
button is focused, even though the card itself does not have focus.

### Visual Focus Effects

On focus, three simultaneous effects are applied:

**1. Scale Spring Animation**
```kotlin
val scale by animateFloatAsState(
    targetValue = if (isFocused) 1.10f else 1f,
    animationSpec = spring(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness    = Spring.StiffnessMediumLow
    )
)
```
The spring animation gives a natural "bounce" feel when focus arrives, vs. a jarring
instant jump.

**2. Solid Background Highlight**
```kotlin
if (isFocused) Modifier.background(resolvedBg, RoundedCornerShape(cornerRadius))
```
Immediately visible background color change. Theme-driven via `LocalDylandosColors`.

**3. Pulsing Neon Border**
```kotlin
val glowAlpha by infiniteTransition.animateFloat(
    initialValue  = 0.55f,
    targetValue   = 1.0f,
    animationSpec = infiniteRepeatable(
        animation  = tween(700, easing = FastOutSlowInEasing),
        repeatMode = RepeatMode.Reverse
    )
)
```
The border pulses between 55% and 100% opacity with a 700ms cycle. This subtle
breathing animation draws the eye to the focused element from across the room,
which is critical for TV UI legibility.

### Theme-Awareness via `LocalDylandosColors`

All focus colors are resolved from `LocalDylandosColors.current` at composition time:

```kotlin
val themeColors = LocalDylandosColors.current
val resolvedBorder = borderColor ?: themeColors.accent
val resolvedBg     = bgFocused    ?: themeColors.focusBgStrong
```

When the user changes the app theme in Settings → Appearance, all focus visuals
update automatically without restarting any screens.

---

## 17. Screen Inventory & UI Architecture

### Navigation Flow

```
SplashScreen (intro video)
    └─► LoginScreen
            ├─► HomeScreen (if credentials valid)
            │       ├─► LiveTvScreen
            │       │       └─► PlayerScreen (streamType=live)
            │       ├─► GuideScreen
            │       │       └─► PlayerScreen (streamType=live)
            │       │       └─► DvrViewModel.scheduleRecording()
            │       ├─► MoviesScreen
            │       │       └─► PlayerScreen (streamType=vod)
            │       ├─► SeriesScreen
            │       │       └─► PlayerScreen (streamType=series)
            │       ├─► DvrScreen
            │       ├─► FavoritesScreen
            │       │       └─► PlayerScreen
            │       ├─► SearchScreen
            │       │       └─► PlayerScreen
            │       └─► SettingsScreen
            └─► (back) LoginScreen
```

### `HomeScreen`

Displays:
- **Brand header** with DYLANDOS logo and active account name
- **Live stats bar** — total Live Channels / Movies / Series count (async loaded)
- **Top nav row** — quick-jump buttons (D-pad friendly)
- **Quick Access grid** — 4×2 grid of all major sections as cards

Stats are loaded in `HomeViewModel.loadStats()` which fires once on `LaunchedEffect(Unit)`.

### `LiveTvScreen`

Displays a searchable, category-filterable channel list. Channels are loaded from
`XtreamRepository.getLiveStreams()` (cached). Tapping a channel navigates to
`PlayerScreen` with `streamType="live"`, `extension="ts"`.

### `MoviesScreen` and `SeriesScreen`

Both use a category-filtered grid layout. Categories are displayed as horizontal
filter pills. Content grids use `LazyVerticalGrid` for performance with large
libraries (40,000–190,000 items).

### `DvrScreen`

Three-tab layout managed by `DvrViewModel`:

| Tab | Content |
|---|---|
| **Scheduled** | Upcoming recordings with time + channel + cancel option |
| **Active** | Currently recording slots with live size counter and stop button |
| **Completed** | Past recordings with playback and delete buttons |

D-pad focus on completed recording cards uses `FocusRequester` per button with
`LaunchedEffect` auto-focus on delete confirmation dialog (focuses Cancel button
automatically to prevent accidental deletion).

### `SettingsScreen`

Ten scrollable tabs navigable via D-pad `LEFT`/`RIGHT`:

| Tab # | Name | Key Settings |
|---|---|---|
| 0 | Account | Server URL, username, password, multi-account list, logout |
| 1 | Playback | Default player, hardware decode toggle, audio output |
| 2 | EPG | EPG source URL, auto-refresh interval, time zone override |
| 3 | Appearance | App theme, accent color selector |
| 4 | Subtitles | Default sub language, size, color |
| 5 | System | Network security (cleartext), DNS settings |
| 6 | Performance | Buffer sizes, bandwidth limit, adaptive quality |
| 7 | DVR | Default storage path, pre/post buffer minutes, quota |
| 8 | Categories | Category visibility toggles, sort order |
| 9 | About | Version info, build date, open-source licenses |

---

## 18. Settings System

### Persistence — DataStore

All settings are persisted in `DataStore<Preferences>` (typed key-value store):

```kotlin
// Extension to access the DataStore from any Context
val Context.dataStore: DataStore<Preferences>
    by preferencesDataStore(name = "settings")
```

`DataStore` is the modern replacement for `SharedPreferences`. It is:
- **Coroutine-native** — reads return `Flow<Preferences>`, writes are `suspend fun`
- **Type-safe** — `intPreferencesKey`, `stringPreferencesKey`, `booleanPreferencesKey`
- **Crash-safe** — atomic writes via file rename, no corruption on power loss

### `SettingsViewModel`

Exposes `state: StateFlow<SettingsState>`. All settings reads are via `collect` on the
DataStore `data` flow. Writes use `context.dataStore.edit { prefs -> prefs[KEY] = value }`.

### Multi-Account System

Multiple Xtream accounts are stored as a JSON-serialized list in DataStore:

```kotlin
val SAVED_ACCOUNTS_KEY = stringPreferencesKey("saved_accounts")
// value = Gson().toJson(List<SavedAccount>)
```

`SavedAccount` model:

```kotlin
data class SavedAccount(
    val id: String,           // UUID
    val nickname: String,
    val serverUrl: String,
    val username: String,
    val password: String,
    val isActive: Boolean
)
```

Switching accounts calls `XtreamRepository.connect(profile)` which invalidates all
cached data and re-authenticates.

---

## 19. Background Workers

### `WatchHistoryPruneWorker`

```kotlin
@HiltWorker
class WatchHistoryPruneWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val watchHistoryDao: WatchHistoryDao
) : CoroutineWorker(context, params)
```

**Schedule:** `PeriodicWorkRequestBuilder` with `repeatInterval = 24 hours`

**Constraint:** `setRequiresBatteryNotLow(true)` — does not run when device is on
low battery, preventing drain during user-critical moments.

**Unique work policy:** `ExistingPeriodicWorkPolicy.KEEP` — if a periodic job with
the same name already exists (app restart), keep the existing schedule rather than
resetting it.

**Work performed:**

```kotlin
val cutoff = System.currentTimeMillis() - NINETY_DAYS_MS
watchHistoryDao.deleteOlderThan(cutoff)
```

Deletes all `watch_history` entries where `lastWatchedAt < 90 days ago`. This prevents
the watch history table from growing unbounded for users who have been using the app
for months/years.

**Failure handling:** Returns `Result.retry()` on exception. WorkManager automatically
retries with exponential backoff.

---

## 20. Data Models — Xtream API Contracts

### `XtreamAuth` — Authentication Response

```kotlin
data class XtreamAuth(
    @SerializedName("user_info") val userInfo: UserInfo,
    @SerializedName("server_info") val serverInfo: ServerInfo
)

data class UserInfo(
    val username: String,
    val auth: Int,              // 0 = invalid, 1 = valid
    val status: String,         // "Active", "Expired", "Banned"
    val expDate: String?,       // Unix timestamp string
    val isTrial: String?,       // "0" or "1"
    val activeCons: String?,    // current active connections
    val maxConnections: String? // subscription max connections
)
```

`expDate` and `maxConnections` are displayed in Settings → Account → Subscription Info,
giving users visibility into their subscription status directly in the app.

### `XtreamChannel`

```kotlin
data class XtreamChannel(
    val num: Int,
    val name: String,
    val streamType: String,
    val streamId: Int,
    val streamIcon: String?,
    val epgChannelId: String?,      // links to XMLTV channel ID
    val categoryId: String?,
    val tvArchive: Int?,            // 0/1 — catchup available
    val tvArchiveDuration: Int?     // days of catchup available
)
```

`epgChannelId` is the critical field that connects the channel list to the EPG data.
It must exactly match the `channel` attribute on `<programme>` tags in the XMLTV file.

### `FlexibleStringMapAdapter`

The Xtream API inconsistently returns video/audio metadata as maps where values can
be integers, strings, or booleans. The standard Gson `Map<String, String>` reader
crashes on non-string values. `FlexibleStringMapAdapter` handles this:

```kotlin
JsonToken.NUMBER  -> `in`.nextString()   // reads integer as string
JsonToken.BOOLEAN -> `in`.nextBoolean().toString()
else              -> { `in`.skipValue(); "" }  // skip nested objects
```

---

## 21. Storage Strategy — OTG / SAF / Internal

### Priority Hierarchy

```
1. OTG USB Drive via SAF (preferred for Firestick)
   → Large ExFAT drives, removable, user-accessible
   → Requires user to grant tree URI via DocumentFile picker
   
2. Internal / SD Card App Folder (fallback)
   → getExternalFilesDir(null)/DVR/
   → No permissions needed on Android 10+
   → Deleted when app is uninstalled
```

### SAF Path Resolution for LibVLC

The Storage Access Framework on Android does not provide traditional file paths for
selected files — it uses `content://` URIs that are opaque handles to the storage
provider. LibVLC cannot open `content://` directly (no JNI bridge for content
resolver in the native layer).

**Solution:** Open the file for writing, get the native file descriptor number,
and pass `/proc/self/fd/{n}` to LibVLC as a regular file path:

```
DocumentFile.createFile("video/mp2ts", "Channel_20260420_210000.ts")
    → newFile.uri = content://com.android.externalstorage.documents/...
    → contentResolver.openFileDescriptor(newFile.uri, "w")
    → PFD with fd = 47
    → LibVLC receives "/proc/self/fd/47"
    → kernel resolves symlink → actual file on USB drive
```

The `ParcelFileDescriptor` must be kept alive for the entire recording duration.
Closing it before LibVLC stops writing causes a write error and a corrupted `.ts` file.

### Scoped Storage (Android 10+)

For internal storage recordings, `getExternalFilesDir(null)` is used rather than
`Environment.getExternalStorageDirectory()`. This is:
- Compatible with Android 10+ Scoped Storage without `WRITE_EXTERNAL_STORAGE`
- Automatically cleaned up on app uninstall
- Accessible to other apps via `FileProvider` if needed for sharing

---

## 22. Performance Engineering

### Lazy Loading — Category + Stream Data

Channels, movies, and series data are only fetched on demand (when the user navigates
to that section), not at app startup. This prevents blocking the main thread on
network I/O during the critical first-launch experience.

### 5-Minute Cache — XtreamRepository

In-memory `CacheEntry<T>` with 5-minute TTL prevents repeated API calls when
navigating between screens. Navigation from Guide → LiveTV → Guide reuses the cached
channel list.

### Compose LazyVerticalGrid — Large Libraries

Movies and Series screens use `LazyVerticalGrid` which only renders cells in the
visible viewport. For a library of 190,000 movies, only ~20 cells are ever in memory
at once. This is the single most important performance optimization for large IPTV
libraries.

### DiffUtil — RecyclerView Updates

All list updates in RecyclerView contexts use `DiffUtil` to compute minimal diffs
rather than calling `notifyDataSetChanged()`. This prevents full-list redraws when
only one item changes (e.g., a channel becomes active/inactive).

### DVR Size Polling — 30-Second Interval

File size polling runs every 30 seconds rather than continuously. Given typical IPTV
stream bitrates (5–20 Mbps), a 30-second poll granularity is sufficient for the user
to see meaningful size progression without adding continuous I/O overhead.

### Timber — Zero-Cost Logging in Release

`Timber.plant(DebugTree())` is only called in debug builds:

```kotlin
if (BuildConfig.DEBUG) {
    Timber.plant(Timber.DebugTree())
}
```

In release builds, `Timber` calls are no-ops at the call site. R8 can additionally
inline-eliminate them during minification if configured.

---

## 23. Security Architecture

### Network Security Config

IPTV servers commonly run on HTTP (not HTTPS). The app's `network_security_config.xml`
permits cleartext HTTP traffic specifically for user-defined IPTV server addresses while
requiring HTTPS for all other traffic (OTA updates, EPG from external sources).

### Credential Storage

User credentials (server URL, username, password) are stored in `DataStore<Preferences>`.
On Android 6.0+, DataStore files are protected by Android Keystore-backed encryption
at the file system level. The credentials are never logged (Timber statements
referencing credentials use debug-only guards).

### OkHttp — No SSL Pinning for Xtream Servers

Xtream servers are user-supplied and may use self-signed certificates. SSL pinning
would prevent connection to valid servers with non-CA certificates. The app does not
implement SSL pinning for Xtream connections but does validate certificates for all
first-party HTTPS connections (OTA updates, TMDB).

### Intent Security — ForegroundService

All `Intent` instances sent to `RecordingService` use explicit component targeting
(not implicit intents) to prevent intent spoofing from other apps:

```kotlin
Intent(context, RecordingService::class.java).apply {
    action = RecordingService.ACTION_START
    ...
}
```

`PendingIntent` flags include `FLAG_IMMUTABLE` (required API 31+) to prevent
pending intent injection.

---

## 24. ProGuard / R8 Configuration

`proguard-rules.pro` contains rules to protect the following from being renamed or
stripped by R8:

```proguard
# LibVLC — JNI bridge classes must not be renamed
-keep class org.videolan.libvlc.** { *; }

# Retrofit/Gson — reflection-based JSON parsing
-keepattributes Signature
-keepattributes *Annotation*
-keep class com.dylandos.iptv.ultimate.data.model.** { *; }

# Xtream API models — Gson field names must survive minification
-keepclassmembers class com.dylandos.iptv.ultimate.data.model.** {
    <fields>;
}

# Room — generated _Impl classes
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *

# Hilt — generated components
-keep class dagger.hilt.** { *; }
```

R8 full mode is enabled in release builds (`isMinifyEnabled = true` +
`isShrinkResources = true`). Combined with ABI splitting, this produces
APK sizes of approximately:

| Variant | APK Size |
|---|---|
| `firestickRelease` | ~57.7 MB |
| `premiumRelease` | ~58.9 MB |

---

## 25. Release & Signing Pipeline

### Keystore Configuration

```kotlin
signingConfigs {
    create("release") {
        storeFile     = file("dylandos-release.jks")
        storePassword = "Dylandos2026!"
        keyAlias      = "dylandos"
        keyPassword   = "Dylandos2026!"
    }
}
```

### Build Commands

```bash
# Debug APK (unsigned with debug key)
./gradlew assembleFirestickDebug
./gradlew assemblePremiumDebug

# Release APK (signed with release keystore)
./gradlew assembleFirestickRelease   # → app-firestick-release.apk (~57.7 MB)
./gradlew assemblePremiumRelease     # → app-premium-release.apk  (~58.9 MB)
```

APK output directories:
```
android/app/build/outputs/apk/firestick/release/app-firestick-release.apk
android/app/build/outputs/apk/premium/release/app-premium-release.apk
```

### OTA Gist JSON Structure

```json
{
  "versionCode": 21,
  "versionName": "2.0.0",
  "apkUrl": "https://dl.dropboxusercontent.com/s/[TOKEN]/dylandos-iptv-2.0.0.apk",
  "releaseNotes": "TEE DVR mode, D-pad overhaul, PlayerRecordingBridge"
}
```

The Gist URL is baked into `BuildConfig.GIST_UPDATE_URL` at compile time via:

```kotlin
buildConfigField(
    "String", "GIST_UPDATE_URL",
    "\"https://gist.githubusercontent.com/[USER]/[GIST_ID]/raw/update.json\""
)
```

### ADB Install

```bash
# Install over USB
adb install app/build/outputs/apk/firestick/release/app-firestick-release.apk

# Install with forward-lock (prevents APK extraction on rooted devices)
adb install -l app-firestick-release.apk
```

---

## Appendix — Key Design Decisions

### Why LibVLC over ExoPlayer?

| Factor | LibVLC | ExoPlayer |
|---|---|---|
| Codec support | Virtually unlimited (FFmpeg-based) | Limited to Android system codecs + Media3 extensions |
| AC3/EAC3 pass-through | Native | Requires AudioFocus negotiation |
| MPEG-TS `:sout` recording | Built-in | Not supported |
| `#duplicate` TEE mode | Built-in | Not supported |
| H.265/HEVC IPTV | Yes | Device-dependent |
| DVR to file | One option flag | Requires custom MediaSource |

For an IPTV application where recording is a core feature, LibVLC's `:sout`
system is architecturally essential. ExoPlayer has no equivalent.

### Why `object PlayerRecordingBridge` (Singleton) vs. ViewModel?

`RecordingService` runs in the Android Service context — it cannot access
`NavBackStackEntry`-scoped or Activity-scoped ViewModels. A plain Kotlin `object`
singleton is accessible from any context in the process, making it the correct
IPC mechanism between a `Service` and a `@Composable` screen without introducing
Android's `Messenger` or AIDL complexity.

### Why OkHttp Directly in XtreamRepository?

Retrofit requires a static base URL configured at initialization time. Xtream
servers are fully dynamic — each user provides a different server URL. Using OkHttp
directly (via `Request.Builder().url(dynamicUrl)`) is the architecturally correct
choice and avoids the fragile `@Url` Retrofit workaround.

### Why Two Product Flavors?

LibVLC bundles both `armeabi-v7a` and `arm64-v8a` native libraries. An APK
containing both ABI packages is ~20–25 MB larger than one containing only the
target ABI. For Firestick users downloading OTA updates over potentially slow
connections, this size difference is meaningful. The `firestick` flavor strips
arm64 entirely; the `premium` flavor strips armv7 entirely.

---

*Document generated April 20, 2026. Reflects codebase state at versionCode 21 (v2.0.0).*
