package com.relgraph.app.ui.components

import android.util.LruCache
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.relgraph.app.domain.graph.GraphLayoutResult
import com.relgraph.app.domain.graph.GraphPoint
import com.relgraph.app.domain.graph.PathResult
import com.relgraph.app.domain.inference.PredictedRelation
import com.relgraph.app.domain.inference.PredictionConfidence
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val MIN_ZOOM = 0.2f
private const val MAX_ZOOM = 3.0f
private const val LABEL_ZOOM_THRESHOLD = 0.55f
private const val LOW_POWER_LABEL_ZOOM_THRESHOLD = 0.90f
private const val DOT_GRID_ZOOM_THRESHOLD = 0.45f
private const val NODE_RADIUS_WORLD = 34f
private const val TEXT_CACHE_MAX_ENTRIES = 256

private data class PrecomputedEdge(
    val edge: RelationEdge,
    val startWorld: Offset,
    val controlWorld: Offset,
    val endWorld: Offset,
    val labelWorld: Offset,
    val labelText: String,
    val baseColor: Color,
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float,
    val isDirectional: Boolean,
    val arrowTipWorld: Offset,
    val arrowLeftWorld: Offset,
    val arrowRightWorld: Offset
)

@Composable
fun GraphCanvas(
    nodes: List<PersonNode>,
    edges: List<RelationEdge>,
    layoutResult: GraphLayoutResult,
    rootPersonId: String?,
    selectedNodeId: String?,
    highlightedPath: PathResult?,
    thumbnails: Map<String, ImageBitmap>,
    fitAllRequestToken: Int,
    centerOnNodeRequest: Pair<String, Int>?,
    ghostPredictions: List<PredictedRelation> = emptyList(),
    showGhostPredictions: Boolean = false,
    lowPowerMode: Boolean = false,
    onGhostTap: (PredictedRelation) -> Unit = {},
    onNodeTap: (String) -> Unit,
    onCanvasTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()

    // Only animate when a path highlight is actually active AND not in Low-Power mode!
    val pulseAlphaState = if (highlightedPath != null && !lowPowerMode) {
        val pulseTransition = rememberInfiniteTransition(label = "path_pulse")
        pulseTransition.animateFloat(
            initialValue = 0.58f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1000, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulse_alpha"
        )
    } else {
        null
    }

    val latestNodes by rememberUpdatedState(nodes)
    val latestPositions by rememberUpdatedState(layoutResult.positions)
    val latestGhosts by rememberUpdatedState(ghostPredictions)
    val latestShowGhosts by rememberUpdatedState(showGhostPredictions)
    val latestOnGhostTap by rememberUpdatedState(onGhostTap)
    val latestOnNodeTap by rememberUpdatedState(onNodeTap)
    val latestOnCanvasTap by rememberUpdatedState(onCanvasTap)

    // Precompute parallel bezier control points, arrowheads, and bounding boxes off the draw loop
    val precomputedEdges = remember(edges, layoutResult.positions, colorScheme.outline) {
        val positions = layoutResult.positions
        val grouped = HashMap<Pair<String, String>, MutableList<RelationEdge>>()
        for (edge in edges) {
            val key = if (edge.sourceId <= edge.targetId) {
                edge.sourceId to edge.targetId
            } else {
                edge.targetId to edge.sourceId
            }
            grouped.getOrPut(key) { mutableListOf() }.add(edge)
        }
        val result = ArrayList<PrecomputedEdge>(edges.size)
        for ((_, groupEdges) in grouped) {
            val count = groupEdges.size
            groupEdges.forEachIndexed { idx, edge ->
                val sPt = positions[edge.sourceId] ?: return@forEachIndexed
                val tPt = positions[edge.targetId] ?: return@forEachIndexed
                val start = Offset(sPt.x, sPt.y)
                val end = Offset(tPt.x, tPt.y)
                val dx = end.x - start.x
                val dy = end.y - start.y
                val len = sqrt(dx * dx + dy * dy)
                if (!len.isFinite() || len < 1f) return@forEachIndexed

                val nx = -dy / len
                val ny = dx / len
                val curveIndex = idx - (count - 1) * 0.5f
                val curveOffset = curveIndex * 48f
                val control = Offset(
                    x = (start.x + end.x) * 0.5f + nx * curveOffset,
                    y = (start.y + end.y) * 0.5f + ny * curveOffset
                )
                val labelPos = quadraticPoint(start, control, end, 0.5f)
                val isDir = !edge.type.isSymmetric && len > NODE_RADIUS_WORLD * 2.6f

                var tip = Offset.Zero
                var left = Offset.Zero
                var right = Offset.Zero
                if (isDir) {
                    val angle = atan2((end.y - control.y).toDouble(), (end.x - control.x).toDouble())
                    val arrowDist = NODE_RADIUS_WORLD + 6f
                    tip = Offset(
                        x = end.x - (cos(angle) * arrowDist).toFloat(),
                        y = end.y - (sin(angle) * arrowDist).toFloat()
                    )
                    val arrowLen = 11f
                    left = Offset(
                        x = tip.x - (cos(angle - PI / 6.0) * arrowLen).toFloat(),
                        y = tip.y - (sin(angle - PI / 6.0) * arrowLen).toFloat()
                    )
                    right = Offset(
                        x = tip.x - (cos(angle + PI / 6.0) * arrowLen).toFloat(),
                        y = tip.y - (sin(angle + PI / 6.0) * arrowLen).toFloat()
                    )
                }

                result.add(
                    PrecomputedEdge(
                        edge = edge,
                        startWorld = start,
                        controlWorld = control,
                        endWorld = end,
                        labelWorld = labelPos,
                        labelText = edgeDisplayLabel(edge),
                        baseColor = edgeColorForType(edge.type, colorScheme.outline),
                        minX = min(min(start.x, end.x), control.x),
                        minY = min(min(start.y, end.y), control.y),
                        maxX = max(max(start.x, end.x), control.x),
                        maxY = max(max(start.y, end.y), control.y),
                        isDirectional = isDir,
                        arrowTipWorld = tip,
                        arrowLeftWorld = left,
                        arrowRightWorld = right
                    )
                )
            }
        }
        result
    }

    // Precompute truncated node display names outside draw loop
    val nodeDisplayNames = remember(nodes) {
        nodes.associate { node ->
            val raw = node.displayLabel
            node.id to (if (raw.length > 18) raw.take(18) + "…" else raw)
        }
    }

    val nodeColors = remember(nodes) {
        nodes.associate { node -> node.id to deterministicNodeColor(node.id) }
    }

    val highlightedEdgeIds = remember(highlightedPath) {
        highlightedPath?.steps?.mapTo(HashSet()) { it.edgeId } ?: emptySet()
    }
    val highlightedNodeIds = remember(highlightedPath) {
        highlightedPath?.nodeIds?.toSet() ?: emptySet()
    }

    // Pre-allocate reusable draw primitives (zero Path / PathEffect allocations per frame)
    val reusableEdgePath = remember { Path() }
    val reusableArrowPath = remember { Path() }
    val reusableClipPath = remember { Path() }
    val placeholderDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f) }
    val socialDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f) }
    val ghostDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(12f, 9f), 0f) }

    val nameStyle = remember(colorScheme.onBackground) {
        TextStyle(
            color = colorScheme.onBackground,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }
    val edgeLabelStyle = remember(colorScheme.onSurfaceVariant) {
        TextStyle(
            color = colorScheme.onSurfaceVariant,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium
        )
    }
    val meBadgeStyle = remember {
        TextStyle(
            color = Color.White,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold
        )
    }
    val initialsStyle = remember {
        TextStyle(
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold
        )
    }

    // Bounded text measurement cache cleared only when theme text styles change
    val textCache = remember(colorScheme.onBackground, colorScheme.onSurfaceVariant) {
        LruCache<String, TextLayoutResult>(TEXT_CACHE_MAX_ENTRIES)
    }
    val meBadgeMeasured = remember(textMeasurer, meBadgeStyle) {
        textMeasurer.measure("ME", style = meBadgeStyle, maxLines = 1)
    }

    fun cachedText(key: String, text: String, style: TextStyle): TextLayoutResult {
        textCache.get(key)?.let { return it }
        val measured = textMeasurer.measure(
            text = text,
            style = style,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        textCache.put(key, measured)
        return measured
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colorScheme.background)
    ) {
        val viewportWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val viewportHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val minHitRadiusPx = with(density) { 28.dp.toPx() }

        // Read strictly inside Canvas draw phase & gesture lambdas so pan/zoom triggers zero parent recomposition
        val zoomState = remember { mutableFloatStateOf(1f) }
        val panOffsetState = remember { mutableStateOf(Offset(viewportWidthPx * 0.5f, viewportHeightPx * 0.5f)) }

        fun applyFitAll() {
            val positions = layoutResult.positions
            if (positions.isEmpty()) {
                zoomState.floatValue = 1f
                panOffsetState.value = Offset(viewportWidthPx * 0.5f, viewportHeightPx * 0.5f)
                return
            }
            if (positions.size == 1) {
                val p = positions.values.first()
                zoomState.floatValue = 1.15f
                panOffsetState.value = Offset(
                    x = viewportWidthPx * 0.5f - p.x * 1.15f,
                    y = viewportHeightPx * 0.5f - p.y * 1.15f
                )
                return
            }
            val bounds = layoutResult.bounds
            val pad = 160f
            val contentW = (bounds.width + pad * 2f).coerceAtLeast(1f)
            val contentH = (bounds.height + pad * 2f).coerceAtLeast(1f)
            val fitZoom = min(viewportWidthPx / contentW, viewportHeightPx / contentH)
                .coerceIn(MIN_ZOOM, 1.35f)
            val safeZoom = if (fitZoom.isFinite()) fitZoom else 1f
            zoomState.floatValue = safeZoom
            panOffsetState.value = Offset(
                x = viewportWidthPx * 0.5f - bounds.centerX * safeZoom,
                y = viewportHeightPx * 0.5f - bounds.centerY * safeZoom
            )
        }

        LaunchedEffect(fitAllRequestToken, layoutResult.positions.isEmpty(), viewportWidthPx, viewportHeightPx) {
            applyFitAll()
        }

        LaunchedEffect(centerOnNodeRequest?.second) {
            val req = centerOnNodeRequest ?: return@LaunchedEffect
            val targetPoint = layoutResult.positions[req.first] ?: return@LaunchedEffect
            val targetZoom = zoomState.floatValue.coerceIn(0.85f, 1.4f)
            zoomState.floatValue = targetZoom
            panOffsetState.value = Offset(
                x = viewportWidthPx * 0.5f - targetPoint.x * targetZoom,
                y = viewportHeightPx * 0.5f - targetPoint.y * targetZoom
            )
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                // Gesture detector 1: Pan & pinch-zoom around centroid (draw-phase state updates only)
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, gestureZoom, _ ->
                        val oldZoom = zoomState.floatValue
                        val oldPan = panOffsetState.value
                        val nextZoom = (oldZoom * gestureZoom).coerceIn(MIN_ZOOM, MAX_ZOOM)
                        val worldAtCentroidX = (centroid.x - oldPan.x) / oldZoom.coerceAtLeast(0.001f)
                        val worldAtCentroidY = (centroid.y - oldPan.y) / oldZoom.coerceAtLeast(0.001f)
                        val nextPanX = centroid.x - worldAtCentroidX * nextZoom + pan.x
                        val nextPanY = centroid.y - worldAtCentroidY * nextZoom + pan.y
                        if (nextZoom.isFinite() && nextPanX.isFinite() && nextPanY.isFinite()) {
                            zoomState.floatValue = nextZoom
                            panOffsetState.value = Offset(nextPanX, nextPanY)
                        }
                    }
                }
                // Gesture detector 2: Fast squared-distance tap hit test + double-tap zoom/reset
                .pointerInput(viewportWidthPx, viewportHeightPx, minHitRadiusPx) {
                    detectTapGestures(
                        onTap = { tapOffset ->
                            val z = zoomState.floatValue.coerceAtLeast(0.001f)
                            val p = panOffsetState.value
                            val worldX = (tapOffset.x - p.x) / z
                            val worldY = (tapOffset.y - p.y) / z
                            val hitRadiusWorld = max(NODE_RADIUS_WORLD, minHitRadiusPx / z)
                            val hitRadiusSq = hitRadiusWorld * hitRadiusWorld

                            var closestId: String? = null
                            var closestDistSq = Float.POSITIVE_INFINITY
                            val positions = latestPositions

                            for (node in latestNodes) {
                                val pt = positions[node.id] ?: continue
                                val dx = worldX - pt.x
                                val dy = worldY - pt.y
                                val dSq = dx * dx + dy * dy
                                if (dSq <= hitRadiusSq && dSq < closestDistSq) {
                                    closestDistSq = dSq
                                    closestId = node.id
                                }
                            }

                            if (closestId != null) {
                                latestOnNodeTap(closestId)
                            } else if (latestShowGhosts && latestGhosts.isNotEmpty()) {
                                val hitWorldDist = minHitRadiusPx / z
                                var hitGhost: PredictedRelation? = null
                                var bestDist = hitWorldDist
                                for (ghost in latestGhosts) {
                                    val sPt = positions[ghost.fromId] ?: continue
                                    val tPt = positions[ghost.toId] ?: continue
                                    val dist = pointToSegmentDistance(worldX, worldY, sPt.x, sPt.y, tPt.x, tPt.y)
                                    if (dist <= bestDist) {
                                        bestDist = dist
                                        hitGhost = ghost
                                    }
                                }
                                if (hitGhost != null) {
                                    latestOnGhostTap(hitGhost)
                                } else {
                                    latestOnCanvasTap()
                                }
                            } else {
                                latestOnCanvasTap()
                            }
                        },
                        onDoubleTap = { tapOffset ->
                            val oldZoom = zoomState.floatValue
                            if (oldZoom > 1.35f || oldZoom < 0.75f) {
                                applyFitAll()
                            } else {
                                val oldPan = panOffsetState.value
                                val nextZoom = (oldZoom * 1.6f).coerceIn(MIN_ZOOM, MAX_ZOOM)
                                val worldX = (tapOffset.x - oldPan.x) / oldZoom.coerceAtLeast(0.001f)
                                val worldY = (tapOffset.y - oldPan.y) / oldZoom.coerceAtLeast(0.001f)
                                zoomState.floatValue = nextZoom
                                panOffsetState.value = Offset(
                                    x = viewportWidthPx * 0.5f - worldX * nextZoom,
                                    y = viewportHeightPx * 0.5f - worldY * nextZoom
                                )
                            }
                        }
                    )
                }
        ) {
            val z = zoomState.floatValue.coerceIn(MIN_ZOOM, MAX_ZOOM)
            val pan = panOffsetState.value
            val pulsePhase = pulseAlphaState?.value ?: 1f
            val positions = layoutResult.positions
            val labelThreshold = if (lowPowerMode) LOW_POWER_LABEL_ZOOM_THRESHOLD else LABEL_ZOOM_THRESHOLD
            val showEdgeLabels = z >= labelThreshold
            val showNames = z >= (if (lowPowerMode) 0.45f else 0.30f)
            val showDecorations = !lowPowerMode && z >= 0.40f
            val nodeRadiusScreen = NODE_RADIUS_WORLD * z
            val invZoom = 1f / z
            val cullPadWorld = 160f * invZoom
            val viewMinX = -pan.x * invZoom - cullPadWorld
            val viewMinY = -pan.y * invZoom - cullPadWorld
            val viewMaxX = (size.width - pan.x) * invZoom + cullPadWorld
            val viewMaxY = (size.height - pan.y) * invZoom + cullPadWorld

            // Background dot grid skipped in Low-Power mode or when zoomed far out
            if (!lowPowerMode && z >= DOT_GRID_ZOOM_THRESHOLD) {
                drawDotGrid(
                    pan = pan,
                    zoom = z,
                    dotColor = colorScheme.outline.copy(alpha = 0.16f)
                )
            }

            // 1. Precomputed Edges with viewport culling & reused Path objects
            for (geom in precomputedEdges) {
                if (geom.maxX < viewMinX || geom.minX > viewMaxX ||
                    geom.maxY < viewMinY || geom.minY > viewMaxY
                ) {
                    continue
                }

                val edge = geom.edge
                val start = Offset(geom.startWorld.x * z + pan.x, geom.startWorld.y * z + pan.y)
                val control = Offset(geom.controlWorld.x * z + pan.x, geom.controlWorld.y * z + pan.y)
                val end = Offset(geom.endWorld.x * z + pan.x, geom.endWorld.y * z + pan.y)

                val isHighlighted = edge.id in highlightedEdgeIds
                val strokeColor = if (isHighlighted) {
                    colorScheme.primary.copy(alpha = pulsePhase)
                } else {
                    geom.baseColor.copy(alpha = if (highlightedPath != null) 0.25f else 0.78f)
                }
                val strokeWidth = if (isHighlighted) {
                    (5.2f * z).coerceIn(3f, 8f)
                } else {
                    (2.4f * z).coerceIn(1.2f, 4f)
                }

                reusableEdgePath.reset()
                reusableEdgePath.moveTo(start.x, start.y)
                reusableEdgePath.quadraticTo(control.x, control.y, end.x, end.y)

                if (isHighlighted && showDecorations) {
                    drawPath(
                        path = reusableEdgePath,
                        color = colorScheme.primary.copy(alpha = 0.22f * pulsePhase),
                        style = Stroke(width = strokeWidth * 2.4f, cap = StrokeCap.Round)
                    )
                }

                drawPath(
                    path = reusableEdgePath,
                    color = strokeColor,
                    style = Stroke(
                        width = strokeWidth,
                        cap = StrokeCap.Round,
                        pathEffect = if (!edge.type.isFamily && !isHighlighted) socialDashEffect else null
                    )
                )

                if (geom.isDirectional) {
                    val tipX = geom.arrowTipWorld.x * z + pan.x
                    val tipY = geom.arrowTipWorld.y * z + pan.y
                    val leftX = geom.arrowLeftWorld.x * z + pan.x
                    val leftY = geom.arrowLeftWorld.y * z + pan.y
                    val rightX = geom.arrowRightWorld.x * z + pan.x
                    val rightY = geom.arrowRightWorld.y * z + pan.y
                    reusableArrowPath.reset()
                    reusableArrowPath.moveTo(tipX, tipY)
                    reusableArrowPath.lineTo(leftX, leftY)
                    reusableArrowPath.lineTo(rightX, rightY)
                    reusableArrowPath.close()
                    drawPath(reusableArrowPath, color = strokeColor)
                }

                if (showEdgeLabels && geom.labelText.isNotEmpty()) {
                    val labelCenter = Offset(geom.labelWorld.x * z + pan.x, geom.labelWorld.y * z + pan.y)
                    val measured = cachedText("edge:${geom.labelText}", geom.labelText, edgeLabelStyle)
                    val bgPadX = 6f
                    val bgPadY = 2f
                    val topLeft = Offset(
                        x = labelCenter.x - measured.size.width * 0.5f,
                        y = labelCenter.y - measured.size.height * 0.5f
                    )
                    drawRoundRect(
                        color = colorScheme.surface.copy(alpha = 0.90f),
                        topLeft = Offset(topLeft.x - bgPadX, topLeft.y - bgPadY),
                        size = Size(
                            measured.size.width + bgPadX * 2f,
                            measured.size.height + bgPadY * 2f
                        ),
                        cornerRadius = CornerRadius(8f, 8f)
                    )
                    drawText(textLayoutResult = measured, topLeft = topLeft)
                }
            }

            // 1.5 Ghost predicted edges (culled, dashed, cached label)
            if (showGhostPredictions && ghostPredictions.isNotEmpty()) {
                for (ghost in ghostPredictions) {
                    val sPt = positions[ghost.fromId] ?: continue
                    val tPt = positions[ghost.toId] ?: continue
                    val minGx = min(sPt.x, tPt.x)
                    val maxGx = max(sPt.x, tPt.x)
                    val minGy = min(sPt.y, tPt.y)
                    val maxGy = max(sPt.y, tPt.y)
                    if (maxGx < viewMinX || minGx > viewMaxX || maxGy < viewMinY || minGy > viewMaxY) {
                        continue
                    }

                    val start = Offset(sPt.x * z + pan.x, sPt.y * z + pan.y)
                    val end = Offset(tPt.x * z + pan.x, tPt.y * z + pan.y)
                    val ghostColor = when (ghost.confidence) {
                        PredictionConfidence.HIGH -> colorScheme.tertiary.copy(alpha = 0.72f)
                        PredictionConfidence.MEDIUM -> colorScheme.secondary.copy(alpha = 0.60f)
                        PredictionConfidence.LOW -> colorScheme.outline.copy(alpha = 0.50f)
                    }
                    drawLine(
                        color = ghostColor,
                        start = start,
                        end = end,
                        strokeWidth = (2.4f * z).coerceIn(1.5f, 3.8f),
                        pathEffect = ghostDashEffect,
                        cap = StrokeCap.Round
                    )
                    if (showEdgeLabels && !lowPowerMode) {
                        val mid = Offset((start.x + end.x) * 0.5f, (start.y + end.y) * 0.5f)
                        val ghostLabel = "? ${ghost.suggestedForwardLabel.take(12)}"
                        val measured = cachedText("ghost:$ghostLabel", ghostLabel, edgeLabelStyle)
                        val topLeft = Offset(
                            x = mid.x - measured.size.width * 0.5f,
                            y = mid.y - measured.size.height * 0.5f
                        )
                        drawRoundRect(
                            color = colorScheme.surface.copy(alpha = 0.85f),
                            topLeft = Offset(topLeft.x - 5f, topLeft.y - 2f),
                            size = Size(measured.size.width + 10f, measured.size.height + 4f),
                            cornerRadius = CornerRadius(8f, 8f)
                        )
                        drawText(textLayoutResult = measured, topLeft = topLeft)
                    }
                }
            }

            // 2. Nodes with viewport culling & reused clip path
            for (node in nodes) {
                val pt = positions[node.id] ?: continue
                if (pt.x < viewMinX || pt.x > viewMaxX || pt.y < viewMinY || pt.y > viewMaxY) {
                    continue
                }

                val center = Offset(pt.x * z + pan.x, pt.y * z + pan.y)
                val isRoot = node.id == rootPersonId
                val isSelected = node.id == selectedNodeId
                val isOnPath = node.id in highlightedNodeIds
                val dimmed = highlightedPath != null && !isOnPath
                val alpha = if (dimmed) 0.35f else 1f

                if ((isSelected || isOnPath) && showDecorations) {
                    drawCircle(
                        color = colorScheme.primary.copy(alpha = if (isOnPath) 0.28f * pulsePhase else 0.26f),
                        radius = nodeRadiusScreen * 1.38f,
                        center = center
                    )
                }

                if (isRoot && showDecorations) {
                    drawCircle(
                        color = colorScheme.primary.copy(alpha = alpha),
                        radius = nodeRadiusScreen + (5.5f * z).coerceAtLeast(3f),
                        center = center,
                        style = Stroke(width = (3f * z).coerceIn(2f, 5f))
                    )
                }

                val fillColor = (nodeColors[node.id] ?: colorScheme.primary).copy(alpha = alpha)
                drawCircle(
                    color = fillColor,
                    radius = nodeRadiusScreen,
                    center = center
                )

                val thumb = node.avatarPath?.let { thumbnails[it] }
                if (thumb != null) {
                    reusableClipPath.reset()
                    reusableClipPath.addOval(
                        Rect(
                            left = center.x - nodeRadiusScreen,
                            top = center.y - nodeRadiusScreen,
                            right = center.x + nodeRadiusScreen,
                            bottom = center.y + nodeRadiusScreen
                        )
                    )
                    clipPath(reusableClipPath) {
                        val side = (nodeRadiusScreen * 2f).roundToInt().coerceAtLeast(1)
                        drawImage(
                            image = thumb,
                            dstOffset = IntOffset(
                                x = (center.x - nodeRadiusScreen).roundToInt(),
                                y = (center.y - nodeRadiusScreen).roundToInt()
                            ),
                            dstSize = IntSize(side, side),
                            alpha = alpha
                        )
                    }
                } else if (z >= 0.42f) {
                    val initialsMeasured = cachedText("init:${node.initials}", node.initials, initialsStyle)
                    drawText(
                        textLayoutResult = initialsMeasured,
                        topLeft = Offset(
                            x = center.x - initialsMeasured.size.width * 0.5f,
                            y = center.y - initialsMeasured.size.height * 0.5f
                        ),
                        alpha = alpha
                    )
                }

                drawCircle(
                    color = when {
                        isSelected -> colorScheme.primary
                        node.isPlaceholder -> colorScheme.outline.copy(alpha = alpha)
                        else -> colorScheme.surface.copy(alpha = alpha)
                    },
                    radius = nodeRadiusScreen,
                    center = center,
                    style = Stroke(
                        width = if (isSelected) (3.5f * z).coerceIn(2f, 5f) else (2f * z).coerceIn(1.2f, 3.5f),
                        pathEffect = if (node.isPlaceholder) placeholderDashEffect else null
                    )
                )

                if (isRoot && showDecorations) {
                    val pillW = meBadgeMeasured.size.width + 12f
                    val pillH = meBadgeMeasured.size.height + 4f
                    val pillTopLeft = Offset(
                        x = center.x - pillW * 0.5f,
                        y = center.y - nodeRadiusScreen - pillH * 0.65f
                    )
                    drawRoundRect(
                        color = colorScheme.primary,
                        topLeft = pillTopLeft,
                        size = Size(pillW, pillH),
                        cornerRadius = CornerRadius(pillH * 0.5f, pillH * 0.5f)
                    )
                    drawText(
                        textLayoutResult = meBadgeMeasured,
                        topLeft = Offset(pillTopLeft.x + 6f, pillTopLeft.y + 2f)
                    )
                }

                if (showNames) {
                    val shortName = nodeDisplayNames[node.id].orEmpty()
                    if (shortName.isNotEmpty()) {
                        val nameMeasured = cachedText("name:${node.id}:$shortName", shortName, nameStyle)
                        val topLeft = Offset(
                            x = center.x - nameMeasured.size.width * 0.5f,
                            y = center.y + nodeRadiusScreen + 6f
                        )
                        drawRoundRect(
                            color = colorScheme.surface.copy(alpha = 0.78f * alpha),
                            topLeft = Offset(topLeft.x - 5f, topLeft.y - 1f),
                            size = Size(nameMeasured.size.width + 10f, nameMeasured.size.height + 2f),
                            cornerRadius = CornerRadius(6f, 6f)
                        )
                        drawText(
                            textLayoutResult = nameMeasured,
                            topLeft = topLeft,
                            alpha = alpha
                        )
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawDotGrid(pan: Offset, zoom: Float, dotColor: Color) {
    val spacing = (60f * zoom).coerceAtLeast(28f)
    if (!spacing.isFinite() || spacing <= 0f) return
    val startX = ((pan.x % spacing) + spacing) % spacing
    val startY = ((pan.y % spacing) + spacing) % spacing
    val radius = (1.6f * zoom).coerceIn(1f, 2.5f)
    var x = startX
    while (x < size.width) {
        var y = startY
        while (y < size.height) {
            drawCircle(color = dotColor, radius = radius, center = Offset(x, y))
            y += spacing
        }
        x += spacing
    }
}

private fun pointToSegmentDistance(
    px: Float,
    py: Float,
    x1: Float,
    y1: Float,
    x2: Float,
    y2: Float
): Float {
    val dx = x2 - x1
    val dy = y2 - y1
    val lenSq = dx * dx + dy * dy
    if (lenSq < 0.0001f) {
        return sqrt((px - x1) * (px - x1) + (py - y1) * (py - y1))
    }
    val t = (((px - x1) * dx + (py - y1) * dy) / lenSq).coerceIn(0f, 1f)
    val projX = x1 + t * dx
    val projY = y1 + t * dy
    return sqrt((px - projX) * (px - projX) + (py - projY) * (py - projY))
}

private fun quadraticPoint(p0: Offset, p1: Offset, p2: Offset, t: Float): Offset {
    val inv = 1f - t
    val x = inv * inv * p0.x + 2f * inv * t * p1.x + t * t * p2.x
    val y = inv * inv * p0.y + 2f * inv * t * p1.y + t * t * p2.y
    return Offset(x, y)
}

private fun edgeColorForType(type: RelationType, fallback: Color): Color = when (type) {
    RelationType.PARENT_OF -> Color(0xFF0E7C7B)
    RelationType.SPOUSE_OF -> Color(0xFFC85A7C)
    RelationType.SIBLING_OF -> Color(0xFF3A7CA5)
    RelationType.FRIEND_OF -> Color(0xFF2D936C)
    RelationType.CLASSMATE_OF -> Color(0xFF5B63B7)
    RelationType.COLLEAGUE_OF -> Color(0xFFD97706)
    RelationType.MENTOR_OF -> Color(0xFF7E57C2)
    RelationType.NEIGHBOR_OF -> Color(0xFF607D8B)
    RelationType.CUSTOM -> fallback
}

private fun edgeDisplayLabel(edge: RelationEdge): String = when (edge.type) {
    RelationType.PARENT_OF -> "Parent"
    RelationType.SPOUSE_OF -> "Spouse"
    RelationType.SIBLING_OF -> "Sibling"
    RelationType.FRIEND_OF -> "Friend"
    RelationType.CLASSMATE_OF -> "Classmate"
    RelationType.COLLEAGUE_OF -> "Colleague"
    RelationType.MENTOR_OF -> "Mentor"
    RelationType.NEIGHBOR_OF -> "Neighbor"
    RelationType.CUSTOM -> edge.customForwardLabel.take(14)
}
