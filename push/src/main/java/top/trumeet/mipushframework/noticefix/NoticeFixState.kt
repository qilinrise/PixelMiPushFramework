package top.trumeet.mipushframework.noticefix

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nihility.Global
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InstalledApp(
    val label: String,
    val packageName: String,
    val icon: Drawable,
    val isSystem: Boolean,
)

/**
 * Page state for the NoticeFix settings/custom page. Plain state holder
 * (the framework app has no viewmodel-compose dependency); the icon
 * library is the framework's own ANIP icon configurations, the same
 * library the push path uses, so the page recognizes it as-is.
 */
class NoticeFixState(private val context: Context, private val scope: CoroutineScope) {

    var master by mutableStateOf(NoticeFixStore.loadMaster(context))
        private set
    var config by mutableStateOf(NoticeFixStore.loadConfig(context))
        private set
    var funcs by mutableStateOf(NoticeFixStore.loadFuncs(context))
        private set
    var customs by mutableStateOf<Map<String, NoticeCustomIcon>>(emptyMap())
        private set
    /** The framework icon library, by package name. */
    var libraryIcons by mutableStateOf<Map<String, NoticeLibraryIcon>>(emptyMap())
        private set
    var apps by mutableStateOf<List<InstalledApp>>(emptyList())
        private set
    var appsLoaded by mutableStateOf(false)
        private set

    // ----- icon subscription -------------------------------------------------

    var subscriptionUrl by mutableStateOf(NoticeFixStore.loadSubscriptionUrl(context))
        private set
    var subscriptionUpdatedAt by mutableStateOf(NoticeFixStore.loadSubscriptionUpdatedAt(context))
        private set
    var subscriptionCount by mutableStateOf(0)
        private set
    var subscriptionLoading by mutableStateOf(false)
        private set

    init {
        reloadCustoms()
        loadApps()
        loadLibraryIcons()
    }

    fun reloadCustoms() {
        customs = NoticeFixStore.loadCustoms(context)
    }

    /**
     * Manual refresh: re-read every setting and icon set from storage,
     * reload the app list and library, and notify the provider URI so
     * the SystemUI module drops its cached snapshot immediately.
     * Changes then apply to the next notification without restarting
     * SystemUI (or the device).
     */
    fun refresh() {
        master = NoticeFixStore.loadMaster(context)
        config = NoticeFixStore.loadConfig(context)
        funcs = NoticeFixStore.loadFuncs(context)
        subscriptionUrl = NoticeFixStore.loadSubscriptionUrl(context)
        subscriptionUpdatedAt = NoticeFixStore.loadSubscriptionUpdatedAt(context)
        reloadCustoms()
        loadApps()
        loadLibraryIcons()
        runCatching {
            context.contentResolver.notifyChange(
                android.net.Uri.parse(NoticeFixContract.URI),
                null,
            )
        }
    }

    private fun loadApps() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val pm = context.packageManager
                runCatching {
                    pm.getInstalledApplications(PackageManager.GET_META_DATA)
                        .map { info ->
                            InstalledApp(
                                label = info.loadLabel(pm).toString().trim(),
                                packageName = info.packageName,
                                icon = info.loadIcon(pm),
                                isSystem = info.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                            )
                        }
                        .sortedBy { it.label.lowercase() }
                }.getOrDefault(emptyList())
            }
            apps = loaded
            appsLoaded = true
        }
    }

    /**
     * Reloads the icon library (ANIP configurations merged with the
     * subscription icons, subscription winning clashes — the same merge
     * the provider serves SystemUI); call when the page shows.
     */
    fun loadLibraryIcons() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val anip = Global.IconConfigurations().all()
                        .filter { it.isEnabled != false && !it.packageName.isNullOrEmpty() }
                        .map { NoticeLibraryIcon(it.packageName, it.iconBitmap, it.iconColor) }
                    val subscription = NoticeFixStore.loadSubscriptionIcons(context)
                    subscriptionCount = subscription.size
                    NoticeLibraryIcon.merge(anip, subscription).associateBy { it.pkgName }
                }.getOrDefault(emptyMap())
            }
            if (loaded.isNotEmpty() || libraryIcons.isEmpty()) {
                libraryIcons = loaded
            }
        }
    }

    /**
     * Pulls the subscription URL and replaces the subscribed icon set.
     * The payload is a JSON array; both the HMSPush/NoticeFix IconData
     * fields and this feature's own are accepted (see
     * [NoticeLibraryIcon.fromJson]). [onResult] gets the stored icon
     * count on success, or an error message on failure; a failed pull
     * keeps the previous set and only remembers the URL.
     */
    fun updateSubscription(url: String, onResult: (count: Int?, error: String?) -> Unit) {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || subscriptionLoading) {
            onResult(null, null)
            return
        }
        subscriptionLoading = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val json = fetchText(trimmed)
                    val icons = NoticeLibraryIcon.parseArray(json)
                        .filter { it.iconBase64 != null && it.decodeBitmap() != null }
                    check(icons.isNotEmpty()) { "no valid icons in subscription" }
                    val now = System.currentTimeMillis()
                    val count = NoticeFixStore.saveSubscription(context, trimmed, icons, now)
                    Triple(count, now, trimmed)
                }
            }
            subscriptionLoading = false
            result.onSuccess { (count, now, savedUrl) ->
                subscriptionUrl = savedUrl
                subscriptionUpdatedAt = now
                subscriptionCount = count
                loadLibraryIcons()
                onResult(count, null)
            }.onFailure { error ->
                // Remember the URL for a retry without wiping the old set.
                val previous = NoticeFixStore.loadSubscriptionIcons(context)
                NoticeFixStore.saveSubscription(
                    context,
                    trimmed,
                    previous,
                    NoticeFixStore.loadSubscriptionUpdatedAt(context),
                )
                subscriptionUrl = trimmed
                onResult(null, error.message ?: error.javaClass.simpleName)
            }
        }
    }

    fun clearSubscription() {
        NoticeFixStore.clearSubscriptionIcons(context)
        subscriptionCount = 0
        subscriptionUpdatedAt = 0L
        loadLibraryIcons()
    }

    private fun fetchText(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.setRequestProperty("User-Agent", "PixelMiPushFramework")
        try {
            check(connection.responseCode in 200..299) {
                "HTTP ${connection.responseCode}"
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    // ----- switches --------------------------------------------------------

    fun updateMaster(enabled: Boolean) {
        NoticeFixStore.saveMaster(context, enabled)
        master = enabled
    }

    fun updateConfig(transform: (NoticeFixConfig) -> NoticeFixConfig) {
        val newConfig = transform(config)
        NoticeFixStore.saveConfig(context, newConfig)
        config = newConfig
    }

    // ----- strategy order ----------------------------------------------------

    fun setFuncActive(funcId: Int, active: Boolean) {
        val updated = funcs.map { if (it.funcId == funcId) it.copy(active = active) else it }
        NoticeFixStore.saveFuncs(context, updated)
        funcs = updated
    }

    fun moveFunc(funcId: Int, direction: Int) {
        val sorted = funcs.sortedBy { it.order }.toMutableList()
        val index = sorted.indexOfFirst { it.funcId == funcId }
        val target = index + direction
        if (index < 0 || target !in sorted.indices) return
        val item = sorted.removeAt(index)
        sorted.add(target, item)
        val renumbered = sorted.mapIndexed { i, status -> status.copy(order = i) }
        NoticeFixStore.saveFuncs(context, renumbered)
        funcs = renumbered
    }

    // ----- custom icons --------------------------------------------------------

    fun setCustomFromBitmap(packageName: String, label: String, bitmap: Bitmap) {
        val existing = customs[packageName]
        val bean = NoticeCustomIcon(
            pkgName = packageName,
            label = label,
            iconBase64 = encodeBitmapToBase64(bitmap),
            iconColor = existing?.iconColor,
            noHandle = existing?.noHandle ?: false,
        )
        NoticeFixStore.saveCustom(context, bean)
        reloadCustoms()
    }

    fun setCustomFromLibrary(packageName: String, label: String) {
        val bitmap = libraryIcons[packageName]?.decodeBitmap() ?: return
        setCustomFromBitmap(packageName, label, bitmap)
    }

    fun deleteCustom(packageName: String) {
        NoticeFixStore.deleteCustom(context, packageName)
        reloadCustoms()
    }

    fun clearCustoms() {
        NoticeFixStore.clearCustoms(context)
        reloadCustoms()
    }

    /** Imports custom icons from JSON text, overwriting per package. */
    fun importCustoms(json: String): Int {
        val icons = runCatching { NoticeCustomIcon.parseArray(json) }.getOrDefault(emptyList())
        if (icons.isEmpty()) return 0
        val count = NoticeFixStore.importCustoms(context, icons)
        reloadCustoms()
        return count
    }

    fun setNoHandle(packageName: String, label: String, noHandle: Boolean) {
        val existing = customs[packageName]
        if (existing == null && !noHandle) return
        if (existing != null && existing.iconBase64 == null && !noHandle) {
            NoticeFixStore.deleteCustom(context, packageName)
        } else {
            NoticeFixStore.saveCustom(
                context,
                (existing ?: NoticeCustomIcon(pkgName = packageName, label = label))
                    .copy(label = label, noHandle = noHandle),
            )
        }
        reloadCustoms()
    }
}
