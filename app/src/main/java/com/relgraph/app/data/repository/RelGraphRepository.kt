package com.relgraph.app.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.room.withTransaction
import com.relgraph.app.data.db.PersonNodeEntity
import com.relgraph.app.data.db.RelGraphDatabase
import com.relgraph.app.data.db.RelationEdgeEntity
import com.relgraph.app.data.db.UserProfileEntity
import com.relgraph.app.data.db.WorkspaceEntity
import com.relgraph.app.data.storage.AvatarStorage
import com.relgraph.app.domain.graph.RelationValidator
import com.relgraph.app.domain.graph.ValidationResult
import com.relgraph.app.domain.model.DEFAULT_CIRCLE_TAGS
import com.relgraph.app.domain.model.Gender
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import com.relgraph.app.domain.model.UserProfile
import com.relgraph.app.domain.model.Workspace
import com.relgraph.app.domain.security.PinLockoutSnapshot
import com.relgraph.app.domain.security.PinLockoutTracker
import com.relgraph.app.domain.security.PinSecurity
import com.relgraph.app.domain.transfer.ConflictResolution
import com.relgraph.app.domain.transfer.ImportCommitSummary
import com.relgraph.app.domain.transfer.MergeAndTransferEngine
import com.relgraph.app.domain.transfer.MergePreviewPlan
import com.relgraph.app.domain.transfer.NodeMergePlan
import com.relgraph.app.domain.transfer.TransferEnvelope
import com.relgraph.app.domain.transfer.TransferJson
import com.relgraph.app.domain.transfer.WorkspaceTransferPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.util.UUID

class RelGraphRepository(
    context: Context,
    private val db: RelGraphDatabase,
    val avatarStorage: AvatarStorage
) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("relgraph_prefs", Context.MODE_PRIVATE)
    private val lockoutTracker = PinLockoutTracker()

    private val workspaceDao = db.workspaceDao()
    private val profileDao = db.userProfileDao()
    private val nodeDao = db.personNodeDao()
    private val edgeDao = db.relationEdgeDao()

    fun observeWorkspaces(): Flow<List<Workspace>> =
        workspaceDao.observeAll().map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.IO)

    fun observeProfiles(): Flow<List<UserProfile>> =
        profileDao.observeAll().map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.IO)

    fun observeWorkspaceNodeCounts(): Flow<Map<String, Int>> =
        nodeDao.observeNodeCounts()
            .map { rows -> rows.associate { it.workspaceId to it.nodeCount } }
            .flowOn(Dispatchers.IO)

    fun observeNodes(workspaceId: String): Flow<List<PersonNode>> =
        nodeDao.observeByWorkspace(workspaceId)
            .map { list -> list.map { it.toDomain() } }
            .flowOn(Dispatchers.IO)

    fun observeEdges(workspaceId: String): Flow<List<RelationEdge>> =
        edgeDao.observeByWorkspace(workspaceId)
            .map { list -> list.map { it.toDomain() } }
            .flowOn(Dispatchers.IO)

    suspend fun getNodesOnce(workspaceId: String): List<PersonNode> = withContext(Dispatchers.IO) {
        nodeDao.getByWorkspace(workspaceId).map { it.toDomain() }
    }

    suspend fun getEdgesOnce(workspaceId: String): List<RelationEdge> = withContext(Dispatchers.IO) {
        edgeDao.getByWorkspace(workspaceId).map { it.toDomain() }
    }

    fun getActiveProfileId(): String? = prefs.getString(KEY_ACTIVE_PROFILE_ID, null)

    fun setActiveProfileId(profileId: String?) {
        prefs.edit().apply {
            if (profileId == null) remove(KEY_ACTIVE_PROFILE_ID)
            else putString(KEY_ACTIVE_PROFILE_ID, profileId)
        }.apply()
    }

    fun getCustomCircleTags(): List<String> {
        val raw = prefs.getString(KEY_CUSTOM_TAGS, null) ?: return DEFAULT_CIRCLE_TAGS
        return try {
            val parsed = TransferJson.json.decodeFromString<List<String>>(raw)
            if (parsed.isEmpty()) DEFAULT_CIRCLE_TAGS else parsed
        } catch (_: Exception) {
            DEFAULT_CIRCLE_TAGS
        }
    }

    fun saveCustomCircleTags(tags: List<String>) {
        val cleaned = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        val encoded = TransferJson.json.encodeToString(if (cleaned.isEmpty()) DEFAULT_CIRCLE_TAGS else cleaned)
        prefs.edit().putString(KEY_CUSTOM_TAGS, encoded).apply()
    }

    // Lockout persistence across rotations / restarts
    fun getLockoutSnapshot(profileId: String): PinLockoutSnapshot {
        val keyAttempts = "lock_attempts_$profileId"
        val keyUntil = "lock_until_$profileId"
        val saved = PinLockoutSnapshot(
            failedAttempts = prefs.getInt(keyAttempts, 0),
            lockoutUntilMs = prefs.getLong(keyUntil, 0L)
        )
        lockoutTracker.restore(profileId, saved)
        val refreshed = lockoutTracker.getSnapshot(profileId)
        if (refreshed != saved) {
            persistLockoutSnapshot(profileId, refreshed)
        }
        return refreshed
    }

    fun recordFailedPin(profileId: String): PinLockoutSnapshot {
        getLockoutSnapshot(profileId) // sync from prefs first
        val next = lockoutTracker.recordFailure(profileId)
        persistLockoutSnapshot(profileId, next)
        return next
    }

    fun recordSuccessfulPin(profileId: String) {
        lockoutTracker.recordSuccess(profileId)
        prefs.edit()
            .remove("lock_attempts_$profileId")
            .remove("lock_until_$profileId")
            .apply()
    }

    private fun persistLockoutSnapshot(profileId: String, snapshot: PinLockoutSnapshot) {
        prefs.edit()
            .putInt("lock_attempts_$profileId", snapshot.failedAttempts)
            .putLong("lock_until_$profileId", snapshot.lockoutUntilMs)
            .apply()
    }

    suspend fun createProfile(
        displayName: String,
        avatarColorHex: Long,
        existingWorkspaceId: String?,
        existingRootPersonId: String?,
        newRootPersonName: String?,
        pin: String?,
        biometricEnabled: Boolean,
        privacyFlagSecure: Boolean,
        avatarPath: String? = null
    ): UserProfile = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val pinPair = if (!pin.isNullOrBlank()) PinSecurity.hashPin(pin) else null

        val profile = db.withTransaction {
            val workspaceId = if (existingWorkspaceId != null) {
                existingWorkspaceId
            } else {
                val wsId = UUID.randomUUID().toString()
                workspaceDao.upsert(
                    WorkspaceEntity(
                        id = wsId,
                        name = "$displayName's Graph",
                        createdAt = now,
                        updatedAt = now
                    )
                )
                wsId
            }

            val rootId = when {
                existingRootPersonId != null -> existingRootPersonId
                !newRootPersonName.isNullOrBlank() -> {
                    val personId = UUID.randomUUID().toString()
                    nodeDao.upsert(
                        PersonNodeEntity(
                            id = personId,
                            workspaceId = workspaceId,
                            fullName = newRootPersonName.trim(),
                            nickname = "",
                            gender = Gender.UNSPECIFIED.name,
                            birthYear = null,
                            birthDateText = "",
                            phone = "",
                            location = "",
                            socialLink = "",
                            notes = "",
                            avatarPath = null,
                            circleTags = encodeTags(listOf("Family")),
                            isPlaceholder = false,
                            createdAt = now,
                            updatedAt = now
                        )
                    )
                    personId
                }
                else -> null
            }

            val entity = UserProfileEntity(
                id = UUID.randomUUID().toString(),
                displayName = displayName.trim(),
                avatarPath = avatarPath,
                avatarColorHex = avatarColorHex,
                workspaceId = workspaceId,
                rootPersonId = rootId,
                pinHash = pinPair?.hashBase64,
                pinSalt = pinPair?.saltBase64,
                biometricEnabled = biometricEnabled && pinPair != null,
                privacyFlagSecure = privacyFlagSecure,
                createdAt = now
            )
            profileDao.upsert(entity)
            entity.toDomain()
        }
        profile
    }

    suspend fun updateProfile(profile: UserProfile) = withContext(Dispatchers.IO) {
        val previous = profileDao.getById(profile.id)
        profileDao.update(profile.toEntity())
        if (previous?.avatarPath != null && previous.avatarPath != profile.avatarPath) {
            avatarStorage.evict(previous.avatarPath)
            deleteAvatarIfUnreferenced(previous.avatarPath)
        }
    }

    suspend fun updateProfilePin(profileId: String, newPin: String?, biometricEnabled: Boolean) =
        withContext(Dispatchers.IO) {
            val current = profileDao.getById(profileId) ?: return@withContext
            val updated = if (newPin.isNullOrBlank()) {
                recordSuccessfulPin(profileId)
                current.copy(pinHash = null, pinSalt = null, biometricEnabled = false)
            } else {
                val hashed = PinSecurity.hashPin(newPin)
                recordSuccessfulPin(profileId)
                current.copy(
                    pinHash = hashed.hashBase64,
                    pinSalt = hashed.saltBase64,
                    biometricEnabled = biometricEnabled
                )
            }
            profileDao.update(updated)
        }

    suspend fun updateProfileBiometric(profileId: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        val current = profileDao.getById(profileId) ?: return@withContext
        val allow = enabled && !current.pinHash.isNullOrBlank() && !current.pinSalt.isNullOrBlank()
        profileDao.update(current.copy(biometricEnabled = allow))
    }

    suspend fun updateProfilePrivacyFlagSecure(profileId: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        val current = profileDao.getById(profileId) ?: return@withContext
        profileDao.update(current.copy(privacyFlagSecure = enabled))
    }

    suspend fun setProfileRootPerson(profileId: String, personId: String?) = withContext(Dispatchers.IO) {
        val current = profileDao.getById(profileId) ?: return@withContext
        profileDao.update(current.copy(rootPersonId = personId))
    }

    /**
     * Deletes a UserProfile safely and deletes its WorkspaceEntity (plus orphaned avatar files)
     * ONLY when zero other profiles reference that workspaceId.
     */
    suspend fun deleteProfile(profileId: String) = withContext(Dispatchers.IO) {
        val avatarsToCheck = mutableListOf<String>()
        var deletedWorkspace = false

        db.withTransaction {
            val target = profileDao.getById(profileId) ?: return@withTransaction
            target.avatarPath?.let { avatarsToCheck.add(it) }
            val workspaceId = target.workspaceId
            profileDao.deleteById(profileId)

            val remaining = profileDao.countByWorkspaceId(workspaceId)
            if (remaining == 0) {
                avatarsToCheck.addAll(nodeDao.getAvatarPathsByWorkspace(workspaceId))
                workspaceDao.deleteById(workspaceId)
                deletedWorkspace = true
            }
        }

        lockoutTracker.clear(profileId)
        prefs.edit()
            .remove("lock_attempts_$profileId")
            .remove("lock_until_$profileId")
            .apply()

        for (path in avatarsToCheck.distinct()) {
            avatarStorage.evict(path)
            if (deletedWorkspace || !isAvatarReferenced(path)) {
                deleteAvatarIfUnreferenced(path)
            }
        }
    }

    suspend fun upsertPersonNode(node: PersonNode, setAsRootForProfileId: String? = null) =
        withContext(Dispatchers.IO) {
            val previous = nodeDao.getById(node.id)
            val now = System.currentTimeMillis()
            db.withTransaction {
                nodeDao.upsert(node.copy(updatedAt = now).toEntity())
                workspaceDao.touch(node.workspaceId, now)
                if (setAsRootForProfileId != null) {
                    val profile = profileDao.getById(setAsRootForProfileId)
                    if (profile != null) {
                        profileDao.update(profile.copy(rootPersonId = node.id))
                    }
                }
            }
            if (previous?.avatarPath != null && previous.avatarPath != node.avatarPath) {
                avatarStorage.evict(previous.avatarPath)
                deleteAvatarIfUnreferenced(previous.avatarPath)
            } else if (node.avatarPath != null) {
                avatarStorage.evict(node.avatarPath)
            }
        }

    /**
     * Safe person deletion transaction: clears any profile rootPersonId pointing to this node,
     * deletes the node (cascading edges), and removes its avatar file on IO if unreferenced.
     */
    suspend fun deletePersonNode(personId: String) = withContext(Dispatchers.IO) {
        var oldAvatarPath: String? = null
        db.withTransaction {
            val existing = nodeDao.getById(personId) ?: return@withTransaction
            oldAvatarPath = existing.avatarPath
            profileDao.clearRootPerson(personId)
            nodeDao.deleteById(personId)
            workspaceDao.touch(existing.workspaceId, System.currentTimeMillis())
        }
        oldAvatarPath?.let { path ->
            avatarStorage.evict(path)
            deleteAvatarIfUnreferenced(path)
        }
    }

    suspend fun addRelationEdge(edge: RelationEdge): ValidationResult = withContext(Dispatchers.IO) {
        val result = db.withTransaction {
            val existing = edgeDao.getByWorkspace(edge.workspaceId).map { it.toDomain() }
            val validation = RelationValidator.validate(existing, edge)
            if (validation is ValidationResult.Valid) {
                edgeDao.upsert(validation.normalizedEdge.toEntity())
                workspaceDao.touch(edge.workspaceId, System.currentTimeMillis())
            }
            validation
        }
        result
    }

    suspend fun addPersonAndLink(
        newPerson: PersonNode,
        anchorPersonId: String,
        relationType: RelationType,
        anchorIsSource: Boolean,
        customForwardLabel: String,
        customInverseLabel: String,
        contextNote: String
    ): ValidationResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val (sourceId, targetId) = if (anchorIsSource) {
            anchorPersonId to newPerson.id
        } else {
            newPerson.id to anchorPersonId
        }
        val candidate = RelationEdge(
            id = UUID.randomUUID().toString(),
            workspaceId = newPerson.workspaceId,
            sourceId = sourceId,
            targetId = targetId,
            type = relationType,
            customForwardLabel = customForwardLabel,
            customInverseLabel = customInverseLabel,
            contextNote = contextNote,
            createdAt = now
        )
        db.withTransaction {
            nodeDao.upsert(newPerson.copy(updatedAt = now).toEntity())
            val existing = edgeDao.getByWorkspace(newPerson.workspaceId).map { it.toDomain() }
            val validation = RelationValidator.validate(existing, candidate)
            if (validation is ValidationResult.Valid) {
                edgeDao.upsert(validation.normalizedEdge.toEntity())
                workspaceDao.touch(newPerson.workspaceId, now)
            } else {
                // Roll back inserted node if edge validation fails
                nodeDao.deleteById(newPerson.id)
            }
            validation
        }
    }

    suspend fun deleteRelationEdge(edgeId: String) = withContext(Dispatchers.IO) {
        edgeDao.deleteById(edgeId)
    }

    suspend fun mergeNodes(workspaceId: String, keepId: String, absorbId: String): NodeMergePlan? =
        withContext(Dispatchers.IO) {
            var oldAbsorbAvatar: String? = null
            val plan = db.withTransaction {
                val keepEntity = nodeDao.getById(keepId) ?: return@withTransaction null
                val absorbEntity = nodeDao.getById(absorbId) ?: return@withTransaction null
                oldAbsorbAvatar = absorbEntity.avatarPath
                val existingEdges = edgeDao.getByWorkspace(workspaceId).map { it.toDomain() }
                val mergePlan = MergeAndTransferEngine.planNodeMerge(
                    keepNode = keepEntity.toDomain(),
                    absorbNode = absorbEntity.toDomain(),
                    existingEdges = existingEdges
                )
                nodeDao.upsert(mergePlan.mergedNode.toEntity())
                for (edgeId in mergePlan.edgesToDelete) {
                    edgeDao.deleteById(edgeId)
                }
                if (mergePlan.edgesToInsert.isNotEmpty()) {
                    edgeDao.upsertAll(mergePlan.edgesToInsert.map { it.toEntity() })
                }
                profileDao.remapRootPerson(oldRootId = absorbId, newRootId = keepId)
                nodeDao.deleteById(absorbId)
                workspaceDao.touch(workspaceId, System.currentTimeMillis())
                mergePlan
            }
            oldAbsorbAvatar?.let { path ->
                avatarStorage.evict(path)
                deleteAvatarIfUnreferenced(path)
            }
            plan
        }

    suspend fun exportWorkspaceToUri(
        uri: Uri,
        workspaceId: String,
        workspaceName: String,
        rootPersonId: String?,
        branchRootId: String?,
        branchMaxDepth: Int?,
        password: String?
    ): Result<WorkspaceTransferPayload> = withContext(Dispatchers.IO) {
        try {
            val nodes = nodeDao.getByWorkspace(workspaceId).map { it.toDomain() }
            val edges = edgeDao.getByWorkspace(workspaceId).map { it.toDomain() }
            val payload = MergeAndTransferEngine.buildExportPayload(
                workspaceName = workspaceName,
                nodes = nodes,
                edges = edges,
                rootPersonId = rootPersonId,
                branchRootId = branchRootId,
                branchMaxDepth = branchMaxDepth
            )
            val jsonText = MergeAndTransferEngine.encodeToJson(payload, password?.takeIf { it.isNotEmpty() })
            val outputStream = appContext.contentResolver.openOutputStream(uri)
                ?: return@withContext Result.failure(IllegalStateException("Unable to open destination file."))
            outputStream.use { stream ->
                stream.write(jsonText.toByteArray(Charsets.UTF_8))
                stream.flush()
            }
            Result.success(payload)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun readImportEnvelope(uri: Uri): Result<TransferEnvelope> = withContext(Dispatchers.IO) {
        try {
            val inputStream = appContext.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(IllegalStateException("Unable to open selected file."))
            val bytes = inputStream.use { MergeAndTransferEngine.readBytesWithLimit(it) }
            MergeAndTransferEngine.parseEnvelope(bytes)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun buildImportPreview(
        workspaceId: String,
        envelope: TransferEnvelope,
        password: String?
    ): Result<MergePreviewPlan> = withContext(Dispatchers.IO) {
        val payload = MergeAndTransferEngine.decodePayload(envelope, password).getOrElse {
            return@withContext Result.failure(it)
        }
        val existingNodes = nodeDao.getByWorkspace(workspaceId).map { it.toDomain() }
        val existingEdges = edgeDao.getByWorkspace(workspaceId).map { it.toDomain() }
        val preview = MergeAndTransferEngine.buildMergePreview(existingNodes, existingEdges, payload)
        Result.success(preview)
    }

    suspend fun commitImport(
        workspaceId: String,
        preview: MergePreviewPlan,
        resolutions: Map<String, ConflictResolution>
    ): ImportCommitSummary = withContext(Dispatchers.IO) {
        db.withTransaction {
            val existingNodes = nodeDao.getByWorkspace(workspaceId).map { it.toDomain() }
            val existingEdges = edgeDao.getByWorkspace(workspaceId).map { it.toDomain() }
            val plan = MergeAndTransferEngine.planImportCommit(
                targetWorkspaceId = workspaceId,
                existingNodes = existingNodes,
                existingEdges = existingEdges,
                preview = preview,
                resolutions = resolutions
            )
            if (plan.nodesToInsert.isNotEmpty()) {
                nodeDao.upsertAll(plan.nodesToInsert.map { it.toEntity() })
            }
            if (plan.nodesToUpdate.isNotEmpty()) {
                nodeDao.upsertAll(plan.nodesToUpdate.map { it.toEntity() })
            }
            if (plan.edgesToInsert.isNotEmpty()) {
                edgeDao.upsertAll(plan.edgesToInsert.map { it.toEntity() })
            }
            workspaceDao.touch(workspaceId, System.currentTimeMillis())
            plan.summary
        }
    }

    private suspend fun isAvatarReferenced(path: String): Boolean {
        return nodeDao.countByAvatarPath(path) > 0 || profileDao.countByAvatarPath(path) > 0
    }

    private suspend fun deleteAvatarIfUnreferenced(path: String) {
        if (!isAvatarReferenced(path)) {
            avatarStorage.deleteFileSafely(path)
        }
    }

    private fun WorkspaceEntity.toDomain() = Workspace(
        id = id,
        name = name,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun UserProfileEntity.toDomain() = UserProfile(
        id = id,
        displayName = displayName,
        avatarPath = avatarPath,
        avatarColorHex = avatarColorHex,
        workspaceId = workspaceId,
        rootPersonId = rootPersonId,
        pinHash = pinHash,
        pinSalt = pinSalt,
        biometricEnabled = biometricEnabled,
        privacyFlagSecure = privacyFlagSecure,
        createdAt = createdAt
    )

    private fun UserProfile.toEntity() = UserProfileEntity(
        id = id,
        displayName = displayName,
        avatarPath = avatarPath,
        avatarColorHex = avatarColorHex,
        workspaceId = workspaceId,
        rootPersonId = rootPersonId,
        pinHash = pinHash,
        pinSalt = pinSalt,
        biometricEnabled = biometricEnabled,
        privacyFlagSecure = privacyFlagSecure,
        createdAt = createdAt
    )

    private fun PersonNodeEntity.toDomain() = PersonNode(
        id = id,
        workspaceId = workspaceId,
        fullName = fullName,
        nickname = nickname,
        gender = Gender.fromString(gender),
        birthYear = birthYear,
        birthDateText = birthDateText,
        phone = phone,
        location = location,
        socialLink = socialLink,
        notes = notes,
        avatarPath = avatarPath,
        circleTags = decodeTags(circleTags),
        isPlaceholder = isPlaceholder,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun PersonNode.toEntity() = PersonNodeEntity(
        id = id,
        workspaceId = workspaceId,
        fullName = fullName,
        nickname = nickname,
        gender = gender.name,
        birthYear = birthYear,
        birthDateText = birthDateText,
        phone = phone,
        location = location,
        socialLink = socialLink,
        notes = notes,
        avatarPath = avatarPath,
        circleTags = encodeTags(circleTags),
        isPlaceholder = isPlaceholder,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun RelationEdgeEntity.toDomain() = RelationEdge(
        id = id,
        workspaceId = workspaceId,
        sourceId = sourceId,
        targetId = targetId,
        type = RelationType.fromString(type),
        customForwardLabel = customForwardLabel,
        customInverseLabel = customInverseLabel,
        contextNote = contextNote,
        createdAt = createdAt
    )

    private fun RelationEdge.toEntity() = RelationEdgeEntity(
        id = id,
        workspaceId = workspaceId,
        sourceId = sourceId,
        targetId = targetId,
        type = type.name,
        customForwardLabel = customForwardLabel,
        customInverseLabel = customInverseLabel,
        contextNote = contextNote,
        createdAt = createdAt
    )

    private fun encodeTags(tags: List<String>): String {
        val cleaned = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        return TransferJson.json.encodeToString(cleaned)
    }

    private fun decodeTags(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return try {
            TransferJson.json.decodeFromString<List<String>>(raw)
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        private const val KEY_ACTIVE_PROFILE_ID = "active_profile_id"
        private const val KEY_CUSTOM_TAGS = "custom_circle_tags"
    }
}
