package com.relgraph.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        WorkspaceEntity::class,
        UserProfileEntity::class,
        PersonNodeEntity::class,
        RelationEdgeEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class RelGraphDatabase : RoomDatabase() {
    abstract fun workspaceDao(): WorkspaceDao
    abstract fun userProfileDao(): UserProfileDao
    abstract fun personNodeDao(): PersonNodeDao
    abstract fun relationEdgeDao(): RelationEdgeDao

    companion object {
        private const val DB_NAME = "relgraph.db"

        @Volatile
        private var instance: RelGraphDatabase? = null

        fun getInstance(context: Context): RelGraphDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    RelGraphDatabase::class.java,
                    DB_NAME
                ).build().also { instance = it }
            }
        }
    }
}
