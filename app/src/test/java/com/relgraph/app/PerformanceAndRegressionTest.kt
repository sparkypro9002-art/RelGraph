package com.relgraph.app

import com.relgraph.app.domain.family.ChildDraft
import com.relgraph.app.domain.family.FamilyDraft
import com.relgraph.app.domain.family.FamilyGraphBuilder
import com.relgraph.app.domain.family.MemberDraft
import com.relgraph.app.domain.graph.GraphLayoutEngine
import com.relgraph.app.domain.graph.GraphPoint
import com.relgraph.app.domain.graph.PathAndKinshipEngine
import com.relgraph.app.domain.graph.RelationValidator
import com.relgraph.app.domain.graph.ValidationResult
import com.relgraph.app.domain.inference.RelationInferenceEngine
import com.relgraph.app.domain.model.Gender
import com.relgraph.app.domain.model.LayoutMode
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import com.relgraph.app.domain.search.RelationSearchEngine
import com.relgraph.app.domain.transfer.MergeAndTransferEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceAndRegressionTest {

    @Test
    fun scaleGraph250Nodes500EdgesCompletesBoundedAndFinite() {
        val nodeCount = 250
        val nodes = (0 until nodeCount).map { idx ->
            PersonNode(
                id = "p%03d".format(idx),
                workspaceId = "ws-scale",
                fullName = "Person $idx",
                gender = if (idx % 2 == 0) Gender.MALE else Gender.FEMALE
            )
        }
        val edges = mutableListOf<RelationEdge>()
        var eSeq = 0
        // Build multi-generational tree + sibling/social edges totaling ~500 edges
        for (i in 0 until nodeCount - 1) {
            val type = when {
                i % 5 == 0 -> RelationType.PARENT_OF
                i % 5 == 1 -> RelationType.SIBLING_OF
                i % 5 == 2 -> RelationType.SPOUSE_OF
                else -> RelationType.FRIEND_OF
            }
            edges.add(
                RelationEdge(
                    id = "e${++eSeq}",
                    workspaceId = "ws-scale",
                    sourceId = nodes[i].id,
                    targetId = nodes[i + 1].id,
                    type = type
                )
            )
        }
        for (i in 0 until nodeCount - 11) {
            edges.add(
                RelationEdge(
                    id = "e${++eSeq}",
                    workspaceId = "ws-scale",
                    sourceId = nodes[i].id,
                    targetId = nodes[i + 11].id,
                    type = RelationType.CLASSMATE_OF
                )
            )
            if (edges.size >= 500) break
        }
        var extra = 0
        while (edges.size < 500 && extra + 17 < nodeCount) {
            edges.add(
                RelationEdge(
                    id = "e${++eSeq}",
                    workspaceId = "ws-scale",
                    sourceId = nodes[extra].id,
                    targetId = nodes[extra + 17].id,
                    type = RelationType.COLLEAGUE_OF
                )
            )
            extra++
        }
        assertEquals(500, edges.size)

        val startMs = System.nanoTime() / 1_000_000L

        val preds = RelationInferenceEngine.computePredictions(nodes, edges)
        assertTrue("Predictions must respect cap", preds.size <= RelationInferenceEngine.MAX_SUGGESTIONS)
        assertEquals("Prediction keys must be unique", preds.size, preds.map { it.canonicalKey }.toSet().size)

        val path = PathAndKinshipEngine.findShortestPath(nodes, edges, nodes.first().id, nodes.last().id)
        assertNotNull(path)

        val pinnedId = nodes[0].id
        val pinnedTarget = GraphPoint(123f, -456f)
        val networkLayout = GraphLayoutEngine.computeLayout(
            nodes = nodes,
            edges = edges,
            mode = LayoutMode.NETWORK,
            pinnedPositions = mapOf(pinnedId to pinnedTarget)
        )
        assertEquals(nodeCount, networkLayout.positions.size)
        assertEquals(pinnedTarget, networkLayout.positions[pinnedId])
        networkLayout.positions.values.forEach { pt ->
            assertTrue(pt.x.isFinite() && pt.y.isFinite())
        }

        val treeLayout = GraphLayoutEngine.computeLayout(nodes, edges, LayoutMode.TREE)
        assertEquals(nodeCount, treeLayout.positions.size)
        treeLayout.positions.values.forEach { pt ->
            assertTrue(pt.x.isFinite() && pt.y.isFinite())
        }

        val elapsedMs = System.nanoTime() / 1_000_000L - startMs
        // Generous CI timeout guard against accidental O(N^3) regressions or infinite loops
        assertTrue("Scale benchmark took too long: ${elapsedMs}ms", elapsedMs < 15_000L)
    }

    @Test
    fun doubleSaveIdempotencyAndSymmetricDuplicateGuards() {
        val e1 = RelationEdge(id = "e1", workspaceId = "ws", sourceId = "b", targetId = "a", type = RelationType.FRIEND_OF)
        val e2 = RelationEdge(id = "e2", workspaceId = "ws", sourceId = "a", targetId = "b", type = RelationType.FRIEND_OF)
        val first = RelationValidator.validate(emptyList(), e1)
        assertTrue(first is ValidationResult.Valid)
        val existing = listOf((first as ValidationResult.Valid).normalizedEdge)
        val duplicate = RelationValidator.validate(existing, e2)
        assertTrue(duplicate is ValidationResult.Invalid)

        val p1 = PersonNode(id = "n1", workspaceId = "ws", fullName = "Parent", gender = Gender.FEMALE)
        val c1 = PersonNode(id = "n2", workspaceId = "ws", fullName = "Child", gender = Gender.MALE)
        val draft = FamilyDraft(
            parents = listOf(MemberDraft(existingNodeId = p1.id, name = p1.fullName, gender = p1.gender)),
            children = listOf(ChildDraft(existingNodeId = c1.id, name = c1.fullName, gender = c1.gender))
        )
        val pass1 = FamilyGraphBuilder.buildPreview("ws", draft, listOf(p1, c1), emptyList())
        assertEquals(1, pass1.edgesToCreate.size)
        val pass2 = FamilyGraphBuilder.buildPreview("ws", draft, listOf(p1, c1), pass1.edgesToCreate)
        assertEquals(0, pass2.edgesToCreate.size)
        assertEquals(1, pass2.skippedExistingEdges)
    }

    @Test
    fun backupErrorCasesAndSearchSpecialCharactersAreSafe() {
        val emptyRes = MergeAndTransferEngine.parseEnvelope(ByteArray(0))
        assertTrue(emptyRes.isFailure)
        assertFalse(emptyRes.exceptionOrNull()?.message.isNullOrBlank())

        val badJsonRes = MergeAndTransferEngine.parseEnvelope("{broken".toByteArray())
        assertTrue(badJsonRes.isFailure)

        val wrongSchema = """{"format":"relgraph-offline-export","schemaVersion":99,"encrypted":false}"""
        val wrongSchemaRes = MergeAndTransferEngine.parseEnvelope(wrongSchema.toByteArray())
        assertTrue(wrongSchemaRes.isFailure)

        val truncatedEnc = """{"format":"relgraph-offline-export","schemaVersion":2,"encrypted":true,"saltBase64":"AAAA","ivBase64":"BBBB","ciphertextBase64":"CCCC"}"""
        val encEnv = MergeAndTransferEngine.parseEnvelope(truncatedEnc.toByteArray()).getOrThrow()
        assertTrue(MergeAndTransferEngine.decodePayload(encEnv, "pwd").isFailure)

        // Special regex chars must never throw PatternSyntaxException in RelationSearchEngine
        val catalog = RelationSearchEngine.builtInCatalog
        val specialQueries = listOf("(", "[", "+", "*", "\\", ".*?", "^$", "   ", "")
        for (q in specialQueries) {
            val res = RelationSearchEngine.filterAndRankRelations(q, catalog, recentIds = listOf("builtin_parent", "builtin_parent"))
            assertEquals("No duplicate items for query '$q'", res.size, res.map { it.id }.toSet().size)
        }
    }
}
