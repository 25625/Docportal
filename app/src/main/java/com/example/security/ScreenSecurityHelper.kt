package com.example.security

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import com.example.BuildConfig
import java.util.Locale

/**
 * Enforces WindowManager.LayoutParams.FLAG_SECURE on every Activity to block
 * screenshots, screen recording, and recent-apps previews.
 *
 * Always enforced on all release builds and all physical Android devices.
 * Relaxed only for debug builds running inside an emulator so browser-based
 * streaming emulator previews (which rely on screen capture) remain visible
 * instead of rendering a black screen.
 */
object ScreenSecurityHelper {

    fun applyScreenSecurity(activity: Activity) {
        val allowPreviewInDebugEmulator = BuildConfig.DEBUG && isEmulator()
        if (!allowPreviewInDebugEmulator) {
            activity.window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE
            )
        }
    }

    private fun isEmulator(): Boolean {
        val fingerprint = Build.FINGERPRINT.lowercase(Locale.US)
        val model = Build.MODEL.lowercase(Locale.US)
        val hardware = Build.HARDWARE.lowercase(Locale.US)
        val product = Build.PRODUCT.lowercase(Locale.US)
        val device = Build.DEVICE.lowercase(Locale.US)
        val brand = Build.BRAND.lowercase(Locale.US)
        val manufacturer = Build.MANUFACTURER.lowercase(Locale.US)

        return fingerprint.startsWith("generic") ||
            fingerprint.startsWith("unknown") ||
            fingerprint.contains("emulator") ||
            model.contains("google_sdk") ||
            model.contains("emulator") ||
            model.contains("android sdk built for") ||
            model.contains("cuttlefish") ||
            hardware.contains("goldfish") ||
            hardware.contains("ranchu") ||
            hardware.contains("cutf") ||
            product.contains("sdk_gphone") ||
            product.contains("sdk_x86") ||
            product.contains("sdk_arm") ||
            product.contains("emulator") ||
            product.contains("vsoc") ||
            product.contains("aosp_cf") ||
            device.contains("vsoc") ||
            device.contains("emu64") ||
            manufacturer.contains("genymotion") ||
            (brand.startsWith("generic") && device.startsWith("generic"))
    }
}
