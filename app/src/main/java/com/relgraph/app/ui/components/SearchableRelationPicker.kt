package com.relgraph.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.relgraph.app.domain.search.RelationSearchEngine
import com.relgraph.app.domain.search.RelationTypeItem

@Composable
fun RelationSelectorField(
    label: String,
    selected: RelationTypeItem?,
    allTypes: List<RelationTypeItem>,
    recentIds: List<String>,
    fromName: String? = null,
    toName: String? = null,
    allowSwap: Boolean = false,
    onSwapDirection: (() -> Unit)? = null,
    onSelect: (RelationTypeItem) -> Unit,
    onCreateCustom: (forward: String, inverse: String, category: String, isSymmetric: Boolean) -> RelationTypeItem,
    modifier: Modifier = Modifier
) {
    var sheetOpen by remember { mutableStateOf(false) }
    var autoFocusSearch by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }

    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect { interaction ->
            if (interaction is PressInteraction.Release) {
                autoFocusSearch = false
                sheetOpen = true
            }
        }
    }

    val displayValue = if (selected != null) {
        if (selected.isSymmetric) selected.forwardLabel else "${selected.forwardLabel} ↔ ${selected.inverseLabel}"
    } else {
        "Select relation"
    }

    Column(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = displayValue,
            onValueChange = {},
            readOnly = true,
            interactionSource = interactionSource,
            label = { Text(label) },
            singleLine = true,
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (allowSwap && selected != null && !selected.isSymmetric && onSwapDirection != null) {
                        IconButton(onClick = onSwapDirection) {
                            Icon(
                                imageVector = Icons.Rounded.SwapHoriz,
                                contentDescription = "Swap direction"
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            autoFocusSearch = true
                            sheetOpen = true
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "Search relations"
                        )
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    autoFocusSearch = false
                    sheetOpen = true
                }
        )
        if (selected != null && !fromName.isNullOrBlank() && !toName.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "$fromName → ${selected.forwardLabel} → $toName",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    if (sheetOpen) {
        SearchableRelationPickerSheet(
            allTypes = allTypes,
            recentIds = recentIds,
            selectedId = selected?.id,
            fromName = fromName,
            toName = toName,
            autoFocusSearch = autoFocusSearch,
            onSelect = { item ->
                onSelect(item)
                sheetOpen = false
            },
            onCreateCustom = { fwd, inv, cat, sym ->
                val created = onCreateCustom(fwd, inv, cat, sym)
                onSelect(created)
                sheetOpen = false
                created
            },
            onDismiss = { sheetOpen = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SearchableRelationPickerSheet(
    allTypes: List<RelationTypeItem>,
    recentIds: List<String>,
    selectedId: String?,
    fromName: String? = null,
    toName: String? = null,
    autoFocusSearch: Boolean = false,
    onSelect: (RelationTypeItem) -> Unit,
    onCreateCustom: (forward: String, inverse: String, category: String, isSymmetric: Boolean) -> RelationTypeItem,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val focusRequester = remember { FocusRequester() }

    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(RelationSearchEngine.ALL_CATEGORY) }
    var showInlineCreate by remember { mutableStateOf(false) }

    val categories = remember(allTypes) {
        listOf(RelationSearchEngine.ALL_CATEGORY) +
            allTypes.map { it.category }.distinct().sorted()
    }

    // Debounced off-main-thread search/ranking so rapid typing never drops frames
    val filtered by produceState(
        initialValue = RelationSearchEngine.filterAndRankRelations(
            query = "",
            allTypes = allTypes,
            selectedCategory = selectedCategory,
            recentIds = recentIds
        ),
        key1 = query,
        key2 = selectedCategory,
        key3 = allTypes
    ) {
        if (query.isNotEmpty()) {
            delay(130L)
        }
        value = withContext(Dispatchers.Default) {
            RelationSearchEngine.filterAndRankRelations(
                query = query,
                allTypes = allTypes,
                selectedCategory = selectedCategory,
                recentIds = recentIds
            )
        }
    }

    val recentItems = remember(recentIds, allTypes) {
        val byId = allTypes.associateBy { it.id }
        recentIds.mapNotNull { byId[it] }.take(5)
    }

    LaunchedEffect(autoFocusSearch) {
        if (autoFocusSearch) {
            try {
                focusRequester.requestFocus()
            } catch (_: Exception) {
                // Safe fallback if sheet isn't attached yet
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Choose Relation",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )

            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it
                    if (showInlineCreate && it.isBlank()) {
                        showInlineCreate = false
                    }
                },
                placeholder = { Text("Search dad, bro, in-law, mentor…") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {}),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                categories.forEach { category ->
                    FilterChip(
                        selected = selectedCategory.equals(category, ignoreCase = true),
                        onClick = { selectedCategory = category },
                        label = { Text(category, maxLines = 1) }
                    )
                }
            }

            if (query.isBlank() && recentItems.isNotEmpty()) {
                Text(
                    text = "Recent",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    recentItems.forEach { item ->
                        AssistChip(
                            onClick = { onSelect(item) },
                            label = { Text(item.forwardLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
            }

            HorizontalDivider()

            if (filtered.isEmpty() || showInlineCreate) {
                if (!showInlineCreate) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "No matching relations for \"${query.trim()}\"",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(onClick = { showInlineCreate = true }) {
                            Icon(Icons.Rounded.Add, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("+ Create \"${query.trim()}\" as a new relation")
                        }
                    }
                } else {
                    InlineCreateRelationCard(
                        initialForward = query.trim(),
                        categories = categories.filter { it != RelationSearchEngine.ALL_CATEGORY }.ifEmpty { listOf("Family", "Social", "Work", "Custom") },
                        onCancel = { showInlineCreate = false },
                        onSave = { fwd, inv, cat, sym ->
                            onCreateCustom(fwd, inv, cat, sym)
                        }
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(
                        items = filtered,
                        key = { it.id },
                        contentType = { "relation_item" }
                    ) { item ->
                        val isSelected = item.id == selectedId
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            onClick = { onSelect(item) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (item.isSymmetric) item.forwardLabel else "${item.forwardLabel} ↔ ${item.inverseLabel}",
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (!fromName.isNullOrBlank() && !toName.isNullOrBlank()) {
                                        Text(
                                            text = "$fromName → ${item.forwardLabel} → $toName",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.surface
                                    ) {
                                        Text(
                                            text = item.category,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                    if (query.isNotBlank()) {
                        item {
                            TextButton(
                                onClick = { showInlineCreate = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("+ Create \"${query.trim()}\" as a new relation")
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InlineCreateRelationCard(
    initialForward: String,
    categories: List<String>,
    onCancel: () -> Unit,
    onSave: (forward: String, inverse: String, category: String, isSymmetric: Boolean) -> Unit
) {
    var forward by remember { mutableStateOf(initialForward) }
    var inverse by remember { mutableStateOf("") }
    var isSymmetric by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf(categories.firstOrNull() ?: "Custom") }
    var errorText by remember { mutableStateOf<String?>(null) }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Create Custom Relation", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                value = forward,
                onValueChange = { forward = it; errorText = null },
                label = { Text("Forward Label (e.g., Coach of)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Symmetric (same both ways)", style = MaterialTheme.typography.bodySmall)
                Switch(checked = isSymmetric, onCheckedChange = { isSymmetric = it })
            }
            if (!isSymmetric) {
                OutlinedTextField(
                    value = inverse,
                    onValueChange = { inverse = it; errorText = null },
                    label = { Text("Inverse Label (e.g., Coached by)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                (categories + "Custom").distinct().forEach { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat) }
                    )
                }
            }
            if (errorText != null) {
                Text(
                    text = errorText.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                    Text("Cancel")
                }
                Button(
                    onClick = {
                        val f = forward.trim()
                        val i = if (isSymmetric) f else inverse.trim()
                        when {
                            f.isEmpty() -> errorText = "Forward label cannot be blank."
                            !isSymmetric && i.isEmpty() -> errorText = "Inverse label cannot be blank."
                            else -> onSave(f, i, selectedCategory, isSymmetric)
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Save & Select")
                }
            }
        }
    }
}
