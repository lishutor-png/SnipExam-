package com.example.domain.security

import java.net.URI
import java.util.Locale

/**
 * Controlled domain allowlist for SnipExam internal WebView.
 * Permits Google Forms, Microsoft Forms, and required Google/Microsoft SSO & static assets,
 * while strictly blocking external sites, non-HTTPS schemes, and APK/app deep links.
 */
object ExamUrlAllowlist {

    private val EXACT_ALLOWED_HOSTS = setOf(
        // Google Forms
        "docs.google.com",
        "forms.gle",
        "forms.google.com",
        // Google Authentication & Form Assets
        "accounts.google.com",
        "accounts.google.co.id",
        "accounts.youtube.com",
        "myaccount.google.com",
        "gds.google.com",
        "ssl.gstatic.com",
        "www.gstatic.com",
        "fonts.gstatic.com",
        "fonts.googleapis.com",
        "lh3.googleusercontent.com",
        "drive.google.com",
        "apis.google.com",
        "ogs.google.com",
        // Microsoft Forms
        "forms.office.com",
        "forms.microsoft.com",
        "forms.cloud.microsoft",
        "cdn.forms.office.net",
        "res.cdn.office.net",
        // Microsoft Authentication & Office 365 SSO
        "login.microsoftonline.com",
        "login.microsoft.com",
        "login.live.com",
        "login.windows.net",
        "sts.windows.net",
        "autologon.microsoftazuread-sso.com",
        "account.live.com",
        "account.microsoft.com",
        "aadcdn.msftauth.net",
        "aadcdn.msauth.net",
        "logincdn.msauth.net",
        "msftauth.net",
        "msauth.net"
    )

    private val ALLOWED_SUFFIX_DOMAINS = setOf(
        "googleusercontent.com",
        "gstatic.com",
        "msauth.net",
        "msftauth.net",
        "microsoftonline.com",
        "sharepoint.com",
        "forms.office.net",
        "cdn.office.net"
    )

    private val BLOCKED_FILE_REGEX = Regex(""".*\.(apk|aab|exe|msi|bat|sh|jar|dex)(?:$|[/?#&=%]).*""")

    fun isAllowedNavigationUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val trimmed = rawUrl.trim()
        if (trimmed == "about:blank") return true

        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "https") return false
        if (uri.userInfo != null) return false

        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
        if (host.isBlank()) return false

        val fullLower = trimmed.lowercase(Locale.ROOT)
        if (BLOCKED_FILE_REGEX.matches(fullLower)) {
            return false
        }

        if (host in EXACT_ALLOWED_HOSTS) {
            return true
        }

        return ALLOWED_SUFFIX_DOMAINS.any { suffix ->
            host == suffix || host.endsWith(".$suffix")
        }
    }
}
