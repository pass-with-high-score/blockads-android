package app.pwhs.blockads.ui.settings.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Https
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.data.entities.BackupCategory
import app.pwhs.blockads.ui.component.AppModalBottomSheet

enum class BackupSheetMode { EXPORT, IMPORT }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupCategoryBottomSheet(
    mode: BackupSheetMode,
    availableCategories: Set<BackupCategory> = BackupCategory.entries.toSet(),
    onDismiss: () -> Unit,
    onConfirm: (Set<BackupCategory>) -> Unit
) {
    val orderedCategories = remember(availableCategories) {
        BackupCategory.entries.filter { it in availableCategories }
    }
    var selected by remember(availableCategories) { mutableStateOf(availableCategories) }
    val allSelected = selected.size == orderedCategories.size && orderedCategories.isNotEmpty()

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(
                        if (mode == BackupSheetMode.EXPORT) R.string.backup_export_sheet_title
                        else R.string.backup_import_sheet_title
                    ),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                TextButton(
                    onClick = {
                        selected = if (allSelected) emptySet() else orderedCategories.toSet()
                    }
                ) {
                    Text(
                        text = stringResource(
                            if (allSelected) R.string.backup_deselect_all else R.string.backup_select_all
                        )
                    )
                }
            }
            Text(
                text = stringResource(
                    if (mode == BackupSheetMode.EXPORT) R.string.backup_export_sheet_subtitle
                    else R.string.backup_import_sheet_subtitle
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                orderedCategories.forEach { category ->
                    val isChecked = category in selected
                    BackupCategoryRow(
                        category = category,
                        checked = isChecked,
                        onToggle = {
                            selected = if (isChecked) selected - category else selected + category
                        }
                    )
                }

                if (mode == BackupSheetMode.IMPORT) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                    ) {
                        Text(
                            text = stringResource(R.string.backup_import_prereq_note),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = { onConfirm(selected) },
                enabled = selected.isNotEmpty(),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text(
                    text = stringResource(
                        if (mode == BackupSheetMode.EXPORT) R.string.backup_action_export
                        else R.string.backup_action_import,
                        selected.size
                    ),
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun BackupCategoryRow(
    category: BackupCategory,
    checked: Boolean,
    onToggle: () -> Unit
) {
    val (icon, titleRes, descRes) = categoryMeta(category)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (checked) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(titleRes),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(descRes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Checkbox(
                checked = checked,
                onCheckedChange = { onToggle() },
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

private fun categoryMeta(category: BackupCategory): Triple<ImageVector, Int, Int> = when (category) {
    BackupCategory.RULES_AND_FILTERS -> Triple(
        Icons.Default.FilterList,
        R.string.backup_cat_rules_title,
        R.string.backup_cat_rules_desc
    )
    BackupCategory.DNS -> Triple(
        Icons.Default.Dns,
        R.string.backup_cat_dns_title,
        R.string.backup_cat_dns_desc
    )
    BackupCategory.SNI_PROXY -> Triple(
        Icons.AutoMirrored.Filled.AltRoute,
        R.string.backup_cat_sni_title,
        R.string.backup_cat_sni_desc
    )
    BackupCategory.HTTPS_FILTERING -> Triple(
        Icons.Default.Https,
        R.string.backup_cat_https_title,
        R.string.backup_cat_https_desc
    )
    BackupCategory.FIREWALL -> Triple(
        Icons.Default.LocalFireDepartment,
        R.string.backup_cat_firewall_title,
        R.string.backup_cat_firewall_desc
    )
    BackupCategory.TRUSTED_NETWORKS -> Triple(
        Icons.Default.Wifi,
        R.string.backup_cat_trusted_title,
        R.string.backup_cat_trusted_desc
    )
    BackupCategory.ROUTING_AND_PROXY -> Triple(
        Icons.Default.VpnKey,
        R.string.backup_cat_routing_title,
        R.string.backup_cat_routing_desc
    )
    BackupCategory.APPEARANCE_AND_APP -> Triple(
        Icons.Default.Palette,
        R.string.backup_cat_appearance_title,
        R.string.backup_cat_appearance_desc
    )
}
