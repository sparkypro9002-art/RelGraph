package com.relgraph.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.relgraph.app.domain.graph.ValidationResult
import com.relgraph.app.domain.model.Gender
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import com.relgraph.app.domain.search.RelationSearchEngine
import com.relgraph.app.domain.search.RelationTypeItem
import com.relgraph.app.ui.components.CircleTagSelector
import com.relgraph.app.ui.components.RelationSelectorField
import kotlinx.coroutines.launch
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickLinkDialog(
    workspaceId: String,
    anchorNode: PersonNode,
    allNodes: List<PersonNode>,
    availableTags: List<String>,
    allRelationTypes: List<RelationTypeItem> = RelationSearchEngine.builtInCatalog,
    recentRelationIds: List<String> = emptyList(),
    onRecordRecentRelation: (String) -> Unit = {},
    onCreateCustomRelation: (String, String, String, Boolean) -> RelationTypeItem = { f, i, c, s ->
        RelationTypeItem("custom_${UUID.randomUUID()}", f, i, c, s, RelationType.CUSTOM, false)
    },
    onAddExistingEdge: suspend (RelationEdge) -> ValidationResult,
    onAddNewPersonAndEdge: suspend (
        newPerson: PersonNode,
        anchorPersonId: String,
        relationType: RelationType,
        anchorIsSource: Boolean,
        customForwardLabel: String,
        customInverseLabel: String,
        contextNote: String
    ) -> ValidationResult,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val candidateExisting = remember(allNodes, anchorNode.id) {
        allNodes.filter { it.id != anchorNode.id }.sortedBy { it.fullName.lowercase() }
    }

    var createNewPerson by remember { mutableStateOf(candidateExisting.isEmpty()) }
    var selectedExistingId by remember { mutableStateOf(candidateExisting.firstOrNull()?.id) }
    var existingMenuExpanded by remember { mutableStateOf(false) }

    var newFullName by remember { mutableStateOf("") }
    var newGender by remember { mutableStateOf(Gender.UNSPECIFIED) }
    var newTags by remember { mutableStateOf(setOf("Family")) }
    var isPlaceholder by remember { mutableStateOf(false) }

    var selectedRelationItem by remember(allRelationTypes) {
        mutableStateOf(
            allRelationTypes.firstOrNull { it.id == "builtin_parent" }
                ?: allRelationTypes.firstOrNull()
        )
    }
    var anchorIsSource by remember { mutableStateOf(true) }
    var contextNote by remember { mutableStateOf("") }

    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    val otherLabel = if (createNewPerson) {
        newFullName.trim().ifBlank { "New Person" }
    } else {
        candidateExisting.firstOrNull { it.id == selectedExistingId }?.displayLabel ?: "Selected Person"
    }

    val fromPreviewName = if (anchorIsSource) anchorNode.displayLabel else otherLabel
    val toPreviewName = if (anchorIsSource) otherLabel else anchorNode.displayLabel

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Link Relation") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Linking with ${anchorNode.fullName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (candidateExisting.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = !createNewPerson, onClick = { createNewPerson = false; errorMessage = null })
                        Text("Existing person", modifier = Modifier.clickable { createNewPerson = false; errorMessage = null })
                        Spacer(modifier = Modifier.width(12.dp))
                        RadioButton(selected = createNewPerson, onClick = { createNewPerson = true; errorMessage = null })
                        Text("New person", modifier = Modifier.clickable { createNewPerson = true; errorMessage = null })
                    }
                }

                if (!createNewPerson && candidateExisting.isNotEmpty()) {
                    val chosen = candidateExisting.firstOrNull { it.id == selectedExistingId }?.fullName ?: "Select person"
                    ExposedDropdownMenuBox(
                        expanded = existingMenuExpanded,
                        onExpandedChange = { existingMenuExpanded = it }
                    ) {
                        OutlinedTextField(
                            value = chosen,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Select Person") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(existingMenuExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true)
                                .fillMaxWidth()
                        )
                        ExposedDropdownMenu(
                            expanded = existingMenuExpanded,
                            onDismissRequest = { existingMenuExpanded = false }
                        ) {
                            candidateExisting.forEach { person ->
                                DropdownMenuItem(
                                    text = { Text(person.fullName) },
                                    onClick = {
                                        selectedExistingId = person.id
                                        existingMenuExpanded = false
                                        errorMessage = null
                                    }
                                )
                            }
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = newFullName,
                        onValueChange = {
                            newFullName = it
                            errorMessage = null
                        },
                        label = { Text("Full Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(Gender.MALE, Gender.FEMALE, Gender.NON_BINARY, Gender.UNSPECIFIED).forEach { g ->
                            FilterChip(
                                selected = newGender == g,
                                onClick = { newGender = g },
                                label = {
                                    Text(
                                        when (g) {
                                            Gender.MALE -> "M"
                                            Gender.FEMALE -> "F"
                                            Gender.NON_BINARY -> "NB"
                                            Gender.UNSPECIFIED -> "?"
                                        }
                                    )
                                }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Placeholder / Unknown bridge", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = isPlaceholder, onCheckedChange = { isPlaceholder = it })
                    }
                    CircleTagSelector(
                        availableTags = availableTags,
                        selectedTags = newTags,
                        onToggleTag = { tag ->
                            newTags = if (tag in newTags) newTags - tag else newTags + tag
                        }
                    )
                }

                RelationSelectorField(
                    label = "Relation Type",
                    selected = selectedRelationItem,
                    allTypes = allRelationTypes,
                    recentIds = recentRelationIds,
                    fromName = fromPreviewName,
                    toName = toPreviewName,
                    allowSwap = true,
                    onSwapDirection = { anchorIsSource = !anchorIsSource; errorMessage = null },
                    onSelect = { item ->
                        selectedRelationItem = item
                        errorMessage = null
                    },
                    onCreateCustom = { fwd, inv, cat, sym ->
                        val created = onCreateCustomRelation(fwd, inv, cat, sym)
                        selectedRelationItem = created
                        created
                    }
                )

                val chosenItem = selectedRelationItem
                if (chosenItem != null && !chosenItem.isSymmetric) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Direction", style = MaterialTheme.typography.labelMedium)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { anchorIsSource = true; errorMessage = null }
                        ) {
                            RadioButton(selected = anchorIsSource, onClick = { anchorIsSource = true; errorMessage = null })
                            Text("${anchorNode.displayLabel} → ${chosenItem.forwardLabel} → $otherLabel", style = MaterialTheme.typography.bodySmall)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { anchorIsSource = false; errorMessage = null }
                        ) {
                            RadioButton(selected = !anchorIsSource, onClick = { anchorIsSource = false; errorMessage = null })
                            Text("$otherLabel → ${chosenItem.forwardLabel} → ${anchorNode.displayLabel}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                OutlinedTextField(
                    value = contextNote,
                    onValueChange = { contextNote = it },
                    label = { Text("Context Note (Optional)") },
                    placeholder = { Text("e.g., Class 11 Batch, 2024–Present") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (errorMessage != null) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = errorMessage.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isSaving && selectedRelationItem != null,
                onClick = {
                    val item = selectedRelationItem ?: return@Button
                    val customFwd = if (item.baseType == RelationType.CUSTOM) item.forwardLabel else ""
                    val customInv = if (item.baseType == RelationType.CUSTOM) item.inverseLabel else ""
                    if (createNewPerson) {
                        val trimmedName = newFullName.trim()
                        if (trimmedName.isEmpty()) {
                            errorMessage = "Please enter the person's name."
                            return@Button
                        }
                        isSaving = true
                        scope.launch {
                            val newNode = PersonNode(
                                id = UUID.randomUUID().toString(),
                                workspaceId = workspaceId,
                                fullName = trimmedName,
                                gender = newGender,
                                circleTags = newTags.toList(),
                                isPlaceholder = isPlaceholder
                            )
                            val result = onAddNewPersonAndEdge(
                                newNode,
                                anchorNode.id,
                                item.baseType,
                                anchorIsSource,
                                customFwd,
                                customInv,
                                contextNote
                            )
                            isSaving = false
                            when (result) {
                                is ValidationResult.Valid -> {
                                    onRecordRecentRelation(item.id)
                                    onDismiss()
                                }
                                is ValidationResult.Invalid -> errorMessage = result.reason
                            }
                        }
                    } else {
                        val otherId = selectedExistingId
                        if (otherId.isNullOrBlank()) {
                            errorMessage = "Please select a person."
                            return@Button
                        }
                        val (s, t) = if (anchorIsSource) anchorNode.id to otherId else otherId to anchorNode.id
                        isSaving = true
                        scope.launch {
                            val result = onAddExistingEdge(
                                RelationEdge(
                                    id = UUID.randomUUID().toString(),
                                    workspaceId = workspaceId,
                                    sourceId = s,
                                    targetId = t,
                                    type = item.baseType,
                                    customForwardLabel = customFwd,
                                    customInverseLabel = customInv,
                                    contextNote = contextNote
                                )
                            )
                            isSaving = false
                            when (result) {
                                is ValidationResult.Valid -> {
                                    onRecordRecentRelation(item.id)
                                    onDismiss()
                                }
                                is ValidationResult.Invalid -> errorMessage = result.reason
                            }
                        }
                    }
                }
            ) {
                Text("Save Link")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
