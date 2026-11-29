package com.example

import com.example.domain.security.ExamUrlAllowlist
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExamUrlAllowlistTest {

    @Test
    fun `allows Google Forms, Microsoft Forms, and SSO auth domains`() {
        val allowed = listOf(
            "https://docs.google.com/forms/d/e/123/viewform",
            "https://forms.gle/abcdefg",
            "https://accounts.google.com/v3/signin/identifier",
            "https://accounts.google.co.id/ServiceLogin",
            "https://ssl.gstatic.com/accounts/ui/logo.png",
            "https://forms.office.com/Pages/ResponsePage.aspx?id=1",
            "https://forms.microsoft.com/r/abc",
            "https://forms.cloud.microsoft/r/abc",
            "https://login.microsoftonline.com/common/oauth2/v2.0/authorize",
            "https://login.microsoft.com/common/oauth2/v2.0/authorize",
            "https://account.microsoft.com/",
            "https://sts.windows.net/tenant/saml2",
            "https://login.live.com/login.srf",
            "https://aadcdn.msauth.net/shared/1.0/content/js/app.js",
            "about:blank"
        )

        allowed.forEach { url ->
            assertTrue("Expected allowed URL: $url", ExamUrlAllowlist.isAllowedNavigationUrl(url))
        }
    }

    @Test
    fun `blocks external sites spoofed domains non https schemes and apk downloads`() {
        val blocked = listOf(
            "https://www.google.com/search?q=jawaban",
            "https://play.google.com/store/apps",
            "https://www.youtube.com/watch?v=123",
            "https://chatgpt.com/",
            "https://evil-forms.office.com/r/phish",
            "https://docs.google.com.evil.com/forms",
            "https://drive.google.com/uc?id=1/app.apk",
            "http://docs.google.com/forms/d/e/123/viewform",
            "intent://scan/#Intent;end",
            "file:///sdcard/cheat.html",
            "market://details?id=com.whatsapp",
            "javascript:alert(1)",
            "",
            null
        )

        blocked.forEach { url ->
            assertFalse("Expected blocked URL: $url", ExamUrlAllowlist.isAllowedNavigationUrl(url))
        }
    }
}
