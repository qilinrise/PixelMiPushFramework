package top.trumeet.mipushframework.noticefix

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.xiaomi.xmsf.R
import top.trumeet.mipushframework.component.SectionHeader
import top.trumeet.mipushframework.component.SettingsCard
import top.trumeet.mipushframework.component.SettingsItem
import top.trumeet.mipushframework.component.SettingsRow

/**
 * NoticeFix rows are the framework's own settings components
 * (SettingsGroup/SettingsCard/SettingsItem/SettingsRow and the shared
 * Layout tokens), so this page lines up with module settings and the QQ
 * notification settings instead of carrying its own card, divider,
 * switch and type styles.
 */

@Composable
fun NoticeSectionTitle(text: String) {
    SectionHeader(text)
}

@Composable
fun NoticeGroupCard(
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    SettingsCard(modifier = modifier, content = content)
}

/** The framework's plain M3 switch, as used by every other settings page. */
@Composable
fun CheckSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
    )
}

@Composable
fun NoticeSwitchRow(
    title: String,
    summary: String? = null,
    icon: ImageVector? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    // Same construction as the QQ notification settings switches: the row
    // click toggles, the switch itself is display-only.
    SettingsItem(
        title = title,
        summary = summary,
        checked = checked,
    ) {
        onCheckedChange(!checked)
    }
}

/** One strategy row of the icon rules: name, description, reorder buttons, switch. */
@Composable
fun NoticeFuncRow(
    status: NoticeFuncStatus,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onToggle: (Boolean) -> Unit,
    onMove: (Int) -> Unit,
) {
    val (titleRes, summaryRes) = when (
        NoticeIconFunc.fromId(status.funcId)
    ) {
        NoticeIconFunc.CUSTOM ->
            Pair(R.string.notice_func_custom, R.string.notice_func_custom_summary)
        NoticeIconFunc.LIB ->
            Pair(R.string.notice_func_lib, R.string.notice_func_lib_summary)
        NoticeIconFunc.AUTO ->
            Pair(R.string.notice_func_auto, R.string.notice_func_auto_summary)
        null ->
            Pair(R.string.notice_func_custom, R.string.notice_func_custom_summary)
    }
    SettingsRow(
        title = stringResource(id = titleRes),
        summary = stringResource(id = summaryRes),
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { onMove(-1) },
                    enabled = canMoveUp,
                ) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowUp,
                        contentDescription = null,
                    )
                }
                IconButton(
                    onClick = { onMove(1) },
                    enabled = canMoveDown,
                ) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = status.active,
                    onCheckedChange = onToggle,
                )
            }
        },
    )
}

@Composable
fun NoticeActionRow(
    title: String,
    summary: String? = null,
    value: String? = null,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    SettingsRow(
        title = title,
        summary = summary,
        leading = icon?.let {
            { Icon(imageVector = it, contentDescription = null) }
        },
        trailing = value?.let {
            {
                androidx.compose.material3.Text(
                    text = it,
                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                    color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        onClick = onClick,
    )
}
