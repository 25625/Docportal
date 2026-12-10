package com.example

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.portal.PortalConfig
import com.example.portal.PortalScreen
import com.example.portal.PortalViewModel
import com.example.portal.WebViewHolder
import com.example.security.ScreenSecurityHelper
import com.example.security.SecureCacheManager
import com.example.ui.theme.DocumentPortalTheme
import com.example.viewer.DocumentViewerActivity

class MainActivity : ComponentActivity() {

    private val viewModel: PortalViewModel by viewModels()
    private val webViewHolder = WebViewHolder()
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null
    private var lastBackPressedAtMs: Long = 0L

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = pendingFileCallback
        pendingFileCallback = null
        if (callback == null) return@registerForActivityResult

        if (result.resultCode != Activity.RESULT_OK || result.data == null) {
            callback.onReceiveValue(null)
            return@registerForActivityResult
        }

        val data = result.data!!
        val uris = mutableListOf<Uri>()
        val clipData = data.clipData
        if (clipData != null) {
            for (i in 0 until clipData.itemCount) {
                clipData.getItemAt(i)?.uri?.let { uris.add(it) }
            }
        } else {
            data.data?.let { uris.add(it) }
        }

        callback.onReceiveValue(if (uris.isNotEmpty()) uris.toTypedArray() else null)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Enforce FLAG_SECURE on all physical devices and release builds
        ScreenSecurityHelper.applyScreenSecurity(this)

        // Wipe any leftover temporary viewer files on startup
        SecureCacheManager.wipeAll(this)

        enableEdgeToEdge()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val webView = webViewHolder.webView
                if (webView != null && webView.canGoBack() && webView.url != PortalConfig.OFFLINE_ASSET_URL) {
                    webView.goBack()
                    return
                }
                val now = System.currentTimeMillis()
                if (now - lastBackPressedAtMs < 2000L) {
                    finish()
                } else {
                    lastBackPressedAtMs = now
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.portal_back_exit_hint),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        })

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val darkTheme = uiState.darkModeOverride ?: systemDark

            SideEffect {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }

            DocumentPortalTheme(darkTheme = darkTheme) {
                PortalScreen(
                    viewModel = viewModel,
                    isDarkTheme = darkTheme,
                    webViewHolder = webViewHolder,
                    onOpenDocument = { slug, refererUrl, userAgent ->
                        val intent = DocumentViewerActivity.createIntent(
                            context = this@MainActivity,
                            slug = slug,
                            refererUrl = refererUrl,
                            userAgent = userAgent,
                            darkModeOverride = uiState.darkModeOverride
                        )
                        startActivity(intent)
                    },
                    onShowFileChooser = { callback, params ->
                        launchZeroPermissionFileChooser(callback, params)
                    }
                )
            }
        }
    }

    private fun launchZeroPermissionFileChooser(
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: WebChromeClient.FileChooserParams?
    ): Boolean {
        // Cancel any previous pending callback so WebView never freezes
        pendingFileCallback?.onReceiveValue(null)
        pendingFileCallback = filePathCallback

        val allowMultiple =
            fileChooserParams?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE

        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, allowMultiple)
            val acceptTypes = fileChooserParams?.acceptTypes
                ?.filter { it.isNotBlank() && it.contains("/") }
                ?.toTypedArray()
            if (!acceptTypes.isNullOrEmpty()) {
                putExtra(Intent.EXTRA_MIME_TYPES, acceptTypes)
            }
        }

        return try {
            fileChooserLauncher.launch(intent)
            true
        } catch (_: Exception) {
            pendingFileCallback?.onReceiveValue(null)
            pendingFileCallback = null
            false
        }
    }

    /** The viewer sends people here (e.g. to the Spec library to request access). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val target = intent.data ?: return
        if (PortalConfig.isAllowedPortalUrl(target)) {
            webViewHolder.webView?.loadUrl(target.toString())
        }
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        pendingFileCallback?.onReceiveValue(null)
        pendingFileCallback = null
        webViewHolder.webView?.apply {
            stopLoading()
            destroy()
        }
        webViewHolder.webView = null
        super.onDestroy()
    }
}
