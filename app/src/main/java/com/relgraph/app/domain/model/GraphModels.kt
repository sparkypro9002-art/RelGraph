package com.relgraph.app.domain.model

import java.util.UUID

enum class Gender(val displayName: String) {
    MALE("Male"),
    FEMALE("Female"),
    NON_BINARY("Non-binary"),
    UNSPECIFIED("Unspecified");

    companion object {
        fun fromString(raw: String?): Gender {
            if (raw.isNullOrBlank()) return UNSPECIFIED
            return entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: UNSPECIFIED
        }
    }
}

enum class RelationType(
    val displayName: String,
    val forwardLabel: String,
    val inverseLabel: String,
    val isSymmetric: Boolean,
    val isFamily: Boolean
) {
    PARENT_OF("Parent / Child", "Parent of", "Child of", isSymmetric = false, isFamily = true),
    SPOUSE_OF("Spouse / Partner", "Spouse of", "Spouse of", isSymmetric = true, isFamily = true),
    SIBLING_OF("Sibling", "Sibling of", "Sibling of", isSymmetric = true, isFamily = true),
    FRIEND_OF("Friend", "Friend of", "Friend of", isSymmetric = true, isFamily = false),
    CLASSMATE_OF("Classmate", "Classmate of", "Classmate of", isSymmetric = true, isFamily = false),
    COLLEAGUE_OF("Colleague", "Colleague of", "Colleague of", isSymmetric = true, isFamily = false),
    MENTOR_OF("Mentor / Mentee", "Mentor of", "Mentee of", isSymmetric = false, isFamily = false),
    NEIGHBOR_OF("Neighbor", "Neighbor of", "Neighbor of", isSymmetric = true, isFamily = false),
    CUSTOM("Custom", "", "", isSymmetric = false, isFamily = false);

    companion object {
        fun fromString(raw: String?): RelationType {
            if (raw.isNullOrBlank()) return CUSTOM
            return entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: CUSTOM
        }
    }
}

enum class LayoutMode {
    TREE,
    NETWORK
}

data class Workspace(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class UserProfile(
    val id: String = UUID.randomUUID().toString(),
    val displayName: String,
    val avatarPath: String? = null,
    val avatarColorHex: Long = 0xFF0E7C7BL,
    val workspaceId: String,
    val rootPersonId: String? = null,
    val pinHash: String? = null,
    val pinSalt: String? = null,
    val biometricEnabled: Boolean = false,
    val privacyFlagSecure: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
) {
    val hasPinLock: Boolean
        get() = !pinHash.isNullOrBlank() && !pinSalt.isNullOrBlank()
}

data class PersonNode(
    val id: String = UUID.randomUUID().toString(),
    val workspaceId: String,
    val fullName: String,
    val nickname: String = "",
    val gender: Gender = Gender.UNSPECIFIED,
    val birthYear: Int? = null,
    val birthDateText: String = "",
    val phone: String = "",
    val location: String = "",
    val socialLink: String = "",
    val notes: String = "",
    val avatarPath: String? = null,
    val circleTags: List<String> = emptyList(),
    val isPlaceholder: Boolean = false,
    val batchId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val isGroupNode: Boolean
        get() = circleTags.any { it.equals("Group", ignoreCase = true) }

    val displayLabel: String
        get() = nickname.trim().ifBlank { fullName.trim() }

    val initials: String
        get() {
            val parts = fullName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            return when {
                parts.isEmpty() -> "?"
                parts.size == 1 -> parts[0].take(2).uppercase()
                else -> "${parts.first().first()}${parts.last().first()}".uppercase()
            }
        }
}

data class RelationEdge(
    val id: String = UUID.randomUUID().toString(),
    val workspaceId: String,
    val sourceId: String,
    val targetId: String,
    val type: RelationType,
    val customForwardLabel: String = "",
    val customInverseLabel: String = "",
    val contextNote: String = "",
    val origin: String = ORIGIN_MANUAL,
    val batchId: String? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    val isInferredAccepted: Boolean
        get() = origin == ORIGIN_INFERRED_ACCEPTED

    fun labelFromPerspective(fromNodeId: String): String {
        val isForward = fromNodeId == sourceId
        return if (type == RelationType.CUSTOM) {
            if (isForward) customForwardLabel else customInverseLabel
        } else {
            if (isForward) type.forwardLabel else type.inverseLabel
        }
    }

    fun otherEndpoint(nodeId: String): String? = when (nodeId) {
        sourceId -> targetId
        targetId -> sourceId
        else -> null
    }

    companion object {
        const val ORIGIN_MANUAL = "MANUAL"
        const val ORIGIN_INFERRED_ACCEPTED = "INFERRED_ACCEPTED"
    }
}

data class DismissedPrediction(
    val profileId: String,
    val canonicalKey: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class CreationBatch(
    val batchId: String,
    val profileId: String,
    val label: String,
    val createdNodeIds: List<String>,
    val createdEdgeIds: List<String>,
    val createdAt: Long = System.currentTimeMillis()
)

data class GraphFilter(
    val maxDepth: Int? = null, // null = All, 1..3 = degrees
    val familyOnly: Boolean = false,
    val allowedTags: Set<String> = emptySet(),
    val searchQuery: String = ""
)

val DEFAULT_CIRCLE_TAGS = listOf("Family", "School", "College", "Work", "Neighbors", "Sports")

val PROFILE_AVATAR_PALETTE = listOf(
    0xFF0E7C7BL,
    0xFF3A5A9CL,
    0xFF6B4C9AL,
    0xFFB85C38L,
    0xFF2D6A4FL,
    0xFF9E2A2BL,
    0xFF1D4E89L,
    0xFF5C6B73L
)
