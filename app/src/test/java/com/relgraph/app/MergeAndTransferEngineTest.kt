package com.relgraph.app

import com.relgraph.app.domain.model.Gender
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import com.relgraph.app.domain.transfer.ConflictReason
import com.relgraph.app.domain.transfer.ConflictResolution
import com.relgraph.app.domain.transfer.EdgeTransferDto
import com.relgraph.app.domain.transfer.ImportSizeLimitException
import com.relgraph.app.domain.transfer.MergeAndTransferEngine
import com.relgraph.app.domain.transfer.PersonTransferDto
import com.relgraph.app.domain.transfer.WorkspaceTransferPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class MergeAndTransferEngineTest {

    @Test
    fun sanitizeExportFileNamePreventsDoubleExtension() {
        assertEquals(
            "Family-Tree.relgraph.json",
            MergeAndTransferEngine.sanitizeExportFileName("Family Tree.relgraph.json.json")
        )
        assertEquals(
            "Branch.relgraph.json",
            MergeAndTransferEngine.sanitizeExportFileName("Branch.json")
        )
        assertEquals(
            "relgraph-export.relgraph.json",
            MergeAndTransferEngine.sanitizeExportFileName("   .json  ")
        )
    }

    @Test
    fun nodeMergeCombinesFieldsRemapsEdgesAndDropsSelfLoopsDuplicatesCycles() {
        val keep = PersonNode(
            id = "keep",
            workspaceId = "ws",
            fullName = "Alice",
            phone = "",
            notes = "College friend",
            circleTags = listOf("Family")
        )
        val absorb = PersonNode(
            id = "absorb",
            workspaceId = "ws",
            fullName = "Alice Dup",
            phone = "555-0199",
            notes = "Lives nearby",
            circleTags = listOf("family", "Neighbors")
        )
        val edges = listOf(
            RelationEdge(id = "e1", workspaceId = "ws", sourceId = "keep", targetId = "absorb", type = RelationType.FRIEND_OF),
            RelationEdge(id = "e2", workspaceId = "ws", sourceId = "keep", targetId = "bob", type = RelationType.CLASSMATE_OF),
            RelationEdge(id = "e3", workspaceId = "ws", sourceId = "absorb", targetId = "bob", type = RelationType.CLASSMATE_OF),
            RelationEdge(id = "e4", workspaceId = "ws", sourceId = "absorb", targetId = "carol", type = RelationType.COLLEAGUE_OF),
            // Existing keep PARENT_OF child, and absorb has child PARENT_OF absorb -> cycle after merge
            RelationEdge(id = "e5", workspaceId = "ws", sourceId = "keep", targetId = "child", type = RelationType.PARENT_OF),
            RelationEdge(id = "e6", workspaceId = "ws", sourceId = "child", targetId = "absorb", type = RelationType.PARENT_OF)
        )

        val plan = MergeAndTransferEngine.planNodeMerge(keep, absorb, edges)
        assertEquals("555-0199", plan.mergedNode.phone)
        assertTrue(plan.mergedNode.notes.contains("College friend"))
        assertTrue(plan.mergedNode.notes.contains("Lives nearby"))
        assertEquals(2, plan.mergedNode.circleTags.size)
        assertEquals(1, plan.droppedSelfLoops)
        assertEquals(1, plan.droppedDuplicates)
        assertEquals(1, plan.droppedCycles)
        assertEquals(1, plan.edgesToInsert.size)
        assertEquals("carol", plan.edgesToInsert[0].otherEndpoint("keep"))
    }

    @Test
    fun exportRoundTripStripsAvatarPathAndEncryptsWithUniqueIvSalt() {
        val nodes = listOf(
            PersonNode(
                id = "n1",
                workspaceId = "ws",
                fullName = "Riya Sharma",
                gender = Gender.FEMALE,
                birthYear = 1995,
                avatarPath = "/data/user/0/com.relgraph.app/files/avatars/secret.jpg",
                circleTags = listOf("Family")
            ),
            PersonNode(id = "n2", workspaceId = "ws", fullName = "Arjun Sharma", gender = Gender.MALE)
        )
        val edges = listOf(
            RelationEdge(id = "e1", workspaceId = "ws", sourceId = "n1", targetId = "n2", type = RelationType.SIBLING_OF)
        )
        val payload = MergeAndTransferEngine.buildExportPayload("Test WS", nodes, edges)

        // Plaintext JSON round-trip with no avatarPath leaked
        val plainJson = MergeAndTransferEngine.encodeToJson(payload, password = null)
        assertFalse("Export must never contain avatarPath", plainJson.contains("avatarPath"))
        assertFalse("Export must never contain local path", plainJson.contains("secret.jpg"))

        val parsedPlain = MergeAndTransferEngine.parseEnvelope(plainJson.toByteArray(Charsets.UTF_8)).getOrThrow()
        val decodedPlain = MergeAndTransferEngine.decodePayload(parsedPlain).getOrThrow()
        assertEquals(2, decodedPlain.nodes.size)
        assertEquals(1, decodedPlain.edges.size)

        // Encrypted AES-GCM round-trip with unique IV and salt per export
        val enc1Json = MergeAndTransferEngine.encodeToJson(payload, password = "strong-password")
        val enc2Json = MergeAndTransferEngine.encodeToJson(payload, password = "strong-password")
        val env1 = MergeAndTransferEngine.parseEnvelope(enc1Json.toByteArray(Charsets.UTF_8)).getOrThrow()
        val env2 = MergeAndTransferEngine.parseEnvelope(enc2Json.toByteArray(Charsets.UTF_8)).getOrThrow()
        assertTrue(env1.encrypted)
        assertNotEquals(env1.ivBase64, env2.ivBase64)
        assertNotEquals(env1.saltBase64, env2.saltBase64)

        val decrypted = MergeAndTransferEngine.decodePayload(env1, "strong-password").getOrThrow()
        assertEquals(2, decrypted.nodes.size)

        // Wrong password and truncated ciphertext fail cleanly
        assertTrue(MergeAndTransferEngine.decodePayload(env1, "wrong-password").isFailure)
        val truncated = env1.copy(ciphertextBase64 = env1.ciphertextBase64?.take(8))
        assertTrue(MergeAndTransferEngine.decodePayload(truncated, "strong-password").isFailure)
    }

    @Test(expected = IllegalArgumentException::class)
    fun encryptRejectsBlankPassword() {
        val payload = WorkspaceTransferPayload(workspaceName = "WS")
        MergeAndTransferEngine.encodeToJson(payload, password = "   ")
    }

    @Test
    fun rejectsMalformedJsonAndOversizedPayload() {
        assertTrue(MergeAndTransferEngine.parseEnvelope("not json {{{".toByteArray()).isFailure)
        assertTrue(MergeAndTransferEngine.parseEnvelope(ByteArray(0)).isFailure)

        val oversized = ByteArray(MergeAndTransferEngine.MAX_IMPORT_BYTES + 1) { 'a'.code.toByte() }
        assertTrue(MergeAndTransferEngine.parseEnvelope(oversized).isFailure)

        var threwSizeLimit = false
        try {
            MergeAndTransferEngine.readBytesWithLimit(ByteArrayInputStream(oversized))
        } catch (_: ImportSizeLimitException) {
            threwSizeLimit = true
        }
        assertTrue(threwSizeLimit)
    }

    @Test
    fun conflictDetectionUuidRemapDanglingSkipAndCycleBlockWorkCorrectly() {
        val existingNodes = listOf(
            PersonNode(id = "u1", workspaceId = "ws", fullName = "Me", birthYear = 1990),
            PersonNode(id = "u2", workspaceId = "ws", fullName = "Parent", birthYear = 1965, phone = "+1 (555) 123-4567"),
            PersonNode(id = "u3", workspaceId = "ws", fullName = "Friend Bob", phone = "9876543210")
        )
        val existingEdges = listOf(
            // Parent -> Me
            RelationEdge(id = "ex1", workspaceId = "ws", sourceId = "u2", targetId = "u1", type = RelationType.PARENT_OF)
        )

        val incoming = WorkspaceTransferPayload(
            workspaceName = "Incoming",
            nodes = listOf(
                // Conflict 1: Exact UUID
                PersonTransferDto(id = "u1", fullName = "Me"),
                // Conflict 2: Normalized Name + Birth Year
                PersonTransferDto(id = "in-parent", fullName = "  parent  ", birthYear = 1965),
                // Conflict 3: Normalized Phone digits
                PersonTransferDto(id = "in-bob", fullName = "Robert", phone = "987-654-3210"),
                // Brand new node
                PersonTransferDto(id = "in-new", fullName = "Cousin Maya")
            ),
            edges = listOf(
                // Dangling after SKIP of in-bob
                EdgeTransferDto(id = "ie1", sourceId = "in-bob", targetId = "in-new", type = "FRIEND_OF"),
                // Cyclic after merging u1 & in-parent: Me PARENT_OF Parent (while Parent PARENT_OF Me exists!)
                EdgeTransferDto(id = "ie2", sourceId = "u1", targetId = "in-parent", type = "PARENT_OF"),
                // Valid new edge
                EdgeTransferDto(id = "ie3", sourceId = "u1", targetId = "in-new", type = "FRIEND_OF")
            )
        )

        val preview = MergeAndTransferEngine.buildMergePreview(existingNodes, existingEdges, incoming)
        assertEquals(1, preview.newNodes.size)
        assertEquals(3, preview.conflicts.size)
        assertEquals(ConflictReason.EXACT_UUID, preview.conflicts.first { it.incomingNode.id == "u1" }.reason)
        assertEquals(ConflictReason.NAME_AND_BIRTH_YEAR, preview.conflicts.first { it.incomingNode.id == "in-parent" }.reason)
        assertEquals(ConflictReason.PHONE_MATCH, preview.conflicts.first { it.incomingNode.id == "in-bob" }.reason)

        var counter = 0
        val plan = MergeAndTransferEngine.planImportCommit(
            targetWorkspaceId = "ws",
            existingNodes = existingNodes,
            existingEdges = existingEdges,
            preview = preview,
            resolutions = mapOf(
                "u1" to ConflictResolution.MERGE_EXISTING,
                "in-parent" to ConflictResolution.MERGE_EXISTING,
                "in-bob" to ConflictResolution.SKIP
            ),
            newIdGenerator = { "fresh-${++counter}" }
        )

        assertEquals(1, plan.summary.addedNodes)
        assertEquals(2, plan.summary.mergedNodes)
        assertEquals(1, plan.summary.skippedNodes)
        assertEquals(1, plan.summary.addedEdges)
        assertEquals(1, plan.summary.skippedDanglingEdges)
        assertEquals(1, plan.summary.skippedCyclicEdges)

        // Verify IMPORT_AS_NEW generates a fresh UUID and remaps edges
        val sepPlan = MergeAndTransferEngine.planImportCommit(
            targetWorkspaceId = "ws",
            existingNodes = existingNodes,
            existingEdges = existingEdges,
            preview = preview,
            resolutions = mapOf(
                "u1" to ConflictResolution.IMPORT_AS_NEW,
                "in-parent" to ConflictResolution.IMPORT_AS_NEW,
                "in-bob" to ConflictResolution.SKIP
            ),
            newIdGenerator = { "fresh-${++counter}" }
        )
        assertTrue(sepPlan.nodesToInsert.any { it.id.startsWith("fresh-") })
        // Since u1 & in-parent were imported as separate fresh IDs, ie2 is NO longer cyclic!
        assertEquals(2, sepPlan.summary.addedEdges)
        assertEquals(0, sepPlan.summary.skippedCyclicEdges)
    }
}
