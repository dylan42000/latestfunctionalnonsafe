import React, { useState, useMemo, useCallback } from 'react';
import {
  Search,
  Grid3X3,
  List,
  ChevronDown,
  Star,
  Play,
  Heart,
  Film,
  Loader2,
} from 'lucide-react';
import { XtreamMovie, XtreamCategory } from '../types/xtream';
import { useWorkerFilter } from '../hooks/useWorkerFilter';
import { useLogoUrl } from '../services/logoCache';
import { AppSettings } from '../types/settings';
import { VirtualContentGrid } from '../components/VirtualContentGrid';
import { RecordingButton } from '../components/RecordingButton';
import { xtreamApi as xtream } from '../services/xtreamApi';

interface MoviesPageProps {
  movies: XtreamMovie[];
  categories: XtreamCategory[];
  favorites: string[];
  settings: AppSettings;
  onPlayMovie: (movie: XtreamMovie) => void;
  onToggleFavorite: (id: string) => void;
}

const MovieCard: React.FC<{
  movie: XtreamMovie;
  isFavorite: boolean;
  onPlay: () => void;
  onToggleFav: () => void;
}> = ({ movie, isFavorite, onPlay, onToggleFav }) => {
  const posterUrl = useLogoUrl(movie.stream_icon || '');
  const [posterFailed, setPosterFailed] = useState(false);

  const recordVodSource = React.useMemo(() => {
    const url = movie.direct_source?.trim()
      ? movie.direct_source
      : xtream.getVodStreamUrl(movie.stream_id, movie.container_extension || 'mp4');
    return { streamUrl: url, title: movie.name };
  }, [movie]);

  return (
    <div
      className="group relative rounded-xl overflow-hidden bg-white/[0.03] border border-white/[0.06]
        hover:border-white/10 transition-all cursor-pointer h-full"
      onClick={onPlay}
    >
      {/* Poster */}
      <div className="aspect-[2/3] bg-white/[0.02] overflow-hidden">
        {posterUrl && !posterFailed ? (
          <img
            src={posterUrl}
            alt={movie.name}
            className="w-full h-full object-cover group-hover:scale-105 transition-transform duration-300"
            loading="lazy"
            onError={() => setPosterFailed(true)}
          />
        ) : (
          <div className="w-full h-full flex items-center justify-center">
            <Film size={32} className="text-white/10" />
          </div>
        )}
      </div>

      {/* Hover overlay */}
      <div className="absolute inset-0 bg-gradient-to-t from-black/90 via-black/30 to-transparent
        opacity-0 group-hover:opacity-100 transition-opacity duration-200
        flex flex-col justify-end p-3">
        <div className="flex items-center gap-2 mb-2">
          <button
            className="w-9 h-9 rounded-full bg-cyan-500 flex items-center justify-center
              hover:bg-cyan-400 transition-colors"
            onClick={(e) => { e.stopPropagation(); onPlay(); }}
          >
            <Play size={16} className="text-black ml-0.5" />
          </button>
          <button
            className={`w-9 h-9 rounded-full border flex items-center justify-center transition-colors
              ${isFavorite
                ? 'bg-red-500/20 border-red-500/40 text-red-400'
                : 'bg-white/5 border-white/15 text-white/50 hover:text-white'
              }`}
            onClick={(e) => { e.stopPropagation(); onToggleFav(); }}
          >
            <Heart size={14} fill={isFavorite ? 'currentColor' : 'none'} />
          </button>
          <RecordingButton
            vodSource={recordVodSource}
            size="sm"
            variant="icon"
            className="!w-9 !h-9"
          />
        </div>
      </div>

      {/* Rating */}
      {movie.rating && Number(movie.rating) > 0 && (
        <div className="absolute top-2 right-2 flex items-center gap-1 px-1.5 py-0.5
          bg-black/70 rounded-md backdrop-blur-sm">
          <Star size={10} className="text-yellow-500" fill="currentColor" />
          <span className="text-white text-[10px] font-semibold">
            {Number(movie.rating).toFixed(1)}
          </span>
        </div>
      )}

      {/* Title */}
      <div className="p-2.5">
        <p className="text-white/80 text-xs font-medium truncate">{movie.name}</p>
        {movie.added && (
          <p className="text-white/30 text-[10px] mt-0.5">
            {new Date(Number(movie.added) * 1000).getFullYear()}
          </p>
        )}
      </div>
    </div>
  );
};

export const MoviesPage: React.FC<MoviesPageProps> = ({
  movies,
  categories,
  favorites,
  settings,
  onPlayMovie,
  onToggleFavorite,
}) => {
  const [searchQuery, setSearchQuery] = useState('');
  const [selectedCategoryId, setSelectedCategoryId] = useState<string | null>(null);
  const [showCategories, setShowCategories] = useState(false);
  const [viewMode, setViewMode] = useState<'grid' | 'list'>('grid');

  const { filtered: filteredMovies, isFiltering } = useWorkerFilter(
    movies,
    searchQuery,
    selectedCategoryId
  );

  const selectedCategory = useMemo(
    () => categories.find(c => c.category_id === selectedCategoryId),
    [categories, selectedCategoryId]
  );

  // Stable card renderer for VirtualContentGrid — declared before any hook that references it
  const renderMovieCard = useCallback(
    (movie: XtreamMovie) => (
      <MovieCard
        movie={movie}
        isFavorite={favorites.includes(String(movie.stream_id))}
        onPlay={() => onPlayMovie(movie)}
        onToggleFav={() => onToggleFavorite(String(movie.stream_id))}
      />
    ),
    [favorites, onPlayMovie, onToggleFavorite]
  );

  return (
    <div className="flex-1 flex flex-col overflow-hidden">
      {/* Header */}
      <div className="flex items-center gap-3 px-4 py-3 border-b border-white/[0.06]">
        <h2 className="text-white font-semibold text-lg">Movies</h2>
        <span className="text-white/30 text-xs">
          {filteredMovies.length} total
        </span>

        <div className="flex-1" />

        {/* Search */}
        <div className="relative w-64">
          <Search size={14} className="absolute left-3 top-1/2 -translate-y-1/2 text-white/30" />
          <input
            type="text"
            value={searchQuery}
            onChange={e => setSearchQuery(e.target.value)}
            placeholder="Search movies..."
            className="w-full pl-9 pr-3 py-2 bg-white/[0.04] border border-white/[0.06]
              rounded-xl text-white text-sm placeholder:text-white/20
              focus:outline-none focus:border-cyan-500/30"
          />
        </div>

        {/* Category */}
        <div className="relative">
          <button
            onClick={() => setShowCategories(!showCategories)}
            className="flex items-center gap-2 px-3 py-2 bg-white/[0.04] border border-white/[0.06]
              rounded-xl text-sm"
          >
            <span className={selectedCategory ? 'text-white' : 'text-white/40'}>
              {selectedCategory?.category_name || 'All'}
            </span>
            <ChevronDown size={14} className="text-white/30" />
          </button>
          {showCategories && (
            <div className="absolute z-50 top-full mt-1 right-0 w-56 max-h-60 overflow-y-auto
              bg-[#12121e] border border-white/10 rounded-xl shadow-2xl">
              <button
                onClick={() => { setSelectedCategoryId(null); setShowCategories(false); }}
                className="w-full text-left px-3 py-2 text-sm text-white/60 hover:bg-white/[0.04]"
              >
                All Categories
              </button>
              {categories.map(cat => (
                <button
                  key={cat.category_id}
                  onClick={() => {
                    setSelectedCategoryId(cat.category_id);
                    setShowCategories(false);
                  }}
                  className={`w-full text-left px-3 py-2 text-sm hover:bg-white/[0.04] ${
                    selectedCategoryId === cat.category_id ? 'text-cyan-400' : 'text-white/60'
                  }`}
                >
                  {cat.category_name}
                </button>
              ))}
            </div>
          )}
        </div>

        {/* View toggle */}
        <div className="flex items-center bg-white/[0.04] rounded-lg p-0.5">
          <button
            onClick={() => setViewMode('grid')}
            className={`px-2 py-1.5 rounded-md transition-colors ${
              viewMode === 'grid' ? 'bg-cyan-500/20 text-cyan-300' : 'text-white/40'
            }`}
          >
            <Grid3X3 size={14} />
          </button>
          <button
            onClick={() => setViewMode('list')}
            className={`px-2 py-1.5 rounded-md transition-colors ${
              viewMode === 'list' ? 'bg-cyan-500/20 text-cyan-300' : 'text-white/40'
            }`}
          >
            <List size={14} />
          </button>
        </div>
      </div>

      {/* Content */}
      <div className="flex-1 overflow-hidden">
        {isFiltering && (
          <div className="flex items-center justify-center py-8">
            <Loader2 size={24} className="text-cyan-400 animate-spin" />
          </div>
        )}

        {!isFiltering && filteredMovies.length === 0 && (
          <div className="flex flex-col items-center justify-center py-16">
            <Film size={40} className="text-white/10 mb-3" />
            <p className="text-white/30 text-sm">No movies found</p>
          </div>
        )}

        {!isFiltering && filteredMovies.length > 0 && viewMode === 'grid' && (
          <div className="w-full h-full p-4">
            <VirtualContentGrid
              items={filteredMovies}
              renderCard={renderMovieCard}
              columnWidth={180}
              rowHeight={320}
              gap={12}
            />
          </div>
        )}

        {!isFiltering && filteredMovies.length > 0 && viewMode === 'list' && (
          <div className="overflow-y-auto h-full p-4 space-y-1">
            {filteredMovies.slice(0, 500).map(movie => (
              <button
                key={movie.stream_id}
                onClick={() => onPlayMovie(movie)}
                className="w-full flex items-center gap-3 px-3 py-2.5 rounded-xl
                  hover:bg-white/[0.04] transition-all"
              >
                <div className="w-10 h-14 rounded-lg bg-white/5 overflow-hidden shrink-0">
                  {movie.stream_icon && (
                    <img
                      src={movie.stream_icon}
                      alt=""
                      className="w-full h-full object-cover"
                      onError={(e) => {
                        e.currentTarget.style.display = 'none';
                      }}
                    />
                  )}
                </div>
                <div className="flex-1 min-w-0 text-left">
                  <p className="text-white/80 text-sm font-medium truncate">{movie.name}</p>
                  <p className="text-white/30 text-xs truncate">
                    {movie.added && new Date(Number(movie.added) * 1000).getFullYear()}
                    {movie.rating && ` · ★ ${Number(movie.rating).toFixed(1)}`}
                  </p>
                </div>
                <Play size={14} className="text-white/20 shrink-0" />
              </button>
            ))}
          </div>
        )}
      </div>
    </div>
  );
};
