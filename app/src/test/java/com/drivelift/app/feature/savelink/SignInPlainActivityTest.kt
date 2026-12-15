package com.drivelift.app.feature.savelink

import android.app.Activity
import android.content.Intent
import android.os.Looper
import android.webkit.WebView
import android.widget.Button
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Phone test of preview.71 (13 December 2026, Pixel 8 Pro): the sign-in pages stayed white inside
 * the app's screen. The second way opens them on a plain screen of their own; closing it without a
 * session hands its status line back so the app can show it with Retry.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w448dp-h998dp-xxhdpi")
class SignInPlainActivityTest {
    @Test
    fun theOwnScreenOpensTheSiteAndCloseHandsTheStatusBack() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val intent = signInPlainIntent(context, FB_SIGN_IN_SITE, 1)
        Robolectric.buildActivity(SignInPlainActivity::class.java, intent).setup().use { controller ->
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()
            val web = activity.window.decorView.findViewWithType<WebView>()
            assertNotNull(web)
            assertEquals(FB_SIGN_IN_SITE.entryUrl(1), shadowOf(web!!).lastLoadedUrl)
            val status = activity.window.decorView.findViewWithTag<TextView>("fb-plain-status")
            assertTrue(status.text.toString().contains("mode own page, standard, computer Chrome identity"))
            assertFalse(web.settings.userAgentString.orEmpty().contains("; wv"))

            activity.window.decorView.findViewWithTag<Button>("fb-plain-close").performClick()
            assertTrue(activity.isFinishing)
            assertEquals(Activity.RESULT_CANCELED, shadowOf(activity).resultCode)
            val back: Intent = shadowOf(activity).resultIntent
            assertTrue(back.getStringExtra(SignInPlainActivity.EXTRA_STATUS).orEmpty().contains("mode own page"))
        }
    }

    @Test
    fun aPasskeyPageOffersThePasswordPageAndHandsThatBack() {
        // preview.78: Facebook's passkey screen. Its Password page button returns so the next way opens clean.
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val intent = signInPlainIntent(context, FB_SIGN_IN_SITE, 1)
        Robolectric.buildActivity(SignInPlainActivity::class.java, intent).setup().use { controller ->
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()
            val row = activity.window.decorView.findViewWithTag<android.view.View>("fb-plain-passkey")
            assertEquals(android.view.View.GONE, row.visibility)
            activity.showPasskeyRow(true)
            assertEquals(android.view.View.VISIBLE, row.visibility)
            activity.window.decorView.findViewWithTag<Button>("fb-plain-password-page").performClick()
            assertTrue(activity.isFinishing)
            assertEquals(Activity.RESULT_CANCELED, shadowOf(activity).resultCode)
            assertTrue(shadowOf(activity).resultIntent.getBooleanExtra(SignInPlainActivity.EXTRA_PASSWORD_PAGE, false))
        }
    }

    @Test
    fun anUnknownSiteClosesAtOnce() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val intent = Intent(context, SignInPlainActivity::class.java).putExtra(SignInPlainActivity.EXTRA_SITE, "nope")
        Robolectric.buildActivity(SignInPlainActivity::class.java, intent).setup().use { controller ->
            assertTrue(controller.get().isFinishing)
        }
    }

    private inline fun <reified T : android.view.View> android.view.View.findViewWithType(): T? =
        findFirst(this, T::class.java)

    private fun <T : android.view.View> findFirst(view: android.view.View, type: Class<T>): T? {
        if (type.isInstance(view)) return type.cast(view)
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) findFirst(view.getChildAt(i), type)?.let { return it }
        }
        return null
    }
}
