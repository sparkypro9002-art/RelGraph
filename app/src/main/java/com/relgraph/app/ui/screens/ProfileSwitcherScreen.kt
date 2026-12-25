package com.relgraph.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.relgraph.app.domain.model.PROFILE_AVATAR_PALETTE
import com.relgraph.app.domain.model.UserProfile
import com.relgraph.app.domain.security.PinSecurity
import com.relgraph.app.ui.components.AvatarCircle
import com.relgraph.app.ui.components.PinKeypadPanel
import com.relgraph.app.ui.state.RelGraphUiState
import com.relgraph.app.ui.state.RelGraphViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileSwitcherScreen(
    activity: FragmentActivity,
    uiState: RelGraphUiState,
    viewModel: RelGraphViewModel
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingProfile by remember { mutableStateOf<UserProfile?>(null) }
    var deletingProfile by remember { mutableStateOf<UserProfile?>(null) }

    val pendingProfile = uiState.profiles.firstOrNull { it.id == uiState.pendingUnlockProfileId }
    val sharedCounts = remember(uiState.profiles) {
        uiState.profiles.groupingBy { it.workspaceId }.eachCount()
    }

    val biometricAvailable = remember(activity) {
        val manager = BiometricManager.from(activity)
        manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
        ) == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun launchBiometricPrompt(profile: UserProfile) {
        if (!biometricAvailable || uiState.pinLockoutRemainingSec > 0) return
        try {
            val executor = ContextCompat.getMainExecutor(activity)
            val prompt = BiometricPrompt(
                activity,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        super.onAuthenticationSucceeded(result)
                        viewModel.unlockPendingProfileWithBiometric()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        super.onAuthenticationError(errorCode, errString)
                        // Negative button ("Use PIN") and user cancel cleanly stay on PIN keypad
                        if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                            errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                            errorCode != BiometricPrompt.ERROR_CANCELED
                        ) {
                            viewModel.clearAllEventsHelper(errString.toString())
                        }
                    }
                }
            )
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock ${profile.displayName}")
                .setSubtitle("Verify to open this offline RelGraph profile")
                .setNegativeButtonText("Use PIN")
                .build()
            prompt.authenticate(info)
        } catch (_: Exception) {
            viewModel.clearAllEventsHelper("Biometric unavailable. Please enter your PIN.")
        }
    }

    LaunchedEffect(pendingProfile?.id, pendingProfile?.biometricEnabled, biometricAvailable, uiState.pinLockoutRemainingSec) {
        if (pendingProfile != null &&
            pendingProfile.biometricEnabled &&
            biometricAvailable &&
            uiState.pinLockoutRemainingSec == 0
        ) {
            launchBiometricPrompt(pendingProfile)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Hub,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("RelGraph Profiles", fontWeight = FontWeight.SemiBold)
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showCreateDialog = true }
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Create Profile")
            }
        }
    ) { innerPadding ->
        if (uiState.profiles.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Hub,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(56.dp)
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Welcome to RelGraph",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "100% offline family trees and real-world social networks. Create your first profile to begin.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(20.dp))
                        Button(
                            onClick = { showCreateDialog = true },
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Create Profile")
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Text(
                        text = "Select a profile to open its graph workspace. All data stays strictly on this device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                }

                items(
                    items = uiState.profiles,
                    key = { it.id },
                    contentType = { "profile_card" }
                ) { profile ->
                    val nodeCount = uiState.workspaceNodeCounts[profile.workspaceId] ?: 0
                    val isShared = (sharedCounts[profile.workspaceId] ?: 1) > 1
                    val workspaceName = uiState.workspaces.firstOrNull { it.id == profile.workspaceId }?.name ?: "Workspace"
                    val thumb = profile.avatarPath?.let { uiState.thumbnails[it] }
                    val initials = profile.displayName.trim()
                        .split(Regex("\\s+"))
                        .filter { it.isNotEmpty() }
                        .take(2)
                        .joinToString("") { it.first().uppercase() }
                        .ifBlank { "P" }

                    Card(
                        onClick = { viewModel.selectProfile(profile) },
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AvatarCircle(
                                initials = initials,
                                size = 54.dp,
                                backgroundColor = Color(profile.avatarColorHex),
                                thumbnail = thumb
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = profile.displayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (profile.hasPinLock) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Icon(
                                            imageVector = Icons.Rounded.Lock,
                                            contentDescription = "Locked",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    if (profile.privacyFlagSecure) {
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Icon(
                                            imageVector = Icons.Rounded.Shield,
                                            contentDescription = "Screen privacy active",
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isShared) {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.primaryContainer
                                        }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (isShared) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Groups,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(12.dp),
                                                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                            }
                                            Text(
                                                text = if (isShared) "Shared" else "Private",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (isShared) {
                                                    MaterialTheme.colorScheme.onSecondaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                }
                                            )
                                        }
                                    }
                                    Text(
                                        text = "$nodeCount ${if (nodeCount == 1) "person" else "people"}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (isShared) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = workspaceName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            IconButton(onClick = { editingProfile = profile }) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "Edit profile"
                                )
                            }
                            IconButton(onClick = { deletingProfile = profile }) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = "Delete profile",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (pendingProfile != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { viewModel.cancelPendingUnlock() },
            sheetState = sheetState
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding()
            ) {
                PinKeypadPanel(
                    title = pendingProfile.displayName,
                    subtitle = "Unlock this offline profile",
                    errorMessage = uiState.pinError,
                    lockoutRemainingSeconds = uiState.pinLockoutRemainingSec,
                    canUseBiometric = pendingProfile.biometricEnabled && biometricAvailable,
                    onBiometricClick = { launchBiometricPrompt(pendingProfile) },
                    onSubmitPin = { entered -> viewModel.submitPinForPendingProfile(entered) },
                    onCancel = { viewModel.cancelPendingUnlock() }
                )
            }
        }
    }

    if (showCreateDialog) {
        CreateProfileDialog(
            uiState = uiState,
            biometricAvailable = biometricAvailable,
            onPickAvatarStart = { viewModel.setLaunchingExternalPicker(true) },
            onLoadWorkspaceNodes = { wsId -> viewModel.loadWorkspaceNodesForSharedPicker(wsId) },
            onDismiss = { showCreateDialog = false },
            onCreate = { name, colorHex, existingWsId, existingRootId, newRootName, pin, bio, avatarUri ->
                viewModel.createProfile(
                    displayName = name,
                    avatarColorHex = colorHex,
                    existingWorkspaceId = existingWsId,
                    existingRootPersonId = existingRootId,
                    newRootPersonName = newRootName,
                    pin = pin,
                    biometricEnabled = bio,
                    avatarUri = avatarUri
                )
                showCreateDialog = false
            }
        )
    }

    editingProfile?.let { target ->
        EditProfileDialog(
            profile = target,
            onPickAvatarStart = { viewModel.setLaunchingExternalPicker(true) },
            onDismiss = { editingProfile = null },
            onSave = { name, colorHex, avatarUri ->
                viewModel.updateProfileDetails(target, name, colorHex, avatarUri)
                editingProfile = null
            }
        )
    }

    deletingProfile?.let { target ->
        val isLastInWorkspace = (sharedCounts[target.workspaceId] ?: 1) <= 1
        AlertDialog(
            onDismissRequest = { deletingProfile = null },
            title = { Text("Delete Profile?") },
            text = {
                Text(
                    if (isLastInWorkspace) {
                        "Deleting '${target.displayName}' will also permanently delete its private workspace and all people/relations inside it."
                    } else {
                        "Deleting '${target.displayName}' will remove only this profile. Its shared workspace will stay intact for the other profile(s)."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteProfile(target.id)
                        deletingProfile = null
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingProfile = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreateProfileDialog(
    uiState: RelGraphUiState,
    biometricAvailable: Boolean,
    onPickAvatarStart: () -> Unit,
    onLoadWorkspaceNodes: (String) -> Unit,
    onDismiss: () -> Unit,
    onCreate: (
        name: String,
        colorHex: Long,
        existingWsId: String?,
        existingRootId: String?,
        newRootName: String?,
        pin: String?,
        biometric: Boolean,
        avatarUri: Uri?
    ) -> Unit
) {
    var displayName by remember { mutableStateOf("") }
    var selectedColor by remember { mutableLongStateOf(PROFILE_AVATAR_PALETTE.first()) }
    var pickedAvatarUri by remember { mutableStateOf<Uri?>(null) }
    var joinShared by remember { mutableStateOf(false) }
    var selectedWorkspaceId by remember { mutableStateOf(uiState.workspaces.firstOrNull()?.id) }
    var selectedRootNodeId by remember { mutableStateOf<String?>(null) }
    var createRootNow by remember { mutableStateOf(true) }
    var pinEnabled by remember { mutableStateOf(false) }
    var pinText by remember { mutableStateOf("") }
    var biometricEnabled by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var wsDropdownExpanded by remember { mutableStateOf(false) }
    var nodeDropdownExpanded by remember { mutableStateOf(false) }

    val avatarPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        pickedAvatarUri = uri
    }

    LaunchedEffect(joinShared, selectedWorkspaceId) {
        if (joinShared && selectedWorkspaceId != null) {
            onLoadWorkspaceNodes(selectedWorkspaceId ?: "")
        }
    }

    val candidateNodes = selectedWorkspaceId?.let { uiState.sharedWorkspaceCandidateNodes[it] }.orEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Profile") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = displayName,
                    onValueChange = {
                        displayName = it
                        errorText = null
                    },
                    label = { Text("Display Name") },
                    singleLine = true,
                    isError = errorText != null && displayName.isBlank(),
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Avatar Color", style = MaterialTheme.typography.labelMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(
                        items = PROFILE_AVATAR_PALETTE,
                        key = { it },
                        contentType = { "color_swatch" }
                    ) { hex ->
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color(hex))
                                .border(
                                    width = if (selectedColor == hex) 3.dp else 0.dp,
                                    color = if (selectedColor == hex) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                                    shape = CircleShape
                                )
                                .clickable { selectedColor = hex }
                        )
                    }
                }

                OutlinedButton(
                    onClick = {
                        onPickAvatarStart()
                        avatarPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (pickedAvatarUri != null) "Photo Selected" else "Pick Avatar Photo (Optional)")
                }

                if (uiState.workspaces.isNotEmpty()) {
                    Text("Workspace Mode", style = MaterialTheme.typography.labelMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = !joinShared, onClick = { joinShared = false })
                        Text("New Private Workspace", modifier = Modifier.clickable { joinShared = false })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = joinShared, onClick = { joinShared = true })
                        Text("Join Existing Workspace", modifier = Modifier.clickable { joinShared = true })
                    }
                }

                if (joinShared && uiState.workspaces.isNotEmpty()) {
                    val selectedWsName = uiState.workspaces.firstOrNull { it.id == selectedWorkspaceId }?.name ?: "Choose workspace"
                    ExposedDropdownMenuBox(
                        expanded = wsDropdownExpanded,
                        onExpandedChange = { wsDropdownExpanded = it }
                    ) {
                        OutlinedTextField(
                            value = selectedWsName,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Shared Workspace") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(wsDropdownExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true)
                                .fillMaxWidth()
                        )
                        ExposedDropdownMenu(
                            expanded = wsDropdownExpanded,
                            onDismissRequest = { wsDropdownExpanded = false }
                        ) {
                            uiState.workspaces.forEach { ws ->
                                DropdownMenuItem(
                                    text = { Text(ws.name) },
                                    onClick = {
                                        selectedWorkspaceId = ws.id
                                        selectedRootNodeId = null
                                        wsDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    val selectedRootLabel = candidateNodes.firstOrNull { it.id == selectedRootNodeId }?.fullName
                        ?: "Create new 'Me' node for me"
                    ExposedDropdownMenuBox(
                        expanded = nodeDropdownExpanded,
                        onExpandedChange = { nodeDropdownExpanded = it }
                    ) {
                        OutlinedTextField(
                            value = selectedRootLabel,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("My 'Me' Node (Perspective)") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(nodeDropdownExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true)
                                .fillMaxWidth()
                        )
                        ExposedDropdownMenu(
                            expanded = nodeDropdownExpanded,
                            onDismissRequest = { nodeDropdownExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Create new 'Me' node for me") },
                                onClick = {
                                    selectedRootNodeId = null
                                    createRootNow = true
                                    nodeDropdownExpanded = false
                                }
                            )
                            candidateNodes.forEach { node ->
                                DropdownMenuItem(
                                    text = { Text(node.fullName) },
                                    onClick = {
                                        selectedRootNodeId = node.id
                                        createRootNow = false
                                        nodeDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Create my 'Me' node right away", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = createRootNow, onCheckedChange = { createRootNow = it })
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Enable PIN Lock", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = pinEnabled, onCheckedChange = { pinEnabled = it })
                }

                if (pinEnabled) {
                    OutlinedTextField(
                        value = pinText,
                        onValueChange = { raw ->
                            if (raw.all { it.isDigit() } && raw.length <= 12) {
                                pinText = raw
                                errorText = null
                            }
                        },
                        label = { Text("PIN (4–12 digits)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (biometricAvailable) {
                        FilterChip(
                            selected = biometricEnabled,
                            onClick = { biometricEnabled = !biometricEnabled },
                            label = { Text("Allow Biometric Unlock") }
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
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = displayName.trim()
                    if (trimmed.isEmpty()) {
                        errorText = "Display name cannot be blank."
                        return@Button
                    }
                    if (pinEnabled && !PinSecurity.isValidPinFormat(pinText)) {
                        errorText = "PIN must be 4 to 12 digits."
                        return@Button
                    }
                    val targetWsId = if (joinShared) selectedWorkspaceId else null
                    val targetRootId = if (joinShared) selectedRootNodeId else null
                    val newRootName = if (targetRootId == null && createRootNow) trimmed else null
                    onCreate(
                        trimmed,
                        selectedColor,
                        targetWsId,
                        targetRootId,
                        newRootName,
                        if (pinEnabled) pinText else null,
                        pinEnabled && biometricEnabled,
                        pickedAvatarUri
                    )
                }
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun EditProfileDialog(
    profile: UserProfile,
    onPickAvatarStart: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (name: String, colorHex: Long, avatarUri: Uri?) -> Unit
) {
    var name by remember { mutableStateOf(profile.displayName) }
    var colorHex by remember { mutableLongStateOf(profile.avatarColorHex) }
    var newAvatarUri by remember { mutableStateOf<Uri?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        newAvatarUri = uri
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Profile") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        errorText = null
                    },
                    label = { Text("Display Name") },
                    singleLine = true,
                    isError = errorText != null,
                    supportingText = errorText?.let { { Text(it) } },
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(
                        items = PROFILE_AVATAR_PALETTE,
                        key = { it },
                        contentType = { "color_swatch" }
                    ) { hex ->
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color(hex))
                                .border(
                                    width = if (colorHex == hex) 3.dp else 0.dp,
                                    color = if (colorHex == hex) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                                    shape = CircleShape
                                )
                                .clickable { colorHex = hex }
                        )
                    }
                }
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
                    Text(if (newAvatarUri != null) "New Photo Selected" else "Change Avatar Photo")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = name.trim()
                    if (trimmed.isEmpty()) {
                        errorText = "Name cannot be blank."
                    } else {
                        onSave(trimmed, colorHex, newAvatarUri)
                    }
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
