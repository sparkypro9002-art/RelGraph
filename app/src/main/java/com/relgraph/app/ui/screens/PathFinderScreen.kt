package com.relgraph.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import com.relgraph.app.ui.components.AvatarCircle
import com.relgraph.app.ui.components.deterministicNodeColor
import com.relgraph.app.ui.state.RelGraphUiState
import com.relgraph.app.ui.state.RelGraphViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PathFinderScreen(
    uiState: RelGraphUiState,
    viewModel: RelGraphViewModel,
    initialFromNodeId: String?,
    onBack: () -> Unit
) {
    val sortedNodes = remember(uiState.allNodes) {
        uiState.allNodes.sortedBy { it.fullName.lowercase() }
    }
    val defaultFrom = initialFromNodeId
        ?.takeIf { id -> sortedNodes.any { it.id == id } }
        ?: uiState.activeProfile?.rootPersonId?.takeIf { id -> sortedNodes.any { it.id == id } }
        ?: sortedNodes.firstOrNull()?.id

    var fromId by remember(defaultFrom) { mutableStateOf(defaultFrom) }
    var toId by remember {
        mutableStateOf(sortedNodes.firstOrNull { it.id != defaultFrom }?.id ?: defaultFrom)
    }
    var fromExpanded by remember { mutableStateOf(false) }
    var toExpanded by remember { mutableStateOf(false) }

    val nodeMap = remember(sortedNodes) { sortedNodes.associateBy { it.id } }
    val pathResult = remember(fromId, toId, uiState.allNodes, uiState.allEdges) {
        val a = fromId
        val b = toId
        if (a != null && b != null) viewModel.computePathBetween(a, b) else null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Path Finder & Kinship") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (sortedNodes.isEmpty()) {
                Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Add people to your graph first to discover shortest paths and kinship titles.",
                        modifier = Modifier.padding(20.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ExposedDropdownMenuBox(
                            expanded = fromExpanded,
                            onExpandedChange = { fromExpanded = it }
                        ) {
                            OutlinedTextField(
                                value = fromId?.let { nodeMap[it]?.fullName } ?: "Select Person A",
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Person A (From)") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(fromExpanded) },
                                modifier = Modifier
                                    .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true)
                                    .fillMaxWidth()
                            )
                            ExposedDropdownMenu(
                                expanded = fromExpanded,
                                onDismissRequest = { fromExpanded = false }
                            ) {
                                sortedNodes.forEach { node ->
                                    DropdownMenuItem(
                                        text = { Text(node.fullName) },
                                        onClick = { fromId = node.id; fromExpanded = false }
                                    )
                                }
                            }
                        }

                        ExposedDropdownMenuBox(
                            expanded = toExpanded,
                            onExpandedChange = { toExpanded = it }
                        ) {
                            OutlinedTextField(
                                value = toId?.let { nodeMap[it]?.fullName } ?: "Select Person B",
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Person B (To)") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(toExpanded) },
                                modifier = Modifier
                                    .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true)
                                    .fillMaxWidth()
                            )
                            ExposedDropdownMenu(
                                expanded = toExpanded,
                                onDismissRequest = { toExpanded = false }
                            ) {
                                sortedNodes.forEach { node ->
                                    DropdownMenuItem(
                                        text = { Text(node.fullName) },
                                        onClick = { toId = node.id; toExpanded = false }
                                    )
                                }
                            }
                        }
                    }

                    IconButton(
                        onClick = {
                            val temp = fromId
                            fromId = toId
                            toId = temp
                        }
                    ) {
                        Icon(Icons.Rounded.SwapHoriz, contentDescription = "Swap people")
                    }
                }

                if (pathResult == null) {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No connection path found between these two people yet.",
                            modifier = Modifier.padding(20.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Kinship / Relation",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = pathResult.kinshipTitle,
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = pathResult.humanSummary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = "${pathResult.steps.size} hop(s)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Button(
                                onClick = { viewModel.highlightPathOnGraph(pathResult) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.Route, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Highlight on Graph")
                            }
                        }
                    }

                    Text(
                        text = "Step-by-Step Chain",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )

                    pathResult.nodeIds.forEachIndexed { idx, nodeId ->
                        val person = nodeMap[nodeId] ?: return@forEachIndexed
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AvatarCircle(
                                    initials = person.initials,
                                    size = 38.dp,
                                    backgroundColor = deterministicNodeColor(person.id),
                                    thumbnail = person.avatarPath?.let { uiState.thumbnails[it] }
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = person.fullName,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val stepLabel = if (idx == 0) {
                                        "Starting node"
                                    } else {
                                        pathResult.steps.getOrNull(idx - 1)?.relationLabel.orEmpty()
                                    }
                                    Text(
                                        text = stepLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
