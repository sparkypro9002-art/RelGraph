package com.relgraph.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.relgraph.app.domain.model.LayoutMode
import com.relgraph.app.ui.components.AvatarCircle
import com.relgraph.app.ui.components.CircleTagSelector
import com.relgraph.app.ui.components.GraphCanvas
import com.relgraph.app.ui.state.ExportConfig
import com.relgraph.app.ui.state.RelGraphUiState
import com.relgraph.app.ui.state.RelGraphViewModel
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GraphExplorerScreen(
    uiState: RelGraphUiState,
    viewModel: RelGraphViewModel,
    snackbarHostState: SnackbarHostState,
    onSwitchProfile: () -> Unit,
    onOpenPathFinder: (String?) -> Unit,
    onOpenJoinMerge: (initialTab: Int, mergeSeedId: String?) -> Unit,
    onOpenSettings: () -> Unit
) {
    val activeProfile = uiState.activeProfile ?: return
    var showSearch by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showAddPersonDialog by remember { mutableStateOf(false) }
    var showQuickLinkForNodeId by remember { mutableStateOf<String?>(null) }
    var createFirstRootNode by remember { mutableStateOf(false) }
    var showPersonSheet by remember { mutableStateOf(false) }

    val activeFilterCount = remember(uiState.filter) {
        var count = 0
        if (uiState.filter.maxDepth != null) count++
        if (uiState.filter.familyOnly) count++
        if (uiState.filter.allowedTags.isNotEmpty()) count++
        count
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    val initials = activeProfile.displayName.trim()
                        .split(Regex("\\s+"))
                        .filter { it.isNotEmpty() }
                        .take(2)
                        .joinToString("") { it.first().uppercase() }
                        .ifBlank { "P" }
                    AssistChip(
                        onClick = onSwitchProfile,
                        label = {
                            Text(
                                text = activeProfile.displayName,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            AvatarCircle(
                                initials = initials,
                                size = 22.dp,
                                backgroundColor = Color(activeProfile.avatarColorHex),
                                thumbnail = activeProfile.avatarPath?.let { uiState.thumbnails[it] }
                            )
                        }
                    )
                },
                actions = {
                    IconButton(onClick = { showSearch = !showSearch }) {
                        Icon(Icons.Rounded.Search, contentDescription = "Search people")
                    }
                    IconButton(
                        onClick = {
                            val next = if (uiState.layoutMode == LayoutMode.TREE) {
                                LayoutMode.NETWORK
                            } else {
                                LayoutMode.TREE
                            }
                            viewModel.setLayoutMode(next)
                        }
                    ) {
                        Icon(
                            imageVector = if (uiState.layoutMode == LayoutMode.TREE) {
                                Icons.Rounded.Hub
                            } else {
                                Icons.Rounded.AccountTree
                            },
                            contentDescription = if (uiState.layoutMode == LayoutMode.TREE) {
                                "Switch to Network layout"
                            } else {
                                "Switch to Tree layout"
                            }
                        )
                    }
                    IconButton(onClick = { showFilterSheet = true }) {
                        Icon(
                            imageVector = Icons.Rounded.FilterList,
                            contentDescription = "Filter graph",
                            tint = if (activeFilterCount > 0) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                    }
                    Box {
                        IconButton(onClick = { showMoreMenu = true }) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "More options")
                        }
                        DropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Path Finder") },
                                leadingIcon = { Icon(Icons.Rounded.Route, contentDescription = null) },
                                onClick = {
                                    showMoreMenu = false
                                    onOpenPathFinder(activeProfile.rootPersonId)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Merge Duplicates") },
                                leadingIcon = { Icon(Icons.Rounded.SwapHoriz, contentDescription = null) },
                                onClick = {
                                    showMoreMenu = false
                                    onOpenJoinMerge(0, null)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Export / Import Branch") },
                                leadingIcon = { Icon(Icons.Rounded.FileDownload, contentDescription = null) },
                                onClick = {
                                    showMoreMenu = false
                                    onOpenJoinMerge(1, null)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Settings") },
                                leadingIcon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                                onClick = {
                                    showMoreMenu = false
                                    onOpenSettings()
                                }
                            )
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            if (uiState.allNodes.isNotEmpty()) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SmallFloatingActionButton(
                        onClick = { viewModel.requestFitAll() },
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Icon(Icons.Rounded.FitScreen, contentDescription = "Fit all nodes")
                    }
                    SmallFloatingActionButton(
                        onClick = { viewModel.requestCenterOnMe() },
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Icon(Icons.Rounded.MyLocation, contentDescription = "Center on Me")
                    }
                    FloatingActionButton(
                        onClick = {
                            createFirstRootNode = false
                            showAddPersonDialog = true
                        }
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Add person")
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (uiState.allNodes.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Card(
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(26.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Hub,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(52.dp)
                            )
                            Text(
                                text = "Your graph is empty",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = "Start by adding yourself as the root 'Me' node or importing a .relgraph.json branch.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Button(
                                onClick = {
                                    createFirstRootNode = true
                                    showAddPersonDialog = true
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.PersonAdd, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Add Yourself as Root Node")
                            }
                            OutlinedButton(
                                onClick = { onOpenJoinMerge(2, null) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.FileDownload, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Import a .relgraph Branch")
                            }
                        }
                    }
                }
            } else {
                GraphCanvas(
                    nodes = uiState.visibleNodes,
                    edges = uiState.visibleEdges,
                    layoutResult = uiState.layoutResult,
                    rootPersonId = activeProfile.rootPersonId,
                    selectedNodeId = uiState.selectedNodeId,
                    highlightedPath = uiState.highlightedPath,
                    thumbnails = uiState.thumbnails,
                    fitAllRequestToken = uiState.fitAllRequestToken,
                    centerOnNodeRequest = uiState.centerOnNodeRequest,
                    onNodeTap = { nodeId ->
                        viewModel.selectNode(nodeId)
                        showPersonSheet = true
                    },
                    onCanvasTap = {
                        viewModel.selectNode(null)
                        showPersonSheet = false
                    }
                )

                // Top floating status chips (mode, search bar, highlighted path banner)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (showSearch) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            tonalElevation = 4.dp,
                            shadowElevation = 2.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = uiState.filter.searchQuery,
                                onValueChange = { q ->
                                    viewModel.updateFilter(uiState.filter.copy(searchQuery = q))
                                },
                                placeholder = { Text("Search name, city, or circle tag…") },
                                singleLine = true,
                                trailingIcon = {
                                    IconButton(
                                        onClick = {
                                            viewModel.updateFilter(uiState.filter.copy(searchQuery = ""))
                                            showSearch = false
                                        }
                                    ) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Close search")
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                            tonalElevation = 2.dp
                        ) {
                            Text(
                                text = "${if (uiState.layoutMode == LayoutMode.TREE) "Tree" else "Network"} • ${uiState.visibleNodes.size} nodes",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                        if (activeFilterCount > 0) {
                            AssistChip(
                                onClick = { showFilterSheet = true },
                                label = { Text("$activeFilterCount filter(s)") }
                            )
                        }
                    }

                    uiState.highlightedPath?.let { path ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            tonalElevation = 4.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Route,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = path.kinshipTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = path.humanSummary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(onClick = { viewModel.clearHighlightedPath() }) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = "Clear path highlight",
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        }
                    }
                }

                if (uiState.visibleNodes.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Card(shape = RoundedCornerShape(18.dp)) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("No matches for active filters", style = MaterialTheme.typography.titleMedium)
                                TextButton(onClick = {
                                    viewModel.updateFilter(com.relgraph.app.domain.model.GraphFilter())
                                }) {
                                    Text("Reset Filters")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showFilterSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showFilterSheet = false },
            sheetState = sheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Filter Graph", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    TextButton(
                        onClick = {
                            viewModel.updateFilter(com.relgraph.app.domain.model.GraphFilter())
                        }
                    ) {
                        Text("Clear All")
                    }
                }

                // Degree slider: 0 = All, 1..3 = degrees
                val sliderValue = (uiState.filter.maxDepth ?: 0).toFloat()
                val depthLabel = when (uiState.filter.maxDepth) {
                    null -> "All Degrees"
                    else -> "${uiState.filter.maxDepth}° from Selected / Me"
                }
                Text("Degree Distance: $depthLabel", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = sliderValue,
                    onValueChange = { v ->
                        val step = v.roundToInt().coerceIn(0, 3)
                        viewModel.updateFilter(
                            uiState.filter.copy(maxDepth = if (step == 0) null else step)
                        )
                    },
                    valueRange = 0f..3f,
                    steps = 2
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Family Only", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Show only Parent, Spouse & Sibling links",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = uiState.filter.familyOnly,
                        onCheckedChange = { enabled ->
                            viewModel.updateFilter(uiState.filter.copy(familyOnly = enabled))
                        }
                    )
                }

                Text("Circle Tags", style = MaterialTheme.typography.labelLarge)
                CircleTagSelector(
                    availableTags = uiState.availableCircleTags,
                    selectedTags = uiState.filter.allowedTags,
                    onToggleTag = { tag ->
                        val cur = uiState.filter.allowedTags
                        val next = if (cur.any { it.equals(tag, ignoreCase = true) }) {
                            cur.filterNot { it.equals(tag, ignoreCase = true) }.toSet()
                        } else {
                            cur + tag
                        }
                        viewModel.updateFilter(uiState.filter.copy(allowedTags = next))
                    }
                )
            }
        }
    }

    val selectedPerson = uiState.selectedNode
    if (showPersonSheet && selectedPerson != null) {
        val relationToMe = remember(selectedPerson.id, uiState.allNodes, uiState.allEdges, activeProfile.rootPersonId) {
            viewModel.computeRelationToActiveUser(selectedPerson.id)
        }
        PersonDetailSheet(
            person = selectedPerson,
            isRootMe = selectedPerson.id == activeProfile.rootPersonId,
            relationToMe = relationToMe,
            allNodes = uiState.allNodes,
            allEdges = uiState.allEdges,
            thumbnails = uiState.thumbnails,
            availableTags = uiState.availableCircleTags,
            onDismiss = { showPersonSheet = false },
            onEditSave = { updated, avatarUri, removeAvatar ->
                viewModel.savePersonNode(updated, avatarUri, removeAvatar)
            },
            onPickExternalStart = { viewModel.setLaunchingExternalPicker(true) },
            onAddRelationClick = { showQuickLinkForNodeId = selectedPerson.id },
            onDeleteRelation = { edgeId -> viewModel.deleteRelationEdge(edgeId) },
            onFindPathFromHere = {
                showPersonSheet = false
                onOpenPathFinder(selectedPerson.id)
            },
            onSetAsMe = { viewModel.setAsMyRootNode(selectedPerson.id) },
            onMergeClick = {
                showPersonSheet = false
                onOpenJoinMerge(0, selectedPerson.id)
            },
            onExportBranchClick = {
                showPersonSheet = false
                viewModel.updateExportConfig(
                    ExportConfig(branchRootId = selectedPerson.id, branchMaxDepth = 2)
                )
                onOpenJoinMerge(1, selectedPerson.id)
            },
            onDeletePerson = {
                showPersonSheet = false
                viewModel.deletePersonNode(selectedPerson.id)
            },
            onSelectOtherNode = { otherId ->
                viewModel.selectNode(otherId)
            }
        )
    }

    val linkAnchor = showQuickLinkForNodeId?.let { id -> uiState.allNodes.firstOrNull { it.id == id } }
    if (linkAnchor != null) {
        QuickLinkDialog(
            workspaceId = activeProfile.workspaceId,
            anchorNode = linkAnchor,
            allNodes = uiState.allNodes,
            availableTags = uiState.availableCircleTags,
            onAddExistingEdge = { edge -> viewModel.addRelationEdge(edge) },
            onAddNewPersonAndEdge = { person, anchorId, type, anchorIsSource, fwd, inv, note ->
                viewModel.addPersonAndLink(person, anchorId, type, anchorIsSource, fwd, inv, note)
            },
            onDismiss = { showQuickLinkForNodeId = null }
        )
    }

    if (showAddPersonDialog) {
        PersonEditorDialog(
            workspaceId = activeProfile.workspaceId,
            existingPerson = null,
            availableTags = uiState.availableCircleTags,
            titleOverride = if (createFirstRootNode) "Add Yourself (Me)" else "Add Person",
            onPickAvatarStart = { viewModel.setLaunchingExternalPicker(true) },
            onDismiss = { showAddPersonDialog = false },
            onSave = { node, avatarUri, removeAvatar ->
                viewModel.savePersonNode(
                    node = node,
                    avatarUri = avatarUri,
                    removeAvatar = removeAvatar,
                    setAsRoot = createFirstRootNode || activeProfile.rootPersonId == null
                )
                showAddPersonDialog = false
            }
        )
    }
}
