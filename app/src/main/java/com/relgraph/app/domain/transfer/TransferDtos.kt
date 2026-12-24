package com.relgraph.app.domain.transfer

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val RELGRAPH_FORMAT_ID = "relgraph-offline-export"
const val RELGRAPH_SCHEMA_VERSION = 2

object TransferJson {
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }
}

@Serializable
data class TransferEnvelope(
    val format: String = RELGRAPH_FORMAT_ID,
    val schemaVersion: Int = RELGRAPH_SCHEMA_VERSION,
    val encrypted: Boolean = false,
    val saltBase64: String? = null,
    val ivBase64: String? = null,
    val ciphertextBase64: String? = null,
    val payload: WorkspaceTransferPayload? = null
)

@Serializable
data class WorkspaceTransferPayload(
    val schemaVersion: Int = RELGRAPH_SCHEMA_VERSION,
    val workspaceName: String = "",
    val exportedAt: Long = 0L,
    val rootPersonId: String? = null,
    val nodes: List<PersonTransferDto> = emptyList(),
    val edges: List<EdgeTransferDto> = emptyList(),
    val dismissedPredictions: List<DismissedPredictionDto> = emptyList(),
    val creationBatches: List<CreationBatchDto> = emptyList()
)

@Serializable
data class DismissedPredictionDto(
    val profileId: String = "",
    val canonicalKey: String,
    val createdAt: Long = 0L
)

@Serializable
data class CreationBatchDto(
    val batchId: String,
    val profileId: String = "",
    val label: String,
    val createdNodeIds: List<String> = emptyList(),
    val createdEdgeIds: List<String> = emptyList(),
    val createdAt: Long = 0L
)

/**
 * Intentionally omits device-local avatarPath so imported nodes cleanly fall back to initials
 * rather than leaking local filesystem paths across profiles/devices.
 */
@Serializable
data class PersonTransferDto(
    val id: String,
    val fullName: String,
    val nickname: String = "",
    val gender: String = "UNSPECIFIED",
    val birthYear: Int? = null,
    val birthDateText: String = "",
    val phone: String = "",
    val location: String = "",
    val socialLink: String = "",
    val notes: String = "",
    val circleTags: List<String> = emptyList(),
    val isPlaceholder: Boolean = false,
    val batchId: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

@Serializable
data class EdgeTransferDto(
    val id: String,
    val sourceId: String,
    val targetId: String,
    val type: String,
    val customForwardLabel: String = "",
    val customInverseLabel: String = "",
    val contextNote: String = "",
    val origin: String = "MANUAL",
    val batchId: String? = null,
    val createdAt: Long = 0L
)
