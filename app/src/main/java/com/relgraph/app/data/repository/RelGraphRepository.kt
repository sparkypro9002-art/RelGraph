package com.relgraph.app.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.SystemClock
import androidx.room.withTransaction
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import com.relgraph.app.data.db.CreationBatchEntity
import com.relgraph.app.data.db.DismissedPredictionEntity
import com.relgraph.app.data.db.PersonNodeEntity
import com.relgraph.app.data.db.RelGraphDatabase
import com.relgraph.app.data.db.RelationEdgeEntity
import com.relgraph.app.data.db.UserProfileEntity
import com.relgraph.app.data.db.WorkspaceEntity
import com.relgraph.app.data.storage.AvatarStorage
import com.relgraph.app.domain.family.FamilyPlanPreview
import com.relgraph.app.domain.graph.RelationValidator
import com.relgraph.app.domain.graph.ValidationResult
import com.relgraph.app.domain.inference.PredictedRelation
import com.relgraph.app.domain.inference.RelationInferenceEngine
import com.relgraph.app.domain.model.CreationBatch
import com.relgraph.app.domain.model.DEFAULT_CIRCLE_TAGS
import com.relgraph.app.domain.model.DismissedPrediction
import com.relgraph.app.domain.model.Gender
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import com.relgraph.app.domain.model.UserProfile
import com.relgraph.app.domain.model.Workspace
import com.relgraph.app.domain.search.RelationSearchEngine
import com.relgraph.app.domain.search.RelationTypeItem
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
    private val lockoutTracker = PinLockoutTracker(clockMs = { monotonicNowMs() })
    private val writeMutex = Mutex()

    private val workspaceDao = db.workspaceDao()
    private val profileDao = db.userProfileDao()
    private val nodeDao = db.personNodeDao()
    private val edgeDao = db.relationEdgeDao()
    private val dismissedDao = db.dismissedPredictionDao()
    private val batchDao = db.creationBatchDao()

    fun observeWorkspaces(): Flow<List<Workspace>> =
        workspaceDao.observeAll().distinctUntilChanged().map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.IO)

    fun observeProfiles(): Flow<List<UserProfile>> =
        profileDao.observeAll().distinctUntilChanged().map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.IO)

    fun observeWorkspaceNodeCounts(): Flow<Map<String, Int>> =
        nodeDao.observeNodeCounts()
            .distinctUntilChanged()
            .map { rows -> rows.associate { it.workspaceId to it.nodeCount } }
            .flowOn(Dispatchers.IO)

    fun observeNodes(workspaceId: String): Flow<List<PersonNode>> =
        nodeDao.observeByWorkspace(workspaceId)
            .distinctUntilChanged()
            .map { list -> list.map { it.toDomain() } }
            .flowOn(Dispatchers.IO)

    fun observeEdges(workspaceId: String): Flow<List<RelationEdge>> =
        edgeDao.observeByWorkspace(workspaceId)
            .distinctUntilChanged()
            .map { list -> list.map { it.toDomain() } }
            .flowOn(Dispatchers.IO)

    fun observeDismissedPredictionKeys(profileId: String): Flow<Set<String>> =
        dismissedDao.observeKeysByProfile(profileId)
            .distinctUntilChanged()
            .map { it.toSet() }
            .flowOn(Dispatchers.IO)

    fun observeCreationBatches(profileId: String): Flow<List<CreationBatch>> =
        batchDao.observeByProfile(profileId)
            .distinctUntilChanged()
            .map { list -> list.map { it.toDomain() } }
            .flowOn(Dispatchers.IO)

    suspend fun dismissPrediction(profileId: String, canonicalKey: String) = withContext(Dispatchers.IO) {
        dismissedDao.upsert(
            DismissedPredictionEntity(
                profileId = profileId,
                canonicalKey = canonicalKey,
                createdAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun acceptPredictions(
        workspaceId: String,
        predictions: List<PredictedRelation>,
        overrideEdges: Map<String, RelationEdge> = emptyMap()
    ): Int = withContext(Dispatchers.IO) {
        if (predictions.isEmpty()) return@withContext 0
        writeMutex.withLock {
            val now = System.currentTimeMillis()
            db.withTransaction {
                val existing = edgeDao.getByWorkspace(workspaceId).map { it.toDomain() }.toMutableList()
                val toInsert = mutableListOf<RelationEdgeEntity>()
                for (pred in predictions) {
                    val baseEdge = overrideEdges[pred.canonicalKey] ?: RelationInferenceEngine.toRelationEdge(
                        workspaceId = workspaceId,
                        prediction = pred,
                        edgeId = UUID.randomUUID().toString(),
                        origin = RelationEdge.ORIGIN_INFERRED_ACCEPTED,
                        nowMs = now
                    )
                    val tagged = baseEdge.copy(origin = RelationEdge.ORIGIN_INFERRED_ACCEPTED, batchId = null)
                    val validation = RelationValidator.validate(existing, tagged)
                    if (validation is ValidationResult.Valid) {
                        existing.add(validation.normalizedEdge)
                        toInsert.add(validation.normalizedEdge.toEntity())
                    }
                }
                if (toInsert.isNotEmpty()) {
                    edgeDao.upsertAll(toInsert)
                    workspaceDao.touch(workspaceId, now)
                }
                toInsert.size
            }
        }
    }

    suspend fun commitFamilyBatch(
        profileId: String,
        workspaceId: String,
        preview: FamilyPlanPreview
    ): CreationBatch = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            val now = System.currentTimeMillis()
            val batchId = UUID.randomUUID().toString()
            val stampedNodes = preview.nodesToCreate.map { it.copy(batchId = batchId, updatedAt = now) }
            val stampedEdges = preview.edgesToCreate.map { it.copy(batchId = batchId, origin = RelationEdge.ORIGIN_MANUAL) }

            val batch = CreationBatch(
                batchId = batchId,
                profileId = profileId,
                label = preview.label,
                createdNodeIds = stampedNodes.map { it.id },
                createdEdgeIds = stampedEdges.map { it.id },
                createdAt = now
            )

            db.withTransaction {
                if (stampedNodes.isNotEmpty()) {
                    nodeDao.upsertAll(stampedNodes.map { it.toEntity() })
                }
                if (stampedEdges.isNotEmpty()) {
                    val existing = edgeDao.getByWorkspace(workspaceId).map { it.toDomain() }.toMutableList()
                    val validEntities = mutableListOf<RelationEdgeEntity>()
                    for (edge in stampedEdges) {
                        val result = RelationValidator.validate(existing, edge)
                        if (result is ValidationResult.Valid) {
                            existing.add(result.normalizedEdge)
                            validEntities.add(result.normalizedEdge.toEntity())
                        }
                    }
                    if (validEntities.isNotEmpty()) {
                        edgeDao.upsertAll(validEntities)
                    }
                }
                batchDao.upsert(batch.toEntity())
                workspaceDao.touch(workspaceId, now)
            }
            batch
        }
    }

    /**
     * Undo a saved family/quick-paste batch safely inside a transaction:
     * deletes ONLY nodes and edges whose IDs belong to that batch AND still match its batchId,
     * leaving pre-existing reused nodes and manually added/edited links untouched.
     */
    suspend fun undoBatch(batchId: String): Pair<Int, Int>? = withContext(Dispatchers.IO) {
        val avatarsToCheck = mutableListOf<String>()
        val result = writeMutex.withLock {
            db.withTransaction {
                val entity = batchDao.getById(batchId) ?: return@withTransaction null
                val batch = entity.toDomain()
                var removedEdges = 0
                var removedNodes = 0

                // Single profile lookup (eliminated duplicate getById query inside transaction)
                val workspaceId = profileDao.getById(batch.profileId)?.workspaceId ?: return@withTransaction null

                val existingEdgesById = edgeDao.getByWorkspace(workspaceId).associateBy { it.id }
                val safeEdgeIds = batch.createdEdgeIds.filter { id ->
                    existingEdgesById[id]?.batchId == batchId
                }
                if (safeEdgeIds.isNotEmpty()) {
                    edgeDao.deleteByIds(safeEdgeIds)
                    removedEdges = safeEdgeIds.size
                }

                val existingNodesById = nodeDao.getByWorkspace(workspaceId).associateBy { it.id }
                val safeNodeIds = batch.createdNodeIds.filter { id ->
                    existingNodesById[id]?.batchId == batchId
                }
                for (nodeId in safeNodeIds) {
                    existingNodesById[nodeId]?.avatarPath?.let { avatarsToCheck.add(it) }
                    profileDao.clearRootPerson(nodeId)
                }
                if (safeNodeIds.isNotEmpty()) {
                    nodeDao.deleteByIds(safeNodeIds)
                    removedNodes = safeNodeIds.size
                }
                workspaceDao.touch(workspaceId, System.currentTimeMillis())

                batchDao.deleteById(batchId)
                removedNodes to removedEdges
            }
        }

        for (path in avatarsToCheck.distinct()) {
            avatarStorage.evict(path)
            deleteAvatarIfUnreferenced(path)
        }
        result
    }

    // Custom Relation Types Catalog & Per-Profile Recents & Auto-Accept Pref
    fun getCustomRelationTypes(): List<RelationTypeItem> {
        val raw = prefs.getString(KEY_CUSTOM_RELATION_TYPES, null) ?: return emptyList()
        return try {
            val dtos = TransferJson.json.decodeFromString<List<CustomRelationTypePrefDto>>(raw)
            dtos.map {
                RelationTypeItem(
                    id = it.id,
                    forwardLabel = it.forwardLabel,
                    inverseLabel = it.inverseLabel,
                    category = it.category,
                    isSymmetric = it.isSymmetric,
                    baseType = RelationType.CUSTOM,
                    isBuiltIn = false
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getAllRelationTypes(): List<RelationTypeItem> {
        return RelationSearchEngine.builtInCatalog + getCustomRelationTypes()
    }

    fun saveCustomRelationType(item: RelationTypeItem): List<RelationTypeItem> {
        val existing = getCustomRelationTypes().filterNot {
            it.id == item.id ||
                (it.forwardLabel.equals(item.forwardLabel, true) && it.inverseLabel.equals(item.inverseLabel, true))
        }
        val updated = existing + item.copy(isBuiltIn = false, baseType = RelationType.CUSTOM)
        val dtos = updated.map {
            CustomRelationTypePrefDto(it.id, it.forwardLabel, it.inverseLabel, it.category, it.isSymmetric)
        }
        prefs.edit().putString(KEY_CUSTOM_RELATION_TYPES, TransferJson.json.encodeToString(dtos)).apply()
        return RelationSearchEngine.builtInCatalog + updated
    }

    fun deleteCustomRelationType(id: String): List<RelationTypeItem> {
        val updated = getCustomRelationTypes().filterNot { it.id == id }
        val dtos = updated.map {
            CustomRelationTypePrefDto(it.id, it.forwardLabel, it.inverseLabel, it.category, it.isSymmetric)
        }
        prefs.edit().putString(KEY_CUSTOM_RELATION_TYPES, TransferJson.json.encodeToString(dtos)).apply()
        return RelationSearchEngine.builtInCatalog + updated
    }

    fun getRecentRelationIds(profileId: String): List<String> {
        val raw = prefs.getString("recent_rel_ids_$profileId", null) ?: return emptyList()
        return try {
            TransferJson.json.decodeFromString<List<String>>(raw).take(MAX_RECENT_RELATIONS)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun recordRecentRelationId(profileId: String, relationTypeId: String): List<String> {
        val next = (listOf(relationTypeId) + getRecentRelationIds(profileId))
            .distinct()
            .take(MAX_RECENT_RELATIONS)
        prefs.edit().putString("recent_rel_ids_$profileId", TransferJson.json.encodeToString(next)).apply()
        return next
    }

    fun getAutoAcceptHighInferred(profileId: String): Boolean {
        return prefs.getBoolean("auto_accept_high_$profileId", false)
    }

    fun setAutoAcceptHighInferred(profileId: String, enabled: Boolean) {
        prefs.edit().putBoolean("auto_accept_high_$profileId", enabled).apply()
    }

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

    fun monotonicNowMs(): Long = SystemClock.elapsedRealtime()

    fun getLowPowerGraphMode(): Boolean = prefs.getBoolean(KEY_LOW_POWER_GRAPH_MODE, false)

    fun setLowPowerGraphMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LOW_POWER_GRAPH_MODE, enabled).apply()
    }

    // Lockout persistence using monotonic elapsedRealtime() with reboot-safe reset
    fun getLockoutSnapshot(profileId: String): PinLockoutSnapshot {
        val keyAttempts = "lock_attempts_$profileId"
        val keyUntil = "lock_until_$profileId"
        val nowElapsed = monotonicNowMs()
        val storedUntil = prefs.getLong(keyUntil, 0L)
        // If elapsedRealtime wrapped/reset due to device reboot, clear stale future deadline safely
        val safeUntil = if (storedUntil > nowElapsed + PinSecurity.LOCKOUT_DURATION_MS + 5_000L) {
            0L
        } else {
            storedUntil
        }
        val saved = PinLockoutSnapshot(
            failedAttempts = if (safeUntil == 0L && storedUntil > 0L) 0 else prefs.getInt(keyAttempts, 0),
            lockoutUntilMs = safeUntil
        )
        lockoutTracker.restore(profileId, saved)
        val refreshed = lockoutTracker.getSnapshot(profileId)
        if (refreshed.failedAttempts != prefs.getInt(keyAttempts, 0) || refreshed.lockoutUntilMs != storedUntil) {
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
                // Remap dismissed prediction canonical keys referencing absorbId to keepId
                val allProfiles = profileDao.getByWorkspaceId(workspaceId)
                for (profile in allProfiles) {
                    val dismissed = dismissedDao.getByProfile(profile.id)
                    for (item in dismissed) {
                        val tokens = item.canonicalKey.split(":")
                        if (absorbId in tokens) {
                            val remapped = tokens.joinToString(":") { if (it == absorbId) keepId else it }
                            dismissedDao.deleteKey(profile.id, item.canonicalKey)
                            dismissedDao.upsert(item.copy(canonicalKey = remapped))
                        }
                    }
                }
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
        profileId: String?,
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
            val dismissed = if (profileId != null && branchRootId == null) {
                dismissedDao.getByProfile(profileId).map {
                    DismissedPrediction(it.profileId, it.canonicalKey, it.createdAt)
                }
            } else {
                emptyList()
            }
            val batches = if (profileId != null && branchRootId == null) {
                batchDao.getByProfile(profileId).map { it.toDomain() }
            } else {
                emptyList()
            }
            val payload = MergeAndTransferEngine.buildExportPayload(
                workspaceName = workspaceName,
                nodes = nodes,
                edges = edges,
                rootPersonId = rootPersonId,
                branchRootId = branchRootId,
                branchMaxDepth = branchMaxDepth,
                dismissedPredictions = dismissed,
                creationBatches = batches
            )
            val jsonText = MergeAndTransferEngine.encodeToJson(payload, password?.takeIf { it.isNotEmpty() })
            val outputStream = appContext.contentResolver.openOutputStream(uri)
                ?: return@withContext Result.failure(IllegalStateException("Unable to open destination file."))
            BufferedOutputStream(outputStream).use { stream ->
                stream.write(jsonText.toByteArray(Charsets.UTF_8))
                stream.flush()
            }
            Result.success(payload)
        } catch (_: SecurityException) {
            Result.failure(IllegalStateException("File permission was revoked. Please choose a save location again."))
        } catch (e: IOException) {
            Result.failure(IllegalStateException("Could not write file (storage full or unavailable): ${e.message ?: "I/O error"}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun readImportEnvelope(uri: Uri): Result<TransferEnvelope> = withContext(Dispatchers.IO) {
        try {
            val inputStream = appContext.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(IllegalStateException("Unable to open selected file."))
            val bytes = BufferedInputStream(inputStream).use { MergeAndTransferEngine.readBytesWithLimit(it) }
            MergeAndTransferEngine.parseEnvelope(bytes)
        } catch (_: SecurityException) {
            Result.failure(IllegalStateException("File permission was revoked. Please select the file again."))
        } catch (e: IOException) {
            Result.failure(IllegalStateException("Could not read selected file: ${e.message ?: "I/O error"}"))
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
        profileId: String?,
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
            if (profileId != null && preview.payload.dismissedPredictions.isNotEmpty()) {
                dismissedDao.insertAll(
                    preview.payload.dismissedPredictions.map {
                        DismissedPredictionEntity(
                            profileId = profileId,
                            canonicalKey = it.canonicalKey,
                            createdAt = if (it.createdAt > 0L) it.createdAt else System.currentTimeMillis()
                        )
                    }
                )
            }
            if (profileId != null && preview.payload.creationBatches.isNotEmpty()) {
                batchDao.insertAll(
                    preview.payload.creationBatches.map {
                        CreationBatchEntity(
                            batchId = it.batchId,
                            profileId = profileId,
                            label = it.label,
                            createdNodeIdsJson = encodeStrings(it.createdNodeIds),
                            createdEdgeIdsJson = encodeStrings(it.createdEdgeIds),
                            createdAt = if (it.createdAt > 0L) it.createdAt else System.currentTimeMillis()
                        )
                    }
                )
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
        batchId = batchId,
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
        batchId = batchId,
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
        origin = origin,
        batchId = batchId,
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
        origin = origin,
        batchId = batchId,
        createdAt = createdAt
    )

    private fun CreationBatchEntity.toDomain() = CreationBatch(
        batchId = batchId,
        profileId = profileId,
        label = label,
        createdNodeIds = decodeStrings(createdNodeIdsJson),
        createdEdgeIds = decodeStrings(createdEdgeIdsJson),
        createdAt = createdAt
    )

    private fun CreationBatch.toEntity() = CreationBatchEntity(
        batchId = batchId,
        profileId = profileId,
        label = label,
        createdNodeIdsJson = encodeStrings(createdNodeIds),
        createdEdgeIdsJson = encodeStrings(createdEdgeIds),
        createdAt = createdAt
    )

    private fun encodeStrings(items: List<String>): String {
        return TransferJson.json.encodeToString(items)
    }

    private fun decodeStrings(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return try {
            TransferJson.json.decodeFromString<List<String>>(raw)
        } catch (_: Exception) {
            emptyList()
        }
    }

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
        private const val KEY_CUSTOM_RELATION_TYPES = "custom_relation_types"
        private const val KEY_LOW_POWER_GRAPH_MODE = "low_power_graph_mode"
        private const val MAX_RECENT_RELATIONS = 8
    }
}

@kotlinx.serialization.Serializable
private data class CustomRelationTypePrefDto(
    val id: String,
    val forwardLabel: String,
    val inverseLabel: String,
    val category: String,
    val isSymmetric: Boolean
)
