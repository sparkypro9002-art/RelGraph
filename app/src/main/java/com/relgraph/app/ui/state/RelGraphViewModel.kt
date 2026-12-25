package com.relgraph.app.ui.state

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.relgraph.app.data.repository.RelGraphRepository
import com.relgraph.app.domain.family.ChildDraft
import com.relgraph.app.domain.family.FamilyDraft
import com.relgraph.app.domain.family.FamilyPlanPreview
import com.relgraph.app.domain.family.MemberDraft
import com.relgraph.app.domain.family.ParentLinkMode
import com.relgraph.app.domain.family.ParentRelationType
import com.relgraph.app.domain.graph.GraphLayoutEngine
import com.relgraph.app.domain.graph.GraphLayoutResult
import com.relgraph.app.domain.graph.PathAndKinshipEngine
import com.relgraph.app.domain.graph.PathResult
import com.relgraph.app.domain.graph.ValidationResult
import com.relgraph.app.domain.inference.PredictedRelation
import com.relgraph.app.domain.inference.PredictionConfidence
import com.relgraph.app.domain.inference.RelationInferenceEngine
import com.relgraph.app.domain.inference.SemanticRole
import com.relgraph.app.domain.model.CreationBatch
import com.relgraph.app.domain.model.DEFAULT_CIRCLE_TAGS
import com.relgraph.app.domain.model.GraphFilter
import com.relgraph.app.domain.model.LayoutMode
import com.relgraph.app.domain.model.PersonNode
import com.relgraph.app.domain.model.RelationEdge
import com.relgraph.app.domain.model.RelationType
import com.relgraph.app.domain.model.UserProfile
import com.relgraph.app.domain.model.Workspace
import com.relgraph.app.domain.search.RelationTypeItem
import com.relgraph.app.domain.security.PinSecurity
import com.relgraph.app.domain.transfer.ConflictResolution
import com.relgraph.app.domain.transfer.ImportCommitSummary
import com.relgraph.app.domain.transfer.MergeAndTransferEngine
import com.relgraph.app.domain.transfer.MergePreviewPlan
import com.relgraph.app.domain.transfer.NodeMergePlan
import com.relgraph.app.domain.transfer.TransferEnvelope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class ExportConfig(
    val branchRootId: String? = null,
    val branchMaxDepth: Int = 2,
    val encrypt: Boolean = false,
    val password: String = ""
)

@Immutable
data class ImportUiState(
    val envelope: TransferEnvelope? = null,
    val awaitingPassword: Boolean = false,
    val passwordError: String? = null,
    val previewPlan: MergePreviewPlan? = null,
    val resolutions: Map<String, ConflictResolution> = emptyMap(),
    val lastSummary: ImportCommitSummary? = null,
    val errorMessage: String? = null,
    val isBusy: Boolean = false
)

@Immutable
data class WorkspaceStats(
    val nodeCount: Int = 0,
    val edgeCount: Int = 0,
    val clusterCount: Int = 0
)

@Immutable
data class RelGraphUiState(
    val isInitialized: Boolean = false,
    val workspaces: List<Workspace> = emptyList(),
    val profiles: List<UserProfile> = emptyList(),
    val workspaceNodeCounts: Map<String, Int> = emptyMap(),
    val activeProfileId: String? = null,
    val isProfileLocked: Boolean = false,
    val allNodes: List<PersonNode> = emptyList(),
    val allEdges: List<RelationEdge> = emptyList(),
    val visibleNodes: List<PersonNode> = emptyList(),
    val visibleEdges: List<RelationEdge> = emptyList(),
    val layoutMode: LayoutMode = LayoutMode.TREE,
    val layoutResult: GraphLayoutResult = GraphLayoutResult(
        positions = emptyMap(),
        bounds = com.relgraph.app.domain.graph.GraphBounds(0f, 0f, 0f, 0f)
    ),
    val filter: GraphFilter = GraphFilter(),
    val availableCircleTags: List<String> = DEFAULT_CIRCLE_TAGS,
    val selectedNodeId: String? = null,
    val highlightedPath: PathResult? = null,
    val fitAllRequestToken: Int = 0,
    val centerOnNodeRequest: Pair<String, Int>? = null,
    val thumbnails: Map<String, ImageBitmap> = emptyMap(),
    val stats: WorkspaceStats = WorkspaceStats(),
    val pinLockoutRemainingSec: Int = 0,
    val pinError: String? = null,
    val pendingUnlockProfileId: String? = null,
    val exportConfig: ExportConfig = ExportConfig(),
    val importState: ImportUiState = ImportUiState(),
    val isLaunchingExternalPicker: Boolean = false,
    val sharedWorkspaceCandidateNodes: Map<String, List<PersonNode>> = emptyMap(),
    val lastNodeMergeSummary: NodeMergePlan? = null,
    val allRelationTypes: List<RelationTypeItem> = emptyList(),
    val recentRelationIds: List<String> = emptyList(),
    val dismissedPredictionKeys: Set<String> = emptySet(),
    val predictedRelations: List<PredictedRelation> = emptyList(),
    val showGhostPredictions: Boolean = false,
    val autoAcceptHighInferred: Boolean = false,
    val showPredictionsSheet: Boolean = false,
    val creationBatches: List<CreationBatch> = emptyList(),
    val familyWizardSeedDraft: FamilyDraft? = null,
    val lowPowerGraphMode: Boolean = false,
    val isActionBusy: Boolean = false
) {
    val activeProfile: UserProfile?
        get() = profiles.firstOrNull { it.id == activeProfileId }

    val activeWorkspace: Workspace?
        get() {
            val wsId = activeProfile?.workspaceId ?: return null
            return workspaces.firstOrNull { it.id == wsId }
        }

    val selectedNode: PersonNode?
        get() = allNodes.firstOrNull { it.id == selectedNodeId }

    val rootNode: PersonNode?
        get() {
            val rootId = activeProfile?.rootPersonId ?: return null
            return allNodes.firstOrNull { it.id == rootId }
        }
}

sealed class UiEvent {
    data class ShowMessage(val message: String) : UiEvent()
    data class ShowUndoBatch(val message: String, val batchId: String) : UiEvent()
    data class ShowSuggestionsPrompt(val count: Int) : UiEvent()
    data class NavigateToGraph(val fitAll: Boolean = false) : UiEvent()
    data object NavigateToProfiles : UiEvent()
}

enum class FamilyQuickAction {
    ADD_PARENTS,
    ADD_SPOUSE_AND_KIDS,
    ADD_SIBLING
}

@OptIn(ExperimentalCoroutinesApi::class)
class RelGraphViewModel(
    val repository: RelGraphRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        RelGraphUiState(
            availableCircleTags = repository.getCustomCircleTags(),
            allRelationTypes = repository.getAllRelationTypes(),
            lowPowerGraphMode = repository.getLowPowerGraphMode()
        )
    )
    val uiState: StateFlow<RelGraphUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    private val activeWorkspaceIdFlow = MutableStateFlow<String?>(null)
    private val activeProfileIdFlow = MutableStateFlow<String?>(null)
    private var lockoutTimerJob: Job? = null
    private var layoutJob: Job? = null
    private var inferenceJob: Job? = null
    private var isLaunchingPickerFlag = false
    private var promptOnNextPredictionPass = false
    private var knownHighKeysBeforeAction: Set<String> = emptySet()

    init {
        observeGlobalData()
        observeWorkspaceGraph()
        observeProfileScopedData()
    }

    private fun observeGlobalData() {
        viewModelScope.launch {
            combine(
                repository.observeWorkspaces(),
                repository.observeProfiles(),
                repository.observeWorkspaceNodeCounts()
            ) { workspaces, profiles, counts ->
                Triple(workspaces, profiles, counts)
            }.collect { (workspaces, profiles, counts) ->
                val currentActiveId = _uiState.value.activeProfileId ?: repository.getActiveProfileId()
                val validActive = profiles.firstOrNull { it.id == currentActiveId }
                val shouldLockOnColdStart = !_uiState.value.isInitialized && validActive?.hasPinLock == true

                val nextActiveId = validActive?.id
                activeWorkspaceIdFlow.value = validActive?.workspaceId
                activeProfileIdFlow.value = nextActiveId
                val profileChanged = nextActiveId != _uiState.value.activeProfileId

                _uiState.update { state ->
                    state.copy(
                        isInitialized = true,
                        workspaces = workspaces,
                        profiles = profiles,
                        workspaceNodeCounts = counts,
                        activeProfileId = nextActiveId,
                        recentRelationIds = if (nextActiveId != null && (profileChanged || state.recentRelationIds.isEmpty())) {
                            repository.getRecentRelationIds(nextActiveId)
                        } else if (nextActiveId == null) {
                            emptyList()
                        } else {
                            state.recentRelationIds
                        },
                        autoAcceptHighInferred = if (nextActiveId != null) {
                            repository.getAutoAcceptHighInferred(nextActiveId)
                        } else {
                            false
                        },
                        isProfileLocked = when {
                            validActive == null -> false
                            shouldLockOnColdStart -> true
                            !validActive.hasPinLock -> false
                            else -> state.isProfileLocked
                        },
                        pendingUnlockProfileId = if (shouldLockOnColdStart) validActive?.id else state.pendingUnlockProfileId
                    )
                }

                if (shouldLockOnColdStart) {
                    refreshLockoutCountdown(validActive.id)
                }

                // Pre-load profile avatar thumbnails on IO
                val profileAvatars = profiles.mapNotNull { it.avatarPath }.distinct()
                if (profileAvatars.isNotEmpty()) {
                    loadThumbnailsAsync(profileAvatars)
                }
            }
        }
    }

    private fun observeWorkspaceGraph() {
        viewModelScope.launch {
            activeWorkspaceIdFlow
                .flatMapLatest { workspaceId ->
                    if (workspaceId == null) {
                        flowOf(emptyList<PersonNode>() to emptyList<RelationEdge>())
                    } else {
                        combine(
                            repository.observeNodes(workspaceId),
                            repository.observeEdges(workspaceId)
                        ) { nodes, edges -> nodes to edges }
                    }
                }
                .collect { (nodes, edges) ->
                    _uiState.update { state ->
                        val keptSelected = state.selectedNodeId?.takeIf { id -> nodes.any { it.id == id } }
                        val keptPath = state.highlightedPath?.takeIf { path ->
                            path.nodeIds.all { id -> nodes.any { it.id == id } }
                        }
                        state.copy(
                            allNodes = nodes,
                            allEdges = edges,
                            selectedNodeId = keptSelected,
                            highlightedPath = keptPath
                        )
                    }
                    recomputeFilteredGraphAndLayout()
                    recomputePredictionsAsync()
                    val avatarPaths = nodes.mapNotNull { it.avatarPath }.distinct()
                    if (avatarPaths.isNotEmpty()) {
                        loadThumbnailsAsync(avatarPaths)
                    }
                }
        }
    }

    private fun observeProfileScopedData() {
        viewModelScope.launch {
            activeProfileIdFlow
                .flatMapLatest { profileId ->
                    if (profileId == null) {
                        flowOf(emptySet<String>() to emptyList<CreationBatch>())
                    } else {
                        combine(
                            repository.observeDismissedPredictionKeys(profileId),
                            repository.observeCreationBatches(profileId)
                        ) { keys, batches -> keys to batches }
                    }
                }
                .collect { (dismissedKeys, batches) ->
                    _uiState.update { state ->
                        state.copy(
                            dismissedPredictionKeys = dismissedKeys,
                            creationBatches = batches
                        )
                    }
                    recomputePredictionsAsync()
                }
        }
    }

    private fun recomputePredictionsAsync() {
        inferenceJob?.cancel()
        val snapshot = _uiState.value
        val profile = snapshot.activeProfile ?: run {
            _uiState.update { it.copy(predictedRelations = emptyList()) }
            return
        }
        val nodes = snapshot.allNodes
        val edges = snapshot.allEdges
        val dismissed = snapshot.dismissedPredictionKeys
        val autoAccept = snapshot.autoAcceptHighInferred
        val shouldPrompt = promptOnNextPredictionPass
        val priorHighKeys = knownHighKeysBeforeAction

        inferenceJob = viewModelScope.launch(Dispatchers.Default) {
            val preds = RelationInferenceEngine.computePredictions(
                nodes = nodes,
                edges = edges,
                dismissedCanonicalKeys = dismissed
            )
            if (autoAccept) {
                val highPreds = preds.filter { it.confidence == PredictionConfidence.HIGH }
                if (highPreds.isNotEmpty()) {
                    val inserted = repository.acceptPredictions(profile.workspaceId, highPreds)
                    if (inserted > 0) {
                        _events.tryEmit(UiEvent.ShowMessage("Auto-accepted $inserted high-confidence relation(s)."))
                        return@launch // DB update re-triggers observer cleanly
                    }
                }
            }
            _uiState.update { it.copy(predictedRelations = preds) }
            if (shouldPrompt) {
                promptOnNextPredictionPass = false
                val highCount = preds.count { it.confidence == PredictionConfidence.HIGH && it.canonicalKey !in priorHighKeys }
                if (highCount > 0) {
                    _events.tryEmit(UiEvent.ShowSuggestionsPrompt(highCount))
                }
            }
        }
    }

    private fun recomputeFilteredGraphAndLayout() {
        layoutJob?.cancel()
        val snapshot = _uiState.value
        val nodes = snapshot.allNodes
        val edges = snapshot.allEdges
        val filter = snapshot.filter
        val mode = snapshot.layoutMode
        val centerId = snapshot.selectedNodeId ?: snapshot.activeProfile?.rootPersonId ?: nodes.firstOrNull()?.id

        layoutJob = viewModelScope.launch(Dispatchers.Default) {
            val ego = PathAndKinshipEngine.computeEgoSubgraph(
                nodes = nodes,
                edges = edges,
                centerId = centerId,
                maxDepth = filter.maxDepth,
                allowedTags = filter.allowedTags,
                familyOnly = filter.familyOnly
            )

            val query = filter.searchQuery.trim().lowercase()
            val finalNodes = if (query.isEmpty()) {
                ego.nodes
            } else {
                ego.nodes.filter { node ->
                    node.fullName.lowercase().contains(query) ||
                        node.nickname.lowercase().contains(query) ||
                        node.location.lowercase().contains(query) ||
                        node.circleTags.any { it.lowercase().contains(query) }
                }
            }
            val finalNodeIds = finalNodes.mapTo(mutableSetOf()) { it.id }
            val finalEdges = ego.edges.filter { it.sourceId in finalNodeIds && it.targetId in finalNodeIds }

            val layoutResult = GraphLayoutEngine.computeLayout(finalNodes, finalEdges, mode)
            val clusterCount = PathAndKinshipEngine.computeConnectedClusterCount(nodes, edges)

            _uiState.update { state ->
                state.copy(
                    visibleNodes = finalNodes,
                    visibleEdges = finalEdges,
                    layoutResult = layoutResult,
                    stats = WorkspaceStats(
                        nodeCount = nodes.size,
                        edgeCount = edges.size,
                        clusterCount = clusterCount
                    )
                )
            }
        }
    }

    private fun loadThumbnailsAsync(paths: List<String>) {
        viewModelScope.launch(Dispatchers.IO) {
            val currentMap = _uiState.value.thumbnails.toMutableMap()
            var changed = false
            for (path in paths) {
                val cached = repository.avatarStorage.getCachedThumbnail(path)
                if (cached != null) {
                    if (currentMap[path] !== cached) {
                        currentMap[path] = cached
                        changed = true
                    }
                } else {
                    val loaded = repository.avatarStorage.loadThumbnail(path)
                    if (loaded != null) {
                        currentMap[path] = loaded
                        changed = true
                    } else if (currentMap.remove(path) != null) {
                        changed = true
                    }
                }
            }
            if (changed) {
                _uiState.update { it.copy(thumbnails = currentMap) }
            }
        }
    }

    fun setLaunchingExternalPicker(launching: Boolean) {
        isLaunchingPickerFlag = launching
        _uiState.update { it.copy(isLaunchingExternalPicker = launching) }
    }

    fun onActivityStopped(isChangingConfigurations: Boolean) {
        if (isChangingConfigurations || isLaunchingPickerFlag) return
        val active = _uiState.value.activeProfile
        if (active?.hasPinLock == true) {
            _uiState.update {
                it.copy(
                    isProfileLocked = true,
                    pendingUnlockProfileId = active.id,
                    pinError = null
                )
            }
            refreshLockoutCountdown(active.id)
        }
    }

    fun onActivityResumed() {
        if (isLaunchingPickerFlag) {
            setLaunchingExternalPicker(false)
        }
        val targetId = _uiState.value.pendingUnlockProfileId ?: _uiState.value.activeProfileId
        if (targetId != null && _uiState.value.isProfileLocked) {
            refreshLockoutCountdown(targetId)
        }
    }

    fun loadWorkspaceNodesForSharedPicker(workspaceId: String) {
        viewModelScope.launch {
            val nodes = repository.getNodesOnce(workspaceId)
            _uiState.update { state ->
                state.copy(
                    sharedWorkspaceCandidateNodes = state.sharedWorkspaceCandidateNodes + (workspaceId to nodes)
                )
            }
        }
    }

    fun selectProfile(profile: UserProfile) {
        if (profile.hasPinLock) {
            _uiState.update {
                it.copy(
                    pendingUnlockProfileId = profile.id,
                    pinError = null
                )
            }
            refreshLockoutCountdown(profile.id)
        } else {
            activateUnlockedProfile(profile)
        }
    }

    fun cancelPendingUnlock() {
        lockoutTimerJob?.cancel()
        _uiState.update {
            it.copy(
                pendingUnlockProfileId = null,
                pinError = null,
                pinLockoutRemainingSec = 0
            )
        }
    }

    fun submitPinForPendingProfile(pin: String) {
        val targetId = _uiState.value.pendingUnlockProfileId ?: return
        val profile = _uiState.value.profiles.firstOrNull { it.id == targetId } ?: return
        val snapshot = repository.getLockoutSnapshot(targetId)
        val now = repository.monotonicNowMs()
        if (snapshot.isLockedOut(now)) {
            refreshLockoutCountdown(targetId)
            return
        }

        val ok = PinSecurity.verifyPin(pin, profile.pinHash, profile.pinSalt)
        if (ok) {
            repository.recordSuccessfulPin(targetId)
            lockoutTimerJob?.cancel()
            _uiState.update { it.copy(pinError = null, pinLockoutRemainingSec = 0) }
            activateUnlockedProfile(profile)
        } else {
            val updated = repository.recordFailedPin(targetId)
            if (updated.isLockedOut(repository.monotonicNowMs())) {
                _uiState.update { it.copy(pinError = "Too many attempts. Locked for 30 seconds.") }
                refreshLockoutCountdown(targetId)
            } else {
                val left = (PinSecurity.MAX_FAILED_ATTEMPTS - updated.failedAttempts).coerceAtLeast(1)
                _uiState.update { it.copy(pinError = "Incorrect PIN. $left attempt(s) left.") }
            }
        }
    }

    fun unlockPendingProfileWithBiometric() {
        val targetId = _uiState.value.pendingUnlockProfileId ?: return
        val profile = _uiState.value.profiles.firstOrNull { it.id == targetId } ?: return
        repository.recordSuccessfulPin(targetId)
        lockoutTimerJob?.cancel()
        _uiState.update { it.copy(pinError = null, pinLockoutRemainingSec = 0) }
        activateUnlockedProfile(profile)
    }

    private fun activateUnlockedProfile(profile: UserProfile) {
        // Cancel stale jobs from the previous profile so nothing leaks across profile switch
        layoutJob?.cancel()
        inferenceJob?.cancel()
        promptOnNextPredictionPass = false
        knownHighKeysBeforeAction = emptySet()

        repository.setActiveProfileId(profile.id)
        val workspaceChanged = activeWorkspaceIdFlow.value != profile.workspaceId
        val profileChanged = activeProfileIdFlow.value != profile.id
        activeWorkspaceIdFlow.value = profile.workspaceId
        activeProfileIdFlow.value = profile.id
        _uiState.update { state ->
            state.copy(
                activeProfileId = profile.id,
                recentRelationIds = repository.getRecentRelationIds(profile.id),
                autoAcceptHighInferred = repository.getAutoAcceptHighInferred(profile.id),
                pendingUnlockProfileId = null,
                isProfileLocked = false,
                pinError = null,
                pinLockoutRemainingSec = 0,
                selectedNodeId = if (workspaceChanged) null else state.selectedNodeId,
                highlightedPath = if (workspaceChanged) null else state.highlightedPath,
                filter = if (workspaceChanged) GraphFilter() else state.filter,
                predictedRelations = if (profileChanged || workspaceChanged) emptyList() else state.predictedRelations,
                dismissedPredictionKeys = if (profileChanged) emptySet() else state.dismissedPredictionKeys,
                creationBatches = if (profileChanged) emptyList() else state.creationBatches,
                showPredictionsSheet = false,
                familyWizardSeedDraft = null,
                lastNodeMergeSummary = null,
                importState = ImportUiState(),
                isActionBusy = false,
                fitAllRequestToken = state.fitAllRequestToken + 1
            )
        }
        _events.tryEmit(UiEvent.NavigateToGraph(fitAll = true))
    }

    private fun refreshLockoutCountdown(profileId: String) {
        lockoutTimerJob?.cancel()
        val initial = repository.getLockoutSnapshot(profileId)
        val now = repository.monotonicNowMs()
        if (!initial.isLockedOut(now)) {
            _uiState.update { it.copy(pinLockoutRemainingSec = 0) }
            return
        }
        lockoutTimerJob = viewModelScope.launch {
            while (true) {
                val remaining = repository.getLockoutSnapshot(profileId)
                    .remainingLockoutSeconds(repository.monotonicNowMs())
                _uiState.update { it.copy(pinLockoutRemainingSec = remaining) }
                if (remaining <= 0) {
                    _uiState.update { it.copy(pinError = null) }
                    break
                }
                delay(500L)
            }
        }
    }

    fun createProfile(
        displayName: String,
        avatarColorHex: Long,
        existingWorkspaceId: String?,
        existingRootPersonId: String?,
        newRootPersonName: String?,
        pin: String?,
        biometricEnabled: Boolean,
        avatarUri: Uri?
    ) {
        viewModelScope.launch {
            val savedAvatar = if (avatarUri != null) {
                repository.avatarStorage.saveAvatarFromUri(avatarUri)
            } else {
                null
            }
            val profile = repository.createProfile(
                displayName = displayName,
                avatarColorHex = avatarColorHex,
                existingWorkspaceId = existingWorkspaceId,
                existingRootPersonId = existingRootPersonId,
                newRootPersonName = newRootPersonName,
                pin = pin,
                biometricEnabled = biometricEnabled,
                privacyFlagSecure = false,
                avatarPath = savedAvatar
            )
            activateUnlockedProfile(profile)
            _events.tryEmit(UiEvent.ShowMessage("Profile '${profile.displayName}' ready."))
        }
    }

    fun updateProfileDetails(profile: UserProfile, newDisplayName: String, newColorHex: Long, newAvatarUri: Uri?) {
        viewModelScope.launch {
            val avatarPath = if (newAvatarUri != null) {
                repository.avatarStorage.saveAvatarFromUri(newAvatarUri) ?: profile.avatarPath
            } else {
                profile.avatarPath
            }
            repository.updateProfile(
                profile.copy(
                    displayName = newDisplayName.trim(),
                    avatarColorHex = newColorHex,
                    avatarPath = avatarPath
                )
            )
            if (newAvatarUri != null && avatarPath != null) {
                _uiState.update { state -> state.copy(thumbnails = state.thumbnails - avatarPath) }
                loadThumbnailsAsync(listOf(avatarPath))
            }
            _events.tryEmit(UiEvent.ShowMessage("Profile updated."))
        }
    }

    fun deleteProfile(profileId: String) {
        viewModelScope.launch {
            val wasActive = _uiState.value.activeProfileId == profileId
            repository.deleteProfile(profileId)
            if (wasActive) {
                repository.setActiveProfileId(null)
                activeWorkspaceIdFlow.value = null
                _uiState.update {
                    it.copy(
                        activeProfileId = null,
                        isProfileLocked = false,
                        selectedNodeId = null,
                        highlightedPath = null,
                        allNodes = emptyList(),
                        allEdges = emptyList(),
                        visibleNodes = emptyList(),
                        visibleEdges = emptyList()
                    )
                }
                _events.tryEmit(UiEvent.NavigateToProfiles)
            }
            _events.tryEmit(UiEvent.ShowMessage("Profile deleted."))
        }
    }

    fun setLayoutMode(mode: LayoutMode) {
        _uiState.update { it.copy(layoutMode = mode) }
        recomputeFilteredGraphAndLayout()
    }

    fun updateFilter(filter: GraphFilter) {
        _uiState.update { it.copy(filter = filter) }
        recomputeFilteredGraphAndLayout()
    }

    fun selectNode(nodeId: String?) {
        _uiState.update { it.copy(selectedNodeId = nodeId) }
        if (_uiState.value.filter.maxDepth != null) {
            recomputeFilteredGraphAndLayout()
        }
    }

    fun requestFitAll() {
        _uiState.update { it.copy(fitAllRequestToken = it.fitAllRequestToken + 1) }
    }

    fun requestCenterOnMe() {
        val rootId = _uiState.value.activeProfile?.rootPersonId
            ?: _uiState.value.visibleNodes.firstOrNull()?.id
            ?: return
        val nextToken = (_uiState.value.centerOnNodeRequest?.second ?: 0) + 1
        _uiState.update { it.copy(centerOnNodeRequest = rootId to nextToken, selectedNodeId = rootId) }
    }

    fun computeRelationToActiveUser(targetNodeId: String): PathResult? {
        val state = _uiState.value
        val rootId = state.activeProfile?.rootPersonId ?: return null
        return PathAndKinshipEngine.findShortestPath(
            nodes = state.allNodes,
            edges = state.allEdges,
            fromId = rootId,
            toId = targetNodeId,
            fromDisplayName = "Me"
        )
    }

    fun computePathBetween(fromId: String, toId: String): PathResult? {
        val state = _uiState.value
        val fromName = if (fromId == state.activeProfile?.rootPersonId) {
            "Me"
        } else {
            state.allNodes.firstOrNull { it.id == fromId }?.displayLabel ?: "Start"
        }
        return PathAndKinshipEngine.findShortestPath(
            nodes = state.allNodes,
            edges = state.allEdges,
            fromId = fromId,
            toId = toId,
            fromDisplayName = fromName
        )
    }

    fun highlightPathOnGraph(path: PathResult?) {
        _uiState.update { state ->
            val firstId = path?.nodeIds?.firstOrNull()
            state.copy(
                highlightedPath = path,
                fitAllRequestToken = state.fitAllRequestToken + 1,
                selectedNodeId = firstId ?: state.selectedNodeId
            )
        }
        if (path != null) {
            _events.tryEmit(UiEvent.NavigateToGraph(fitAll = true))
        }
    }

    fun clearHighlightedPath() {
        _uiState.update { it.copy(highlightedPath = null) }
    }

    fun savePersonNode(
        node: PersonNode,
        avatarUri: Uri?,
        removeAvatar: Boolean = false,
        setAsRoot: Boolean = false
    ) {
        viewModelScope.launch {
            val activeProfileId = _uiState.value.activeProfileId
            val oldPath = node.avatarPath
            val updatedAvatar = when {
                removeAvatar -> null
                avatarUri != null -> repository.avatarStorage.saveAvatarFromUri(avatarUri) ?: oldPath
                else -> oldPath
            }
            val finalNode = node.copy(avatarPath = updatedAvatar)
            repository.upsertPersonNode(
                node = finalNode,
                setAsRootForProfileId = if (setAsRoot) activeProfileId else null
            )
            if (oldPath != null && oldPath != updatedAvatar) {
                _uiState.update { state -> state.copy(thumbnails = state.thumbnails - oldPath) }
            }
            if (updatedAvatar != null && avatarUri != null) {
                _uiState.update { state -> state.copy(thumbnails = state.thumbnails - updatedAvatar) }
                loadThumbnailsAsync(listOf(updatedAvatar))
            }
            _uiState.update { it.copy(selectedNodeId = finalNode.id) }
            _events.tryEmit(UiEvent.ShowMessage("Saved ${finalNode.fullName}."))
        }
    }

    fun deletePersonNode(personId: String) {
        viewModelScope.launch {
            val oldAvatar = _uiState.value.allNodes.firstOrNull { it.id == personId }?.avatarPath
            repository.deletePersonNode(personId)
            _uiState.update { state ->
                state.copy(
                    selectedNodeId = if (state.selectedNodeId == personId) null else state.selectedNodeId,
                    thumbnails = if (oldAvatar != null) state.thumbnails - oldAvatar else state.thumbnails
                )
            }
            _events.tryEmit(UiEvent.ShowMessage("Person deleted."))
        }
    }

    fun setAsMyRootNode(personId: String) {
        val profileId = _uiState.value.activeProfileId ?: return
        viewModelScope.launch {
            repository.setProfileRootPerson(profileId, personId)
            _events.tryEmit(UiEvent.ShowMessage("Perspective updated."))
        }
    }

    suspend fun addRelationEdge(edge: RelationEdge): ValidationResult {
        knownHighKeysBeforeAction = _uiState.value.predictedRelations
            .filter { it.confidence == PredictionConfidence.HIGH }
            .mapTo(mutableSetOf()) { it.canonicalKey }
        promptOnNextPredictionPass = true
        val result = repository.addRelationEdge(edge)
        if (result is ValidationResult.Valid) {
            _events.tryEmit(UiEvent.ShowMessage("Relation added."))
        } else {
            promptOnNextPredictionPass = false
        }
        return result
    }

    suspend fun addPersonAndLink(
        newPerson: PersonNode,
        anchorPersonId: String,
        relationType: RelationType,
        anchorIsSource: Boolean,
        customForwardLabel: String,
        customInverseLabel: String,
        contextNote: String
    ): ValidationResult {
        knownHighKeysBeforeAction = _uiState.value.predictedRelations
            .filter { it.confidence == PredictionConfidence.HIGH }
            .mapTo(mutableSetOf()) { it.canonicalKey }
        promptOnNextPredictionPass = true
        val result = repository.addPersonAndLink(
            newPerson = newPerson,
            anchorPersonId = anchorPersonId,
            relationType = relationType,
            anchorIsSource = anchorIsSource,
            customForwardLabel = customForwardLabel,
            customInverseLabel = customInverseLabel,
            contextNote = contextNote
        )
        if (result is ValidationResult.Valid) {
            _events.tryEmit(UiEvent.ShowMessage("Added ${newPerson.fullName} and linked."))
        } else {
            promptOnNextPredictionPass = false
        }
        return result
    }

    fun deleteRelationEdge(edgeId: String) {
        viewModelScope.launch {
            repository.deleteRelationEdge(edgeId)
            _events.tryEmit(UiEvent.ShowMessage("Relation removed."))
        }
    }

    fun mergeNodes(keepId: String, absorbId: String) {
        val workspaceId = _uiState.value.activeProfile?.workspaceId ?: return
        viewModelScope.launch {
            val plan = repository.mergeNodes(workspaceId, keepId, absorbId)
            if (plan != null) {
                _uiState.update { state ->
                    state.copy(
                        selectedNodeId = keepId,
                        lastNodeMergeSummary = plan
                    )
                }
                _events.tryEmit(
                    UiEvent.ShowMessage("Merged into ${plan.mergedNode.fullName}.")
                )
            }
        }
    }

    fun clearNodeMergeSummary() {
        _uiState.update { it.copy(lastNodeMergeSummary = null) }
    }

    fun updateExportConfig(config: ExportConfig) {
        _uiState.update { it.copy(exportConfig = config) }
    }

    fun suggestedExportFileName(): String {
        val state = _uiState.value
        val base = if (state.exportConfig.branchRootId != null) {
            val nodeName = state.allNodes.firstOrNull { it.id == state.exportConfig.branchRootId }?.fullName ?: "branch"
            "${nodeName}-branch"
        } else {
            state.activeWorkspace?.name ?: "relgraph-workspace"
        }
        return MergeAndTransferEngine.sanitizeExportFileName(base)
    }

    fun exportToUri(uri: Uri) {
        val state = _uiState.value
        val profile = state.activeProfile ?: return
        val workspaceName = state.activeWorkspace?.name ?: "RelGraph Workspace"
        val cfg = state.exportConfig
        if (cfg.encrypt && cfg.password.isBlank()) {
            _events.tryEmit(UiEvent.ShowMessage("Please enter a password before encrypting."))
            return
        }
        viewModelScope.launch {
            val result = repository.exportWorkspaceToUri(
                uri = uri,
                profileId = profile.id,
                workspaceId = profile.workspaceId,
                workspaceName = workspaceName,
                rootPersonId = profile.rootPersonId,
                branchRootId = cfg.branchRootId,
                branchMaxDepth = if (cfg.branchRootId != null) cfg.branchMaxDepth else null,
                password = if (cfg.encrypt) cfg.password else null
            )
            result.onSuccess { payload ->
                _events.tryEmit(
                    UiEvent.ShowMessage("Exported ${payload.nodes.size} people and ${payload.edges.size} relations.")
                )
            }.onFailure { err ->
                _events.tryEmit(
                    UiEvent.ShowMessage("Export failed: ${err.message ?: "unknown error"}")
                )
            }
        }
    }

    fun handleImportFilePicked(uri: Uri) {
        val workspaceId = _uiState.value.activeProfile?.workspaceId ?: return
        _uiState.update {
            it.copy(
                importState = ImportUiState(isBusy = true)
            )
        }
        viewModelScope.launch {
            val envResult = repository.readImportEnvelope(uri)
            envResult.onFailure { err ->
                _uiState.update {
                    it.copy(
                        importState = ImportUiState(
                            errorMessage = err.message ?: "Unable to read selected file."
                        )
                    )
                }
            }.onSuccess { envelope ->
                if (envelope.encrypted) {
                    _uiState.update {
                        it.copy(
                            importState = ImportUiState(
                                envelope = envelope,
                                awaitingPassword = true
                            )
                        )
                    }
                } else {
                    buildPreviewForEnvelope(workspaceId, envelope, password = null)
                }
            }
        }
    }

    fun submitImportPassword(password: String) {
        val workspaceId = _uiState.value.activeProfile?.workspaceId ?: return
        val envelope = _uiState.value.importState.envelope ?: return
        if (password.isEmpty()) {
            _uiState.update {
                it.copy(
                    importState = it.importState.copy(passwordError = "Password cannot be empty.")
                )
            }
            return
        }
        _uiState.update {
            it.copy(importState = it.importState.copy(isBusy = true, passwordError = null))
        }
        viewModelScope.launch {
            buildPreviewForEnvelope(workspaceId, envelope, password)
        }
    }

    private suspend fun buildPreviewForEnvelope(
        workspaceId: String,
        envelope: TransferEnvelope,
        password: String?
    ) {
        val previewResult = repository.buildImportPreview(workspaceId, envelope, password)
        previewResult.onFailure { err ->
            if (envelope.encrypted) {
                _uiState.update {
                    it.copy(
                        importState = ImportUiState(
                            envelope = envelope,
                            awaitingPassword = true,
                            passwordError = err.message ?: "Decryption failed."
                        )
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        importState = ImportUiState(
                            errorMessage = err.message ?: "Failed to parse import file."
                        )
                    )
                }
            }
        }.onSuccess { preview ->
            val defaultResolutions = preview.conflicts.associate {
                it.incomingNode.id to ConflictResolution.MERGE_EXISTING
            }
            _uiState.update {
                it.copy(
                    importState = ImportUiState(
                        envelope = envelope,
                        previewPlan = preview,
                        resolutions = defaultResolutions
                    )
                )
            }
        }
    }

    fun setConflictResolution(incomingNodeId: String, resolution: ConflictResolution) {
        _uiState.update { state ->
            state.copy(
                importState = state.importState.copy(
                    resolutions = state.importState.resolutions + (incomingNodeId to resolution)
                )
            )
        }
    }

    fun commitPendingImport() {
        val state = _uiState.value
        val workspaceId = state.activeProfile?.workspaceId ?: return
        val preview = state.importState.previewPlan ?: return
        _uiState.update {
            it.copy(importState = it.importState.copy(isBusy = true))
        }
        viewModelScope.launch {
            val summary = repository.commitImport(
                profileId = state.activeProfile?.id,
                workspaceId = workspaceId,
                preview = preview,
                resolutions = state.importState.resolutions
            )
            _uiState.update {
                it.copy(
                    importState = ImportUiState(lastSummary = summary),
                    fitAllRequestToken = it.fitAllRequestToken + 1
                )
            }
        }
    }

    fun dismissImportState() {
        _uiState.update { it.copy(importState = ImportUiState()) }
    }

    // Settings
    fun togglePrivacyFlagSecure(enabled: Boolean) {
        val profileId = _uiState.value.activeProfileId ?: return
        viewModelScope.launch {
            repository.updateProfilePrivacyFlagSecure(profileId, enabled)
            _events.tryEmit(
                UiEvent.ShowMessage(if (enabled) "Screen privacy enabled." else "Screen privacy disabled.")
            )
        }
    }

    fun updateProfilePin(newPin: String?, biometricEnabled: Boolean) {
        val profileId = _uiState.value.activeProfileId ?: return
        viewModelScope.launch {
            repository.updateProfilePin(profileId, newPin, biometricEnabled)
            _events.tryEmit(
                UiEvent.ShowMessage(if (newPin.isNullOrBlank()) "PIN lock removed." else "PIN lock updated.")
            )
        }
    }

    fun toggleBiometric(enabled: Boolean) {
        val profileId = _uiState.value.activeProfileId ?: return
        viewModelScope.launch {
            repository.updateProfileBiometric(profileId, enabled)
        }
    }

    fun addCircleTag(tag: String) {
        val clean = tag.trim()
        if (clean.isEmpty()) return
        val updated = (_uiState.value.availableCircleTags + clean).distinctBy { it.lowercase() }
        repository.saveCustomCircleTags(updated)
        _uiState.update { it.copy(availableCircleTags = updated) }
    }

    fun removeCircleTag(tag: String) {
        val updated = _uiState.value.availableCircleTags.filterNot { it.equals(tag, ignoreCase = true) }
        val finalTags = if (updated.isEmpty()) DEFAULT_CIRCLE_TAGS else updated
        repository.saveCustomCircleTags(finalTags)
        _uiState.update { it.copy(availableCircleTags = finalTags) }
    }

    fun isAvatarAvailable(path: String?): Boolean {
        return !path.isNullOrBlank() && _uiState.value.thumbnails.containsKey(path)
    }

    fun clearAllEventsHelper(message: String) {
        _events.tryEmit(UiEvent.ShowMessage(message))
    }

    // --- Relation Types Catalog & Recents ---
    fun recordRecentRelation(relationTypeId: String) {
        val profileId = _uiState.value.activeProfileId ?: return
        val updated = repository.recordRecentRelationId(profileId, relationTypeId)
        _uiState.update { it.copy(recentRelationIds = updated) }
    }

    fun saveCustomRelationType(
        forwardLabel: String,
        inverseLabel: String,
        category: String,
        isSymmetric: Boolean
    ): RelationTypeItem {
        val fwd = forwardLabel.trim()
        val inv = if (isSymmetric) fwd else inverseLabel.trim().ifBlank { fwd }
        val item = RelationTypeItem(
            id = "custom_${java.util.UUID.randomUUID()}",
            forwardLabel = fwd,
            inverseLabel = inv,
            category = category.trim().ifBlank { "Custom" },
            isSymmetric = isSymmetric,
            baseType = RelationType.CUSTOM,
            isBuiltIn = false
        )
        val allTypes = repository.saveCustomRelationType(item)
        _uiState.update { it.copy(allRelationTypes = allTypes) }
        recordRecentRelation(item.id)
        return item
    }

    fun deleteCustomRelationType(id: String) {
        val allTypes = repository.deleteCustomRelationType(id)
        _uiState.update { it.copy(allRelationTypes = allTypes) }
    }

    // --- Predictions & Ghost Edges ---
    fun toggleShowGhostPredictions(enabled: Boolean) {
        _uiState.update { it.copy(showGhostPredictions = enabled) }
    }

    fun toggleAutoAcceptHighInferred(enabled: Boolean) {
        val profileId = _uiState.value.activeProfileId ?: return
        repository.setAutoAcceptHighInferred(profileId, enabled)
        _uiState.update { it.copy(autoAcceptHighInferred = enabled) }
        if (enabled) {
            recomputePredictionsAsync()
        }
    }

    fun openPredictionsSheet() {
        _uiState.update { it.copy(showPredictionsSheet = true) }
    }

    fun dismissPredictionsSheet() {
        _uiState.update { it.copy(showPredictionsSheet = false) }
    }

    fun toggleLowPowerGraphMode(enabled: Boolean) {
        repository.setLowPowerGraphMode(enabled)
        _uiState.update { it.copy(lowPowerGraphMode = enabled) }
    }

    fun acceptPrediction(prediction: PredictedRelation, overrideEdge: RelationEdge? = null) {
        val workspaceId = _uiState.value.activeProfile?.workspaceId ?: return
        if (_uiState.value.isActionBusy) return
        _uiState.update { it.copy(isActionBusy = true) }
        viewModelScope.launch {
            try {
                val overrides = if (overrideEdge != null) mapOf(prediction.canonicalKey to overrideEdge) else emptyMap()
                val added = repository.acceptPredictions(workspaceId, listOf(prediction), overrides)
                if (added > 0) {
                    _events.tryEmit(UiEvent.ShowMessage("Accepted predicted relation."))
                } else {
                    _events.tryEmit(UiEvent.ShowMessage("Relation already exists or would create a cycle."))
                }
            } finally {
                _uiState.update { it.copy(isActionBusy = false) }
            }
        }
    }

    fun acceptAllHighPredictions() {
        val workspaceId = _uiState.value.activeProfile?.workspaceId ?: return
        if (_uiState.value.isActionBusy) return
        val highs = _uiState.value.predictedRelations.filter { it.confidence == PredictionConfidence.HIGH }
        if (highs.isEmpty()) return
        _uiState.update { it.copy(isActionBusy = true) }
        viewModelScope.launch {
            try {
                val added = repository.acceptPredictions(workspaceId, highs)
                _events.tryEmit(UiEvent.ShowMessage("Accepted $added high-confidence relation(s)."))
            } finally {
                _uiState.update { it.copy(isActionBusy = false) }
            }
        }
    }

    fun dismissPrediction(prediction: PredictedRelation) {
        val profileId = _uiState.value.activeProfileId ?: return
        if (_uiState.value.isActionBusy) return
        _uiState.update { it.copy(isActionBusy = true) }
        viewModelScope.launch {
            try {
                repository.dismissPrediction(profileId, prediction.canonicalKey)
                _events.tryEmit(UiEvent.ShowMessage("Prediction dismissed."))
            } finally {
                _uiState.update { it.copy(isActionBusy = false) }
            }
        }
    }

    // --- Family Builder Batches & Undo (double-tap guarded) ---
    fun commitFamilyBatch(preview: FamilyPlanPreview) {
        val profile = _uiState.value.activeProfile ?: return
        if (_uiState.value.isActionBusy) return
        _uiState.update { it.copy(isActionBusy = true) }
        knownHighKeysBeforeAction = _uiState.value.predictedRelations
            .filter { it.confidence == PredictionConfidence.HIGH }
            .mapTo(mutableSetOf()) { it.canonicalKey }
        promptOnNextPredictionPass = true
        viewModelScope.launch {
            try {
                val batch = repository.commitFamilyBatch(profile.id, profile.workspaceId, preview)
                _events.tryEmit(
                    UiEvent.ShowUndoBatch(
                        message = "Saved ${batch.label} (${batch.createdNodeIds.size} people, ${batch.createdEdgeIds.size} links)",
                        batchId = batch.batchId
                    )
                )
                _events.tryEmit(UiEvent.NavigateToGraph(fitAll = true))
            } finally {
                _uiState.update { it.copy(isActionBusy = false) }
            }
        }
    }

    fun undoBatch(batchId: String) {
        if (_uiState.value.isActionBusy) return
        _uiState.update { it.copy(isActionBusy = true) }
        viewModelScope.launch {
            try {
                val removed = repository.undoBatch(batchId)
                if (removed != null) {
                    _events.tryEmit(
                        UiEvent.ShowMessage("Undid batch (removed ${removed.first} people, ${removed.second} links).")
                    )
                }
            } finally {
                _uiState.update { it.copy(isActionBusy = false) }
            }
        }
    }

    fun prepareFamilyQuickAction(anchor: PersonNode, action: FamilyQuickAction) {
        val state = _uiState.value
        val nodeMap = state.allNodes.associateBy { it.id }

        // Gather known parents, spouses, siblings of anchor using semantic normalization
        val knownParentIds = mutableSetOf<String>()
        val knownSpouseIds = mutableSetOf<String>()
        val knownSiblingIds = mutableSetOf<String>()
        for (edge in state.allEdges) {
            val norm = RelationInferenceEngine.normalizeEdge(edge) ?: continue
            when (norm.role) {
                SemanticRole.PARENT -> if (norm.toId == anchor.id) knownParentIds.add(norm.fromId)
                SemanticRole.SPOUSE, SemanticRole.PARTNER -> {
                    if (norm.fromId == anchor.id) knownSpouseIds.add(norm.toId)
                    else if (norm.toId == anchor.id) knownSpouseIds.add(norm.fromId)
                }
                SemanticRole.FULL_SIBLING -> {
                    if (norm.fromId == anchor.id) knownSiblingIds.add(norm.toId)
                    else if (norm.toId == anchor.id) knownSiblingIds.add(norm.fromId)
                }
                else -> Unit
            }
        }

        val draft = when (action) {
            FamilyQuickAction.ADD_PARENTS -> FamilyDraft(
                parents = knownParentIds.mapNotNull { id ->
                    nodeMap[id]?.let { MemberDraft(it.id, it.fullName, it.gender) }
                }.ifEmpty { listOf(MemberDraft(), MemberDraft()) },
                parentRelation = ParentRelationType.SPOUSE,
                children = listOf(ChildDraft(anchor.id, anchor.fullName, anchor.gender, ParentLinkMode.BOTH))
            )

            FamilyQuickAction.ADD_SPOUSE_AND_KIDS -> {
                val spouseMember = knownSpouseIds.firstOrNull()?.let { id ->
                    nodeMap[id]?.let { MemberDraft(it.id, it.fullName, it.gender) }
                } ?: MemberDraft()
                FamilyDraft(
                    parents = listOf(MemberDraft(anchor.id, anchor.fullName, anchor.gender), spouseMember),
                    parentRelation = ParentRelationType.SPOUSE,
                    children = listOf(ChildDraft())
                )
            }

            FamilyQuickAction.ADD_SIBLING -> FamilyDraft(
                parents = knownParentIds.mapNotNull { id ->
                    nodeMap[id]?.let { MemberDraft(it.id, it.fullName, it.gender) }
                },
                parentRelation = ParentRelationType.SPOUSE,
                children = listOf(
                    ChildDraft(anchor.id, anchor.fullName, anchor.gender, ParentLinkMode.BOTH)
                ) + knownSiblingIds.mapNotNull { id ->
                    nodeMap[id]?.let { ChildDraft(it.id, it.fullName, it.gender, ParentLinkMode.BOTH) }
                } + listOf(ChildDraft())
            )
        }
        _uiState.update { it.copy(familyWizardSeedDraft = draft) }
    }

    fun clearFamilyWizardSeedDraft() {
        _uiState.update { it.copy(familyWizardSeedDraft = null) }
    }
}

class RelGraphViewModelFactory(
    private val repository: RelGraphRepository
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(RelGraphViewModel::class.java)) {
            return RelGraphViewModel(repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
