package com.relgraph.app.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.relgraph.app.domain.graph.PathResult
import com.relgraph.app.domain.model.Gender
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.ui.components.AvatarCircle
import com.relgraph.app.ui.components.CircleTagSelector
import com.relgraph.app.ui.components.deterministicNodeColor
import com.relgraph.app.ui.state.FamilyQuickAction
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PersonDetailSheet(
    person: PersonNode,
    isRootMe: Boolean,
    relationToMe: PathResult?,
    allNodes: List<PersonNode>,
    allEdges: List<RelationEdge>,
    thumbnails: Map<String, ImageBitmap>,
    availableTags: List<String>,
    onDismiss: () -> Unit,
    onEditSave: (PersonNode, Uri?, Boolean) -> Unit,
    onPickExternalStart: () -> Unit,
    onAddRelationClick: () -> Unit,
    onDeleteRelation: (String) -> Unit,
    onFindPathFromHere: () -> Unit,
    onSetAsMe: () -> Unit,
    onMergeClick: () -> Unit,
    onFamilyQuickAction: (FamilyQuickAction) -> Unit = {},
    onExportBranchClick: () -> Unit,
    onDeletePerson: () -> Unit,
    onSelectOtherNode: (String) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showEditDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val nodeMap = remember(allNodes) { allNodes.associateBy { it.id } }
    val connectedEdges = remember(allEdges, person.id) {
        allEdges.filter { it.sourceId == person.id || it.targetId == person.id }
    }
    val groupedRelations = remember(connectedEdges, person.id) {
        connectedEdges.groupBy { edge ->
            edge.labelFromPerspective(person.id).ifBlank { edge.type.displayName }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AvatarCircle(
                    initials = person.initials,
                    size = 64.dp,
                    backgroundColor = deterministicNodeColor(person.id),
                    thumbnail = person.avatarPath?.let { thumbnails[it] },
                    borderColor = if (isRootMe) MaterialTheme.colorScheme.primary else null,
                    borderWidth = 3.dp
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = person.fullName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (person.nickname.isNotBlank()) {
                        Text(
                            text = "\"${person.nickname}\"",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val badgeLabel = when {
                            isRootMe -> "You (Me)"
                            relationToMe != null -> relationToMe.kinshipTitle
                            else -> "Unlinked to Me"
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = badgeLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (person.isPlaceholder) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Text(
                                    text = "Placeholder",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
                IconButton(onClick = { showEditDialog = true }) {
                    Icon(Icons.Rounded.Edit, contentDescription = "Edit person")
                }
            }

            if (relationToMe != null && !isRootMe) {
                Text(
                    text = relationToMe.humanSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Circle Tags
            if (person.circleTags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    person.circleTags.forEach { tag ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = tag,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }

            // Clickable Contact / Social / Location actions
            val hasQuickActions = person.phone.isNotBlank() || person.location.isNotBlank() || person.socialLink.isNotBlank()
            if (hasQuickActions) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (person.phone.isNotBlank()) {
                        AssistChip(
                            onClick = {
                                onPickExternalStart()
                                launchSafeIntent(
                                    context,
                                    Intent(Intent.ACTION_DIAL, Uri.parse("tel:${person.phone.trim()}")),
                                    "No phone app available."
                                )
                            },
                            label = { Text(person.phone, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Icons.Rounded.Phone, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
                    }
                    if (person.location.isNotBlank()) {
                        AssistChip(
                            onClick = {
                                onPickExternalStart()
                                val encoded = Uri.encode(person.location.trim())
                                launchSafeIntent(
                                    context,
                                    Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded")),
                                    "No maps app available."
                                )
                            },
                            label = { Text(person.location, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Icons.Rounded.LocationOn, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
                    }
                    if (person.socialLink.isNotBlank()) {
                        AssistChip(
                            onClick = {
                                onPickExternalStart()
                                val raw = person.socialLink.trim()
                                val normalizedUrl = if (raw.startsWith("http://") || raw.startsWith("https://")) {
                                    raw
                                } else {
                                    "https://$raw"
                                }
                                launchSafeIntent(
                                    context,
                                    Intent(Intent.ACTION_VIEW, Uri.parse(normalizedUrl)),
                                    "No browser app available to open link."
                                )
                            },
                            label = { Text("Social Link", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
                    }
                }
            }

            // Biodata info card
            val birthSummary = listOfNotNull(
                person.birthDateText.takeIf { it.isNotBlank() },
                person.birthYear?.let { "Born $it" }.takeIf { person.birthDateText.isBlank() }
            ).joinToString(" • ")

            if (birthSummary.isNotBlank() || person.gender != Gender.UNSPECIFIED || person.notes.isNotBlank()) {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (person.gender != Gender.UNSPECIFIED) {
                            Text("Gender: ${person.gender.displayName}", style = MaterialTheme.typography.bodySmall)
                        }
                        if (birthSummary.isNotBlank()) {
                            Text("Birth: $birthSummary", style = MaterialTheme.typography.bodySmall)
                        }
                        if (person.notes.isNotBlank()) {
                            Text(
                                text = person.notes,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }

            // Action Grid
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(onClick = onAddRelationClick) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Add Relation")
                }
                OutlinedButton(onClick = onFindPathFromHere) {
                    Icon(Icons.Rounded.Route, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Find Path")
                }
                if (!isRootMe) {
                    OutlinedButton(onClick = onSetAsMe) {
                        Icon(Icons.Rounded.Person, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Set as Me")
                    }
                }
                OutlinedButton(onClick = { onFamilyQuickAction(FamilyQuickAction.ADD_PARENTS) }) {
                    Text("Add Parents")
                }
                OutlinedButton(onClick = { onFamilyQuickAction(FamilyQuickAction.ADD_SPOUSE_AND_KIDS) }) {
                    Text("Add Spouse & Kids")
                }
                OutlinedButton(onClick = { onFamilyQuickAction(FamilyQuickAction.ADD_SIBLING) }) {
                    Text("Add Sibling to Family")
                }
                OutlinedButton(onClick = onMergeClick) {
                    Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Merge into another person...")
                }
                OutlinedButton(onClick = onExportBranchClick) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Export Branch")
                }
                OutlinedButton(onClick = { showDeleteConfirm = true }) {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            }

            HorizontalDivider()

            // Connected Relations grouped cleanly
            Text(
                text = "Connected Relations (${connectedEdges.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            if (groupedRelations.isEmpty()) {
                Text(
                    text = "No relations linked yet. Tap 'Add Relation' to connect family, friends, or colleagues.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                groupedRelations.forEach { (label, edges) ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                        edges.forEach { edge ->
                            val otherId = edge.otherEndpoint(person.id) ?: return@forEach
                            val other = nodeMap[otherId] ?: return@forEach
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectOtherNode(other.id) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    AvatarCircle(
                                        initials = other.initials,
                                        size = 34.dp,
                                        backgroundColor = deterministicNodeColor(other.id),
                                        thumbnail = other.avatarPath?.let { thumbnails[it] }
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = other.fullName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (edge.contextNote.isNotBlank()) {
                                            Text(
                                                text = edge.contextNote,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    IconButton(onClick = { onDeleteRelation(edge.id) }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Delete,
                                            contentDescription = "Remove relation",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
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

    if (showEditDialog) {
        PersonEditorDialog(
            workspaceId = person.workspaceId,
            existingPerson = person,
            availableTags = availableTags,
            onPickAvatarStart = onPickExternalStart,
            onDismiss = { showEditDialog = false },
            onSave = { updated, avatarUri, removeAvatar ->
                onEditSave(updated, avatarUri, removeAvatar)
                showEditDialog = false
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete ${person.displayLabel}?") },
            text = {
                Text("This removes ${person.fullName} and all linked relations. Any profile using this node as 'Me' will safely unlink its root.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeletePerson()
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun PersonEditorDialog(
    workspaceId: String,
    existingPerson: PersonNode?,
    availableTags: List<String>,
    titleOverride: String? = null,
    onPickAvatarStart: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (PersonNode, Uri?, Boolean) -> Unit
) {
    var fullName by remember { mutableStateOf(existingPerson?.fullName.orEmpty()) }
    var nickname by remember { mutableStateOf(existingPerson?.nickname.orEmpty()) }
    var gender by remember { mutableStateOf(existingPerson?.gender ?: Gender.UNSPECIFIED) }
    var birthYearText by remember { mutableStateOf(existingPerson?.birthYear?.toString().orEmpty()) }
    var birthDateText by remember { mutableStateOf(existingPerson?.birthDateText.orEmpty()) }
    var phone by remember { mutableStateOf(existingPerson?.phone.orEmpty()) }
    var location by remember { mutableStateOf(existingPerson?.location.orEmpty()) }
    var socialLink by remember { mutableStateOf(existingPerson?.socialLink.orEmpty()) }
    var notes by remember { mutableStateOf(existingPerson?.notes.orEmpty()) }
    var selectedTags by remember {
        mutableStateOf(
            existingPerson?.circleTags?.toSet() ?: setOf("Family")
        )
    }
    var isPlaceholder by remember { mutableStateOf(existingPerson?.isPlaceholder ?: false) }
    var pickedAvatarUri by remember { mutableStateOf<Uri?>(null) }
    var removeAvatar by remember { mutableStateOf(false) }
    var nameError by remember { mutableStateOf<String?>(null) }
    var yearError by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            pickedAvatarUri = uri
            removeAvatar = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(titleOverride ?: if (existingPerson == null) "Add Person" else "Edit Person")
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = fullName,
                    onValueChange = { fullName = it; nameError = null },
                    label = { Text("Full Name *") },
                    singleLine = true,
                    isError = nameError != null,
                    supportingText = nameError?.let { { Text(it) } },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = nickname,
                    onValueChange = { nickname = it },
                    label = { Text("Nickname / Display Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Gender", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        Gender.MALE to "Male",
                        Gender.FEMALE to "Female",
                        Gender.NON_BINARY to "NB",
                        Gender.UNSPECIFIED to "Any"
                    ).forEach { (g, label) ->
                        FilterChip(
                            selected = gender == g,
                            onClick = { gender = g },
                            label = { Text(label) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = birthYearText,
                        onValueChange = { raw ->
                            if (raw.all { it.isDigit() } && raw.length <= 4) {
                                birthYearText = raw
                                yearError = null
                            }
                        },
                        label = { Text("Birth Year") },
                        singleLine = true,
                        isError = yearError != null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = birthDateText,
                        onValueChange = { birthDateText = it },
                        label = { Text("Birth Date") },
                        placeholder = { Text("YYYY-MM-DD") },
                        singleLine = true,
                        modifier = Modifier.weight(1.3f)
                    )
                }
                if (yearError != null) {
                    Text(
                        text = yearError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Phone") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it },
                    label = { Text("Location / City") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = socialLink,
                    onValueChange = { socialLink = it },
                    label = { Text("Social / Website Link") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Circles", style = MaterialTheme.typography.labelMedium)
                CircleTagSelector(
                    availableTags = availableTags,
                    selectedTags = selectedTags,
                    onToggleTag = { tag ->
                        selectedTags = if (selectedTags.any { it.equals(tag, ignoreCase = true) }) {
                            selectedTags.filterNot { it.equals(tag, ignoreCase = true) }.toSet()
                        } else {
                            selectedTags + tag
                        }
                    }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Placeholder / Unknown bridge node", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = isPlaceholder, onCheckedChange = { isPlaceholder = it })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            onPickAvatarStart()
                            picker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (pickedAvatarUri != null) "Photo Ready" else "Pick Photo")
                    }
                    if (existingPerson?.avatarPath != null && !removeAvatar) {
                        TextButton(onClick = { removeAvatar = true; pickedAvatarUri = null }) {
                            Text("Remove Photo")
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedName = fullName.trim()
                    if (trimmedName.isEmpty()) {
                        nameError = "Full name cannot be blank."
                        return@Button
                    }
                    val parsedYear = if (birthYearText.isBlank()) {
                        null
                    } else {
                        val y = birthYearText.toIntOrNull()
                        if (y == null || y < 1000 || y > 2200) {
                            yearError = "Enter a valid 4-digit year."
                            return@Button
                        }
                        y
                    }
                    val now = System.currentTimeMillis()
                    val node = (existingPerson ?: PersonNode(
                        id = UUID.randomUUID().toString(),
                        workspaceId = workspaceId,
                        fullName = trimmedName,
                        createdAt = now
                    )).copy(
                        fullName = trimmedName,
                        nickname = nickname.trim(),
                        gender = gender,
                        birthYear = parsedYear,
                        birthDateText = birthDateText.trim(),
                        phone = phone.trim(),
                        location = location.trim(),
                        socialLink = socialLink.trim(),
                        notes = notes.trim(),
                        circleTags = selectedTags.toList(),
                        isPlaceholder = isPlaceholder,
                        updatedAt = now
                    )
                    onSave(node, pickedAvatarUri, removeAvatar)
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

private fun launchSafeIntent(context: Context, intent: Intent, fallbackMessage: String) {
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, fallbackMessage, Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        Toast.makeText(context, fallbackMessage, Toast.LENGTH_SHORT).show()
    }
}
