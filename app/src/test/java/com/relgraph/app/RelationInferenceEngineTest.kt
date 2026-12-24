package com.relgraph.app

import com.relgraph.app.domain.inference.PredictionConfidence
import com.relgraph.app.domain.inference.RelationInferenceEngine
import com.relgraph.app.domain.inference.SemanticRole
import com.relgraph.app.domain.model.Gender
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelationInferenceEngineTest {

    private fun person(id: String, name: String, gender: Gender = Gender.UNSPECIFIED) =
        PersonNode(id = id, workspaceId = "ws", fullName = name, gender = gender)

    private fun customEdge(id: String, s: String, t: String, fwd: String, inv: String) =
        RelationEdge(
            id = id,
            workspaceId = "ws",
            sourceId = s,
            targetId = t,
            type = RelationType.CUSTOM,
            customForwardLabel = fwd,
            customInverseLabel = inv
        )

    @Test
    fun predictsMissingParentsForSiblingFromBothSonOfAndFatherOf() {
        val nodes = listOf(
            person("alias", "Alias", Gender.MALE),
            person("minu", "Minu", Gender.FEMALE),
            person("edwin", "Edwin", Gender.MALE),
            person("ivani", "Ivani", Gender.UNSPECIFIED)
        )
        // Enter Edwin as "Son of" Alias AND Minu as "Mother of" Edwin (mixed directions!)
        val edges = listOf(
            customEdge("e1", "edwin", "alias", "Son of", "Father of"),
            customEdge("e2", "minu", "edwin", "Mother of", "Son of"),
            RelationEdge(id = "e3", workspaceId = "ws", sourceId = "edwin", targetId = "ivani", type = RelationType.SIBLING_OF)
        )

        val preds = RelationInferenceEngine.computePredictions(nodes, edges)
        val high = preds.filter { it.confidence == PredictionConfidence.HIGH }

        val aliasToIvani = high.firstOrNull { it.role == SemanticRole.PARENT && it.fromId == "alias" && it.toId == "ivani" }
        val minuToIvani = high.firstOrNull { it.role == SemanticRole.PARENT && it.fromId == "minu" && it.toId == "ivani" }
        assertNotNull(aliasToIvani)
        assertNotNull(minuToIvani)
        // Must remain gender-neutral because Ivani's gender is UNSPECIFIED
        assertEquals("Parent of", aliasToIvani?.suggestedForwardLabel)
        assertEquals("Child of", aliasToIvani?.suggestedInverseLabel)
        assertTrue(aliasToIvani?.reasonText?.contains("Edwin") == true)
        assertTrue(aliasToIvani?.reasonText?.contains("Ivani") == true)
        assertTrue(aliasToIvani?.reasonText?.contains("Alias") == true)
    }

    @Test
    fun reverseSharedParentPredictsFullAndHalfSiblings() {
        val nodes = listOf(
            person("alias", "Alias", Gender.MALE),
            person("m1", "Mom1", Gender.FEMALE),
            person("m2", "Mom2", Gender.FEMALE),
            person("edwin", "Edwin", Gender.MALE),
            person("ivani", "Ivani", Gender.FEMALE),
            person("half", "Half", Gender.MALE)
        )
        val edges = listOf(
            customEdge("e1", "alias", "edwin", "Father of", "Son of"),
            customEdge("e2", "alias", "ivani", "Father of", "Daughter of"),
            // Distinct second parents for Edwin and Half -> HALF_SIBLING
            customEdge("e3", "m1", "edwin", "Mother of", "Son of"),
            customEdge("e4", "alias", "half", "Father of", "Son of"),
            customEdge("e5", "m2", "half", "Mother of", "Son of")
        )

        val preds = RelationInferenceEngine.computePredictions(nodes, edges)
        val edwinIvani = preds.firstOrNull {
            setOf(it.fromId, it.toId) == setOf("edwin", "ivani")
        }
        assertEquals(SemanticRole.FULL_SIBLING, edwinIvani?.role)

        val edwinHalf = preds.firstOrNull {
            setOf(it.fromId, it.toId) == setOf("edwin", "half")
        }
        assertEquals(SemanticRole.HALF_SIBLING, edwinHalf?.role)
    }

    @Test
    fun halfSiblingAndStepSiblingDoNotPropagateOtherParent() {
        val nodes = listOf(
            person("p1", "Parent1", Gender.MALE),
            person("a", "A", Gender.MALE),
            person("b", "B", Gender.FEMALE),
            person("c", "C", Gender.MALE)
        )
        val edges = listOf(
            RelationEdge(id = "e1", workspaceId = "ws", sourceId = "p1", targetId = "a", type = RelationType.PARENT_OF),
            customEdge("e2", "a", "b", "Half-sibling of", "Half-sibling of"),
            customEdge("e3", "a", "c", "Step-sibling of", "Step-sibling of")
        )

        val preds = RelationInferenceEngine.computePredictions(nodes, edges)
        assertTrue(preds.none { it.role == SemanticRole.PARENT && it.toId == "b" })
        assertTrue(preds.none { it.role == SemanticRole.PARENT && it.toId == "c" })
    }

    @Test
    fun multiHopSiblingTransitivityTerminatesCleanly() {
        val nodes = listOf("a", "b", "c", "d").map { person(it, it.uppercase()) }
        val edges = listOf(
            RelationEdge(id = "e1", workspaceId = "ws", sourceId = "a", targetId = "b", type = RelationType.SIBLING_OF),
            RelationEdge(id = "e2", workspaceId = "ws", sourceId = "b", targetId = "c", type = RelationType.SIBLING_OF),
            RelationEdge(id = "e3", workspaceId = "ws", sourceId = "c", targetId = "d", type = RelationType.SIBLING_OF)
        )

        val preds = RelationInferenceEngine.computePredictions(nodes, edges)
        val pairs = preds.filter { it.role == SemanticRole.FULL_SIBLING }.map { setOf(it.fromId, it.toId) }.toSet()
        assertTrue(setOf("a", "c") in pairs)
        assertTrue(setOf("b", "d") in pairs)
        assertTrue(setOf("a", "d") in pairs)
    }

    @Test
    fun dismissedPredictionIsSuppressedAndIsolatedPerProfile() {
        val nodes = listOf(person("p", "Parent"), person("a", "A"), person("b", "B"))
        val edges = listOf(
            RelationEdge(id = "e1", workspaceId = "ws", sourceId = "p", targetId = "a", type = RelationType.PARENT_OF),
            RelationEdge(id = "e2", workspaceId = "ws", sourceId = "a", targetId = "b", type = RelationType.SIBLING_OF)
        )
        val key = RelationInferenceEngine.canonicalKey(SemanticRole.PARENT, "p", "b")

        val profile1Preds = RelationInferenceEngine.computePredictions(nodes, edges, dismissedCanonicalKeys = setOf(key))
        val profile2Preds = RelationInferenceEngine.computePredictions(nodes, edges, dismissedCanonicalKeys = emptySet())

        assertTrue(profile1Preds.none { it.canonicalKey == key })
        assertTrue(profile2Preds.any { it.canonicalKey == key })
    }

    @Test
    fun preventsAncestorCycleInPredictionsAndEmitsCoParentAndStepParentChecks() {
        val nodes = listOf(
            person("gp", "Grandpa", Gender.MALE),
            person("p1", "Mom", Gender.FEMALE),
            person("sp", "StepDad", Gender.MALE),
            person("child", "Child", Gender.FEMALE)
        )
        val edges = listOf(
            // gp -> p1 -> child
            RelationEdge(id = "e1", workspaceId = "ws", sourceId = "gp", targetId = "p1", type = RelationType.PARENT_OF),
            RelationEdge(id = "e2", workspaceId = "ws", sourceId = "p1", targetId = "child", type = RelationType.PARENT_OF),
            // Deliberate weird sibling edge between child and gp must NOT infer child -> parent -> gp
            RelationEdge(id = "e3", workspaceId = "ws", sourceId = "child", targetId = "gp", type = RelationType.SIBLING_OF),
            // Spouse of parent -> LOW step-parent check
            RelationEdge(id = "e4", workspaceId = "ws", sourceId = "p1", targetId = "sp", type = RelationType.SPOUSE_OF)
        )

        val preds = RelationInferenceEngine.computePredictions(nodes, edges)
        assertTrue(preds.none { it.role == SemanticRole.PARENT && it.fromId == "child" && it.toId == "gp" })
        assertTrue(preds.any { it.confidence == PredictionConfidence.LOW && it.fromId == "sp" && it.toId == "child" })

        // Co-parent MEDIUM suggestion
        val coParentPreds = RelationInferenceEngine.computePredictions(
            nodes = listOf(person("a", "A"), person("b", "B"), person("k", "Kid")),
            edges = listOf(
                RelationEdge(id = "x1", workspaceId = "ws", sourceId = "a", targetId = "k", type = RelationType.PARENT_OF),
                RelationEdge(id = "x2", workspaceId = "ws", sourceId = "b", targetId = "k", type = RelationType.PARENT_OF)
            )
        )
        assertTrue(coParentPreds.any { it.confidence == PredictionConfidence.MEDIUM && it.role == SemanticRole.PARTNER })

        // Read-only derived kinship resolution (without the deliberate weird sibling edge e3)
        val familyEdges = edges.filter { it.id != "e3" }
        val derived = RelationInferenceEngine.resolveDerivedKinshipLabel(nodes, familyEdges, "child", "gp")
        assertEquals("Grandfather", derived)
    }
}
