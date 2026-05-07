# 🏆 DYLANDOS IPTV ULTIMATE — WINDOWS UPGRADE MANIFEST
## Complete Technical Build Guide — Electron + React + TypeScript
**Version 3.0 Roadmap — Based on World-Class Upgrade Plan**

---

## STACK REFERENCE
- **Runtime**: Electron 33.4.11 + Node.js
- **UI**: React 18 + TypeScript + TailwindCSS 3.4.15
- **Player**: MPV (primary, via Electron IPC) + hls.js (fallback)
- **Storage**: localStorage + `electron-store` (via IPC) + file system (via IPC)
- **Build**: Vite 6.0.3 → electron-builder 25.1.8
- **Video**: `electron/mpvManager.cjs` manages MPV subprocess via IPC
- **Project Root**: `d:\downloads\ULTIMATE IPTV NEW FUTURE\newtestwithworldclassupgradeattempt\`

---

## CURRENT STATE AUDIT (What Already Exists)

| Service/File | Status | Notes |
|---|---|---|
| `src/services/m3uParser.ts` | ✅ COMPLETE | Full M3U/M3U8 parser with tvg-id, catchup, groups |
| `src/services/xtreamApi.ts` | ✅ COMPLETE | Full Xtream Codes API client |
| `src/services/tmdb.ts` | ✅ PARTIAL | Service exists; UI integration incomplete |
| `src/services/storage.ts` | ✅ COMPLETE | localStorage + Electron IPC sync |
| `src/services/logoCache.ts` | ✅ COMPLETE | Logo URL caching |
| `src/services/xmltvEpg.ts` | ✅ COMPLETE | XMLTV EPG parser |
| `src/pages/GuidePage.tsx` | ✅ PARTIAL | `onPlayCatchup?` callback exists but no catch-up URL builder |
| `src/pages/DVRPage.tsx` | ✅ PARTIAL | Basic single recording; no series/keyword |
| `src/pages/SearchPage.tsx` | ✅ PARTIAL | Text-only, no TMDB enrichment, no EPG search |
| `src/pages/HomePage.tsx` | ✅ PARTIAL | Stats cards exist; no Netflix-style rows |
| `src/pages/SettingsPage.tsx` | ✅ PARTIAL | 10 tabs; missing parental, playlists, downloads |
| `src/types/settings.ts` | ✅ PARTIAL | Has `epgDaysToLoad`, `liveReconnectMaxAttempts`; missing parental/DVR series |
| Stalker Portal | ❌ MISSING | No StalkerApi service |
| Parental Controls | ❌ MISSING | No PIN system |
| MultiView | ❌ MISSING | No multi-MPV layout |
| Cloud Backup | ❌ MISSING | Local only |
| VOD Downloads | ❌ MISSING | No download queue |
| Sports Overlay | ❌ MISSING | No live scores |
| Timeshift | ❌ MISSING | No pause-live-TV |
| Auto-Refresh Worker | ❌ MISSING | Manual refresh only |

---

## COMPETITIVE FEATURE MATRIX — TARGET STATE

| Feature | TiviMate | DYLANDOS Win v1 | **DYLANDOS Win v3 TARGET** |
|---|---|---|---|
| Xtream Codes | ✅ | ✅ | ✅ |
| M3U Playlists | ✅ | ✅ (parser done) | ✅ + UI management |
| Stalker Portal | ✅ | ❌ | ✅ UPGRADE-02 |
| Catch-Up TV | ✅ | ⚠️ (callback stub) | ✅ UPGRADE-03 |
| MultiView | ✅ | ❌ | ✅ UPGRADE-04 |
| Parental Controls | ✅ | ❌ | ✅ UPGRADE-05 |
| Auto-Reconnect | ✅ | ⚠️ (settings only) | ✅ UPGRADE-06 |
| Playlist Auto-Refresh | ✅ | ❌ | ✅ UPGRADE-07 |
| Series/Keyword DVR | ✅ | ❌ | ✅ UPGRADE-08 |
| **TMDB Metadata UI** | ❌ | ⚠️ (service only) | 🚀 UPGRADE-09 |
| **AI Recommendations** | ❌ | ❌ | 🚀 UPGRADE-10 |
| Cloud Backup | ✅ | ❌ | ✅ UPGRADE-11 |
| PiP Mode | ❌ | ❌ | 🚀 UPGRADE-12 |
| VOD Downloads | ❌ | ❌ | 🚀 UPGRADE-13 |
| Advanced Search | ⚠️ | ⚠️ (text only) | 🚀 UPGRADE-14 |
| ABR Quality Select | ❌ | ❌ | 🚀 UPGRADE-15 |
| **Live Sports Scores** | ❌ | ❌ | 🚀 UPGRADE-16 |
| Logo Auto-Matcher | ❌ | ⚠️ | ✅ UPGRADE-17 |
| Subtitle Overhaul | ✅ | ⚠️ | ✅ UPGRADE-18 |
| Provider Config API | ❌ | ❌ | 🚀 UPGRADE-19 |
| 7-Day Color EPG | ✅ | ⚠️ | ✅ UPGRADE-20 |
| Timeshift | ✅ | ❌ | ✅ UPGRADE-21 |
| Stats Dashboard | ❌ | ⚠️ (MpvStatsOverlay) | 🚀 UPGRADE-22 |
| Custom Themes | ✅ | ✅ (5 themes) | ✅+ UPGRADE-23 |
| Keyboard Remapping | ❌ | ⚠️ (shortcut display) | 🚀 UPGRADE-24 |
| **MPV DVR + FFmpeg** | ❌ | ✅ **UNIQUE EDGE** | ✅ Keep |

---

# TIER 1 — TABLE-STAKES PARITY (Implement First)

---

## UPGRADE-01: M3U Playlist UI Management

**Status**: Parser ✅ done — UI management ❌ missing

**Gap**: Users can't add/manage M3U playlists from the UI. Need a multi-source playlist manager alongside Xtream Codes.

**Files to Create/Modify**:
- `src/services/playlistManager.ts` — new multi-source playlist manager
- `src/components/ProfileSelectionDialog.tsx` — add M3U tab alongside Xtream
- `src/types/xtream.ts` — add `PlaylistSource` union type
- `src/pages/SettingsPage.tsx` — add Playlists tab (UPGRADE-01 + UPGRADE-02)

**TypeScript Spec**:

```typescript
// src/services/playlistManager.ts

export type PlaylistSourceType = 'xtream' | 'm3u' | 'stalker';

export interface PlaylistSource {
  id: string;              // crypto.randomUUID()
  name: string;            // "My Sky Sports M3U"
  type: PlaylistSourceType;
  // Xtream fields
  serverUrl?: string;
  username?: string;
  password?: string;
  // M3U fields
  m3uUrl?: string;         // Remote URL
  m3uLocalPath?: string;   // Local file path (via dialog)
  // Stalker fields
  stalkerPortalUrl?: string;
  stalkerMac?: string;
  // Shared
  lastRefreshedAt: number;
  autoRefreshHours: number; // 0 = manual only
  isActive: boolean;
  channelCount: number;
  createdAt: number;
}

export class PlaylistManager {
  private sources: PlaylistSource[] = [];
  
  loadSources(): PlaylistSource[] { /* localStorage */ }
  saveSources(sources: PlaylistSource[]): void { /* localStorage */ }
  addSource(source: PlaylistSource): void
  removeSource(id: string): void
  updateSource(id: string, updates: Partial<PlaylistSource>): void
  getActiveSources(): PlaylistSource[]
  
  // Merge channels from all active sources into one unified list
  async refreshAll(
    onProgress: (sourceId: string, pct: number) => void
  ): Promise<void>
}
```

**UI Changes in `ProfileSelectionDialog.tsx`**:
```tsx
// Add tabs: [XTREAM CODES] [M3U PLAYLIST] [STALKER PORTAL]
// M3U tab: URL input OR "Browse..." button for local file
// Shows playlist name, URL, auto-refresh interval
// "Test & Save" validates the M3U fetches successfully
```

**Settings → Playlists Tab**:
```tsx
// List all saved playlists (Xtream + M3U + Stalker)
// Per row: name, type badge, channel count, last refreshed, [Refresh] [Edit] [Delete]
// [+ Add Playlist] button opens ProfileSelectionDialog in add mode
// Auto-refresh toggle per playlist
```

---

## UPGRADE-02: Stalker Portal (MAC-Based) Support

**Status**: ❌ Missing entirely

**Files to Create**:
- `src/services/stalkerApi.ts` — Full Stalker Portal handshake + API

**TypeScript Spec**:

```typescript
// src/services/stalkerApi.ts

export interface StalkerProfile {
  portalUrl: string;  // e.g. "http://myserver.com/stalker_portal"
  mac: string;        // e.g. "00:1A:79:XX:XX:XX"
  name: string;
}

export interface StalkerChannel {
  id: string;
  name: string;
  number: number;
  logo: string;
  cmd: string;        // encoded stream command
  tvArchive: number;  // 0 or 1
  genres: string;
}

export class StalkerApi {
  private portalUrl: string = '';
  private mac: string = '';
  private token: string = '';

  // Step 1: GET /portal.php?action=handshake&type=stb&token=
  //   Headers: Cookie: mac={mac}; stb_lang=en; timezone=UTC
  //   Returns: { js: { token: "...", random: "..." } }
  async handshake(portalUrl: string, mac: string): Promise<void>

  // Step 2: GET /portal.php?action=get_profile
  //   Headers: Authorization: Bearer {token}
  async getProfile(): Promise<StalkerProfile>

  // Step 3: GET /portal.php?action=get_all_channels&JsHttpRequest=1-xml
  async getChannels(): Promise<StalkerChannel[]>

  // Step 4: GET /portal.php?action=create_link&cmd={encoded_cmd}
  //   Returns the resolved playable stream URL
  async createLink(cmd: string): Promise<string>

  // EPG: GET /portal.php?action=get_epg_info&period=5&ch_id={id}
  async getEpg(channelId: string, days: number): Promise<StalkerProgram[]>
}

export const stalkerApi = new StalkerApi();
```

**Electron IPC note**: Stalker Portal auth requires setting Cookie headers — must route through `window.electronAPI.net.fetchJson` with custom headers, NOT through browser `fetch()` (CORS will block).

---

## UPGRADE-03: Catch-Up / Time-Shift TV

**Status**: ⚠️ `onPlayCatchup?` callback exists in GuidePage but catch-up URL builder is missing

**Files to Modify**:
- `src/services/xtreamApi.ts` — add `getCatchUpUrl()` method
- `src/pages/GuidePage.tsx` — wire up `onPlayCatchup`, show [▶ Replay] for past programs
- `src/components/EpgGrid.tsx` — differentiate past/live/future program blocks
- `src/pages/App.tsx` — handle catch-up navigation

**TypeScript Spec**:

```typescript
// In XtreamApi class — add:
getCatchUpUrl(
  streamId: number,
  startTimeMs: number,       // UTC epoch ms (program start)
  durationMins: number       // program length in minutes
): string {
  // Format: YYYY-MM-DD:HH-MM (UTC)
  const d = new Date(startTimeMs);
  const pad = (n: number) => String(n).padStart(2, '0');
  const startStr = `${d.getUTCFullYear()}-${pad(d.getUTCMonth()+1)}-${pad(d.getUTCDate())}:${pad(d.getUTCHours())}-${pad(d.getUTCMinutes())}`;
  return `${this.serverUrl}/timeshift/${this.username}/${this.password}/${durationMins}/${startStr}/${streamId}.ts`;
}

// In GuidePage.tsx — program block logic:
const isPast = new Date(program.stopTime) < new Date();
const isFuture = new Date(program.startTime) > new Date();
const hasCatchup = channel.tv_archive === 1;  // Xtream field

// Show buttons based on state:
// Past + catchup available → [▶ Replay]
// Future → [● Record]  
// Current → [▶ Watch Now]
// Past + no catchup → (no button)
```

**EpgGrid color logic**:
```tsx
// Past programs: slightly dimmer (opacity-50) + "Replay" overlay on hover
// Current program: pulsing green left border + progress bar
// Future programs: normal
// Past + catchup: show camera-replay icon overlay
```

---

## UPGRADE-04: MultiView (Multi-MPV Grid)

**Status**: ❌ Missing

**Files to Create**:
- `src/pages/MultiViewPage.tsx` — 2x1 / 2x2 layout with multiple MPV windows
- `src/components/MultiViewCell.tsx` — single cell with channel picker

**Electron approach**: Each MPV cell is a separate `<webview>` or managed as a child BrowserWindow via IPC. Simplest approach for Windows:
- Use MPV's `--wid` option to embed into div elements via `electronAPI.mpv.createSlot(slotIndex, hwnd)`
- OR: Render 4 separate VideoPlayerEngine components, each talking to a separate MPV instance (mpvManager needs multi-slot support)

**TypeScript Spec**:

```typescript
// src/pages/MultiViewPage.tsx

type MultiViewLayout = '1x1' | '2x1' | '2x2' | '3x1';

interface MultiViewCell {
  slotIndex: number;   // 0-3
  channel: XtreamChannel | null;
  isFocused: boolean;  // only focused cell plays audio
  isMuted: boolean;    // non-focused cells muted
}

// State:
const [cells, setCells] = useState<MultiViewCell[]>(
  Array.from({ length: 4 }, (_, i) => ({ slotIndex: i, channel: null, isFocused: i === 0, isMuted: i !== 0 }))
);
const [layout, setLayout] = useState<MultiViewLayout>('2x2');

// When cell focus changes:
// → Tell MPV slot of previously-focused cell: volume=0
// → Tell MPV slot of newly-focused cell: volume=100
// → Update OSD to show channel name

// Layout rendering:
// 2x1: two cells side by side, 50% width each, 100% height
// 2x2: four cells in 2x2 grid, 50% width, 50% height each
// 3x1: three cells side by side

// Channel picker: clicking empty cell opens LiveTVPage in modal/drawer
//   → select channel → starts MPV in that slot
```

**mpvManager.cjs additions**:
```javascript
// Multi-slot MPV management
const mpvInstances = new Map(); // slotIndex → MPV process

ipcMain.handle('mpv:startSlot', async (_, { slotIndex, url, volume }) => {
  // Kill existing MPV in that slot
  // Start new MPV subprocess for that slot
  // Return hwnd/socket path for IPC
});

ipcMain.handle('mpv:setSlotVolume', async (_, { slotIndex, volume }) => {
  // Send volume command to that slot's MPV
});

ipcMain.handle('mpv:stopSlot', async (_, { slotIndex }) => {
  // Kill MPV for that slot
});
```

---

## UPGRADE-05: Parental Controls

**Status**: ❌ Missing

**Files to Create**:
- `src/services/parentalControls.ts` — PIN hashing + category locking
- `src/components/PinEntryDialog.tsx` — PIN entry modal

**TypeScript Spec**:

```typescript
// src/services/parentalControls.ts

const ADULT_KEYWORDS = ['xxx', 'adult', '18+', 'erotic', 'playboy', 'x-rated'];

export class ParentalControls {
  private storageKey = 'dylandos:parental';

  // PIN stored as SHA-256 hex (never plaintext)
  async setPin(pin: string): Promise<void> {
    const hash = await hashPin(pin);
    localStorage.setItem(this.storageKey + ':pin', hash);
  }

  async verifyPin(pin: string): Promise<boolean> {
    const stored = localStorage.getItem(this.storageKey + ':pin');
    if (!stored) return true; // no PIN set = always unlocked
    return stored === await hashPin(pin);
  }

  isPinSet(): boolean {
    return !!localStorage.getItem(this.storageKey + ':pin');
  }

  lockCategory(categoryName: string): void {
    const locked = this.getLockedCategories();
    locked.add(categoryName.toLowerCase());
    localStorage.setItem(this.storageKey + ':locked', JSON.stringify([...locked]));
  }

  unlockCategory(categoryName: string): void { /* remove from set */ }

  isLocked(categoryName: string): boolean {
    return this.getLockedCategories().has(categoryName.toLowerCase());
  }

  getLockedCategories(): Set<string> {
    try {
      const raw = localStorage.getItem(this.storageKey + ':locked');
      return new Set(raw ? JSON.parse(raw) : []);
    } catch { return new Set(); }
  }

  isAdultCategory(categoryName: string): boolean {
    const name = categoryName.toLowerCase();
    return ADULT_KEYWORDS.some(kw => name.includes(kw));
  }

  // Auto-lock all adult categories (call on first launch)
  autoLockAdult(categories: { category_name: string }[]): void {
    categories
      .filter(c => this.isAdultCategory(c.category_name))
      .forEach(c => this.lockCategory(c.category_name));
  }
}

async function hashPin(pin: string): Promise<string> {
  const encoded = new TextEncoder().encode(pin);
  const hashBuffer = await crypto.subtle.digest('SHA-256', encoded);
  return Array.from(new Uint8Array(hashBuffer))
    .map(b => b.toString(16).padStart(2, '0')).join('');
}

export const parentalControls = new ParentalControls();
```

**PinEntryDialog.tsx**:
```tsx
// Grid of 0-9 buttons (3x4 layout) + backspace
// Shows PIN as dots: ●●●●
// Auto-submits after 4th digit
// onSuccess: () => void — called when PIN verified
// onDismiss: () => void
```

**Integration in LiveTVPage, MoviesPage, SeriesPage**:
```tsx
// Before rendering category content:
if (parentalControls.isPinSet() && parentalControls.isLocked(selectedCategory.category_name)) {
  // Show PinEntryDialog
  // Only render content after PIN verified
}
```

---

## UPGRADE-06: Auto-Reconnect / Network Resilience Engine

**Status**: ⚠️ `liveReconnectMaxAttempts` and `liveReconnectBaseDelayMs` exist in settings — logic missing

**Files to Modify**:
- `src/hooks/useMpv.ts` — add reconnect loop with exponential backoff
- `src/components/VideoPlayerEngine.tsx` — show reconnect banner
- `electron/mpvManager.cjs` — detect MPV crash/exit, signal renderer

**TypeScript Spec**:

```typescript
// src/services/streamResilience.ts

export class StreamResilienceEngine {
  private retryCount = 0;
  private retryTimer: ReturnType<typeof setTimeout> | null = null;
  private bufferingWatchdog: ReturnType<typeof setTimeout> | null = null;
  
  constructor(
    private maxRetries: number,
    private baseDelayMs: number,
    private onReconnecting: (attempt: number, maxAttempts: number) => void,
    private onReconnected: () => void,
    private onGaveUp: () => void,
    private onRestart: () => Promise<void>  // caller provides stream restart fn
  ) {}

  // Exponential backoff: baseDelay * 2^attempt, max 30s
  private getDelay(attempt: number): number {
    return Math.min(this.baseDelayMs * Math.pow(2, attempt), 30_000);
  }

  handleError(): void {
    if (this.retryCount >= this.maxRetries) {
      this.onGaveUp();
      return;
    }
    const delay = this.getDelay(this.retryCount);
    this.onReconnecting(this.retryCount + 1, this.maxRetries);
    this.retryTimer = setTimeout(async () => {
      this.retryCount++;
      try {
        await this.onRestart();
        this.retryCount = 0;
        this.onReconnected();
      } catch {
        this.handleError(); // recurse
      }
    }, delay);
  }

  // Call when MPV reports buffering stall > 15s
  startBufferingWatchdog(): void {
    this.bufferingWatchdog = setTimeout(() => this.handleError(), 15_000);
  }
  stopBufferingWatchdog(): void {
    if (this.bufferingWatchdog) clearTimeout(this.bufferingWatchdog);
  }

  reset(): void {
    this.retryCount = 0;
    if (this.retryTimer) clearTimeout(this.retryTimer);
    this.stopBufferingWatchdog();
  }

  dispose(): void { this.reset(); }
}
```

**VideoPlayerEngine.tsx reconnect banner**:
```tsx
{isReconnecting && (
  <div className="absolute top-4 left-1/2 -translate-x-1/2 z-50 
    flex items-center gap-3 bg-black/80 px-5 py-3 rounded-full
    backdrop-blur-sm border border-yellow-500/30">
    <div className="w-4 h-4 rounded-full border-2 border-yellow-400 
      border-t-transparent animate-spin" />
    <span className="text-yellow-400 text-sm font-medium">
      Reconnecting... attempt {reconnectAttempt} of {maxAttempts}
    </span>
  </div>
)}
```

---

## UPGRADE-07: Auto-Refresh Playlists & EPG

**Status**: ❌ Missing — manual refresh only

**Files to Create/Modify**:
- `src/hooks/useAutoRefresh.ts` — background refresh scheduler
- `src/App.tsx` — start auto-refresh on load, clean up on unmount
- `src/types/settings.ts` — already has `epgRefreshHours`; add `playlistRefreshHours`

**TypeScript Spec**:

```typescript
// src/hooks/useAutoRefresh.ts
export function useAutoRefresh({
  epgRefreshHours,
  playlistRefreshHours,
  onRefreshEpg,
  onRefreshPlaylists,
}: {
  epgRefreshHours: number;
  playlistRefreshHours: number;
  onRefreshEpg: () => Promise<void>;
  onRefreshPlaylists: () => Promise<void>;
}) {
  useEffect(() => {
    // EPG refresh interval
    let epgTimer: ReturnType<typeof setInterval> | null = null;
    if (epgRefreshHours > 0) {
      epgTimer = setInterval(onRefreshEpg, epgRefreshHours * 3_600_000);
    }
    
    // Playlist refresh interval
    let playlistTimer: ReturnType<typeof setInterval> | null = null;
    if (playlistRefreshHours > 0) {
      playlistTimer = setInterval(onRefreshPlaylists, playlistRefreshHours * 3_600_000);
    }
    
    return () => {
      if (epgTimer) clearInterval(epgTimer);
      if (playlistTimer) clearInterval(playlistTimer);
    };
  }, [epgRefreshHours, playlistRefreshHours]);
}
```

**Settings addition**:
```typescript
// src/types/settings.ts — add:
playlistRefreshHours: number;  // 0 = manual, 6 | 12 | 24 hours

// DEFAULT_SETTINGS:
playlistRefreshHours: 24,
```

---

## UPGRADE-08: Advanced DVR — Series Recording + Keyword Recording

**Status**: ❌ DVR exists (basic) — series/keyword scheduling missing

**Files to Modify/Create**:
- `src/pages/DVRPage.tsx` — add Schedule tab with series/keyword recording UI
- `src/services/dvrScheduler.ts` — scheduling + conflict detection
- `electron/mpvManager.cjs` — scheduled recording triggers
- `src/types/settings.ts` — add `dvrPreBufferSecs`, `dvrPostBufferSecs`

**TypeScript Spec**:

```typescript
// src/services/dvrScheduler.ts

export type RecordingType = 'once' | 'series' | 'keyword';
export type ConflictAction = 'skip' | 'stop-lower-priority';

export interface ScheduledRecording {
  id: string;
  channelId: string;
  channelName: string;
  programTitle: string;
  streamUrl: string;
  startTimeMs: number;
  endTimeMs: number;
  preBufferSecs: number;   // default 120
  postBufferSecs: number;  // default 120
  recordingType: RecordingType;
  // Series recording
  seriesKeyword: string;
  skipDuplicates: boolean;
  // Keyword recording  
  keyword: string;
  keywordChannelIds: string[];  // [] = all channels
  // Priority
  priority: number;  // 1-10
  conflictAction: ConflictAction;
  // Status
  status: 'pending' | 'recording' | 'completed' | 'failed' | 'cancelled';
  createdAt: number;
}

export class DvrScheduler {
  private schedules: ScheduledRecording[] = [];
  private timers: Map<string, ReturnType<typeof setTimeout>> = new Map();
  
  load(): void { /* localStorage */ }
  save(): void { /* localStorage */ }
  
  schedule(recording: ScheduledRecording): ConflictResolution {
    const conflicts = this.detectConflicts(recording);
    if (conflicts.length > 0 && recording.conflictAction === 'skip') {
      return { type: 'conflict', conflicting: conflicts };
    }
    // Start timer for recording start
    const msUntilStart = recording.startTimeMs - Date.now() - (recording.preBufferSecs * 1000);
    if (msUntilStart > 0) {
      const timer = setTimeout(() => this.startRecording(recording), msUntilStart);
      this.timers.set(recording.id, timer);
    }
    this.schedules.push(recording);
    this.save();
    return { type: 'scheduled' };
  }
  
  // Scan EPG for keyword matches and auto-schedule
  async scanKeywords(epgData: EPGData): Promise<number> {
    let scheduled = 0;
    const keywordRules = this.schedules.filter(s => s.recordingType === 'keyword');
    for (const rule of keywordRules) {
      const matches = findProgramMatches(epgData, rule.keyword, rule.keywordChannelIds);
      for (const match of matches) {
        if (!this.alreadyScheduled(match)) {
          this.schedule(buildScheduleFromProgram(match, rule));
          scheduled++;
        }
      }
    }
    return scheduled;
  }
  
  private detectConflicts(incoming: ScheduledRecording): ScheduledRecording[] {
    return this.schedules.filter(s => 
      s.status === 'pending' &&
      s.startTimeMs < incoming.endTimeMs && 
      incoming.startTimeMs < s.endTimeMs
    );
  }
  
  private async startRecording(recording: ScheduledRecording): Promise<void> {
    await window.electronAPI.dvr.startRecording({
      id: recording.id,
      url: recording.streamUrl,
      durationSecs: (recording.endTimeMs - recording.startTimeMs) / 1000 + recording.postBufferSecs,
      title: recording.programTitle,
      channelName: recording.channelName,
    });
  }
}

export const dvrScheduler = new DvrScheduler();
```

---

# TIER 2 — WORLD-CLASS DIFFERENTIATORS

---

## UPGRADE-09: TMDB Metadata UI (Netflix-Style VOD)

**Status**: ⚠️ `src/services/tmdb.ts` is full-featured — missing UI integration

**Files to Create/Modify**:
- `src/components/MovieDetailPanel.tsx` — full-bleed backdrop detail view (NEW)
- `src/pages/MoviesPage.tsx` — show TMDB ratings, posters, open detail panel
- `src/pages/SeriesPage.tsx` — same TMDB integration for series
- `src/hooks/useTmdbEnrichment.ts` — already exists, verify it's wired properly

**MovieDetailPanel.tsx spec**:
```tsx
// Slide-in panel from right OR full-screen overlay
// Contains:
//   - Full-bleed backdrop image (from TMDB backdropUrl) with gradient overlay
//   - Title + tagline
//   - Meta row: ★ 8.2  |  2023  |  2h 15m  |  Action, Thriller
//   - Synopsis (3 lines, expandable)
//   - Cast row: horizontal scroll of actor chips with profile photos
//   - Director badge
//   - Genre tags
//   - [▶ Play] [♥ Add to Favorites] [🔗 Trailer] buttons
//   - "More Like This" grid (3 columns, TMDB similar results)
// Keyboard: Escape to close, Enter to play
```

**MoviesPage card enhancement**:
```tsx
// Each movie card shows:
//   - TMDB poster (prefer TMDB over Xtream stream_icon)
//   - Star rating badge (bottom-right)
//   - Year badge (top-left)
//   - Click → opens MovieDetailPanel
//   - Double-click → plays directly
```

---

## UPGRADE-10: AI Recommendations + Netflix-Style HomePage

**Status**: ⚠️ HomePage has stats cards and quick actions — no personalized rows

**Files to Modify/Create**:
- `src/services/recommendationEngine.ts` — on-device scoring (NEW)
- `src/pages/HomePage.tsx` — full redesign with content rows
- `src/hooks/useRecommendations.ts` — React hook (NEW)

**TypeScript Spec**:

```typescript
// src/services/recommendationEngine.ts

interface WatchPattern {
  streamId: string;
  streamType: 'live' | 'movie' | 'series';
  genreAffinity: Record<string, number>;  // genre → total watch minutes
  hourlyUsage: Record<number, string[]>;  // hour → [streamIds]
}

export class RecommendationEngine {
  // Build genre affinity from watch history
  buildGenreAffinity(watchHistory: WatchProgress[]): Record<string, number> {
    // Use TMDB genre data for movies/series
    // Infer from group-title for live channels
  }
  
  // Time-of-day recommendations
  getTimeOfDayRecs(hour: number, watchHistory: WatchProgress[]): string[] {
    const usage = watchHistory
      .filter(w => new Date(w.timestamp).getHours() === hour)
      .map(w => w.id);
    // Return most frequently watched at this hour
    return [...new Set(usage)].slice(0, 10);
  }
  
  // Score content 0-1
  scoreContent(
    item: XtreamMovie | XtreamChannel,
    genreAffinity: Record<string, number>,
    watched: Set<string>,
    tmdbData?: TMDBMovieDetail
  ): number {
    let score = 0;
    // Genre match: +0.4
    // TMDB rating > 7.5: +0.3
    // Not yet watched: +0.2
    // Trending (recently added): +0.1
    return score;
  }
  
  async getRecommendations(
    movies: XtreamMovie[],
    channels: XtreamChannel[],
    watchHistory: WatchProgress[],
    tmdbCache: Map<number, TMDBMovieDetail>,
    limit = 20
  ): Promise<Array<XtreamMovie | XtreamChannel>> {
    // Score all content, return top N
  }
}

export const recommendationEngine = new RecommendationEngine();
```

**HomePage redesign**:
```tsx
// Replace current stats/quick-actions grid with:
// 1. Hero Banner (auto-scrolling, 3s interval, top 3 recommendations)
//    - Full-width card with TMDB backdrop
//    - Gradient overlay with title + rating + synopsis
//    - [▶ Play] [ℹ Info] buttons
// 2. "Continue Watching" row (from WatchProgress, sorted by recency, show progress %)
// 3. "Recommended For You" row (RecommendationEngine output)
// 4. "Live TV Now" row (current EPG programs, with live indicator)
// 5. "Top Rated" row (TMDB rating >= 7.5)
// 6. "Recently Added" row (latest movies/series)
// Each row: horizontal scroll, 160×240 cards with TMDB poster
// Card on hover: scale 1.05x + show rating badge + play button overlay
```

---

## UPGRADE-11: Cloud Backup & Cross-Device Export/Import

**Status**: ❌ Local only — no cloud or file-based backup

**Windows approach**: No Firebase dependency needed. Use file-based JSON export/import (Electron `dialog` API) as primary, with optional self-hosted sync endpoint.

**Files to Create/Modify**:
- `src/services/cloudSync.ts` — export/import JSON backup
- `src/pages/SettingsPage.tsx` — add backup/restore UI to Account tab
- `electron/main.cjs` — expose `dialog.showSaveDialog` + `dialog.showOpenDialog` via IPC

**TypeScript Spec**:

```typescript
// src/services/cloudSync.ts

export interface BackupPayload {
  version: 3;
  exportedAt: number;
  appVersion: string;
  profiles: XtreamProfile[];          // NOT passwords in future (but for now include)
  playlists: PlaylistSource[];
  favorites: string[];
  watchProgress: WatchProgress[];
  settings: AppSettings;
  scheduledRecordings: ScheduledRecording[];
  parentalLockedCategories: string[];
}

export async function exportBackup(): Promise<void> {
  const payload: BackupPayload = {
    version: 3,
    exportedAt: Date.now(),
    appVersion: window.electronAPI?.version ?? '1.0.0',
    profiles: loadProfiles(),
    playlists: playlistManager.loadSources(),
    favorites: loadFavorites(),
    watchProgress: loadWatchProgress(),
    settings: loadSettings(),
    scheduledRecordings: dvrScheduler.schedules,
    parentalLockedCategories: [...parentalControls.getLockedCategories()],
  };
  
  // Prompt save dialog via Electron IPC
  const filePath = await window.electronAPI.showSaveDialog({
    defaultPath: `dylandos-backup-${new Date().toISOString().split('T')[0]}.json`,
    filters: [{ name: 'DYLANDOS Backup', extensions: ['json'] }],
  });
  
  if (filePath) {
    await window.electronAPI.writeFile(filePath, JSON.stringify(payload, null, 2));
  }
}

export async function importBackup(): Promise<BackupPayload | null> {
  const filePath = await window.electronAPI.showOpenDialog({
    filters: [{ name: 'DYLANDOS Backup', extensions: ['json'] }],
    properties: ['openFile'],
  });
  
  if (!filePath) return null;
  const content = await window.electronAPI.readFile(filePath);
  const payload = JSON.parse(content) as BackupPayload;
  // Validate version field, then restore
  return payload;
}
```

---

## UPGRADE-12: Picture-in-Picture (PiP) Mode

**Status**: ❌ Missing

**Windows/Electron approach**: Create a small always-on-top frameless child BrowserWindow that shows only the MPV video surface (no controls). Link to the main MPV socket.

**Files to Modify**:
- `electron/main.cjs` — add PiP window creation + `ipcMain.handle('pip:enter')` / `pip:exit`
- `src/components/VideoPlayerEngine.tsx` — add PiP button + hook
- `src/hooks/usePip.ts` — PiP state management (NEW)

**electron/main.cjs additions**:
```javascript
let pipWindow = null;

ipcMain.handle('pip:enter', async (_, { width = 400, height = 225 } = {}) => {
  if (pipWindow) return; // already in PiP
  
  pipWindow = new BrowserWindow({
    width, height,
    x: screenWidth - width - 20,
    y: screenHeight - height - 60,
    frame: false,
    alwaysOnTop: true,
    resizable: true,
    skipTaskbar: true,
    transparent: false,
    webPreferences: { nodeIntegration: false },
  });
  
  // Redirect MPV output to PiP window using --wid
  // OR show video via second mpv --external-file pointing to same stream
  pipWindow.loadURL('about:blank');
  pipWindow.on('closed', () => { pipWindow = null; });
  return true;
});

ipcMain.handle('pip:exit', async () => {
  pipWindow?.close();
  pipWindow = null;
});
```

---

## UPGRADE-13: VOD Downloads for Offline Playback

**Status**: ❌ Missing

**Files to Create**:
- `src/services/vodDownloadManager.ts` — download queue management
- `src/pages/DownloadsPage.tsx` — download queue UI (NEW PAGE)
- `src/pages/App.tsx` — add Downloads nav item
- `electron/main.cjs` — expose FFmpeg download via IPC (uses vendor/ffmpeg)

**TypeScript Spec**:

```typescript
// src/services/vodDownloadManager.ts

export type DownloadStatus = 'queued' | 'downloading' | 'completed' | 'failed' | 'cancelled';

export interface VodDownload {
  id: string;
  streamId: string;
  title: string;
  streamUrl: string;
  outputPath: string;     // selected by user via dialog
  filename: string;       // "{title}.mp4"
  status: DownloadStatus;
  progress: number;       // 0-100
  sizeBytes: number;
  downloadedBytes: number;
  startedAt: number;
  completedAt?: number;
  error?: string;
}

// electron/main.cjs implementation:
// Uses vendor/ffmpeg/ffmpeg.exe to download:
//   ffmpeg -i {streamUrl} -c copy -movflags +faststart {outputPath}
// Progress via parsing FFmpeg stderr: "time=HH:MM:SS.ms"
// Sends progress events via BrowserWindow.webContents.send('download:progress', ...)
```

**DownloadsPage.tsx**:
```tsx
// List of downloads with:
//   - Title, status badge, progress bar (for active)
//   - File size, download speed (bytes/sec)
//   - [Pause] [Cancel] [Open File] [Open Folder] buttons
//   - Completed downloads show [▶ Play Offline] button
//   - [+ Download] button opens current Movies/Series list to pick content
// Filter: All | Downloading | Completed | Failed
```

---

## UPGRADE-14: Advanced Search — TMDB-Enriched + EPG Search

**Status**: ⚠️ Basic text search exists — TMDB enrichment and EPG search missing

**Files to Modify**:
- `src/pages/SearchPage.tsx` — add EPG tab, TMDB metadata in results, filter chips
- `src/services/searchService.ts` — unified search across Live + VOD + Series + EPG (NEW)

**TypeScript Spec**:

```typescript
// src/services/searchService.ts

export interface SearchResult {
  id: string;
  type: 'live' | 'movie' | 'series' | 'epg';
  name: string;
  logoUrl?: string;
  posterUrl?: string;  // TMDB poster
  rating?: number;     // TMDB
  year?: number;
  groupTitle?: string;
  epgProgram?: EPGProgram;  // for EPG results
  data: XtreamChannel | XtreamMovie | XtreamSeries | EPGProgram;
}

export function unifiedSearch(
  query: string,
  channels: XtreamChannel[],
  movies: XtreamMovie[],
  series: XtreamSeries[],
  epgData: EPGData | null,
  tmdbCache: Map<number, TMDBMovieDetail>,
  tab: 'all' | 'live' | 'movies' | 'series' | 'epg'
): SearchResult[] {
  const q = query.toLowerCase().trim();
  if (!q || q.length < 2) return [];
  
  const results: SearchResult[] = [];
  
  // Score function: exact match = 1.0, starts-with = 0.8, contains = 0.5
  const score = (name: string): number => {
    const n = name.toLowerCase();
    if (n === q) return 1.0;
    if (n.startsWith(q)) return 0.8;
    if (n.includes(q)) return 0.5;
    return 0;
  };
  
  if (tab === 'all' || tab === 'live') {
    channels.filter(c => score(c.name) > 0).forEach(c => results.push({
      id: c.stream_id.toString(), type: 'live', name: c.name,
      logoUrl: c.stream_icon, groupTitle: c.category_name, data: c,
      _score: score(c.name),
    } as any));
  }
  
  if (tab === 'all' || tab === 'movies') {
    movies.filter(m => score(m.name) > 0 || (m.tmdb_id && searchTmdb(tmdbCache, m.tmdb_id, q))).forEach(m => {
      const tmdb = tmdbCache.get(m.tmdb_id);
      results.push({ id: m.stream_id.toString(), type: 'movie', name: m.name,
        posterUrl: tmdb?.poster_path ? `https://image.tmdb.org/t/p/w300${tmdb.poster_path}` : m.stream_icon,
        rating: tmdb?.vote_average, year: tmdb ? new Date(tmdb.release_date).getFullYear() : undefined,
        data: m,
      });
    });
  }
  
  // EPG search: search program titles for today + next 7 days
  if ((tab === 'all' || tab === 'epg') && epgData) {
    searchEpgPrograms(epgData, q).slice(0, 20).forEach(p => {
      results.push({ id: p.id, type: 'epg', name: p.title, data: p, epgProgram: p });
    });
  }
  
  return results.sort((a, b) => (b as any)._score - (a as any)._score);
}
```

**Search filter chips**:
```tsx
// Genre | Rating (>7) | Year | Language
// [All] [Action] [Comedy] [Drama] [Documentary] [Sports] [News] [Kids]
// [Rating 7+] [Year: 2023] [Year: 2024]
```

---

## UPGRADE-15: ABR Quality Selection

**Status**: ❌ Missing

**Files to Modify**:
- `src/components/VideoPlayerEngine.tsx` — add quality picker button in controls
- `electron/mpvManager.cjs` — expose quality track selection

**Spec**: For HLS `.m3u8` streams, MPV can select video quality via `--ytdl-format`. Parse the M3U8 manifest to find available variants, present in a picker. For TS streams, provide alternate stream variants when Xtream provides them (HD/SD variants with matching names).

```typescript
interface QualityOption {
  label: string;    // "4K UHD" | "1080p HD" | "720p HD" | "480p SD" | "Auto"
  bandwidth?: number;
  resolution?: string;
  streamUrl: string;
}

// Quality button in player controls (top-right):
// Shows current quality label
// Click → picker list (up to 6 options + "Auto")
// On select → restart MPV with new URL
```

---

## UPGRADE-16: Sports Mode — Live Scores Overlay

**Status**: ❌ Missing

**Files to Create**:
- `src/services/sportsScores.ts` — TheSportsDB free API
- `src/components/SportsOverlay.tsx` — minimal corner overlay

**TypeScript Spec**:

```typescript
// src/services/sportsScores.ts
// TheSportsDB free tier: https://www.thesportsdb.com/api/v1/json/3/
// No API key needed for free tier

const SPORTS_KEYWORDS = ['sport', 'football', 'soccer', 'basketball', 'nfl', 'nba', 
  'cricket', 'tennis', 'f1', 'racing', 'boxing', 'ufc', 'mma'];

export function detectSportFromEpg(programTitle: string): string | null {
  const t = programTitle.toLowerCase();
  if (t.includes('football') || t.includes('soccer')) return 'soccer';
  if (t.includes('basketball') || t.includes('nba')) return 'basketball';
  if (t.includes('nfl') || t.includes('american football')) return 'americanfootball';
  // etc.
  return null;
}

export async function fetchLiveScores(sport: string, eventName: string): Promise<LiveScore | null> {
  // GET https://www.thesportsdb.com/api/v1/json/3/livescore.php?s={sport}
  // Returns live events with scores
  // Match by eventName similarity
}

export interface LiveScore {
  homeTeam: string;
  awayTeam: string;
  homeScore: string;
  awayScore: string;
  timeElapsed: string;  // e.g. "45'" or "Q3"
  status: string;       // "In Progress" | "Half Time" etc.
}
```

**SportsOverlay.tsx**:
```tsx
// Top-right corner, 200px wide
// Shows: [Team A] 2 - 1 [Team B]  [45']
// Fades in when sport detected, auto-updates every 60s
// I key (or keyboard shortcut) toggles visibility
// Semi-transparent background, minimal design
```

---

## UPGRADE-17: Channel Logo Auto-Matcher

**Status**: ⚠️ `logoCache.ts` exists — auto-matching against community database missing

**Files to Modify**:
- `src/services/logoCache.ts` — add community logo database lookup
- `src/services/logoMatcher.ts` — fuzzy channel name matching (NEW)

**Spec**:
```typescript
// src/services/logoMatcher.ts
// Community logo index: https://github.com/tv-logo/tv-logos
// Fetch JSON index, match by:
//   1. tvg-id exact match
//   2. Channel name fuzzy (Levenshtein distance <= 2, case-insensitive)
//   3. Normalize: remove "HD", "SD", "FHD", "4K", "+1", spaces

export async function findCommunityLogo(
  channelName: string,
  tvgId: string
): Promise<string | null> {
  // Fetch logo index (cache for 7 days in localStorage)
  // Return CDN URL for matched logo
}

// In logoCache.ts — after checking Xtream-provided logo:
// If logo 404s or is missing → try findCommunityLogo(channelName, tvgId)
// Cache result per channel ID
```

---

## UPGRADE-18: Subtitle Support Overhaul

**Status**: ⚠️ Basic subtitle settings in SettingsPage — missing external file loading, offset control, OpenSubtitles

**Files to Modify**:
- `src/components/VideoPlayerEngine.tsx` — add subtitle controls panel
- `electron/main.cjs` — expose `dialog.showOpenDialog` for SRT/VTT files
- `electron/mpvManager.cjs` — `--sub-file`, `--sub-delay`, `--sub-font-size` etc.
- `src/pages/SettingsPage.tsx` — expand Subtitles tab

**MPV subtitle commands via IPC**:
```typescript
// Load external subtitle file:
await window.electronAPI.mpv.command(['sub-add', filePath, 'select', 'External Subtitle', 'eng']);

// Set delay (seconds):
await window.electronAPI.mpv.setProperty('sub-delay', offsetSeconds);

// Font size:
await window.electronAPI.mpv.setProperty('sub-font-size', fontSize);

// Color (hex → MPV format):
await window.electronAPI.mpv.setProperty('sub-color', '#FFFFFFFF');
```

**Subtitle panel in player** (visible on subtitle button click):
```
[Load SRT/VTT file...]
Delay: [◀ -0.5s] 0.0s [+0.5s ▶]
Size: [S] [M] [L] [XL]
Color: [⬜ White] [🟨 Yellow] [🩵 Cyan]
Background: [None] [25%] [50%] [75%]
[Search OpenSubtitles for "{title}"...]
```

**OpenSubtitles integration** (settings tab — user provides API key):
```typescript
// GET https://api.opensubtitles.com/api/v1/subtitles
//   ?imdb_id={id}&languages=en&type=movie
//   Headers: Api-Key: {userApiKey}
// Present list of subtitle files → download → load into MPV
```

---

## UPGRADE-19: Provider Config API (White-Label)

**Status**: ❌ Missing

**Files to Create**:
- `src/services/providerConfig.ts` — fetch + apply provider config JSON

**Spec**:
```typescript
export interface ProviderConfig {
  providerName: string;
  providerLogoUrl: string;
  accentColor: string;          // CSS hex for theme override
  serverUrl: string;
  epgUrl?: string;
  supportEmail?: string;
  supportUrl?: string;
  featuredChannelIds?: string[];
  hiddenCategories?: string[];
  welcomeMessage?: string;
  branding?: {
    sidebarTitle: string;
    windowTitle: string;
  };
}

// User enters provider config URL in Settings → General
// App fetches JSON, validates schema, applies:
//   - accentColor → overrides CSS variable --accent
//   - featuredChannelIds → shown at top of Live TV
//   - hiddenCategories → filtered from all lists
//   - providerLogoUrl → shown in sidebar header
```

---

## UPGRADE-20: Advanced EPG — Color-Coded Genres + Multi-Day Navigation

**Status**: ⚠️ `epgDaysToLoad` in settings exists — color coding + multi-day UI navigation missing in GuidePage

**Files to Modify**:
- `src/pages/GuidePage.tsx` — add day selector row, color coding
- `src/components/EpgGrid.tsx` — program block colors by genre + catch-up state

**Genre color map**:
```typescript
const GENRE_COLORS: Record<string, string> = {
  'news': '#1565C0',          // blue
  'sport': '#2E7D32',         // green
  'sports': '#2E7D32',
  'movie': '#6A1B9A',         // purple
  'movies': '#6A1B9A',
  'kids': '#F57F17',          // amber
  'children': '#F57F17',
  'documentary': '#00695C',   // teal
  'entertainment': '#B71C1C', // red
  'music': '#880E4F',         // pink
  'drama': '#4527A0',         // deep purple
};

function getProgramColor(program: EPGProgram): string {
  const category = (program.category || '').toLowerCase();
  return Object.entries(GENRE_COLORS).find(([k]) => category.includes(k))?.[1] ?? '#374151';
}
```

**Day selector** in GuidePage:
```tsx
// Horizontal pill row above EPG grid:
// [Mon 14] [Tue 15] [Wed 16] [▶ TODAY ◀] [Fri 18] [Sat 19] [Sun 20]
// Selected day highlighted with accent color
// Past days: show in grey, clicking switches to catch-up mode
// Future days: show normally, clicking switches to schedule mode
// Today: scroll to current time on load
```

**EPG search panel** (Ctrl+F or search icon):
```tsx
// Text input overlay
// Filters visible channels to those with matching programs
// Highlights matching program blocks
// "Search all 7 days" option
```

---

## UPGRADE-21: Timeshift / Pause Live TV

**Status**: ❌ Missing

**Windows approach**: Use FFmpeg to write to a rolling buffer file while playback continues. MPV seeks within the buffer file.

**Files to Create/Modify**:
- `src/services/timeshiftService.ts` — timeshift state management
- `electron/mpvManager.cjs` — timeshift FFmpeg process + MPV seekable buffer
- `src/components/VideoPlayerEngine.tsx` — timeshift controls UI

**Spec**:
```typescript
// Timeshift workflow:
// 1. When user watches live TV, MPV plays from stream normally
// 2. On PAUSE press:
//    a. Start ffmpeg recording to temp file: 
//       ffmpeg -i {streamUrl} -c copy {tempDir}/timeshift_buffer.ts
//    b. MPV pauses visually (show buffered frame)
// 3. On PLAY press:
//    a. MPV opens the buffer file (file:// URI) and seeks to pause position
//    b. FFmpeg continues recording ahead
// 4. User can seek backward up to buffer size (max 2h = ~7GB for 1080p)
// 5. Seeking to LIVE position: MPV reconnects to live stream, stops FFmpeg

// UI: show progress bar with "LIVE" marker at right end
// Indicator: red dot "LIVE" → orange clock "TIMESHIFTED (+HH:MM:SS)"
// [◀◀ -30s] [◀ -10s] progress bar [LIVE ▶▶] button
```

---

## UPGRADE-22: Statistics Dashboard & MPV Debug Overlay

**Status**: ⚠️ `MpvStatsOverlay.tsx` exists — full stats dashboard missing

**Files to Create/Modify**:
- `src/pages/StatsPage.tsx` — full diagnostics dashboard (NEW or SettingsPage tab)
- `src/components/MpvStatsOverlay.tsx` — expand with network speed, stream info
- `electron/mpvManager.cjs` — expose full MPV stats via IPC

**Stats to show**:
```
Player Engine:    MPV 0.39 (or hls.js 1.x)
Stream URL:       http://server:port/user/pass/12345.ts (truncated)
Video Codec:      H.264 (hardware: DXVA2)
Resolution:       1920×1080 @ 25fps
Bitrate:          4.2 Mbps
Dropped Frames:   0 / 1024 total
Audio Codec:      AAC 48kHz 2ch
Audio Delay:      0ms
Buffer:           3.2s
Network Speed:    8.7 Mbps
Uptime:           00:14:32
Cache:            12.4 MB
```

**Full StatsPage**: Network diagnostics — ping server, measure download speed to IPTV server, test stream URL reachability, show DNS resolution time.

---

## UPGRADE-23: Custom Theme Engine (Expanded)

**Status**: ⚠️ 5 themes exist — needs live preview, more themes, accent color picker

**Files to Modify**:
- `src/pages/SettingsPage.tsx` — appearance tab with live preview
- `src/index.css` — ensure all theme vars are CSS custom properties (check current state)

**New themes to add**:
```
neon-cyan (existing)    → Dark background + cyan accent
neon-purple (existing)  → Dark background + purple accent
neon-green (existing)   → Dark background + green accent
dylandos-ultra (existing)
dylandos-fire (existing)
amoled-black (NEW)      → Pure #000000 background, white accents
netflix-dark (NEW)      → #141414 background, red accent
classic-grey (NEW)      → Dark grey like TiviMate
sports-green (NEW)      → Black + sports green + stats accent
```

**Live preview** in Appearance tab:
- Mini mockup of EPG row + channel list + player controls rendered in real-time as user picks theme
- Accent color picker: hue wheel or preset swatches
- Apply instantly (React context update, no reload needed)

---

## UPGRADE-24: Keyboard / Mouse Shortcut Remapping

**Status**: ⚠️ Shortcuts displayed in Settings → Keyboard but not user-remappable

**Files to Create/Modify**:
- `src/services/keyboardMapper.ts` — user-defined key bindings storage
- `src/pages/SettingsPage.tsx` — keyboard tab becomes interactive remap table
- `src/hooks/useKeyboardShortcuts.ts` — use mapped keys instead of hardcoded

**TypeScript Spec**:
```typescript
// src/services/keyboardMapper.ts

export type ShortcutAction =
  | 'toggle-play-pause' | 'toggle-fullscreen' | 'toggle-mute'
  | 'volume-up' | 'volume-down' | 'seek-forward-10' | 'seek-back-10'
  | 'seek-forward-30' | 'seek-back-30' | 'next-channel' | 'prev-channel'
  | 'toggle-guide' | 'toggle-search' | 'toggle-favorites'
  | 'toggle-pip' | 'start-recording' | 'open-dvr' | 'screenshot'
  | 'toggle-subtitles' | 'toggle-audio-tracks' | 'toggle-stats'
  | 'toggle-multiview' | 'open-settings' | 'escape';

export interface KeyBinding {
  action: ShortcutAction;
  label: string;           // Human-readable action name
  defaultKey: string;      // e.g. "Space", "F", "ArrowRight"
  userKey: string | null;  // null = use default
  category: string;        // "Playback" | "Navigation" | "DVR" | "UI"
}

export const defaultBindings: KeyBinding[] = [
  { action: 'toggle-play-pause', label: 'Play / Pause', defaultKey: 'Space', userKey: null, category: 'Playback' },
  { action: 'seek-forward-30', label: 'Skip Forward 30s', defaultKey: 'ArrowRight', userKey: null, category: 'Playback' },
  // ...etc
];

export class KeyboardMapper {
  private bindings: KeyBinding[] = [...defaultBindings];
  
  load(): void { /* localStorage */ }
  save(): void { /* localStorage */ }
  
  getKey(action: ShortcutAction): string {
    const b = this.bindings.find(b => b.action === action);
    return b?.userKey ?? b?.defaultKey ?? '';
  }
  
  setKey(action: ShortcutAction, key: string): void { /* update + save */ }
  resetAll(): void { this.bindings = [...defaultBindings]; this.save(); }
}

export const keyboardMapper = new KeyboardMapper();
```

**Keyboard tab UI**:
```tsx
// Table: Action | Category | Current Key | [Remap]
// Click [Remap] → "Press any key..." input capture
// Press Escape to cancel, any other key to set binding
// Conflict detection: if key already used, show warning
// [Reset All Defaults] button
```

---

## UPGRADE-25: Subscription Management / License Display

**Status**: ❌ No subscription info displayed from Xtream

**Files to Modify**:
- `src/services/xtreamApi.ts` — expose `user_info` from auth response
- `src/pages/SettingsPage.tsx` — show account/subscription info in Account tab
- `src/types/xtream.ts` — add `XtreamUserInfo` interface

**TypeScript Spec**:
```typescript
// In XtreamAuth response — expose user_info:
interface XtreamUserInfo {
  username: string;
  password: string;
  message: string;
  auth: number;           // 1 = authenticated
  status: string;         // "Active" | "Expired" | "Banned"
  exp_date: string | null; // Unix timestamp string or null
  is_trial: string;       // "0" | "1"
  active_cons: string;    // current connections
  max_connections: string;
  allowed_output_formats: string[];
}

// Settings → Account tab shows:
// Username: johndoe
// Status: ● Active  (red if Expired)
// Expires: Dec 31, 2025  (or "Lifetime")
// Connections: 1 / 3 active
// Trial: No
// Formats: TS, M3U8, RTMPe
// Server: http://server.com:8080
// [Test Connection]  [Reconnect]
```

---

# BUILD ORDER (PRIORITIZED SPRINTS)

## Sprint 1 — Parity Features (Start Here)
| # | Upgrade | File(s) | Effort |
|---|---|---|---|
| 1 | M3U Playlist UI | `ProfileSelectionDialog.tsx`, `playlistManager.ts`, Settings Playlists tab | Medium |
| 2 | Stalker Portal API | `stalkerApi.ts`, ProfileSelectionDialog M3U/Stalker tabs | Medium |
| 3 | Catch-Up TV | `xtreamApi.ts` + `GuidePage.tsx` + `EpgGrid.tsx` | Medium |
| 4 | Parental Controls | `parentalControls.ts`, `PinEntryDialog.tsx`, LiveTVPage integration | Medium |
| 5 | Auto-Reconnect | `streamResilience.ts`, `VideoPlayerEngine.tsx` reconnect banner | Small |
| 6 | Auto-Refresh | `useAutoRefresh.ts`, `App.tsx`, settings field | Small |

## Sprint 2 — Killer Features
| # | Upgrade | File(s) | Effort |
|---|---|---|---|
| 7 | TMDB UI | `MovieDetailPanel.tsx`, `MoviesPage.tsx`, `SeriesPage.tsx` | Large |
| 8 | Netflix HomePage | `HomePage.tsx` full redesign, `recommendationEngine.ts` | Large |
| 9 | Advanced Search | `SearchPage.tsx` EPG tab, `searchService.ts`, TMDB in results | Medium |
| 10 | EPG Color + Multi-Day | `GuidePage.tsx` day selector, `EpgGrid.tsx` genre colors | Medium |
| 11 | Advanced DVR | `DVRPage.tsx` schedule tab, `dvrScheduler.ts` | Large |

## Sprint 3 — Differentiators
| # | Upgrade | File(s) | Effort |
|---|---|---|---|
| 12 | Cloud Backup | `cloudSync.ts`, Settings Account tab, Electron dialogs | Medium |
| 13 | PiP Mode | `main.cjs` PiP window, `usePip.ts`, player button | Medium |
| 14 | VOD Downloads | `vodDownloadManager.ts`, `DownloadsPage.tsx`, FFmpeg IPC | Large |
| 15 | ABR Quality | `VideoPlayerEngine.tsx` quality picker, M3U8 manifest parse | Medium |
| 16 | Subtitle Overhaul | `VideoPlayerEngine.tsx` panel, MPV sub commands, OpenSubtitles | Medium |

## Sprint 4 — Innovation + Polish
| # | Upgrade | File(s) | Effort |
|---|---|---|---|
| 17 | Timeshift | `timeshiftService.ts`, FFmpeg buffer, MPV seek, UI controls | X-Large |
| 18 | Sports Overlay | `sportsScores.ts`, `SportsOverlay.tsx` | Small |
| 19 | Logo Auto-Matcher | `logoMatcher.ts`, `logoCache.ts` enhancement | Small |
| 20 | Theme Engine | More themes, live preview, accent color picker | Medium |
| 21 | Keyboard Remapping | `keyboardMapper.ts`, Settings Keyboard tab interactive | Medium |
| 22 | Stats Dashboard | `StatsPage.tsx`, MPV stats IPC expansion | Medium |
| 23 | Provider Config API | `providerConfig.ts`, Settings General tab | Small |
| 24 | MultiView | `MultiViewPage.tsx`, `mpvManager.cjs` multi-slot | X-Large |
| 25 | Subscription Info | `xtreamApi.ts` user_info, Settings Account tab | Small |

---

# NEW FILES TO CREATE (FULL LIST)

```
src/services/playlistManager.ts       (UPGRADE-01)
src/services/stalkerApi.ts            (UPGRADE-02)
src/services/streamResilience.ts      (UPGRADE-06)
src/services/dvrScheduler.ts          (UPGRADE-08)
src/services/recommendationEngine.ts  (UPGRADE-10)
src/services/cloudSync.ts             (UPGRADE-11)
src/services/vodDownloadManager.ts    (UPGRADE-13)
src/services/searchService.ts         (UPGRADE-14)
src/services/sportsScores.ts          (UPGRADE-16)
src/services/logoMatcher.ts           (UPGRADE-17)
src/services/providerConfig.ts        (UPGRADE-19)
src/services/timeshiftService.ts      (UPGRADE-21)
src/services/keyboardMapper.ts        (UPGRADE-24)
src/components/PinEntryDialog.tsx     (UPGRADE-05)
src/components/MovieDetailPanel.tsx   (UPGRADE-09)
src/components/SportsOverlay.tsx      (UPGRADE-16)
src/hooks/useAutoRefresh.ts           (UPGRADE-07)
src/hooks/usePip.ts                   (UPGRADE-12)
src/pages/MultiViewPage.tsx           (UPGRADE-04)
src/pages/DownloadsPage.tsx           (UPGRADE-13)
```

# FILES TO MODIFY (SIGNIFICANT CHANGES)

```
src/components/ProfileSelectionDialog.tsx   — Add M3U + Stalker tabs
src/components/VideoPlayerEngine.tsx        — Reconnect banner, PiP btn, quality picker, subtitle panel, timeshift controls
src/components/EpgGrid.tsx                  — Genre colors, catch-up indicators, program state variants
src/components/MpvStatsOverlay.tsx          — Expand stats shown
src/pages/HomePage.tsx                      — Full Netflix-style row redesign
src/pages/GuidePage.tsx                     — Day selector, catch-up buttons, EPG search
src/pages/MoviesPage.tsx                    — TMDB posters + detail panel
src/pages/SeriesPage.tsx                    — TMDB integration
src/pages/SearchPage.tsx                    — EPG tab, TMDB results, filter chips
src/pages/DVRPage.tsx                       — Schedule tab, series/keyword recording
src/pages/SettingsPage.tsx                  — 3 new tabs: Playlists, Parental, Downloads; expand existing
src/types/settings.ts                       — New fields: parental, DVR series, playlist refresh
src/types/xtream.ts                         — PlaylistSource union type, XtreamUserInfo
src/services/xtreamApi.ts                   — getCatchUpUrl(), user_info exposure
src/services/logoCache.ts                   — Community logo fallback via logoMatcher
electron/main.cjs                           — PiP window, file dialogs, download progress IPC
electron/mpvManager.cjs                     — Multi-slot MPV, subtitle commands, timeshift FFmpeg
```

---

# VERSION TARGETS

| Version | Includes |
|---|---|
| v2.1.0 (current) | D-pad fixes, DVR storage D-pad |
| v2.5.0 | Sprint 1 complete (parity) |
| v2.8.0 | Sprint 2 complete (TMDB, EPG color, advanced DVR) |
| v3.0.0 | Sprint 3+4 complete (PiP, downloads, timeshift, multiview) |
