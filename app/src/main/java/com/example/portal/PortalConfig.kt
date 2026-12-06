package com.example.portal

import android.net.Uri
import java.net.URLEncoder

/**
 * Security allowlist and URL builders for Document Portal.
 */
object PortalConfig {
    const val ALLOWED_HOST = "testingsurya.freedev.app"
    const val PORTAL_BASE_URL = "https://testingsurya.freedev.app/docs/"
    const val OFFLINE_ASSET_URL = "file:///android_asset/offline.html"

    fun isAllowedPortalUrl(uri: Uri?): Boolean {
        if (uri == null) return false
        val scheme = uri.scheme?.lowercase() ?: return false
        val host = uri.host?.lowercase() ?: return false
        return scheme == "https" && host == ALLOWED_HOST
    }

    /**
     * Returns the document slug when [uri] points to view.php?p=<slug> on the allowed host.
     */
    fun extractViewSlug(uri: Uri?): String? {
        if (!isAllowedPortalUrl(uri)) return null
        val path = uri?.path?.lowercase().orEmpty()
        if (!path.endsWith("/view.php") && path != "/view.php" && !path.contains("view.php")) {
            return null
        }
        val slug = uri?.getQueryParameter("p")?.trim().orEmpty()
        if (slug.isEmpty() || slug.length > 256) return null
        return slug
    }

    /**
     * Returns true when [uri] targets a direct raw download endpoint (raw.php or dl=1).
     */
    fun isBlockedDownloadUrl(uri: Uri?): Boolean {
        if (uri == null) return false
        val path = uri.path?.lowercase().orEmpty()
        if (path.contains("raw.php")) return true
        val dl = uri.getQueryParameter("dl")?.lowercase()
        val download = uri.getQueryParameter("download")?.lowercase()
        return dl == "1" || dl == "true" || download == "1" || download == "true"
    }

    fun buildViewUrl(slug: String): String {
        val encoded = URLEncoder.encode(slug, "UTF-8")
        return "${PORTAL_BASE_URL}view.php?p=$encoded"
    }

    fun buildRawUrl(slug: String, withDownloadFlag: Boolean): String {
        val encoded = URLEncoder.encode(slug, "UTF-8")
        return if (withDownloadFlag) {
            "${PORTAL_BASE_URL}raw.php?p=$encoded&dl=1"
        } else {
            "${PORTAL_BASE_URL}raw.php?p=$encoded"
        }
    }
}
