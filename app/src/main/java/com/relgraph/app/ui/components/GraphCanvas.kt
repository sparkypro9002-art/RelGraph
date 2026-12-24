package com.relgraph.app.ui.components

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
import androidx.compose.ui.text.TextMeasurer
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
private const val NODE_RADIUS_WORLD = 34f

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
    onGhostTap: (PredictedRelation) -> Unit = {},
    onNodeTap: (String) -> Unit,
    onCanvasTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()

    val pulseTransition = rememberInfiniteTransition(label = "path_pulse")
    val pulsePhase by pulseTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    val latestNodes by rememberUpdatedState(nodes)
    val latestPositions by rememberUpdatedState(layoutResult.positions)
    val latestGhosts by rememberUpdatedState(ghostPredictions)
    val latestShowGhosts by rememberUpdatedState(showGhostPredictions)
    val latestOnGhostTap by rememberUpdatedState(onGhostTap)
    val latestOnNodeTap by rememberUpdatedState(onNodeTap)
    val latestOnCanvasTap by rememberUpdatedState(onCanvasTap)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colorScheme.background)
    ) {
        val viewportWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val viewportHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val minHitRadiusPx = with(density) { 28.dp.toPx() }

        var zoom by remember { mutableFloatStateOf(1f) }
        var panOffset by remember { mutableStateOf(Offset(viewportWidthPx * 0.5f, viewportHeightPx * 0.5f)) }

        fun applyFitAll() {
            val positions = layoutResult.positions
            if (positions.isEmpty()) {
                zoom = 1f
                panOffset = Offset(viewportWidthPx * 0.5f, viewportHeightPx * 0.5f)
                return
            }
            if (positions.size == 1) {
                val p = positions.values.first()
                zoom = 1.15f
                panOffset = Offset(
                    x = viewportWidthPx * 0.5f - p.x * zoom,
                    y = viewportHeightPx * 0.5f - p.y * zoom
                )
                return
            }
            val bounds = layoutResult.bounds
            val pad = 160f
            val contentW = (bounds.width + pad * 2f).coerceAtLeast(1f)
            val contentH = (bounds.height + pad * 2f).coerceAtLeast(1f)
            val fitZoom = min(viewportWidthPx / contentW, viewportHeightPx / contentH)
                .coerceIn(MIN_ZOOM, 1.35f)
            zoom = if (fitZoom.isFinite()) fitZoom else 1f
            panOffset = Offset(
                x = viewportWidthPx * 0.5f - bounds.centerX * zoom,
                y = viewportHeightPx * 0.5f - bounds.centerY * zoom
            )
        }

        LaunchedEffect(fitAllRequestToken, layoutResult.positions.isEmpty(), viewportWidthPx, viewportHeightPx) {
            applyFitAll()
        }

        LaunchedEffect(centerOnNodeRequest?.second) {
            val req = centerOnNodeRequest ?: return@LaunchedEffect
            val targetPoint = layoutResult.positions[req.first] ?: return@LaunchedEffect
            val targetZoom = zoom.coerceIn(0.85f, 1.4f)
            zoom = targetZoom
            panOffset = Offset(
                x = viewportWidthPx * 0.5f - targetPoint.x * targetZoom,
                y = viewportHeightPx * 0.5f - targetPoint.y * targetZoom
            )
        }

        val currentZoom by rememberUpdatedState(zoom)
        val currentPan by rememberUpdatedState(panOffset)

        val pairEdgeGroups = remember(edges) {
            val grouped = mutableMapOf<Pair<String, String>, MutableList<RelationEdge>>()
            for (edge in edges) {
                val key = if (edge.sourceId <= edge.targetId) {
                    edge.sourceId to edge.targetId
                } else {
                    edge.targetId to edge.sourceId
                }
                grouped.getOrPut(key) { mutableListOf() }.add(edge)
            }
            grouped
        }

        val highlightedEdgeIds = remember(highlightedPath) {
            highlightedPath?.steps?.mapTo(mutableSetOf()) { it.edgeId } ?: emptySet()
        }
        val highlightedNodeIds = remember(highlightedPath) {
            highlightedPath?.nodeIds?.toSet() ?: emptySet()
        }

        val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f) }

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

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                // Gesture detector 1: Pan & pinch-zoom around centroid
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, gestureZoom, _ ->
                        val oldZoom = currentZoom
                        val oldPan = currentPan
                        val nextZoom = (oldZoom * gestureZoom).coerceIn(MIN_ZOOM, MAX_ZOOM)
                        val worldAtCentroid = Offset(
                            x = (centroid.x - oldPan.x) / oldZoom.coerceAtLeast(0.001f),
                            y = (centroid.y - oldPan.y) / oldZoom.coerceAtLeast(0.001f)
                        )
                        val nextPan = Offset(
                            x = centroid.x - worldAtCentroid.x * nextZoom + pan.x,
                            y = centroid.y - worldAtCentroid.y * nextZoom + pan.y
                        )
                        if (nextZoom.isFinite() && nextPan.x.isFinite() && nextPan.y.isFinite()) {
                            zoom = nextZoom
                            panOffset = nextPan
                        }
                    }
                }
                // Gesture detector 2: Tap (with min 28.dp screen hit radius) & double-tap zoom/reset
                .pointerInput(viewportWidthPx, viewportHeightPx, minHitRadiusPx) {
                    detectTapGestures(
                        onTap = { tapOffset ->
                            val z = currentZoom.coerceAtLeast(0.001f)
                            val p = currentPan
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
                                var hitGhost: PredictedRelation? = null
                                var bestDist = minHitRadiusPx
                                for (ghost in latestGhosts) {
                                    val sPt = positions[ghost.fromId] ?: continue
                                    val tPt = positions[ghost.toId] ?: continue
                                    val sx = sPt.x * z + p.x
                                    val sy = sPt.y * z + p.y
                                    val tx = tPt.x * z + p.x
                                    val ty = tPt.y * z + p.y
                                    val dist = pointToSegmentDistance(tapOffset.x, tapOffset.y, sx, sy, tx, ty)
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
                            if (currentZoom > 1.35f || currentZoom < 0.75f) {
                                applyFitAll()
                            } else {
                                val oldZoom = currentZoom
                                val oldPan = currentPan
                                val nextZoom = (oldZoom * 1.6f).coerceIn(MIN_ZOOM, MAX_ZOOM)
                                val worldX = (tapOffset.x - oldPan.x) / oldZoom.coerceAtLeast(0.001f)
                                val worldY = (tapOffset.y - oldPan.y) / oldZoom.coerceAtLeast(0.001f)
                                zoom = nextZoom
                                panOffset = Offset(
                                    x = viewportWidthPx * 0.5f - worldX * nextZoom,
                                    y = viewportHeightPx * 0.5f - worldY * nextZoom
                                )
                            }
                        }
                    )
                }
        ) {
            val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
            val pan = panOffset
            val positions = layoutResult.positions
            val showEdgeLabels = z >= LABEL_ZOOM_THRESHOLD
            val showNames = z >= 0.30f
            val nodeRadiusScreen = NODE_RADIUS_WORLD * z

            fun toScreen(point: GraphPoint): Offset {
                return Offset(point.x * z + pan.x, point.y * z + pan.y)
            }

            // Subtle background dot grid for spatial orientation
            drawDotGrid(
                pan = pan,
                zoom = z,
                dotColor = colorScheme.outline.copy(alpha = 0.16f)
            )

            // 1. Edges
            for ((_, groupEdges) in pairEdgeGroups) {
                val count = groupEdges.size
                groupEdges.forEachIndexed { idx, edge ->
                    val sPt = positions[edge.sourceId] ?: return@forEachIndexed
                    val tPt = positions[edge.targetId] ?: return@forEachIndexed
                    val start = toScreen(sPt)
                    val end = toScreen(tPt)

                    val isHighlighted = edge.id in highlightedEdgeIds
                    val baseColor = edgeColorForType(edge.type, colorScheme.outline)
                    val strokeColor = if (isHighlighted) {
                        colorScheme.primary.copy(alpha = pulsePhase)
                    } else {
                        baseColor.copy(alpha = if (highlightedPath != null) 0.25f else 0.78f)
                    }
                    val strokeWidth = if (isHighlighted) {
                        (5.2f * z).coerceIn(3f, 8f)
                    } else {
                        (2.4f * z).coerceIn(1.2f, 4f)
                    }

                    val dx = end.x - start.x
                    val dy = end.y - start.y
                    val len = sqrt(dx * dx + dy * dy)
                    if (!len.isFinite() || len < 1f) return@forEachIndexed

                    val nx = -dy / len
                    val ny = dx / len
                    val curveIndex = idx - (count - 1) * 0.5f
                    val curveOffset = curveIndex * (48f * z)
                    val mid = Offset(
                        x = (start.x + end.x) * 0.5f + nx * curveOffset,
                        y = (start.y + end.y) * 0.5f + ny * curveOffset
                    )

                    val edgePath = Path().apply {
                        moveTo(start.x, start.y)
                        quadraticTo(mid.x, mid.y, end.x, end.y)
                    }

                    if (isHighlighted) {
                        drawPath(
                            path = edgePath,
                            color = colorScheme.primary.copy(alpha = 0.22f * pulsePhase),
                            style = Stroke(width = strokeWidth * 2.4f, cap = StrokeCap.Round)
                        )
                    }

                    drawPath(
                        path = edgePath,
                        color = strokeColor,
                        style = Stroke(
                            width = strokeWidth,
                            cap = StrokeCap.Round,
                            pathEffect = if (!edge.type.isFamily && !isHighlighted) {
                                PathEffect.dashPathEffect(floatArrayOf(8f * z, 6f * z), 0f)
                            } else {
                                null
                            }
                        )
                    )

                    // Subtle directional arrow near target node for directional edges
                    if (!edge.type.isSymmetric && len > nodeRadiusScreen * 2.6f) {
                        val tangentX = end.x - mid.x
                        val tangentY = end.y - mid.y
                        val angle = atan2(tangentY.toDouble(), tangentX.toDouble())
                        val arrowDist = nodeRadiusScreen + 6f * z
                        val tip = Offset(
                            x = end.x - (cos(angle) * arrowDist).toFloat(),
                            y = end.y - (sin(angle) * arrowDist).toFloat()
                        )
                        val arrowLen = (11f * z).coerceIn(5f, 15f)
                        val leftWing = Offset(
                            x = tip.x - (cos(angle - PI / 6.0) * arrowLen).toFloat(),
                            y = tip.y - (sin(angle - PI / 6.0) * arrowLen).toFloat()
                        )
                        val rightWing = Offset(
                            x = tip.x - (cos(angle + PI / 6.0) * arrowLen).toFloat(),
                            y = tip.y - (sin(angle + PI / 6.0) * arrowLen).toFloat()
                        )
                        val arrowPath = Path().apply {
                            moveTo(tip.x, tip.y)
                            lineTo(leftWing.x, leftWing.y)
                            lineTo(rightWing.x, rightWing.y)
                            close()
                        }
                        drawPath(arrowPath, color = strokeColor)
                    }

                    // Edge label smoothly hidden below 0.55f zoom
                    if (showEdgeLabels) {
                        val label = edgeDisplayLabel(edge)
                        if (label.isNotEmpty()) {
                            val labelCenter = quadraticPoint(start, mid, end, 0.5f)
                            val measured = textMeasurer.measure(
                                text = label,
                                style = edgeLabelStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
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
                            drawText(
                                textLayoutResult = measured,
                                topLeft = topLeft
                            )
                        }
                    }
                }
            }

            // 1.5 Ghost predicted edges (dashed, translucent, tappable)
            if (showGhostPredictions && ghostPredictions.isNotEmpty()) {
                val ghostDash = PathEffect.dashPathEffect(floatArrayOf(12f * z, 9f * z), 0f)
                for (ghost in ghostPredictions) {
                    val sPt = positions[ghost.fromId] ?: continue
                    val tPt = positions[ghost.toId] ?: continue
                    val start = toScreen(sPt)
                    val end = toScreen(tPt)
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
                        pathEffect = ghostDash,
                        cap = StrokeCap.Round
                    )
                    if (showEdgeLabels) {
                        val mid = Offset((start.x + end.x) * 0.5f, (start.y + end.y) * 0.5f)
                        val measured = textMeasurer.measure(
                            text = "? ${ghost.suggestedForwardLabel.take(12)}",
                            style = edgeLabelStyle.copy(color = ghostColor),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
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

            // 2. Nodes
            for (node in nodes) {
                val pt = positions[node.id] ?: continue
                val center = toScreen(pt)
                val isRoot = node.id == rootPersonId
                val isSelected = node.id == selectedNodeId
                val isOnPath = node.id in highlightedNodeIds
                val dimmed = highlightedPath != null && !isOnPath
                val alpha = if (dimmed) 0.35f else 1f

                // Quick viewport culling for smooth 60fps on 4GB RAM devices
                val cullMargin = nodeRadiusScreen + 120f
                if (center.x < -cullMargin || center.x > size.width + cullMargin ||
                    center.y < -cullMargin || center.y > size.height + cullMargin
                ) {
                    continue
                }

                // Highlight halo for selected or path nodes
                if (isSelected || isOnPath) {
                    drawCircle(
                        color = colorScheme.primary.copy(alpha = if (isOnPath) 0.28f * pulsePhase else 0.26f),
                        radius = nodeRadiusScreen * 1.38f,
                        center = center
                    )
                }

                // Outer double ring for "Me" root node
                if (isRoot) {
                    drawCircle(
                        color = colorScheme.primary.copy(alpha = alpha),
                        radius = nodeRadiusScreen + (5.5f * z).coerceAtLeast(3f),
                        center = center,
                        style = Stroke(width = (3f * z).coerceIn(2f, 5f))
                    )
                }

                val fillColor = deterministicNodeColor(node.id).copy(alpha = alpha)
                drawCircle(
                    color = fillColor,
                    radius = nodeRadiusScreen,
                    center = center
                )

                val thumb = node.avatarPath?.let { thumbnails[it] }
                if (thumb != null) {
                    val clipCircle = Path().apply {
                        addOval(
                            Rect(
                                left = center.x - nodeRadiusScreen,
                                top = center.y - nodeRadiusScreen,
                                right = center.x + nodeRadiusScreen,
                                bottom = center.y + nodeRadiusScreen
                            )
                        )
                    }
                    clipPath(clipCircle) {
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
                } else if (z >= 0.35f) {
                    val initialsMeasured = textMeasurer.measure(
                        text = node.initials,
                        style = initialsStyle.copy(
                            color = Color.White.copy(alpha = alpha),
                            fontSize = (15f * z).coerceIn(9f, 20f).sp
                        ),
                        maxLines = 1
                    )
                    drawText(
                        textLayoutResult = initialsMeasured,
                        topLeft = Offset(
                            x = center.x - initialsMeasured.size.width * 0.5f,
                            y = center.y - initialsMeasured.size.height * 0.5f
                        )
                    )
                }

                // Border (dashed for placeholder nodes)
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
                        pathEffect = if (node.isPlaceholder) dashEffect else null
                    )
                )

                // "ME" pill badge on top of active user's root node
                if (isRoot && z >= 0.4f) {
                    val meMeasured = textMeasurer.measure("ME", style = meBadgeStyle, maxLines = 1)
                    val pillW = meMeasured.size.width + 12f
                    val pillH = meMeasured.size.height + 4f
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
                        textLayoutResult = meMeasured,
                        topLeft = Offset(pillTopLeft.x + 6f, pillTopLeft.y + 2f)
                    )
                }

                // Node display label below circle
                if (showNames) {
                    val shortName = node.displayLabel.take(18) + if (node.displayLabel.length > 18) "…" else ""
                    val nameMeasured = textMeasurer.measure(
                        text = shortName,
                        style = nameStyle.copy(color = colorScheme.onBackground.copy(alpha = alpha)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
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
                        topLeft = topLeft
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawDotGrid(pan: Offset, zoom: Float, dotColor: Color) {
    val spacing = (60f * zoom).coerceAtLeast(24f)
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
