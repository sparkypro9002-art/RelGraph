package com.relgraph.app.domain.graph

import com.relgraph.app.domain.inference.RelationInferenceEngine
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType

sealed class ValidationResult {
    data class Valid(val normalizedEdge: RelationEdge) : ValidationResult()
    data class Invalid(val reason: String) : ValidationResult()
}

object RelationValidator {

    fun collapseWhitespace(raw: String): String {
        return raw.trim().replace(Regex("\\s+"), " ")
    }

    fun normalizeEdge(edge: RelationEdge): RelationEdge {
        val cleanedNote = edge.contextNote.trim()
        return when {
            edge.type.isSymmetric -> {
                val (s, t) = if (edge.sourceId <= edge.targetId) {
                    edge.sourceId to edge.targetId
                } else {
                    edge.targetId to edge.sourceId
                }
                edge.copy(
                    sourceId = s,
                    targetId = t,
                    customForwardLabel = "",
                    customInverseLabel = "",
                    contextNote = cleanedNote
                )
            }

            edge.type == RelationType.CUSTOM -> {
                edge.copy(
                    customForwardLabel = collapseWhitespace(edge.customForwardLabel),
                    customInverseLabel = collapseWhitespace(edge.customInverseLabel),
                    contextNote = cleanedNote
                )
            }

            else -> {
                edge.copy(
                    customForwardLabel = "",
                    customInverseLabel = "",
                    contextNote = cleanedNote
                )
            }
        }
    }

    fun validate(
        existingEdges: List<RelationEdge>,
        candidate: RelationEdge
    ): ValidationResult {
        if (candidate.sourceId.isBlank() || candidate.targetId.isBlank()) {
            return ValidationResult.Invalid("Please select both people for this relation.")
        }
        if (candidate.sourceId == candidate.targetId) {
            return ValidationResult.Invalid("A person cannot have a relation to themselves.")
        }

        val normalized = normalizeEdge(candidate)

        if (normalized.type == RelationType.CUSTOM) {
            if (normalized.customForwardLabel.isBlank()) {
                return ValidationResult.Invalid("Custom forward label cannot be blank.")
            }
            if (normalized.customInverseLabel.isBlank()) {
                return ValidationResult.Invalid("Custom inverse label cannot be blank.")
            }
        }

        for (existingRaw in existingEdges) {
            if (existingRaw.id == normalized.id) continue
            val existing = normalizeEdge(existingRaw)
            if (isDuplicateCanonical(existing, normalized)) {
                return ValidationResult.Invalid(
                    if (normalized.type == RelationType.CUSTOM) {
                        "This custom relation (or its inverse) already exists between these two people."
                    } else {
                        "A ${normalized.type.displayName} relation already exists between these two people."
                    }
                )
            }
        }

        val parentChildPair = RelationInferenceEngine.asParentChildPair(normalized)
        if (parentChildPair != null) {
            val (parentId, childId) = parentChildPair
            if (isAncestor(existingEdges, possibleAncestorId = childId, descendantId = parentId)) {
                return ValidationResult.Invalid(
                    "Impossible generational cycle: the child is already an ancestor of the selected parent."
                )
            }
        }

        return ValidationResult.Valid(normalized)
    }

    fun isDuplicateCanonical(firstRaw: RelationEdge, secondRaw: RelationEdge): Boolean {
        val first = normalizeEdge(firstRaw)
        val second = normalizeEdge(secondRaw)
        if (first.type != second.type) return false

        return if (first.type == RelationType.CUSTOM) {
            val fFwd = first.customForwardLabel.lowercase()
            val fInv = first.customInverseLabel.lowercase()
            val sFwd = second.customForwardLabel.lowercase()
            val sInv = second.customInverseLabel.lowercase()

            when {
                first.sourceId == second.sourceId && first.targetId == second.targetId -> {
                    fFwd == sFwd
                }

                first.sourceId == second.targetId && first.targetId == second.sourceId -> {
                    fInv == sFwd || fFwd == sInv
                }

                else -> false
            }
        } else {
            first.sourceId == second.sourceId && first.targetId == second.targetId
        }
    }

    /**
     * Cycle-safe BFS checking whether [possibleAncestorId] is already an ancestor of [descendantId]
     * by walking upward strictly along PARENT_OF edges (targetId -> sourceId).
     */
    fun isAncestor(
        edges: List<RelationEdge>,
        possibleAncestorId: String,
        descendantId: String
    ): Boolean {
        if (possibleAncestorId == descendantId) return true
        val parentsByChild = mutableMapOf<String, MutableList<String>>()
        for (edge in edges) {
            val pair = RelationInferenceEngine.asParentChildPair(edge) ?: continue
            parentsByChild.getOrPut(pair.second) { mutableListOf() }.add(pair.first)
        }

        val visited = mutableSetOf(descendantId)
        val queue = ArrayDeque<String>()
        queue.addLast(descendantId)

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val parents = parentsByChild[current] ?: continue
            for (parentId in parents) {
                if (parentId == possibleAncestorId) return true
                if (visited.add(parentId)) {
                    queue.addLast(parentId)
                }
            }
        }
        return false
    }
}
