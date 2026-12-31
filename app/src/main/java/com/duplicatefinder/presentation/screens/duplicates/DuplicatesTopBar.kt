package com.duplicatefinder.presentation.screens.duplicates

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.duplicatefinder.R

private class BarAction(val icon: ImageVector, val labelRes: Int, val onClick: () -> Unit)

/** Actions that do not fit beside the whole title move to an overflow menu, last ones first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DuplicatesTopBar(
    hasSelection: Boolean,
    isCompact: Boolean,
    onDeselectAll: () -> Unit,
    onSelectAll: () -> Unit,
    onFilter: () -> Unit,
    onRefresh: () -> Unit
) {
    val actions = listOfNotNull(
        BarAction(Icons.Default.CheckCircle, R.string.duplicates_deselect_all, onDeselectAll)
            .takeIf { hasSelection },
        BarAction(Icons.Default.SelectAll, R.string.duplicates_select_all, onSelectAll),
        BarAction(Icons.Default.FilterList, R.string.filter_title, onFilter),
        BarAction(Icons.Default.Refresh, R.string.duplicates_refresh, onRefresh)
    )
    val title = stringResource(R.string.duplicates_title)
    // Same style TopAppBar applies to its title.
    val titleStyle = MaterialTheme.typography.titleLarge
    val titleWidthPx = rememberTextMeasurer().measure(title, titleStyle).size.width
    val titleWidthDp = with(LocalDensity.current) { titleWidthPx.toDp().value }

    BoxWithConstraints {
        val visible = visibleActionCount(maxWidth.value, titleWidthDp, actions.size)
        TopAppBar(
            expandedHeight = if (isCompact) 48.dp else TopAppBarDefaults.TopAppBarExpandedHeight,
            title = {
                // Shrinks only if the title does not fit even with every action in the menu.
                Text(
                    text = title,
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(
                        minFontSize = 12.sp,
                        maxFontSize = titleStyle.fontSize
                    )
                )
            },
            actions = {
                actions.take(visible).forEach { action ->
                    IconButton(onClick = action.onClick) {
                        Icon(
                            imageVector = action.icon,
                            contentDescription = stringResource(action.labelRes)
                        )
                    }
                }
                if (visible < actions.size) {
                    OverflowMenu(actions.drop(visible))
                }
            }
        )
    }
}

@Composable
private fun OverflowMenu(actions: List<BarAction>) {
    var expanded by remember { mutableStateOf(false) }

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.duplicates_more_actions)
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            actions.forEach { action ->
                DropdownMenuItem(
                    text = { Text(stringResource(action.labelRes)) },
                    leadingIcon = { Icon(imageVector = action.icon, contentDescription = null) },
                    onClick = {
                        expanded = false
                        action.onClick()
                    }
                )
            }
        }
    }
}

/** Icon buttons that fit beside the title; when not all do, one slot is left for the menu. */
internal fun visibleActionCount(barWidthDp: Float, titleWidthDp: Float, actionCount: Int): Int {
    val slots = ((barWidthDp - titleWidthDp - BAR_PADDING_DP) / ACTION_DP).toInt()
    return if (slots >= actionCount) actionCount else (slots - 1).coerceAtLeast(0)
}

private const val ACTION_DP = 48f
private const val BAR_PADDING_DP = 28f
