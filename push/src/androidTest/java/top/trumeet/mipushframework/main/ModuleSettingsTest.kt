package top.trumeet.mipushframework.main

import android.net.Uri
import android.os.Bundle
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.neko7ina.pixelmipush.api.ModuleContract as Api
import com.xiaomi.xmsf.R
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Requires a separately authorized test device with both candidates and all module scopes active. */
@RunWith(AndroidJUnit4::class)
class ModuleSettingsTest {
    @get:Rule val compose = createAndroidComposeRule<MainPage>()

    @Test
    fun customNotificationIconsEntranceIsUnderModuleSettings() {
        val context = compose.activity
        val uri = Uri.parse(Api.URI)
        fun read(): Bundle = requireNotNull(context.contentResolver.call(uri, Api.STATUS, null, null))
        // Discovery and host configuration loading finish asynchronously after the page starts.
        compose.waitUntil(10_000) {
            val status = read()
            status.getBoolean(Api.XMSF_CONFIG_READY) && status.getBoolean(Api.SYSTEM_UI_CONFIG_READY)
        }
        val original = read()
        assertTrue("Push service module scope must be active", original.getBoolean(Api.XMSF_LOADED))
        assertTrue("System notification enhancement must be ready", original.getBoolean(Api.SYSTEM_READY))
        assertTrue("Custom notification icons must be ready", original.getBoolean(Api.NOTICEFIX_READY))
        compose.onNodeWithText(context.getString(R.string.main_settings)).performClick()
        compose.onNodeWithText(context.getString(R.string.module_settings)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.notice_title)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.notice_master)).assertIsDisplayed()
    }
}
