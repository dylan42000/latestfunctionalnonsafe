package com.dylandos.iptv.ultimate.di

import android.content.Context
import com.dylandos.iptv.ultimate.player.LibVlcFactory
import com.dylandos.iptv.ultimate.player.MpvEngineFactory
import com.dylandos.iptv.ultimate.player.MpvPlayerWrapper
import com.dylandos.iptv.ultimate.player.engine.DualMediaEngine
import com.dylandos.iptv.ultimate.player.engine.LibVlcEngine
import com.dylandos.iptv.ultimate.player.engine.MpvEngine
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * PlayerModule — Provides all media engine dependencies via Hilt DI.
 *
 * Dependency graph:
 *
 *   DualMediaEngine
 *     ├── LibVlcEngine
 *     │     └── LibVlcFactory  (@ApplicationContext)
 *     └── MpvEngine
 *           ├── MpvPlayerWrapper
 *           │     └── MpvEngineFactory  (@ApplicationContext)
 *           └── MpvEngineFactory  (@ApplicationContext)
 *
 * All dependencies are @Singleton — one instance per application lifetime.
 * The DualMediaEngine is the single entry point for all playback operations.
 */
@Module
@InstallIn(SingletonComponent::class)
object PlayerModule {

    @Provides
    @Singleton
    fun provideLibVlcFactory(
        @ApplicationContext context: Context
    ): LibVlcFactory = LibVlcFactory(context)

    @Provides
    @Singleton
    fun provideMpvEngineFactory(
        @ApplicationContext context: Context
    ): MpvEngineFactory = MpvEngineFactory(context)

    @Provides
    @Singleton
    fun provideMpvPlayerWrapper(
        @ApplicationContext context: Context,
        engineFactory: MpvEngineFactory
    ): MpvPlayerWrapper = MpvPlayerWrapper(context, engineFactory)

    @Provides
    @Singleton
    fun provideLibVlcEngine(
        @ApplicationContext context: Context,
        vlcFactory: LibVlcFactory
    ): LibVlcEngine = LibVlcEngine(context, vlcFactory)

    @Provides
    @Singleton
    fun provideMpvEngine(
        @ApplicationContext context: Context,
        mpvWrapper: MpvPlayerWrapper,
        mpvFactory: MpvEngineFactory
    ): MpvEngine = MpvEngine(context, mpvWrapper, mpvFactory)

    @Provides
    @Singleton
    fun provideDualMediaEngine(
        libVlcEngine: LibVlcEngine,
        mpvEngine: MpvEngine
    ): DualMediaEngine = DualMediaEngine(libVlcEngine, mpvEngine)
}
