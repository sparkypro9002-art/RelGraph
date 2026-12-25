package com.relgraph.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.relgraph.app.domain.family.ChildDraft
import com.relgraph.app.domain.family.FamilyDraft
import com.relgraph.app.domain.family.FamilyGraphBuilder
import com.relgraph.app.domain.family.FamilyPlanPreview
import com.relgraph.app.domain.family.FamilyTextParser
import com.relgraph.app.domain.family.MemberDraft
import com.relgraph.app.domain.family.ParentLinkMode
import com.relgraph.app.domain.family.ParentRelationType
import com.relgraph.app.domain.family.ParseLineError
import com.relgraph.app.domain.model.Gender
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.ui.components.RelationSelectorField
import com.relgraph.app.ui.state.RelGraphUiState
import com.relgraph.app.ui.state.RelGraphViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddFamilyScreen(
    uiState: RelGraphUiState,
    viewModel: RelGraphViewModel,
    onBack: () -> Unit
) {
    val activeProfile = uiState.activeProfile ?: return
    val seed = uiState.familyWizardSeedDraft

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Wizard, 1 = Quick Paste
    var familyName by remember(seed) { mutableStateOf(seed?.familyName.orEmpty()) }
    var createGroupNode by remember(seed) { mutableStateOf(seed?.createGroupNode ?: false) }
    var parentRelation by remember(seed) { mutableStateOf(seed?.parentRelation ?: ParentRelationType.SPOUSE) }

    val parents = remember(seed) {
        mutableStateListOf<MemberDraft>().apply {
            if (seed != null) addAll(seed.parents)
            else {
                add(MemberDraft())
                add(MemberDraft())
            }
        }
    }
    val children = remember(seed) {
        mutableStateListOf<ChildDraft>().apply {
            if (seed != null) addAll(seed.children)
            else {
                add(ChildDraft())
            }
        }
    }

    var pasteText by remember { mutableStateOf("") }
    var parseErrors by remember { mutableStateOf<List<ParseLineError>>(emptyList()) }
    var previewPlan by remember { mutableStateOf<FamilyPlanPreview?>(null) }

    DisposableEffect(Unit) {
        onDispose { viewModel.clearFamilyWizardSeedDraft() }
    }

    val selectedParentRelationItem = remember(parentRelation, uiState.allRelationTypes) {
        val targetId = when (parentRelation) {
            ParentRelationType.SPOUSE -> "builtin_spouse"
            ParentRelationType.PARTNER -> "builtin_partner"
            ParentRelationType.CO_PARENT -> "builtin_co_parent"
            ParentRelationType.SEPARATED -> "builtin_separated"
            ParentRelationType.NONE -> null
        }
        targetId?.let { id -> uiState.allRelationTypes.firstOrNull { it.id == id } }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(if (previewPlan != null) "Preview Family" else "Add Whole Family")
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (previewPlan != null) previewPlan = null else onBack()
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { innerPadding ->
        val activePreview = previewPlan
        if (activePreview != null) {
            FamilyPreviewStep(
                preview = activePreview,
                isBusy = uiState.isActionBusy,
                onEditBack = { previewPlan = null },
                onSave = {
                    viewModel.commitFamilyBatch(activePreview)
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )
        } else {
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
                        text = { Text("Wizard") }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text("Quick Paste") }
                    )
                }

                if (selectedTab == 0) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = familyName,
                            onValueChange = { familyName = it },
                            label = { Text("Family / House Name (Optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Create Family Group node (links everyone via Member of)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Switch(checked = createGroupNode, onCheckedChange = { createGroupNode = it })
                        }

                        HorizontalDivider()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Parents (${parents.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            TextButton(onClick = { parents.add(MemberDraft()) }) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Add Parent")
                            }
                        }

                        parents.forEachIndexed { idx, member ->
                            MemberDraftRow(
                                label = "Parent ${idx + 1}",
                                name = member.name,
                                gender = member.gender,
                                existingNodeId = member.existingNodeId,
                                existingNodes = uiState.allNodes,
                                onNameChange = { parents[idx] = member.copy(name = it, existingNodeId = null) },
                                onGenderChange = { parents[idx] = member.copy(gender = it) },
                                onSelectExisting = { node ->
                                    parents[idx] = MemberDraft(node.id, node.fullName, node.gender)
                                },
                                onRemove = { parents.removeAt(idx) }
                            )
                        }

                        if (parents.size >= 2) {
                            Text("Parent Relation", style = MaterialTheme.typography.labelLarge)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                ParentRelationType.entries.forEach { rel ->
                                    FilterChip(
                                        selected = parentRelation == rel,
                                        onClick = { parentRelation = rel },
                                        label = { Text(rel.displayName) }
                                    )
                                }
                            }
                            if (parentRelation != ParentRelationType.NONE) {
                                RelationSelectorField(
                                    label = "Search Parent Relation",
                                    selected = selectedParentRelationItem,
                                    allTypes = uiState.allRelationTypes.filter {
                                        it.id in setOf("builtin_spouse", "builtin_partner", "builtin_co_parent", "builtin_separated") || !it.isBuiltIn
                                    },
                                    recentIds = uiState.recentRelationIds,
                                    onSelect = { item ->
                                        viewModel.recordRecentRelation(item.id)
                                        parentRelation = when (item.id) {
                                            "builtin_spouse" -> ParentRelationType.SPOUSE
                                            "builtin_partner" -> ParentRelationType.PARTNER
                                            "builtin_co_parent" -> ParentRelationType.CO_PARENT
                                            "builtin_separated" -> ParentRelationType.SEPARATED
                                            else -> ParentRelationType.PARTNER
                                        }
                                    },
                                    onCreateCustom = { f, i, c, s ->
                                        viewModel.saveCustomRelationType(f, i, c, s)
                                    }
                                )
                            }
                        }

                        HorizontalDivider()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Children / Siblings (${children.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            TextButton(onClick = { children.add(ChildDraft()) }) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Add Child")
                            }
                        }

                        children.forEachIndexed { idx, child ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                MemberDraftRow(
                                    label = "Child ${idx + 1}",
                                    name = child.name,
                                    gender = child.gender,
                                    existingNodeId = child.existingNodeId,
                                    existingNodes = uiState.allNodes,
                                    onNameChange = { children[idx] = child.copy(name = it, existingNodeId = null) },
                                    onGenderChange = { children[idx] = child.copy(gender = it) },
                                    onSelectExisting = { node ->
                                        children[idx] = child.copy(
                                            existingNodeId = node.id,
                                            name = node.fullName,
                                            gender = node.gender
                                        )
                                    },
                                    onRemove = { children.removeAt(idx) }
                                )
                                if (parents.size >= 2) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        ParentLinkMode.entries.forEach { mode ->
                                            FilterChip(
                                                selected = child.parentLink == mode,
                                                onClick = { children[idx] = child.copy(parentLink = mode) },
                                                label = { Text(mode.shortLabel) }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Button(
                            onClick = {
                                val draft = FamilyDraft(
                                    familyName = familyName.trim().ifBlank { null },
                                    createGroupNode = createGroupNode && familyName.isNotBlank(),
                                    parents = parents.filter { it.name.isNotBlank() || !it.existingNodeId.isNullOrBlank() },
                                    parentRelation = parentRelation,
                                    children = children.filter { it.name.isNotBlank() || !it.existingNodeId.isNullOrBlank() }
                                )
                                previewPlan = FamilyGraphBuilder.buildPreview(
                                    workspaceId = activeProfile.workspaceId,
                                    draft = draft,
                                    existingNodes = uiState.allNodes,
                                    existingEdges = uiState.allEdges
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Preview & Save")
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Paste one or more families using shorthand syntax. Blank lines and # comments are ignored.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Family: Example House\nAlias (M) + Minu (F) -> Edwin (M), Ivani (F)\nElena (F) -> Noah (M)\nSiblings: Aria (F), Kiran (M)",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                        OutlinedTextField(
                            value = pasteText,
                            onValueChange = { pasteText = it; parseErrors = emptyList() },
                            label = { Text("Family Shorthand") },
                            minLines = 7,
                            maxLines = 16,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (parseErrors.isNotEmpty()) {
                            Card(
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    parseErrors.forEach { err ->
                                        Text(
                                            text = "Line ${err.lineNumber}: ${err.message}",
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            }
                        }
                        Button(
                            onClick = {
                                val parsed = FamilyTextParser.parse(pasteText)
                                parseErrors = parsed.errors
                                if (parsed.errors.isEmpty() && parsed.drafts.isNotEmpty()) {
                                    previewPlan = FamilyGraphBuilder.buildPreviewForDrafts(
                                        workspaceId = activeProfile.workspaceId,
                                        drafts = parsed.drafts,
                                        existingNodes = uiState.allNodes,
                                        existingEdges = uiState.allEdges
                                    )
                                } else if (parsed.errors.isEmpty()) {
                                    parseErrors = listOf(ParseLineError(1, "", "Enter at least one family or siblings line."))
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Parse & Preview")
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemberDraftRow(
    label: String,
    name: String,
    gender: Gender,
    existingNodeId: String?,
    existingNodes: List<PersonNode>,
    onNameChange: (String) -> Unit,
    onGenderChange: (Gender) -> Unit,
    onSelectExisting: (PersonNode) -> Unit,
    onRemove: () -> Unit
) {
    val suggestions = remember(name, existingNodeId, existingNodes) {
        val q = name.trim().lowercase()
        if (existingNodeId != null || q.length < 2) emptyList()
        else existingNodes.filter { it.fullName.lowercase().contains(q) }.take(3)
    }

    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = name,
                    onValueChange = onNameChange,
                    label = {
                        Text(if (existingNodeId != null) "$label (Linked)" else label)
                    },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onRemove) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Remove $label")
                }
            }
            if (suggestions.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    suggestions.forEach { node ->
                        FilterChip(
                            selected = false,
                            onClick = { onSelectExisting(node) },
                            label = {
                                Text(
                                    "Use existing ${node.fullName}?",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    Gender.MALE to "M",
                    Gender.FEMALE to "F",
                    Gender.UNSPECIFIED to "?"
                ).forEach { (g, chipText) ->
                    FilterChip(
                        selected = gender == g,
                        onClick = { onGenderChange(g) },
                        label = { Text(chipText) }
                    )
                }
            }
        }
    }
}

@Composable
private fun FamilyPreviewStep(
    preview: FamilyPlanPreview,
    isBusy: Boolean,
    onEditBack: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = preview.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = "Creates ${preview.nodesToCreate.size} people, reuses ${preview.reusedNodeIds.size}, adds ${preview.edgesToCreate.size} relationships",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                if (preview.skippedExistingEdges > 0) {
                    Text(
                        text = "Skipped ${preview.skippedExistingEdges} already-existing link(s)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }

        if (preview.warnings.isNotEmpty()) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            "Warnings (${preview.warnings.size})",
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                    preview.warnings.forEach { warning ->
                        Text(
                            text = "• $warning",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
        }

        Text("Relationships to Create (${preview.edgeDescriptions.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        preview.edgeDescriptions.forEach { desc ->
            Card(
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(onClick = onEditBack, modifier = Modifier.weight(1f)) {
                Text("Back to Edit")
            }
            Button(
                onClick = onSave,
                enabled = !isBusy && (preview.nodesToCreate.isNotEmpty() || preview.edgesToCreate.isNotEmpty()),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Save Family")
            }
        }
    }
}
