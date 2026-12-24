package com.relgraph.app

import com.relgraph.app.domain.family.ChildDraft
import com.relgraph.app.domain.family.FamilyDraft
import com.relgraph.app.domain.family.FamilyGraphBuilder
import com.relgraph.app.domain.family.FamilyTextParser
import com.relgraph.app.domain.family.MemberDraft
import com.relgraph.app.domain.family.ParentLinkMode
import com.relgraph.app.domain.family.ParentRelationType
import com.relgraph.app.domain.model.Gender
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import com.relgraph.app.domain.transfer.MergeAndTransferEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilyBuilderAndParserTest {

    @Test
    fun aliasMinuEdwinIvaniCreatesFourNodesAndSixEdgesAndReusesExisting() {
        var seq = 0
        val draft = FamilyDraft(
            parents = listOf(
                MemberDraft(name = "Alias", gender = Gender.MALE),
                MemberDraft(name = "Minu", gender = Gender.FEMALE)
            ),
            parentRelation = ParentRelationType.SPOUSE,
            children = listOf(
                ChildDraft(name = "Edwin", gender = Gender.MALE),
                ChildDraft(name = "Ivani", gender = Gender.FEMALE)
            )
        )

        val preview = FamilyGraphBuilder.buildPreview(
            workspaceId = "ws",
            draft = draft,
            existingNodes = emptyList(),
            existingEdges = emptyList(),
            idGenerator = { "id-${++seq}" }
        )
        assertEquals(4, preview.nodesToCreate.size)
        assertEquals(6, preview.edgesToCreate.size)
        assertEquals(0, preview.skippedExistingEdges)

        // Re-running with existing Edwin reuses Edwin and skips duplicate edges
        val edwin = preview.nodesToCreate.first { it.fullName == "Edwin" }
        val alias = preview.nodesToCreate.first { it.fullName == "Alias" }
        val rerunDraft = draft.copy(
            parents = listOf(
                MemberDraft(existingNodeId = alias.id, name = "Alias", gender = Gender.MALE),
                MemberDraft(existingNodeId = preview.nodesToCreate.first { it.fullName == "Minu" }.id, name = "Minu", gender = Gender.FEMALE)
            ),
            children = listOf(
                ChildDraft(existingNodeId = edwin.id, name = "Edwin", gender = Gender.MALE),
                ChildDraft(existingNodeId = preview.nodesToCreate.first { it.fullName == "Ivani" }.id, name = "Ivani", gender = Gender.FEMALE)
            )
        )
        val rerun = FamilyGraphBuilder.buildPreview(
            workspaceId = "ws",
            draft = rerunDraft,
            existingNodes = preview.nodesToCreate,
            existingEdges = preview.edgesToCreate,
            idGenerator = { "id-${++seq}" }
        )
        assertEquals(0, rerun.nodesToCreate.size)
        assertEquals(4, rerun.reusedNodeIds.size)
        assertEquals(0, rerun.edgesToCreate.size)
        assertEquals(6, rerun.skippedExistingEdges)
    }

    @Test
    fun handlesSingleParentSiblingsOnlyCoupleOnlyGroupAndParent1OnlyHalfSibling() {
        var seq = 0
        val singleParent = FamilyGraphBuilder.buildPreview(
            workspaceId = "ws",
            draft = FamilyDraft(
                familyName = "Elena House",
                createGroupNode = true,
                parents = listOf(MemberDraft(name = "Elena", gender = Gender.FEMALE)),
                children = listOf(ChildDraft(name = "Noah", gender = Gender.MALE), ChildDraft(name = "Mia", gender = Gender.FEMALE))
            ),
            existingNodes = emptyList(),
            existingEdges = emptyList(),
            idGenerator = { "sp-${++seq}" }
        )
        assertEquals(4, singleParent.nodesToCreate.size) // Elena, Noah, Mia, Group node
        assertTrue(singleParent.nodesToCreate.any { it.isGroupNode && it.fullName == "Elena House" })
        assertTrue(singleParent.edgesToCreate.any { it.customForwardLabel == "Member of" })

        val siblingsOnly = FamilyGraphBuilder.buildPreview(
            workspaceId = "ws",
            draft = FamilyDraft(
                parents = emptyList(),
                parentRelation = ParentRelationType.NONE,
                children = listOf(ChildDraft(name = "A"), ChildDraft(name = "B"), ChildDraft(name = "C"))
            ),
            existingNodes = emptyList(),
            existingEdges = emptyList(),
            idGenerator = { "sib-${++seq}" }
        )
        assertEquals(3, siblingsOnly.nodesToCreate.size)
        assertEquals(3, siblingsOnly.edgesToCreate.size)

        val coupleOnly = FamilyGraphBuilder.buildPreview(
            workspaceId = "ws",
            draft = FamilyDraft(
                parents = listOf(MemberDraft(name = "P1"), MemberDraft(name = "P2")),
                parentRelation = ParentRelationType.CO_PARENT,
                children = emptyList()
            ),
            existingNodes = emptyList(),
            existingEdges = emptyList(),
            idGenerator = { "cp-${++seq}" }
        )
        assertEquals(2, coupleOnly.nodesToCreate.size)
        assertEquals(1, coupleOnly.edgesToCreate.size)
        assertEquals("Co-parent of", coupleOnly.edgesToCreate[0].customForwardLabel)

        // PARENT_1_ONLY yields HALF_SIBLING and does NOT link Parent 2
        val halfPreview = FamilyGraphBuilder.buildPreview(
            workspaceId = "ws",
            draft = FamilyDraft(
                parents = listOf(MemberDraft(name = "P1", gender = Gender.MALE), MemberDraft(name = "P2", gender = Gender.FEMALE)),
                parentRelation = ParentRelationType.SPOUSE,
                children = listOf(
                    ChildDraft(name = "FullKid", parentLink = ParentLinkMode.BOTH),
                    ChildDraft(name = "HalfKid", parentLink = ParentLinkMode.PARENT_1_ONLY)
                )
            ),
            existingNodes = emptyList(),
            existingEdges = emptyList(),
            idGenerator = { "hf-${++seq}" }
        )
        val p2Id = halfPreview.nodesToCreate.first { it.fullName == "P2" }.id
        val halfKidId = halfPreview.nodesToCreate.first { it.fullName == "HalfKid" }.id
        assertTrue(halfPreview.edgesToCreate.none { it.sourceId == p2Id && it.targetId == halfKidId })
        assertTrue(halfPreview.edgesToCreate.any { it.customForwardLabel == "Half-sibling of" })
        assertTrue(halfPreview.edgesToCreate.none { it.type == RelationType.SIBLING_OF })
    }

    @Test
    fun warnsOnSameExistingPersonAsBothParentAndChildAndDuplicateName() {
        val existing = PersonNode(id = "e1", workspaceId = "ws", fullName = "Sam", gender = Gender.MALE)
        val preview = FamilyGraphBuilder.buildPreview(
            workspaceId = "ws",
            draft = FamilyDraft(
                parents = listOf(MemberDraft(existingNodeId = "e1", name = "Sam")),
                children = listOf(
                    ChildDraft(existingNodeId = "e1", name = "Sam"),
                    ChildDraft(name = "sam") // case-insensitive dup name warning
                )
            ),
            existingNodes = listOf(existing),
            existingEdges = emptyList()
        )
        assertTrue(preview.warnings.any { it.contains("both parent and child", ignoreCase = true) })
        assertTrue(preview.warnings.any { it.contains("matches existing", ignoreCase = true) })
    }

    @Test
    fun textParserHandlesMultiFamilyCommentsGendersAndLineNumberedErrors() {
        val input = """
            # Family import block
            Family: Example House
            Alias (M) + Minu (F) -> Edwin (M), Ivani (F)

            Siblings: Aria (F), Kiran (M), Lee
            bad line without arrow
        """.trimIndent()

        val result = FamilyTextParser.parse(input)
        assertEquals(2, result.drafts.size)
        assertEquals("Example House", result.drafts[0].familyName)
        assertTrue(result.drafts[0].createGroupNode)
        assertEquals(Gender.MALE, result.drafts[0].parents[0].gender)
        assertEquals(2, result.drafts[0].children.size)
        assertEquals(3, result.drafts[1].children.size)
        assertEquals(1, result.errors.size)
        assertEquals(6, result.errors[0].lineNumber)
    }

    @Test
    fun legacyV1BackupImportsSafelyWithDefaultedOriginAndBatchId() {
        val v1Json = """
            {
              "format": "relgraph-offline-export",
              "schemaVersion": 1,
              "encrypted": false,
              "payload": {
                "schemaVersion": 1,
                "workspaceName": "Legacy WS",
                "exportedAt": 1000,
                "nodes": [
                  { "id": "n1", "fullName": "Alice" },
                  { "id": "n2", "fullName": "Bob" }
                ],
                "edges": [
                  { "id": "e1", "sourceId": "n1", "targetId": "n2", "type": "FRIEND_OF" }
                ]
              }
            }
        """.trimIndent()

        val env = MergeAndTransferEngine.parseEnvelope(v1Json.toByteArray()).getOrThrow()
        val payload = MergeAndTransferEngine.decodePayload(env).getOrThrow()
        assertEquals(RelationEdge.ORIGIN_MANUAL, payload.edges[0].origin)
        assertEquals(null, payload.edges[0].batchId)
        assertEquals(null, payload.nodes[0].batchId)
        assertTrue(payload.dismissedPredictions.isEmpty())
        assertTrue(payload.creationBatches.isEmpty())
    }

    @Test
    fun batchUndoPreservesReusedNodesAndMergeDeduplicatesEdgesPreservingNotes() {
        val reused = PersonNode(id = "u_old", workspaceId = "ws", fullName = "Old", batchId = null)
        val created = PersonNode(id = "u_new", workspaceId = "ws", fullName = "New", batchId = "batch-1")
        val batchEdge = RelationEdge(id = "e_new", workspaceId = "ws", sourceId = "u_old", targetId = "u_new", type = RelationType.FRIEND_OF, batchId = "batch-1")
        val manualEdge = RelationEdge(id = "e_man", workspaceId = "ws", sourceId = "u_old", targetId = "u_new", type = RelationType.CLASSMATE_OF, batchId = null)

        val safeNodesToDelete = listOf(reused, created).filter { it.batchId == "batch-1" }.map { it.id }
        val safeEdgesToDelete = listOf(batchEdge, manualEdge).filter { it.batchId == "batch-1" }.map { it.id }
        assertEquals(listOf("u_new"), safeNodesToDelete)
        assertEquals(listOf("e_new"), safeEdgesToDelete)
        assertFalse("u_old" in safeNodesToDelete)

        // Merge preserves non-blank notes and deduplicates identical edges
        val primary = PersonNode(id = "a", workspaceId = "ws", fullName = "Primary", notes = "Primary note")
        val dup = PersonNode(id = "b", workspaceId = "ws", fullName = "Dup", notes = "Secondary note", phone = "555-0001")
        val edges = listOf(
            RelationEdge(id = "m1", workspaceId = "ws", sourceId = "a", targetId = "c", type = RelationType.FRIEND_OF),
            RelationEdge(id = "m2", workspaceId = "ws", sourceId = "b", targetId = "c", type = RelationType.FRIEND_OF)
        )
        val mergePlan = MergeAndTransferEngine.planNodeMerge(primary, dup, edges)
        assertTrue(mergePlan.mergedNode.notes.contains("Primary note"))
        assertTrue(mergePlan.mergedNode.notes.contains("Secondary note"))
        assertEquals("555-0001", mergePlan.mergedNode.phone)
        assertEquals(1, mergePlan.droppedDuplicates)
    }
}
