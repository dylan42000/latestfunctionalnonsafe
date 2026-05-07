import React, { useState, useEffect, useCallback, useRef, useMemo } from 'react';
import { TitleBar } from './components/TitleBar';
import { Sidebar } from './components/Sidebar';
import { ProfileSelectionDialog } from './components/ProfileSelectionDialog';
import { VideoPlayerEngine } from './components/VideoPlayerEngine';
import { UpdateBanner } from './components/UpdateBanner';
import { useToast } from './components/ToastProvider';

import { HomePage } from './pages/HomePage';
import { LiveTVPage } from './pages/LiveTVPage';
import { GuidePage } from './pages/GuidePage';
import { MoviesPage } from './pages/MoviesPage';
import { SeriesPage } from './pages/SeriesPage';
import { SearchPage } from './pages/SearchPage';
import { FavoritesPage } from './pages/FavoritesPage';
import { SettingsPage } from './pages/SettingsPage';
import { DVRPage } from './pages/DVRPage';
import { DownloadsPage } from './pages/DownloadsPage';

import { useSettings } from './hooks/useSettings';
import { useKeyboardShortcuts } from './hooks/useKeyboardShortcuts';
import { useChannelNumberJump } from './hooks/useChannelNumberJump';
import { useAutoRefresh } from './hooks/useAutoRefresh';

import {
  loadProfiles,
  saveProfiles,
  loadActiveProfileId,
  saveActiveProfileId,
  loadFavorites,
  saveFavorites,
  loadRecentlyWatched,
} from './services/storage';
import { xtreamApi as xtream } from './services/xtreamApi';
import { loadEpgFromAllSources } from './services/xmltvEpg';

import type { AppPage } from './types/settings';
import type {
  XtreamProfile,
  XtreamChannel,
  XtreamMovie,
  XtreamSeries,
  XtreamSeriesInfo,
  XtreamCategory,
  XtreamEpisode,
  WatchProgress,
} from './types/xtream';
import type { EPGData, EPGProgram, XMLTVSource } from './types/epg';

export const App: React.FC = () => {
  const { success, error: toastError, info } = useToast();

  // ── Settings ─────────────────────────────────────────────────────────
  const { settings, updateSettings } = useSettings();
  const hasAppliedMpvPrimary = useRef(false);

  // ── Profile state ────────────────────────────────────────────────────
  const [profiles, setProfiles] = useState<XtreamProfile[]>([]);
  const [activeProfileId, setActiveProfileId] = useState<string | null>(null);
  const [showProfileDialog, setShowProfileDialog] = useState(false);
  const [isConnected, setIsConnected] = useState(false);

  // ── Navigation ───────────────────────────────────────────────────────
  const [currentPage, setCurrentPage] = useState<AppPage>('home');
  const [sidebarCollapsed, setSidebarCollapsed] = useState(false);

  // ── Content data ─────────────────────────────────────────────────────
  const [liveCategories, setLiveCategories] = useState<XtreamCategory[]>([]);
  const [channels, setChannels] = useState<XtreamChannel[]>([]);
  const [vodCategories, setVodCategories] = useState<XtreamCategory[]>([]);
  const [movies, setMovies] = useState<XtreamMovie[]>([]);
  const [seriesCategories, setSeriesCategories] = useState<XtreamCategory[]>([]);
  const [series, setSeries] = useState<XtreamSeries[]>([]);
  const [epgData, setEpgData] = useState<EPGData | null>(null);
  const [isLoading, setIsLoading] = useState(false);
  const [isLiveLoading, setIsLiveLoading] = useState(false);
  const [isVodLoading, setIsVodLoading] = useState(false);
  const [isSeriesLoading, setIsSeriesLoading] = useState(false);
  const [isEpgLoading, setIsEpgLoading] = useState(false);
  const [hasLoadedLive, setHasLoadedLive] = useState(false);
  const [hasLoadedVod, setHasLoadedVod] = useState(false);
  const [hasLoadedSeries, setHasLoadedSeries] = useState(false);

  // ── Player state ─────────────────────────────────────────────────────
  const [streamUrl, setStreamUrl] = useState<string | null>(null);
  const [streamTitle, setStreamTitle] = useState('');
  const [streamType, setStreamType] = useState<'live' | 'vod'>('live');
  const [activeChannel, setActiveChannel] = useState<XtreamChannel | null>(null);
  // Cached allowed output formats from profile auth (used for `liveFormat: 'auto'`)
  const [activeAuthAllowedFormats, setActiveAuthAllowedFormats] = useState<string[] | null>(null);

  // ── Favorites & watch progress ───────────────────────────────────────
  const [favorites, setFavorites] = useState<string[]>([]);
  const [watchProgressList, setWatchProgressList] = useState<WatchProgress[]>([]);

  // ── Refs ──────────────────────────────────────────────────────────────
  const videoRef = useRef<HTMLVideoElement>(null);

  // ── Init: Load profiles ──────────────────────────────────────────────
  useEffect(() => {
    const saved = loadProfiles();
    setProfiles(saved);
    const favs = loadFavorites();
    setFavorites(favs);
    const progress = loadRecentlyWatched();
    setWatchProgressList(progress);

    const savedActiveId = loadActiveProfileId();
    if (saved.length === 0) {
      setShowProfileDialog(true);
    } else if (savedActiveId) {
      const active = saved.find(p => p.id === savedActiveId);
      if (active) {
        setActiveProfileId(savedActiveId);
        connectToProfile(active);
      } else {
        setShowProfileDialog(true);
      }
    } else {
      setShowProfileDialog(true);
    }
  }, []); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    if (hasAppliedMpvPrimary.current) {
      return;
    }

    hasAppliedMpvPrimary.current = true;

    if (settings.preferredEngine !== 'mpv') {
      void updateSettings({ preferredEngine: 'mpv' });
    }
  }, [settings.preferredEngine, updateSettings]);

  // ── Reset loaded content state (profile switch) ───────────────────────
  const resetLoadedContent = useCallback(() => {
    setLiveCategories([]);
    setChannels([]);
    setVodCategories([]);
    setMovies([]);
    setSeriesCategories([]);
    setSeries([]);
    setEpgData(null);
    setHasLoadedLive(false);
    setHasLoadedVod(false);
    setHasLoadedSeries(false);
    setIsLiveLoading(false);
    setIsVodLoading(false);
    setIsSeriesLoading(false);
    setIsEpgLoading(false);
  }, []);

  // ── Lazy loaders: keep navigation responsive ──────────────────────────
  const loadLiveContent = useCallback(async () => {
    if (isLiveLoading || hasLoadedLive) return;
    try {
      setIsLiveLoading(true);
      const [liveCats, liveStreams] = await Promise.all([
        xtream.getLiveCategories(),
        xtream.getLiveStreams(),
      ]);
      setLiveCategories(liveCats);
      setChannels(liveStreams);
      setHasLoadedLive(true);
    } catch (err: any) {
      toastError(`Live TV load failed: ${err.message || 'Unknown error'}`);
    } finally {
      setIsLiveLoading(false);
    }
  }, [isLiveLoading, hasLoadedLive, toastError]);

  const loadVodContent = useCallback(async () => {
    if (isVodLoading || hasLoadedVod) return;
    try {
      setIsVodLoading(true);
      const [vodCats, vodStreams] = await Promise.all([
        xtream.getVodCategories(),
        xtream.getVodStreams(),
      ]);
      setVodCategories(vodCats);
      setMovies(vodStreams);
      setHasLoadedVod(true);
    } catch (err: any) {
      toastError(`Movies load failed: ${err.message || 'Unknown error'}`);
    } finally {
      setIsVodLoading(false);
    }
  }, [isVodLoading, hasLoadedVod, toastError]);

  const loadSeriesContent = useCallback(async () => {
    if (isSeriesLoading || hasLoadedSeries) return;
    try {
      setIsSeriesLoading(true);
      const [serCats, serList] = await Promise.all([
        xtream.getSeriesCategories(),
        xtream.getSeries(),
      ]);
      setSeriesCategories(serCats);
      setSeries(serList);
      setHasLoadedSeries(true);
    } catch (err: any) {
      toastError(`Series load failed: ${err.message || 'Unknown error'}`);
    } finally {
      setIsSeriesLoading(false);
    }
  }, [isSeriesLoading, hasLoadedSeries, toastError]);

  // ── Connect to profile ───────────────────────────────────────────────
  const connectToProfile = useCallback(async (profile: XtreamProfile) => {
    try {
      setIsLoading(true);
      setIsConnected(false);
      resetLoadedContent();
      xtream.connect(profile);
      const auth = await xtream.authenticate();
      if (auth?.user_info?.auth === 1) {
        setIsConnected(true);
        setIsLoading(false);
        // Cache allowed output formats (used when settings.liveFormat === 'auto')
        try {
          setActiveAuthAllowedFormats(auth.user_info?.allowed_output_formats ?? null);
        } catch {
          setActiveAuthAllowedFormats(null);
        }
        success(`Connected to ${profile.name || profile.serverUrl}`);

        // Make app responsive immediately, then load content in phases.
        void loadLiveContent();

        // Warm heavy datasets in background.
        window.setTimeout(() => {
          void loadVodContent();
          void loadSeriesContent();
        }, 600);

        // EPG can be expensive; delay to avoid blocking first paint.
        if (settings.epgEnabled) {
          window.setTimeout(() => {
            void loadEpg();
          }, 1200);
        }
      } else {
        throw new Error('Authentication failed');
      }
    } catch (err: any) {
      setIsLoading(false);
      setIsConnected(false);
      toastError(`Connection failed: ${err.message || 'Unknown error'}`);
    }
  }, [
    settings.epgEnabled,
    success,
    toastError,
    resetLoadedContent,
    loadLiveContent,
    loadVodContent,
    loadSeriesContent,
  ]);

  // ── EPG loading ──────────────────────────────────────────────────────
  const loadEpg = useCallback(async () => {
    if (isEpgLoading) return;
    try {
      setIsEpgLoading(true);
      const sources: XMLTVSource[] = [];
      const xtreamUrl = xtream.getXmltvUrl();

      console.log('[EPG] Starting EPG load...');
      console.log('[EPG] Xtream XMLTV URL:', xtreamUrl);

      if (xtreamUrl) {
        sources.push({ url: xtreamUrl, name: 'Xtream EPG', enabled: true });
      }

      const extraSources = (settings.epgSources ?? [])
        .map(url => url.trim())
        .filter(Boolean)
        .filter(url => url !== xtreamUrl)
        .map((url, index) => ({
          url,
          name: `EPG Source ${index + 1}`,
          enabled: true,
        }));

      sources.push(...extraSources);
      console.log('[EPG] Total sources:', sources.length, sources);

      if (sources.length === 0) {
        console.warn('[EPG] No EPG sources configured!');
        setIsEpgLoading(false);
        return;
      }

      const data = await loadEpgFromAllSources(sources, settings.epgRefreshHours);
      const channelCount = Object.keys(data.channels).length;
      const programCount = Object.values(data.programs).reduce((sum, progs) => sum + progs.length, 0);

      console.log('[EPG] Loaded data:', {
        channels: channelCount,
        programs: programCount,
        channelIds: Object.keys(data.channels).slice(0, 10),
      });

      // Always set epgData so the "loading" banner clears regardless of result
      setEpgData(data);
      if (channelCount > 0 || programCount > 0) {
        info(`EPG guide loaded: ${channelCount} channels, ${programCount} programs from ${sources.length} source${sources.length === 1 ? '' : 's'}`);
      } else {
        console.warn('[EPG] EPG loaded but returned 0 channels/programs — check server or EPG URL');
      }
    } catch (err) {
      console.error('[EPG] Failed to load:', err);
    } finally {
      setIsEpgLoading(false);
    }
  }, [settings.epgRefreshHours, settings.epgSources, info, isEpgLoading]);

  // ── Auto-refresh EPG + playlists ─────────────────────────────────────
  useAutoRefresh({
    epgRefreshHours: settings.epgRefreshHours,
    playlistRefreshHours: settings.playlistRefreshHours ?? 24,
    onRefreshEpg: useCallback(() => { void loadEpg(); }, [loadEpg]),
    onRefreshPlaylists: useCallback(async () => {
      const { playlistManager } = await import('./services/playlistManager');
      await playlistManager.refreshAll();
    }, []),
  });

  // ── Demand-load data when user navigates ─────────────────────────────
  useEffect(() => {
    if (!isConnected) return;

    if ((currentPage === 'home' || currentPage === 'live' || currentPage === 'guide' || currentPage === 'dvr') && !hasLoadedLive && !isLiveLoading) {
      void loadLiveContent();
    }

    if (currentPage === 'movies' && !hasLoadedVod && !isVodLoading) {
      void loadVodContent();
    }

    if (currentPage === 'series' && !hasLoadedSeries && !isSeriesLoading) {
      void loadSeriesContent();
    }

    if (currentPage === 'guide' && settings.epgEnabled && !epgData && !isEpgLoading) {
      void loadEpg();
    }
  }, [
    isConnected,
    currentPage,
    hasLoadedLive,
    hasLoadedVod,
    hasLoadedSeries,
    isLiveLoading,
    isVodLoading,
    isSeriesLoading,
    settings.epgEnabled,
    epgData,
    isEpgLoading,
    loadLiveContent,
    loadVodContent,
    loadSeriesContent,
    loadEpg,
  ]);

  // ── Profile management ───────────────────────────────────────────────
  const handleSelectProfile = useCallback((profile: XtreamProfile) => {
    setActiveProfileId(profile.id);
    saveActiveProfileId(profile.id);
    connectToProfile(profile);
    setShowProfileDialog(false);
  }, [connectToProfile]);

  const handleAddProfile = useCallback(async (profileData: Omit<XtreamProfile, 'id'>) => {
    const newProfile: XtreamProfile = {
      ...profileData,
      id: `profile_${Date.now()}_${Math.random().toString(36).slice(2)}`,
    };
    const updated = [...profiles, newProfile];
    setProfiles(updated);
    saveProfiles(updated);
    return newProfile;
  }, [profiles]);

  const handleDeleteProfile = useCallback((id: string) => {
    const updated = profiles.filter(p => p.id !== id);
    setProfiles(updated);
    saveProfiles(updated);
    if (activeProfileId === id) {
      setActiveProfileId(null);
      saveActiveProfileId(null);
      setIsConnected(false);
      resetLoadedContent();
    }
  }, [profiles, activeProfileId, resetLoadedContent]);

  const handleUpdateProfile = useCallback((id: string, partial: Partial<typeof profiles[number]>) => {
    const updated = profiles.map(p => p.id === id ? { ...p, ...partial } : p);
    setProfiles(updated);
    saveProfiles(updated);
  }, [profiles]);

  // ── Channel play ─────────────────────────────────────────────────────
  const handlePlayChannel = useCallback((channel: XtreamChannel) => {
    // Determine final live format. When settings.liveFormat === 'auto' prefer
    // m3u8 only if server advertised support; otherwise fall back to ts.
    let format: 'ts' | 'm3u8' = 'ts';
    if (settings.liveFormat === 'ts' || settings.liveFormat === 'm3u8') {
      format = settings.liveFormat;
    } else {
      const allowed = (activeAuthAllowedFormats || []).map(f => String(f).toLowerCase());
      if (allowed.some(f => f.includes('m3u8') || f.includes('hls'))) format = 'm3u8';
      else format = 'ts';
    }

    const url = channel.direct_source?.trim() ? channel.direct_source : xtream.getLiveStreamUrl(channel.stream_id, format);
    setStreamUrl(url);
    setStreamTitle(channel.name);
    setStreamType('live');
    setActiveChannel(channel);
    setCurrentPage('live');
    // Prevent system sleep during playback
    window.electronAPI?.invoke?.('power:prevent-sleep');
  }, [settings, activeAuthAllowedFormats]);

  // ── Movie play ───────────────────────────────────────────────────────
  const handlePlayMovie = useCallback((movie: XtreamMovie) => {
    const url = movie.direct_source?.trim()
      ? movie.direct_source
      : xtream.getVodStreamUrl(movie.stream_id, movie.container_extension || 'mp4');
    setStreamUrl(url);
    setStreamTitle(movie.name);
    setStreamType('vod');
    setActiveChannel(null);
    setCurrentPage('movies');
    window.electronAPI?.invoke?.('power:prevent-sleep');
  }, []);

  // ── Series episode play ──────────────────────────────────────────────
  const handlePlayEpisode = useCallback((episode: XtreamEpisode, seriesInfo: XtreamSeriesInfo) => {
    const ext = episode.container_extension || 'mp4';
    const url = episode.direct_source?.trim()
      ? episode.direct_source
      : xtream.getSeriesStreamUrl(episode.id, ext);
    setStreamUrl(url);
    setStreamTitle(episode.title || `Episode ${episode.episode_num}`);
    setStreamType('vod');
    setActiveChannel(null);
    setCurrentPage('series');
    window.electronAPI?.invoke?.('power:prevent-sleep');
  }, []);

  const handlePlayRecording = useCallback((recordingPath: string) => {
    const normalized = recordingPath.replace(/\\/g, '/');
    const fileUrl = /^[a-zA-Z]:\//.test(normalized)
      ? `file:///${normalized}`
      : normalized.startsWith('file://')
        ? normalized
        : `file://${normalized}`;
    const title = recordingPath.split(/[\\/]/).pop() || 'DVR Recording';

    setStreamUrl(fileUrl);
    setStreamTitle(title);
    setStreamType('vod');
    setActiveChannel(null);
    setCurrentPage('dvr');
    window.electronAPI?.invoke?.('power:prevent-sleep');
  }, []);

  // ── DVR / Catchup play ───────────────────────────────────────────────
  const handlePlayCatchup = useCallback((channel: XtreamChannel, program: EPGProgram) => {
    if (channel.tv_archive !== 1) return;
    const start = new Date(program.startTime);
    const end = new Date(program.stopTime);
    const durationMin = Math.round((end.getTime() - start.getTime()) / 60000);
    const url = xtream.getCatchupStreamUrl(channel.stream_id, start, durationMin);
    setStreamUrl(url);
    setStreamTitle(`[DVR] ${program.title} — ${channel.name}`);
    setStreamType('vod');
    setActiveChannel(null);
    info(`Playing catchup: ${program.title}`);
  }, [info]);

  // ── Load series info ─────────────────────────────────────────────────
  const handleLoadSeriesInfo = useCallback(async (seriesId: number) => {
    return xtream.getSeriesInfo(seriesId);
  }, []);

  // ── Favorites ────────────────────────────────────────────────────────
  const handleToggleFavorite = useCallback((id: string) => {
    setFavorites(prev => {
      const updated = prev.includes(id)
        ? prev.filter(f => f !== id)
        : [...prev, id];
      saveFavorites(updated);
      if (updated.includes(id)) {
        success('Added to favorites');
      } else {
        info('Removed from favorites');
      }
      return updated;
    });
  }, [success, info]);

  // ── Watch progress ───────────────────────────────────────────────────
  const handlePositionUpdate = useCallback((position: number, duration: number) => {
    if (duration <= 0) return;
    // Update taskbar progress
    window.electronAPI?.invoke?.('taskbar:set-progress', Math.round((position / duration) * 100));
  }, []);

  const handleStreamEnded = useCallback(() => {
    window.electronAPI?.invoke?.('taskbar:set-progress', -1);
    window.electronAPI?.invoke?.('power:allow-sleep');
  }, []);

  const handleClosePlayer = useCallback(() => {
    window.electronAPI?.invoke?.('mpv:stop').catch(() => {});
    window.electronAPI?.invoke?.('taskbar:set-progress', -1);
    window.electronAPI?.invoke?.('power:allow-sleep');
    setStreamUrl(null);
    setStreamTitle('');
    setActiveChannel(null);
  }, []);

  // ── Channel navigation ──────────────────────────────────────────────
  const navigateChannel = useCallback((direction: number) => {
    if (!activeChannel || channels.length === 0) return;
    const currentIdx = channels.findIndex(c => c.stream_id === activeChannel.stream_id);
    if (currentIdx < 0) return;
    const nextIdx = (currentIdx + direction + channels.length) % channels.length;
    handlePlayChannel(channels[nextIdx]);
  }, [activeChannel, channels, handlePlayChannel]);

  // ── Channel number jump ──────────────────────────────────────────────
  const channelJump = useChannelNumberJump(channels, handlePlayChannel);

  // ── Keyboard shortcuts ───────────────────────────────────────────────
  const shortcuts = useKeyboardShortcuts(
    {
      playPause: () => {
        // Route through MPV IPC when no <video> element (MPV engine active)
        const video = document.querySelector('video');
        if (video && video.src) {
          if (video.paused) video.play().catch(() => {});
          else video.pause();
        } else {
          window.electronAPI?.invoke?.('mpv:toggle-pause').catch(() => {});
        }
      },
      stop: () => {
        handleClosePlayer();
      },
      seekBack10: () => seekVideo(-10),
      seekForward10: () => seekVideo(10),
      seekBack30: () => seekVideo(-30),
      seekForward30: () => seekVideo(30),
      seekBack60: () => seekVideo(-60),
      seekForward60: () => seekVideo(60),
      volumeUp: () => updateSettings({ volume: Math.min(1, (settings.volume ?? 1) + 0.05) }),
      volumeDown: () => updateSettings({ volume: Math.max(0, (settings.volume ?? 1) - 0.05) }),
      mute: () => updateSettings({ muted: !settings.muted }),
      volumeMax: () => updateSettings({ volume: 1, muted: false }),
      nextChannel: () => navigateChannel(1),
      prevChannel: () => navigateChannel(-1),
      onDigit: (d: string) => channelJump.handleDigit(d.slice(-1)),
      fullscreen: () => {
        if (document.fullscreenElement) document.exitFullscreen();
        else document.documentElement.requestFullscreen();
      },
      pip: () => {
        const video = document.querySelector('video');
        if (video) {
          if (document.pictureInPictureElement) document.exitPictureInPicture();
          else video.requestPictureInPicture().catch(() => {});
        }
      },
      toggleEpg: () => {
        if (currentPage === 'live') {
          // Toggle is handled inside LiveTVPage
        }
      },
      toggleSidebar: () => setSidebarCollapsed(v => !v),
      openSearch: () => setCurrentPage('search'),
      goHome: () => setCurrentPage('home'),
      goLiveTV: () => setCurrentPage('live'),
      goMovies: () => setCurrentPage('movies'),
      escape: () => {
        if (document.fullscreenElement) {
          document.exitFullscreen();
        } else if (streamUrl) {
          handleClosePlayer();
        } else if (showProfileDialog) {
          // Don't close profile dialog if no profiles
          if (profiles.length > 0) setShowProfileDialog(false);
        }
      },
    },
    isConnected
  );

  // ── Deep link handler ────────────────────────────────────────────────
  useEffect(() => {
    const handleDeepLink = (_event: unknown, page: string) => {
      const validPages: AppPage[] = ['home', 'live', 'guide', 'movies', 'series', 'search', 'favorites', 'dvr'];
      if (validPages.includes(page as AppPage)) {
        setCurrentPage(page as AppPage);
      }
    };
    window.electronAPI?.on?.('app:deep-link', handleDeepLink);
    return () => window.electronAPI?.off?.('app:deep-link', handleDeepLink);
  }, []);

  // ── OS media key events (from globalShortcut in main process) ───────
  useEffect(() => {
    const onPlayPause = () => {
      // Route through MPV IPC first; fall back to <video> element for HLS engine
      const video = document.querySelector('video');
      if (video && video.src) {
        video.paused ? video.play().catch(() => {}) : video.pause();
      } else {
        window.electronAPI?.invoke?.('mpv:toggle-pause').catch(() => {});
      }
    };
    const onStop = () => {
      const video = document.querySelector('video');
      if (video && video.src) { video.pause(); video.currentTime = 0; }
      else { window.electronAPI?.invoke?.('mpv:stop').catch(() => {}); }
    };
    const onNext = () => navigateChannel(1);
    const onPrev = () => navigateChannel(-1);

    window.electronAPI?.on?.('media-key:play-pause', onPlayPause);
    window.electronAPI?.on?.('media-key:stop', onStop);
    window.electronAPI?.on?.('media-key:next-channel', onNext);
    window.electronAPI?.on?.('media-key:prev-channel', onPrev);
    return () => {
      window.electronAPI?.off?.('media-key:play-pause', onPlayPause);
      window.electronAPI?.off?.('media-key:stop', onStop);
      window.electronAPI?.off?.('media-key:next-channel', onNext);
      window.electronAPI?.off?.('media-key:prev-channel', onPrev);
    };
  }, []);

  // ── Helper: seek video ───────────────────────────────────────────────
  const seekVideo = (delta: number) => {
    const video = document.querySelector('video');
    if (video && isFinite(video.duration)) {
      video.currentTime = Math.max(0, Math.min(video.duration, video.currentTime + delta));
    }
  };

  // ── Get active profile ───────────────────────────────────────────────
  const activeProfile = useMemo(
    () => profiles.find(p => p.id === activeProfileId) ?? null,
    [profiles, activeProfileId]
  );

  const renderPageLoader = (title: string, subtitle: string) => (
    <div className="flex-1 flex items-center justify-center">
      <div className="text-center">
        <div className="w-8 h-8 mx-auto mb-3 border-2 border-white/10 rounded-full animate-spin"
          style={{ borderTopColor: 'var(--accent)' }} />
        <p className="text-white/80 text-sm font-medium">{title}</p>
        <p className="text-white/30 text-xs mt-1">{subtitle}</p>
      </div>
    </div>
  );

  // ── Render page content ──────────────────────────────────────────────
  const renderPage = () => {
    if (currentPage === 'settings') {
      return (
        <SettingsPage
          settings={settings}
          onUpdateSettings={updateSettings}
          shortcuts={shortcuts.shortcuts}
        />
      );
    }

    if (!isConnected) {
      return (
        <div className="flex-1 flex items-center justify-center">
          <div className="text-center">
            <div className="w-20 h-20 mx-auto mb-4 rounded-2xl bg-white/5 flex items-center justify-center">
              <span className="text-3xl font-bold" style={{ color: 'var(--accent)' }}>D</span>
            </div>
            <h2 className="text-white text-lg font-semibold mb-2">DYLANDOS IPTV ULTIMATE</h2>
            {isLoading ? (
              <>
                <div className="w-8 h-8 mx-auto mb-3 border-2 border-white/10 rounded-full animate-spin"
                  style={{ borderTopColor: 'var(--accent)' }} />
                <p className="text-white/30 text-sm">Connecting and loading content...</p>
              </>
            ) : (
              <>
                <p className="text-white/30 text-sm mb-4">Connect a profile to get started</p>
                <button
                  onClick={() => setShowProfileDialog(true)}
                  className="neon-btn px-6 py-2.5 text-sm rounded-xl"
                >
                  Add Profile
                </button>
              </>
            )}
          </div>
        </div>
      );
    }

    switch (currentPage) {
      case 'home':
        return (
          <HomePage
            recentlyWatched={watchProgressList}
            channels={channels}
            movies={movies}
            series={series}
            favorites={favorites}
            epgData={epgData}
            onPlayChannel={handlePlayChannel}
            onPlayMovie={handlePlayMovie}
            onNavigate={setCurrentPage}
          />
        );
      case 'live':
        if (isLiveLoading && channels.length === 0) {
          return renderPageLoader('Loading Live TV', 'Fetching channels and categories...');
        }
        return (
          <div className="flex-1 flex flex-col overflow-hidden">
            <LiveTVPage
              channels={channels}
              categories={liveCategories}
              epgData={epgData}
              activeChannel={activeChannel}
              favorites={favorites}
              settings={settings}
              onChannelSelect={handlePlayChannel}
              onToggleFavorite={handleToggleFavorite}
              channelJump={channelJump}
            />
          </div>
        );
      case 'guide':
        if (isLiveLoading && channels.length === 0) {
          return renderPageLoader('Loading Guide', 'Fetching channels before EPG view...');
        }
        return (
          <GuidePage
            channels={channels}
            categories={liveCategories}
            epgData={epgData}
            favorites={favorites}
            settings={settings}
            isEpgLoading={isEpgLoading}
            onChannelSelect={handlePlayChannel}
            onToggleFavorite={handleToggleFavorite}
            onPlayCatchup={handlePlayCatchup}
            onLoadEpg={() => { void loadEpg(); }}
          />
        );
      case 'movies':
        if (isVodLoading && movies.length === 0) {
          return renderPageLoader('Loading Movies', 'Building your VOD library...');
        }
        return (
          <div className="flex-1 flex flex-col overflow-hidden">
            <MoviesPage
              movies={movies}
              categories={vodCategories}
              favorites={favorites}
              settings={settings}
              onPlayMovie={handlePlayMovie}
              onToggleFavorite={handleToggleFavorite}
            />
          </div>
        );
      case 'series':
        if (isSeriesLoading && series.length === 0) {
          return renderPageLoader('Loading Series', 'Building your series library...');
        }
        return (
          <div className="flex-1 flex flex-col overflow-hidden">
            <SeriesPage
              series={series}
              categories={seriesCategories}
              favorites={favorites}
              settings={settings}
              onPlayEpisode={handlePlayEpisode}
              onToggleFavorite={handleToggleFavorite}
              onLoadSeriesInfo={handleLoadSeriesInfo}
            />
          </div>
        );
      case 'search':
        return (
          <SearchPage
            channels={channels}
            movies={movies}
            series={series}
            epgData={epgData}
            onPlayChannel={handlePlayChannel}
            onPlayMovie={handlePlayMovie}
            onSelectSeries={() => setCurrentPage('series')}
          />
        );
      case 'favorites':
        return (
          <FavoritesPage
            favorites={favorites}
            channels={channels}
            movies={movies}
            series={series}
            onPlayChannel={handlePlayChannel}
            onPlayMovie={handlePlayMovie}
            onSelectSeries={() => setCurrentPage('series')}
            onRemoveFavorite={handleToggleFavorite}
          />
        );
      case 'dvr':
        return (
          <div className="flex-1 flex flex-col overflow-hidden">
            <DVRPage
              channels={channels}
              onPlayRecording={handlePlayRecording}
            />
          </div>
        );
      case 'downloads':
        return (
          <div className="flex-1 flex flex-col overflow-hidden">
            <DownloadsPage />
          </div>
        );
      default:
        return null;
    }
  };

  // ── Apply theme to document ───────────────────────────────────────
  useEffect(() => {
    document.documentElement.setAttribute('data-theme', settings.theme);
  }, [settings.theme]);

  // Keep the renderer transparent while playback overlay is active so
  // embedded MPV video (rendered in the backing window) is visible.
  useEffect(() => {
    const enabled = Boolean(streamUrl);
    const html = document.documentElement;
    const body = document.body;
    const root = document.getElementById('root');

    const prevHtmlBg = html.style.backgroundColor;
    const prevBodyBg = body.style.backgroundColor;
    const prevRootBg = root?.style.backgroundColor ?? '';

    let repaintTimer: number | null = null;

    html.classList.toggle('mpv-transparent-backdrop', enabled);
    body.classList.toggle('mpv-transparent-backdrop', enabled);
    root?.classList.toggle('mpv-transparent-backdrop', enabled);

    if (enabled) {
      // Inline fallback in case theme/base CSS is cached with higher priority.
      html.style.backgroundColor = 'transparent';
      body.style.backgroundColor = 'transparent';
      if (root) root.style.backgroundColor = 'transparent';

      // Repaint after class/style toggle so DWM applies the alpha hole.
      repaintTimer = window.setTimeout(() => {
        window.electronAPI?.invoke?.('window:force-repaint')?.catch?.(() => {});
      }, 80);
    }

    return () => {
      if (repaintTimer) {
        clearTimeout(repaintTimer);
      }
      html.classList.remove('mpv-transparent-backdrop');
      body.classList.remove('mpv-transparent-backdrop');
      root?.classList.remove('mpv-transparent-backdrop');

      html.style.backgroundColor = prevHtmlBg;
      body.style.backgroundColor = prevBodyBg;
      if (root) root.style.backgroundColor = prevRootBg;
    };
  }, [streamUrl]);

  return (
    <div className={`h-screen flex flex-col overflow-hidden theme-text${streamUrl ? '' : ' theme-bg-base'}`}>
      {/* Custom title bar */}
      {!streamUrl && <TitleBar />}

      {/* Update banner */}
      {!streamUrl && <UpdateBanner />}

      {/* ── Fullscreen player overlay — covers everything when a stream is active ── */}
      {streamUrl && (
        <div className="fixed inset-0 z-50">
          <VideoPlayerEngine
            streamUrl={streamUrl}
            streamTitle={streamTitle}
            streamType={streamType}
            settings={settings}
            activeChannel={activeChannel}
            currentProgram={null}
            onPositionUpdate={handlePositionUpdate}
            onEnded={handleStreamEnded}
            onBack={handleClosePlayer}
            onChannelUp={streamType === 'live' ? () => navigateChannel(1) : undefined}
            onChannelDown={streamType === 'live' ? () => navigateChannel(-1) : undefined}
          />
        </div>
      )}

      {/* Main layout */}
      {!streamUrl && (
        <>
          <div className="flex-1 flex overflow-hidden">
            {/* Sidebar */}
            <Sidebar
              currentPage={currentPage}
              onNavigate={setCurrentPage}
              isCollapsed={sidebarCollapsed}
              onToggleCollapse={() => setSidebarCollapsed(v => !v)}
              activeProfile={activeProfile}
              onSwitchProfile={() => setShowProfileDialog(true)}
            />

            {/* Page content */}
            {renderPage()}
          </div>

          {/* Profile selection dialog */}
          {showProfileDialog && (
            <ProfileSelectionDialog
              profiles={profiles}
              activeProfileId={activeProfileId}
              onSelectProfile={handleSelectProfile}
              onAddProfile={handleAddProfile}
              onDeleteProfile={handleDeleteProfile}
              onUpdateProfile={handleUpdateProfile}
              isOpen={showProfileDialog}
              onClose={profiles.length > 0 ? () => setShowProfileDialog(false) : () => {}}
            />
          )}
        </>
      )}
    </div>
  );
};
