package com.example

import android.app.Application
import com.example.security.SecureCacheManager
import java.io.File

class DocPortalApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Always purge any leftover temporary viewer files on app startup.
        SecureCacheManager.wipeAll(this)
        // Pre-create WebView Code Cache directories so Chromium does not hit
        // SimpleBackendImpl directory-creation errors on cold start.
        ensureWebViewCacheDirs()
    }

    private fun ensureWebViewCacheDirs() {
        try {
            val codeCache = File(cacheDir, "WebView/Default/HTTP Cache/Code Cache")
            File(codeCache, "js").mkdirs()
            File(codeCache, "wasm").mkdirs()
        } catch (_: Exception) {
            // Best-effort pre-creation
        }
    }
}
