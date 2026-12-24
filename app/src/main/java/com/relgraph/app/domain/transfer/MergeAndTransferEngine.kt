package com.relgraph.app.domain.transfer

import com.relgraph.app.domain.graph.PathAndKinshipEngine
import com.relgraph.app.domain.graph.RelationValidator
import com.relgraph.app.domain.graph.ValidationResult
import com.relgraph.app.domain.model.CreationBatch
import com.relgraph.app.domain.model.DismissedPrediction
import com.relgraph.app.domain.model.Gender
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import com.relgraph.app.domain.security.CryptoEngine
import com.relgraph.app.domain.security.EncryptedBlob
import kotlinx.serialization.SerializationException
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID

enum class ConflictReason(val label: String) {
    EXACT_UUID("Same ID"),
    NAME_AND_BIRTH_YEAR("Same Name & Birth Year"),
    PHONE_MATCH("Same Phone Number")
}

enum class ConflictResolution(val label: String) {
    MERGE_EXISTING("Merge"),
    IMPORT_AS_NEW("Keep Separate"),
    SKIP("Skip")
}

data class NodeConflict(
    val incomingNode: PersonTransferDto,
    val existingNode: PersonNode,
    val reason: ConflictReason
)

data class MergePreviewPlan(
    val payload: WorkspaceTransferPayload,
    val newNodes: List<PersonTransferDto>,
    val conflicts: List<NodeConflict>,
    val totalIncomingEdges: Int,
    val estimatedNewEdges: Int
)

data class NodeMergePlan(
    val mergedNode: PersonNode,
    val absorbNodeId: String,
    val edgesToDelete: List<String>,
    val edgesToInsert: List<RelationEdge>,
    val droppedSelfLoops: Int,
    val droppedDuplicates: Int,
    val droppedCycles: Int
)

data class ImportCommitSummary(
    val addedNodes: Int,
    val mergedNodes: Int,
    val skippedNodes: Int,
    val addedEdges: Int,
    val skippedDanglingEdges: Int,
    val skippedDuplicateOrSelfEdges: Int,
    val skippedCyclicEdges: Int
)

data class ImportCommitPlan(
    val nodesToInsert: List<PersonNode>,
    val nodesToUpdate: List<PersonNode>,
    val edgesToInsert: List<RelationEdge>,
    val summary: ImportCommitSummary
)

class ImportSizeLimitException(message: String) : Exception(message)

class InvalidTransferFileException(message: String, cause: Throwable? = null) : Exception(message, cause)

object MergeAndTransferEngine {
    const val MAX_IMPORT_BYTES = 15 * 1024 * 1024 // 15 MB strict limit
    private const val STREAM_BUFFER_SIZE = 64 * 1024
    private const val EXPORT_EXTENSION = ".relgraph.json"

    fun sanitizeExportFileName(rawName: String): String {
        var cleaned = rawName
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()

        // Strip trailing .relgraph.json or .json repeatedly so we never produce .relgraph.json.json
        var stripping = true
        while (stripping && cleaned.isNotEmpty()) {
            val lower = cleaned.lowercase()
            stripping = when {
                lower.endsWith(".relgraph.json") -> {
                    cleaned = cleaned.dropLast(".relgraph.json".length).trim()
                    true
                }
                lower.endsWith(".json") -> {
                    cleaned = cleaned.dropLast(".json".length).trim()
                    true
                }
                lower.endsWith(".relgraph") -> {
                    cleaned = cleaned.dropLast(".relgraph".length).trim()
                    true
                }
                else -> false
            }
        }

        val safeBase = cleaned
            .trim('.')
            .trim()
            .replace(Regex("\\s+"), "-")
            .take(64)
            .ifBlank { "relgraph-export" }

        return "$safeBase$EXPORT_EXTENSION"
    }

    fun readBytesWithLimit(inputStream: InputStream, maxBytes: Int = MAX_IMPORT_BYTES): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(STREAM_BUFFER_SIZE)
        var total = 0
        while (true) {
            val read = inputStream.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                val limitMb = maxBytes / (1024 * 1024)
                throw ImportSizeLimitException("Import file exceeds the ${limitMb} MB safety limit.")
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    fun buildExportPayload(
        workspaceName: String,
        nodes: List<PersonNode>,
        edges: List<RelationEdge>,
        rootPersonId: String? = null,
        branchRootId: String? = null,
        branchMaxDepth: Int? = null,
        dismissedPredictions: List<DismissedPrediction> = emptyList(),
        creationBatches: List<CreationBatch> = emptyList(),
        exportedAt: Long = System.currentTimeMillis()
    ): WorkspaceTransferPayload {
        val subset = if (branchRootId != null && branchMaxDepth != null) {
            PathAndKinshipEngine.computeEgoSubgraph(
                nodes = nodes,
                edges = edges,
                centerId = branchRootId,
                maxDepth = branchMaxDepth
            )
        } else {
            val nodeIds = nodes.mapTo(mutableSetOf()) { it.id }
            com.relgraph.app.domain.graph.SubgraphResult(
                nodes = nodes,
                edges = edges.filter { it.sourceId in nodeIds && it.targetId in nodeIds }
            )
        }

        val nodeDtos = subset.nodes.map { node ->
            PersonTransferDto(
                id = node.id,
                fullName = node.fullName,
                nickname = node.nickname,
                gender = node.gender.name,
                birthYear = node.birthYear,
                birthDateText = node.birthDateText,
                phone = node.phone,
                location = node.location,
                socialLink = node.socialLink,
                notes = node.notes,
                circleTags = node.circleTags,
                isPlaceholder = node.isPlaceholder,
                batchId = node.batchId,
                createdAt = node.createdAt,
                updatedAt = node.updatedAt
            )
        }
        val edgeDtos = subset.edges.map { edge ->
            EdgeTransferDto(
                id = edge.id,
                sourceId = edge.sourceId,
                targetId = edge.targetId,
                type = edge.type.name,
                customForwardLabel = edge.customForwardLabel,
                customInverseLabel = edge.customInverseLabel,
                contextNote = edge.contextNote,
                origin = edge.origin,
                batchId = edge.batchId,
                createdAt = edge.createdAt
            )
        }
        val isFullExport = branchRootId == null
        val effectiveRoot = branchRootId ?: rootPersonId
        return WorkspaceTransferPayload(
            schemaVersion = RELGRAPH_SCHEMA_VERSION,
            workspaceName = workspaceName.trim().ifBlank { "RelGraph Workspace" },
            exportedAt = exportedAt,
            rootPersonId = effectiveRoot?.takeIf { id -> nodeDtos.any { it.id == id } },
            nodes = nodeDtos,
            edges = edgeDtos,
            dismissedPredictions = if (isFullExport) {
                dismissedPredictions.map {
                    DismissedPredictionDto(it.profileId, it.canonicalKey, it.createdAt)
                }
            } else {
                emptyList()
            },
            creationBatches = if (isFullExport) {
                creationBatches.map {
                    CreationBatchDto(
                        batchId = it.batchId,
                        profileId = it.profileId,
                        label = it.label,
                        createdNodeIds = it.createdNodeIds,
                        createdEdgeIds = it.createdEdgeIds,
                        createdAt = it.createdAt
                    )
                }
            } else {
                emptyList()
            }
        )
    }

    fun encodeToJson(
        payload: WorkspaceTransferPayload,
        password: String? = null
    ): String {
        val envelope = if (password != null) {
            require(password.isNotBlank()) { "Password cannot be empty when encryption is enabled." }
            val plaintext = TransferJson.json
                .encodeToString(WorkspaceTransferPayload.serializer(), payload)
                .toByteArray(Charsets.UTF_8)
            val encrypted = CryptoEngine.encrypt(plaintext, password)
            TransferEnvelope(
                format = RELGRAPH_FORMAT_ID,
                schemaVersion = RELGRAPH_SCHEMA_VERSION,
                encrypted = true,
                saltBase64 = encrypted.saltBase64,
                ivBase64 = encrypted.ivBase64,
                ciphertextBase64 = encrypted.ciphertextBase64,
                payload = null
            )
        } else {
            TransferEnvelope(
                format = RELGRAPH_FORMAT_ID,
                schemaVersion = RELGRAPH_SCHEMA_VERSION,
                encrypted = false,
                payload = payload
            )
        }
        return TransferJson.json.encodeToString(TransferEnvelope.serializer(), envelope)
    }

    fun parseEnvelope(rawBytes: ByteArray): Result<TransferEnvelope> {
        if (rawBytes.size > MAX_IMPORT_BYTES) {
            return Result.failure(ImportSizeLimitException("Import file exceeds the 15 MB safety limit."))
        }
        if (rawBytes.isEmpty()) {
            return Result.failure(InvalidTransferFileException("The selected file is empty."))
        }
        return try {
            val text = rawBytes.toString(Charsets.UTF_8)
            if (text.isBlank()) {
                return Result.failure(InvalidTransferFileException("The selected file is blank."))
            }
            val envelope = TransferJson.json.decodeFromString(TransferEnvelope.serializer(), text)
            if (envelope.schemaVersion !in 1..RELGRAPH_SCHEMA_VERSION) {
                return Result.failure(
                    InvalidTransferFileException("Unsupported file schema version: ${envelope.schemaVersion}.")
                )
            }
            if (envelope.format.isNotBlank() && envelope.format != RELGRAPH_FORMAT_ID) {
                return Result.failure(
                    InvalidTransferFileException("Unrecognized file format: ${envelope.format}.")
                )
            }
            if (!envelope.encrypted && envelope.payload == null) {
                return Result.failure(InvalidTransferFileException("File is missing graph payload data."))
            }
            if (envelope.encrypted) {
                if (envelope.saltBase64.isNullOrBlank() ||
                    envelope.ivBase64.isNullOrBlank() ||
                    envelope.ciphertextBase64.isNullOrBlank()
                ) {
                    return Result.failure(
                        InvalidTransferFileException("Encrypted file is missing required cryptographic fields.")
                    )
                }
            }
            Result.success(envelope)
        } catch (e: SerializationException) {
            Result.failure(InvalidTransferFileException("Malformed .relgraph.json file.", e))
        } catch (e: IllegalArgumentException) {
            Result.failure(InvalidTransferFileException("Invalid .relgraph.json content.", e))
        }
    }

    fun decodePayload(
        envelope: TransferEnvelope,
        password: String? = null
    ): Result<WorkspaceTransferPayload> {
        if (envelope.schemaVersion !in 1..RELGRAPH_SCHEMA_VERSION) {
            return Result.failure(
                InvalidTransferFileException("Unsupported schema version: ${envelope.schemaVersion}.")
            )
        }
        if (!envelope.encrypted) {
            val payload = envelope.payload
                ?: return Result.failure(InvalidTransferFileException("Unencrypted file has no payload."))
            if (payload.schemaVersion !in 1..RELGRAPH_SCHEMA_VERSION) {
                return Result.failure(
                    InvalidTransferFileException("Unsupported payload schema version: ${payload.schemaVersion}.")
                )
            }
            return Result.success(payload)
        }

        val pwd = password.orEmpty()
        if (pwd.isEmpty()) {
            return Result.failure(InvalidTransferFileException("Password is required to decrypt this file."))
        }
        val blob = EncryptedBlob(
            saltBase64 = envelope.saltBase64.orEmpty(),
            ivBase64 = envelope.ivBase64.orEmpty(),
            ciphertextBase64 = envelope.ciphertextBase64.orEmpty()
        )
        val decrypted = CryptoEngine.decrypt(blob, pwd).getOrElse { err ->
            return Result.failure(err)
        }
        return try {
            val payload = TransferJson.json.decodeFromString(
                WorkspaceTransferPayload.serializer(),
                decrypted.toString(Charsets.UTF_8)
            )
            if (payload.schemaVersion !in 1..RELGRAPH_SCHEMA_VERSION) {
                return Result.failure(
                    InvalidTransferFileException("Unsupported payload schema version: ${payload.schemaVersion}.")
                )
            }
            Result.success(payload)
        } catch (e: SerializationException) {
            Result.failure(InvalidTransferFileException("Decrypted payload is malformed.", e))
        } catch (e: IllegalArgumentException) {
            Result.failure(InvalidTransferFileException("Decrypted payload is invalid.", e))
        }
    }

    fun buildMergePreview(
        existingNodes: List<PersonNode>,
        existingEdges: List<RelationEdge>,
        incomingPayload: WorkspaceTransferPayload
    ): MergePreviewPlan {
        val byId = existingNodes.associateBy { it.id }
        val byNameYear = existingNodes
            .filter { it.birthYear != null && normalizeName(it.fullName).isNotEmpty() }
            .groupBy { normalizeName(it.fullName) to it.birthYear }
        val byPhone = existingNodes
            .mapNotNull { node ->
                val digits = normalizePhoneDigits(node.phone)
                if (digits.length >= 7) digits to node else null
            }
            .groupBy({ it.first }, { it.second })

        val newNodes = mutableListOf<PersonTransferDto>()
        val conflicts = mutableListOf<NodeConflict>()

        for (incoming in incomingPayload.nodes) {
            val exactMatch = byId[incoming.id]
            if (exactMatch != null) {
                conflicts.add(NodeConflict(incoming, exactMatch, ConflictReason.EXACT_UUID))
                continue
            }

            val nameKey = normalizeName(incoming.fullName)
            val year = incoming.birthYear
            val nameYearMatch = if (year != null && nameKey.isNotEmpty()) {
                byNameYear[nameKey to year]?.firstOrNull()
            } else {
                null
            }
            if (nameYearMatch != null) {
                conflicts.add(NodeConflict(incoming, nameYearMatch, ConflictReason.NAME_AND_BIRTH_YEAR))
                continue
            }

            val digits = normalizePhoneDigits(incoming.phone)
            val phoneMatch = if (digits.length >= 7) byPhone[digits]?.firstOrNull() else null
            if (phoneMatch != null) {
                conflicts.add(NodeConflict(incoming, phoneMatch, ConflictReason.PHONE_MATCH))
                continue
            }

            newNodes.add(incoming)
        }

        // Quick estimate of how many incoming edges are not already exact duplicates
        val previewRemap = mutableMapOf<String, String>()
        newNodes.forEach { previewRemap[it.id] = it.id }
        conflicts.forEach { previewRemap[it.incomingNode.id] = it.existingNode.id }
        var estimatedNew = 0
        for (edgeDto in incomingPayload.edges) {
            val s = previewRemap[edgeDto.sourceId] ?: continue
            val t = previewRemap[edgeDto.targetId] ?: continue
            if (s == t) continue
            val candidate = RelationEdge(
                id = edgeDto.id,
                workspaceId = "",
                sourceId = s,
                targetId = t,
                type = RelationType.fromString(edgeDto.type),
                customForwardLabel = edgeDto.customForwardLabel,
                customInverseLabel = edgeDto.customInverseLabel,
                contextNote = edgeDto.contextNote,
                createdAt = edgeDto.createdAt
            )
            if (existingEdges.none { RelationValidator.isDuplicateCanonical(it, candidate) }) {
                estimatedNew++
            }
        }

        return MergePreviewPlan(
            payload = incomingPayload,
            newNodes = newNodes,
            conflicts = conflicts,
            totalIncomingEdges = incomingPayload.edges.size,
            estimatedNewEdges = estimatedNew
        )
    }

    fun planImportCommit(
        targetWorkspaceId: String,
        existingNodes: List<PersonNode>,
        existingEdges: List<RelationEdge>,
        preview: MergePreviewPlan,
        resolutions: Map<String, ConflictResolution>,
        nowMs: Long = System.currentTimeMillis(),
        newIdGenerator: () -> String = { UUID.randomUUID().toString() }
    ): ImportCommitPlan {
        val existingNodeMap = existingNodes.associateBy { it.id }
        val existingEdgeIds = existingEdges.mapTo(mutableSetOf()) { it.id }
        val usedNodeIds = existingNodes.mapTo(mutableSetOf()) { it.id }

        val nodesToInsert = mutableListOf<PersonNode>()
        val nodesToUpdateMap = mutableMapOf<String, PersonNode>()
        val idRemap = mutableMapOf<String, String>()
        val skippedIncomingIds = mutableSetOf<String>()

        var mergedCount = 0
        var skippedCount = 0

        for (incoming in preview.newNodes) {
            val finalId = if (incoming.id.isBlank() || incoming.id in usedNodeIds) {
                newIdGenerator()
            } else {
                incoming.id
            }
            usedNodeIds.add(finalId)
            idRemap[incoming.id] = finalId
            nodesToInsert.add(incoming.toPersonNode(id = finalId, workspaceId = targetWorkspaceId, nowMs = nowMs))
        }

        for (conflict in preview.conflicts) {
            val incoming = conflict.incomingNode
            val decision = resolutions[incoming.id] ?: ConflictResolution.MERGE_EXISTING
            when (decision) {
                ConflictResolution.MERGE_EXISTING -> {
                    val base = nodesToUpdateMap[conflict.existingNode.id] ?: existingNodeMap[conflict.existingNode.id] ?: conflict.existingNode
                    val merged = mergePersonFields(
                        keep = base,
                        other = incoming.toPersonNode(
                            id = conflict.existingNode.id,
                            workspaceId = targetWorkspaceId,
                            nowMs = nowMs
                        ),
                        nowMs = nowMs
                    )
                    nodesToUpdateMap[base.id] = merged
                    idRemap[incoming.id] = base.id
                    mergedCount++
                }

                ConflictResolution.IMPORT_AS_NEW -> {
                    var freshId = newIdGenerator()
                    while (freshId in usedNodeIds) {
                        freshId = newIdGenerator()
                    }
                    usedNodeIds.add(freshId)
                    idRemap[incoming.id] = freshId
                    nodesToInsert.add(
                        incoming.toPersonNode(
                            id = freshId,
                            workspaceId = targetWorkspaceId,
                            nowMs = nowMs
                        )
                    )
                }

                ConflictResolution.SKIP -> {
                    skippedIncomingIds.add(incoming.id)
                    skippedCount++
                }
            }
        }

        val accumulatedEdges = existingEdges.toMutableList()
        val edgesToInsert = mutableListOf<RelationEdge>()
        val usedEdgeIds = existingEdgeIds.toMutableSet()

        var skippedDangling = 0
        var skippedDupOrSelf = 0
        var skippedCyclic = 0

        for (edgeDto in preview.payload.edges) {
            if (edgeDto.sourceId in skippedIncomingIds || edgeDto.targetId in skippedIncomingIds) {
                skippedDangling++
                continue
            }
            val mappedSource = idRemap[edgeDto.sourceId]
            val mappedTarget = idRemap[edgeDto.targetId]
            if (mappedSource == null || mappedTarget == null) {
                skippedDangling++
                continue
            }

            val edgeId = if (edgeDto.id.isBlank() || edgeDto.id in usedEdgeIds) {
                newIdGenerator()
            } else {
                edgeDto.id
            }

            val candidate = RelationEdge(
                id = edgeId,
                workspaceId = targetWorkspaceId,
                sourceId = mappedSource,
                targetId = mappedTarget,
                type = RelationType.fromString(edgeDto.type),
                customForwardLabel = edgeDto.customForwardLabel,
                customInverseLabel = edgeDto.customInverseLabel,
                contextNote = edgeDto.contextNote,
                origin = if (edgeDto.origin == RelationEdge.ORIGIN_INFERRED_ACCEPTED) {
                    RelationEdge.ORIGIN_INFERRED_ACCEPTED
                } else {
                    RelationEdge.ORIGIN_MANUAL
                },
                batchId = edgeDto.batchId,
                createdAt = if (edgeDto.createdAt > 0L) edgeDto.createdAt else nowMs
            )

            when (val result = RelationValidator.validate(accumulatedEdges, candidate)) {
                is ValidationResult.Valid -> {
                    val normalized = result.normalizedEdge
                    usedEdgeIds.add(normalized.id)
                    accumulatedEdges.add(normalized)
                    edgesToInsert.add(normalized)
                }

                is ValidationResult.Invalid -> {
                    if (result.reason.contains("cycle", ignoreCase = true)) {
                        skippedCyclic++
                    } else {
                        skippedDupOrSelf++
                    }
                }
            }
        }

        return ImportCommitPlan(
            nodesToInsert = nodesToInsert,
            nodesToUpdate = nodesToUpdateMap.values.toList(),
            edgesToInsert = edgesToInsert,
            summary = ImportCommitSummary(
                addedNodes = nodesToInsert.size,
                mergedNodes = mergedCount,
                skippedNodes = skippedCount,
                addedEdges = edgesToInsert.size,
                skippedDanglingEdges = skippedDangling,
                skippedDuplicateOrSelfEdges = skippedDupOrSelf,
                skippedCyclicEdges = skippedCyclic
            )
        )
    }

    fun planNodeMerge(
        keepNode: PersonNode,
        absorbNode: PersonNode,
        existingEdges: List<RelationEdge>,
        nowMs: Long = System.currentTimeMillis()
    ): NodeMergePlan {
        require(keepNode.id != absorbNode.id) { "Cannot merge a person with themselves." }
        val mergedNode = mergePersonFields(keep = keepNode, other = absorbNode, nowMs = nowMs)

        val untouched = mutableListOf<RelationEdge>()
        val touchingAbsorb = mutableListOf<RelationEdge>()

        for (edge in existingEdges) {
            if (edge.sourceId == absorbNode.id || edge.targetId == absorbNode.id) {
                touchingAbsorb.add(edge)
            } else {
                untouched.add(edge)
            }
        }

        val accumulated = untouched.toMutableList()
        val edgesToInsert = mutableListOf<RelationEdge>()
        var droppedSelfLoops = 0
        var droppedDuplicates = 0
        var droppedCycles = 0

        for (edge in touchingAbsorb) {
            val newSource = if (edge.sourceId == absorbNode.id) keepNode.id else edge.sourceId
            val newTarget = if (edge.targetId == absorbNode.id) keepNode.id else edge.targetId
            val remapped = edge.copy(sourceId = newSource, targetId = newTarget)

            when (val result = RelationValidator.validate(accumulated, remapped)) {
                is ValidationResult.Valid -> {
                    accumulated.add(result.normalizedEdge)
                    edgesToInsert.add(result.normalizedEdge)
                }

                is ValidationResult.Invalid -> {
                    when {
                        newSource == newTarget -> droppedSelfLoops++
                        result.reason.contains("cycle", ignoreCase = true) -> droppedCycles++
                        else -> droppedDuplicates++
                    }
                }
            }
        }

        return NodeMergePlan(
            mergedNode = mergedNode,
            absorbNodeId = absorbNode.id,
            edgesToDelete = touchingAbsorb.map { it.id },
            edgesToInsert = edgesToInsert,
            droppedSelfLoops = droppedSelfLoops,
            droppedDuplicates = droppedDuplicates,
            droppedCycles = droppedCycles
        )
    }

    fun mergePersonFields(
        keep: PersonNode,
        other: PersonNode,
        nowMs: Long = System.currentTimeMillis()
    ): PersonNode {
        val mergedTags = LinkedHashMap<String, String>()
        for (tag in keep.circleTags + other.circleTags) {
            val clean = tag.trim()
            if (clean.isNotEmpty()) {
                mergedTags.putIfAbsent(clean.lowercase(), clean)
            }
        }

        val mergedNotes = mergeNotes(keep.notes, other.notes)

        return keep.copy(
            fullName = keep.fullName.ifBlank { other.fullName },
            nickname = keep.nickname.ifBlank { other.nickname },
            gender = if (keep.gender != Gender.UNSPECIFIED) keep.gender else other.gender,
            birthYear = keep.birthYear ?: other.birthYear,
            birthDateText = keep.birthDateText.ifBlank { other.birthDateText },
            phone = keep.phone.ifBlank { other.phone },
            location = keep.location.ifBlank { other.location },
            socialLink = keep.socialLink.ifBlank { other.socialLink },
            notes = mergedNotes,
            avatarPath = keep.avatarPath ?: other.avatarPath,
            circleTags = mergedTags.values.toList(),
            isPlaceholder = keep.isPlaceholder && other.isPlaceholder,
            updatedAt = nowMs
        )
    }

    private fun mergeNotes(baseNote: String, otherNote: String): String {
        val a = baseNote.trim()
        val b = otherNote.trim()
        return when {
            a.isEmpty() -> b
            b.isEmpty() -> a
            a.contains(b, ignoreCase = true) -> a
            else -> "$a\n$b"
        }
    }

    private fun PersonTransferDto.toPersonNode(
        id: String,
        workspaceId: String,
        nowMs: Long
    ): PersonNode = PersonNode(
        id = id,
        workspaceId = workspaceId,
        fullName = fullName.trim().ifBlank { "Unnamed Person" },
        nickname = nickname.trim(),
        gender = Gender.fromString(gender),
        birthYear = birthYear,
        birthDateText = birthDateText.trim(),
        phone = phone.trim(),
        location = location.trim(),
        socialLink = socialLink.trim(),
        notes = notes.trim(),
        avatarPath = null, // Never import raw device-local avatar paths
        circleTags = circleTags.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() },
        isPlaceholder = isPlaceholder,
        batchId = batchId,
        createdAt = if (createdAt > 0L) createdAt else nowMs,
        updatedAt = if (updatedAt > 0L) updatedAt else nowMs
    )

    fun normalizeName(raw: String): String {
        return raw.trim().lowercase().replace(Regex("\\s+"), " ")
    }

    fun normalizePhoneDigits(raw: String): String {
        return raw.filter { it.isDigit() }
    }
}
