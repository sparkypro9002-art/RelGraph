package com.relgraph.app.domain.graph

import com.relgraph.app.domain.inference.RelationInferenceEngine
import com.relgraph.app.domain.inference.SemanticRole
import com.relgraph.app.domain.model.LayoutMode
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

data class GraphPoint(val x: Float, val y: Float)

data class GraphBounds(
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float
) {
    val width: Float get() = (maxX - minX).coerceAtLeast(0f)
    val height: Float get() = (maxY - minY).coerceAtLeast(0f)
    val centerX: Float get() = (minX + maxX) * 0.5f
    val centerY: Float get() = (minY + maxY) * 0.5f
}

data class GraphLayoutResult(
    val positions: Map<String, GraphPoint>,
    val bounds: GraphBounds
)

object GraphLayoutEngine {
    private const val COORD_LIMIT = 50_000f
    private const val MIN_DISTANCE = 0.01f
    private const val TREE_HORIZONTAL_SPACING = 210f
    private const val TREE_VERTICAL_SPACING = 210f
    private const val TREE_COMPONENT_GAP = 260f
    private const val FORCE_MAX_ITERATIONS = 160
    private const val FORCE_MAX_BUDGET_MS = 1_500L
    private const val FORCE_SETTLE_EPSILON = 0.35f
    private const val FORCE_IDEAL_LENGTH = 200f
    private const val SPOUSE_ALIGN_PASSES = 3

    fun computeLayout(
        nodes: List<PersonNode>,
        edges: List<RelationEdge>,
        mode: LayoutMode,
        pinnedPositions: Map<String, GraphPoint> = emptyMap()
    ): GraphLayoutResult {
        if (nodes.isEmpty()) {
            return GraphLayoutResult(
                positions = emptyMap(),
                bounds = GraphBounds(0f, 0f, 0f, 0f)
            )
        }
        val sortedNodes = nodes.sortedBy { it.id }
        val nodeIds = sortedNodes.mapTo(mutableSetOf()) { it.id }
        val validEdges = edges.filter { it.sourceId in nodeIds && it.targetId in nodeIds && it.sourceId != it.targetId }

        if (sortedNodes.size == 1) {
            val onlyId = sortedNodes[0].id
            val pt = pinnedPositions[onlyId]?.let { sanitizePoint(it) } ?: GraphPoint(0f, 0f)
            return GraphLayoutResult(
                positions = mapOf(onlyId to pt),
                bounds = GraphBounds(pt.x, pt.y, pt.x, pt.y)
            )
        }

        val rawPositions = when (mode) {
            LayoutMode.TREE -> computeHierarchicalTreeLayout(sortedNodes, validEdges)
            LayoutMode.NETWORK -> computeForceDirectedLayout(sortedNodes, validEdges, pinnedPositions)
        }

        val sanitized = rawPositions.mapValues { (id, point) ->
            sanitizePoint(pinnedPositions[id] ?: point)
        }
        return GraphLayoutResult(
            positions = sanitized,
            bounds = computeBounds(sanitized)
        )
    }

    private fun computeHierarchicalTreeLayout(
        nodes: List<PersonNode>,
        edges: List<RelationEdge>
    ): Map<String, GraphPoint> {
        val nodeMap = nodes.associateBy { it.id }
        val normalizedParentEdges = edges.mapNotNull { edge ->
            val pair = RelationInferenceEngine.asParentChildPair(edge) ?: return@mapNotNull null
            edge.copy(sourceId = pair.first, targetId = pair.second, type = RelationType.PARENT_OF)
        }
        val parentEdges = normalizedParentEdges
        val spouseEdges = edges.filter { edge ->
            val role = RelationInferenceEngine.normalizeEdge(edge)?.role
            role == SemanticRole.SPOUSE || role == SemanticRole.PARTNER
        }

        // 1. Cycle-guarded topological longest-path generational layer from PARENT_OF only
        val layers = assignGenerationalLayers(nodes, parentEdges)

        // 2. Bounded spouse alignment pass (max 3 iterations) so cross-generational social edges never oscillate
        repeat(SPOUSE_ALIGN_PASSES) {
            var changed = false
            for (edge in spouseEdges) {
                val la = layers[edge.sourceId] ?: 0
                val lb = layers[edge.targetId] ?: 0
                if (la != lb) {
                    val target = max(la, lb)
                    layers[edge.sourceId] = target
                    layers[edge.targetId] = target
                    changed = true
                }
            }
            if (!changed) return@repeat
        }

        // 3. Build connected components across ALL valid edges so islands sit cleanly side-by-side
        val components = findConnectedComponents(nodes.map { it.id }, edges)
        val parentsByChild = mutableMapOf<String, MutableList<String>>()
        for (edge in parentEdges) {
            parentsByChild.getOrPut(edge.targetId) { mutableListOf() }.add(edge.sourceId)
        }
        val spousesByNode = mutableMapOf<String, MutableSet<String>>()
        for (edge in spouseEdges) {
            spousesByNode.getOrPut(edge.sourceId) { mutableSetOf() }.add(edge.targetId)
            spousesByNode.getOrPut(edge.targetId) { mutableSetOf() }.add(edge.sourceId)
        }

        val positions = mutableMapOf<String, GraphPoint>()
        var currentOffsetX = 0f

        for (component in components) {
            val compSet = component.toSet()
            val hasParentEdge = parentEdges.any { it.sourceId in compSet && it.targetId in compSet }

            if (!hasParentEdge && component.size > 3) {
                // Purely social component: arrange cleanly in a compact grid
                val cols = ceil(sqrt(component.size.toDouble())).toInt().coerceAtLeast(1)
                val sortedComp = component.sortedWith(compareBy({ nodeMap[it]?.fullName.orEmpty().lowercase() }, { it }))
                val width = (cols - 1) * TREE_HORIZONTAL_SPACING
                sortedComp.forEachIndexed { idx, id ->
                    val col = idx % cols
                    val row = idx / cols
                    positions[id] = GraphPoint(
                        x = currentOffsetX + col * TREE_HORIZONTAL_SPACING,
                        y = row * TREE_VERTICAL_SPACING
                    )
                }
                currentOffsetX += width + TREE_COMPONENT_GAP
                continue
            }

            // Normalize component layer indices to start at 0
            val minLayer = component.minOfOrNull { layers[it] ?: 0 } ?: 0
            val groupedByLayer = sortedMapOf<Int, MutableList<String>>()
            for (id in component) {
                val normalizedLayer = (layers[id] ?: 0) - minLayer
                groupedByLayer.getOrPut(normalizedLayer) { mutableListOf() }.add(id)
            }

            val localXById = mutableMapOf<String, Float>()
            var compMinX = Float.POSITIVE_INFINITY
            var compMaxX = Float.NEGATIVE_INFINITY

            for ((layerIdx, layerNodes) in groupedByLayer) {
                // Deterministic barycenter ordering by parents, grouping spouses side-by-side
                val baseSorted = layerNodes.sortedWith(
                    compareBy<String>(
                        { id ->
                            val parentXs = parentsByChild[id].orEmpty().mapNotNull { localXById[it] }
                            if (parentXs.isEmpty()) 0f else parentXs.average().toFloat()
                        },
                        { nodeMap[it]?.fullName.orEmpty().lowercase() },
                        { it }
                    )
                )
                val ordered = groupSpousesAdjacent(baseSorted, spousesByNode)

                val rowWidth = (ordered.size - 1) * TREE_HORIZONTAL_SPACING
                val rowStartX = -rowWidth * 0.5f
                ordered.forEachIndexed { idx, id ->
                    val x = rowStartX + idx * TREE_HORIZONTAL_SPACING
                    localXById[id] = x
                    compMinX = min(compMinX, x)
                    compMaxX = max(compMaxX, x)
                }
                // Store temporary local coordinates using layerIdx * vertical spacing
                val y = layerIdx * TREE_VERTICAL_SPACING
                for (id in ordered) {
                    val x = localXById[id] ?: 0f
                    positions[id] = GraphPoint(x, y)
                }
            }

            val safeMinX = if (compMinX.isFinite()) compMinX else 0f
            val safeMaxX = if (compMaxX.isFinite()) compMaxX else 0f
            val shiftX = currentOffsetX - safeMinX
            for (id in component) {
                val p = positions[id] ?: GraphPoint(0f, 0f)
                positions[id] = GraphPoint(p.x + shiftX, p.y)
            }
            val compWidth = (safeMaxX - safeMinX).coerceAtLeast(0f)
            currentOffsetX += compWidth + TREE_COMPONENT_GAP
        }

        return centerAroundOrigin(positions)
    }

    private fun assignGenerationalLayers(
        nodes: List<PersonNode>,
        parentEdges: List<RelationEdge>
    ): MutableMap<String, Int> {
        val nodeIds = nodes.map { it.id }
        val childrenByParent = mutableMapOf<String, MutableList<String>>()
        val inDegree = nodeIds.associateWith { 0 }.toMutableMap()

        for (edge in parentEdges) {
            childrenByParent.getOrPut(edge.sourceId) { mutableListOf() }.add(edge.targetId)
            inDegree[edge.targetId] = (inDegree[edge.targetId] ?: 0) + 1
        }

        val layers = nodeIds.associateWith { 0 }.toMutableMap()
        val queue = ArrayDeque<String>()
        for (id in nodeIds.sorted()) {
            if ((inDegree[id] ?: 0) == 0) {
                queue.addLast(id)
            }
        }

        var processedCount = 0
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            processedCount++
            val currentLayer = layers[current] ?: 0
            for (childId in childrenByParent[current].orEmpty()) {
                val nextLayer = currentLayer + 1
                if (nextLayer > (layers[childId] ?: 0)) {
                    layers[childId] = nextLayer
                }
                val updatedDegree = (inDegree[childId] ?: 1) - 1
                inDegree[childId] = updatedDegree
                if (updatedDegree == 0) {
                    queue.addLast(childId)
                }
            }
        }

        // Fallback guard if input edges somehow contained a cycle (processedCount < total nodes)
        if (processedCount < nodeIds.size) {
            val remaining = nodeIds.filter { (inDegree[it] ?: 0) > 0 }
            val maxSafeLayer = nodeIds.size.coerceAtLeast(1)
            for (id in remaining) {
                layers[id] = (layers[id] ?: 0).coerceIn(0, maxSafeLayer)
            }
        }

        return layers
    }

    private fun groupSpousesAdjacent(
        ordered: List<String>,
        spousesByNode: Map<String, Set<String>>
    ): List<String> {
        val result = mutableListOf<String>()
        val used = mutableSetOf<String>()
        val available = ordered.toSet()
        for (id in ordered) {
            if (!used.add(id)) continue
            result.add(id)
            val spouses = spousesByNode[id].orEmpty()
                .filter { it in available && it !in used }
                .sorted()
            for (spouseId in spouses) {
                if (used.add(spouseId)) {
                    result.add(spouseId)
                }
            }
        }
        return result
    }

    private fun computeForceDirectedLayout(
        nodes: List<PersonNode>,
        edges: List<RelationEdge>,
        pinnedPositions: Map<String, GraphPoint> = emptyMap()
    ): Map<String, GraphPoint> {
        val n = nodes.size
        val idToIndex = mutableMapOf<String, Int>()
        nodes.forEachIndexed { idx, node -> idToIndex[node.id] = idx }
        val isPinned = BooleanArray(n) { idx -> pinnedPositions.containsKey(nodes[idx].id) }

        // Deterministic seed strictly derived from sorted node IDs
        var seed = 1125899906842597L
        for (node in nodes) {
            seed = seed * 31L + node.id.hashCode().toLong()
        }
        val random = Random(seed)

        val components = findConnectedComponents(nodes.map { it.id }, edges)
        val compCenterX = FloatArray(n)
        val compCenterY = FloatArray(n)
        val compCount = components.size.coerceAtLeast(1)
        val clusterRadius = if (compCount == 1) 0f else (compCount * 160f).coerceAtMost(900f)

        val posX = FloatArray(n)
        val posY = FloatArray(n)

        components.forEachIndexed { cIdx, comp ->
            val angleC = 2.0 * PI * cIdx / compCount
            val cx = (cos(angleC) * clusterRadius).toFloat()
            val cy = (sin(angleC) * clusterRadius).toFloat()
            val localRadius = (sqrt(comp.size.toDouble()) * 115.0).toFloat().coerceAtLeast(110f)
            comp.forEachIndexed { localIdx, id ->
                val idx = idToIndex[id] ?: return@forEachIndexed
                compCenterX[idx] = cx
                compCenterY[idx] = cy
                val theta = 2.0 * PI * localIdx / comp.size.coerceAtLeast(1)
                val jitterX = (random.nextFloat() - 0.5f) * 24f
                val jitterY = (random.nextFloat() - 0.5f) * 24f
                val pinned = pinnedPositions[id]
                posX[idx] = pinned?.x ?: (cx + (cos(theta) * localRadius).toFloat() + jitterX)
                posY[idx] = pinned?.y ?: (cy + (sin(theta) * localRadius).toFloat() + jitterY)
            }
        }

        val edgeIndices = edges.mapNotNull { edge ->
            val u = idToIndex[edge.sourceId] ?: return@mapNotNull null
            val v = idToIndex[edge.targetId] ?: return@mapNotNull null
            val weight = if (edge.type.isFamily) 1.25f else 0.85f
            Triple(u, v, weight)
        }

        val dispX = FloatArray(n)
        val dispY = FloatArray(n)
        val k = FORCE_IDEAL_LENGTH
        val kSq = k * k
        val initialTemp = (sqrt(n.toDouble()).toFloat() * 65f).coerceIn(120f, 420f)
        val deadlineMs = System.nanoTime() / 1_000_000L + FORCE_MAX_BUDGET_MS

        for (iter in 0 until FORCE_MAX_ITERATIONS) {
            if (iter > 10 && (System.nanoTime() / 1_000_000L) >= deadlineMs) break
            dispX.fill(0f)
            dispY.fill(0f)

            // Pairwise repulsion with explicit zero-distance guard
            for (i in 0 until n) {
                for (j in i + 1 until n) {
                    var dx = posX[i] - posX[j]
                    var dy = posY[i] - posY[j]
                    var dist = sqrt(dx * dx + dy * dy)
                    if (!dist.isFinite() || dist < MIN_DISTANCE) {
                        val deterministicAngle = ((i * 73 + j * 197) % 360) * (PI / 180.0)
                        dx = cos(deterministicAngle).toFloat() * MIN_DISTANCE
                        dy = sin(deterministicAngle).toFloat() * MIN_DISTANCE
                        dist = MIN_DISTANCE
                    }
                    val force = (kSq / dist).coerceAtMost(COORD_LIMIT)
                    val fx = (dx / dist) * force
                    val fy = (dy / dist) * force
                    dispX[i] += fx
                    dispY[i] += fy
                    dispX[j] -= fx
                    dispY[j] -= fy
                }
            }

            // Spring attraction along edges
            for ((u, v, weight) in edgeIndices) {
                val dx = posX[u] - posX[v]
                val dy = posY[u] - posY[v]
                val dist = sqrt(dx * dx + dy * dy)
                if (!dist.isFinite() || dist < MIN_DISTANCE) continue
                val force = ((dist * dist) / k) * weight
                val clampedForce = force.coerceAtMost(COORD_LIMIT)
                val fx = (dx / dist) * clampedForce
                val fy = (dy / dist) * clampedForce
                dispX[u] -= fx
                dispY[u] -= fy
                dispX[v] += fx
                dispY[v] += fy
            }

            // Gentle anchor gravity toward each connected component center so islands stay bounded
            val gravity = 0.06f
            for (i in 0 until n) {
                dispX[i] += (compCenterX[i] - posX[i]) * gravity
                dispY[i] += (compCenterY[i] - posY[i]) * gravity
            }

            val progress = iter.toFloat() / FORCE_MAX_ITERATIONS.toFloat()
            val temp = initialTemp * (1f - progress) * (1f - progress * 0.5f)
            val safeTemp = temp.coerceAtLeast(1f)

            var maxDisplacement = 0f
            for (i in 0 until n) {
                if (isPinned[i]) continue
                val dx = dispX[i]
                val dy = dispY[i]
                val mag = sqrt(dx * dx + dy * dy)
                if (mag.isFinite() && mag > MIN_DISTANCE) {
                    val limited = min(mag, safeTemp)
                    posX[i] += (dx / mag) * limited
                    posY[i] += (dy / mag) * limited
                    if (limited > maxDisplacement) {
                        maxDisplacement = limited
                    }
                }
                posX[i] = sanitizeCoord(posX[i])
                posY[i] = sanitizeCoord(posY[i])
            }
            if (iter >= 8 && maxDisplacement < FORCE_SETTLE_EPSILON) {
                break
            }
        }

        val result = mutableMapOf<String, GraphPoint>()
        nodes.forEachIndexed { idx, node ->
            result[node.id] = GraphPoint(sanitizeCoord(posX[idx]), sanitizeCoord(posY[idx]))
        }
        return centerAroundOrigin(result)
    }

    private fun findConnectedComponents(
        nodeIds: List<String>,
        edges: List<RelationEdge>
    ): List<List<String>> {
        val adj = mutableMapOf<String, MutableList<String>>()
        for (edge in edges) {
            adj.getOrPut(edge.sourceId) { mutableListOf() }.add(edge.targetId)
            adj.getOrPut(edge.targetId) { mutableListOf() }.add(edge.sourceId)
        }
        val visited = mutableSetOf<String>()
        val components = mutableListOf<List<String>>()
        for (id in nodeIds.sorted()) {
            if (!visited.add(id)) continue
            val comp = mutableListOf<String>()
            val queue = ArrayDeque<String>()
            queue.addLast(id)
            while (queue.isNotEmpty()) {
                val curr = queue.removeFirst()
                comp.add(curr)
                for (next in adj[curr].orEmpty()) {
                    if (visited.add(next)) {
                        queue.addLast(next)
                    }
                }
            }
            components.add(comp)
        }
        return components.sortedByDescending { it.size }
    }

    private fun centerAroundOrigin(positions: Map<String, GraphPoint>): Map<String, GraphPoint> {
        if (positions.isEmpty()) return positions
        val bounds = computeBounds(positions)
        val cx = bounds.centerX
        val cy = bounds.centerY
        return positions.mapValues { (_, p) ->
            sanitizePoint(GraphPoint(p.x - cx, p.y - cy))
        }
    }

    private fun computeBounds(positions: Map<String, GraphPoint>): GraphBounds {
        if (positions.isEmpty()) return GraphBounds(0f, 0f, 0f, 0f)
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (p in positions.values) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        return GraphBounds(
            minX = if (minX.isFinite()) minX else 0f,
            minY = if (minY.isFinite()) minY else 0f,
            maxX = if (maxX.isFinite()) maxX else 0f,
            maxY = if (maxY.isFinite()) maxY else 0f
        )
    }

    private fun sanitizePoint(point: GraphPoint): GraphPoint {
        return GraphPoint(sanitizeCoord(point.x), sanitizeCoord(point.y))
    }

    private fun sanitizeCoord(value: Float): Float {
        return if (value.isFinite()) value.coerceIn(-COORD_LIMIT, COORD_LIMIT) else 0f
    }
}
