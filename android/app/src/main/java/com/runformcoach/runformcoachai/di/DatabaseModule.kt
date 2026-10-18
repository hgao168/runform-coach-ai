package com.runformcoach.runformcoachai.di

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.runformcoach.runformcoachai.data.AnalysisDao
import com.runformcoach.runformcoachai.data.FeedbackDao
import com.runformcoach.runformcoachai.data.PlanDao
import com.runformcoach.runformcoachai.data.ProfileDao
import com.runformcoach.runformcoachai.data.RunFormDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    private val migration1To2 =
        object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS pending_feedback " +
                        "(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "analysis_id TEXT NOT NULL, rating INTEGER NOT NULL, " +
                        "comment TEXT NOT NULL, synced INTEGER NOT NULL, created_at INTEGER NOT NULL)",
                )
            }
        }

    private val migration2To3 =
        object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pending_feedback ADD COLUMN user_id TEXT NOT NULL DEFAULT 'local'")
            }
        }

    @Provides
    @Singleton
    fun provideDatabase(
        @ApplicationContext context: Context,
    ): RunFormDatabase =
        Room
            .databaseBuilder(
                context,
                RunFormDatabase::class.java,
                "runform.db",
            )
            // RF-921: Enable WAL mode for concurrent reads during cold start.
            // WAL allows reads to proceed while writes are in-flight,
            // reducing UI jank during DB-heavy operations.
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .addMigrations(migration1To2, migration2To3)
            .build()

    @Provides
    fun provideAnalysisDao(db: RunFormDatabase): AnalysisDao = db.analysisDao()

    @Provides
    fun providePlanDao(db: RunFormDatabase): PlanDao = db.planDao()

    @Provides
    fun provideProfileDao(db: RunFormDatabase): ProfileDao = db.profileDao()

    @Provides
    fun provideFeedbackDao(db: RunFormDatabase): FeedbackDao = db.feedbackDao()
}
