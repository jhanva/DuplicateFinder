package com.duplicatefinder.presentation.screens.duplicates

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.duplicatefinder.R
import com.duplicatefinder.presentation.components.ConfirmDeleteDialog
import com.duplicatefinder.presentation.components.DuplicateGroupCard
import com.duplicatefinder.presentation.components.FilterBottomSheet
import com.duplicatefinder.presentation.components.ScanProgressIndicator
import com.duplicatefinder.util.extension.formatFileSize
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DuplicatesScreen(
    viewModel: DuplicatesViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val sheetState = rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    val deletePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onDeleteConfirmationResult(result.resultCode == Activity.RESULT_OK)
    }

    uiState.pendingDeleteIntentSender?.let { intentSender ->
        LaunchedEffect(intentSender) {
            deletePermissionLauncher.launch(
                IntentSenderRequest.Builder(intentSender).build()
            )
        }
    }

    if (uiState.showFilterSheet) {
        FilterBottomSheet(
            sheetState = sheetState,
            currentFilter = uiState.filterCriteria,
            onApply = { viewModel.applyFilter(it) },
            onReset = { viewModel.resetFilter() },
            onDismiss = { viewModel.hideFilterSheet() }
        )
    }

    if (uiState.showDeleteDialog) {
        ConfirmDeleteDialog(
            count = uiState.selectedCount,
            isPermanent = false,
            onConfirm = { viewModel.deleteSelectedImages() },
            onDismiss = { viewModel.hideDeleteDialog() }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.duplicates_title)) },
                actions = {
                    if (uiState.hasSelection) {
                        IconButton(onClick = { viewModel.deselectAll() }) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = stringResource(R.string.duplicates_deselect_all)
                            )
                        }
                    }

                    IconButton(onClick = { viewModel.selectAllDuplicates() }) {
                        Icon(
                            imageVector = Icons.Default.SelectAll,
                            contentDescription = stringResource(R.string.duplicates_select_all)
                        )
                    }

                    IconButton(onClick = {
                        viewModel.showFilterSheet()
                        scope.launch { sheetState.show() }
                    }) {
                        Icon(
                            imageVector = Icons.Default.FilterList,
                            contentDescription = stringResource(R.string.filter_title)
                        )
                    }

                    IconButton(onClick = { viewModel.refresh() }) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.duplicates_refresh)
                        )
                    }
                }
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
                            .padding(horizontal = 16.dp, vertical = 8.dp),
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
                            onClick = { viewModel.showDeleteDialog() },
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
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
                    Column {
                        if (uiState.totalPotentialSavings > 0) {
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = pluralStringResource(
                                        R.plurals.duplicates_groups,
                                        uiState.filteredGroups.size,
                                        uiState.filteredGroups.size
                                    ),
                                    style = MaterialTheme.typography.bodyMedium
                                )

                                Text(
                                    text = stringResource(
                                        R.string.duplicates_potential_savings,
                                        uiState.totalPotentialSavings.formatFileSize()
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        LazyColumn(
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(
                                items = uiState.filteredGroups,
                                key = { it.id }
                            ) { group ->
                                DuplicateGroupCard(
                                    group = group,
                                    selectedImages = uiState.selectedImages,
                                    onImageClick = { imageId ->
                                        viewModel.toggleImageSelection(imageId)
                                    },
                                    onGroupClick = {
                                        // Could navigate to detail view
                                    },
                                    // The coordinator supplies real hints at integration.
                                    qualityHints = emptyMap()
                                )
                            }
                        }
                    }
                }
            }
        }
    }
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
