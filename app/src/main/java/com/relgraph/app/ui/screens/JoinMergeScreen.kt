package com.relgraph.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.relgraph.app.domain.transfer.ConflictResolution
import com.relgraph.app.ui.state.RelGraphUiState
import com.relgraph.app.ui.state.RelGraphViewModel
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JoinMergeScreen(
    uiState: RelGraphUiState,
    viewModel: RelGraphViewModel,
    initialTab: Int,
    mergeSeedNodeId: String?,
    onBack: () -> Unit
) {
    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 2)) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            viewModel.exportToUri(uri)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.handleImportFilePicked(uri)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Join & Merge") },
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
                .imePadding()
                .navigationBarsPadding()
        ) {
            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Merge Nodes", maxLines = 1) }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Export", maxLines = 1) }
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = { Text("Import", maxLines = 1) }
                )
            }

            when (selectedTab) {
                0 -> MergeDuplicatesTab(
                    uiState = uiState,
                    seedNodeId = mergeSeedNodeId,
                    onMerge = { keepId, absorbId -> viewModel.mergeNodes(keepId, absorbId) }
                )

                1 -> ExportTab(
                    uiState = uiState,
                    onConfigChange = { viewModel.updateExportConfig(it) },
                    suggestedFileName = viewModel.suggestedExportFileName(),
                    onStartExport = {
                        viewModel.setLaunchingExternalPicker(true)
                        exportLauncher.launch(viewModel.suggestedExportFileName())
                    }
                )

                2 -> ImportTab(
                    uiState = uiState,
                    onPickFile = {
                        viewModel.setLaunchingExternalPicker(true)
                        importLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
                    },
                    onSubmitPassword = { pwd -> viewModel.submitImportPassword(pwd) },
                    onSetResolution = { incomingId, res -> viewModel.setConflictResolution(incomingId, res) },
                    onCommitImport = { viewModel.commitPendingImport() },
                    onDismiss = { viewModel.dismissImportState() }
                )
            }
        }
    }

    uiState.lastNodeMergeSummary?.let { summary ->
        AlertDialog(
            onDismissRequest = { viewModel.clearNodeMergeSummary() },
            title = { Text("Merge Complete") },
            text = {
                Text(
                    "Merged into ${summary.mergedNode.fullName}.\n" +
                        "Re-linked relations: ${summary.edgesToInsert.size}\n" +
                        "Dropped self-loops: ${summary.droppedSelfLoops}\n" +
                        "Dropped duplicates: ${summary.droppedDuplicates}\n" +
                        "Blocked cycles: ${summary.droppedCycles}"
                )
            },
            confirmButton = {
                Button(onClick = { viewModel.clearNodeMergeSummary() }) {
                    Text("Done")
                }
            }
        )
    }

    uiState.importState.lastSummary?.let { summary ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissImportState() },
            icon = { Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("Import Complete") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("New people added: ${summary.addedNodes}")
                    Text("Existing people merged: ${summary.mergedNodes}")
                    Text("Skipped people: ${summary.skippedNodes}")
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text("New relations added: ${summary.addedEdges}")
                    if (summary.skippedDanglingEdges > 0) {
                        Text("Skipped dangling relations: ${summary.skippedDanglingEdges}")
                    }
                    if (summary.skippedDuplicateOrSelfEdges > 0) {
                        Text("Skipped duplicate/self relations: ${summary.skippedDuplicateOrSelfEdges}")
                    }
                    if (summary.skippedCyclicEdges > 0) {
                        Text(
                            text = "Skipped cyclic relations: ${summary.skippedCyclicEdges}",
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = { viewModel.dismissImportState() }) {
                    Text("OK")
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MergeDuplicatesTab(
    uiState: RelGraphUiState,
    seedNodeId: String?,
    onMerge: (keepId: String, absorbId: String) -> Unit
) {
    val sortedNodes = remember(uiState.allNodes) {
        uiState.allNodes.sortedBy { it.fullName.lowercase() }
    }
    var keepId by remember(seedNodeId, sortedNodes) {
        mutableStateOf(
            seedNodeId?.takeIf { id -> sortedNodes.any { it.id == id } } ?: sortedNodes.firstOrNull()?.id
        )
    }
    var absorbId by remember(keepId, sortedNodes) {
        mutableStateOf(sortedNodes.firstOrNull { it.id != keepId }?.id)
    }
    var keepExpanded by remember { mutableStateOf(false) }
    var absorbExpanded by remember { mutableStateOf(false) }
    var showConfirm by remember { mutableStateOf(false) }

    val nodeMap = remember(sortedNodes) { sortedNodes.associateBy { it.id } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Merge two duplicate people in this workspace atomically. Blank fields on the kept node are filled from the absorbed node, circle tags are unioned, notes are appended, and all relations are safely re-linked.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (sortedNodes.size < 2) {
            Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Add at least two people to merge duplicates.",
                    modifier = Modifier.padding(20.dp)
                )
            }
        } else {
            ExposedDropdownMenuBox(expanded = keepExpanded, onExpandedChange = { keepExpanded = it }) {
                OutlinedTextField(
                    value = keepId?.let { nodeMap[it]?.fullName } ?: "Choose person to keep",
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Keep Person") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(keepExpanded) },
                    modifier = Modifier
                        .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true)
                        .fillMaxWidth()
                )
                ExposedDropdownMenu(expanded = keepExpanded, onDismissRequest = { keepExpanded = false }) {
                    sortedNodes.forEach { node ->
                        DropdownMenuItem(
                            text = { Text(node.fullName) },
                            onClick = {
                                keepId = node.id
                                if (absorbId == node.id) {
                                    absorbId = sortedNodes.firstOrNull { it.id != node.id }?.id
                                }
                                keepExpanded = false
                            }
                        )
                    }
                }
            }

            ExposedDropdownMenuBox(expanded = absorbExpanded, onExpandedChange = { absorbExpanded = it }) {
                OutlinedTextField(
                    value = absorbId?.let { nodeMap[it]?.fullName } ?: "Choose duplicate to absorb",
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Absorb & Remove Duplicate") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(absorbExpanded) },
                    modifier = Modifier
                        .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true)
                        .fillMaxWidth()
                )
                ExposedDropdownMenu(expanded = absorbExpanded, onDismissRequest = { absorbExpanded = false }) {
                    sortedNodes.filter { it.id != keepId }.forEach { node ->
                        DropdownMenuItem(
                            text = { Text(node.fullName) },
                            onClick = {
                                absorbId = node.id
                                absorbExpanded = false
                            }
                        )
                    }
                }
            }

            Button(
                onClick = { showConfirm = true },
                enabled = keepId != null && absorbId != null && keepId != absorbId,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.SwapHoriz, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Merge People")
            }
        }
    }

    if (showConfirm && keepId != null && absorbId != null) {
        val keepName = nodeMap[keepId]?.fullName ?: "kept person"
        val absorbName = nodeMap[absorbId]?.fullName ?: "duplicate"
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text("Confirm Merge") },
            text = {
                Text("Merge '$absorbName' into '$keepName'? '$absorbName' will be deleted after all valid relations move to '$keepName'.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        val k = keepId
                        val a = absorbId
                        showConfirm = false
                        if (k != null && a != null) {
                            onMerge(k, a)
                        }
                    }
                ) {
                    Text("Merge")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportTab(
    uiState: RelGraphUiState,
    onConfigChange: (com.relgraph.app.ui.state.ExportConfig) -> Unit,
    suggestedFileName: String,
    onStartExport: () -> Unit
) {
    val cfg = uiState.exportConfig
    val isBranch = cfg.branchRootId != null
    val sortedNodes = remember(uiState.allNodes) { uiState.allNodes.sortedBy { it.fullName.lowercase() } }
    var rootDropdownExpanded by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Export a portable .relgraph.json file offline. Device-local photo paths are never exported so shared graphs remain clean and private.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Export Scope", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = !isBranch,
                        onClick = { onConfigChange(cfg.copy(branchRootId = null)) }
                    )
                    Text("Full Workspace (${uiState.allNodes.size} people, ${uiState.allEdges.size} relations)")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = isBranch,
                        enabled = sortedNodes.isNotEmpty(),
                        onClick = {
                            val defaultRoot = uiState.activeProfile?.rootPersonId ?: sortedNodes.firstOrNull()?.id
                            onConfigChange(cfg.copy(branchRootId = defaultRoot))
                        }
                    )
                    Text("Sub-Branch from Person")
                }

                if (isBranch && sortedNodes.isNotEmpty()) {
                    val chosenName = sortedNodes.firstOrNull { it.id == cfg.branchRootId }?.fullName ?: "Choose root"
                    ExposedDropdownMenuBox(
                        expanded = rootDropdownExpanded,
                        onExpandedChange = { rootDropdownExpanded = it }
                    ) {
                        OutlinedTextField(
                            value = chosenName,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Branch Root Person") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(rootDropdownExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true)
                                .fillMaxWidth()
                        )
                        ExposedDropdownMenu(
                            expanded = rootDropdownExpanded,
                            onDismissRequest = { rootDropdownExpanded = false }
                        ) {
                            sortedNodes.forEach { node ->
                                DropdownMenuItem(
                                    text = { Text(node.fullName) },
                                    onClick = {
                                        onConfigChange(cfg.copy(branchRootId = node.id))
                                        rootDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    Text("Branch Degree Depth: ${cfg.branchMaxDepth}°", style = MaterialTheme.typography.labelLarge)
                    Slider(
                        value = cfg.branchMaxDepth.toFloat(),
                        onValueChange = { v ->
                            onConfigChange(cfg.copy(branchMaxDepth = v.roundToInt().coerceIn(1, 4)))
                        },
                        valueRange = 1f..4f,
                        steps = 2
                    )
                }
            }
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("AES-256-GCM Password Encryption", style = MaterialTheme.typography.titleSmall)
                    }
                    Switch(
                        checked = cfg.encrypt,
                        onCheckedChange = { onConfigChange(cfg.copy(encrypt = it)) }
                    )
                }
                if (cfg.encrypt) {
                    OutlinedTextField(
                        value = cfg.password,
                        onValueChange = { onConfigChange(cfg.copy(password = it)) },
                        label = { Text("Export Password") },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = "Toggle password visibility"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (cfg.password.isBlank()) {
                        Text(
                            text = "Enter a non-empty password to enable encryption.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        Text(
            text = "Filename: $suggestedFileName",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Button(
            onClick = onStartExport,
            enabled = uiState.allNodes.isNotEmpty() && (!cfg.encrypt || cfg.password.isNotBlank()),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Rounded.FileUpload, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Save .relgraph.json")
        }
    }
}

@Composable
private fun ImportTab(
    uiState: RelGraphUiState,
    onPickFile: () -> Unit,
    onSubmitPassword: (String) -> Unit,
    onSetResolution: (String, ConflictResolution) -> Unit,
    onCommitImport: () -> Unit,
    onDismiss: () -> Unit
) {
    val importState = uiState.importState
    var decryptPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Import a .relgraph.json file (max 15 MB) with smart duplicate detection and conflict review before committing.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Button(
            onClick = onPickFile,
            enabled = !importState.isBusy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Rounded.FileDownload, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Choose .relgraph.json File")
        }

        if (importState.isBusy) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(10.dp))
                Text("Processing file…")
            }
        }

        importState.errorMessage?.let { err ->
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = err,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Clear")
                    }
                }
            }
        }

        if (importState.awaitingPassword) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Lock, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Encrypted File", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedTextField(
                        value = decryptPassword,
                        onValueChange = { decryptPassword = it },
                        label = { Text("Enter Decryption Password") },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = "Toggle password visibility"
                                )
                            }
                        },
                        isError = importState.passwordError != null,
                        supportingText = importState.passwordError?.let { { Text(it) } },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onDismiss) { Text("Cancel") }
                        Button(
                            onClick = { onSubmitPassword(decryptPassword) },
                            enabled = !importState.isBusy
                        ) {
                            Text("Decrypt & Review")
                        }
                    }
                }
            }
        }

        importState.previewPlan?.let { preview ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Preview: ${preview.payload.workspaceName.ifBlank { "Imported Graph" }}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = "New people: ${preview.newNodes.size}  •  Matches/Conflicts: ${preview.conflicts.size}  •  New relations (est.): ${preview.estimatedNewEdges}/${preview.totalIncomingEdges}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            if (preview.conflicts.isNotEmpty()) {
                Text(
                    text = "Resolve Conflicts (${preview.conflicts.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                preview.conflicts.forEach { conflict ->
                    val chosen = importState.resolutions[conflict.incomingNode.id] ?: ConflictResolution.MERGE_EXISTING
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
                                text = "Incoming: ${conflict.incomingNode.fullName}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Matches existing: ${conflict.existingNode.fullName} (${conflict.reason.label})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ConflictResolution.entries.forEach { option ->
                                    FilterChip(
                                        selected = chosen == option,
                                        onClick = { onSetResolution(conflict.incomingNode.id, option) },
                                        label = { Text(option.label, maxLines = 1) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = onCommitImport,
                    enabled = !importState.isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Commit Import")
                }
            }
        }
    }
}
