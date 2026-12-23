package com.relgraph.app

import com.relgraph.app.domain.graph.PathAndKinshipEngine
import com.relgraph.app.domain.model.Gender
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PathAndKinshipEngineTest {

    private fun person(id: String, name: String, gender: Gender, tags: List<String> = listOf("Family")) =
        PersonNode(id = id, workspaceId = "ws", fullName = name, gender = gender, circleTags = tags)

    private fun edge(id: String, s: String, t: String, type: RelationType) =
        RelationEdge(id = id, workspaceId = "ws", sourceId = s, targetId = t, type = type)

    @Test
    fun resolvesSelfAndDisconnectedSafely() {
        val nodes = listOf(person("me", "Me", Gender.MALE), person("x", "Stranger", Gender.FEMALE))
        val self = PathAndKinshipEngine.findShortestPath(nodes, emptyList(), "me", "me")
        assertNotNull(self)
        assertEquals("Self", self?.kinshipTitle)

        val disconnected = PathAndKinshipEngine.findShortestPath(nodes, emptyList(), "me", "x")
        assertNull(disconnected)
    }

    @Test
    fun resolvesDirectAndTwoHopSharedParentKinship() {
        val nodes = listOf(
            person("gma", "Grandma", Gender.FEMALE),
            person("gpa", "Grandpa", Gender.MALE),
            person("ggpa", "Great Grandpa", Gender.MALE),
            person("mom", "Mom", Gender.FEMALE),
            person("uncle", "Uncle", Gender.MALE),
            person("aunt", "Aunt", Gender.FEMALE),
            person("me", "Me", Gender.MALE),
            person("sis", "Sister", Gender.FEMALE),
            person("bro", "Brother", Gender.MALE),
            person("nephew", "Nephew", Gender.MALE),
            person("cousin", "Cousin", Gender.FEMALE)
        )
        // Intentionally NO explicit SIBLING_OF between mom/uncle or me/sis
        val edges = listOf(
            edge("e1", "ggpa", "gpa", RelationType.PARENT_OF),
            edge("e2", "gpa", "mom", RelationType.PARENT_OF),
            edge("e3", "gma", "mom", RelationType.PARENT_OF),
            edge("e4", "gpa", "uncle", RelationType.PARENT_OF),
            edge("e5", "gpa", "aunt", RelationType.PARENT_OF),
            edge("e6", "mom", "me", RelationType.PARENT_OF),
            edge("e7", "mom", "sis", RelationType.PARENT_OF),
            edge("e8", "me", "bro", RelationType.SIBLING_OF),
            edge("e9", "sis", "nephew", RelationType.PARENT_OF),
            edge("e10", "uncle", "cousin", RelationType.PARENT_OF)
        )

        assertEquals("Sister", PathAndKinshipEngine.findShortestPath(nodes, edges, "me", "sis")?.kinshipTitle)
        assertEquals("Brother", PathAndKinshipEngine.findShortestPath(nodes, edges, "me", "bro")?.kinshipTitle)
        assertEquals("Grandfather", PathAndKinshipEngine.findShortestPath(nodes, edges, "me", "gpa")?.kinshipTitle)
        assertEquals("Great-Grandfather", PathAndKinshipEngine.findShortestPath(nodes, edges, "me", "ggpa")?.kinshipTitle)
        assertEquals("Uncle", PathAndKinshipEngine.findShortestPath(nodes, edges, "me", "uncle")?.kinshipTitle)
        assertEquals("Aunt", PathAndKinshipEngine.findShortestPath(nodes, edges, "me", "aunt")?.kinshipTitle)
        assertEquals("Nephew", PathAndKinshipEngine.findShortestPath(nodes, edges, "me", "nephew")?.kinshipTitle)
        assertEquals("First Cousin", PathAndKinshipEngine.findShortestPath(nodes, edges, "me", "cousin")?.kinshipTitle)
    }

    @Test
    fun resolvesSecondCousinAndInLaws() {
        val nodes = listOf(
            person("root", "Root", Gender.UNSPECIFIED),
            person("p1", "P1", Gender.MALE),
            person("p2", "P2", Gender.FEMALE),
            person("m1", "Mom1", Gender.FEMALE),
            person("m2", "Mom2", Gender.FEMALE),
            person("me", "Me", Gender.MALE),
            person("c2", "SecondCousin", Gender.FEMALE),
            person("spouse", "Spouse", Gender.FEMALE),
            person("fil", "FatherInLaw", Gender.MALE),
            person("sil", "SisterInLaw", Gender.FEMALE),
            person("kid", "Child", Gender.FEMALE),
            person("sonil", "SonInLaw", Gender.MALE)
        )
        val edges = listOf(
            edge("e1", "root", "p1", RelationType.PARENT_OF),
            edge("e2", "root", "p2", RelationType.PARENT_OF),
            edge("e3", "p1", "m1", RelationType.PARENT_OF),
            edge("e4", "p2", "m2", RelationType.PARENT_OF),
            edge("e5", "m1", "me", RelationType.PARENT_OF),
            edge("e6", "m2", "c2", RelationType.PARENT_OF),
            edge("e7", "me", "spouse", RelationType.SPOUSE_OF),
            edge("e8", "fil", "spouse", RelationType.PARENT_OF),
            edge("e9", "spouse", "sil", RelationType.SIBLING_OF),
            edge("e10", "me", "kid", RelationType.PARENT_OF),
            edge("e11", "kid", "sonil", RelationType.SPOUSE_OF)
        )

        assertEquals("Second Cousin", PathAndKinshipEngine.findShortestPath(nodes, edges, "me", "c2")?.kinshipTitle)
        assertEquals("Father-in-law", PathAndKinshipEngine.findShortestPath(nodes, edges, "me", "fil")?.kinshipTitle)
        assertEquals("Sister-in-law", PathAndKinshipEngine.findShortestPath(nodes, edges, "me", "sil")?.kinshipTitle)
        assertEquals("Son-in-law", PathAndKinshipEngine.findShortestPath(nodes, edges, "me", "sonil")?.kinshipTitle)
    }

    @Test
    fun generatesReadableMixedChainAndHandlesCyclesAndBlendedFamilies() {
        val nodes = listOf(
            person("me", "Me", Gender.MALE),
            person("bro", "Bro", Gender.MALE),
            person("mate", "Mate", Gender.UNSPECIFIED, listOf("School")),
            person("msis", "MateSis", Gender.FEMALE, listOf("School")),
            person("p1", "Parent1", Gender.MALE),
            person("p2", "Parent2", Gender.FEMALE),
            person("p3", "Parent3", Gender.NON_BINARY),
            person("sp1", "Spouse1", Gender.FEMALE),
            person("sp2", "Spouse2", Gender.MALE)
        )
        val edges = listOf(
            edge("e1", "me", "bro", RelationType.SIBLING_OF),
            edge("e2", "bro", "mate", RelationType.CLASSMATE_OF),
            edge("e3", "mate", "msis", RelationType.SIBLING_OF),
            edge("e4", "mate", "me", RelationType.FRIEND_OF).copy(id = "unused"),
            edge("e5", "p1", "me", RelationType.PARENT_OF),
            edge("e6", "p2", "me", RelationType.PARENT_OF),
            edge("e7", "p3", "me", RelationType.PARENT_OF),
            edge("e8", "me", "sp1", RelationType.SPOUSE_OF),
            edge("e9", "me", "sp2", RelationType.SPOUSE_OF)
        ).filter { it.id != "unused" }

        val mixed = PathAndKinshipEngine.findShortestPath(nodes, edges, "me", "msis")
        assertNotNull(mixed)
        assertEquals("Me → Brother → Classmate → Sister", mixed?.humanSummary)

        // Ego depth + familyOnly + tag filters
        val familyOnly = PathAndKinshipEngine.computeEgoSubgraph(
            nodes = nodes,
            edges = edges,
            centerId = "me",
            maxDepth = 1,
            familyOnly = true
        )
        assertTrue(familyOnly.nodes.any { it.id == "p3" })
        assertTrue(familyOnly.nodes.any { it.id == "sp2" })
        assertTrue(familyOnly.nodes.none { it.id == "mate" })

        val schoolOnly = PathAndKinshipEngine.computeEgoSubgraph(
            nodes = nodes,
            edges = edges,
            centerId = "me",
            maxDepth = null,
            allowedTags = setOf("School")
        )
        assertEquals(2, schoolOnly.nodes.size)
        assertEquals(1, schoolOnly.edges.size)
    }

    @Test
    fun shortestPathTerminatesCleanlyAcrossClosedCycles() {
        val nodes = listOf(
            person("a", "A", Gender.UNSPECIFIED),
            person("b", "B", Gender.UNSPECIFIED),
            person("c", "C", Gender.UNSPECIFIED),
            person("d", "D", Gender.UNSPECIFIED)
        )
        val edges = listOf(
            edge("e1", "a", "b", RelationType.FRIEND_OF),
            edge("e2", "b", "c", RelationType.FRIEND_OF),
            edge("e3", "c", "a", RelationType.FRIEND_OF),
            edge("e4", "c", "d", RelationType.FRIEND_OF)
        )
        val result = PathAndKinshipEngine.findShortestPath(nodes, edges, "a", "d")
        assertNotNull(result)
        assertEquals(listOf("a", "c", "d"), result?.nodeIds)
    }
}
