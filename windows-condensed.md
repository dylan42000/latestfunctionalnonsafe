# DYLANDOS IPTV ULTIMATE — Windows Technical Manifest (Condensed)


---

Recent fixes (Apr 2026):
- **MPV CLI & stability:** MPV launch args now include TLS/network fallbacks and window flags to avoid focus-steal and improve playback resilience (see [electron/mpvManager.cjs](electron/mpvManager.cjs)).
- **DVR resilience:** FFmpeg spawn for DVR recordings now includes reconnect/retry flags to survive transient network drops (see [electron/main.cjs](electron/main.cjs)).
- **Volume & settings sanitization:** Persisted settings are sanitized on load and volume/mute updates are guarded to avoid NaN/out-of-range values (see [src/services/storage.ts](src/services/storage.ts) and [src/utils/mediaUtils.ts](src/utils/mediaUtils.ts)).
- **Renderer overlay change:** The app now uses a transparent always-on-top renderer overlay for OSD/controls while MPV runs fullscreen behind it so controls remain interactive (see [src/App.tsx](src/App.tsx) and [src/components/MpvPlayer.tsx](src/components/MpvPlayer.tsx)).
- **Player fallback logic:** `VideoPlayerEngine` reduces accidental engine swaps by requiring consecutive fatal errors before switching to HLS/native fallback (see [src/components/VideoPlayerEngine.tsx](src/components/VideoPlayerEngine.tsx)).
- **Packaged debug build:** A debug build/installer was produced and placed under the `release/` output (example artifact: [release/win-unpacked/latest.yml](release/win-unpacked/latest.yml)).

If you want this condensed manifest exported as JSON or trimmed further for automation, tell me which fields to include.

---

1) Technology Summary
- UI: React ^18.3.1 (TypeScript)
- Runtime: Electron ^33.2.0 (main.cjs + preload.cjs)
- Build: Vite ^6.0.3, TS 5.6.3, Tailwind 3.4.15
- Playback: hls.js ^1.5.15
- Packaging: electron-builder ^25.1.8 (NSIS + portable)
- Auto-update: electron-updater ^6.3.9 (GitHub provider: dylandos/iptv-ultimate)

Key entry points:
- `electron/main.cjs` — main process
- `electron/preload.cjs` — contextBridge / IPC whitelist
- `dist/index.html` (production) / `http://localhost:5173` (dev)
- `src/main.tsx`, `src/App.tsx` — React app root

---

2) Project Layout (high level)
- `src/` components, hooks, pages, services, types, workers
- `electron/` main/preload
- `resources/` icon.png used for tray/installer
- `release/` output from electron-builder

---

3) Electron Main — runtime behavior (condensed)
- Command-line GPU/media flags: `enable-gpu-rasterization`, `enable-zero-copy`, `enable-features: VaapiVideoDecoder,VaapiVideoEncoder`, `autoplay-policy: no-user-gesture-required`, `disable-features: HardwareMediaKeyHandling`.
- Command-line GPU/media flags: `enable-gpu-rasterization`, `enable-zero-copy`, `enable-features: VaapiVideoDecoder,VaapiVideoEncoder`, `autoplay-policy: no-user-gesture-required`, `disable-features: HardwareMediaKeyHandling`.
- Bootstrap behavior: the main process reads the persisted `hardwareDecode` setting at startup and conditionally toggles VA-API / GPU-related command-line flags accordingly.
- Single-instance lock: `app.requestSingleInstanceLock()`; second instance forwards `--goto=` deep links.
- BrowserWindow options: frameless (`frame:false`), hidden until `ready-to-show`, `preload` set, contextIsolation on, nodeIntegration off.
- Dev mode: load `http://localhost:5173`, open detached DevTools. Prod: load `dist/index.html`.

Tray / Close behavior:
- `minimizeToTray` and `confirmOnExit` flags control close handling. `app.isQuitting` distinguishes user quit vs. hide.
- Tray menu exposes quick deep-links (Live/Guide/Movies) and Quit.

Jump List:
- Windows Jump List tasks created with `--goto=` args for Live, Guide, Movies, Search.

Auto-Updater:
- Auto-download/install-on-quit; status forwarded to renderer via IPC events (`update:*`). Startup check + 4-hr periodic checks. Download progress updates taskbar via `win.setProgressBar()`.

CSP:
- A production CSP header is injected; note it includes `unsafe-inline` and `unsafe-eval` to accommodate the Vite bundle—this is a security trade-off.

Settings persistence:
- `appSettings` stored JSON under `%APPDATA%/.../data/settings.json`. Keys: `minimizeToTray`, `startWithWindows`, `confirmOnExit`, `osdTimeoutMs` (and more held in renderer settings).

IPC surface (handled via `ipcMain.handle`):
- Window controls: `window:minimize`, `window:maximize`, `window:close`, `window:is-maximized`.
- FS: `fs:read-data`, `fs:write-data` (SANITIZED via `path.basename()`; stored under `userData/data/`).
- Settings: `settings:sync` persists settings and toggles login item on Windows.
- Taskbar controls: `taskbar:set-progress`, `taskbar:flash`.
- Power: `power:prevent-sleep`, `power:allow-sleep`.
- Update: `update:check`, `update:install-and-restart`.
- External links: `shell:open-external` restricted to http/https.

---

4) Preload bridge (`electron/preload.cjs`) — safety & surface
-- Exposes `window.electronAPI` with `on`, `off`, `invoke` and helper namespaces: `window.{minimize,maximize,close,isMaximized}`, `fs.{readData,writeData}`, and `settingsSync`.
-- `invoke()` is the generic RPC surface for whitelisted channels (for example `dvr:start`, `mpv:load-live`, `shell:open-path`).
-- Strongly whitelisted receive/invoke channels limit renderer→main capability and the preload keeps listener bookkeeping to prevent stale listeners.

Whitelists (important):
- Receive: `window:maximize-change`, `window:before-close`, `app:deep-link`, `tray:play-pause`, `update:checking`, `update:available`, `update:not-available`, `update:download-progress`, `update:downloaded`, `update:error`, `dvr:started`, `dvr:progress`, `dvr:completed`, `mpv:ready`, `mpv:unavailable`, `mpv:loading`, `mpv:playback-started`, `mpv:playback-stopped`, `mpv:paused`, `mpv:resumed`, `mpv:timeposition`, `mpv:status`, `mpv:poll`, `mpv:error`, `mpv:crashed`, `mpv:reconnecting`, `mpv:vod-ended`, `mpv:stopped`, `mpv:screenshot-taken`, `media-key:play-pause`, `media-key:stop`, `media-key:next-channel`, `media-key:prev-channel`.
- Invoke: `window:minimize`, `window:maximize`, `window:close`, `window:is-maximized`, `fs:read-data`, `fs:write-data`, `settings:sync`, `taskbar:set-progress`, `taskbar:flash`, `power:prevent-sleep`, `power:allow-sleep`, `shell:open-external`, `shell:open-path`, `update:check`, `update:install-and-restart`, `dvr:start`, `dvr:stop`, `dvr:stop-all`, `dvr:list-active`, `dvr:list-library`, `dvr:delete`, `dvr:set-output-dir`, `dvr:status`, `dvr:check-ffmpeg`, `mpv:load-live`, `mpv:load-vod`, `mpv:play`, `mpv:pause`, `mpv:toggle-pause`, `mpv:stop`, `mpv:seek`, `mpv:seek-relative`, `mpv:set-volume`, `mpv:set-mute`, `mpv:set-fullscreen`, `mpv:set-audio-track`, `mpv:set-sub-track`, `mpv:set-audio-delay`, `mpv:apply-subtitle-settings`, `mpv:screenshot`, `mpv:get-state`, `mpv:send-raw-command`.

---

5) Renderer app (core flows)
- Central app state in `App.tsx` (no global store). Key slices: profiles, activeProfileId, content lists (channels/movies/series), epgData, playback state (streamUrl, streamTitle, streamType), favorites, watch progress.
- On connect: `xtreamApi.connect()` then `authenticate()`; main content loaded via `Promise.all([...])` for categories/streams/series.
- EPG loaded separately via `fetchXmltvSourceCached()` when `settings.epgEnabled`.

---

6) Xtream API (`src/services/xtreamApi.ts`)
- Singleton `XtreamApi` maintains `serverUrl`, `username`, `password`, `connected` flag.
- Core requests use `/player_api.php` with actions: `get_live_categories`, `get_live_streams`, `get_vod_categories`, `get_vod_streams`, `get_series_categories`, `get_series`, `get_series_info`, etc.
- Stream URL patterns:
  - Live TS: `{server}/live/{user}/{pass}/{streamId}.ts`
  - Live m3u8: `{server}/live/{user}/{pass}/{streamId}.m3u8`
  - VOD: `{server}/movie/{user}/{pass}/{streamId}.{container_extension}`
  - XMLTV: `{server}/xmltv.php?username={user}&password={pass}`
  `liveFormat` setting controls whether `.ts` or `.m3u8` is returned. The renderer (`src/App.tsx`) chooses `.m3u8` by default when `liveFormat === 'auto'` to improve compatibility; `xtreamApi.getLiveStreamUrl()` will emit `.ts` when called without an explicit format override.

---

7) Video playback (`src/components/VideoPlayer.tsx`) — practical details
- HLS.js used for HLS streams when supported; otherwise native `<video>` fallback.
- HLS config differences between live vs VOD: `lowLatencyMode`, `backBufferLength`, `maxBufferLength`, `maxMaxBufferLength` tuned per type.
- Error handling: network/media errors are mapped to recovery or reconnect logic. Fatal errors surface to UI and `onError` callback.
- Reconnect policy: exponential backoff with `liveReconnectBaseDelayMs` and `liveReconnectMaxAttempts` (defaults: 2000ms base, 5 attempts).
- OSD auto-hide controlled by `settings.osdTimeoutMs`.
- VOD seek-preview implemented via offscreen `<video>` + small canvas (192×108) capture — effective but uses a second decode pipeline.
- Subtitles: tracks discovered from manifest; UI toggles active subtitle.

---

8) Stream health (`src/hooks/useStreamHealth.ts`)
- Poll interval: 1000ms.
- Metrics: bufferSeconds (from `video.buffered`), droppedFrames (from `getVideoPlaybackQuality()`), `isBuffering` (readyState check).
- Quality buckets: `critical` (<1s), `poor` (<3s), `good` (<8s), `excellent` (>=8s).
- Visual component shows signal bars and color-coded buffer seconds; controlled by `settings.showStreamHealthOverlay`.

---

9) EPG / XMLTV (`src/services/xmltvEpg.ts`) — parsing & cache
- XMLTV parsed with `DOMParser` to build `EPGData` (`channels` + `programs`).
- Timestamp transform: `YYYYMMDDhhmmss ±ZZZZ` → ISO 8601.
- Cache file: `epg-cache.json` (versioned), saved via IPC-backed large-data storage functions.
- `settings.epgRefreshHours` default 6 controls stale policy.
- `EpgGrid` uses fixed pixel grid constants (channel column width 176px, hour width 220px, row height 60px), and sorts programs by start time.

---

10) TMDB enrichment (`src/services/tmdb.ts` + hook)
- Optional enrichment using TMDB API; API key in `settings.tmdbApiKey`.
- Two-layer cache: in-memory Map + persistent `tmdb-cache.json` (TTL 30 days).
- Batch enrichment (first 500 movies per session) with progress reporting; concurrent request dedupe via `pendingRequests` map.

---

11) Storage model
- Local quick data: `localStorage` with prefix `dylandos:` for `settings`, `profiles`, `favorites`, `progress` keys.
- Large/persistent blobs: `userData/data/` via `fs:read-data` / `fs:write-data` IPC (epg-cache, tmdb-cache).
- Watch progress keys namespaced per-stream; recent list cap applied (50 by default).

---

12) Logo caching
- Memory LRU (max 400 entries) + Cache API (`caches.open('dylandos-logos-v1')`) + network fetch with 6s timeout.
- LRU eviction revokes object URLs to free heap.

---

13) Web Worker filtering
- `workers/vodFilter.worker.ts` implements simple case-insensitive substring filter + optional categoryId filter; designed to offload large VOD lists (50k+ items).
- `useWorkerFilter` hook uses worker for large sets; falls back to inline for <2000 items.

---

14) Keyboard UX
- Centralized `useKeyboardShortcuts` hook defines global actions: play/pause (Space/K), seek, volume, navigation, and digit buffering for channel jumps.
- Digit buffer: accumulates 0–4 digits with 1500ms timeout (200ms commit after 4 digits).

---

15) App settings (high-impact subset)
- Playback: `volume`, `muted`, `liveFormat` (`'ts'|'m3u8'|'auto'`), `liveReconnectMaxAttempts`, `liveReconnectBaseDelayMs`, `liveBufferPreset`.
- UI: `theme`, `accentColor`, `sidebarCollapsed`, `osdTimeoutMs`.
- EPG: `epgEnabled`, `epgSources[]`, `epgRefreshHours`.
- System: `minimizeToTray`, `startWithWindows`, `confirmOnExit`.
- TMDB: `tmdbEnabled`, `tmdbApiKey`.
 - Audio: `audioOffsetMs` — implemented. Renderer applies audio offset via the Web Audio API (`src/components/VideoPlayer.tsx`), and the Electron `mpvManager` also supports `setAudioOffsetMs` for MPV playback.

---

16) Build & packaging notes
- `vite` dev server (port 5173), `base: './'` for relative routing in Electron.
- `npm run electron:build` → `vite build && electron-builder` outputs to `release/`.
- electron-builder config in `package.json`: targets `nsis` + `portable`, appId/productName set, GitHub publish configured.

Quick build commands (copy/paste):
```bash
npm install
npm run build
npm run electron:build
```

---

17) Known limitations & targeted fixes (actionable)
- Current actionable items (accurate):
  - EPG: multi-source fetch & merge is implemented; remaining work is improved channel matching (fuzzy mapping), canonical channel IDs across sources, and timezone normalization.
  - TMDB: `useTmdbEnrichment` currently enriches the first 500 movies per session; add incremental/background enrichment for very large libraries.
  - Seek preview: the VOD seek-preview uses an offscreen `<video>` (second decoder). Add a settings toggle to disable it on low-memory devices or implement server-generated thumbnails.
  - CSP & IPC hardening: production CSP is relaxed for Vite; plan a build-time CSP strategy and audit IPC channels before widening any surface.
  - Cross-platform media session: Windows media keys are handled by app-level global shortcuts and a taskbar thumbar; MPRIS (Linux) is not implemented and can be added if cross-platform media session support is required.

Priority quick wins:
1. Add a settings toggle to disable seek-preview for low-RAM machines (small change).
2. Implement incremental/background TMDB enrichment (medium effort).
3. Improve EPG fuzzy/mapping logic to reduce mismatches between sources (medium effort).

---

18) Data flow (short)
- `xtreamApi` → builds stream URLs → `VideoPlayer` (HLS/native) → `useStreamHealth` monitors → UI overlays.
- Settings saved in renderer → `settingsSync` (IPC) → main persists JSON & toggles login settings.

---

19) Where to look for quick edits
- `electron/main.cjs` — tray, auto-update, IPC, CSP, flags
- `electron/preload.cjs` — whitelist channels & exposed API
- `src/components/VideoPlayer.tsx` — HLS settings, reconnect, seek preview
- `src/hooks/useStreamHealth.ts` — buffer quality logic
- `src/services/xtreamApi.ts` — stream URL formation
- `src/services/xmltvEpg.ts` — XMLTV parsing and cache
- `src/services/tmdb.ts` — TMDB cache & batch enrichment
- `src/services/storage.ts` — local storage wrappers & IPC sync

---

20) Deliverable notes
- File: windows-condensed.md (this file) is intended as a compact, actionable manifest for AI agents or humans.
- If you want a shorter JSON manifest (settings + endpoints + IPC surface) or an even denser checklist for patching, say which format.

---

End of condensed manifest.
