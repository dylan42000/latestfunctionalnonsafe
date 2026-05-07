// ─── VideoPlayerEngine — Dual-engine smart router ────────────────────────────
// Routes streams to MPV (primary) or hls.js VideoPlayer (fallback).
// MPV is used when available and not explicitly overridden by the user.
// Falls back automatically to hls.js if MPV is unavailable.
// ──────────────────────────────────────────────────────────────────────────────

import React, { useEffect, useMemo, useRef, useState } from 'react';
import { MpvPlayer, EpgProgram } from './MpvPlayer';
import { VideoPlayer } from './VideoPlayer';
import { useSettings } from '../hooks/useSettings';
import { AppSettings } from '../types/settings';
import { XtreamChannel } from '../types/xtream';
import { EPGProgram } from '../types/epg';
import { StreamResilienceEngine } from '../services/streamResilience';

type PlayerEngine = 'mpv' | 'hlsjs';

export interface VideoPlayerEngineProps {
  streamUrl: string | null;
  streamType: 'live' | 'vod';
  streamTitle: string;
  settings?: AppSettings;
  activeChannel?: XtreamChannel | null;
  currentProgram?: EPGProgram | null;
  onBack?: () => void;
  onEnded?: () => void;
  onChannelUp?: () => void;
  onChannelDown?: () => void;
  startPosition?: number;
  epgCurrentProgram?: EpgProgram | null;
  epgNextProgram?: { title: string; startTime: number } | null;
  channelLogo?: string;
  // These come through for the hls.js fallback
  onPositionUpdate?: (position: number, duration: number) => void;
  onError?: (error: string) => void;
}

export const VideoPlayerEngine: React.FC<VideoPlayerEngineProps> = (props) => {
  const { settings: fallbackSettings } = useSettings();
  const settings = props.settings ?? fallbackSettings;
  const [mpvAvailable, setMpvAvailable] = useState(() => Boolean(window.electronAPI));
  const [forceHlsFallback, setForceHlsFallback] = useState(false);
  const [reconnectStatus, setReconnectStatus] = useState<{ attempt: number; max: number } | null>(null);
  const [retryKey, setRetryKey] = useState(0);
  const resilienceRef = useRef<StreamResilienceEngine | null>(null);
  const showEngineBadge = window.location.hostname === 'localhost';

  // ─── Stream Resilience Engine — auto-reconnect with exponential backoff ──
  useEffect(() => {
    if (!props.streamUrl || props.streamType !== 'live') {
      resilienceRef.current?.dispose();
      resilienceRef.current = null;
      return;
    }

    const engine = new StreamResilienceEngine({
      maxRetries: settings.liveReconnectMaxAttempts ?? 5,
      baseDelayMs: settings.liveReconnectBaseDelayMs ?? 2000,
      onReconnecting: (attempt, max) => setReconnectStatus({ attempt, max }),
      onReconnected: () => { setReconnectStatus(null); setRetryKey(k => k + 1); },
      onGaveUp: () => {
        setReconnectStatus(null);
        setForceHlsFallback(true);
      },
      onRestart: async () => {
        // Trigger MPV to reload the stream by bouncing retryKey
        setRetryKey(k => k + 1);
      },
    });

    resilienceRef.current?.dispose();
    resilienceRef.current = engine;

    return () => { engine.dispose(); resilienceRef.current = null; };
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [props.streamUrl, props.streamType]);

  // ─── Listen for MPV availability events ───────────────────────────────────
  useEffect(() => {
    const electronAPI = window.electronAPI;
    if (!electronAPI) {
      setMpvAvailable(false);
      return;
    }

    const handleUnavailable = () => {
      setMpvAvailable(false);
      setForceHlsFallback(true);
    };
    const handleReady = () => {
      setMpvAvailable(true);
    };

    electronAPI.on('mpv:unavailable', handleUnavailable);
    electronAPI.on('mpv:ready', handleReady);

    return () => {
      electronAPI.off('mpv:unavailable', handleUnavailable);
      electronAPI.off('mpv:ready', handleReady);
    };
  }, []);

  // ─── If MPV fails during playback, fail over to HLS engine ───────────────
  useEffect(() => {
    const electronAPI = window.electronAPI;
    if (!electronAPI) return;

    const consecutiveErrors = { count: 0 };

    const handleMpvError = ({ fatal }: { fatal?: boolean }) => {
      consecutiveErrors.count++;
      if (fatal || consecutiveErrors.count >= 3) {
        // Try resilience engine first before falling back to HLS
        if (resilienceRef.current && !forceHlsFallback) {
          resilienceRef.current.handleError();
        } else {
          setForceHlsFallback(true);
        }
        consecutiveErrors.count = 0;
      }
    };

    const handlePlaybackStarted = () => {
      consecutiveErrors.count = 0;
      resilienceRef.current?.onPlaybackResumed();
    };

    electronAPI.on('mpv:error', handleMpvError);
    electronAPI.on('mpv:playback-started', handlePlaybackStarted);
    return () => {
      electronAPI.off('mpv:error', handleMpvError);
      electronAPI.off('mpv:playback-started', handlePlaybackStarted);
    };
  }, [props.streamType]);

  useEffect(() => {
    setForceHlsFallback(false);
  }, [props.streamUrl]);

  const preferredEngine = settings.preferredEngine ?? 'mpv';
  const activeEngine = useMemo<PlayerEngine>(() => {
    if (preferredEngine === 'mpv' && mpvAvailable && !forceHlsFallback) {
      return 'mpv';
    }
    return 'hlsjs';
  }, [forceHlsFallback, mpvAvailable, preferredEngine]);

  return (
    <div className={`relative w-full h-full${activeEngine === 'hlsjs' ? ' bg-black' : ''}`}>
      {/* Dev mode engine badge */}
      {showEngineBadge && (
        <div className="absolute top-2 left-2 z-50 text-xs bg-black/80 text-cyan-400 px-2 py-1 rounded font-mono pointer-events-none">
          Engine: {activeEngine.toUpperCase()}
        </div>
      )}

      {/* Reconnect banner */}
      {reconnectStatus && (
        <div className="absolute top-0 inset-x-0 z-50 flex items-center justify-center gap-3 py-2 bg-yellow-500/20 border-b border-yellow-500/30 backdrop-blur-sm pointer-events-none">
          <div className="w-3 h-3 rounded-full bg-yellow-400 animate-pulse" />
          <span className="text-yellow-300 text-sm font-medium">
            Reconnecting… attempt {reconnectStatus.attempt} of {reconnectStatus.max}
          </span>
        </div>
      )}

      {activeEngine === 'mpv' ? (
        <MpvPlayer
          key={retryKey}
          streamUrl={props.streamUrl}
          streamType={props.streamType}
          streamTitle={props.streamTitle}
          onBack={props.onBack}
          onEnded={props.onEnded}
          onChannelUp={props.onChannelUp}
          onChannelDown={props.onChannelDown}
          startPosition={props.startPosition}
          epgCurrentProgram={props.epgCurrentProgram}
          epgNextProgram={props.epgNextProgram}
          channelLogo={props.channelLogo}
          activeChannel={props.activeChannel}
          currentProgram={props.currentProgram}
        />
      ) : (
        <VideoPlayer
          streamUrl={props.streamUrl}
          streamTitle={props.streamTitle}
          activeChannel={props.activeChannel}
          currentProgram={props.currentProgram}
          streamType={props.streamType}
          settings={settings}
          onBack={props.onBack}
          onPositionUpdate={props.onPositionUpdate}
          onEnded={props.onEnded}
          onError={props.onError}
        />
      )}
    </div>
  );
};
