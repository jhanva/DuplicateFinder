package com.duplicatefinder.presentation.screens.duplicates

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.duplicatefinder.R
import com.duplicatefinder.domain.model.DuplicateGroup
import com.duplicatefinder.domain.model.MatchType
import com.duplicatefinder.domain.model.QualityHint
import com.duplicatefinder.presentation.components.DuplicateGroupCard
import com.duplicatefinder.presentation.components.NO_BREAK_SPACE
import com.duplicatefinder.presentation.components.ScanProgressIndicator
import com.duplicatefinder.util.extension.formatFileSize
import kotlinx.coroutines.flow.Flow

/** Stateless presentation of the duplicates screen: top bar, list and selection bar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DuplicatesContent(
    uiState: DuplicatesUiState,
    qualityHintsFor: (DuplicateGroup) -> Flow<Map<Long, QualityHint>>,
    onToggleImage: (Long) -> Unit,
    onSelectAll: () -> Unit,
    onDeselectAll: () -> Unit,
    onFilter: () -> Unit,
    onRefresh: () -> Unit,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Short (landscape) screens give the bars' spare height to the list.
    val isShort = LocalConfiguration.current.screenHeightDp < SHORT_SCREEN_DP

    Scaffold(
        modifier = modifier,
        topBar = {
            DuplicatesTopBar(
                hasSelection = uiState.hasSelection,
                isCompact = isShort,
                onDeselectAll = onDeselectAll,
                onSelectAll = onSelectAll,
                onFilter = onFilter,
                onRefresh = onRefresh
            )
        },
        bottomBar = {
            if (uiState.hasSelection) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    // Wraps instead of using a fixed-height bar so large fonts are not cut.
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = if (isShort) 0.dp else 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = pluralStringResource(
                                R.plurals.duplicates_selected,
                                uiState.selectedCount,
                                uiState.selectedCount
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )

                        Button(
                            onClick = onDeleteClick,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error
                            ),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.duplicates_delete_selected),
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                    }
                }
            }
        }
    ) { paddingValues ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            // A thumbnail never exceeds the list viewport, so it can always be seen whole.
            val maxThumbnailHeight = (maxHeight - THUMBNAIL_MARGIN).coerceAtLeast(48.dp)
            when {
                uiState.isLoading || uiState.isDeleting -> {
                    val progress = uiState.scanProgress
                    if (progress != null) {
                        ScanProgressIndicator(
                            progress = progress,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    } else {
                        CircularProgressIndicator(
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                }

                uiState.isEmpty -> {
                    val emptyTitle = when {
                        uiState.requiresFolderSelection ->
                            stringResource(R.string.scan_select_folders_required)
                        uiState.error != null ->
                            stringResource(R.string.error_generic)
                        else ->
                            stringResource(R.string.duplicates_empty)
                    }
                    val emptySubtitle = when {
                        uiState.requiresFolderSelection ->
                            stringResource(R.string.duplicates_select_folders)
                        uiState.error != null ->
                            uiState.error ?: ""
                        else ->
                            stringResource(R.string.duplicates_scan_prompt)
                    }
                    EmptyState(
                        title = emptyTitle,
                        subtitle = emptySubtitle,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                else -> {
                    val listState = rememberLazyListState()

                    // The savings header scrolls with the list so that it never takes the
                    // room of the groups on short screens with large fonts.
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag(DUPLICATES_LIST_TAG),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (uiState.totalPotentialSavings > 0) {
                            item(key = SAVINGS_HEADER_KEY) {
                                SavingsHeader(
                                    groupCount = uiState.filteredGroups.size,
                                    potentialSavings = uiState.totalPotentialSavings
                                )
                            }
                        }

                        items(
                            items = uiState.filteredGroups,
                            key = { it.id }
                        ) { group ->
                            // Composed is not visible: the list also composes items ahead.
                            val isVisible by remember(group.id) {
                                derivedStateOf {
                                    listState.layoutInfo.visibleItemsInfo.any { it.key == group.id }
                                }
                            }
                            DuplicateGroupCard(
                                group = group,
                                selectedImages = uiState.selectedImages,
                                onImageClick = onToggleImage,
                                onGroupClick = {},
                                modifier = Modifier.testTag(duplicateCardTag(group.id)),
                                maxThumbnailHeight = maxThumbnailHeight,
                                qualityHints = rememberQualityHints(group, isVisible, qualityHintsFor)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SavingsHeader(groupCount: Int, potentialSavings: Long) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = pluralStringResource(R.plurals.duplicates_groups, groupCount, groupCount),
            style = MaterialTheme.typography.bodyMedium
        )

        Text(
            text = stringResource(
                R.string.duplicates_potential_savings,
                potentialSavings.formatFileSize().replace(' ', NO_BREAK_SPACE)
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

private const val SAVINGS_HEADER_KEY = "savings-header"
private const val SHORT_SCREEN_DP = 480
private val THUMBNAIL_MARGIN = 16.dp

internal const val DUPLICATES_LIST_TAG = "duplicates-list"
internal fun duplicateCardTag(groupId: String) = "card-$groupId"

/**
 * Hints of [group], analysed only while it is visible and the screen is started. They are
 * kept across scrolling pauses and selection changes, and dropped when the group changes.
 */
@Composable
private fun rememberQualityHints(
    group: DuplicateGroup,
    isVisible: Boolean,
    qualityHintsFor: (DuplicateGroup) -> Flow<Map<Long, QualityHint>>
): Map<Long, QualityHint> {
    val hints = remember(group) { mutableStateOf(emptyMap<Long, QualityHint>()) }
    if (group.matchType != MatchType.EXACT && isVisible) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val currentHintsFor by rememberUpdatedState(qualityHintsFor)
        LaunchedEffect(group, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                currentHintsFor(group).collect { hints.value = it }
            }
        }
    }
    return hints.value
}

@Composable
private fun EmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Default.PhotoLibrary,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
            modifier = Modifier.size(80.dp)
        )

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}
