package com.drivelift.app.feature.savelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Phone test of preview.68 (13 December 2026): the Instagram sign-in page stayed white on a Pixel 8
 * Pro. The web view blocked every non-Instagram navigation, frames included, and nothing noticed a
 * page that finished but drew nothing. These rules are shared by the Instagram and Facebook pages.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SignInPageTest {
    @Test
    fun onlyTheTopPageIsHeldToTheSiteAndFramesMayLoad() {
        val own = ::isInstagramAddress
        assertEquals(SignInNavigation.ALLOW, signInNavigation("https://www.instagram.com/accounts/login/", true, own))
        assertEquals(SignInNavigation.BLOCK, signInNavigation("https://evil.example/", true, own))
        assertEquals(SignInNavigation.ALLOW, signInNavigation("https://www.facebook.com/instagram/login_sync/", false, own))
        assertEquals(SignInNavigation.ALLOW, signInNavigation("about:blank", false, own))
        assertEquals(SignInNavigation.BLOCK, signInNavigation("intent://instagram.com/#Intent;scheme=instagram;end", false, own))
        assertEquals(SignInNavigation.BLOCK, signInNavigation("instagram://user", true, own))
        assertEquals(SignInNavigation.BLOCK, signInNavigation("http://www.instagram.com/", true, own))
    }

    @Test
    fun facebookPagesStayOnFacebook() {
        assertTrue(isFacebookAddress("https://m.facebook.com/login/"))
        assertTrue(isFacebookAddress("https://www.facebook.com/checkpoint/"))
        assertFalse(isFacebookAddress("https://facebook.com.evil.example/"))
        assertFalse(isFacebookAddress("http://m.facebook.com/login/"))
    }

    @Test
    fun aFinishedPageWithNoFieldAndHardlyAnyTextIsBlank() {
        assertTrue(signInPageLooksBlank(inputCount = 0, textLength = 0))
        assertTrue(signInPageLooksBlank(inputCount = 0, textLength = 5))
        assertFalse(signInPageLooksBlank(inputCount = 2, textLength = 0))
        assertFalse(signInPageLooksBlank(inputCount = 0, textLength = 400))
    }

    @Test
    fun theProbeAnswerIsReadOrIgnored() {
        assertEquals(SignInProbe(2, 315), parseSignInRenderProbe("\"2,315\""))
        // preview.70 on the Pixel 8 Pro: Facebook's form was on the page (2 fields) but not shown.
        assertEquals(SignInProbe(2, 151, shownFields = 0, pageHidden = false), parseSignInRenderProbe("\"2,151,0,0\""))
        assertEquals(SignInProbe(2, 151, shownFields = 2, pageHidden = true), parseSignInRenderProbe("\"2,151,2,1\""))
        assertNull(parseSignInRenderProbe("\"2,151,0\""))
        assertEquals(
            SignInProbe(2, 97, 2, false, 412, 718, "under-div#splash"),
            parseSignInRenderProbe("\"2,97,2,0,412,718,under-div#splash\""),
        )
        // Anything odd in the covering element's name is dropped.
        assertEquals("under-divx", parseSignInRenderProbe("\"2,97,2,0,412,718,under-div<x>\"")?.firstFieldTop)
        assertNull(parseSignInRenderProbe("\"2,97,2,0,412,x,self\""))
        assertNull(parseSignInRenderProbe("null"))
        // preview.78: the probe also says when the page asks for a passkey with no text box shown.
        assertTrue(parseSignInRenderProbe("\"0,311,0,0,620,1050,none,1\"")!!.passkeyScreen)
        assertFalse(parseSignInRenderProbe("\"4,830,2,0,448,743,self,0\"")!!.passkeyScreen)
        assertFalse(parseSignInRenderProbe("\"2,97,2,0,412,718,self\"")!!.passkeyScreen)
        assertNull(parseSignInRenderProbe("\"a,b\""))
    }

    @Test
    fun ownScreenKnowsInstagramAndFacebookAndThePageHelperFillsOnlyWhatIsMissing() {
        assertEquals(IG_SIGN_IN_SITE, signInSiteForTag("ig")?.first)
        assertEquals(FB_SIGN_IN_SITE, signInSiteForTag("fb")?.first)
        assertEquals(X_SIGN_IN_SITE, signInSiteForTag("x")?.first)
        assertNull(signInSiteForTag(null))
        assertFalse(signInSiteForTag("fb")!!.second(null))
        assertTrue(SIGN_IN_PAGE_HELPERS.contains("if(!n.credentials)"))
        // Passkeys cannot work in the web view: the helper hides them and turns passkey requests down.
        assertTrue(SIGN_IN_PAGE_HELPERS.contains("delete w.PublicKeyCredential"))
        assertTrue(SIGN_IN_PAGE_HELPERS.contains("'NotAllowedError'"))
        assertTrue(SIGN_IN_PAGE_HELPERS.contains("a.publicKey"))
        assertFalse(SIGN_IN_RENDER_PROBE.contains(".value"))
    }

    @Test
    fun retryOpensTheSignInADifferentWayEachTime() {
        val first = IG_SIGN_IN_SITE.entryUrl(0)
        val second = IG_SIGN_IN_SITE.entryUrl(1)
        assertEquals("https://www.instagram.com/accounts/login/", first)
        assertTrue(second != first)
        assertEquals(first, IG_SIGN_IN_SITE.entryUrl(IG_SIGN_IN_SITE.entryUrls.size))
        assertEquals("https://m.facebook.com/login/", FB_SIGN_IN_SITE.entryUrl(0))
        // Every Instagram attempt opens a sign-in address, never the landing page (preview.70 showed
        // its "Open Instagram" page instead of the form).
        for (i in 0 until 3) assertTrue(IG_SIGN_IN_SITE.entryUrl(i).startsWith("https://www.instagram.com/accounts/login/"))
        assertEquals("https://www.facebook.com/login/", FB_SIGN_IN_SITE.entryUrl(1))
        for (i in 0 until 4) assertTrue(isFacebookAddress(FB_SIGN_IN_SITE.entryUrl(i)))
    }

    @Test
    fun facebookNeverOpensUnderTheWebViewsOwnName() {
        // preview.72 phone test: Facebook's phone page stopped with a script error under the web view's name.
        // preview.78: the computer page looped on its passkey screen, so the phone page comes first.
        assertEquals(SignInIdentity.CHROME_PHONE, FB_SIGN_IN_SITE.identity(0))
        assertEquals(SignInIdentity.CHROME_COMPUTER, FB_SIGN_IN_SITE.identity(1))
        for (i in 0 until 4) assertTrue(FB_SIGN_IN_SITE.identity(i) != SignInIdentity.WEB_VIEW)
        assertNull(IG_SIGN_IN_SITE.identity(0))
        val webView = "Mozilla/5.0 (Linux; Android 16; Pixel 8 Pro Build/BP2A; wv) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Version/4.0 Chrome/159.0.8154.58 Mobile Safari/537.36"
        val phone = signInUserAgent(SignInIdentity.CHROME_PHONE, webView)
        assertFalse(phone.contains("; wv"))
        assertFalse(phone.contains("Version/4.0"))
        assertTrue(phone.contains("Chrome/159.0.8154.58 Mobile"))
        val computer = signInUserAgent(SignInIdentity.CHROME_COMPUTER, webView)
        assertTrue(computer.contains("Windows NT 10.0"))
        assertFalse(computer.contains("Mobile"))
        assertEquals(webView, signInUserAgent(SignInIdentity.WEB_VIEW, webView))
        assertEquals("standard, computer Chrome identity", signInModeLabel(SignInRenderMode.STANDARD_WEBVIEW, SignInIdentity.CHROME_COMPUTER))
        assertEquals("own page, standard, Chrome identity", signInModeLabel(SignInRenderMode.OWN_PAGE, SignInIdentity.CHROME_PHONE))
        assertEquals("software, computer Chrome identity", signInModeLabel(SignInRenderMode.SOFTWARE_CHROME, SignInIdentity.CHROME_COMPUTER))
        assertEquals("software, web view identity", signInModeLabel(SignInRenderMode.SOFTWARE_WEBVIEW, null))
    }

    @Test
    fun theDiagnosticLineSaysWhatHappenedWithoutAnyPathOrQuery() {
        assertEquals("No answer from Instagram", signInDiagnostic("Instagram", null, null, false))
        assertEquals(
            "Instagram answered HTTP 429; the page loaded but showed nothing; DriveLift kept the page from leaving for intent://x",
            signInDiagnostic("Instagram", 429, signInShortAddress("intent://x/y?secret=1"), true),
        )
        assertEquals("https://evil.example", signInShortAddress("https://evil.example/path?token=abc"))
        assertEquals(
            "Uncaught TypeError: x is not a function at static.cdninstagram.com:1",
            signInShortError("Uncaught TypeError: x is not a function at https://static.cdninstagram.com/rsrc.php/v3/a.js?x=1:1"),
        )
        // The first error is shown whole (preview.71 cut Facebook's at "reading 'get…"); later ones shorter.
        assertEquals(SIGN_IN_FULL_ERROR, signInShortError("e".repeat(400)).length)
        assertEquals(70, signInShortError("e".repeat(200), SIGN_IN_SHORT_ERROR).length)
        val whole = "Uncaught TypeError: Cannot read properties of undefined (reading 'getItem')"
        assertEquals(whole, signInShortError(whole))
        assertEquals("$whole (www.instagram.com)", signInScriptError(whole, "https://www.instagram.com/accounts/login/?next=x", 0))
        assertEquals(whole, signInScriptError(whole, null, 3))
    }

    @Test
    fun facebookStartsEveryAttemptCleanAndTheProbeLooksForPasskeys() {
        // preview.78: a remembered account sent Facebook straight to its passkey screen.
        assertTrue(FB_SIGN_IN_SITE.startClean)
        assertFalse(IG_SIGN_IN_SITE.startClean)
        assertTrue(SIGN_IN_RENDER_PROBE.contains("/passkey/i"))
        assertTrue(SIGN_IN_RENDER_PROBE.contains("s===0"))
    }

    @Test
    fun anOldDrewBlankReadingIsLeftOutOnceThePageShows() {
        // preview.78 showed "web view drew blank (our grey)" beside a page that was plainly drawn.
        fun line(screen: SignInScreenState) = signInStatusLine(
            "page finished", "m.facebook.com", 1344, 2229, null, screen, SignInRenderMode.STANDARD_WEBVIEW, "159",
            webViewDrew = SignInScreenState.BLANK, webViewColour = "our grey: the page drew nothing",
        )
        assertFalse(line(SignInScreenState.VISIBLE).contains("web view drew blank"))
        assertTrue(line(SignInScreenState.BLANK).contains("web view drew blank"))
    }
}
