package com.relgraph.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        WorkspaceEntity::class,
        UserProfileEntity::class,
        PersonNodeEntity::class,
        RelationEdgeEntity::class,
        DismissedPredictionEntity::class,
        CreationBatchEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class RelGraphDatabase : RoomDatabase() {
    abstract fun workspaceDao(): WorkspaceDao
    abstract fun userProfileDao(): UserProfileDao
    abstract fun personNodeDao(): PersonNodeDao
    abstract fun relationEdgeDao(): RelationEdgeDao
    abstract fun dismissedPredictionDao(): DismissedPredictionDao
    abstract fun creationBatchDao(): CreationBatchDao

    companion object {
        private const val DB_NAME = "relgraph.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `person_nodes` ADD COLUMN `batchId` TEXT")
                db.execSQL("ALTER TABLE `relation_edges` ADD COLUMN `origin` TEXT NOT NULL DEFAULT 'MANUAL'")
                db.execSQL("ALTER TABLE `relation_edges` ADD COLUMN `batchId` TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `dismissed_predictions` (
                        `profileId` TEXT NOT NULL,
                        `canonicalKey` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`profileId`, `canonicalKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `creation_batches` (
                        `batchId` TEXT NOT NULL,
                        `profileId` TEXT NOT NULL,
                        `label` TEXT NOT NULL,
                        `createdNodeIdsJson` TEXT NOT NULL,
                        `createdEdgeIdsJson` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`batchId`)
                    )
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var instance: RelGraphDatabase? = null

        fun getInstance(context: Context): RelGraphDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    RelGraphDatabase::class.java,
                    DB_NAME
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
