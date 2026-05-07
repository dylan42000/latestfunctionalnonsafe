# DYLANDOS IPTV ULTIMATE — Windows Technical Deep Dive

Version context: 1.0.0
Platform: Windows x64
Last updated: 2026-04-11

This document is the current Windows-side technical manifest for the desktop app. It is intended as a handoff file for future deep dives, debugging sessions, and code-generation passes.

## 1. Product Summary

DYLANDOS IPTV ULTIMATE is an Electron desktop IPTV client with a React renderer and a dual-engine playback stack:

- Primary playback engine: MPV running as a managed child process in the Electron main process.
- Fallback playback engine: hls.js/native video in the renderer.
- Primary content source: Xtream Codes style providers.
- Primary guide format: XMLTV.
- Packaging target: Windows NSIS installer and portable build.

The current app is optimized around a transparent Electron shell with a dedicated native MPV backing window behind the React UI.

## 2. Stack And Build Scripts

### Runtime stack

| Layer | Technology | Version |
| --- | --- | --- |
| Desktop shell | Electron | ^33.2.0 |
| Renderer UI | React | ^18.3.1 |
| Language | TypeScript | ^5.6.3 |
| Bundler | Vite | ^6.0.3 |
| Styling | Tailwind CSS | ^3.4.15 |
| Live/VOD fallback playback | hls.js | ^1.5.15 |
| Desktop update flow | electron-updater | ^6.3.9 |
| Packaging | electron-builder | ^25.1.8 |

### Important package notes

- `node-mpv` v1 is actively used at runtime. `electron/mpvManager.cjs` requires it internally to spawn and communicate with the MPV process.
- `node-mpv` v1 spawns MPV in the constructor (no separate `start()` call), manages the IPC pipe, and exposes async property getters and synchronous setters.
- FFmpeg and MPV binaries are shipped from `vendor/ffmpeg` and `vendor/mpv` via `extraResources`.

### Scripts

| Script | Purpose |
| --- | --- |
| `npm run dev` | Vite renderer only |
| `npm run build` | TypeScript + Vite production web build |
| `npm run electron:dev` | Vite + Electron together for desktop debugging |
| `npm run electron:build` | Production Electron package build |
| `npm run electron:build:safe` | Safer Windows package build after killing locked app processes |
| `npm run electron:start` | Start Electron against existing built assets |

## 3. Top-Level Runtime Architecture

At runtime the app is split into three operational layers:

1. Electron main process
2. Electron preload bridge
3. React renderer

The key design choice is that MPV is not rendered inside a browser `<video>` tag. Instead:

- Electron creates the main transparent application window.
- Electron also creates a second opaque black backing window dedicated to MPV rendering.
- MPV embeds into the backing window using `--wid=<HWND>`.
- React renders the custom on-screen display and UI over the top transparent window.

This avoids separate visible MPV top-level windows and lets the app keep a custom frameless UI while using native MPV playback.

## 4. Main Process Deep Dive

Primary file: `electron/main.cjs`

### 4.1 Startup flow

The main process does the following in order:

1. Reads persisted bootstrap settings before `app.whenReady()`.
2. Appends GPU/media Chromium flags.
3. Takes a single-instance lock.
4. Loads persisted main-process settings from `%APPDATA%/dylandos-iptv-ultimate/data/settings.json`.
5. Registers IPC handlers.
6. Creates the main BrowserWindow.
7. Creates the tray, auto-updater, jump list, and media key hooks.
8. Initializes MPV after the window is ready.

### 4.2 Browser windows

There are two windows relevant to playback:

#### Main application window

- Frameless
- Transparent
- Hidden until `ready-to-show`
- Uses `preload.cjs`
- `contextIsolation: true`
- `nodeIntegration: false`
- `sandbox: false`
- `webSecurity` is currently left enabled

The main window loads:

- `http://localhost:5173` in development
- `dist/index.html` in production

#### MPV backing window

Created by `createMpvVideoWindow()`.

Properties:

- Opaque black background
- Borderless
- Not focusable
- Skip taskbar enabled
- Kept positioned directly behind the transparent main window

This window exists only to host MPV's native rendering target.

### 4.3 MPV HWND embedding

When the main window reaches `ready-to-show`, the main process:

1. Creates the MPV backing window.
2. Reads its native Windows handle.
3. Converts the handle to the decimal string MPV expects on Windows.
4. Passes that value into `mpvManager.initialize(win, settings, hwnd)`.

The HWND conversion is intentionally Windows-specific and uses a 32-bit little-endian integer string.

### 4.4 Z-order and transparency behavior

The app currently contains explicit MPV window synchronization logic for:

- Window move
- Window resize
- Minimize
- Restore
- Show
- Focus re-entry after Alt-Tab

The focus handler temporarily toggles always-on-top on both windows to reassert the correct stacking order when Windows loses and regains focus.

### 4.5 Main-process IPC surface

The main process currently owns several categories of handlers.

#### Window/system handlers

- `window:minimize`
- `window:maximize`
- `window:close`
- `window:is-maximized`
- `shell:open-external`
- `shell:open-path`
- `taskbar:set-progress`
- `taskbar:flash`
- `power:prevent-sleep`
- `power:allow-sleep`

#### Filesystem handlers

These are app-data scoped and sanitize filenames with `path.basename()` before reading or writing:

- `fs:read-data`
- `fs:write-data`

These handlers back the renderer's large-data cache files such as the EPG cache.

#### Network proxy handlers

These are now the correct path for provider metadata requests from the renderer:

- `net:fetch-json`
- `net:fetch-text`

Behavior:

- Allows only `http:` and `https:` URLs
- Uses main-process `fetch()` instead of browser renderer fetch
- Adds a browser-like default request header set, including a Chrome-style user agent, to preserve provider compatibility
- Forces `cache: 'no-store'`
- Supports custom headers
- Supports configurable timeout via `AbortSignal.timeout()` when a timeout is explicitly provided

This is the current fix path for Xtream API and XMLTV requests. The renderer no longer needs cross-origin fetch bypasses for those operations.

#### DVR handlers

- `dvr:start`
- `dvr:stop`
- `dvr:stop-all`
- `dvr:list-active`
- `dvr:list-library`
- `dvr:delete`
- `dvr:set-output-dir`
- `dvr:status`
- `dvr:check-ffmpeg`

FFmpeg runs as a child process and recordings are written as MPEG-TS.

#### MPV handlers

- `mpv:load-live`
- `mpv:load-vod`
- `mpv:play`
- `mpv:pause`
- `mpv:toggle-pause`
- `mpv:stop`
- `mpv:seek`
- `mpv:seek-relative`
- `mpv:set-volume`
- `mpv:set-mute`
- `mpv:set-fullscreen`
- `mpv:set-audio-track`
- `mpv:set-sub-track`
- `mpv:set-audio-delay`
- `mpv:apply-subtitle-settings`
- `mpv:screenshot`
- `mpv:get-state`
- `mpv:send-raw-command`
- `mpv:show-video-window`
- `mpv:hide-video-window`

`mpv:send-raw-command` now routes to the custom MPV manager instead of a nonexistent legacy wrapper object.

### 4.6 Tray and jump list

The Windows shell integration currently includes:

- Tray icon with show/live/guide/movies/DVR/quit actions
- Windows jump list deep links for major pages
- Media key global shortcuts
- Thumbnail toolbar buttons on supported Windows systems

### 4.7 Security and CSP

Current status:

- `webSecurity` remains enabled
- Provider JSON/XML requests are proxied through the main process instead of disabling renderer security
- A broad Content Security Policy is still injected via `session.defaultSession.webRequest.onHeadersReceived`

Current CSP is intentionally permissive for media, images, and remote provider connectivity.

## 5. MPV Manager Deep Dive

Primary file: `electron/mpvManager.cjs`

### 5.1 Runtime model

The app uses `node-mpv` v1 as the MPV integration layer inside `electron/mpvManager.cjs`.

Key operational characteristics:

- `node-mpv` is required lazily inside `initialize()` so a missing package produces a clean unavailable event instead of a hard crash.
- The `node-mpv` constructor accepts a `socket` option pointing at the named pipe `\\.\pipe\dylandos-mpv-ipc`; it spawns MPV immediately and manages the IPC connection internally.
- The manager waits 800 ms after construction for the Windows DWM surface to be mapped, then 1500 ms for the IPC pipe to become reachable before registering event listeners and emitting `mpv:ready`.
- All setters (`setProperty`, `command`, etc.) are fire-and-forget; only `getProperty()` returns a Promise.
- Event translation from `node-mpv` events into renderer IPC events is the same as before.

### 5.2 Binary resolution

In production, MPV is resolved from `process.resourcesPath`.

In development, MPV is resolved from one of:

- `vendor/mpv/mpv.exe`
- `resources/mpv/mpv.exe`
- `release/win-unpacked/resources/mpv/mpv.exe`

### 5.3 Core MPV startup arguments

Important startup characteristics:

- Uses a named pipe at `\\.\\pipe\\dylandos-mpv-ipc`
- Runs with `--idle=yes`
- Keeps process alive with `--keep-open=yes`
- Enables terminal/stdout logging for debugging
- Embeds into the backing BrowserWindow via `--wid`
- Uses D3D11 GPU output on Windows
- Starts with a browser-style Chrome user agent (`DEFAULT_HTTP_USER_AGENT`) so VOD and series playback behave like a normal desktop client by default
- MPV process-level file logging is not configured (`--log-file` is absent); diagnostic output is emitted via Electron main-process `console.log` calls prefixed with `[MPVManager]`

### 5.4 Live playback behavior

`loadLiveStream(url, settings)` is the current live path.

It does the following before `loadfile`:

- sets a live-specific provider-spoofing user agent (`IPTVSmartersPro`)
- sets `demuxer-max-bytes`
- sets `demuxer-max-back-bytes`
- sets `cache-secs`
- sets `demuxer-readahead-secs`
- sets `stream-buffer-size`
- sets `cache=yes`
- sets `cache-pause=no`
- applies `audio-delay`
- applies hardware decode mode

Current live buffer presets:

| Preset | demuxer-max-bytes | cache-secs | back-bytes | readahead-secs |
| --- | --- | --- | --- | --- |
| low | 64MiB | 6 | 24MiB | 6 |
| medium | 128MiB | 12 | 48MiB | 12 |
| high | 256MiB | 24 | 96MiB | 24 |

The user-agent rotation experiment was removed. The app is back to a single stable default agent.

Important regression note: live-only tuning is kept explicit in `loadLiveStream()` and is not applied as a sticky MPV profile anymore, because that could carry low-latency demux/probe settings into later VOD or series playback within the same MPV process.

### 5.5 VOD playback behavior

`loadVodStream(url, startPosition, settings)` uses larger caches, restores a browser-style user agent, explicitly reapplies MPV's `high-quality` profile, and resets core VOD properties such as `cache-pause`, `hr-seek`, `video-sync`, and `audio-delay` so movies and episodes do not inherit live-only playback state.

### 5.6 MPV event mapping

The manager translates MPV state into renderer events such as:

- `mpv:ready`
- `mpv:unavailable`
- `mpv:loading`
- `mpv:playback-started`
- `mpv:playback-stopped`
- `mpv:paused`
- `mpv:resumed`
- `mpv:poll`
- `mpv:reconnecting`
- `mpv:vod-ended`
- `mpv:crashed`

### 5.7 Logging

MPV diagnostic output is currently available via one path only:

1. Electron main-process `console.log` / `console.error` calls prefixed with `[MPVManager]`, visible in the terminal during `npm run electron:dev`.

The `--log-file` flag is not passed to MPV and `node-mpv` is configured with `verbose: false` / `debug: false`, so there are no separate `release/logs/mpv-*.log` files written in the current build.

Use the `[MPVManager]` terminal output when debugging live stream failures.

## 6. Preload Bridge

Primary file: `electron/preload.cjs`

The preload layer exposes `window.electronAPI` via `contextBridge` and uses set-based whitelists for both event subscriptions and invoke channels.

Current exposed groups:

- `window.*`
- `fs.*`
- `net.*`
- generic `invoke()`
- generic event `on()` / `off()`
- `settingsSync()`

The preload now exposes:

- `window.electronAPI.fs.readData()`
- `window.electronAPI.fs.writeData()`
- `window.electronAPI.net.fetchJson()`
- `window.electronAPI.net.fetchText()`

## 7. Renderer App Architecture

Primary file: `src/App.tsx`

### 7.1 State model

The app uses React state directly rather than Redux or Zustand.

Major state domains include:

- saved Xtream profiles
- active profile id
- connected/authenticated state
- current page
- live categories and channels
- VOD categories and movies
- series categories and series
- EPG data
- playback state inputs
- favorites and watch progress

### 7.2 Connection and phased loading

When a profile is selected:

1. The app connects the singleton Xtream service.
2. It authenticates using the provider's `player_api.php` endpoint.
3. If authentication succeeds, it loads live content immediately.
4. It delays VOD and series loading slightly to improve responsiveness.
5. It delays EPG loading further because XMLTV parsing is expensive.

This is intentionally phased rather than fully blocking on all datasets at once.

### 7.3 Pages

Top-level pages currently include:

- Home
- Live TV
- Guide
- Movies
- Series
- Search
- Favorites
- Settings
- DVR

## 8. Playback Architecture In The Renderer

### 8.1 VideoPlayerEngine

Primary file: `src/components/VideoPlayerEngine.tsx`

This is the engine router.

Rules:

- MPV is preferred when available and when the user setting prefers MPV.
- If MPV becomes unavailable or repeatedly errors, the component can force fallback to HLS.
- Each new stream clears the forced fallback state.

### 8.2 MPV OSD layer

Primary file: `src/components/MpvPlayer.tsx`

This component does not render the actual video. It renders:

- loading states
- error states
- playback controls
- EPG now/next information
- subtitle/audio menus
- stream-health overlay
- stats overlay

It also explicitly asks the main process to show and hide the MPV backing window.

### 8.3 MPV state hook

Primary file: `src/hooks/useMpv.ts`

This hook is the renderer-side MPV client.

It listens for main-process MPV events and exposes actions such as:

- `loadLiveStream`
- `loadVodStream`
- `play`
- `pause`
- `togglePlayPause`
- `stop`
- `seek`
- `setVolume`
- `setMute`
- `setAudioTrack`
- `setSubtitleTrack`
- `setAudioDelay`
- `takeScreenshot`
- `sendRawCommand`

### 8.4 HLS fallback

Primary file: `src/components/VideoPlayer.tsx`

This remains the browser-side fallback path for streams when MPV is unavailable or forced off.

## 9. Provider Networking And Data Services

### 9.1 Xtream API service

Primary file: `src/services/xtreamApi.ts`

The Xtream singleton builds URLs for:

- authentication
- live categories
- live streams
- VOD categories
- VOD streams
- series categories
- series lists
- series detail
- short EPG

Current network behavior:

- In Electron, JSON requests go through `window.electronAPI.net.fetchJson()`.
- Standard Xtream catalog requests intentionally do not force a default timeout, matching the renderer's older behavior for slow providers and very large movie/series catalogs.
- Outside Electron, the service falls back to renderer `fetch()`.

This prevents the renderer from doing direct cross-origin provider metadata fetches in the desktop app.

### 9.2 XMLTV service

Primary file: `src/services/xmltvEpg.ts`

Current behavior:

- XMLTV text fetches use `window.electronAPI.net.fetchText()` in Electron.
- XML responses are parsed off-thread with `src/workers/epgParser.worker.ts` when workers are available.
- Parsed guide data is cached through the storage service.
- Multiple sources are loaded concurrently with `Promise.allSettled()`.

### 9.3 Profile validation

Primary file: `src/components/ProfileSelectionDialog.tsx`

Profile validation now uses the same main-process fetch path in Electron instead of issuing direct renderer fetches to provider panels.

### 9.4 Storage service

Primary file: `src/services/storage.ts`

Storage is split into two tiers:

#### Browser/local tier

Uses `localStorage` for:

- settings
- profiles
- favorites
- active profile id
- watch progress
- recently watched

#### Main-process file tier

Uses `fs:read-data` and `fs:write-data` for larger JSON payloads such as:

- EPG cache
- TMDB cache

These files are stored in the app data directory under `userData/data`.

### 9.5 Logo and poster loading

Primary file: `src/services/logoCache.ts`

Important operational note:

- Channel logos and poster images are still loaded directly from provider image hosts.
- Timeout, DNS failure, and 404 errors for those images are expected provider-side failures and do not necessarily indicate a core app bug.
- The direct image requests in the browser console are not the same thing as Xtream API auth/EPG transport.

## 10. Settings Model

Primary file: `src/types/settings.ts`

Important defaults:

- preferred engine: `mpv`
- live buffer preset: `medium`
- EPG enabled: `true`
- EPG refresh hours: `6`

Settings are persisted in the renderer and selected main-process-relevant values are mirrored back via `settings:sync`.

## 11. Build, Packaging, And Resource Layout

Important runtime locations:

- Electron main entry: `electron/main.cjs`
- Preload bridge: `electron/preload.cjs`
- MPV manager: `electron/mpvManager.cjs`
- React entry: `src/main.tsx`
- Root app state: `src/App.tsx`

Bundled resources:

- MPV binaries: shipped as extra resources
- FFmpeg binaries: shipped as extra resources
- Build output: `release/`

Recommended Windows package command after local testing:

- `npm run electron:build:safe`

## 12. Hot Files For Future AI Passes

If another agent needs to modify behavior, these are the first files to inspect:

### Playback and engine routing

- `electron/main.cjs`
- `electron/mpvManager.cjs`
- `src/components/VideoPlayerEngine.tsx`
- `src/components/MpvPlayer.tsx`
- `src/hooks/useMpv.ts`
- `src/components/VideoPlayer.tsx`

### Provider and guide transport

- `src/services/xtreamApi.ts`
- `src/services/xmltvEpg.ts`
- `src/components/ProfileSelectionDialog.tsx`
- `electron/preload.cjs`

### State and persistence

- `src/App.tsx`
- `src/services/storage.ts`
- `src/types/settings.ts`

### Large content and page UX

- `src/pages/LiveTVPage.tsx`
- `src/pages/GuidePage.tsx`
- `src/pages/MoviesPage.tsx`
- `src/pages/SeriesPage.tsx`
- `src/components/VirtualContentGrid.tsx`

## 13. Current Operational Notes

### Known-good architectural assumptions

- Keep provider auth and XMLTV fetches out of the renderer when running inside Electron.
- Keep `webSecurity` enabled unless there is a very specific, temporary debugging reason not to.
- Treat image host timeouts and 404s as provider quality issues unless they block UI rendering.
- Treat MPV stdout/stderr plus `release/logs/mpv-*.log` as the authoritative playback diagnostics.

### Current known risk areas

- Some provider panels are slow, inconsistent, or partially offline.
- Live playback still depends on provider-specific tolerance for MPV network behavior.
- The app still runs with `sandbox: false` and a permissive CSP because it is optimized for IPTV compatibility, not maximum browser-hardening.

### Recommended debug order for playback failures

1. Confirm the stream URL built in the renderer is correct.
2. Check the terminal for `[MPVManager] Loading live stream`.
3. Check `release/logs/mpv-*.log` for the same playback attempt.
4. Verify whether the issue is auth, provider connectivity, MPV demuxing, or window layering.
5. Only change renderer security settings as a last resort.

## 14. Summary

The current Windows app architecture is:

- Electron main process controlling native integrations and provider-safe network fetches
- React renderer handling state, navigation, overlays, and fallback playback
- Custom raw MPV child-process integration with a dedicated backing BrowserWindow
- Main-process proxied Xtream/XMLTV transport instead of unsafe direct renderer fetches
- Dual persistence layers: localStorage for small state, app-data files for large caches

This document should be treated as the current baseline for future Windows fixes, refactors, and AI-assisted deep-dive work.
