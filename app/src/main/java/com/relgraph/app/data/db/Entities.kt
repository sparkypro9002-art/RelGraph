package com.relgraph.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "workspaces")
data class WorkspaceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "user_profiles",
    foreignKeys = [
        ForeignKey(
            entity = WorkspaceEntity::class,
            parentColumns = ["id"],
            childColumns = ["workspaceId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["workspaceId"]),
        Index(value = ["rootPersonId"])
    ]
)
data class UserProfileEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val avatarPath: String?,
    val avatarColorHex: Long,
    val workspaceId: String,
    val rootPersonId: String?,
    val pinHash: String?,
    val pinSalt: String?,
    val biometricEnabled: Boolean,
    val privacyFlagSecure: Boolean,
    val createdAt: Long
)

@Entity(
    tableName = "person_nodes",
    foreignKeys = [
        ForeignKey(
            entity = WorkspaceEntity::class,
            parentColumns = ["id"],
            childColumns = ["workspaceId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["workspaceId"]),
        Index(value = ["batchId"])
    ]
)
data class PersonNodeEntity(
    @PrimaryKey val id: String,
    val workspaceId: String,
    val fullName: String,
    val nickname: String,
    val gender: String,
    val birthYear: Int?,
    val birthDateText: String,
    val phone: String,
    val location: String,
    val socialLink: String,
    val notes: String,
    val avatarPath: String?,
    val circleTags: String,
    val isPlaceholder: Boolean,
    val batchId: String? = null,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "relation_edges",
    foreignKeys = [
        ForeignKey(
            entity = WorkspaceEntity::class,
            parentColumns = ["id"],
            childColumns = ["workspaceId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = PersonNodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["sourceId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = PersonNodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["targetId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["workspaceId"]),
        Index(value = ["sourceId"]),
        Index(value = ["targetId"]),
        Index(value = ["sourceId", "targetId"]),
        Index(value = ["batchId"])
    ]
)
data class RelationEdgeEntity(
    @PrimaryKey val id: String,
    val workspaceId: String,
    val sourceId: String,
    val targetId: String,
    val type: String,
    val customForwardLabel: String,
    val customInverseLabel: String,
    val contextNote: String,
    @ColumnInfo(defaultValue = "'MANUAL'")
    val origin: String = "MANUAL",
    val batchId: String? = null,
    val createdAt: Long
)

@Entity(
    tableName = "dismissed_predictions",
    primaryKeys = ["profileId", "canonicalKey"]
)
data class DismissedPredictionEntity(
    val profileId: String,
    val canonicalKey: String,
    val createdAt: Long
)

@Entity(
    tableName = "creation_batches",
    indices = [
        Index(value = ["profileId"])
    ]
)
data class CreationBatchEntity(
    @PrimaryKey val batchId: String,
    val profileId: String,
    val label: String,
    val createdNodeIdsJson: String,
    val createdEdgeIdsJson: String,
    val createdAt: Long
)
