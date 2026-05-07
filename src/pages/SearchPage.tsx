import React, { useState, useMemo } from 'react';
import { Search as SearchIcon, Tv, Film, Calendar, Star, Play, X } from 'lucide-react';
import { XtreamChannel, XtreamMovie, XtreamSeries } from '../types/xtream';
import { EPGData, EPGProgram } from '../types/epg';
import { useLogoUrl } from '../services/logoCache';

type SearchTab = 'all' | 'live' | 'movies' | 'series' | 'epg';

interface SearchPageProps {
  channels: XtreamChannel[];
  movies: XtreamMovie[];
  series: XtreamSeries[];
  epgData?: EPGData | null;
  onPlayChannel: (channel: XtreamChannel) => void;
  onPlayMovie: (movie: XtreamMovie) => void;
  onSelectSeries: (series: XtreamSeries) => void;
}

const ChannelResult: React.FC<{
  channel: XtreamChannel;
  onPlay: () => void;
}> = ({ channel, onPlay }) => {
  const logoUrl = useLogoUrl(channel.stream_icon || '');
  return (
    <button
      onClick={onPlay}
      className="flex items-center gap-3 px-3 py-2.5 rounded-xl
        hover:bg-white/[0.04] transition-all w-full group"
    >
      <div className="w-8 h-8 rounded-lg bg-white/5 overflow-hidden flex items-center justify-center shrink-0">
        {logoUrl ? (
          <img src={logoUrl} alt="" className="w-full h-full object-contain" />
        ) : (
          <Tv size={14} className="text-white/20" />
        )}
      </div>
      <div className="flex-1 min-w-0 text-left">
        <p className="text-white/80 text-sm truncate">{channel.name}</p>
        <p className="text-cyan-400/50 text-[10px]">Live TV</p>
      </div>
      <Play size={14} className="text-white/0 group-hover:text-cyan-400 transition-colors shrink-0" />
    </button>
  );
};

const MovieResult: React.FC<{
  movie: XtreamMovie;
  onPlay: () => void;
}> = ({ movie, onPlay }) => (
  <button
    onClick={onPlay}
    className="flex items-center gap-3 px-3 py-2.5 rounded-xl
      hover:bg-white/[0.04] transition-all w-full group"
  >
    <div className="w-8 h-12 rounded-lg bg-white/5 overflow-hidden shrink-0">
      {movie.stream_icon && (
        <img src={movie.stream_icon} alt="" className="w-full h-full object-cover" />
      )}
    </div>
    <div className="flex-1 min-w-0 text-left">
      <p className="text-white/80 text-sm truncate">{movie.name}</p>
      <p className="text-purple-400/50 text-[10px]">Movie</p>
    </div>
    <Play size={14} className="text-white/0 group-hover:text-cyan-400 transition-colors shrink-0" />
  </button>
);

const SeriesResult: React.FC<{
  series: XtreamSeries;
  onClick: () => void;
}> = ({ series, onClick }) => (
  <button
    onClick={onClick}
    className="flex items-center gap-3 px-3 py-2.5 rounded-xl
      hover:bg-white/[0.04] transition-all w-full group"
  >
    <div className="w-8 h-12 rounded-lg bg-white/5 overflow-hidden shrink-0">
      {series.cover && (
        <img src={series.cover} alt="" className="w-full h-full object-cover" />
      )}
    </div>
    <div className="flex-1 min-w-0 text-left">
      <p className="text-white/80 text-sm truncate">{series.name}</p>
      <p className="text-green-400/50 text-[10px]">Series</p>
    </div>
  </button>
);

const EpgResult: React.FC<{ program: EPGProgram; channelName: string }> = ({ program, channelName }) => {
  const now = Date.now();
  const start = new Date(program.startTime);
  const end = new Date(program.stopTime);
  const isLive = now >= start.getTime() && now < end.getTime();
  const formatTime = (d: Date) => d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
  const formatDay = (d: Date) => {
    const today = new Date();
    const tomorrow = new Date(today); tomorrow.setDate(today.getDate() + 1);
    if (d.toDateString() === today.toDateString()) return 'Today';
    if (d.toDateString() === tomorrow.toDateString()) return 'Tomorrow';
    return d.toLocaleDateString([], { weekday: 'short', month: 'short', day: 'numeric' });
  };

  return (
    <div className="flex items-start gap-3 px-3 py-2.5 rounded-xl hover:bg-white/[0.04] transition-all">
      <Calendar size={14} className="text-white/20 mt-0.5 shrink-0" />
      <div className="min-w-0 flex-1">
        <div className="flex items-center gap-2 flex-wrap">
          <p className="text-white/80 text-sm truncate">{program.title}</p>
          {isLive && (
            <span className="inline-flex items-center gap-1 rounded-full bg-red-500/15 border border-red-500/30 px-1.5 py-0.5 text-[10px] font-bold text-red-300">
              <span className="h-1.5 w-1.5 rounded-full bg-red-400 animate-pulse" />LIVE
            </span>
          )}
          {program.category && (
            <span className="text-[10px] text-cyan-400/50">{program.category}</span>
          )}
        </div>
        <p className="text-white/30 text-[11px] mt-0.5">
          {channelName} · {formatDay(start)} {formatTime(start)}–{formatTime(end)}
        </p>
      </div>
    </div>
  );
};

export const SearchPage: React.FC<SearchPageProps> = ({
  channels,
  movies,
  series,
  epgData,
  onPlayChannel,
  onPlayMovie,
  onSelectSeries,
}) => {
  const [query, setQuery] = useState('');
  const [activeTab, setActiveTab] = useState<SearchTab>('all');
  // EPG filter chips
  const [filterRating, setFilterRating] = useState(false);   // rating ≥7
  const [filterGenre, setFilterGenre] = useState<string | null>(null);

  const results = useMemo(() => {
    const q = query.toLowerCase().trim();
    if (!q) return { channels: [], movies: [], series: [], epg: [] };

    // Build EPG results from all programs
    const epgMatches: Array<{ program: EPGProgram; channelName: string }> = [];
    if (epgData) {
      const now = Date.now();
      const weekMs = 7 * 24 * 3600 * 1000;
      for (const programs of Object.values(epgData.programs)) {
        for (const prog of programs) {
          const endTime = new Date(prog.stopTime).getTime();
          if (endTime < now - 3600000) continue; // skip past (allow 1h)
          if (endTime > now + weekMs) continue;
          if (prog.title?.toLowerCase().includes(q) || prog.description?.toLowerCase().includes(q)) {
            const ch = Object.values(epgData.channels).find(c => c.id === prog.channelId);
            epgMatches.push({ program: prog, channelName: ch?.displayName ?? prog.channelId });
            if (epgMatches.length >= 100) break;
          }
        }
        if (epgMatches.length >= 100) break;
      }
    }

    return {
      channels: channels.filter(c => c.name?.toLowerCase().includes(q)).slice(0, 50),
      movies: movies.filter(m => m.name?.toLowerCase().includes(q)).slice(0, 50),
      series: series.filter(s => s.name?.toLowerCase().includes(q)).slice(0, 50),
      epg: epgMatches.slice(0, 50),
    };
  }, [query, channels, movies, series, epgData]);

  // Genre chips derived from EPG results
  const epgGenres = useMemo(() => {
    const genres = new Set<string>();
    results.epg.forEach(({ program }) => {
      if (program.category) genres.add(program.category);
    });
    return [...genres].slice(0, 8);
  }, [results.epg]);

  const filteredEpg = useMemo(() => {
    return results.epg.filter(({ program }) => {
      if (filterGenre && program.category !== filterGenre) return false;
      if (filterRating) {
        // parse star rating from description if present (e.g., "7.5/10")
        const match = program.description?.match(/(\d+(?:\.\d+)?)\s*\/\s*10/);
        if (match && parseFloat(match[1]) < 7) return false;
      }
      return true;
    });
  }, [results.epg, filterGenre, filterRating]);

  const totalResults = results.channels.length + results.movies.length + results.series.length + results.epg.length;

  const tabs: { id: SearchTab; label: string; count: number; icon: React.ReactNode }[] = [
    { id: 'all', label: 'All', count: totalResults, icon: <SearchIcon size={12} /> },
    { id: 'live', label: 'Live TV', count: results.channels.length, icon: <Tv size={12} /> },
    { id: 'movies', label: 'Movies', count: results.movies.length, icon: <Film size={12} /> },
    { id: 'series', label: 'Series', count: results.series.length, icon: <Film size={12} /> },
    { id: 'epg', label: 'Guide', count: results.epg.length, icon: <Calendar size={12} /> },
  ];

  return (
    <div className="flex-1 flex flex-col overflow-hidden">
      {/* Search header */}
      <div className="px-6 pt-6 pb-3">
        <div className="relative max-w-xl">
          <SearchIcon size={18} className="absolute left-4 top-1/2 -translate-y-1/2 text-white/30" />
          <input
            type="text"
            value={query}
            onChange={e => setQuery(e.target.value)}
            placeholder="Search channels, movies, series, guide..."
            className="w-full pl-12 pr-10 py-3 bg-white/[0.04] border border-white/[0.08]
              rounded-2xl text-white text-sm placeholder:text-white/25
              focus:outline-none focus:border-cyan-500/40"
            autoFocus
          />
          {query && (
            <button
              onClick={() => setQuery('')}
              className="absolute right-3 top-1/2 -translate-y-1/2 text-white/30 hover:text-white"
            >
              <X size={16} />
            </button>
          )}
        </div>

        {/* Tabs */}
        {query && (
          <div className="flex gap-1 mt-3 flex-wrap">
            {tabs.map(tab => (
              <button
                key={tab.id}
                onClick={() => setActiveTab(tab.id)}
                className={`flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-medium transition-colors ${
                  activeTab === tab.id
                    ? 'bg-cyan-500/20 text-cyan-300 border border-cyan-500/30'
                    : 'text-white/40 hover:text-white/60 hover:bg-white/[0.03] border border-transparent'
                }`}
              >
                {tab.icon}
                {tab.label}
                <span className="opacity-60">({tab.count})</span>
              </button>
            ))}
          </div>
        )}

        {/* EPG Filter chips */}
        {query && (activeTab === 'epg' || activeTab === 'all') && results.epg.length > 0 && (
          <div className="flex gap-2 mt-2 flex-wrap">
            <button
              onClick={() => setFilterRating(f => !f)}
              className={`flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[11px] font-medium transition-colors ${
                filterRating
                  ? 'bg-yellow-500/20 text-yellow-300 border border-yellow-500/30'
                  : 'border border-white/[0.08] text-white/35 hover:text-white/60'
              }`}
            >
              <Star size={10} />
              Rating ≥7
            </button>
            {epgGenres.map(genre => (
              <button
                key={genre}
                onClick={() => setFilterGenre(g => g === genre ? null : genre)}
                className={`px-2.5 py-1 rounded-full text-[11px] font-medium transition-colors ${
                  filterGenre === genre
                    ? 'bg-cyan-500/20 text-cyan-300 border border-cyan-500/30'
                    : 'border border-white/[0.08] text-white/35 hover:text-white/60'
                }`}
              >
                {genre}
              </button>
            ))}
          </div>
        )}
      </div>

      {/* Results */}
      <div className="flex-1 overflow-y-auto px-6 pb-6">
        {!query && (
          <div className="flex flex-col items-center justify-center py-20">
            <SearchIcon size={40} className="text-white/10 mb-3" />
            <p className="text-white/30 text-sm">Start typing to search</p>
          </div>
        )}

        {query && totalResults === 0 && (
          <div className="flex flex-col items-center justify-center py-20">
            <p className="text-white/30 text-sm">No results for &ldquo;{query}&rdquo;</p>
          </div>
        )}

        {/* Live TV results */}
        {(activeTab === 'all' || activeTab === 'live') && results.channels.length > 0 && (
          <section className="mb-6">
            {activeTab === 'all' && (
              <h3 className="text-white/50 text-xs font-semibold uppercase tracking-wider mb-2 px-1">
                Live TV ({results.channels.length})
              </h3>
            )}
            <div className="space-y-0.5">
              {results.channels.map(ch => (
                <ChannelResult key={ch.stream_id} channel={ch} onPlay={() => onPlayChannel(ch)} />
              ))}
            </div>
          </section>
        )}

        {/* Movie results */}
        {(activeTab === 'all' || activeTab === 'movies') && results.movies.length > 0 && (
          <section className="mb-6">
            {activeTab === 'all' && (
              <h3 className="text-white/50 text-xs font-semibold uppercase tracking-wider mb-2 px-1">
                Movies ({results.movies.length})
              </h3>
            )}
            <div className="space-y-0.5">
              {results.movies.map(m => (
                <MovieResult key={m.stream_id} movie={m} onPlay={() => onPlayMovie(m)} />
              ))}
            </div>
          </section>
        )}

        {/* Series results */}
        {(activeTab === 'all' || activeTab === 'series') && results.series.length > 0 && (
          <section className="mb-6">
            {activeTab === 'all' && (
              <h3 className="text-white/50 text-xs font-semibold uppercase tracking-wider mb-2 px-1">
                Series ({results.series.length})
              </h3>
            )}
            <div className="space-y-0.5">
              {results.series.map(s => (
                <SeriesResult key={s.series_id} series={s} onClick={() => onSelectSeries(s)} />
              ))}
            </div>
          </section>
        )}

        {/* EPG Guide results */}
        {(activeTab === 'all' || activeTab === 'epg') && filteredEpg.length > 0 && (
          <section className="mb-6">
            {activeTab === 'all' && (
              <h3 className="text-white/50 text-xs font-semibold uppercase tracking-wider mb-2 px-1">
                Guide Programs ({filteredEpg.length})
              </h3>
            )}
            <div className="space-y-0.5">
              {filteredEpg.map(({ program, channelName }, i) => (
                <EpgResult key={`${program.channelId}-${program.startTime}-${i}`} program={program} channelName={channelName} />
              ))}
            </div>
          </section>
        )}
      </div>
    </div>
  );
};
