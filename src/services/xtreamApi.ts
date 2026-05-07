// ─── Xtream Codes API Service ────────────────────────────────────────────────

import {
  XtreamProfile,
  XtreamAuth,
  XtreamCategory,
  XtreamChannel,
  XtreamMovie,
  XtreamSeries,
  XtreamSeriesInfo,
} from '../types/xtream';

export class XtreamApi {
  private serverUrl = '';
  private username = '';
  private password = '';
  private connected = false;

  get isConnected(): boolean {
    return this.connected;
  }

  connect(profile: XtreamProfile): void {
    this.serverUrl = profile.serverUrl.replace(/\/+$/, '');
    this.username = profile.username;
    this.password = profile.password;
    this.connected = true;
  }

  disconnect(): void {
    this.serverUrl = '';
    this.username = '';
    this.password = '';
    this.connected = false;
  }

  private buildUrl(action: string, params: Record<string, string> = {}): string {
    const url = new URL(`${this.serverUrl}/player_api.php`);
    url.searchParams.set('username', this.username);
    url.searchParams.set('password', this.password);
    url.searchParams.set('action', action);
    Object.entries(params).forEach(([k, v]) => url.searchParams.set(k, v));
    return url.toString();
  }

  private async fetchJson<T>(url: string, signal?: AbortSignal): Promise<T> {
    if (signal?.aborted) {
      throw new DOMException('The operation was aborted.', 'AbortError');
    }

    if (window.electronAPI?.net) {
      return window.electronAPI.net.fetchJson<T>(url, {
        'Accept': 'application/json',
      });
    }

    const response = await fetch(url, {
      signal,
      headers: { 'Accept': 'application/json' },
      cache: 'no-store',
    });
    if (!response.ok) {
      throw new Error(`Xtream API error: ${response.status} ${response.statusText}`);
    }
    return response.json() as Promise<T>;
  }

  // ── Authentication ──────────────────────────────────────────────────────

  async authenticate(signal?: AbortSignal): Promise<XtreamAuth> {
    const url = this.buildUrl('get_live_categories'); // any action triggers auth
    const authUrl = `${this.serverUrl}/player_api.php?username=${encodeURIComponent(this.username)}&password=${encodeURIComponent(this.password)}`;
    return this.fetchJson<XtreamAuth>(authUrl, signal);
  }

  // ── Live TV ─────────────────────────────────────────────────────────────

  async getLiveCategories(signal?: AbortSignal): Promise<XtreamCategory[]> {
    return this.fetchJson<XtreamCategory[]>(
      this.buildUrl('get_live_categories'),
      signal
    );
  }

  async getLiveStreams(categoryId?: string, signal?: AbortSignal): Promise<XtreamChannel[]> {
    const params: Record<string, string> = {};
    if (categoryId) params.category_id = categoryId;
    return this.fetchJson<XtreamChannel[]>(
      this.buildUrl('get_live_streams', params),
      signal
    );
  }

  getLiveStreamUrl(streamId: number, formatOverride?: 'ts' | 'm3u8'): string {
    const format = formatOverride ?? 'ts';
    if (format === 'm3u8') {
      return `${this.serverUrl}/live/${this.username}/${this.password}/${streamId}.m3u8`;
    }
    return `${this.serverUrl}/live/${this.username}/${this.password}/${streamId}.ts`;
  }

  // ── VOD / Movies ───────────────────────────────────────────────────────

  async getVodCategories(signal?: AbortSignal): Promise<XtreamCategory[]> {
    return this.fetchJson<XtreamCategory[]>(
      this.buildUrl('get_vod_categories'),
      signal
    );
  }

  async getVodStreams(categoryId?: string, signal?: AbortSignal): Promise<XtreamMovie[]> {
    const params: Record<string, string> = {};
    if (categoryId) params.category_id = categoryId;
    return this.fetchJson<XtreamMovie[]>(
      this.buildUrl('get_vod_streams', params),
      signal
    );
  }

  getVodStreamUrl(streamId: number, extension: string): string {
    return `${this.serverUrl}/movie/${this.username}/${this.password}/${streamId}.${extension}`;
  }

  // ── Series ──────────────────────────────────────────────────────────────

  async getSeriesCategories(signal?: AbortSignal): Promise<XtreamCategory[]> {
    return this.fetchJson<XtreamCategory[]>(
      this.buildUrl('get_series_categories'),
      signal
    );
  }

  async getSeries(categoryId?: string, signal?: AbortSignal): Promise<XtreamSeries[]> {
    const params: Record<string, string> = {};
    if (categoryId) params.category_id = categoryId;
    return this.fetchJson<XtreamSeries[]>(
      this.buildUrl('get_series', params),
      signal
    );
  }

  async getSeriesInfo(seriesId: number, signal?: AbortSignal): Promise<XtreamSeriesInfo> {
    return this.fetchJson<XtreamSeriesInfo>(
      this.buildUrl('get_series_info', { series_id: String(seriesId) }),
      signal
    );
  }

  getSeriesStreamUrl(streamId: string, extension: string): string {
    return `${this.serverUrl}/series/${this.username}/${this.password}/${streamId}.${extension}`;
  }

  // ── EPG ─────────────────────────────────────────────────────────────────

  async getShortEpg(streamId: number, limit = 4, signal?: AbortSignal): Promise<any> {
    return this.fetchJson(
      this.buildUrl('get_short_epg', {
        stream_id: String(streamId),
        limit: String(limit),
      }),
      signal
    );
  }

  getXmltvUrl(): string {
    return `${this.serverUrl}/xmltv.php?username=${encodeURIComponent(this.username)}&password=${encodeURIComponent(this.password)}`;
  }

  // ── DVR / Catchup / Timeshift ─────────────────────────────────────────

  /**
   * Build a timeshift (catchup/DVR) stream URL for a past program.
   * Xtream Codes timeshift format:
   *   {serverUrl}/timeshift/{username}/{password}/{duration}/{start}/{stream_id}.ts
   *
   * @param streamId - The live stream ID of the channel
   * @param startTime - The start time of the program (Date or ISO string)
   * @param durationMinutes - Duration in minutes
   */
  getCatchupStreamUrl(streamId: number, startTime: Date | string, durationMinutes: number): string {
    const start = startTime instanceof Date ? startTime : new Date(startTime);
    // Format: YYYY-MM-DD:HH-MM
    const pad = (n: number) => n.toString().padStart(2, '0');
    const startStr = `${start.getFullYear()}-${pad(start.getMonth() + 1)}-${pad(start.getDate())}:${pad(start.getHours())}-${pad(start.getMinutes())}`;
    return `${this.serverUrl}/timeshift/${this.username}/${this.password}/${durationMinutes}/${startStr}/${streamId}.ts`;
  }

  /**
   * Alternative catchup format used by some Xtream providers.
   * Streaming URL with start/end parameters.
   */
  getCatchupStreamUrlAlt(streamId: number, startTimestamp: number, endTimestamp: number): string {
    return `${this.serverUrl}/streaming/timeshift.php?username=${encodeURIComponent(this.username)}&password=${encodeURIComponent(this.password)}&stream=${streamId}&start=${startTimestamp}&end=${endTimestamp}`;
  }
}

// Singleton
export const xtreamApi = new XtreamApi();
