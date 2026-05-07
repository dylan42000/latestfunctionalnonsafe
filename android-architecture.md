# DYLANDOS IPTV ULTIMATE — Android Deep Dive Architecture

> **Version:** 3.5.0 (versionCode 42) · **Date:** May 2, 2026  
> **Package:** `com.dylandos.iptv.ultimate`  
> **Min SDK:** 21 (Android 5.0) · **Target SDK:** 34 · **Compile SDK:** 35

---

## Table of Contents

1. [App Identity & Build Configuration](#1-app-identity--build-configuration)
2. [Architecture Pattern](#2-architecture-pattern)
3. [Module & Package Structure](#3-module--package-structure)
4. [Dependency Injection (Hilt)](#4-dependency-injection-hilt)
5. [Data Layer](#5-data-layer)
6. [Network Layer — Xtream Codes API](#6-network-layer--xtream-codes-api)
7. [Media Playback Layer](#7-media-playback-layer)
8. [DVR / Recording System](#8-dvr--recording-system)
9. [UI Layer — Jetpack Compose Screens](#9-ui-layer--jetpack-compose-screens)
10. [Navigation Graph](#10-navigation-graph)
11. [TV Focus System](#11-tv-focus-system)
12. [OTA Update System](#12-ota-update-system)
13. [Background Workers](#13-background-workers)
14. [Permissions & Manifest](#14-permissions--manifest)
15. [Build Variants & Flavors](#15-build-variants--flavors)
16. [Dependency Catalog](#16-dependency-catalog)
17. [Key Design Decisions & Notes](#17-key-design-decisions--notes)

---

## 1. App Identity & Build Configuration

| Field | Value |
|---|---|
| Application ID | `com.dylandos.iptv.ultimate` |
| Version Name | `3.5.0` |
| Version Code | `42` |
| Min SDK | 21 (Android 5.0 Lollipop) |
| Target SDK | 34 (Android 14) |
| Compile SDK | 35 |
| JVM Target | Java 17 |
| Kotlin Version | 2.0.21 |
| Annotation Processing | KSP (replaces KAPT — ~40% faster) |
| Signing Keystore | `dylandos-release.jks` |
| ABI Support | `armeabi-v7a` (Firestick) · `arm64-v8a` (Premium) · `x86/x86_64` (debug only) |
| OTA URL | GitHub Gist `6056e65b41641393abf585cecbd92d07` via `BuildConfig.GIST_UPDATE_URL` |

### Gradle Plugins

```
com.android.application
org.jetbrains.kotlin.android
org.jetbrains.kotlin.plugin.compose  (2.0.21)
org.jetbrains.kotlin.plugin.serialization  (2.0.21)
com.google.dagger.hilt.android
com.google.devtools.ksp
```

---

## 2. Architecture Pattern

The app is a clean **MVVM (Model-View-ViewModel)** architecture layered as follows:

```
┌──────────────────────────────────────────────────┐
│  UI Layer  (Jetpack Compose Screens + ViewModels) │
│  — Unidirectional data flow: State → UI → Events  │
├──────────────────────────────────────────────────┤
│  Domain/Repository Layer                          │
│  — XtreamRepository, DvrRecordingRepository,      │
│    ContentFilterRepository, SafeRepositoryCall    │
├──────────────────────────────────────────────────┤
│  Data Sources                                     │
│  — Room (SQLite)       Retrofit (Xtream API)      │
│  — DataStore (prefs)   XMLTV Parser               │
│  — LibVLC / Media3     OkHttp                     │
└──────────────────────────────────────────────────┘
```

- **ViewModels** hold `StateFlow`/`MutableStateFlow` UI state and expose it as immutable `StateFlow<UiState>`.
- **Repositories** are the single source of truth — they decide whether to serve data from Room cache or fetch fresh from the network.
- **Screens** are pure Composables that observe state and forward user events back to the ViewModel.
- Hilt injects all dependencies top-to-bottom.

---

## 3. Module & Package Structure

```
com.dylandos.iptv.ultimate
├── DylandosApp.kt                  # @HiltAndroidApp Application class
├── data/
│   ├── db/
│   │   ├── AppDatabase.kt          # Room v8 database
│   │   ├── dao/
│   │   │   └── Daos.kt             # ChannelDao, FavoriteDao, WatchHistoryDao,
│   │   │                           #   DvrRecordingDao, EpgProgramDao, VodResumeDao
│   │   └── entity/
│   │       └── Entities.kt         # ChannelEntity, FavoriteEntity, WatchHistoryEntity,
│   │                               #   DvrRecordingEntity, EpgProgramEntity, VodResumeEntity
│   ├── filter/
│   │   └── ContentFilterRepository.kt
│   ├── model/
│   │   ├── XtreamModels.kt         # XtreamAuth, XtreamCategory, XtreamChannel,
│   │   │                           #   XtreamMovie, XtreamSeries, XtreamMovieInfo, …
│   │   ├── UpdateInfo.kt           # OTA update payload model
│   │   └── SavedAccount.kt         # Xtream account credentials model
│   ├── network/
│   │   ├── XtreamApiService.kt     # Retrofit interface — all Xtream API endpoints
│   │   ├── XtreamRepository.kt     # Caching gateway for all Xtream calls
│   │   ├── XmltvParser.kt          # SAX parser for XMLTV EPG feeds
│   │   ├── UpdateChecker.kt        # GitHub Gist OTA checker + DownloadManager
│   │   └── TmdbApiService.kt       # TMDB metadata enrichment
│   ├── repository/
│   │   ├── DvrRecordingRepository.kt  # DVR recording CRUD + active-slot tracking
│   │   └── SafeRepositoryCall.kt      # Extension: wraps network calls in try/catch Result<T>
│   └── util/
│       ├── StorageDetector.kt      # OTG/USB path resolution for DVR
│       ├── SeriesInfoHelpers.kt    # Season/episode parsing helpers
│       └── CategorySort.kt         # Custom category ordering logic
├── di/
│   ├── NetworkModule.kt            # OkHttp, Retrofit, Gson — @SingletonComponent
│   └── DatabaseModule.kt           # Room database + all DAOs — @SingletonComponent
├── player/
│   ├── LibVlcFactory.kt            # LibVLC instance builder (Live/VOD/Recording profiles)
│   └── subtitle/
│       ├── LibVlcSubtitleManager.kt # Subtitle track enumeration + selection
│       └── SubtitlePickerSheet.kt   # Bottom-sheet Composable for subtitle selection
├── service/
│   ├── RecordingService.kt         # Foreground service — DVR recording engine
│   └── PlayerRecordingBridge.kt    # TEE mode: shares live VLC stream with DVR
├── ui/
│   ├── MainActivity.kt             # Single-activity host
│   ├── components/
│   │   └── TvFocusable.kt          # Generic TV-focusable wrapper component
│   ├── focus/
│   │   ├── DylandosFocusSystem.kt  # `dylandosFocusable` Modifier — animated border + scale
│   │   ├── FocusStateRepository.kt # Global focus state tracking
│   │   └── KeyEventRouter.kt       # D-pad key event routing
│   ├── navigation/
│   │   ├── Navigation.kt           # NavGraph + Screen sealed class
│   │   ├── NavExtensions.kt        # NavController extension helpers
│   │   └── SeriesPlayerRoute.kt    # Series episode deep-link route builder
│   ├── player/
│   │   └── PipController.kt        # Picture-in-Picture enter/exit logic
│   ├── screens/
│   │   ├── splash/                 # SplashScreen + SplashViewModel
│   │   ├── login/                  # LoginScreen + LoginViewModel (Xtream auth)
│   │   ├── home/                   # HomeScreen + HomeViewModel (dashboard)
│   │   ├── livetv/                 # LiveTvScreen + LiveTvViewModel
│   │   ├── guide/                  # GuideScreen + GuideViewModel + EpgCanvasGrid
│   │   ├── movies/                 # MoviesScreen + MoviesViewModel
│   │   ├── series/                 # SeriesScreen + SeriesViewModel
│   │   ├── player/                 # PlayerScreen + PlayerViewModel (LibVLC + Media3)
│   │   ├── dvr/                    # DvrScreen + DvrViewModel + DvrStorageViewModel +
│   │   │                           #   DvrStoragePickerScreen + DvrStorageOption +
│   │   │                           #   FireOsUsbSetupDialog
│   │   ├── favorites/              # FavoritesScreen (no dedicated ViewModel — uses shared)
│   │   ├── search/                 # SearchScreen + SearchViewModel
│   │   └── settings/               # SettingsScreen + SettingsViewModel
│   ├── theme/
│   │   ├── AppTheme.kt             # MaterialTheme composition
│   │   ├── Theme.kt                # Dark/Light theme definitions
│   │   ├── Color.kt                # Brand colors (DylandosCyan #00D4FF, etc.)
│   │   └── Type.kt                 # Typography scale
│   ├── update/
│   │   ├── UpdateViewModel.kt      # OTA update flow coordinator
│   │   ├── UpdateDialog.kt         # "New version available" dialog Composable
│   │   └── WhatsNewDialog.kt       # Changelog / What's New bottom sheet
│   └── util/
│       └── DvrStoragePickerIntents.kt  # SAF intent builders for OTG storage
└── workers/
    ├── ScheduledRecordingWorker.kt # HiltWorker — fires recording at scheduled time
    └── WatchHistoryPruneWorker.kt  # HiltWorker — prunes stale watch history rows
```

---

## 4. Dependency Injection (Hilt)

The app uses **Dagger Hilt 2.51.1** with KSP for annotation processing.

### Application Entry Point

```kotlin
@HiltAndroidApp
class DylandosApp : Application(), Configuration.Provider, ImageLoaderFactory
```

`DylandosApp` implements:
- `Configuration.Provider` — manual WorkManager initialization (startup provider removed from manifest to prevent double-init).
- `ImageLoaderFactory` (Coil 2.x API) — memory cache capped at 8% of RAM to prevent OOM on Firestick 2 GB devices.
- Global crash handler writing to `crash_log.txt` in `filesDir`.

### Modules

| Module | Scope | Provides |
|---|---|---|
| `NetworkModule` | `@Singleton` | `OkHttpClient` (HTTP/2, disk cache, logging), `Gson` (lenient), `Retrofit` + `XtreamApiService`, `TmdbApiService` |
| `DatabaseModule` | `@Singleton` | `AppDatabase` (Room v8), all 6 DAOs, `DataStore<Preferences>` |

---

## 5. Data Layer

### Room Database — `AppDatabase` (v8)

The database has evolved through 8 schema versions with explicit migrations to preserve DVR recording history across app updates.

| Table | Entity | Purpose |
|---|---|---|
| `channels` | `ChannelEntity` | Live TV channel cache; indexed on `categoryId`; tracks `lastFetchedAt` for TTL |
| `favorites` | `FavoriteEntity` | Cross-type favorites (live/vod/series); sorted by `addedAt` |
| `watch_history` | `WatchHistoryEntity` | Per-episode resume position; indexed on `seriesId`; `isWatched` at ≥85% |
| `dvr_recordings` | `DvrRecordingEntity` | Persists all DVR records (RECORDING / COMPLETED / FAILED); composite index on `(status, startTimeMs)` for fast Active/Completed queries |
| `epg_programs` | `EpgProgramEntity` | 7-day XMLTV EPG storage; Room-indexed for fast guide queries |
| `vod_resume` | `VodResumeEntity` | Per-movie resume position written every 30 s + on stop; `isWatched` at ≥90% |

**Migration history:**
- v1→v2: added `WatchHistoryEntity` + `lastFetchedAt` on channels
- v2→v3: added `categoryId` index on channels
- v3→v4: added `DvrRecordingEntity`
- v4→v5: added `EpgProgramEntity` for 7-day EPG
- v5→v6: no-op migration — protects `dvr_recordings` from destructive wipe
- v6→v7: added DVR composite indexes `(status,startTimeMs)`
- v7→v8: added `vod_resume` table

### DataStore

`DataStore<Preferences>` stores:
- Xtream server URL, username, password
- DVR storage URI (SAF-persisted tree URI for OTG)
- User preferences (player selection, theme, etc.)

### Repositories

| Repository | Responsibilities |
|---|---|
| `XtreamRepository` | Caches categories + streams from Xtream API into Room; serves from cache with configurable TTL |
| `DvrRecordingRepository` | In-memory active slot tracking + Room persistence for completed/failed records; exposes `activeCount()` |
| `ContentFilterRepository` | Per-user content filters (category hide, adult lock) |

`SafeRepositoryCall` — a Kotlin extension function that wraps any suspend call in `try/catch`, returning `Result<T>`, with Timber logging on failure.

---

## 6. Network Layer — Xtream Codes API

### `XtreamApiService` (Retrofit)

All requests go to `player_api.php` with `username`/`password` query parameters.

| Endpoint Action | Method | Returns |
|---|---|---|
| *(none)* — authenticate | `GET` | `XtreamAuth` (account info + server info) |
| `get_live_categories` | `GET` | `List<XtreamCategory>` |
| `get_live_streams` | `GET` | `List<XtreamChannel>` (optional `category_id` filter) |
| `get_vod_categories` | `GET` | `List<XtreamCategory>` |
| `get_vod_streams` | `GET` | `List<XtreamMovie>` |
| `get_vod_info` | `GET` | `XtreamMovieInfo` (cast, plot, TMDB ID) |
| `get_series_categories` | `GET` | `List<XtreamCategory>` |
| `get_series` | `GET` | `List<XtreamSeries>` |
| `get_series_info` | `GET` | Series + all seasons/episodes |

### Stream URL Construction

```
Live:    {server}/live/{username}/{password}/{streamId}.ts
VOD:     {server}/movie/{username}/{password}/{streamId}.{ext}
Series:  {server}/series/{username}/{password}/{episodeId}.{ext}
```

The `extension` field is passed through the navigation route so the correct container format is always used (`.ts` for live, `.mp4`/`.mkv`/etc for VOD/series).

### OkHttp Configuration

- HTTP/2 + HTTP/1.1 protocol list
- 4 MB disk cache
- Connection pool: 10 connections / 5-min keep-alive
- Max concurrent requests: 20 (`Dispatcher`)
- Logging interceptor: `BODY` in debug, `NONE` in release

### `XmltvParser`

SAX-based XMLTV parser that ingests provider EPG XML (gzipped or plain). Parses `<channel>` and `<programme>` elements into `EpgProgramEntity` rows stored in Room. Supports 7-day programme guide storage.

### `TmdbApiService`

Retrofit service for TMDB metadata enrichment — movie artwork, cast bios, ratings for VOD detail pages.

---

## 7. Media Playback Layer

The app uses **LibVLC 3.6.0** as the primary player engine with **Media3 / ExoPlayer 1.5.0** as fallback/secondary.

### `LibVlcFactory`

Provides three distinct LibVLC instance profiles:

#### Live TV Profile
```
--network-caching=1500      (1.5 s — stability vs latency balance)
--live-caching=1500
--clock-jitter=0            (no compensation — keeps latency low)
--no-drop-late-frames
--no-skip-frames
--rtsp-tcp                  (reliable RTSP over TCP on WiFi)
--http-reconnect            (auto-reconnect on stream drop)
--aout=opensles             (best audio on FireOS/Android TV)
--audio-resampler=soxr
--codec=mediacodec_ndk,iomx,all   (hardware H.264/H.265 via MediaCodec NDK)
--mediacodec-dr             (direct rendering — saves RAM)
--no-mediacodec-adaptive-playback (prevents resolution flicker on Firestick)
```

#### VOD Profile
Higher buffer values for smooth high-bitrate MKV/MP4 playback.

#### Recording (Headless) Profile
No audio/video output (`--aout=dummy`, `--vout=dummy`) — stream-copy only via `:sout`.

### `PlayerViewModel`

Central playback coordinator:
- Initializes the correct `LibVlcFactory` profile based on `streamType` (live/vod/series).
- Exposes `StateFlow<PlayerUiState>` with position, duration, buffering %, subtitle tracks.
- Writes `VodResumeEntity` to Room every 30 s + on `onStop` for VOD.
- Writes `WatchHistoryEntity` for series episodes.
- Manages `PlayerRecordingBridge` to allow DVR TEE mode on the active stream.

### `LibVlcSubtitleManager`

- Enumerates subtitle tracks from the active `MediaPlayer`.
- Exposes `List<SubtitleTrack>` for the picker sheet.
- Sets active track index on `MediaPlayer` synchronously.

### `SubtitlePickerSheet`

Material3 `ModalBottomSheet` Composable listing all subtitle tracks with a selection radio button; driven by `LibVlcSubtitleManager`.

### Picture-in-Picture

`PipController` handles PiP enter/exit:
- Calls `Activity.enterPictureInPictureMode()` with correct aspect ratio on Android 8+.
- Provides a back-press handler to exit PiP cleanly.

### Media3 / ExoPlayer (Secondary)

- Used for HLS adaptive streams when LibVLC is not preferred.
- `media3-exoplayer-hls` + `media3-exoplayer-dash` for adaptive ABR.
- `media3-session` provides MediaSession integration for lock-screen controls.

---

## 8. DVR / Recording System

The DVR system is one of the most complex subsystems in the app.

### `RecordingService` (Foreground Service)

- **Type:** `foregroundServiceType="dataSync|mediaPlayback"`
- **Max concurrent recordings:** 3 (slots 1–3)

**Two recording backends:**

| Mode | Backend | Description |
|---|---|---|
| Direct | LibVLC `:sout` stream-copy | Opens a dedicated LibVLC instance; `:sout=#std{access=file,mux=ts,dst=<path>}` writes MPEG-TS with no re-encoding. Equivalent to `ffmpeg -c copy`. |
| TEE | `PlayerRecordingBridge` | Piggy-backs on the existing active player connection — avoids a duplicate stream open on single-connection servers. |

**Output path resolution (priority order):**
1. OTG/USB via `StorageDetector.findOtgPath()` — direct filesystem access, no SAF needed
2. Primary external `getExternalFilesDir("DVR")`
3. Internal `filesDir/DVR` (Firestick last resort)

Recordings are stored in per-provider subfolders named after the server hostname. File naming uses date/time stamps with the channel name.

**Actions handled:**
- `START_RECORDING` — extras: `recording_id`, `stream_url`, `channel_name`, `slot` (1–3), `storage_uri`
- `STOP_RECORDING` — extras: `recording_id`
- `STOP_ALL` — stops all slots and the service

### `ScheduledRecordingWorker`

`@HiltWorker` (`CoroutineWorker`) scheduled via WorkManager at the user-configured start time using `setInitialDelay`. On trigger:
1. Checks `dvrRepository.activeCount() < MAX_CONCURRENT_RECORDINGS`.
2. Starts `RecordingService` with `START_RECORDING` intent.
3. Schedules a follow-up worker to fire `STOP_RECORDING` after `durationMs`.
4. If all slots are occupied, posts a notification to the user.

### `StorageDetector`

Scans for OTG/USB storage paths on FireOS where SAF URIs may not be reliable:
- Checks `/mnt/media_rw/`, `/storage/`, `/mnt/usb*/` paths.
- Returns the first writable path found.
- Falls back to SAF `DocumentFile` resolution when direct path fails.

### `DvrStoragePickerScreen`

Full-screen Compose UI for selecting recording destination:
- Lists detected storage options (`DvrStorageOption`): Internal, External SD, OTG USB.
- Uses `DvrStoragePickerIntents.kt` to launch the Android Storage Access Framework folder picker for non-OTG paths.
- Includes `FireOsUsbSetupDialog` — instructions dialog for FireOS users enabling OTG USB recording.

---

## 9. UI Layer — Jetpack Compose Screens

All screens are 100% Jetpack Compose with Material3 components. The app is lock-screened in **landscape orientation**.

### Screen Inventory

| Screen | ViewModel | Key Features |
|---|---|---|
| `SplashScreen` | `SplashViewModel` | Intro animation; auto-navigates to Login or Home based on saved credentials |
| `LoginScreen` | `LoginViewModel` | Xtream Codes server URL + username + password entry; authenticates via `XtreamRepository`; saves to DataStore |
| `HomeScreen` | `HomeViewModel` | Dashboard with continue-watching, recent favorites, featured content hero banner |
| `LiveTvScreen` | `LiveTvViewModel` | Category sidebar + channel grid; channel logo loaded via Coil; Palette dynamic theming on logo colors |
| `GuideScreen` | `GuideViewModel` + `EpgCanvasGrid` | 7-day EPG guide; custom Canvas-drawn grid for performance (avoids LazyColumn re-composition on scroll) |
| `MoviesScreen` | `MoviesViewModel` | Paginated VOD grid; Coil poster images; resume progress bars from `VodResumeEntity` |
| `SeriesScreen` | `SeriesViewModel` | Series grid + detail popup with season/episode list; "Resume from Ep X" driven by `WatchHistoryEntity` |
| `PlayerScreen` | `PlayerViewModel` | Full-screen LibVLC playback; custom player controls overlay; subtitle picker; record button triggers DVR; PiP button |
| `DvrScreen` | `DvrViewModel` | Active / Scheduled / Completed tabs; recording list with progress and duration |
| `DvrStoragePickerScreen` | `DvrStorageViewModel` | Storage destination selector (see §8) |
| `FavoritesScreen` | *(shared)* | Cross-type favorites list (live/vod/series); driven by `FavoriteDao` Flow |
| `SearchScreen` | `SearchViewModel` | Real-time search across channels + movies + series; debounced query with `300 ms` delay |
| `SettingsScreen` | `SettingsViewModel` | Player engine selection, DVR settings, account management, OTA check |

### `EpgCanvasGrid`

A purpose-built Compose Canvas component for the EPG Guide screen:
- Draws the time header, channel rows, and programme blocks directly on `Canvas` to avoid 1000+ LazyColumn items re-composing during horizontal scroll.
- Supports drag/fling scroll in both axes.
- Colour-codes programme blocks by category.
- Focus ring drawn in DylandosCyan (`#00D4FF`) for selected cell.

### Theme

- **Primary brand colour:** DylandosCyan `#00D4FF`
- Forced dark theme (no light mode) — optimised for OLED/TV screens.
- `AppTheme` wraps all screens with `MaterialTheme` + custom `Typography` + `Colors`.

---

## 10. Navigation Graph

Single `NavHost` in `MainActivity`. Start destination is `splash`.

```
splash → login ──────────────────────────────────────┐
                                                       ↓
         login (auto-skip if saved creds) → home ──────┤
                                                       │
home ─┬─ live_tv                                       │
      ├─ guide                                         │
      ├─ movies                                        │
      ├─ series                                        │
      ├─ dvr                                           │
      ├─ favorites                                     │
      ├─ search                                        │
      └─ settings                                      │
                                                       │
Any screen ──→ player/{streamType}/{streamId}/{ext} ───┘
```

**`Screen` sealed class routes:**

| Screen | Route |
|---|---|
| `Splash` | `splash` |
| `Login` | `login` |
| `Home` | `home` |
| `LiveTV` | `live_tv` |
| `Guide` | `guide` |
| `Movies` | `movies` |
| `Series` | `series` |
| `Dvr` | `dvr` |
| `Favorites` | `favorites` |
| `Search` | `search` |
| `Settings` | `settings` |
| `Player` | `player/{streamType}/{streamId}/{extension}` |

The `Player` route carries three path parameters:
- `streamType` — `"live"`, `"vod"`, or `"series"`
- `streamId` — typed as `String` (non-numeric Xtream series IDs are supported)
- `extension` — container format (`.ts`, `.mp4`, `.mkv`, etc.)

---

## 11. TV Focus System

All interactive Compose elements use the `dylandosFocusable` Modifier from `DylandosFocusSystem.kt`.

### `dylandosFocusable` Modifier

Provides:
- **Animated focus border** — `animateColorAsState` from `Color.Transparent` → `DylandosCyan (#00D4FF)` in 150 ms.
- **Spring scale** — `animateFloatAsState` to `1.08f` with `DampingRatioMediumBouncy` on focus.
- **D-pad OK handling** — intercepts `KeyEvent.KEYCODE_DPAD_CENTER` and `KeyEvent.KEYCODE_ENTER` to call `onClick`.
- **Long-press** support via `combinedClickable`.
- Optional `FocusRequester` for programmatic focus.
- `enabled` flag for disabled state.

### `KeyEventRouter`

Routes D-pad directional key events to the correct Composable subtree, especially for the `EpgCanvasGrid` and `PlayerScreen` control overlays where standard Compose focus traversal is insufficient.

### `FocusStateRepository`

Global singleton (injected by Hilt) that tracks the currently focused screen/section. Used by `PlayerScreen` to suppress D-pad navigation when the control overlay is hidden.

---

## 12. OTA Update System

### Flow

```
App launch → UpdateViewModel.checkForUpdate()
           → UpdateChecker.checkForUpdate()
           → HTTP GET BuildConfig.GIST_UPDATE_URL
           → Parse GitHub Gist API JSON → extract first JSON file
           → Compare remote versionCode > BuildConfig.VERSION_CODE
           → if newer → emit UpdateInfo → show UpdateDialog
```

### `UpdateChecker`

- Uses a dedicated `OkHttpClient` with 10 s timeouts (separate from the main networking client).
- Supports three payload schemas:
  1. GitHub Gist API (`files` object, any JSON file name)
  2. Direct raw JSON endpoint
  3. Legacy schema with `buildVariants` / top-level `apkUrl`
- Flavor-aware: picks `flavors.firestick.apkUrl` or `flavors.premium.apkUrl` based on current build flavor.
- Validates SHA-256 of downloaded APK before triggering install.
- Uses Android `DownloadManager` for the actual APK download (handles WiFi/data conditions, survives process death).
- `FileProvider` with authority `{applicationId}.fileprovider` shares the downloaded APK file with the system installer.

### `UpdateDialog` & `WhatsNewDialog`

- `UpdateDialog` — Material3 AlertDialog showing version name, size, changelog bullet list, and "Update Now" / "Later" buttons.
- `WhatsNewDialog` — ModalBottomSheet showing the changelog for the current version on first launch after an update.

---

## 13. Background Workers

Both workers are `@HiltWorker` (`CoroutineWorker`) injected with Hilt and managed by WorkManager.

### `ScheduledRecordingWorker`

- **Schedule trigger:** `OneTimeWorkRequest` with `setInitialDelay(startTimeMs - now)`.
- **Unique work name:** `"scheduled_{recordingId}"` — cancellable by ID.
- **Logic:**
  1. Validate required input data (`recording_id`, `stream_url`).
  2. Check DVR slot availability via `DvrRecordingRepository.activeCount()`.
  3. Start `RecordingService` with `ACTION_START`.
  4. Schedule a paired stop worker after `durationMs`.
  5. Post notification if all slots are occupied.

### `WatchHistoryPruneWorker`

- **Schedule:** Periodic `PeriodicWorkRequest` (daily), scheduled during `DylandosApp.onCreate()` on a background coroutine.
- **Logic:** Deletes `WatchHistoryEntity` rows older than a configurable retention window (default 90 days) to prevent unbounded Room growth.

---

## 14. Permissions & Manifest

### Declared Permissions

| Permission | Purpose |
|---|---|
| `INTERNET` | Stream playback + API calls |
| `ACCESS_NETWORK_STATE` / `ACCESS_WIFI_STATE` | Network availability checks |
| `CHANGE_WIFI_MULTICAST_STATE` | Multicast EPG sources |
| `WAKE_LOCK` | Keep CPU alive during recording |
| `FOREGROUND_SERVICE` | DVR RecordingService |
| `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Player foreground service type |
| `FOREGROUND_SERVICE_DATA_SYNC` | Recording foreground service type |
| `POST_NOTIFICATIONS` | Recording start/stop notifications |
| `WRITE_EXTERNAL_STORAGE` (maxSdkVersion 28) | Legacy DVR storage on Android ≤9 |
| `READ_EXTERNAL_STORAGE` (maxSdkVersion 32) | Legacy media access |
| `READ_MEDIA_VIDEO` / `READ_MEDIA_IMAGES` | Android 13+ granular permissions |
| `MANAGE_EXTERNAL_STORAGE` | OTG/USB write on Android 11+ (sideload only) |
| `SCHEDULE_EXACT_ALARM` / `USE_EXACT_ALARM` | Scheduled DVR recordings |
| `RECEIVE_BOOT_COMPLETED` | Re-schedule DVR alarms after reboot |
| `REQUEST_INSTALL_PACKAGES` | OTA APK install |

### Hardware Features (all `required="false"`)

- `android.hardware.touchscreen`
- `android.software.leanback`
- `android.hardware.type.television`
- `android.hardware.usb.host` (OTG)

### Application Flags

| Flag | Value | Reason |
|---|---|---|
| `hardwareAccelerated` | `true` | Smooth Compose animations on TV |
| `largeHeap` | `true` | High-res poster images + LibVLC buffers |
| `usesCleartextTraffic` | `true` | Most IPTV providers use HTTP |
| `requestLegacyExternalStorage` | `true` | DVR storage on Android 9 |

### Activities & Services

| Component | Notes |
|---|---|
| `MainActivity` | `launchMode="singleTask"`, landscape, PiP-enabled, `LEANBACK_LAUNCHER` category |
| `PlayerActivity` | Separate activity for fullscreen playback (legacy XML View path), PiP-enabled |
| `RecordingService` | `foregroundServiceType="dataSync\|mediaPlayback"`, not exported |
| `FileProvider` | Authority `{applicationId}.fileprovider` for OTA APK sharing |

---

## 15. Build Variants & Flavors

### Flavor Dimension: `deviceType`

| Flavor | App ID Suffix | ABI | Resource Configs | Target Device |
|---|---|---|---|---|
| `firestick` | `.firestick` | `armeabi-v7a` only | `en`, `xxhdpi` | Fire TV Stick 4K (ARMv7, 2 GB RAM) |
| `premium` | `.premium` | `arm64-v8a` only | *(all)* | High-end Android/TV devices (ARM64, 4 GB+ RAM) |

### Build Types

| Type | Minify | Debug | ABI |
|---|---|---|---|
| `debug` | ❌ | ✅ | All 4 ABIs (`armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`) — LDPlayer 9 (x86_64) compatibility |
| `release` | ✅ R8 + resource shrink | ❌ | Per-flavor (single ABI) |

### Full Variant Matrix

```
firestickDebug    — com.dylandos.iptv.ultimate.firestick.debug
firestickRelease  — com.dylandos.iptv.ultimate.firestick
premiumDebug      — com.dylandos.iptv.ultimate.premium.debug
premiumRelease    — com.dylandos.iptv.ultimate.premium
```

### Signing

Release builds use `dylandos-release.jks` (keystore embedded in the `android/app/` directory).

---

## 16. Dependency Catalog

### Core Android

| Library | Version |
|---|---|
| `androidx.core:core-ktx` | 1.15.0 |
| `androidx.lifecycle:lifecycle-runtime-ktx` | 2.8.7 |
| `androidx.lifecycle:lifecycle-viewmodel-compose` | 2.8.7 |
| `androidx.activity:activity-compose` | 1.9.3 |
| `androidx.appcompat:appcompat` | 1.7.0 |
| `androidx.leanback:leanback` | 1.0.0 |
| `androidx.documentfile:documentfile` | 1.0.1 |
| `androidx.palette:palette-ktx` | 1.0.0 |

### Jetpack Compose (BOM 2024.12.01)

| Library | Notes |
|---|---|
| `compose-bom` | 2024.12.01 |
| `ui`, `ui-graphics`, `ui-tooling-preview` | — |
| `material3` | Primary UI components |
| `material-icons-extended` | Full icon set |

### Navigation

| Library | Version |
|---|---|
| `androidx.navigation:navigation-compose` | 2.8.5 |

### Dependency Injection

| Library | Version |
|---|---|
| `com.google.dagger:hilt-android` | 2.51.1 |
| `androidx.hilt:hilt-navigation-compose` | 1.2.0 |
| `androidx.hilt:hilt-work` | 1.2.0 |

### Database & Storage

| Library | Version |
|---|---|
| `androidx.room:room-runtime` | 2.6.1 |
| `androidx.room:room-ktx` | 2.6.1 |
| `androidx.datastore:datastore-preferences` | 1.1.1 |

### Networking

| Library | Version |
|---|---|
| `com.squareup.retrofit2:retrofit` | 2.11.0 |
| `com.squareup.retrofit2:converter-gson` | 2.11.0 |
| `com.squareup.okhttp3:okhttp` | 5.0.0-alpha.14 |
| `com.squareup.okhttp3:logging-interceptor` | 5.0.0-alpha.14 |

### Serialization

| Library | Version |
|---|---|
| `kotlinx-serialization-json` | 1.7.3 |
| `com.google.code.gson:gson` | 2.11.0 |

### Coroutines

| Library | Version |
|---|---|
| `kotlinx-coroutines-android` | 1.9.0 |
| `kotlinx-coroutines-core` | 1.9.0 |

### Media Playback

| Library | Version |
|---|---|
| `org.videolan.android:libvlc-all` | 3.6.0 (pre-built ARM + ARM64) |
| `androidx.media3:media3-exoplayer` | 1.5.0 |
| `androidx.media3:media3-exoplayer-hls` | 1.5.0 |
| `androidx.media3:media3-exoplayer-dash` | 1.5.0 |
| `androidx.media3:media3-ui` | 1.5.0 |
| `androidx.media3:media3-session` | 1.5.0 |

### Image Loading

| Library | Version |
|---|---|
| `io.coil-kt:coil-compose` | 2.7.0 |

### Background Work

| Library | Version |
|---|---|
| `androidx.work:work-runtime-ktx` | 2.10.0 |

### Logging

| Library | Version |
|---|---|
| `com.jakewharton.timber:timber` | 5.0.1 |

---

## 17. Key Design Decisions & Notes

### LibVLC as Primary Player

LibVLC 3.6.0 was chosen over ExoPlayer as the primary engine because:
- Handles the widest variety of IPTV stream formats (MPEG-TS, HLS, RTSP, MMS, RTMP) without custom extractors.
- Built-in `:sout` stream-copy for DVR recording without an external FFmpeg binary.
- `mediacodec_ndk` hardware acceleration works reliably on FireOS without the MediaCodec quirks that affect ExoPlayer on Firestick.

### Dual-Mode DVR (Direct + TEE)

The TEE mode (piggy-backing on `PlayerRecordingBridge`) prevents opening a duplicate network connection to servers that enforce single-connection policies — a common restriction on budget IPTV providers.

### OTG Storage Without SAF

`StorageDetector` tries direct filesystem paths before falling back to SAF `DocumentFile`. On FireOS, SAF URIs for USB drives can fail silently after a reboot, so direct paths (`/mnt/usb_storage/...`) are preferred when accessible.

### Coil Memory Cache at 8% RAM

Channel logos and VOD poster bitmaps were identified as the primary cause of RSS spikes on Firestick 2 GB devices. The 8% cap prevents OOM while the disk cache ensures images load instantly after the first fetch.

### WorkManager Manual Init

The `androidx.startup:InitializationProvider` is removed from the manifest and WorkManager is initialized manually in `DylandosApp` to support Hilt `HiltWorkerFactory` injection — required for `@HiltWorker` workers.

### KSP over KAPT

KSP is used for all annotation processing (Hilt, Room) instead of the deprecated KAPT processor, providing approximately 40% faster builds.

### Debug ABI Override

Debug builds explicitly include all four ABIs (`armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`) to support LDPlayer 9 (x86_64 emulator). Without this override, LibVLC JNI fails with `UnsatisfiedLinkError` on x86 hosts because the release flavor strips the x86_64 `.so`.

### Gradle Cache Busting

When removing or changing dependencies, always run with `--no-build-cache --no-configuration-cache --refresh-dependencies` to force fresh dependency resolution. The Gradle build cache can hold stale resolutions that cause build failures even after `build.gradle.kts` is updated.
