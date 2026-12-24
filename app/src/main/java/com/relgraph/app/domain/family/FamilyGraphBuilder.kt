package com.relgraph.app.domain.family

import com.relgraph.app.domain.graph.RelationValidator
import com.relgraph.app.domain.inference.RelationInferenceEngine
import com.relgraph.app.domain.inference.SemanticRole
import com.relgraph.app.domain.model.Gender
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import java.util.UUID

enum class ParentRelationType(
    val displayName: String,
    val forwardLabel: String,
    val inverseLabel: String,
    val baseType: RelationType
) {
    SPOUSE("Spouse", "Spouse of", "Spouse of", RelationType.SPOUSE_OF),
    PARTNER("Partner", "Partner of", "Partner of", RelationType.CUSTOM),
    CO_PARENT("Co-parent", "Co-parent of", "Co-parent of", RelationType.CUSTOM),
    SEPARATED("Separated", "Separated from", "Separated from", RelationType.CUSTOM),
    NONE("None", "", "", RelationType.CUSTOM)
}

enum class ParentLinkMode(val displayName: String, val shortLabel: String) {
    BOTH("Both Parents", "Both"),
    PARENT_1_ONLY("Parent 1 Only", "P1"),
    PARENT_2_ONLY("Parent 2 Only", "P2"),
    ADOPTED("Adopted", "Adopted")
}

data class MemberDraft(
    val existingNodeId: String? = null,
    val name: String = "",
    val gender: Gender = Gender.UNSPECIFIED
)

data class ChildDraft(
    val existingNodeId: String? = null,
    val name: String = "",
    val gender: Gender = Gender.UNSPECIFIED,
    val parentLink: ParentLinkMode = ParentLinkMode.BOTH
)

data class FamilyDraft(
    val familyName: String? = null,
    val createGroupNode: Boolean = false,
    val parents: List<MemberDraft> = emptyList(),
    val parentRelation: ParentRelationType = ParentRelationType.SPOUSE,
    val children: List<ChildDraft> = emptyList()
)

data class FamilyPlanPreview(
    val label: String,
    val nodesToCreate: List<PersonNode>,
    val reusedNodeIds: Set<String>,
    val edgesToCreate: List<RelationEdge>,
    val skippedExistingEdges: Int,
    val warnings: List<String>,
    val edgeDescriptions: List<String>
)

data class ParseLineError(
    val lineNumber: Int,
    val lineText: String,
    val message: String
)

data class FamilyParseResult(
    val drafts: List<FamilyDraft>,
    val errors: List<ParseLineError>
)

/**
 * Pure-Kotlin whole-family graph planner (ZERO Android imports).
 */
object FamilyGraphBuilder {

    fun buildPreview(
        workspaceId: String,
        draft: FamilyDraft,
        existingNodes: List<PersonNode>,
        existingEdges: List<RelationEdge>,
        nowMs: Long = System.currentTimeMillis(),
        idGenerator: () -> String = { UUID.randomUUID().toString() }
    ): FamilyPlanPreview {
        return buildPreviewForDrafts(
            workspaceId = workspaceId,
            drafts = listOf(draft),
            existingNodes = existingNodes,
            existingEdges = existingEdges,
            nowMs = nowMs,
            idGenerator = idGenerator
        )
    }

    fun buildPreviewForDrafts(
        workspaceId: String,
        drafts: List<FamilyDraft>,
        existingNodes: List<PersonNode>,
        existingEdges: List<RelationEdge>,
        nowMs: Long = System.currentTimeMillis(),
        idGenerator: () -> String = { UUID.randomUUID().toString() }
    ): FamilyPlanPreview {
        val existingById = existingNodes.associateBy { it.id }.toMutableMap()
        val existingByLowerName = existingNodes.groupBy { normalizeName(it.fullName) }

        val nodesToCreate = mutableListOf<PersonNode>()
        val createdByTempKey = mutableMapOf<String, PersonNode>()
        val reusedNodeIds = linkedSetOf<String>()
        val edgesToCreate = mutableListOf<RelationEdge>()
        val edgeDescriptions = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        var skippedExisting = 0

        val workingEdges = existingEdges.toMutableList()
        val workingSemanticKeys = mutableSetOf<String>()
        for (e in existingEdges) {
            val norm = RelationInferenceEngine.normalizeEdge(e)
            if (norm != null && norm.role != SemanticRole.OTHER) {
                workingSemanticKeys.add(RelationInferenceEngine.canonicalKey(norm.role, norm.fromId, norm.toId))
            }
        }

        fun resolveNode(
            existingNodeId: String?,
            rawName: String,
            gender: Gender,
            extraTags: List<String> = listOf("Family"),
            isGroup: Boolean = false
        ): PersonNode? {
            if (!existingNodeId.isNullOrBlank()) {
                val found = existingById[existingNodeId]
                if (found != null) {
                    if (existingNodes.any { it.id == found.id }) {
                        reusedNodeIds.add(found.id)
                    }
                    return found
                }
            }
            val cleaned = rawName.trim()
            if (cleaned.isEmpty()) {
                warnings.add("Skipped a member with a blank name.")
                return null
            }

            val lowerKey = normalizeName(cleaned)
            // Warn if name collides case-insensitively with an already existing workspace node
            if (!isGroup && existingNodeId.isNullOrBlank()) {
                val dupes = existingByLowerName[lowerKey].orEmpty()
                if (dupes.isNotEmpty()) {
                    warnings.add("'$cleaned' matches existing person '${dupes.first().fullName}'. Link existing or merge later if same person.")
                }
            }

            // Reuse within the same multi-family paste if identical group node created
            val tempKey = if (isGroup) "group:$lowerKey" else "person:$lowerKey:${gender.name}"
            if (isGroup) {
                createdByTempKey[tempKey]?.let { return it }
            }

            val node = PersonNode(
                id = idGenerator(),
                workspaceId = workspaceId,
                fullName = cleaned,
                gender = gender,
                notes = if (isGroup) "Family Group" else "",
                circleTags = extraTags,
                isPlaceholder = false,
                createdAt = nowMs,
                updatedAt = nowMs
            )
            nodesToCreate.add(node)
            existingById[node.id] = node
            createdByTempKey[tempKey] = node
            return node
        }

        fun nameOf(id: String): String = existingById[id]?.displayLabel?.ifBlank { existingById[id]?.fullName.orEmpty() } ?: id

        fun addEdgeIfValid(
            sourceId: String,
            targetId: String,
            type: RelationType,
            customForward: String = "",
            customInverse: String = "",
            contextNote: String = ""
        ) {
            if (sourceId == targetId) {
                warnings.add("Skipped self-link on '${nameOf(sourceId)}'.")
                return
            }
            val candidate = RelationEdge(
                id = idGenerator(),
                workspaceId = workspaceId,
                sourceId = sourceId,
                targetId = targetId,
                type = type,
                customForwardLabel = customForward,
                customInverseLabel = customInverse,
                contextNote = contextNote,
                origin = RelationEdge.ORIGIN_MANUAL,
                batchId = null,
                createdAt = nowMs
            )
            val norm = RelationValidator.normalizeEdge(candidate)
            val semantic = RelationInferenceEngine.normalizeEdge(norm)
            if (semantic != null && semantic.role != SemanticRole.OTHER) {
                val semKey = RelationInferenceEngine.canonicalKey(semantic.role, semantic.fromId, semantic.toId)
                if (semKey in workingSemanticKeys) {
                    skippedExisting++
                    return
                }
            }

            if (workingEdges.any { RelationValidator.isDuplicateCanonical(it, norm) }) {
                skippedExisting++
                return
            }

            // Ancestor cycle guard for semantic parent edges (both PARENT_OF and custom Father/Mother/Parent/Son/Daughter)
            val pc = RelationInferenceEngine.asParentChildPair(norm)
            if (pc != null) {
                val (parentId, childId) = pc
                if (isSemanticAncestor(workingEdges, possibleAncestorId = childId, descendantId = parentId)) {
                    warnings.add("Blocked ancestor cycle: '${nameOf(parentId)}' cannot be parent of '${nameOf(childId)}'.")
                    return
                }
            }

            workingEdges.add(norm)
            if (semantic != null && semantic.role != SemanticRole.OTHER) {
                workingSemanticKeys.add(RelationInferenceEngine.canonicalKey(semantic.role, semantic.fromId, semantic.toId))
            }
            edgesToCreate.add(norm)
            val label = if (norm.type == RelationType.CUSTOM) norm.customForwardLabel else norm.type.forwardLabel
            edgeDescriptions.add("${nameOf(norm.sourceId)} — $label → ${nameOf(norm.targetId)}")
        }

        for (draft in drafts) {
            val resolvedParents = draft.parents.mapNotNull { parentDraft ->
                resolveNode(parentDraft.existingNodeId, parentDraft.name, parentDraft.gender)
            }.distinctBy { it.id }

            val parentIdsSet = resolvedParents.mapTo(mutableSetOf()) { it.id }
            val resolvedChildrenWithMode = mutableListOf<Pair<PersonNode, ParentLinkMode>>()

            for (childDraft in draft.children) {
                val childNode = resolveNode(childDraft.existingNodeId, childDraft.name, childDraft.gender) ?: continue
                if (childNode.id in parentIdsSet) {
                    warnings.add("'${childNode.fullName}' cannot be listed as both parent and child in the same family.")
                    continue
                }
                if (resolvedChildrenWithMode.any { it.first.id == childNode.id }) continue
                resolvedChildrenWithMode.add(childNode to childDraft.parentLink)
            }

            // 1. Connect parents if 2+ and relation != NONE
            if (resolvedParents.size >= 2 && draft.parentRelation != ParentRelationType.NONE) {
                val rel = draft.parentRelation
                for (i in 0 until resolvedParents.size) {
                    for (j in i + 1 until resolvedParents.size) {
                        addEdgeIfValid(
                            sourceId = resolvedParents[i].id,
                            targetId = resolvedParents[j].id,
                            type = rel.baseType,
                            customForward = if (rel.baseType == RelationType.CUSTOM) rel.forwardLabel else "",
                            customInverse = if (rel.baseType == RelationType.CUSTOM) rel.inverseLabel else ""
                        )
                    }
                }
            }

            // 2. Connect each child to assigned parent(s) with gender-aware labels
            val assignedParentsByChild = mutableMapOf<String, Set<String>>()
            for ((child, mode) in resolvedChildrenWithMode) {
                val targetParents = when (mode) {
                    ParentLinkMode.BOTH, ParentLinkMode.ADOPTED -> resolvedParents
                    ParentLinkMode.PARENT_1_ONLY -> listOfNotNull(resolvedParents.getOrNull(0))
                    ParentLinkMode.PARENT_2_ONLY -> listOfNotNull(resolvedParents.getOrNull(1))
                }
                val assignedIds = mutableSetOf<String>()
                for (parent in targetParents) {
                    val isAdopted = mode == ParentLinkMode.ADOPTED
                    val (fwd, inv, type) = parentChildLabels(parent.gender, child.gender, isAdopted)
                    addEdgeIfValid(
                        sourceId = parent.id,
                        targetId = child.id,
                        type = type,
                        customForward = if (type == RelationType.CUSTOM) fwd else "",
                        customInverse = if (type == RelationType.CUSTOM) inv else ""
                    )
                    assignedIds.add(parent.id)
                }
                assignedParentsByChild[child.id] = assignedIds
            }

            // 3. Connect children pairwise as FULL_SIBLING or HALF_SIBLING
            val childrenList = resolvedChildrenWithMode.map { it.first }
            for (i in 0 until childrenList.size) {
                for (j in i + 1 until childrenList.size) {
                    val c1 = childrenList[i]
                    val c2 = childrenList[j]
                    val p1 = assignedParentsByChild[c1.id].orEmpty()
                    val p2 = assignedParentsByChild[c2.id].orEmpty()

                    val isFullSibling = when {
                        resolvedParents.isEmpty() -> true // Siblings-only family
                        resolvedParents.size == 1 -> p1.isNotEmpty() && p2.isNotEmpty() && p1 == p2
                        else -> {
                            // 2+ parents: FULL only if they share BOTH/all >=2 parents
                            p1.size >= 2 && p1 == p2
                        }
                    }

                    val sharedCount = p1.intersect(p2).size
                    if (isFullSibling) {
                        addEdgeIfValid(c1.id, c2.id, RelationType.SIBLING_OF)
                    } else if (sharedCount >= 1) {
                        addEdgeIfValid(
                            sourceId = c1.id,
                            targetId = c2.id,
                            type = RelationType.CUSTOM,
                            customForward = "Half-sibling of",
                            customInverse = "Half-sibling of"
                        )
                    }
                }
            }

            // 4. Optional GROUP node linked via MEMBER_OF
            val houseName = draft.familyName?.trim().orEmpty()
            if (draft.createGroupNode && houseName.isNotEmpty()) {
                val groupNode = resolveNode(
                    existingNodeId = null,
                    rawName = houseName,
                    gender = Gender.UNSPECIFIED,
                    extraTags = listOf("Family", "Group"),
                    isGroup = true
                )
                if (groupNode != null) {
                    val allMembers = (resolvedParents + childrenList).distinctBy { it.id }
                    for (member in allMembers) {
                        addEdgeIfValid(
                            sourceId = member.id,
                            targetId = groupNode.id,
                            type = RelationType.CUSTOM,
                            customForward = "Member of",
                            customInverse = "Has member"
                        )
                    }
                }
            }
        }

        val label = when {
            drafts.size == 1 && !drafts[0].familyName.isNullOrBlank() -> drafts[0].familyName.orEmpty().trim()
            drafts.size == 1 && drafts[0].parents.isNotEmpty() -> {
                val names = drafts[0].parents.mapNotNull { it.name.trim().ifBlank { null } }.take(2)
                if (names.isNotEmpty()) "Family: ${names.joinToString(" & ")}" else "New Family"
            }
            drafts.size > 1 -> "${drafts.size} Families (Quick Paste)"
            else -> "Family Batch"
        }

        return FamilyPlanPreview(
            label = label,
            nodesToCreate = nodesToCreate,
            reusedNodeIds = reusedNodeIds,
            edgesToCreate = edgesToCreate,
            skippedExistingEdges = skippedExisting,
            warnings = warnings.distinct(),
            edgeDescriptions = edgeDescriptions
        )
    }

    private fun parentChildLabels(
        parentGender: Gender,
        childGender: Gender,
        isAdopted: Boolean
    ): Triple<String, String, RelationType> {
        if (isAdopted) {
            val fwd = when (parentGender) {
                Gender.MALE -> "Adoptive father of"
                Gender.FEMALE -> "Adoptive mother of"
                else -> "Adoptive parent of"
            }
            val inv = when (childGender) {
                Gender.MALE -> "Adopted son of"
                Gender.FEMALE -> "Adopted daughter of"
                else -> "Adopted child of"
            }
            return Triple(fwd, inv, RelationType.CUSTOM)
        }
        val fwd = when (parentGender) {
            Gender.MALE -> "Father of"
            Gender.FEMALE -> "Mother of"
            else -> "Parent of"
        }
        val inv = when (childGender) {
            Gender.MALE -> "Son of"
            Gender.FEMALE -> "Daughter of"
            else -> "Child of"
        }
        return if (parentGender == Gender.UNSPECIFIED && childGender == Gender.UNSPECIFIED) {
            Triple("Parent of", "Child of", RelationType.PARENT_OF)
        } else {
            Triple(fwd, inv, RelationType.CUSTOM)
        }
    }

    private fun isSemanticAncestor(
        edges: List<RelationEdge>,
        possibleAncestorId: String,
        descendantId: String
    ): Boolean {
        if (possibleAncestorId == descendantId) return true
        val parentsByChild = mutableMapOf<String, MutableList<String>>()
        for (edge in edges) {
            val pc = RelationInferenceEngine.asParentChildPair(edge) ?: continue
            parentsByChild.getOrPut(pc.second) { mutableListOf() }.add(pc.first)
        }
        val visited = mutableSetOf(descendantId)
        val queue = ArrayDeque<String>()
        queue.addLast(descendantId)
        while (queue.isNotEmpty()) {
            val curr = queue.removeFirst()
            for (parent in parentsByChild[curr].orEmpty()) {
                if (parent == possibleAncestorId) return true
                if (visited.add(parent)) queue.addLast(parent)
            }
        }
        return false
    }

    private fun normalizeName(raw: String): String =
        raw.trim().lowercase().replace(Regex("\\s+"), " ")
}

/**
 * Forgiving shorthand text parser for whole families (ZERO Android imports).
 * Supports:
 *   Family: <Optional House Name>
 *   <Parent1> [(M|F)] + <Parent2> [(M|F)] -> <Child1> [(M|F)], <Child2> [(M|F)]
 *   <Parent1> [(M|F)] -> <Child1> [(M|F)], <Child2> [(M|F)]
 *   Siblings: <A> [(M|F)], <B> [(M|F)], <C> [(M|F)]
 * Blank lines and # comments are ignored.
 */
object FamilyTextParser {
    private val genderRegex = Regex("\\(([^)]+)\\)\\s*$")

    fun parse(rawText: String): FamilyParseResult {
        val drafts = mutableListOf<FamilyDraft>()
        val errors = mutableListOf<ParseLineError>()
        var pendingFamilyName: String? = null

        val lines = rawText.lines()
        lines.forEachIndexed { index, rawLine ->
            val lineNumber = index + 1
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed

            when {
                line.startsWith("Family:", ignoreCase = true) -> {
                    val name = line.substringAfter(':').trim()
                    if (name.isEmpty()) {
                        errors.add(ParseLineError(lineNumber, line, "Family name after 'Family:' cannot be blank."))
                    } else {
                        pendingFamilyName = name
                    }
                }

                line.startsWith("Siblings:", ignoreCase = true) -> {
                    val body = line.substringAfter(':').trim()
                    if (body.isEmpty()) {
                        errors.add(ParseLineError(lineNumber, line, "Expected at least two siblings after 'Siblings:'."))
                        return@forEachIndexed
                    }
                    val members = parseMemberList(body)
                    if (members.size < 2) {
                        errors.add(ParseLineError(lineNumber, line, "Provide at least 2 comma-separated sibling names."))
                        return@forEachIndexed
                    }
                    drafts.add(
                        FamilyDraft(
                            familyName = pendingFamilyName,
                            createGroupNode = pendingFamilyName != null,
                            parents = emptyList(),
                            parentRelation = ParentRelationType.NONE,
                            children = members.map { ChildDraft(name = it.name, gender = it.gender) }
                        )
                    )
                    pendingFamilyName = null
                }

                else -> {
                    val arrowNormalized = line.replace("→", "->")
                    if (!arrowNormalized.contains("->")) {
                        // Allow couple-only line if it has "+"
                        if (arrowNormalized.contains("+")) {
                            val parents = arrowNormalized.split("+").mapNotNull { parseSingleMember(it) }
                            if (parents.size < 2) {
                                errors.add(ParseLineError(lineNumber, line, "Invalid couple syntax. Use: Parent1 (M) + Parent2 (F)"))
                                return@forEachIndexed
                            }
                            drafts.add(
                                FamilyDraft(
                                    familyName = pendingFamilyName,
                                    createGroupNode = pendingFamilyName != null,
                                    parents = parents,
                                    parentRelation = ParentRelationType.SPOUSE,
                                    children = emptyList()
                                )
                            )
                            pendingFamilyName = null
                        } else {
                            errors.add(
                                ParseLineError(
                                    lineNumber,
                                    line,
                                    "Expected '->' arrow, '+', 'Family:', or 'Siblings:'."
                                )
                            )
                        }
                        return@forEachIndexed
                    }

                    val parts = arrowNormalized.split("->")
                    if (parts.size != 2) {
                        errors.add(ParseLineError(lineNumber, line, "Use a single '->' between parents and children."))
                        return@forEachIndexed
                    }

                    val parentSide = parts[0].trim()
                    val childSide = parts[1].trim()

                    if (parentSide.isEmpty()) {
                        errors.add(ParseLineError(lineNumber, line, "Missing parent name(s) before '->'."))
                        return@forEachIndexed
                    }

                    val rawParents = parentSide.split("+")
                    val parents = rawParents.mapNotNull { parseSingleMember(it) }
                    if (parents.size != rawParents.size || parents.isEmpty()) {
                        errors.add(ParseLineError(lineNumber, line, "Invalid parent name before '->'."))
                        return@forEachIndexed
                    }

                    val children = if (childSide.isEmpty()) {
                        emptyList()
                    } else {
                        val rawChildren = childSide.split(",")
                        val parsed = rawChildren.mapNotNull { parseSingleMember(it) }
                        if (parsed.size != rawChildren.size) {
                            errors.add(ParseLineError(lineNumber, line, "Invalid child entry after '->'. Check commas and empty names."))
                            return@forEachIndexed
                        }
                        parsed
                    }

                    if (parents.size == 1 && children.isEmpty()) {
                        errors.add(ParseLineError(lineNumber, line, "Single-parent line must list at least one child after '->'."))
                        return@forEachIndexed
                    }

                    drafts.add(
                        FamilyDraft(
                            familyName = pendingFamilyName,
                            createGroupNode = pendingFamilyName != null,
                            parents = parents,
                            parentRelation = if (parents.size >= 2) ParentRelationType.SPOUSE else ParentRelationType.NONE,
                            children = children.map { ChildDraft(name = it.name, gender = it.gender) }
                        )
                    )
                    pendingFamilyName = null
                }
            }
        }

        // If a standalone Family: header had no following lines, report it clearly
        if (pendingFamilyName != null) {
            errors.add(
                ParseLineError(
                    lines.size.coerceAtLeast(1),
                    "Family: $pendingFamilyName",
                    "Header 'Family: $pendingFamilyName' has no following family members line."
                )
            )
        }

        return FamilyParseResult(drafts = drafts, errors = errors)
    }

    private fun parseMemberList(raw: String): List<MemberDraft> {
        return raw.split(",").mapNotNull { parseSingleMember(it) }
    }

    private fun parseSingleMember(raw: String): MemberDraft? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val match = genderRegex.find(trimmed)
        return if (match != null) {
            val tag = match.groupValues[1].trim().uppercase()
            val gender = when (tag) {
                "M", "MALE" -> Gender.MALE
                "F", "FEMALE" -> Gender.FEMALE
                "NB", "NON-BINARY", "NONBINARY" -> Gender.NON_BINARY
                else -> Gender.UNSPECIFIED
            }
            val cleanName = trimmed.removeRange(match.range).trim()
            if (cleanName.isEmpty()) null else MemberDraft(name = cleanName, gender = gender)
        } else {
            MemberDraft(name = trimmed, gender = Gender.UNSPECIFIED)
        }
    }
}
