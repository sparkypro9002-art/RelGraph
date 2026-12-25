package com.relgraph.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.relgraph.app.domain.inference.PredictedRelation
import com.relgraph.app.domain.inference.PredictionConfidence
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import com.relgraph.app.domain.search.RelationTypeItem
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuggestedRelationsSheet(
    workspaceId: String,
    predictions: List<PredictedRelation>,
    allNodes: List<PersonNode>,
    allRelationTypes: List<RelationTypeItem>,
    recentRelationIds: List<String>,
    onAccept: (PredictedRelation, RelationEdge?) -> Unit,
    onAcceptAllHigh: () -> Unit,
    onDismissPrediction: (PredictedRelation) -> Unit,
    onCreateCustomRelation: (String, String, String, Boolean) -> RelationTypeItem,
    onRecordRecentRelation: (String) -> Unit,
    onClose: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val nodeMap = remember(allNodes) { allNodes.associateBy { it.id } }
    val grouped = remember(predictions) {
        predictions.groupBy { it.confidence }
    }
    val highCount = grouped[PredictionConfidence.HIGH]?.size ?: 0
    var overridingPred by remember { mutableStateOf<PredictedRelation?>(null) }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Suggested Relations (${predictions.size})",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (highCount > 0) {
                Button(
                    onClick = onAcceptAllHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Accept All High-Confidence ($highCount)")
                }
            }

            if (predictions.isEmpty()) {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No new inferred links right now. Add more family members or siblings to discover missing relations.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(18.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(400.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    listOf(
                        PredictionConfidence.HIGH,
                        PredictionConfidence.MEDIUM,
                        PredictionConfidence.LOW
                    ).forEach { confidence ->
                        val itemsForGroup = grouped[confidence].orEmpty()
                        if (itemsForGroup.isNotEmpty()) {
                            item(key = "hdr_${confidence.name}") {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = when (confidence) {
                                            PredictionConfidence.HIGH -> MaterialTheme.colorScheme.primaryContainer
                                            PredictionConfidence.MEDIUM -> MaterialTheme.colorScheme.secondaryContainer
                                            PredictionConfidence.LOW -> MaterialTheme.colorScheme.surfaceVariant
                                        }
                                    ) {
                                        Text(
                                            text = "${confidence.label} Confidence (${itemsForGroup.size})",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                    HorizontalDivider(modifier = Modifier.weight(1f))
                                }
                            }
                            items(
                                items = itemsForGroup,
                                key = { it.canonicalKey },
                                contentType = { "prediction_card" }
                            ) { pred ->
                                val fromName = nodeMap[pred.fromId]?.displayLabel ?: "Unknown"
                                val toName = nodeMap[pred.toId]?.displayLabel ?: "Unknown"
                                Card(
                                    shape = RoundedCornerShape(14.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "$fromName — ${pred.suggestedForwardLabel} → $toName",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = pred.reasonText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Button(
                                                onClick = { onAccept(pred, null) },
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Accept")
                                            }
                                            OutlinedButton(
                                                onClick = { overridingPred = pred }
                                            ) {
                                                Icon(Icons.Rounded.Edit, contentDescription = "Customize relation", modifier = Modifier.size(16.dp))
                                            }
                                            TextButton(
                                                onClick = { onDismissPrediction(pred) }
                                            ) {
                                                Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(2.dp))
                                                Text("Reject")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    overridingPred?.let { pred ->
        val fromName = nodeMap[pred.fromId]?.displayLabel ?: "From"
        val toName = nodeMap[pred.toId]?.displayLabel ?: "To"
        SearchableRelationPickerSheet(
            allTypes = allRelationTypes,
            recentIds = recentRelationIds,
            selectedId = null,
            fromName = fromName,
            toName = toName,
            onSelect = { chosen ->
                onRecordRecentRelation(chosen.id)
                val edge = RelationEdge(
                    id = UUID.randomUUID().toString(),
                    workspaceId = workspaceId,
                    sourceId = pred.fromId,
                    targetId = pred.toId,
                    type = chosen.baseType,
                    customForwardLabel = if (chosen.baseType == RelationType.CUSTOM) chosen.forwardLabel else "",
                    customInverseLabel = if (chosen.baseType == RelationType.CUSTOM) chosen.inverseLabel else "",
                    contextNote = "Inferred (customized): ${pred.reasonText}".take(160),
                    origin = RelationEdge.ORIGIN_INFERRED_ACCEPTED
                )
                onAccept(pred, edge)
                overridingPred = null
            },
            onCreateCustom = onCreateCustomRelation,
            onDismiss = { overridingPred = null }
        )
    }
}
