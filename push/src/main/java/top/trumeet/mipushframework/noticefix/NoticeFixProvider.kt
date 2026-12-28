package top.trumeet.mipushframework.noticefix

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import com.nihility.Global

/**
 * Serves the NoticeFix data (master switch, global config, strategy
 * order, custom icons, icon library) to the SystemUI process, where
 * the PixelMiPush module queries it and caches the snapshot briefly.
 * Read-only; the data itself lives in device-protected storage (see
 * [NoticeFixStore]) so locked-boot queries still answer.
 */
class NoticeFixProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val columns = arrayOf(
            NoticeFixContract.COL_CONFIG,
            NoticeFixContract.COL_FUNCS,
            NoticeFixContract.COL_CUSTOMS,
            NoticeFixContract.COL_MASTER,
            NoticeFixContract.COL_LIBRARY,
        )
        val cursor = MatrixCursor(columns)
        val context = context ?: return cursor
        // Isolated on purpose: the library comes from configuration
        // files that may not be loaded yet (or at all); a failure here
        // must never starve the pipeline of the rest of its data.
        // ANIP configuration icons merged with the user's subscription
        // icons; on a package clash the subscription wins (see
        // NoticeLibraryIcon.merge).
        val library = runCatching {
            val anip = Global.IconConfigurations().all()
                .filter { it.isEnabled != false && !it.packageName.isNullOrEmpty() }
                .map { NoticeLibraryIcon(it.packageName, it.iconBitmap, it.iconColor) }
            NoticeLibraryIcon.merge(anip, NoticeFixStore.loadSubscriptionIcons(context))
        }.getOrDefault(emptyList())
        cursor.addRow(
            arrayOf(
                NoticeFixStore.loadConfig(context).toJson().toString(),
                NoticeFuncStatus.toJsonArray(NoticeFixStore.loadFuncs(context)),
                NoticeCustomIcon.toJsonArray(NoticeFixStore.loadCustoms(context).values),
                if (NoticeFixStore.loadMaster(context)) "1" else "0",
                NoticeLibraryIcon.toJsonArray(library),
            ),
        )
        return cursor
    }

    override fun getType(uri: Uri): String =
        "vnd.android.cursor.item/vnd.com.xiaomi.xmsf.noticefix"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
