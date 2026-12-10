package com.example

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.example.portal.PortalConfig
import com.example.security.SecureCacheManager
import com.example.ui.theme.DocumentPortalTheme
import com.example.ui.theme.PortalBarDark
import com.example.ui.theme.PortalBarLight
import com.example.viewer.PdfViewerActivity

/**
 * Pending download details held while requesting legacy WRITE_EXTERNAL_STORAGE
 * permission on Android 9 (API 28) and older.
 */
private data class PendingDownload(
    val url: String,
    val userAgent: String,
    val contentDisposition: String?,
    val mimetype: String?
)

private sealed interface JsDialogState {
    val message: String
    val result: JsResult

    data class Confirm(override val message: String, override val result: JsResult) : JsDialogState
    data class Alert(override val message: String, override val result: JsResult) : JsDialogState
}

/**
 * Full-screen WebView wrapper for Document Portal.
 *
 * Key responsibilities:
 * - Edge-to-edge layout padded with system bars, display cutout, and IME insets.
 * - Persistent CookieManager cookies (for InfinityFree __test and PHP session cookies).
 * - No addJavascriptInterface (safe when rendering user-uploaded HTML inside iframes).
 * - External hosts and non-HTTPS schemes (mailto:, tel:) open with ACTION_VIEW.
 * - DownloadListener routes inline view-only PDFs (raw.php without dl=1) to the
 *   FLAG_SECURE in-app PdfViewerActivity, and sends real downloads (?dl=1) to DownloadManager.
 * - File uploads via ACTION_GET_CONTENT (single & multiple via ClipData).
 * - Bundled offline.html with app://retry reload and history cleanup once back online.
 */
class MainActivity : ComponentActivity() {

    private lateinit var portalUrl: String
    private lateinit var portalHost: String

    private var webView: WebView? = null
    private var savedWebViewBundle: Bundle? = null
    private var lastPortalUrl: String = ""
    private var clearHistoryOnNextLoad: Boolean = false

    private var pageProgress by mutableIntStateOf(0)
    private var activeJsDialog by mutableStateOf<JsDialogState?>(null)

    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingDownload: PendingDownload? = null

    // File upload chooser (ACTION_GET_CONTENT, supports single and multiple files)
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

    // Runtime WRITE_EXTERNAL_STORAGE request used ONLY on Android 9 (API 28) and older
    private val legacyStoragePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pending = pendingDownload
        pendingDownload = null
        if (pending == null) return@registerForActivityResult
        if (granted) {
            enqueuePublicDownload(pending)
        } else {
            Toast.makeText(
                this,
                getString(R.string.download_permission_denied),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Enable Chrome remote WebView debugging in debug builds only
        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true)
        }

        // Purge any leftover cached PDFs on launch
        SecureCacheManager.wipeAll(this)

        portalUrl = getString(R.string.portal_url)
        portalHost = PortalConfig.extractHost(portalUrl)
        lastPortalUrl = savedInstanceState?.getString(KEY_LAST_PORTAL_URL) ?: portalUrl
        savedWebViewBundle = savedInstanceState?.getBundle(KEY_WEBVIEW_STATE)

        // Required edge-to-edge setup for Android 15+ (targetSdk 35+)
        enableEdgeToEdge()

        // System Back button: walk WebView history; close app at the first page
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val wv = webView
                if (wv != null && wv.canGoBack() && wv.url != PortalConfig.OFFLINE_ASSET_URL) {
                    wv.goBack()
                } else {
                    finish()
                }
            }
        })

        setContent {
            val isDark = isSystemInDarkTheme()
            val barColor = if (isDark) PortalBarDark else PortalBarLight

            // Both #4357C9 and #0E1620 are dark backgrounds behind system bars, so use light bar icons
            SideEffect {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = false
                controller.isAppearanceLightNavigationBars = false
            }

            DocumentPortalTheme(darkTheme = isDark) {
                PortalRootScreen(
                    barBackgroundColor = barColor,
                    progress = pageProgress,
                    jsDialog = activeJsDialog,
                    onResolveJsDialog = { confirmed ->
                        val dialog = activeJsDialog ?: return@PortalRootScreen
                        activeJsDialog = null
                        if (confirmed) dialog.result.confirm() else dialog.result.cancel()
                    },
                    webViewFactory = { ctx -> createConfiguredWebView(ctx) }
                )
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(context: Context): WebView {
        val wv = WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )

            // Persist InfinityFree __test and PHP session cookies across app launches
            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(this, true)

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                // Keep local file & content provider access disabled for security
                allowFileAccess = false
                allowContentAccess = false
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                useWideViewPort = true
                loadWithOverviewMode = true
                // Identify the native app in the User-Agent string
                val baseUa = userAgentString.orEmpty()
                if (!baseUa.contains(PortalConfig.USER_AGENT_SUFFIX.trim())) {
                    userAgentString = baseUa + PortalConfig.USER_AGENT_SUFFIX
                }
            }
            // Deliberately NO addJavascriptInterface() because user-uploaded HTML runs in iframes.

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    // Only intercept main-frame navigations; allow iframes to load normally
                    if (!request.isForMainFrame) return false

                    val uri = request.url ?: return false
                    val urlStr = uri.toString()

                    // Offline "Try again" button navigates to app://retry
                    if (urlStr.equals(PortalConfig.RETRY_SCHEME_URL, ignoreCase = true)) {
                        clearHistoryOnNextLoad = true
                        view.loadUrl(lastPortalUrl.ifBlank { portalUrl })
                        return true
                    }

                    // Allow bundled offline page
                    if (urlStr == PortalConfig.OFFLINE_ASSET_URL) {
                        return false
                    }

                    // Stay inside the WebView for the portal's own HTTPS host
                    if (PortalConfig.isSamePortalHost(uri, portalHost)) {
                        return false
                    }

                    // Open external websites and non-HTTP schemes (mailto:, tel:, etc.) in system apps
                    openExternalUri(uri)
                    return true
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    if (!url.isNullOrBlank() && url != PortalConfig.OFFLINE_ASSET_URL) {
                        val uri = Uri.parse(url)
                        if (PortalConfig.isSamePortalHost(uri, portalHost)) {
                            lastPortalUrl = url
                        }
                    }
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    super.onPageFinished(view, url)
                    // Flush cookies to disk after every page load
                    CookieManager.getInstance().flush()

                    // Clear history after reconnecting from offline.html so Back won't return to it
                    if (clearHistoryOnNextLoad && url != PortalConfig.OFFLINE_ASSET_URL) {
                        clearHistoryOnNextLoad = false
                        view.clearHistory()
                    }
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError
                ) {
                    super.onReceivedError(view, request, error)
                    if (!request.isForMainFrame) return
                    val failedUrl = request.url?.toString().orEmpty()
                    if (failedUrl.equals(PortalConfig.RETRY_SCHEME_URL, ignoreCase = true)) return

                    if (PortalConfig.isSamePortalHost(request.url, portalHost)) {
                        lastPortalUrl = failedUrl
                    }
                    view.loadUrl(PortalConfig.OFFLINE_ASSET_URL)
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    super.onProgressChanged(view, newProgress)
                    pageProgress = newProgress
                }

                override fun onShowFileChooser(
                    webView: WebView,
                    filePathCallback: ValueCallback<Array<Uri>>,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    return launchFileUploadChooser(filePathCallback, fileChooserParams)
                }

                override fun onJsConfirm(
                    view: WebView,
                    url: String?,
                    message: String?,
                    result: JsResult
                ): Boolean {
                    activeJsDialog?.result?.cancel()
                    activeJsDialog = JsDialogState.Confirm(
                        message = message.orEmpty().ifBlank { "Are you sure?" },
                        result = result
                    )
                    return true
                }

                override fun onJsAlert(
                    view: WebView,
                    url: String?,
                    message: String?,
                    result: JsResult
                ): Boolean {
                    activeJsDialog?.result?.cancel()
                    activeJsDialog = JsDialogState.Alert(
                        message = message.orEmpty(),
                        result = result
                    )
                    return true
                }
            }

            // Route inline view-only PDFs to PdfViewerActivity; send regular downloads to DownloadManager
            setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
                CookieManager.getInstance().flush()
                if (PortalConfig.isInlinePdfRequest(url, mimetype, contentDisposition, portalHost)) {
                    // Open inline view-only PDF securely in-app without saving to Downloads
                    val referer = this.url ?: portalUrl
                    val title = PortalConfig.resolveDownloadFileName(url, contentDisposition, mimetype)
                    startActivity(
                        PdfViewerActivity.createIntent(
                            context = this@MainActivity,
                            pdfUrl = url,
                            refererUrl = referer,
                            userAgent = userAgent,
                            portalHost = portalHost,
                            title = title
                        )
                    )
                } else {
                    startDownloadWithPermissionCheck(
                        PendingDownload(
                            url = url,
                            userAgent = userAgent,
                            contentDisposition = contentDisposition,
                            mimetype = mimetype
                        )
                    )
                }
            }
        }

        webView = wv

        // Restore previous WebView state across process/config recreation, or load portal_url
        val restored = savedWebViewBundle?.let { bundle ->
            wv.restoreState(bundle) != null
        } ?: false
        savedWebViewBundle = null

        if (!restored) {
            wv.loadUrl(portalUrl)
        }
        return wv
    }

    private fun launchFileUploadChooser(
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: WebChromeClient.FileChooserParams?
    ): Boolean {
        pendingFileCallback?.onReceiveValue(null)
        pendingFileCallback = filePathCallback

        val allowMultiple =
            fileChooserParams?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE

        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, allowMultiple)
        }

        return try {
            fileChooserLauncher.launch(Intent.createChooser(intent, getString(R.string.app_name)))
            true
        } catch (_: Exception) {
            pendingFileCallback?.onReceiveValue(null)
            pendingFileCallback = null
            false
        }
    }

    private fun startDownloadWithPermissionCheck(download: PendingDownload) {
        // Request WRITE_EXTERNAL_STORAGE at runtime ONLY on Android 9 (API 28) and older
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingDownload = download
                legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                return
            }
        }
        enqueuePublicDownload(download)
    }

    private fun enqueuePublicDownload(download: PendingDownload) {
        try {
            val uri = Uri.parse(download.url)
            val filename = PortalConfig.resolveDownloadFileName(
                url = download.url,
                contentDisposition = download.contentDisposition,
                mimetype = download.mimetype
            )
            val cookies = CookieManager.getInstance().getCookie(download.url)
                ?: CookieManager.getInstance().getCookie(portalUrl)

            val request = DownloadManager.Request(uri).apply {
                setTitle(filename)
                setDescription(getString(R.string.app_name))
                if (!download.mimetype.isNullOrBlank()) {
                    setMimeType(download.mimetype)
                }
                if (!cookies.isNullOrBlank()) {
                    addRequestHeader("Cookie", cookies)
                }
                if (download.userAgent.isNotBlank()) {
                    addRequestHeader("User-Agent", download.userAgent)
                }
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
            }

            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
            Toast.makeText(this, getString(R.string.download_started, filename), Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.download_failed), Toast.LENGTH_SHORT).show()
        }
    }

    private fun openExternalUri(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.external_link_no_app), Toast.LENGTH_SHORT).show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_LAST_PORTAL_URL, lastPortalUrl)
        val wvBundle = Bundle()
        webView?.saveState(wvBundle)
        outState.putBundle(KEY_WEBVIEW_STATE, wvBundle)
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        activeJsDialog?.result?.cancel()
        activeJsDialog = null
        pendingFileCallback?.onReceiveValue(null)
        pendingFileCallback = null
        webView?.apply {
            stopLoading()
            destroy()
        }
        webView = null
        super.onDestroy()
    }

    companion object {
        private const val KEY_WEBVIEW_STATE = "webview_state"
        private const val KEY_LAST_PORTAL_URL = "last_portal_url"
    }
}

@Composable
private fun PortalRootScreen(
    barBackgroundColor: androidx.compose.ui.graphics.Color,
    progress: Int,
    jsDialog: JsDialogState?,
    onResolveJsDialog: (Boolean) -> Unit,
    webViewFactory: (Context) -> WebView
) {
    // JS confirm / alert Material 3 dialog
    jsDialog?.let { dialog ->
        AlertDialog(
            onDismissRequest = { onResolveJsDialog(false) },
            title = {
                Text(
                    text = if (dialog is JsDialogState.Confirm) {
                        stringResource(R.string.dialog_confirm_title)
                    } else {
                        stringResource(R.string.dialog_alert_title)
                    },
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = { Text(text = dialog.message, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                Button(
                    onClick = { onResolveJsDialog(true) },
                    modifier = Modifier.testTag("js_dialog_confirm")
                ) {
                    Text(
                        text = if (dialog is JsDialogState.Confirm) {
                            stringResource(R.string.action_confirm)
                        } else {
                            stringResource(R.string.action_ok)
                        }
                    )
                }
            },
            dismissButton = if (dialog is JsDialogState.Confirm) {
                {
                    TextButton(
                        onClick = { onResolveJsDialog(false) },
                        modifier = Modifier.testTag("js_dialog_cancel")
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            } else {
                null
            }
        )
    }

    // Root edge-to-edge container: #4357C9 behind bars in Light mode, #0E1620 in Dark mode,
    // padded with system bars + display cutout + IME (keyboard) insets.
    val insets = WindowInsets.systemBars
        .union(WindowInsets.displayCutout)
        .union(WindowInsets.ime)

    val bgArgb = MaterialTheme.colorScheme.background.toArgb()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(barBackgroundColor)
            .windowInsetsPadding(insets)
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .testTag("portal_fullscreen_webview"),
            factory = { ctx ->
                webViewFactory(ctx).apply {
                    setBackgroundColor(bgArgb)
                }
            }
        )

        // Thin top loading progress bar visible while pages load
        AnimatedVisibility(
            visible = progress in 1..99,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
        ) {
            LinearProgressIndicator(
                progress = { progress.coerceIn(0, 100) / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .testTag("portal_top_progress"),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
        }
    }
}
