package top.trumeet.mipushframework.noticefix

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.xiaomi.xmsf.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.trumeet.mipushframework.component.SearchBar
import top.trumeet.mipushframework.component.SettingsGroup
import top.trumeet.ui.theme.Layout

private enum class CustomFilter { ALL, USER, SYSTEM, LIB, CUSTOM, NO_HANDLE }

private class EditingState(val app: InstalledApp, val source: Bitmap)

/**
 * Custom notification icons page (NoticeFix port): master switch,
 * strategy order and global options on top, then every installed app
 * can get a custom small icon picked from the gallery (with the
 * monochrome / invert / round-corner processing), reuse its library
 * icon, or be flagged do-not-handle. Configured apps sort first;
 * reordering is instant, without animation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoticeFixPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember { NoticeFixState(context.applicationContext, scope) }
    val snackbar = remember { SnackbarHostState() }
    var query by remember { mutableStateOf("") }
    var searchExpanded by remember { mutableStateOf(false) }
    var searchSession by remember { mutableStateOf(0) }
    var filter by remember { mutableStateOf(CustomFilter.ALL) }
    var expandedPkg by remember { mutableStateOf<String?>(null) }
    var pickingApp by remember { mutableStateOf<InstalledApp?>(null) }
    var editing by remember { mutableStateOf<EditingState?>(null) }
    var confirmRestart by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmClearSubscription by remember { mutableStateOf(false) }
    var showSubscription by remember { mutableStateOf(false) }
    var subscriptionUrlInput by remember(state.subscriptionUrl) {
        mutableStateOf(state.subscriptionUrl)
    }

    LaunchedEffect(Unit) { state.loadLibraryIcons() }

    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        val target = pickingApp
        pickingApp = null
        if (uri != null && target != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    BitmapFactory.decodeStream(input)
                }
            }.getOrNull()?.let { bitmap ->
                editing = EditingState(target, bitmap)
            }
        }
    }

    val importFailed = stringResource(R.string.notice_import_failed)
    val cleared = stringResource(R.string.notice_cleared)
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val json = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
                    }.getOrNull()
                }
                val count = json?.let { state.importCustoms(it) } ?: 0
                snackbar.showSnackbar(
                    if (count > 0) {
                        context.getString(R.string.notice_import_done, count)
                    } else {
                        importFailed
                    },
                )
            }
        }
    }

    val filteredApps = remember(state.apps, state.libraryIcons, state.customs, query, filter) {
        state.apps.filter { app ->
            val matchesFilter = when (filter) {
                CustomFilter.ALL -> true
                CustomFilter.USER -> !app.isSystem
                CustomFilter.SYSTEM -> app.isSystem
                CustomFilter.LIB -> state.libraryIcons.containsKey(app.packageName)
                CustomFilter.CUSTOM -> state.customs[app.packageName]?.iconBase64 != null
                CustomFilter.NO_HANDLE -> state.customs[app.packageName]?.noHandle == true
            }
            val matchesQuery = query.isBlank() ||
                app.label.contains(query, ignoreCase = true) ||
                app.packageName.contains(query, ignoreCase = true)
            matchesFilter && matchesQuery
        }.sortedWith(
            // Configured apps first, instantly (no reorder animation).
            compareByDescending<InstalledApp> { app ->
                val custom = state.customs[app.packageName]
                custom?.iconBase64 != null || custom?.noHandle == true
            }.thenBy { it.label.lowercase() },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(id = R.string.notice_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            stringResource(R.string.action_back),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = {
                        searchExpanded = !searchExpanded
                        if (searchExpanded) {
                            searchSession++
                        } else {
                            query = ""
                        }
                    }) {
                        Icon(
                            Icons.Filled.Search,
                            stringResource(id = R.string.notice_search_hint),
                        )
                    }
                    // Icon glyph right edge lands 16 dp from the edge.
                    Box(modifier = Modifier.padding(end = 4.dp)) {
                        NoticeTopMenu(
                            onSubscription = { showSubscription = true },
                            onImport = { importLauncher.launch("application/json") },
                            onClear = { confirmClear = true },
                            onRestart = { confirmRestart = true },
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val bottomPadding = WindowInsets.safeDrawing
            .only(WindowInsetsSides.Bottom)
            .asPaddingValues()
        Column(
            modifier = Modifier
                .padding(top = padding.calculateTopPadding())
                .fillMaxSize(),
        ) {
            // Search expands right under the top bar, above the master
            // switch, and stays put while the list scrolls.
            if (searchExpanded) {
                key(searchSession) {
                    SearchBar(
                        stringResource(id = R.string.notice_search_hint),
                        autoFocus = true,
                    ) { query = it }
                }
            }
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(
                    top = Layout.PageVertical,
                    bottom = bottomPadding.calculateBottomPadding() + Layout.PageVertical,
                ),
                verticalArrangement = Arrangement.spacedBy(Layout.ListGap),
            ) {
                item(key = "settings") {
                    Column(
                            modifier = Modifier.padding(horizontal = Layout.PageHorizontal),
                            verticalArrangement = Arrangement.spacedBy(Layout.CardGap),
                        ) {
                        NoticeGroupCard {
                            NoticeSwitchRow(
                                title = stringResource(id = R.string.notice_master),
                                summary = stringResource(id = R.string.notice_master_summary),
                                checked = state.master,
                                onCheckedChange = { state.updateMaster(it) },
                            )
                        }
                        SettingsGroup(title = stringResource(id = R.string.notice_funcs)) {
                            val sorted = state.funcs.sortedBy { it.order }
                            sorted.forEachIndexed { index, status ->
                                NoticeFuncRow(
                                    status = status,
                                    canMoveUp = index > 0,
                                    canMoveDown = index < sorted.lastIndex,
                                    onToggle = { state.setFuncActive(status.funcId, it) },
                                    onMove = { state.moveFunc(status.funcId, it) },
                                )
                            }
                            NoticeSwitchRow(
                                title = stringResource(id = R.string.notice_skip_grayscale),
                                summary = stringResource(id = R.string.notice_skip_grayscale_summary),
                                checked = state.config.skipGrayscale,
                                onCheckedChange = { checked ->
                                    state.updateConfig { it.copy(skipGrayscale = checked) }
                                },
                            )
                        }
                    }
                }
                item(key = "filters") {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = Layout.PageHorizontal, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = filter == CustomFilter.ALL,
                                onClick = { filter = CustomFilter.ALL },
                                label = { Text(text = stringResource(id = R.string.notice_filter_all)) },
                            )
                            FilterChip(
                                selected = filter == CustomFilter.USER,
                                onClick = { filter = CustomFilter.USER },
                                label = { Text(text = stringResource(id = R.string.notice_filter_user)) },
                            )
                            FilterChip(
                                selected = filter == CustomFilter.SYSTEM,
                                onClick = { filter = CustomFilter.SYSTEM },
                                label = { Text(text = stringResource(id = R.string.notice_filter_system)) },
                            )
                            FilterChip(
                                selected = filter == CustomFilter.LIB,
                                onClick = { filter = CustomFilter.LIB },
                                label = { Text(text = stringResource(id = R.string.notice_filter_lib)) },
                            )
                            FilterChip(
                                selected = filter == CustomFilter.CUSTOM,
                                onClick = { filter = CustomFilter.CUSTOM },
                                label = { Text(text = stringResource(id = R.string.notice_filter_custom)) },
                            )
                            FilterChip(
                                selected = filter == CustomFilter.NO_HANDLE,
                                onClick = { filter = CustomFilter.NO_HANDLE },
                                label = { Text(text = stringResource(id = R.string.notice_filter_no_handle)) },
                            )
                        }
                    }
                }
                if (!state.appsLoaded) {
                    item(key = "loading") {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(id = R.string.notice_loading_apps),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(filteredApps, key = { it.packageName }) { app ->
                        NoticeGroupCard(modifier = Modifier.padding(horizontal = Layout.PageHorizontal)) {
                            AppRow(
                                app = app,
                                libIcon = state.libraryIcons[app.packageName],
                                custom = state.customs[app.packageName],
                                expanded = expandedPkg == app.packageName,
                                onToggleExpand = {
                                    expandedPkg =
                                        if (expandedPkg == app.packageName) null else app.packageName
                                },
                                onPickImage = {
                                    pickingApp = app
                                    pickLauncher.launch("image/*")
                                },
                                onUseLibrary = { state.setCustomFromLibrary(app.packageName, app.label) },
                                onDeleteCustom = { state.deleteCustom(app.packageName) },
                                onNoHandleChange = { state.setNoHandle(app.packageName, app.label, it) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSubscription) {
        AlertDialog(
            onDismissRequest = { showSubscription = false },
            title = { Text(text = stringResource(id = R.string.notice_subscription)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = subscriptionUrlInput,
                        onValueChange = { subscriptionUrlInput = it },
                        singleLine = true,
                        placeholder = {
                            Text(text = stringResource(id = R.string.notice_subscription_hint))
                        },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (state.subscriptionUpdatedAt > 0L) {
                            stringResource(
                                id = R.string.notice_subscription_status,
                                state.subscriptionCount,
                                java.text.DateFormat.getDateTimeInstance()
                                    .format(java.util.Date(state.subscriptionUpdatedAt)),
                            )
                        } else {
                            stringResource(id = R.string.notice_subscription_never)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.subscriptionLoading) {
                        Spacer(modifier = Modifier.height(8.dp))
                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        state.updateSubscription(subscriptionUrlInput) { count, error ->
                            scope.launch {
                                snackbar.showSnackbar(
                                    when {
                                        count != null -> context.getString(
                                            R.string.notice_subscription_done, count,
                                        )
                                        error != null -> context.getString(
                                            R.string.notice_subscription_failed, error,
                                        )
                                        else -> context.getString(
                                            R.string.notice_subscription_empty_url,
                                        )
                                    },
                                )
                                if (count != null) showSubscription = false
                            }
                        }
                    },
                    enabled = !state.subscriptionLoading,
                ) { Text(text = stringResource(id = R.string.notice_subscription_update)) }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            showSubscription = false
                            confirmClearSubscription = true
                        },
                        enabled = !state.subscriptionLoading && state.subscriptionCount > 0,
                    ) { Text(text = stringResource(id = R.string.notice_subscription_clear)) }
                    TextButton(onClick = { showSubscription = false }) {
                        Text(text = stringResource(id = R.string.notice_cancel))
                    }
                }
            },
        )
    }

    if (confirmRestart) {
        val sent = stringResource(id = R.string.notice_restart_sent)
        val failed = stringResource(id = R.string.notice_restart_failed)
        AlertDialog(
            onDismissRequest = { confirmRestart = false },
            title = { Text(text = stringResource(id = R.string.notice_restart_systemui)) },
            text = { Text(text = stringResource(id = R.string.notice_restart_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestart = false
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { RootActions.restartSystemUI() }
                        snackbar.showSnackbar(if (ok) sent else failed)
                    }
                }) { Text(text = stringResource(id = R.string.notice_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRestart = false }) {
                    Text(text = stringResource(id = R.string.notice_cancel))
                }
            },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(text = stringResource(id = R.string.notice_clear)) },
            text = { Text(text = stringResource(id = R.string.notice_clear_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    state.clearCustoms()
                    scope.launch { snackbar.showSnackbar(cleared) }
                }) { Text(text = stringResource(id = R.string.notice_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(text = stringResource(id = R.string.notice_cancel))
                }
            },
        )
    }

    if (confirmClearSubscription) {
        val subscriptionCleared = stringResource(id = R.string.notice_subscription_cleared)
        AlertDialog(
            onDismissRequest = { confirmClearSubscription = false },
            title = { Text(text = stringResource(id = R.string.notice_subscription_clear)) },
            text = { Text(text = stringResource(id = R.string.notice_subscription_clear_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearSubscription = false
                    state.clearSubscription()
                    scope.launch { snackbar.showSnackbar(subscriptionCleared) }
                }) { Text(text = stringResource(id = R.string.notice_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearSubscription = false }) {
                    Text(text = stringResource(id = R.string.notice_cancel))
                }
            },
        )
    }

    editing?.let { editState ->
        CustomIconEditDialog(
            state = editState,
            onDismiss = { editing = null },
            onConfirm = { bitmap ->
                state.setCustomFromBitmap(editState.app.packageName, editState.app.label, bitmap)
                editing = null
            },
        )
    }
}

@Composable
private fun NoticeTopMenu(onSubscription: () -> Unit, onImport: () -> Unit, onClear: () -> Unit, onRestart: () -> Unit) {
    var openMenu by remember { mutableStateOf(false) }
    IconButton(onClick = { openMenu = true }) {
        Icon(imageVector = Icons.Filled.MoreVert, contentDescription = "More")
    }
    DropdownMenu(
        expanded = openMenu,
        onDismissRequest = { openMenu = false },
        modifier = Modifier.requiredWidth(200.dp),
        shape = RoundedCornerShape(20.dp),
    ) {
        DropdownMenuItem(
            text = { Text(text = stringResource(id = R.string.notice_subscription)) },
            onClick = {
                openMenu = false
                onSubscription()
            },
        )
        DropdownMenuItem(
            text = { Text(text = stringResource(id = R.string.notice_import)) },
            onClick = {
                openMenu = false
                onImport()
            },
        )
        DropdownMenuItem(
            text = { Text(text = stringResource(id = R.string.notice_clear)) },
            onClick = {
                openMenu = false
                onClear()
            },
        )
        DropdownMenuItem(
            text = { Text(text = stringResource(id = R.string.notice_restart_systemui)) },
            onClick = {
                openMenu = false
                onRestart()
            },
        )
    }
}

@Composable
private fun AppRow(
    app: InstalledApp,
    libIcon: NoticeLibraryIcon?,
    custom: NoticeCustomIcon?,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onPickImage: () -> Unit,
    onUseLibrary: () -> Unit,
    onDeleteCustom: () -> Unit,
    onNoHandleChange: (Boolean) -> Unit,
) {
    val statusParts = buildList {
        if (custom?.iconBase64 != null) add(stringResource(id = R.string.notice_status_custom))
        if (libIcon != null) add(stringResource(id = R.string.notice_status_lib))
        if (custom?.noHandle == true) add(stringResource(id = R.string.notice_status_no_handle))
    }
    val appBitmap = remember(app.packageName) {
        runCatching { NoticeImageTools.drawableToBitmap(app.icon, 120) }.getOrNull()
    }
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (appBitmap != null) {
                Image(
                    bitmap = appBitmap.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.size(40.dp),
                )
            } else {
                Spacer(modifier = Modifier.size(40.dp))
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = app.label, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (statusParts.isNotEmpty()) {
                    Text(
                        text = statusParts.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            IconButton(onClick = onToggleExpand) {
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (expanded) {
            val libBitmap = remember(libIcon?.iconBase64) { libIcon?.decodeBitmap() }
            val customBitmap = remember(custom?.iconBase64) { custom?.decodeBitmap() }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    PreviewItem(label = stringResource(id = R.string.notice_preview_original)) {
                        if (appBitmap != null) {
                            Image(
                                bitmap = appBitmap.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier.size(40.dp),
                            )
                        }
                    }
                    PreviewItem(label = stringResource(id = R.string.notice_preview_lib)) {
                        if (libBitmap != null) {
                            Image(
                                bitmap = libBitmap.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier.size(40.dp),
                            )
                        }
                    }
                    PreviewItem(label = stringResource(id = R.string.notice_preview_custom)) {
                        if (customBitmap != null) {
                            Image(
                                bitmap = customBitmap.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier.size(40.dp),
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    TextButton(onClick = onPickImage) {
                        Text(text = stringResource(id = R.string.notice_pick_image))
                    }
                    TextButton(onClick = onUseLibrary, enabled = libIcon != null) {
                        Text(text = stringResource(id = R.string.notice_use_lib))
                    }
                    TextButton(onClick = onDeleteCustom, enabled = custom?.iconBase64 != null) {
                        Text(text = stringResource(id = R.string.notice_delete_custom))
                    }
                }
                NoticeSwitchRow(
                    title = stringResource(id = R.string.notice_no_handle),
                    summary = null,
                    checked = custom?.noHandle == true,
                    onCheckedChange = onNoHandleChange,
                )
            }
        }
    }
}

@Composable
private fun PreviewItem(label: String, content: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(text = label, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun CustomIconEditDialog(
    state: EditingState,
    onDismiss: () -> Unit,
    onConfirm: (Bitmap) -> Unit,
) {
    var monochrome by remember { mutableStateOf(false) }
    var invert by remember { mutableStateOf(false) }
    var rounded by remember { mutableStateOf(false) }
    val processed = remember(state.source, monochrome, invert, rounded) {
        var bitmap = NoticeImageTools.cropToSquare(state.source)
        if (monochrome) bitmap = NoticeImageTools.toMonochrome(bitmap) ?: bitmap
        if (invert) bitmap = NoticeImageTools.reverseColor(bitmap)
        if (rounded) bitmap = NoticeImageTools.toRoundCorner(bitmap, bitmap.width / 2f)
        bitmap
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(id = R.string.notice_custom_icon)) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = processed.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.size(88.dp),
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                EditSwitchRow(
                    label = stringResource(id = R.string.notice_edit_monochrome),
                    checked = monochrome,
                    onCheckedChange = { monochrome = it },
                )
                EditSwitchRow(
                    label = stringResource(id = R.string.notice_edit_invert),
                    checked = invert,
                    onCheckedChange = { invert = it },
                )
                EditSwitchRow(
                    label = stringResource(id = R.string.notice_edit_rounded),
                    checked = rounded,
                    onCheckedChange = { rounded = it },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(processed) }) {
                Text(text = stringResource(id = R.string.notice_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(id = R.string.notice_cancel))
            }
        },
    )
}

@Composable
private fun EditSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        CheckSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
