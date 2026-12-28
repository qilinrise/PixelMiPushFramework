package top.trumeet.mipushframework.main

import android.os.Bundle
import androidx.annotation.StringRes
import com.neko7ina.pixelmipush.api.ModuleContract as Api
import com.xiaomi.xmsf.R

/** Readiness summary resource for the custom notification icons entrance. */
@StringRes
internal fun noticeFixStatusSummary(state: Bundle?): Int = when {
    state == null -> R.string.module_checking_summary
    !state.getBoolean(Api.XMSF_LOADED) -> R.string.module_xmsf_missing
    !state.getBoolean(Api.NOTICEFIX_READY) -> R.string.module_style_missing
    else -> R.string.module_ready
}
