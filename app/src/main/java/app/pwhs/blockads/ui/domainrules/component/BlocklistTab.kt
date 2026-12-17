package app.pwhs.blockads.ui.domainrules.component

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.theme.DangerRed
import app.pwhs.blockads.utils.ParsedFilterRule

@Composable
fun BlocklistTab(
    rules: List<ParsedFilterRule>,
    appLabelMap: Map<String, String> = emptyMap(),
    selectedIds: Set<String> = emptySet(),
    isManageMode: Boolean = false,
    onEnterManageWithItem: (String) -> Unit = {},
    onToggleSelect: (String) -> Unit = {},
    onReorder: (List<ParsedFilterRule>) -> Unit = {},
    onToggle: (ParsedFilterRule) -> Unit = {},
    onRemove: (ParsedFilterRule) -> Unit,
    onEdit: (ParsedFilterRule) -> Unit = {}
) {
    DomainRuleListTab(
        rules = rules,
        emptyMessage = stringResource(R.string.blocklist_domains_empty),
        countSuffix = stringResource(R.string.add_blocklist_domains_title).lowercase(),
        icon = Icons.Default.Block,
        iconTint = DangerRed.copy(alpha = 0.7f),
        appLabelMap = appLabelMap,
        selectedIds = selectedIds,
        isManageMode = isManageMode,
        onEnterManageWithItem = onEnterManageWithItem,
        onToggleSelect = onToggleSelect,
        onReorder = onReorder,
        onToggle = onToggle,
        onRemove = onRemove,
        onEdit = onEdit
    )
}
