package com.lwq.baoku.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * The single Room database of the app.
 *
 * No `fallbackToDestructiveMigration()` on purpose: losing the user's todos to a
 * version bump must be a conscious act, so every bump ships a Migration instead.
 */
@Database(
    entities = [TaskEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class LwqDatabase : RoomDatabase() {

    abstract fun taskDao(): TaskDao

    companion object {
        private const val NAME = "lwq-vault.db"

        @Volatile
        private var instance: LwqDatabase? = null

        /**
         * Process-wide singleton. S6 replaces this with DI; until then every caller
         * goes through here so the app never opens two connections to one file.
         */
        fun get(context: Context): LwqDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    LwqDatabase::class.java,
                    NAME,
                ).build().also { instance = it }
            }
    }
}
