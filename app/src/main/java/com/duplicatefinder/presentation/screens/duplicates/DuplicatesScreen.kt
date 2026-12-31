package com.duplicatefinder.presentation.screens.duplicates

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.duplicatefinder.presentation.components.ConfirmDeleteDialog
import com.duplicatefinder.presentation.components.FilterBottomSheet
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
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

    DuplicatesContent(
        uiState = uiState,
        qualityHintsFor = viewModel::qualityHintsFor,
        onToggleImage = { viewModel.toggleImageSelection(it) },
        onSelectAll = { viewModel.selectAllDuplicates() },
        onDeselectAll = { viewModel.deselectAll() },
        onFilter = {
            viewModel.showFilterSheet()
            scope.launch { sheetState.show() }
        },
        onRefresh = { viewModel.refresh() },
        onDeleteClick = { viewModel.showDeleteDialog() }
    )
}
