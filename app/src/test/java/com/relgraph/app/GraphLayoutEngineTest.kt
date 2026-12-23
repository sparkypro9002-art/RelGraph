package com.relgraph.app

import com.relgraph.app.domain.graph.GraphLayoutEngine
import com.relgraph.app.domain.graph.GraphLayoutResult
import com.relgraph.app.domain.model.LayoutMode
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphLayoutEngineTest {

    private fun person(id: String) = PersonNode(id = id, workspaceId = "ws", fullName = "Person $id")
    private fun edge(id: String, s: String, t: String, type: RelationType) =
        RelationEdge(id = id, workspaceId = "ws", sourceId = s, targetId = t, type = type)

    private fun assertAllFinite(result: GraphLayoutResult, expectedCount: Int) {
        assertEquals(expectedCount, result.positions.size)
        for ((id, point) in result.positions) {
            assertTrue("Non-finite X for $id: ${point.x}", point.x.isFinite())
            assertTrue("Non-finite Y for $id: ${point.y}", point.y.isFinite())
        }
        assertTrue(result.bounds.minX.isFinite())
        assertTrue(result.bounds.maxX.isFinite())
        assertTrue(result.bounds.minY.isFinite())
        assertTrue(result.bounds.maxY.isFinite())
    }

    @Test
    fun handlesEmptyAndSingleNodeInBothModes() {
        for (mode in LayoutMode.entries) {
            assertAllFinite(GraphLayoutEngine.computeLayout(emptyList(), emptyList(), mode), 0)
            assertAllFinite(GraphLayoutEngine.computeLayout(listOf(person("solo")), emptyList(), mode), 1)
        }
    }

    @Test
    fun handlesBlendedFamiliesCrossGenSocialEdgesIslandsAndCycles() {
        val nodes = listOf(
            "gp1", "gp2", "p1", "p2", "p3", "child", "sp1", "sp2",
            "islandA", "islandB", "islandC", "cycA", "cycB"
        ).map { person(it) }

        val edges = listOf(
            edge("e1", "gp1", "p1", RelationType.PARENT_OF),
            edge("e2", "gp2", "p1", RelationType.PARENT_OF),
            edge("e3", "p1", "child", RelationType.PARENT_OF),
            edge("e4", "p2", "child", RelationType.PARENT_OF),
            edge("e5", "p3", "child", RelationType.PARENT_OF),
            edge("e6", "child", "sp1", RelationType.SPOUSE_OF),
            edge("e7", "child", "sp2", RelationType.SPOUSE_OF),
            // Cross-generational social edge + spouse cycle edge
            edge("e8", "gp1", "child", RelationType.FRIEND_OF),
            edge("e9", "islandA", "islandB", RelationType.COLLEAGUE_OF),
            edge("e10", "islandB", "islandC", RelationType.CLASSMATE_OF),
            edge("e11", "islandC", "islandA", RelationType.FRIEND_OF),
            // Deliberate pathological parent cycle to verify layout terminates safely
            edge("e12", "cycA", "cycB", RelationType.PARENT_OF),
            edge("e13", "cycB", "cycA", RelationType.PARENT_OF)
        )

        for (mode in LayoutMode.entries) {
            val first = GraphLayoutEngine.computeLayout(nodes, edges, mode)
            val second = GraphLayoutEngine.computeLayout(nodes, edges, mode)
            assertAllFinite(first, nodes.size)
            assertEquals("Layout must be deterministic for $mode", first.positions, second.positions)
        }
    }

    @Test
    fun handlesHundredNodeDenseGraphWithoutNaN() {
        val nodes = (0 until 100).map { person("n%03d".format(it)) }
        val edges = mutableListOf<RelationEdge>()
        for (i in 0 until 99) {
            edges.add(edge("chain_$i", nodes[i].id, nodes[i + 1].id, if (i % 4 == 0) RelationType.PARENT_OF else RelationType.FRIEND_OF))
            if (i + 5 < 100) {
                edges.add(edge("cross_$i", nodes[i].id, nodes[i + 5].id, RelationType.CLASSMATE_OF))
            }
            if (i + 17 < 100) {
                edges.add(edge("dense_$i", nodes[i].id, nodes[i + 17].id, RelationType.COLLEAGUE_OF))
            }
        }

        for (mode in LayoutMode.entries) {
            assertAllFinite(GraphLayoutEngine.computeLayout(nodes, edges, mode), 100)
        }
    }
}
