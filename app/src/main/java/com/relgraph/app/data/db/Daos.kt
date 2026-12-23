package com.relgraph.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface WorkspaceDao {
    @Query("SELECT * FROM workspaces ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<WorkspaceEntity>>

    @Query("SELECT * FROM workspaces WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): WorkspaceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(workspace: WorkspaceEntity)

    @Query("UPDATE workspaces SET updatedAt = :updatedAt WHERE id = :id")
    suspend fun touch(id: String, updatedAt: Long)

    @Query("DELETE FROM workspaces WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface UserProfileDao {
    @Query("SELECT * FROM user_profiles ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<UserProfileEntity>>

    @Query("SELECT * FROM user_profiles WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): UserProfileEntity?

    @Query("SELECT COUNT(*) FROM user_profiles WHERE workspaceId = :workspaceId")
    suspend fun countByWorkspaceId(workspaceId: String): Int

    @Query("SELECT COUNT(*) FROM user_profiles WHERE avatarPath = :path")
    suspend fun countByAvatarPath(path: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: UserProfileEntity)

    @Update
    suspend fun update(profile: UserProfileEntity)

    @Query("UPDATE user_profiles SET rootPersonId = NULL WHERE rootPersonId = :personId")
    suspend fun clearRootPerson(personId: String)

    @Query("UPDATE user_profiles SET rootPersonId = :newRootId WHERE rootPersonId = :oldRootId")
    suspend fun remapRootPerson(oldRootId: String, newRootId: String)

    @Query("DELETE FROM user_profiles WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface PersonNodeDao {
    @Query("SELECT * FROM person_nodes WHERE workspaceId = :workspaceId ORDER BY fullName COLLATE NOCASE ASC")
    fun observeByWorkspace(workspaceId: String): Flow<List<PersonNodeEntity>>

    @Query("SELECT * FROM person_nodes WHERE workspaceId = :workspaceId")
    suspend fun getByWorkspace(workspaceId: String): List<PersonNodeEntity>

    @Query("SELECT * FROM person_nodes WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): PersonNodeEntity?

    @Query("SELECT avatarPath FROM person_nodes WHERE workspaceId = :workspaceId AND avatarPath IS NOT NULL")
    suspend fun getAvatarPathsByWorkspace(workspaceId: String): List<String>

    @Query("SELECT COUNT(*) FROM person_nodes WHERE avatarPath = :path")
    suspend fun countByAvatarPath(path: String): Int

    @Query("SELECT workspaceId, COUNT(*) AS nodeCount FROM person_nodes GROUP BY workspaceId")
    fun observeNodeCounts(): Flow<List<WorkspaceNodeCount>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(node: PersonNodeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(nodes: List<PersonNodeEntity>)

    @Query("DELETE FROM person_nodes WHERE id = :id")
    suspend fun deleteById(id: String)
}

data class WorkspaceNodeCount(
    val workspaceId: String,
    val nodeCount: Int
)

@Dao
interface RelationEdgeDao {
    @Query("SELECT * FROM relation_edges WHERE workspaceId = :workspaceId ORDER BY createdAt ASC")
    fun observeByWorkspace(workspaceId: String): Flow<List<RelationEdgeEntity>>

    @Query("SELECT * FROM relation_edges WHERE workspaceId = :workspaceId")
    suspend fun getByWorkspace(workspaceId: String): List<RelationEdgeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(edge: RelationEdgeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(edges: List<RelationEdgeEntity>)

    @Query("DELETE FROM relation_edges WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM relation_edges WHERE sourceId = :nodeId OR targetId = :nodeId")
    suspend fun deleteTouchingNode(nodeId: String)
}
