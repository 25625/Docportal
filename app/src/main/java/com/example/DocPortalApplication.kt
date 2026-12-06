package com.example

import android.app.Application
import com.example.security.SecureCacheManager

class DocPortalApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Always purge any leftover temporary viewer files on app startup.
        SecureCacheManager.wipeAll(this)
    }
}
