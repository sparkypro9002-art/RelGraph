package com.relgraph.app.domain.inference

import com.relgraph.app.domain.model.Gender
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType

enum class SemanticRole(val isDirected: Boolean) {
    PARENT(true),
    CHILD(true),
    FULL_SIBLING(false),
    HALF_SIBLING(false),
    STEP_SIBLING(false),
    SPOUSE(false),
    PARTNER(false),
    OTHER(false)
}

enum class PredictionConfidence(val rank: Int, val label: String) {
    HIGH(0, "High"),
    MEDIUM(1, "Medium"),
    LOW(2, "Low")
}

data class NormalizedRelation(
    val edgeId: String,
    val role: SemanticRole,
    val fromId: String,
    val toId: String,
    val isSymmetric: Boolean
)

data class PredictedRelation(
    val canonicalKey: String,
    val role: SemanticRole,
    val fromId: String,
    val toId: String,
    val suggestedType: RelationType,
    val suggestedForwardLabel: String,
    val suggestedInverseLabel: String,
    val isSymmetric: Boolean,
    val confidence: PredictionConfidence,
    val reasonText: String,
    val evidenceEdgeIds: List<String>,
    val isStepParentSuggestion: Boolean = false
)

/**
 * Pure-Kotlin fixed-point relation inference engine (ZERO Android imports).
 * Normalizes seeded and custom labels direction-agnostically, respects dismissals,
 * enforces ancestor-cycle and self-edge guardrails, and caps work at 5 passes / 200 items.
 */
object RelationInferenceEngine {
    const val MAX_PASSES = 5
    const val MAX_SUGGESTIONS = 200

    private val parentForwardPhrases = setOf(
        "parent of", "parent", "father of", "father", "mother of", "mother",
        "dad of", "dad", "mom of", "mom", "papa of", "papa", "mama of", "mama",
        "appa of", "appa", "amma of", "amma",
        "adoptive parent of", "adoptive father of", "adoptive mother of",
        "biological parent of", "biological father of", "biological mother of"
    )

    private val childForwardPhrases = setOf(
        "child of", "child", "son of", "son", "daughter of", "daughter",
        "kid of", "kid",
        "adopted child of", "adopted son of", "adopted daughter of",
        "biological child of", "biological son of", "biological daughter of"
    )

    private val halfSiblingPhrases = setOf(
        "half-sibling of", "half sibling of", "half-sibling", "half sibling",
        "half-brother of", "half brother of", "half-brother", "half brother",
        "half-sister of", "half sister of", "half-sister", "half sister"
    )

    private val stepSiblingPhrases = setOf(
        "step-sibling of", "step sibling of", "step-sibling", "step sibling",
        "step-brother of", "step brother of", "step-brother", "step brother",
        "step-sister of", "step sister of", "step-sister", "step sister"
    )

    private val fullSiblingPhrases = setOf(
        "sibling of", "sibling", "full sibling of", "full-sibling of", "full sibling", "full-sibling",
        "brother of", "brother", "sister of", "sister", "bro of", "bro", "sis of", "sis"
    )

    private val spousePhrases = setOf(
        "spouse of", "spouse", "husband of", "husband", "wife of", "wife",
        "married to", "married"
    )

    private val partnerPhrases = setOf(
        "partner of", "partner", "co-parent of", "co parent of", "coparent of",
        "co-parent", "co parent", "coparent",
        "fiance of", "fiancé of", "fiancee of", "fiancée of"
    )

    fun canonicalKey(role: SemanticRole, fromId: String, toId: String): String {
        return when (role) {
            SemanticRole.PARENT -> "PARENT:$fromId:$toId"
            SemanticRole.CHILD -> "PARENT:$toId:$fromId"
            SemanticRole.FULL_SIBLING,
            SemanticRole.HALF_SIBLING,
            SemanticRole.STEP_SIBLING,
            SemanticRole.SPOUSE,
            SemanticRole.PARTNER -> {
                val (a, b) = orderedPair(fromId, toId)
                "${role.name}:$a:$b"
            }
            SemanticRole.OTHER -> "OTHER:$fromId:$toId"
        }
    }

    fun normalizeLabelRole(forwardLabel: String, inverseLabel: String): Pair<SemanticRole, Boolean> {
        val fwd = normalizePhrase(forwardLabel)
        val inv = normalizePhrase(inverseLabel)

        classifyPhrase(fwd)?.let { return it }

        // Fallback to inverse label (inverted direction if directed)
        val invClassified = classifyPhrase(inv)
        if (invClassified != null) {
            val (role, _) = invClassified
            return when (role) {
                SemanticRole.PARENT -> SemanticRole.CHILD to true
                SemanticRole.CHILD -> SemanticRole.PARENT to true
                else -> role to false
            }
        }
        return SemanticRole.OTHER to false
    }

    private fun classifyPhrase(phrase: String): Pair<SemanticRole, Boolean>? {
        if (phrase.isEmpty()) return null
        return when {
            phrase in halfSiblingPhrases -> SemanticRole.HALF_SIBLING to false
            phrase in stepSiblingPhrases -> SemanticRole.STEP_SIBLING to false
            phrase in parentForwardPhrases -> SemanticRole.PARENT to false
            phrase in childForwardPhrases -> SemanticRole.CHILD to true // child(s->t) == parent(t->s)
            phrase in fullSiblingPhrases -> SemanticRole.FULL_SIBLING to false
            phrase in spousePhrases -> SemanticRole.SPOUSE to false
            phrase in partnerPhrases -> SemanticRole.PARTNER to false
            else -> null
        }
    }

    fun normalizeEdge(edge: RelationEdge): NormalizedRelation? {
        if (edge.sourceId == edge.targetId) return null
        return when (edge.type) {
            RelationType.PARENT_OF -> NormalizedRelation(
                edgeId = edge.id,
                role = SemanticRole.PARENT,
                fromId = edge.sourceId,
                toId = edge.targetId,
                isSymmetric = false
            )
            RelationType.SPOUSE_OF -> {
                val (a, b) = orderedPair(edge.sourceId, edge.targetId)
                NormalizedRelation(edge.id, SemanticRole.SPOUSE, a, b, isSymmetric = true)
            }
            RelationType.SIBLING_OF -> {
                val (a, b) = orderedPair(edge.sourceId, edge.targetId)
                NormalizedRelation(edge.id, SemanticRole.FULL_SIBLING, a, b, isSymmetric = true)
            }
            RelationType.CUSTOM -> {
                val (role, flipDirection) = normalizeLabelRole(edge.customForwardLabel, edge.customInverseLabel)
                when (role) {
                    SemanticRole.PARENT -> {
                        val (p, c) = if (flipDirection) edge.targetId to edge.sourceId else edge.sourceId to edge.targetId
                        NormalizedRelation(edge.id, SemanticRole.PARENT, p, c, isSymmetric = false)
                    }
                    SemanticRole.CHILD -> {
                        val parentId = if (flipDirection) edge.targetId else edge.sourceId
                        val childId = if (flipDirection) edge.sourceId else edge.targetId
                        NormalizedRelation(edge.id, SemanticRole.PARENT, parentId, childId, isSymmetric = false)
                    }
                    SemanticRole.FULL_SIBLING,
                    SemanticRole.HALF_SIBLING,
                    SemanticRole.STEP_SIBLING,
                    SemanticRole.SPOUSE,
                    SemanticRole.PARTNER -> {
                        val (a, b) = orderedPair(edge.sourceId, edge.targetId)
                        NormalizedRelation(edge.id, role, a, b, isSymmetric = true)
                    }
                    SemanticRole.OTHER -> NormalizedRelation(
                        edgeId = edge.id,
                        role = SemanticRole.OTHER,
                        fromId = edge.sourceId,
                        toId = edge.targetId,
                        isSymmetric = false
                    )
                }
            }
            else -> null
        }
    }

    /**
     * Quick check used by RelationValidator and GraphLayoutEngine to determine if any edge
     * expresses a semantic parent -> child link (returning parentId to childId) or null.
     */
    fun asParentChildPair(edge: RelationEdge): Pair<String, String>? {
        val norm = normalizeEdge(edge) ?: return null
        return if (norm.role == SemanticRole.PARENT) norm.fromId to norm.toId else null
    }

    fun computePredictions(
        nodes: List<PersonNode>,
        edges: List<RelationEdge>,
        dismissedCanonicalKeys: Set<String> = emptySet(),
        maxPasses: Int = MAX_PASSES,
        maxSuggestions: Int = MAX_SUGGESTIONS
    ): List<PredictedRelation> {
        if (nodes.isEmpty() || edges.isEmpty()) return emptyList()
        val nodeMap = nodes.associateBy { it.id }

        val confirmedNormalized = edges.mapNotNull { normalizeEdge(it) }
            .filter { nodeMap.containsKey(it.fromId) && nodeMap.containsKey(it.toId) && it.role != SemanticRole.OTHER }

        val existingKeys = mutableSetOf<String>()
        val workingParents = mutableMapOf<String, MutableSet<String>>() // child -> parents
        val workingChildren = mutableMapOf<String, MutableSet<String>>() // parent -> children
        val workingFullSiblings = mutableMapOf<String, MutableSet<String>>()
        val workingSpouses = mutableMapOf<String, MutableSet<String>>()
        val workingPartnersOrSpouses = mutableSetOf<Pair<String, String>>()
        val existingEdgeIdForKey = mutableMapOf<String, String>()
        val knownAnySiblingPairs = mutableSetOf<Pair<String, String>>()

        // Track non-direct existing relation pairs so we never suggest a duplicate of HALF/STEP/existing inverse
        val confirmedParentPairs = mutableSetOf<Pair<String, String>>()
        val confirmedStepParentPairs = mutableSetOf<Pair<String, String>>()
        for (raw in edges) {
            if (raw.type == RelationType.CUSTOM) {
                val f = normalizePhrase(raw.customForwardLabel)
                val i = normalizePhrase(raw.customInverseLabel)
                if (f.contains("step-parent") || f.contains("step parent") || f.contains("stepfather") || f.contains("stepmother")) {
                    confirmedStepParentPairs.add(raw.sourceId to raw.targetId)
                }
                if (i.contains("step-parent") || i.contains("step parent") || i.contains("stepfather") || i.contains("stepmother")) {
                    confirmedStepParentPairs.add(raw.targetId to raw.sourceId)
                }
            }
        }

        for (rel in confirmedNormalized) {
            val key = canonicalKey(rel.role, rel.fromId, rel.toId)
            existingKeys.add(key)
            existingEdgeIdForKey.putIfAbsent(key, rel.edgeId)
            when (rel.role) {
                SemanticRole.PARENT -> {
                    workingParents.getOrPut(rel.toId) { mutableSetOf() }.add(rel.fromId)
                    workingChildren.getOrPut(rel.fromId) { mutableSetOf() }.add(rel.toId)
                    confirmedParentPairs.add(rel.fromId to rel.toId)
                }
                SemanticRole.FULL_SIBLING -> {
                    workingFullSiblings.getOrPut(rel.fromId) { mutableSetOf() }.add(rel.toId)
                    workingFullSiblings.getOrPut(rel.toId) { mutableSetOf() }.add(rel.fromId)
                    knownAnySiblingPairs.add(orderedPair(rel.fromId, rel.toId))
                }
                SemanticRole.HALF_SIBLING, SemanticRole.STEP_SIBLING -> {
                    knownAnySiblingPairs.add(orderedPair(rel.fromId, rel.toId))
                }
                SemanticRole.SPOUSE -> {
                    workingSpouses.getOrPut(rel.fromId) { mutableSetOf() }.add(rel.toId)
                    workingSpouses.getOrPut(rel.toId) { mutableSetOf() }.add(rel.fromId)
                    workingPartnersOrSpouses.add(orderedPair(rel.fromId, rel.toId))
                }
                SemanticRole.PARTNER -> {
                    workingPartnersOrSpouses.add(orderedPair(rel.fromId, rel.toId))
                }
                else -> Unit
            }
        }

        val predictions = linkedMapOf<String, PredictedRelation>()
        val safePasses = maxPasses.coerceIn(1, MAX_PASSES)
        val safeLimit = maxSuggestions.coerceIn(1, MAX_SUGGESTIONS)
        val nameCache = nodeMap.mapValues { (_, node) ->
            node.displayLabel.ifBlank { node.fullName.ifBlank { "Unknown" } }
        }

        // Memoized ancestor reachability cache invalidated only when a parent edge is added
        val ancestorCache = mutableMapOf<String, Set<String>>()

        fun nameOf(id: String): String = nameCache[id] ?: "Unknown"

        fun ancestorsOf(nodeId: String): Set<String> {
            ancestorCache[nodeId]?.let { return it }
            val visited = HashSet<String>()
            val queue = ArrayDeque<String>()
            queue.addLast(nodeId)
            while (queue.isNotEmpty()) {
                val curr = queue.removeFirst()
                val parents = workingParents[curr] ?: continue
                for (anc in parents) {
                    if (visited.add(anc)) {
                        queue.addLast(anc)
                    }
                }
            }
            ancestorCache[nodeId] = visited
            return visited
        }

        fun isBlockedByCycle(parentId: String, childId: String): Boolean {
            if (parentId == childId) return true
            return childId in ancestorsOf(parentId)
        }

        fun evidenceFor(key: String): List<String> {
            existingEdgeIdForKey[key]?.let { return listOf(it) }
            predictions[key]?.let { return it.evidenceEdgeIds }
            return emptyList()
        }

        for (pass in 0 until safePasses) {
            if (predictions.size >= safeLimit) break
            var addedHighThisPass = false
            val newHighRelations = mutableListOf<PredictedRelation>()

            // Rule 1: FULL_SIBLING(A, B) + PARENT(P -> A) => PARENT(P -> B) [HIGH]
            val sibSnapshot = workingFullSiblings.mapValues { it.value.toList() }
            for ((a, siblings) in sibSnapshot) {
                val parentsOfA = workingParents[a]?.toList().orEmpty()
                if (parentsOfA.isEmpty()) continue
                for (b in siblings) {
                    if (a == b) continue
                    val sibKey = canonicalKey(SemanticRole.FULL_SIBLING, a, b)
                    for (p in parentsOfA) {
                        if (p == b) continue
                        val targetKey = canonicalKey(SemanticRole.PARENT, p, b)
                        if (targetKey in existingKeys || targetKey in predictions || targetKey in dismissedCanonicalKeys) continue
                        if ((b to p) in confirmedParentPairs) continue // inverse exists
                        if (isBlockedByCycle(p, b)) continue

                        val targetGender = nodeMap[b]?.gender ?: Gender.UNSPECIFIED
                        val (fwd, inv, type) = when (targetGender) {
                            Gender.MALE -> Triple("Parent of", "Son of", RelationType.CUSTOM)
                            Gender.FEMALE -> Triple("Parent of", "Daughter of", RelationType.CUSTOM)
                            else -> Triple("Parent of", "Child of", RelationType.PARENT_OF)
                        }
                        val parentKey = canonicalKey(SemanticRole.PARENT, p, a)
                        val evidence = (evidenceFor(sibKey) + evidenceFor(parentKey)).distinct()
                        val pred = PredictedRelation(
                            canonicalKey = targetKey,
                            role = SemanticRole.PARENT,
                            fromId = p,
                            toId = b,
                            suggestedType = type,
                            suggestedForwardLabel = fwd,
                            suggestedInverseLabel = inv,
                            isSymmetric = false,
                            confidence = PredictionConfidence.HIGH,
                            reasonText = "${nameOf(a)} is a sibling of ${nameOf(b)}, and ${nameOf(p)} is a parent of ${nameOf(a)}",
                            evidenceEdgeIds = evidence
                        )
                        predictions[targetKey] = pred
                        newHighRelations.add(pred)
                        addedHighThisPass = true
                        if (predictions.size >= safeLimit) break
                    }
                    if (predictions.size >= safeLimit) break
                }
                if (predictions.size >= safeLimit) break
            }

            // Rule 2: PARENT(P -> A) + PARENT(P -> B) => FULL_SIBLING or HALF_SIBLING(A, B) [HIGH]
            if (predictions.size < safeLimit) {
                val childrenSnapshot = workingChildren.mapValues { it.value.toList().sorted() }
                for ((p, children) in childrenSnapshot) {
                    if (children.size < 2) continue
                    for (i in 0 until children.size) {
                        for (j in i + 1 until children.size) {
                            val a = children[i]
                            val b = children[j]
                            if (a == b) continue
                            val pair = orderedPair(a, b)
                            if (pair in knownAnySiblingPairs) continue

                            val parentsA = workingParents[a].orEmpty() - p
                            val parentsB = workingParents[b].orEmpty() - p
                            val distinctSecondParents = parentsA.isNotEmpty() &&
                                parentsB.isNotEmpty() &&
                                parentsA.intersect(parentsB).isEmpty()
                            val role = if (distinctSecondParents) SemanticRole.HALF_SIBLING else SemanticRole.FULL_SIBLING
                            val key = canonicalKey(role, pair.first, pair.second)
                            val altKey = canonicalKey(
                                if (role == SemanticRole.FULL_SIBLING) SemanticRole.HALF_SIBLING else SemanticRole.FULL_SIBLING,
                                pair.first,
                                pair.second
                            )
                            if (key in existingKeys || altKey in existingKeys || key in predictions || altKey in predictions || key in dismissedCanonicalKeys) continue

                            val ev1 = evidenceFor(canonicalKey(SemanticRole.PARENT, p, a))
                            val ev2 = evidenceFor(canonicalKey(SemanticRole.PARENT, p, b))
                            val pred = if (role == SemanticRole.HALF_SIBLING) {
                                PredictedRelation(
                                    canonicalKey = key,
                                    role = SemanticRole.HALF_SIBLING,
                                    fromId = pair.first,
                                    toId = pair.second,
                                    suggestedType = RelationType.CUSTOM,
                                    suggestedForwardLabel = "Half-sibling of",
                                    suggestedInverseLabel = "Half-sibling of",
                                    isSymmetric = true,
                                    confidence = PredictionConfidence.HIGH,
                                    reasonText = "${nameOf(a)} and ${nameOf(b)} share parent ${nameOf(p)} but have different other known parents",
                                    evidenceEdgeIds = (ev1 + ev2).distinct()
                                )
                            } else {
                                PredictedRelation(
                                    canonicalKey = key,
                                    role = SemanticRole.FULL_SIBLING,
                                    fromId = pair.first,
                                    toId = pair.second,
                                    suggestedType = RelationType.SIBLING_OF,
                                    suggestedForwardLabel = "Sibling of",
                                    suggestedInverseLabel = "Sibling of",
                                    isSymmetric = true,
                                    confidence = PredictionConfidence.HIGH,
                                    reasonText = "${nameOf(a)} and ${nameOf(b)} share parent ${nameOf(p)}",
                                    evidenceEdgeIds = (ev1 + ev2).distinct()
                                )
                            }
                            predictions[key] = pred
                            if (role == SemanticRole.FULL_SIBLING) {
                                newHighRelations.add(pred)
                            }
                            knownAnySiblingPairs.add(pair)
                            addedHighThisPass = true
                            if (predictions.size >= safeLimit) break
                        }
                        if (predictions.size >= safeLimit) break
                    }
                    if (predictions.size >= safeLimit) break
                }
            }

            // Rule 3: FULL_SIBLING(A, B) + FULL_SIBLING(B, C) => FULL_SIBLING(A, C) [HIGH]
            if (predictions.size < safeLimit) {
                val sibSnap2 = workingFullSiblings.mapValues { it.value.toList().sorted() }
                for ((b, bSiblings) in sibSnap2) {
                    if (bSiblings.size < 2) continue
                    for (i in 0 until bSiblings.size) {
                        for (j in i + 1 until bSiblings.size) {
                            val a = bSiblings[i]
                            val c = bSiblings[j]
                            if (a == c) continue
                            val pair = orderedPair(a, c)
                            if (pair in knownAnySiblingPairs) continue
                            val key = canonicalKey(SemanticRole.FULL_SIBLING, pair.first, pair.second)
                            if (key in existingKeys || key in predictions || key in dismissedCanonicalKeys) continue

                            val ev1 = evidenceFor(canonicalKey(SemanticRole.FULL_SIBLING, a, b))
                            val ev2 = evidenceFor(canonicalKey(SemanticRole.FULL_SIBLING, b, c))
                            val pred = PredictedRelation(
                                canonicalKey = key,
                                role = SemanticRole.FULL_SIBLING,
                                fromId = pair.first,
                                toId = pair.second,
                                suggestedType = RelationType.SIBLING_OF,
                                suggestedForwardLabel = "Sibling of",
                                suggestedInverseLabel = "Sibling of",
                                isSymmetric = true,
                                confidence = PredictionConfidence.HIGH,
                                reasonText = "${nameOf(a)} and ${nameOf(c)} are both full siblings of ${nameOf(b)}",
                                evidenceEdgeIds = (ev1 + ev2).distinct()
                            )
                            predictions[key] = pred
                            newHighRelations.add(pred)
                            knownAnySiblingPairs.add(pair)
                            addedHighThisPass = true
                            if (predictions.size >= safeLimit) break
                        }
                        if (predictions.size >= safeLimit) break
                    }
                    if (predictions.size >= safeLimit) break
                }
            }

            // Commit HIGH predictions into working graph for next fixed-point pass
            for (pred in newHighRelations) {
                when (pred.role) {
                    SemanticRole.PARENT -> {
                        if (!isBlockedByCycle(pred.fromId, pred.toId)) {
                            workingParents.getOrPut(pred.toId) { mutableSetOf() }.add(pred.fromId)
                            workingChildren.getOrPut(pred.fromId) { mutableSetOf() }.add(pred.toId)
                            ancestorCache.clear()
                        }
                    }
                    SemanticRole.FULL_SIBLING -> {
                        workingFullSiblings.getOrPut(pred.fromId) { mutableSetOf() }.add(pred.toId)
                        workingFullSiblings.getOrPut(pred.toId) { mutableSetOf() }.add(pred.fromId)
                    }
                    else -> Unit
                }
            }

            if (!addedHighThisPass) break
        }

        // Single pass for MEDIUM (Co-parent -> Partner/Co-parent)
        if (predictions.size < safeLimit) {
            for ((childId, parentsSet) in workingParents) {
                val parents = parentsSet.toList().sorted()
                if (parents.size < 2) continue
                for (i in 0 until parents.size) {
                    for (j in i + 1 until parents.size) {
                        val p1 = parents[i]
                        val p2 = parents[j]
                        val pair = orderedPair(p1, p2)
                        if (pair in workingPartnersOrSpouses) continue
                        val key = canonicalKey(SemanticRole.PARTNER, pair.first, pair.second)
                        val spouseKey = canonicalKey(SemanticRole.SPOUSE, pair.first, pair.second)
                        if (key in existingKeys || spouseKey in existingKeys || key in predictions || key in dismissedCanonicalKeys) continue

                        val ev1 = evidenceFor(canonicalKey(SemanticRole.PARENT, p1, childId))
                        val ev2 = evidenceFor(canonicalKey(SemanticRole.PARENT, p2, childId))
                        predictions[key] = PredictedRelation(
                            canonicalKey = key,
                            role = SemanticRole.PARTNER,
                            fromId = pair.first,
                            toId = pair.second,
                            suggestedType = RelationType.CUSTOM,
                            suggestedForwardLabel = "Co-parent of",
                            suggestedInverseLabel = "Co-parent of",
                            isSymmetric = true,
                            confidence = PredictionConfidence.MEDIUM,
                            reasonText = "${nameOf(p1)} and ${nameOf(p2)} are both listed as parents of ${nameOf(childId)}",
                            evidenceEdgeIds = (ev1 + ev2).distinct()
                        )
                        workingPartnersOrSpouses.add(pair)
                        if (predictions.size >= safeLimit) break
                    }
                    if (predictions.size >= safeLimit) break
                }
                if (predictions.size >= safeLimit) break
            }
        }

        // Single pass for LOW (Spouse of Parent -> Step-parent / Parent check)
        if (predictions.size < safeLimit) {
            for ((childId, parentsSet) in workingParents) {
                for (p in parentsSet) {
                    val spouses = workingSpouses[p].orEmpty()
                    for (s in spouses) {
                        if (s == childId || s in parentsSet) continue
                        if ((s to childId) in confirmedParentPairs || (childId to s) in confirmedParentPairs) continue
                        if ((s to childId) in confirmedStepParentPairs) continue
                        val key = canonicalKey(SemanticRole.PARENT, s, childId)
                        if (key in existingKeys || key in predictions || key in dismissedCanonicalKeys) continue
                        if (isBlockedByCycle(s, childId)) continue

                        val ev1 = evidenceFor(canonicalKey(SemanticRole.PARENT, p, childId))
                        val ev2 = evidenceFor(canonicalKey(SemanticRole.SPOUSE, p, s))
                        predictions[key] = PredictedRelation(
                            canonicalKey = key,
                            role = SemanticRole.PARENT,
                            fromId = s,
                            toId = childId,
                            suggestedType = RelationType.CUSTOM,
                            suggestedForwardLabel = "Step-parent of",
                            suggestedInverseLabel = "Step-child of",
                            isSymmetric = false,
                            confidence = PredictionConfidence.LOW,
                            reasonText = "${nameOf(s)} is spouse of ${nameOf(p)}, who is a parent of ${nameOf(childId)}",
                            evidenceEdgeIds = (ev1 + ev2).distinct(),
                            isStepParentSuggestion = true
                        )
                        if (predictions.size >= safeLimit) break
                    }
                    if (predictions.size >= safeLimit) break
                }
                if (predictions.size >= safeLimit) break
            }
        }

        return predictions.values.sortedWith(
            compareBy<PredictedRelation>({ it.confidence.rank }, { it.canonicalKey })
        )
    }

    fun resolveDerivedKinshipLabel(
        nodes: List<PersonNode>,
        edges: List<RelationEdge>,
        fromId: String,
        toId: String,
        fromDisplayName: String = "Me"
    ): String? {
        return com.relgraph.app.domain.graph.PathAndKinshipEngine
            .findShortestPath(nodes, edges, fromId, toId, fromDisplayName)
            ?.kinshipTitle
    }

    fun toRelationEdge(
        workspaceId: String,
        prediction: PredictedRelation,
        edgeId: String,
        origin: String = RelationEdge.ORIGIN_INFERRED_ACCEPTED,
        nowMs: Long = System.currentTimeMillis()
    ): RelationEdge {
        return RelationEdge(
            id = edgeId,
            workspaceId = workspaceId,
            sourceId = prediction.fromId,
            targetId = prediction.toId,
            type = prediction.suggestedType,
            customForwardLabel = if (prediction.suggestedType == RelationType.CUSTOM) prediction.suggestedForwardLabel else "",
            customInverseLabel = if (prediction.suggestedType == RelationType.CUSTOM) prediction.suggestedInverseLabel else "",
            contextNote = "Inferred: ${prediction.reasonText}".take(160),
            origin = origin,
            batchId = null,
            createdAt = nowMs
        )
    }

    private fun orderedPair(a: String, b: String): Pair<String, String> =
        if (a <= b) a to b else b to a

    private fun normalizePhrase(raw: String): String {
        return raw.trim().lowercase().replace(Regex("\\s+"), " ")
    }
}
