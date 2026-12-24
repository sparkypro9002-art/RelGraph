package com.relgraph.app.domain.graph

import com.relgraph.app.domain.inference.RelationInferenceEngine
import com.relgraph.app.domain.inference.SemanticRole
import com.relgraph.app.domain.model.Gender
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import kotlin.math.abs

enum class StepKind(val isFamily: Boolean) {
    PARENT(true),
    CHILD(true),
    SPOUSE(true),
    SIBLING(true),
    FRIEND(false),
    CLASSMATE(false),
    COLLEAGUE(false),
    MENTOR(false),
    MENTEE(false),
    NEIGHBOR(false),
    CUSTOM(false)
}

data class PathStep(
    val fromId: String,
    val toId: String,
    val edgeId: String,
    val kind: StepKind,
    val relationLabel: String,
    val targetGender: Gender
)

data class PathResult(
    val nodeIds: List<String>,
    val steps: List<PathStep>,
    val humanSummary: String,
    val kinshipTitle: String
)

data class SubgraphResult(
    val nodes: List<PersonNode>,
    val edges: List<RelationEdge>
)

private data class ReducedToken(
    val kind: StepKind,
    val targetGender: Gender,
    val customLabel: String
)

object PathAndKinshipEngine {

    fun findShortestPath(
        nodes: List<PersonNode>,
        edges: List<RelationEdge>,
        fromId: String,
        toId: String,
        fromDisplayName: String = "Me"
    ): PathResult? {
        val nodeMap = nodes.associateBy { it.id }
        if (!nodeMap.containsKey(fromId) || !nodeMap.containsKey(toId)) return null

        if (fromId == toId) {
            return PathResult(
                nodeIds = listOf(fromId),
                steps = emptyList(),
                humanSummary = fromDisplayName,
                kinshipTitle = "Self"
            )
        }

        val adjacency = buildBidirectionalAdjacency(edges, nodeMap)

        val visited = mutableSetOf(fromId)
        val queue = ArrayDeque<String>()
        val prevNode = mutableMapOf<String, String>()
        val prevStep = mutableMapOf<String, PathStep>()
        queue.addLast(fromId)

        var found = false
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val outgoing = adjacency[current] ?: continue
            for (step in outgoing) {
                val next = step.toId
                if (visited.add(next)) {
                    prevNode[next] = current
                    prevStep[next] = step
                    if (next == toId) {
                        found = true
                        break
                    }
                    queue.addLast(next)
                }
            }
            if (found) break
        }

        if (!found) return null

        val steps = mutableListOf<PathStep>()
        val nodeIds = mutableListOf<String>()
        var cursor: String? = toId
        while (cursor != null) {
            nodeIds.add(cursor)
            val step = prevStep[cursor]
            if (step != null) {
                steps.add(step)
            }
            cursor = prevNode[cursor]
        }
        nodeIds.reverse()
        steps.reverse()

        val targetGender = nodeMap[toId]?.gender ?: Gender.UNSPECIFIED
        val reducedTokens = reduceSiblingTokens(steps)
        val kinshipTitle = resolveKinshipTitle(reducedTokens, targetGender)
        val humanSummary = buildHumanSummary(fromDisplayName, reducedTokens)

        return PathResult(
            nodeIds = nodeIds,
            steps = steps,
            humanSummary = humanSummary,
            kinshipTitle = kinshipTitle
        )
    }

    fun computeEgoSubgraph(
        nodes: List<PersonNode>,
        edges: List<RelationEdge>,
        centerId: String?,
        maxDepth: Int?,
        allowedTags: Set<String> = emptySet(),
        familyOnly: Boolean = false
    ): SubgraphResult {
        val nodeMap = nodes.associateBy { it.id }
        val filteredEdgesByType = if (familyOnly) {
            edges.filter { it.type.isFamily }
        } else {
            edges
        }.filter { nodeMap.containsKey(it.sourceId) && nodeMap.containsKey(it.targetId) }

        val candidateNodeIds: Set<String> = if (centerId != null && maxDepth != null && nodeMap.containsKey(centerId)) {
            val depth = maxDepth.coerceAtLeast(0)
            val adj = mutableMapOf<String, MutableList<String>>()
            for (edge in filteredEdgesByType) {
                adj.getOrPut(edge.sourceId) { mutableListOf() }.add(edge.targetId)
                adj.getOrPut(edge.targetId) { mutableListOf() }.add(edge.sourceId)
            }
            val visited = mutableMapOf(centerId to 0)
            val queue = ArrayDeque<String>()
            queue.addLast(centerId)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                val d = visited[current] ?: 0
                if (d >= depth) continue
                for (next in adj[current].orEmpty()) {
                    if (!visited.containsKey(next)) {
                        visited[next] = d + 1
                        queue.addLast(next)
                    }
                }
            }
            visited.keys
        } else {
            nodeMap.keys
        }

        val finalNodes = nodes.filter { node ->
            if (!candidateNodeIds.contains(node.id)) return@filter false
            if (allowedTags.isEmpty()) return@filter true
            if (centerId != null && maxDepth != null && node.id == centerId) return@filter true
            node.circleTags.any { tag -> allowedTags.any { it.equals(tag, ignoreCase = true) } }
        }

        val keptIds = finalNodes.mapTo(mutableSetOf()) { it.id }
        val finalEdges = filteredEdgesByType.filter { it.sourceId in keptIds && it.targetId in keptIds }

        return SubgraphResult(nodes = finalNodes, edges = finalEdges)
    }

    fun computeConnectedClusterCount(
        nodes: List<PersonNode>,
        edges: List<RelationEdge>
    ): Int {
        if (nodes.isEmpty()) return 0
        val nodeIds = nodes.mapTo(mutableSetOf()) { it.id }
        val adj = mutableMapOf<String, MutableList<String>>()
        for (edge in edges) {
            if (edge.sourceId in nodeIds && edge.targetId in nodeIds) {
                adj.getOrPut(edge.sourceId) { mutableListOf() }.add(edge.targetId)
                adj.getOrPut(edge.targetId) { mutableListOf() }.add(edge.sourceId)
            }
        }
        val visited = mutableSetOf<String>()
        var clusters = 0
        for (nodeId in nodeIds) {
            if (!visited.add(nodeId)) continue
            clusters++
            val queue = ArrayDeque<String>()
            queue.addLast(nodeId)
            while (queue.isNotEmpty()) {
                val curr = queue.removeFirst()
                for (next in adj[curr].orEmpty()) {
                    if (visited.add(next)) {
                        queue.addLast(next)
                    }
                }
            }
        }
        return clusters
    }

    private fun buildBidirectionalAdjacency(
        edges: List<RelationEdge>,
        nodeMap: Map<String, PersonNode>
    ): Map<String, List<PathStep>> {
        val adj = mutableMapOf<String, MutableList<PathStep>>()
        for (edge in edges) {
            if (!nodeMap.containsKey(edge.sourceId) || !nodeMap.containsKey(edge.targetId)) continue
            if (edge.sourceId == edge.targetId) continue

            val targetGender = nodeMap[edge.targetId]?.gender ?: Gender.UNSPECIFIED
            val sourceGender = nodeMap[edge.sourceId]?.gender ?: Gender.UNSPECIFIED

            val (forwardKind, forwardLabel, reverseKind, reverseLabel) = when (edge.type) {
                RelationType.PARENT_OF -> Quad(StepKind.CHILD, "Child", StepKind.PARENT, "Parent")
                RelationType.SPOUSE_OF -> Quad(StepKind.SPOUSE, "Spouse", StepKind.SPOUSE, "Spouse")
                RelationType.SIBLING_OF -> Quad(StepKind.SIBLING, "Sibling", StepKind.SIBLING, "Sibling")
                RelationType.FRIEND_OF -> Quad(StepKind.FRIEND, "Friend", StepKind.FRIEND, "Friend")
                RelationType.CLASSMATE_OF -> Quad(StepKind.CLASSMATE, "Classmate", StepKind.CLASSMATE, "Classmate")
                RelationType.COLLEAGUE_OF -> Quad(StepKind.COLLEAGUE, "Colleague", StepKind.COLLEAGUE, "Colleague")
                RelationType.MENTOR_OF -> Quad(StepKind.MENTEE, "Mentee", StepKind.MENTOR, "Mentor")
                RelationType.NEIGHBOR_OF -> Quad(StepKind.NEIGHBOR, "Neighbor", StepKind.NEIGHBOR, "Neighbor")
                RelationType.CUSTOM -> {
                    val norm = RelationInferenceEngine.normalizeEdge(edge)
                    when (norm?.role) {
                        SemanticRole.PARENT -> {
                            if (norm.fromId == edge.sourceId) {
                                Quad(StepKind.CHILD, edge.customForwardLabel.ifBlank { "Child" }, StepKind.PARENT, edge.customInverseLabel.ifBlank { "Parent" })
                            } else {
                                Quad(StepKind.PARENT, edge.customForwardLabel.ifBlank { "Parent" }, StepKind.CHILD, edge.customInverseLabel.ifBlank { "Child" })
                            }
                        }
                        SemanticRole.FULL_SIBLING -> Quad(StepKind.SIBLING, "Sibling", StepKind.SIBLING, "Sibling")
                        SemanticRole.SPOUSE -> Quad(StepKind.SPOUSE, "Spouse", StepKind.SPOUSE, "Spouse")
                        else -> Quad(
                            StepKind.CUSTOM,
                            edge.customForwardLabel.ifBlank { "Connected" },
                            StepKind.CUSTOM,
                            edge.customInverseLabel.ifBlank { "Connected" }
                        )
                    }
                }
            }

            adj.getOrPut(edge.sourceId) { mutableListOf() }.add(
                PathStep(
                    fromId = edge.sourceId,
                    toId = edge.targetId,
                    edgeId = edge.id,
                    kind = forwardKind,
                    relationLabel = forwardLabel,
                    targetGender = targetGender
                )
            )
            adj.getOrPut(edge.targetId) { mutableListOf() }.add(
                PathStep(
                    fromId = edge.targetId,
                    toId = edge.sourceId,
                    edgeId = edge.id,
                    kind = reverseKind,
                    relationLabel = reverseLabel,
                    targetGender = sourceGender
                )
            )
        }

        // Prioritize family edges over social edges when BFS breaks equal-hop ties
        return adj.mapValues { (_, list) ->
            list.sortedBy { edgePriority(it.kind) }
        }
    }

    private fun edgePriority(kind: StepKind): Int = when (kind) {
        StepKind.PARENT, StepKind.CHILD, StepKind.SIBLING, StepKind.SPOUSE -> 0
        StepKind.FRIEND, StepKind.CLASSMATE, StepKind.COLLEAGUE, StepKind.MENTOR, StepKind.MENTEE, StepKind.NEIGHBOR -> 1
        StepKind.CUSTOM -> 2
    }

    /**
     * Collapses consecutive [PARENT, CHILD] hops into a single [SIBLING] token so
     * shared-parent paths resolve naturally (Sibling, Uncle/Aunt, Nephew/Niece, Cousin).
     */
    private fun reduceSiblingTokens(steps: List<PathStep>): List<ReducedToken> {
        val tokens = steps.map {
            ReducedToken(
                kind = it.kind,
                targetGender = it.targetGender,
                customLabel = it.relationLabel
            )
        }.toMutableList()

        var changed = true
        while (changed) {
            changed = false
            for (i in 0 until tokens.size - 1) {
                if (tokens[i].kind == StepKind.PARENT && tokens[i + 1].kind == StepKind.CHILD) {
                    val siblingGender = tokens[i + 1].targetGender
                    tokens[i] = ReducedToken(
                        kind = StepKind.SIBLING,
                        targetGender = siblingGender,
                        customLabel = genderedSibling(siblingGender)
                    )
                    tokens.removeAt(i + 1)
                    changed = true
                    break
                }
            }
        }
        return tokens
    }

    private fun resolveKinshipTitle(tokens: List<ReducedToken>, targetGender: Gender): String {
        if (tokens.isEmpty()) return "Self"
        val kinds = tokens.map { it.kind }

        if (kinds.size == 1) {
            return singleStepTitle(tokens[0])
        }

        // Pure ancestor chain: Parent -> Parent -> ...
        if (kinds.all { it == StepKind.PARENT }) {
            return when (kinds.size) {
                2 -> genderedGrandparent(targetGender)
                else -> "Great-".repeat(kinds.size - 2) + genderedGrandparent(targetGender)
            }
        }

        // Pure descendant chain: Child -> Child -> ...
        if (kinds.all { it == StepKind.CHILD }) {
            return when (kinds.size) {
                2 -> genderedGrandchild(targetGender)
                else -> "Great-".repeat(kinds.size - 2) + genderedGrandchild(targetGender)
            }
        }

        // In-laws & step relations
        when (kinds) {
            listOf(StepKind.SPOUSE, StepKind.PARENT) -> return genderedParentInLaw(targetGender)
            listOf(StepKind.SPOUSE, StepKind.SIBLING) -> return genderedSiblingInLaw(targetGender)
            listOf(StepKind.SIBLING, StepKind.SPOUSE) -> return genderedSiblingInLaw(targetGender)
            listOf(StepKind.CHILD, StepKind.SPOUSE) -> return genderedChildInLaw(targetGender)
            listOf(StepKind.PARENT, StepKind.SPOUSE) -> return genderedStepParent(targetGender)
            listOf(StepKind.SPOUSE, StepKind.CHILD) -> return genderedStepChild(targetGender)
            listOf(StepKind.SPOUSE, StepKind.PARENT, StepKind.PARENT) -> {
                return "${genderedGrandparent(targetGender)}-in-law"
            }
        }

        // Consanguineous family via single SIBLING pivot: [PARENT*up, SIBLING, CHILD*down]
        val siblingIndices = kinds.indices.filter { kinds[it] == StepKind.SIBLING }
        if (siblingIndices.size == 1) {
            val sIdx = siblingIndices[0]
            val beforeAllParents = (0 until sIdx).all { kinds[it] == StepKind.PARENT }
            val afterAllChildren = (sIdx + 1 until kinds.size).all { kinds[it] == StepKind.CHILD }
            if (beforeAllParents && afterAllChildren) {
                val up = sIdx
                val down = kinds.size - sIdx - 1
                return when {
                    up == 0 && down == 0 -> genderedSibling(targetGender)
                    up >= 1 && down == 0 -> {
                        val prefix = if (up == 1) "" else "Great-".repeat(up - 1)
                        prefix + genderedPibling(targetGender)
                    }
                    up == 0 && down >= 1 -> {
                        val base = genderedNibling(targetGender)
                        when (down) {
                            1 -> base
                            2 -> "Grand${base.lowercase()}"
                            else -> "Great-".repeat(down - 2) + "Grand${base.lowercase()}"
                        }
                    }
                    else -> {
                        val degree = minOf(up, down)
                        val removed = abs(up - down)
                        val ordinal = ordinalWord(degree)
                        val removedSuffix = when (removed) {
                            0 -> ""
                            1 -> " Once Removed"
                            2 -> " Twice Removed"
                            else -> " $removed Times Removed"
                        }
                        "$ordinal Cousin$removedSuffix"
                    }
                }
            }
        }

        // Uncle/Aunt's spouse -> Aunt/Uncle by marriage (Wait: keep clear chain or title)
        if (kinds.size == 3 && kinds[0] == StepKind.PARENT && kinds[1] == StepKind.SIBLING && kinds[2] == StepKind.SPOUSE) {
            return "${genderedPibling(targetGender)} (by marriage)"
        }

        // Fallback: readable chain of step labels
        return tokens.joinToString(" → ") { tokenDisplayLabel(it) }
    }

    private fun buildHumanSummary(fromDisplayName: String, tokens: List<ReducedToken>): String {
        if (tokens.isEmpty()) return fromDisplayName
        val chain = tokens.joinToString(" → ") { tokenDisplayLabel(it) }
        return "$fromDisplayName → $chain"
    }

    private fun singleStepTitle(token: ReducedToken): String = when (token.kind) {
        StepKind.PARENT -> genderedParent(token.targetGender)
        StepKind.CHILD -> genderedChild(token.targetGender)
        StepKind.SPOUSE -> "Spouse"
        StepKind.SIBLING -> genderedSibling(token.targetGender)
        StepKind.FRIEND -> "Friend"
        StepKind.CLASSMATE -> "Classmate"
        StepKind.COLLEAGUE -> "Colleague"
        StepKind.MENTOR -> "Mentor"
        StepKind.MENTEE -> "Mentee"
        StepKind.NEIGHBOR -> "Neighbor"
        StepKind.CUSTOM -> token.customLabel.ifBlank { "Custom Relation" }
    }

    private fun tokenDisplayLabel(token: ReducedToken): String = singleStepTitle(token)

    private fun genderedParent(g: Gender): String = when (g) {
        Gender.MALE -> "Father"
        Gender.FEMALE -> "Mother"
        else -> "Parent"
    }

    private fun genderedChild(g: Gender): String = when (g) {
        Gender.MALE -> "Son"
        Gender.FEMALE -> "Daughter"
        else -> "Child"
    }

    private fun genderedSibling(g: Gender): String = when (g) {
        Gender.MALE -> "Brother"
        Gender.FEMALE -> "Sister"
        else -> "Sibling"
    }

    private fun genderedGrandparent(g: Gender): String = when (g) {
        Gender.MALE -> "Grandfather"
        Gender.FEMALE -> "Grandmother"
        else -> "Grandparent"
    }

    private fun genderedGrandchild(g: Gender): String = when (g) {
        Gender.MALE -> "Grandson"
        Gender.FEMALE -> "Granddaughter"
        else -> "Grandchild"
    }

    private fun genderedPibling(g: Gender): String = when (g) {
        Gender.MALE -> "Uncle"
        Gender.FEMALE -> "Aunt"
        else -> "Pibling"
    }

    private fun genderedNibling(g: Gender): String = when (g) {
        Gender.MALE -> "Nephew"
        Gender.FEMALE -> "Niece"
        else -> "Nibling"
    }

    private fun genderedParentInLaw(g: Gender): String = when (g) {
        Gender.MALE -> "Father-in-law"
        Gender.FEMALE -> "Mother-in-law"
        else -> "Parent-in-law"
    }

    private fun genderedSiblingInLaw(g: Gender): String = when (g) {
        Gender.MALE -> "Brother-in-law"
        Gender.FEMALE -> "Sister-in-law"
        else -> "Sibling-in-law"
    }

    private fun genderedChildInLaw(g: Gender): String = when (g) {
        Gender.MALE -> "Son-in-law"
        Gender.FEMALE -> "Daughter-in-law"
        else -> "Child-in-law"
    }

    private fun genderedStepParent(g: Gender): String = when (g) {
        Gender.MALE -> "Stepfather"
        Gender.FEMALE -> "Stepmother"
        else -> "Stepparent"
    }

    private fun genderedStepChild(g: Gender): String = when (g) {
        Gender.MALE -> "Stepson"
        Gender.FEMALE -> "Stepdaughter"
        else -> "Stepchild"
    }

    private fun ordinalWord(n: Int): String = when (n) {
        1 -> "First"
        2 -> "Second"
        3 -> "Third"
        4 -> "Fourth"
        5 -> "Fifth"
        else -> "${n}th"
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
