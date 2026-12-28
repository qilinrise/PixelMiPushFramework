package top.trumeet.mipushframework.noticefix

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * Local storage of the ported NoticeFix feature inside the framework app,
 * mirroring NoticeFix's layout of one SharedPreferences file per data set
 * holding JSON values. The SystemUI side reads the same data through
 * [NoticeFixProvider]; nothing of this touches the MiPush icon configuration,
 * which keeps its own storage.
 *
 * The files live in DEVICE-PROTECTED storage on purpose (the same
 * choice the HMS-side Prefs storage makes). The provider is queried by
 * SystemUI whenever a notification arrives — including right after a
 * reboot or while the device is locked, when credential-protected
 * storage is still unavailable. A SharedPreferences file first touched
 * in that state loads as empty and is never re-read for the lifetime of
 * the process, so with credential storage the provider kept serving an
 * empty custom-icon map until the app process happened to restart
 * unlocked (seen in the 2026-11-25 LSPosed log: customs present only
 * between two process lifetimes, absent before and after). Device-
 * protected storage is readable in both states, so the data is the
 * same whenever the process starts. Existing credential-storage data
 * is copied over lazily by [migrateIfNeeded].
 */
object NoticeFixStore {

    private fun prefs(context: Context, file: String): SharedPreferences {
        val deContext = context.createDeviceProtectedStorageContext()
        migrateIfNeeded(context, deContext, file)
        return deContext.getSharedPreferences(file, Context.MODE_PRIVATE)
    }

    /**
     * One-time copy of a data set from credential-protected storage
     * (where it lived before the move) to device-protected storage.
     * Runs until the device-protected file holds data; while the
     * credential storage is still locked it simply finds nothing and
     * a later call retries.
     */
    private fun migrateIfNeeded(context: Context, deContext: Context, file: String) {
        runCatching {
            val de = deContext.getSharedPreferences(file, Context.MODE_PRIVATE)
            if (de.all.isNotEmpty()) return
            val ce = context.getSharedPreferences(file, Context.MODE_PRIVATE)
            val all = ce.all
            if (all.isEmpty()) return
            val editor = de.edit()
            for ((key, value) in all) {
                when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
            editor.apply()
        }
    }

    // ----- global config -------------------------------------------------

    fun loadConfig(context: Context): NoticeFixConfig {
        val json = prefs(context, NoticeFixContract.PREF_GLOBAL_CONFIG)
            .getString(NoticeFixContract.PREF_GLOBAL_CONFIG, null)
        return NoticeFixConfig.parse(json)
    }

    fun saveConfig(context: Context, config: NoticeFixConfig) {
        prefs(context, NoticeFixContract.PREF_GLOBAL_CONFIG)
            .edit()
            .putString(NoticeFixContract.PREF_GLOBAL_CONFIG, config.toJson().toString())
            .apply()
    }

    // ----- strategy order ------------------------------------------------

    fun loadFuncs(context: Context): List<NoticeFuncStatus> {
        val all = prefs(context, NoticeFixContract.PREF_FUNC_ORDER).all
        if (all.isEmpty()) return NoticeFuncStatus.defaults()
        val parsed = all.values.mapNotNull { value ->
            (value as? String)?.let { runCatching { NoticeFuncStatus.fromJson(JSONObject(it)) }.getOrNull() }
        }
        if (parsed.isEmpty()) return NoticeFuncStatus.defaults()
        val byId = parsed.associateBy { it.funcId }.toMutableMap()
        NoticeIconFunc.values().forEach { func ->
            byId.putIfAbsent(func.id, NoticeFuncStatus(func.id, true, func.id))
        }
        return byId.values.sortedBy { it.order }
    }

    fun saveFuncs(context: Context, funcs: List<NoticeFuncStatus>) {
        val editor = prefs(context, NoticeFixContract.PREF_FUNC_ORDER).edit()
        editor.clear()
        funcs.forEach { editor.putString(it.funcId.toString(), it.toJson().toString()) }
        editor.apply()
    }

    // ----- custom icons ----------------------------------------------------

    fun loadCustoms(context: Context): Map<String, NoticeCustomIcon> {
        val all = prefs(context, NoticeFixContract.PREF_CUSTOM_ICONS).all
        val result = LinkedHashMap<String, NoticeCustomIcon>()
        for ((key, value) in all) {
            val json = value as? String ?: continue
            runCatching { NoticeCustomIcon.fromJson(JSONObject(json)) }
                .getOrNull()
                ?.takeIf { it.pkgName.isNotEmpty() }
                ?.let { result[key] = it }
        }
        return result
    }

    fun saveCustom(context: Context, custom: NoticeCustomIcon) {
        prefs(context, NoticeFixContract.PREF_CUSTOM_ICONS)
            .edit()
            .putString(custom.pkgName, custom.toJson().toString())
            .apply()
    }

    fun deleteCustom(context: Context, packageName: String) {
        prefs(context, NoticeFixContract.PREF_CUSTOM_ICONS)
            .edit()
            .remove(packageName)
            .apply()
    }

    fun clearCustoms(context: Context) {
        prefs(context, NoticeFixContract.PREF_CUSTOM_ICONS).edit().clear().apply()
    }

    /** Imports custom icons, overwriting any existing entry per package. */
    fun importCustoms(context: Context, icons: Collection<NoticeCustomIcon>): Int {
        val editor = prefs(context, NoticeFixContract.PREF_CUSTOM_ICONS).edit()
        var count = 0
        icons.forEach { icon ->
            if (icon.pkgName.isNotEmpty()) {
                editor.putString(icon.pkgName, icon.toJson().toString())
                count++
            }
        }
        editor.apply()
        return count
    }

    // ----- icon subscription -------------------------------------------------
    // The subscription URL, its last successful update time and the icons
    // it delivered live in device-protected storage like everything else
    // here: the provider merges them into the library it serves SystemUI,
    // including at locked boot. Icons are stored one entry per package,
    // the URL and timestamp under reserved keys (never valid package
    // names, so they cannot clash with an icon entry).

    private const val KEY_SUB_URL = "__subscription_url"
    private const val KEY_SUB_UPDATED_AT = "__subscription_updated_at"

    fun loadSubscriptionUrl(context: Context): String =
        prefs(context, NoticeFixContract.PREF_SUBSCRIPTION).getString(KEY_SUB_URL, "") ?: ""

    fun loadSubscriptionUpdatedAt(context: Context): Long =
        prefs(context, NoticeFixContract.PREF_SUBSCRIPTION).getLong(KEY_SUB_UPDATED_AT, 0L)

    fun loadSubscriptionIcons(context: Context): List<NoticeLibraryIcon> {
        val all = prefs(context, NoticeFixContract.PREF_SUBSCRIPTION).all
        val result = ArrayList<NoticeLibraryIcon>()
        for ((key, value) in all) {
            if (key == KEY_SUB_URL || key == KEY_SUB_UPDATED_AT) continue
            val json = value as? String ?: continue
            runCatching { NoticeLibraryIcon.fromJson(JSONObject(json)) }
                .getOrNull()
                ?.takeIf { it.pkgName.isNotEmpty() && it.iconBase64 != null }
                ?.let(result::add)
        }
        return result
    }

    /**
     * Replaces the whole subscription set with a fresh pull (the URL is
     * kept even when the pull brought nothing, so the user can retry).
     * Returns how many icons were stored.
     */
    fun saveSubscription(
        context: Context,
        url: String,
        icons: Collection<NoticeLibraryIcon>,
        updatedAt: Long,
    ): Int {
        val editor = prefs(context, NoticeFixContract.PREF_SUBSCRIPTION).edit()
        editor.clear()
        editor.putString(KEY_SUB_URL, url)
        editor.putLong(KEY_SUB_UPDATED_AT, updatedAt)
        var count = 0
        icons.forEach { icon ->
            if (icon.pkgName.isNotEmpty() && icon.iconBase64 != null) {
                editor.putString(icon.pkgName, icon.toJson().toString())
                count++
            }
        }
        editor.apply()
        return count
    }

    /** Drops the subscribed icons; the URL stays for a later re-pull. */
    fun clearSubscriptionIcons(context: Context) {
        val store = prefs(context, NoticeFixContract.PREF_SUBSCRIPTION)
        val url = store.getString(KEY_SUB_URL, "") ?: ""
        store.edit().clear().putString(KEY_SUB_URL, url).apply()
    }

    // ----- master switch ---------------------------------------------------

    /** Master switch of the whole pipeline; on by default. */
    fun loadMaster(context: Context): Boolean =
        prefs(context, NoticeFixContract.PREF_GLOBAL_CONFIG)
            .getBoolean(NoticeFixContract.COL_MASTER, true)

    fun saveMaster(context: Context, enabled: Boolean) {
        prefs(context, NoticeFixContract.PREF_GLOBAL_CONFIG)
            .edit()
            .putBoolean(NoticeFixContract.COL_MASTER, enabled)
            .apply()
    }
}
