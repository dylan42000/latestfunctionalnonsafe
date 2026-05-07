package com.dylandos.iptv.ultimate.di

import android.content.Context
import androidx.room.Room
import com.dylandos.iptv.ultimate.data.db.AppDatabase
import com.dylandos.iptv.ultimate.data.db.dao.ChannelDao
import com.dylandos.iptv.ultimate.data.db.dao.DvrRecordingDao
import com.dylandos.iptv.ultimate.data.db.dao.EpgProgramDao
import com.dylandos.iptv.ultimate.data.db.dao.FavoriteDao
import com.dylandos.iptv.ultimate.data.db.dao.VodResumeDao
import com.dylandos.iptv.ultimate.data.db.dao.WatchHistoryDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * DYLANDOS IPTV - Database Module
 *
 * Provides Room database and DAOs
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase {
        return Room.databaseBuilder(
            context,
            AppDatabase::class.java,
            "dylandos_iptv_db"
        )
            .addMigrations(
                AppDatabase.MIGRATION_5_6,
                AppDatabase.MIGRATION_6_7,
                AppDatabase.MIGRATION_7_8
            )
            .fallbackToDestructiveMigration()            // safety net for any older version jumps
            .build()
    }

    @Provides
    fun provideChannelDao(database: AppDatabase): ChannelDao = database.channelDao()

    @Provides
    fun provideFavoriteDao(database: AppDatabase): FavoriteDao = database.favoriteDao()

    @Provides
    fun provideWatchHistoryDao(database: AppDatabase): WatchHistoryDao = database.watchHistoryDao()

    @Provides
    fun provideDvrRecordingDao(database: AppDatabase): DvrRecordingDao = database.dvrRecordingDao()

    @Provides
    fun provideEpgProgramDao(database: AppDatabase): EpgProgramDao = database.epgProgramDao()

    @Provides
    fun provideVodResumeDao(database: AppDatabase): VodResumeDao = database.vodResumeDao()
}
