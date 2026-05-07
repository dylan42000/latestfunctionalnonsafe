// ─── DVR Scheduler Service ───────────────────────────────────────────────────
// Manages scheduled, series, and keyword-based DVR recordings.
// Persists to localStorage. Fires recordings via Electron IPC (electronAPI.dvr).

export type RecordingType = 'once' | 'series' | 'keyword';
export type RecordingStatus = 'pending' | 'recording' | 'completed' | 'failed' | 'cancelled';
export type ConflictAction = 'skip' | 'stop-lower-priority';

export interface ScheduledRecording {
  id: string;
  channelId: string;
  channelName: string;
  programTitle: string;
  streamUrl: string;
  startTimeMs: number;
  endTimeMs: number;
  preBufferSecs: number;    // default 120
  postBufferSecs: number;   // default 120
  recordingType: RecordingType;
  // Series recording
  seriesKeyword: string;    // match title keyword across EPG
  skipDuplicates: boolean;
  // Keyword recording
  keyword: string;          // auto-record any program containing this word
  keywordChannelIds: string[];  // [] = all channels
  // Priority
  priority: number;         // 1 (low) to 10 (high)
  conflictAction: ConflictAction;
  // Status
  status: RecordingStatus;
  createdAt: number;
  outputPath?: string;      // set after recording completes
}

export type ConflictResolution =
  | { type: 'scheduled' }
  | { type: 'conflict'; conflicting: ScheduledRecording[] }
  | { type: 'past'; reason: string };

export interface EPGProgramRef {
  channelId: string;
  channelName: string;
  programTitle: string;
  streamUrl: string;
  startTimeMs: number;
  endTimeMs: number;
}

const STORAGE_KEY = 'dylandos:dvr:scheduled';

class DvrSchedulerClass {
  private _schedules: ScheduledRecording[] = [];
  private timers: Map<string, ReturnType<typeof setTimeout>> = new Map();
  private loaded = false;

  // ── Persistence ────────────────────────────────────────────────────────────

  load(): void {
    if (this.loaded) return;
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      this._schedules = raw ? JSON.parse(raw) : [];
    } catch {
      this._schedules = [];
    }
    this.loaded = true;
    // Re-arm timers for pending recordings
    this._schedules
      .filter(s => s.status === 'pending' && s.startTimeMs > Date.now())
      .forEach(s => this.armTimer(s));
  }

  save(): void {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(this._schedules));
    } catch (err) {
      console.warn('[dvrScheduler] Failed to save:', err);
    }
  }

  get schedules(): ScheduledRecording[] {
    this.load();
    return [...this._schedules];
  }

  // ── Schedule a recording ─────────────────────────────────────────────────

  schedule(recording: ScheduledRecording): ConflictResolution {
    this.load();

    // Reject if in the past
    if (recording.endTimeMs < Date.now()) {
      return { type: 'past', reason: 'Program has already ended' };
    }

    // Detect conflicts with other pending recordings
    const conflicts = this.detectConflicts(recording);
    if (conflicts.length > 0) {
      if (recording.conflictAction === 'skip') {
        return { type: 'conflict', conflicting: conflicts };
      }
      // Stop lower-priority conflicting recordings
      conflicts
        .filter(c => c.priority < recording.priority)
        .forEach(c => this.cancel(c.id));
    }

    this._schedules.push(recording);
    this.save();
    this.armTimer(recording);
    return { type: 'scheduled' };
  }

  // ── Cancel a recording ────────────────────────────────────────────────────

  cancel(id: string): void {
    this.load();
    const recording = this._schedules.find(s => s.id === id);
    if (!recording) return;

    // Clear timer if pending
    const timer = this.timers.get(id);
    if (timer) {
      clearTimeout(timer);
      this.timers.delete(id);
    }

    // Stop active recording via IPC
    if (recording.status === 'recording') {
      window.electronAPI?.dvr?.stopRecording?.(id).catch(() => {});
    }

    recording.status = 'cancelled';
    this.save();
  }

  // ── Delete a recording ────────────────────────────────────────────────────

  remove(id: string): void {
    this.load();
    this.cancel(id);
    this._schedules = this._schedules.filter(s => s.id !== id);
    this.save();
  }

  // ── Update status (called by IPC events from Electron) ───────────────────

  updateStatus(id: string, status: RecordingStatus, outputPath?: string): void {
    this.load();
    const rec = this._schedules.find(s => s.id === id);
    if (rec) {
      rec.status = status;
      if (outputPath) rec.outputPath = outputPath;
      this.save();
    }
  }

  // ── Conflict detection ────────────────────────────────────────────────────

  private detectConflicts(incoming: ScheduledRecording): ScheduledRecording[] {
    return this._schedules.filter(s =>
      s.status === 'pending' &&
      s.id !== incoming.id &&
      s.startTimeMs < incoming.endTimeMs &&
      incoming.startTimeMs < s.endTimeMs
    );
  }

  // ── Timer management ─────────────────────────────────────────────────────

  private armTimer(recording: ScheduledRecording): void {
    const msUntilStart = recording.startTimeMs - Date.now() - (recording.preBufferSecs * 1000);
    if (msUntilStart <= 0) {
      // Should start immediately (or was due while app was closed)
      this.startRecording(recording);
      return;
    }

    const timer = setTimeout(() => {
      this.startRecording(recording);
    }, msUntilStart);

    this.timers.set(recording.id, timer);
  }

  private async startRecording(recording: ScheduledRecording): Promise<void> {
    if (!window.electronAPI?.dvr?.startRecording) {
      console.warn('[dvrScheduler] Electron DVR IPC not available');
      this.updateStatus(recording.id, 'failed');
      return;
    }

    try {
      const durationSecs =
        (recording.endTimeMs - recording.startTimeMs) / 1000 + recording.postBufferSecs;

      await window.electronAPI.dvr.startRecording({
        streamUrl: recording.streamUrl,
        outputPath: `${recording.channelName}_${recording.id}.ts`,
        channelName: recording.channelName,
      });

      this.updateStatus(recording.id, 'recording');
    } catch (err) {
      console.error('[dvrScheduler] Failed to start recording:', err);
      this.updateStatus(recording.id, 'failed');
    }
  }

  // ── Keyword scan ─────────────────────────────────────────────────────────
  // Call after every EPG refresh to auto-schedule keyword-matched programs.

  scanForKeywords(
    programs: EPGProgramRef[],
    onScheduled?: (recording: ScheduledRecording) => void
  ): number {
    this.load();
    const keywordRules = this._schedules.filter(s => s.recordingType === 'keyword');
    let count = 0;

    for (const rule of keywordRules) {
      const kw = rule.keyword.toLowerCase();
      const matchingPrograms = programs.filter(p => {
        const titleMatch = p.programTitle.toLowerCase().includes(kw);
        const channelMatch =
          rule.keywordChannelIds.length === 0 ||
          rule.keywordChannelIds.includes(p.channelId);
        const isFuture = p.startTimeMs > Date.now();
        return titleMatch && channelMatch && isFuture;
      });

      for (const program of matchingPrograms) {
        if (this.alreadyScheduled(program.programTitle, program.startTimeMs)) continue;

        const newRec: ScheduledRecording = {
          id: crypto.randomUUID(),
          channelId: program.channelId,
          channelName: program.channelName,
          programTitle: program.programTitle,
          streamUrl: program.streamUrl,
          startTimeMs: program.startTimeMs,
          endTimeMs: program.endTimeMs,
          preBufferSecs: 120,
          postBufferSecs: 120,
          recordingType: 'keyword',
          seriesKeyword: '',
          skipDuplicates: true,
          keyword: rule.keyword,
          keywordChannelIds: rule.keywordChannelIds,
          priority: rule.priority,
          conflictAction: rule.conflictAction,
          status: 'pending',
          createdAt: Date.now(),
        };

        const result = this.schedule(newRec);
        if (result.type === 'scheduled') {
          count++;
          onScheduled?.(newRec);
        }
      }
    }

    return count;
  }

  // ── Helpers ──────────────────────────────────────────────────────────────

  private alreadyScheduled(title: string, startTimeMs: number): boolean {
    return this._schedules.some(
      s => s.programTitle === title && Math.abs(s.startTimeMs - startTimeMs) < 60_000
    );
  }

  getPending(): ScheduledRecording[] {
    this.load();
    return this._schedules.filter(s => s.status === 'pending');
  }

  getCompleted(): ScheduledRecording[] {
    this.load();
    return this._schedules.filter(s => s.status === 'completed');
  }

  dispose(): void {
    this.timers.forEach(t => clearTimeout(t));
    this.timers.clear();
  }
}

export const dvrScheduler = new DvrSchedulerClass();
export { DvrSchedulerClass };
