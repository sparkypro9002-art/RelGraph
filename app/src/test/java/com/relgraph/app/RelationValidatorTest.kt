package com.relgraph.app

import com.relgraph.app.domain.graph.RelationValidator
import com.relgraph.app.domain.graph.ValidationResult
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RelationValidatorTest {

    private fun edge(
        id: String,
        s: String,
        t: String,
        type: RelationType,
        fwd: String = "",
        inv: String = ""
    ) = RelationEdge(
        id = id,
        workspaceId = "ws-1",
        sourceId = s,
        targetId = t,
        type = type,
        customForwardLabel = fwd,
        customInverseLabel = inv
    )

    @Test
    fun rejectsSelfLoop() {
        val result = RelationValidator.validate(
            existingEdges = emptyList(),
            candidate = edge("e1", "A", "A", RelationType.FRIEND_OF)
        )
        assertTrue(result is ValidationResult.Invalid)
    }

    @Test
    fun rejectsSymmetricDuplicateRegardlessOfDirection() {
        val existing = listOf(edge("e1", "B", "A", RelationType.SPOUSE_OF))
        val norm = RelationValidator.normalizeEdge(existing.first())
        assertEquals("A", norm.sourceId)
        assertEquals("B", norm.targetId)

        val dupForward = RelationValidator.validate(existing, edge("e2", "A", "B", RelationType.SPOUSE_OF))
        val dupReverse = RelationValidator.validate(existing, edge("e3", "B", "A", RelationType.SPOUSE_OF))
        assertTrue(dupForward is ValidationResult.Invalid)
        assertTrue(dupReverse is ValidationResult.Invalid)
    }

    @Test
    fun allowsMultipleDistinctRelationTypesBetweenSamePair() {
        val existing = listOf(edge("e1", "A", "B", RelationType.SIBLING_OF))
        val classmate = RelationValidator.validate(existing, edge("e2", "A", "B", RelationType.CLASSMATE_OF))
        assertTrue(classmate is ValidationResult.Valid)
    }

    @Test
    fun rejectsBlankAndCaseInsensitiveWhitespaceCustomDuplicates() {
        val blankFwd = RelationValidator.validate(
            emptyList(),
            edge("e0", "A", "B", RelationType.CUSTOM, fwd = "   ", inv = "Student")
        )
        assertTrue(blankFwd is ValidationResult.Invalid)

        val existing = listOf(
            RelationValidator.normalizeEdge(
                edge("e1", "A", "B", RelationType.CUSTOM, fwd = "  Coach   Of ", inv = " Trainee ")
            )
        )
        assertEquals("Coach Of", existing[0].customForwardLabel)
        assertEquals("Trainee", existing[0].customInverseLabel)

        val dupSameDir = RelationValidator.validate(
            existing,
            edge("e2", "A", "B", RelationType.CUSTOM, fwd = "coach of", inv = "Player")
        )
        assertTrue(dupSameDir is ValidationResult.Invalid)

        val dupInverseDir = RelationValidator.validate(
            existing,
            edge("e3", "B", "A", RelationType.CUSTOM, fwd = "  trainee  ", inv = "coach   of")
        )
        assertTrue(dupInverseDir is ValidationResult.Invalid)

        val distinctCustom = RelationValidator.validate(
            existing,
            edge("e4", "A", "B", RelationType.CUSTOM, fwd = "Teammate", inv = "Teammate")
        )
        assertTrue(distinctCustom is ValidationResult.Valid)
    }

    @Test
    fun rejectsDirectAndMultiHopAncestorCycles() {
        val existing = listOf(
            edge("e1", "gp", "p", RelationType.PARENT_OF),
            edge("e2", "p", "c", RelationType.PARENT_OF)
        )
        val directReverse = RelationValidator.validate(
            existing,
            edge("e3", "c", "p", RelationType.PARENT_OF)
        )
        assertTrue(directReverse is ValidationResult.Invalid)

        val multiHopReverse = RelationValidator.validate(
            existing,
            edge("e4", "c", "gp", RelationType.PARENT_OF)
        )
        assertTrue(multiHopReverse is ValidationResult.Invalid)
    }

    @Test
    fun allowsValidCousinMarriageAndFriendTriangles() {
        val existing = listOf(
            edge("e1", "gp", "u1", RelationType.PARENT_OF),
            edge("e2", "gp", "u2", RelationType.PARENT_OF),
            edge("e3", "u1", "c1", RelationType.PARENT_OF),
            edge("e4", "u2", "c2", RelationType.PARENT_OF),
            edge("e5", "f1", "f2", RelationType.FRIEND_OF),
            edge("e6", "f2", "f3", RelationType.FRIEND_OF)
        )
        val cousinMarriage = RelationValidator.validate(
            existing,
            edge("e7", "c1", "c2", RelationType.SPOUSE_OF)
        )
        assertTrue(cousinMarriage is ValidationResult.Valid)

        val friendTriangle = RelationValidator.validate(
            existing,
            edge("e8", "f3", "f1", RelationType.FRIEND_OF)
        )
        assertTrue(friendTriangle is ValidationResult.Valid)
    }
}
