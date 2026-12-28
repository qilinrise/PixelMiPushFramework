package top.trumeet.mipushframework.main

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import com.neko7ina.pixelmipush.api.ModuleContract as Api
import com.xiaomi.xmsf.R
import kotlinx.coroutines.launch
import top.trumeet.mipushframework.component.NavigationRow
import top.trumeet.mipushframework.component.PageColumn
import top.trumeet.mipushframework.component.SettingsGroup
import top.trumeet.mipushframework.component.SettingsItem
import top.trumeet.mipushframework.component.SettingsRow

@Composable
fun ModuleSettings(onBack: () -> Unit) {
    val controller = LocalModuleController.current
    val scope = rememberCoroutineScope()
    val navigate = LocalPageNavigation.current
    ModuleSettingsLayout(R.string.module_settings, onBack) {
        // The custom-icon entry lives below the refresh row on this page;
        // don't repeat it as a status row inside the module card.
        ModuleStatusGroup(showNoticeFixStatus = false)
        SettingsItem(title = stringResource(R.string.module_refresh)) {
            scope.launch { controller.read(refresh = true) }
        }
        SettingsGroup {
            NavigationRow(
                title = stringResource(R.string.notice_title),
                summary = stringResource(
                    controller.error ?: noticeFixStatusSummary(controller.snapshot)
                )
            ) { navigate(Pages.NoticeFix) }
        }
    }
}

@Composable
fun ModuleStatusGroup(
    showSettingsLink: Boolean = false,
    showNoticeFixStatus: Boolean = true,
) {
    val controller = LocalModuleController.current
    val state = controller.snapshot
    val navigate = LocalPageNavigation.current
    SettingsGroup(title = stringResource(R.string.module_status)) {
        if (state == null) {
            SettingsRow(
                title = stringResource(if (controller.error == null) R.string.module_checking else R.string.module_not_ready),
                summary = stringResource(controller.error ?: R.string.module_checking_summary)
            )
        } else {
            SettingsRow(
                title = stringResource(R.string.module_status_xmsf),
                summary = stringResource(when {
                    !state.getBoolean(Api.XMSF_LOADED) -> R.string.module_xmsf_missing
                    !state.getBoolean(Api.XMSF_CONFIG_READY) -> R.string.module_config_pending
                    else -> R.string.module_loaded
                })
            )
            SettingsRow(
                title = stringResource(R.string.module_status_system),
                summary = stringResource(if (state.getBoolean(Api.SYSTEM_READY)) R.string.module_ready else R.string.module_system_missing)
            )
        }
        if (showNoticeFixStatus) {
            SettingsRow(
                title = stringResource(R.string.notice_title),
                summary = stringResource(noticeFixStatusSummary(state))
            )
        }
        if (showSettingsLink) {
            NavigationRow(title = stringResource(R.string.module_settings)) { navigate(Pages.Module) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModuleSettingsLayout(
    @StringRes title: Int,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
                    }
                }
            )
        }
    ) { padding ->
        PageColumn(contentPadding = padding, content = content)
    }
}
