package com.example.portal

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.JsResult
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.LocalLibrary
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.LocalLibrary
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.example.R
import kotlinx.coroutines.launch

/**
 * Bridge exposed to the portal WebView and offline.html.
 */
class PortalJsBridge(
    private val onOpenDocument: (slug: String) -> Unit,
    private val onRetryConnection: () -> Unit,
    private val onBlockedDownload: () -> Unit,
    private val onBlockedExternal: () -> Unit,
    private val onStateChanged: (section: String, loggedIn: Boolean, isAdmin: Boolean, title: String, requests: Int) -> Unit,
    private val onScrollStateChanged: (canPullToRefresh: Boolean) -> Unit
) {
    @JavascriptInterface
    fun openDocument(slug: String) {
        val cleaned = slug.trim()
        if (cleaned.isNotEmpty()) {
            onOpenDocument(cleaned)
        }
    }

    @JavascriptInterface
    fun retryConnection() {
        onRetryConnection()
    }

    @JavascriptInterface
    fun notifyBlockedDownload() {
        onBlockedDownload()
    }

    @JavascriptInterface
    fun notifyBlockedExternal() {
        onBlockedExternal()
    }

    @JavascriptInterface
    fun onPortalStateChanged(section: String, loggedIn: Boolean, isAdmin: Boolean, title: String, requests: Int) {
        onStateChanged(section, loggedIn, isAdmin, title, requests)
    }

    @JavascriptInterface
    fun onScrollStateChanged(canPullToRefresh: Boolean) {
        onScrollStateChanged.invoke(canPullToRefresh)
    }
}

/**
 * Scroll-safe SwipeRefreshLayout for WebView:
 * - Only allows pull-to-refresh when a touch gesture starts strictly at the very top.
 * - Immediately yields to WebView for upward drags, horizontal/diagonal drags, and multi-touch.
 * - Requires a deliberate vertical pull so normal scrolling never triggers accidental refreshes.
 */
private class PortalSwipeRefreshLayout(context: Context) : SwipeRefreshLayout(context) {
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var gestureStartedAtTop = false
    private var gestureBlocked = false

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                gestureBlocked = false
                gestureStartedAtTop = isEnabled && !isRefreshing && !canChildScrollUp()
                if (gestureStartedAtTop) {
                    super.onInterceptTouchEvent(ev)
                }
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (!gestureStartedAtTop || gestureBlocked || !isEnabled || isRefreshing) {
                    return false
                }
                if (ev.pointerCount > 1) {
                    gestureBlocked = true
                    return false
                }
                val dx = kotlin.math.abs(ev.x - downX)
                val dy = ev.y - downY
                if (dy < -touchSlop) {
                    // User is scrolling down the page (finger dragging upward)
                    gestureBlocked = true
                    return false
                }
                if (dx > touchSlop && dy < dx * 2.5f) {
                    // Horizontal or diagonal gesture (e.g. wide table scroll)
                    gestureBlocked = true
                    return false
                }
                if (dy < touchSlop * 3f) {
                    return false
                }
                if (canChildScrollUp()) {
                    gestureBlocked = true
                    return false
                }
                return super.onInterceptTouchEvent(ev)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val hadStarted = gestureStartedAtTop
                gestureStartedAtTop = false
                gestureBlocked = false
                return if (hadStarted) super.onInterceptTouchEvent(ev) else false
            }

            else -> {
                if (ev.pointerCount > 1) {
                    gestureBlocked = true
                    return false
                }
                return if (gestureStartedAtTop && !gestureBlocked) {
                    super.onInterceptTouchEvent(ev)
                } else {
                    false
                }
            }
        }
    }
}

/**
 * Opens a link that is not part of the portal (another website, mailto:, tel:) in the
 * matching app on the phone, usually the browser.
 */
fun openOutsideApp(context: Context, uri: Uri, onNoApp: () -> Unit) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        onNoApp()
    }
}

fun isNetworkAvailable(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        ?: return true
    val active = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(active) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

@Composable
fun PortalScreen(
    viewModel: PortalViewModel,
    isDarkTheme: Boolean,
    webViewHolder: WebViewHolder,
    onOpenDocument: (slug: String, refererUrl: String, userAgent: String) -> Unit,
    onShowFileChooser: (
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: WebChromeClient.FileChooserParams?
    ) -> Boolean
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current

    val downloadBlockedMsg = stringResource(R.string.security_download_blocked)
    val externalBlockedMsg = stringResource(R.string.security_external_blocked)

    // Close sidebar drawer cleanly if user signs out or goes offline
    LaunchedEffect(uiState.isLoggedIn, uiState.isOffline) {
        if ((!uiState.isLoggedIn || uiState.isOffline) && drawerState.isOpen) {
            drawerState.close()
        }
    }

    // Intercept system Back press to close the sidebar drawer first
    BackHandler(enabled = drawerState.isOpen) {
        coroutineScope.launch { drawerState.close() }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearMessage()
        }
    }

    // Immediately sync the live WebView page whenever user toggles Light / Dark mode
    LaunchedEffect(isDarkTheme) {
        webViewHolder.isDarkTheme = isDarkTheme
        webViewHolder.webView?.evaluateJavascript(
            PortalHardeningScripts.buildThemeSyncJs(isDarkTheme),
            null
        )
    }

    // JS Confirm / Alert Material 3 Dialog
    uiState.jsDialog?.let { dialogReq ->
        AlertDialog(
            onDismissRequest = { viewModel.resolveJsDialog(confirmed = false) },
            title = {
                Text(
                    text = if (dialogReq is JsDialogRequest.Confirm) {
                        stringResource(R.string.dialog_confirm_title)
                    } else {
                        stringResource(R.string.dialog_alert_title)
                    },
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Text(
                    text = dialogReq.message,
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.resolveJsDialog(confirmed = true) },
                    modifier = Modifier.testTag("js_dialog_confirm")
                ) {
                    Text(
                        text = if (dialogReq is JsDialogRequest.Confirm) {
                            stringResource(R.string.action_confirm)
                        } else {
                            stringResource(R.string.action_ok)
                        }
                    )
                }
            },
            dismissButton = if (dialogReq is JsDialogRequest.Confirm) {
                {
                    TextButton(
                        onClick = { viewModel.resolveJsDialog(confirmed = false) },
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

    val navigateToSection: (PortalSection) -> Unit = { section ->
        viewModel.onSelectSection(section)
        coroutineScope.launch { drawerState.close() }
        val webView = webViewHolder.webView
        if (webView != null) {
            if (uiState.isOffline || webView.url == PortalConfig.OFFLINE_ASSET_URL) {
                if (isNetworkAvailable(context)) {
                    webView.loadUrl(PortalConfig.PORTAL_BASE_URL)
                }
            } else {
                val path = when (section) {
                    PortalSection.OVERVIEW -> "home.php"
                    PortalSection.DOCUMENTS -> "dashboard.php"
                    PortalSection.SPEC_LIBRARY -> "library.php"
                    PortalSection.REQUESTS -> "requests.php"
                    PortalSection.ACCOUNT -> "account.php"
                    PortalSection.USERS -> "admin/users.php"
                    PortalSection.GROUPS -> "admin/groups.php"
                    PortalSection.ACTIVITY_LOG -> "admin/log.php"
                }
                webView.loadUrl(PortalConfig.PORTAL_BASE_URL + path)
            }
        }
    }

    val primaryColorInt = MaterialTheme.colorScheme.primary.toArgb()
    val surfaceColorInt = MaterialTheme.colorScheme.surface.toArgb()
    val backgroundColorInt = MaterialTheme.colorScheme.background.toArgb()
    val showMenuControls = uiState.isLoggedIn && !uiState.isOffline

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            PortalSidebarDrawer(
                activeSection = uiState.activeSection,
                isAdmin = uiState.isAdmin,
                requestsWaiting = uiState.requestsWaiting,
                isDarkTheme = isDarkTheme,
                onSelectSection = navigateToSection,
                onToggleDarkMode = { viewModel.toggleDarkMode(isDarkTheme) },
                onSignOut = {
                    coroutineScope.launch { drawerState.close() }
                    viewModel.onSignedOut()
                    webViewHolder.webView?.evaluateJavascript(
                        "window.__dpNavigateSection && window.__dpNavigateSection('logout');",
                        null
                    )
                }
            )
        }
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                PortalTopBar(
                    showHamburger = showMenuControls,
                    isDarkTheme = isDarkTheme,
                    isLoading = uiState.isLoading,
                    progress = uiState.progress,
                    isOffline = uiState.isOffline,
                    onOpenDrawer = {
                        coroutineScope.launch { drawerState.open() }
                    },
                    onRefreshClick = {
                        val webView = webViewHolder.webView
                        if (webView != null) {
                            if (isNetworkAvailable(context)) {
                                viewModel.setRefreshing(true)
                                if (uiState.isOffline || webView.url == PortalConfig.OFFLINE_ASSET_URL) {
                                    webView.loadUrl(PortalConfig.PORTAL_BASE_URL)
                                } else {
                                    webView.reload()
                                }
                            } else {
                                webView.loadUrl(PortalConfig.OFFLINE_ASSET_URL)
                                viewModel.onOfflineDetected()
                            }
                        }
                    },
                    onToggleTheme = { viewModel.toggleDarkMode(isDarkTheme) }
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .windowInsetsPadding(WindowInsets.navigationBars)
            ) {
                AndroidView(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("portal_webview_container"),
                    factory = { ctx ->
                        createSecurePortalSwipeWebView(
                            context = ctx,
                            primaryColorInt = primaryColorInt,
                            surfaceColorInt = surfaceColorInt,
                            backgroundColorInt = backgroundColorInt,
                            viewModel = viewModel,
                            webViewHolder = webViewHolder,
                            downloadBlockedMsg = downloadBlockedMsg,
                            externalBlockedMsg = externalBlockedMsg,
                            onOpenDocument = onOpenDocument,
                            onShowFileChooser = onShowFileChooser
                        )
                    },
                    update = { swipeLayout ->
                        swipeLayout.setColorSchemeColors(primaryColorInt)
                        swipeLayout.setProgressBackgroundColorSchemeColor(surfaceColorInt)
                        webViewHolder.isDarkTheme = isDarkTheme
                        webViewHolder.webView?.setBackgroundColor(backgroundColorInt)
                        val isViewPage = uiState.currentUrl.contains("view.php", ignoreCase = true)
                        if (swipeLayout.isEnabled != !isViewPage) {
                            swipeLayout.isEnabled = !isViewPage
                        }
                        if (swipeLayout.isRefreshing != uiState.isRefreshing) {
                            swipeLayout.isRefreshing = uiState.isRefreshing
                        }
                    }
                )
            }
        }
    }
}

class WebViewHolder {
    var webView: WebView? = null
    var swipeRefreshLayout: SwipeRefreshLayout? = null
    var isDarkTheme: Boolean = false
    @Volatile
    var canPullToRefresh: Boolean = false
}

@SuppressLint("SetJavaScriptEnabled")
private fun createSecurePortalSwipeWebView(
    context: Context,
    primaryColorInt: Int,
    surfaceColorInt: Int,
    backgroundColorInt: Int,
    viewModel: PortalViewModel,
    webViewHolder: WebViewHolder,
    downloadBlockedMsg: String,
    externalBlockedMsg: String,
    onOpenDocument: (slug: String, refererUrl: String, userAgent: String) -> Unit,
    onShowFileChooser: (
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: WebChromeClient.FileChooserParams?
    ) -> Boolean
): SwipeRefreshLayout {
    val density = context.resources.displayMetrics.density
    val swipeLayout = PortalSwipeRefreshLayout(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        setColorSchemeColors(primaryColorInt)
        setProgressBackgroundColorSchemeColor(surfaceColorInt)
        setDistanceToTriggerSync((160 * density).toInt())
    }

    val webView = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        setBackgroundColor(backgroundColorInt)

        // Enable standard + third-party cookies for InfinityFree check & PHP DOCPORTAL session
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(this, true)

        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = false
            displayZoomControls = false
            setSupportZoom(false)
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
        }

        // Disable long-press copy/context menus except on editable text fields
        isHapticFeedbackEnabled = false
        setOnLongClickListener { view ->
            val wv = view as? WebView ?: return@setOnLongClickListener true
            val hitType = wv.hitTestResult.type
            hitType != WebView.HitTestResult.EDIT_TEXT_TYPE
        }

        // Strictly block all WebView downloads
        setDownloadListener { _, _, _, _, _ ->
            viewModel.showMessage(downloadBlockedMsg)
        }

        val bridge = PortalJsBridge(
            onOpenDocument = { slug ->
                post {
                    val referer = url ?: PortalConfig.PORTAL_BASE_URL
                    val ua = settings.userAgentString.orEmpty()
                    CookieManager.getInstance().flush()
                    onOpenDocument(slug, referer, ua)
                }
            },
            onRetryConnection = {
                post {
                    if (isNetworkAvailable(context)) {
                        loadUrl(PortalConfig.PORTAL_BASE_URL)
                    } else {
                        viewModel.onOfflineDetected()
                    }
                }
            },
            onBlockedDownload = {
                post { viewModel.showMessage(downloadBlockedMsg) }
            },
            onBlockedExternal = {
                post { viewModel.showMessage(externalBlockedMsg) }
            },
            onStateChanged = { section, loggedIn, isAdmin, title, requests ->
                post { viewModel.onPortalStateSynced(section, loggedIn, isAdmin, title, requests) }
            },
            onScrollStateChanged = { canPull ->
                webViewHolder.canPullToRefresh = canPull
            }
        )
        addJavascriptInterface(bridge, "DocPortalBridge")

        val iframeInterceptClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                val uri = request.url ?: return null
                if (request.isForMainFrame || !request.method.equals("GET", ignoreCase = true)) {
                    return null
                }
                if (!PortalConfig.isAllowedPortalUrl(uri)) {
                    return null
                }
                val path = uri.path?.lowercase().orEmpty()
                if (!path.contains("raw.php")) {
                    return null
                }
                return try {
                    val url = uri.toString()
                    val cookieManager = CookieManager.getInstance()
                    val cookie = cookieManager.getCookie(url)
                        ?: cookieManager.getCookie(PortalConfig.PORTAL_BASE_URL)
                    val reqBuilder = Request.Builder().url(url).get()
                    request.requestHeaders?.forEach { (k, v) ->
                        if (!k.equals("Cookie", ignoreCase = true) &&
                            !k.equals("Accept-Encoding", ignoreCase = true)
                        ) {
                            reqBuilder.header(k, v)
                        }
                    }
                    if (!cookie.isNullOrBlank()) {
                        reqBuilder.header("Cookie", cookie)
                    }

                    val resp = iframeInterceptClient.newCall(reqBuilder.build()).execute()
                    resp.headers("Set-Cookie").forEach { setCookie ->
                        cookieManager.setCookie(url, setCookie)
                    }

                    if (resp.code != 200) {
                        resp.close()
                        return null
                    }

                    val contentTypeHeader = resp.header("Content-Type").orEmpty()
                    val mimeType = contentTypeHeader.substringBefore(';').trim().lowercase()
                    if (mimeType != "text/html") {
                        // Forward non-HTML subresource directly without double-fetching
                        val bytes = resp.use { it.body?.bytes() } ?: return null
                        val headers = mutableMapOf<String, String>()
                        for (i in 0 until resp.headers.size) {
                            val name = resp.headers.name(i)
                            if (!name.equals("Content-Length", ignoreCase = true) &&
                                !name.equals("Content-Encoding", ignoreCase = true) &&
                                !name.equals("Transfer-Encoding", ignoreCase = true)
                            ) {
                                headers[name] = resp.headers.value(i)
                            }
                        }
                        return WebResourceResponse(
                            mimeType.ifBlank { "application/octet-stream" },
                            "UTF-8",
                            200,
                            "OK",
                            headers,
                            ByteArrayInputStream(bytes)
                        )
                    }

                    val rawHtml = resp.use { it.body?.string() } ?: return null
                    val headers = mutableMapOf<String, String>()
                    var cspKey: String? = null
                    var cspVal: String? = null
                    for (i in 0 until resp.headers.size) {
                        val name = resp.headers.name(i)
                        if (name.equals("Content-Length", ignoreCase = true) ||
                            name.equals("Content-Encoding", ignoreCase = true) ||
                            name.equals("Transfer-Encoding", ignoreCase = true)
                        ) {
                            continue
                        }
                        val value = resp.headers.value(i)
                        if (name.equals("Content-Security-Policy", ignoreCase = true)) {
                            cspKey = name
                            cspVal = value
                        } else {
                            headers[name] = value
                        }
                    }

                    val (modifiedHtml, updatedCsp) = PortalHardeningScripts.injectDocCleanupIntoHtml(
                        html = rawHtml,
                        cspHeader = cspVal
                    )
                    if (cspKey != null && updatedCsp != null) {
                        headers[cspKey] = updatedCsp
                    }

                    WebResourceResponse(
                        "text/html",
                        "UTF-8",
                        200,
                        "OK",
                        headers,
                        ByteArrayInputStream(modifiedHtml.toByteArray(Charsets.UTF_8))
                    )
                } catch (_: Exception) {
                    null
                }
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val targetUri = request.url ?: return true

                // 1. Intercept view.php?p=<slug> -> launch full-screen native DocumentViewerActivity
                val slug = PortalConfig.extractViewSlug(targetUri)
                if (slug != null) {
                    CookieManager.getInstance().flush()
                    val referer = view.url ?: PortalConfig.PORTAL_BASE_URL
                    val ua = view.settings.userAgentString.orEmpty()
                    onOpenDocument(slug, referer, ua)
                    return true
                }

                // 2. Block direct raw.php / dl=1 downloads
                if (PortalConfig.isBlockedDownloadUrl(targetUri)) {
                    viewModel.showMessage(downloadBlockedMsg)
                    return true
                }

                // 3. Allow bundled offline fallback page
                if (targetUri.toString() == PortalConfig.OFFLINE_ASSET_URL) {
                    return false
                }

                // 4. Links outside the portal open in the phone's browser (or mail / phone app)
                if (!PortalConfig.isAllowedPortalUrl(targetUri)) {
                    openOutsideApp(view.context, targetUri) { viewModel.showMessage(externalBlockedMsg) }
                    return true
                }

                return false
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                webViewHolder.canPullToRefresh = false
                val isViewPage = url?.contains("view.php", ignoreCase = true) == true
                swipeLayout.isEnabled = !isViewPage
                if (!url.isNullOrBlank()) {
                    viewModel.onPageStarted(url)
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                CookieManager.getInstance().flush()
                val loadedUrl = url.orEmpty()
                val isViewPage = loadedUrl.contains("view.php", ignoreCase = true)
                swipeLayout.isEnabled = !isViewPage
                if (loadedUrl == PortalConfig.OFFLINE_ASSET_URL) {
                    webViewHolder.canPullToRefresh = true
                }
                viewModel.onPageFinished(loadedUrl, view.canGoBack())
                if (loadedUrl != PortalConfig.OFFLINE_ASSET_URL) {
                    view.evaluateJavascript(PortalHardeningScripts.PORTAL_SECURITY_JS, null)
                }
                view.evaluateJavascript(
                    PortalHardeningScripts.buildThemeSyncJs(webViewHolder.isDarkTheme),
                    null
                )
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                super.onReceivedError(view, request, error)
                if (request.isForMainFrame) {
                    viewModel.onOfflineDetected()
                    view.loadUrl(PortalConfig.OFFLINE_ASSET_URL)
                }
            }
        }

        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                viewModel.onProgressChanged(newProgress)
            }

            override fun onJsConfirm(
                view: WebView,
                url: String?,
                message: String?,
                result: JsResult
            ): Boolean {
                viewModel.showJsDialog(
                    JsDialogRequest.Confirm(
                        message = message.orEmpty().ifBlank { "Are you sure you want to continue?" },
                        result = result
                    )
                )
                return true
            }

            override fun onJsAlert(
                view: WebView,
                url: String?,
                message: String?,
                result: JsResult
            ): Boolean {
                viewModel.showJsDialog(
                    JsDialogRequest.Alert(
                        message = message.orEmpty(),
                        result = result
                    )
                )
                return true
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                return onShowFileChooser(filePathCallback, fileChooserParams)
            }
        }
    }

    swipeLayout.addView(webView)
    swipeLayout.setOnChildScrollUpCallback { _, _ ->
        val currentUrl = webView.url.orEmpty()
        val isViewPage = currentUrl.contains("view.php", ignoreCase = true)
        isViewPage ||
            !webViewHolder.canPullToRefresh ||
            webView.scrollY > 0 ||
            webView.canScrollVertically(-1)
    }
    swipeLayout.setOnRefreshListener {
        if (isNetworkAvailable(context)) {
            viewModel.setRefreshing(true)
            if (webView.url == PortalConfig.OFFLINE_ASSET_URL) {
                webView.loadUrl(PortalConfig.PORTAL_BASE_URL)
            } else {
                webView.reload()
            }
        } else {
            swipeLayout.isRefreshing = false
            viewModel.onOfflineDetected()
            webView.loadUrl(PortalConfig.OFFLINE_ASSET_URL)
        }
    }

    webViewHolder.webView = webView
    webViewHolder.swipeRefreshLayout = swipeLayout

    // Initial load
    if (isNetworkAvailable(context)) {
        webView.loadUrl(PortalConfig.PORTAL_BASE_URL)
    } else {
        viewModel.onOfflineDetected()
        webView.loadUrl(PortalConfig.OFFLINE_ASSET_URL)
    }

    return swipeLayout
}

@Composable
private fun PortalTopBar(
    showHamburger: Boolean,
    isDarkTheme: Boolean,
    isLoading: Boolean,
    progress: Int,
    isOffline: Boolean,
    onOpenDrawer: () -> Unit,
    onRefreshClick: () -> Unit,
    onToggleTheme: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        shadowElevation = 2.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    if (showHamburger) {
                        IconButton(
                            onClick = onOpenDrawer,
                            modifier = Modifier.testTag("portal_hamburger_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Menu,
                                contentDescription = stringResource(R.string.nav_open_drawer),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.width(8.dp))
                    }

                    // Consistent Hex Portal brand icon across the entire app
                    Image(
                        painter = painterResource(id = R.drawable.ic_hex_portal_mark),
                        contentDescription = stringResource(R.string.app_name),
                        modifier = Modifier.size(34.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (isOffline) "Offline" else stringResource(R.string.security_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isOffline) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            }
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onToggleTheme,
                        modifier = Modifier.testTag("theme_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (isDarkTheme) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                            contentDescription = stringResource(R.string.theme_toggle_desc),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onRefreshClick,
                        modifier = Modifier.testTag("portal_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.action_refresh),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            AnimatedVisibility(visible = isLoading && progress in 1..99) {
                LinearProgressIndicator(
                    progress = { (progress.coerceIn(0, 100)) / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PortalSidebarDrawer(
    activeSection: PortalSection,
    isAdmin: Boolean,
    requestsWaiting: Int,
    isDarkTheme: Boolean,
    onSelectSection: (PortalSection) -> Unit,
    onToggleDarkMode: () -> Unit,
    onSignOut: () -> Unit
) {
    val itemColors = NavigationDrawerItemDefaults.colors(
        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
        selectedIconColor = MaterialTheme.colorScheme.primary,
        selectedTextColor = MaterialTheme.colorScheme.primary,
        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unselectedTextColor = MaterialTheme.colorScheme.onSurface
    )

    ModalDrawerSheet(
        modifier = Modifier
            .widthIn(max = 310.dp)
            .testTag("portal_sidebar_drawer"),
        drawerContainerColor = MaterialTheme.colorScheme.surface,
        windowInsets = WindowInsets(0, 0, 0, 0)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 16.dp)
        ) {
            // Drawer Brand Header using the exact same Hex Portal icon
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f))
                    .padding(horizontal = 20.dp, vertical = 22.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_hex_portal_mark),
                    contentDescription = stringResource(R.string.app_name),
                    modifier = Modifier.size(44.dp)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.security_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Workspace Section (Overview, Documents)
            DrawerSectionHeader(text = stringResource(R.string.drawer_section_workspace))

            NavigationDrawerItem(
                label = { Text(stringResource(R.string.nav_overview)) },
                selected = activeSection == PortalSection.OVERVIEW,
                onClick = { onSelectSection(PortalSection.OVERVIEW) },
                icon = {
                    Icon(
                        imageVector = if (activeSection == PortalSection.OVERVIEW) {
                            Icons.Filled.Dashboard
                        } else {
                            Icons.Outlined.Dashboard
                        },
                        contentDescription = stringResource(R.string.nav_overview)
                    )
                },
                colors = itemColors,
                modifier = Modifier
                    .padding(NavigationDrawerItemDefaults.ItemPadding)
                    .testTag("drawer_nav_overview")
            )

            NavigationDrawerItem(
                label = { Text(stringResource(R.string.nav_documents)) },
                selected = activeSection == PortalSection.DOCUMENTS,
                onClick = { onSelectSection(PortalSection.DOCUMENTS) },
                icon = {
                    Icon(
                        imageVector = if (activeSection == PortalSection.DOCUMENTS) {
                            Icons.Filled.Description
                        } else {
                            Icons.Outlined.Description
                        },
                        contentDescription = stringResource(R.string.nav_documents)
                    )
                },
                colors = itemColors,
                modifier = Modifier
                    .padding(NavigationDrawerItemDefaults.ItemPadding)
                    .testTag("drawer_nav_documents")
            )

            NavigationDrawerItem(
                label = { Text(stringResource(R.string.nav_spec_library)) },
                selected = activeSection == PortalSection.SPEC_LIBRARY,
                onClick = { onSelectSection(PortalSection.SPEC_LIBRARY) },
                icon = {
                    Icon(
                        imageVector = if (activeSection == PortalSection.SPEC_LIBRARY) {
                            Icons.Filled.LocalLibrary
                        } else {
                            Icons.Outlined.LocalLibrary
                        },
                        contentDescription = stringResource(R.string.nav_spec_library)
                    )
                },
                colors = itemColors,
                modifier = Modifier
                    .padding(NavigationDrawerItemDefaults.ItemPadding)
                    .testTag("drawer_nav_library")
            )

            NavigationDrawerItem(
                label = { Text(stringResource(R.string.nav_requests)) },
                selected = activeSection == PortalSection.REQUESTS,
                onClick = { onSelectSection(PortalSection.REQUESTS) },
                icon = {
                    Icon(
                        imageVector = if (activeSection == PortalSection.REQUESTS) {
                            Icons.Filled.Inbox
                        } else {
                            Icons.Outlined.Inbox
                        },
                        contentDescription = stringResource(R.string.nav_requests)
                    )
                },
                badge = if (requestsWaiting > 0) {
                    {
                        Text(
                            text = requestsWaiting.toString(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                } else {
                    null
                },
                colors = itemColors,
                modifier = Modifier
                    .padding(NavigationDrawerItemDefaults.ItemPadding)
                    .testTag("drawer_nav_requests")
            )

            // Administration Section (Users, Groups, Activity Log — shown for admins)
            if (isAdmin) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                DrawerSectionHeader(text = stringResource(R.string.drawer_section_admin))

                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.nav_users)) },
                    selected = activeSection == PortalSection.USERS,
                    onClick = { onSelectSection(PortalSection.USERS) },
                    icon = {
                        Icon(
                            imageVector = if (activeSection == PortalSection.USERS) {
                                Icons.Filled.Group
                            } else {
                                Icons.Outlined.Group
                            },
                            contentDescription = stringResource(R.string.nav_users)
                        )
                    },
                    colors = itemColors,
                    modifier = Modifier
                        .padding(NavigationDrawerItemDefaults.ItemPadding)
                        .testTag("drawer_nav_users")
                )

                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.nav_groups)) },
                    selected = activeSection == PortalSection.GROUPS,
                    onClick = { onSelectSection(PortalSection.GROUPS) },
                    icon = {
                        Icon(
                            imageVector = if (activeSection == PortalSection.GROUPS) {
                                Icons.Filled.Groups
                            } else {
                                Icons.Outlined.Groups
                            },
                            contentDescription = stringResource(R.string.nav_groups)
                        )
                    },
                    colors = itemColors,
                    modifier = Modifier
                        .padding(NavigationDrawerItemDefaults.ItemPadding)
                        .testTag("drawer_nav_groups")
                )

                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.nav_activity_log)) },
                    selected = activeSection == PortalSection.ACTIVITY_LOG,
                    onClick = { onSelectSection(PortalSection.ACTIVITY_LOG) },
                    icon = {
                        Icon(
                            imageVector = if (activeSection == PortalSection.ACTIVITY_LOG) {
                                Icons.Filled.History
                            } else {
                                Icons.Outlined.History
                            },
                            contentDescription = stringResource(R.string.nav_activity_log)
                        )
                    },
                    colors = itemColors,
                    modifier = Modifier
                        .padding(NavigationDrawerItemDefaults.ItemPadding)
                        .testTag("drawer_nav_activity")
                )
            }

            // Account & Appearance Section
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )
            DrawerSectionHeader(text = stringResource(R.string.drawer_section_account))

            NavigationDrawerItem(
                label = { Text(stringResource(R.string.nav_account)) },
                selected = activeSection == PortalSection.ACCOUNT,
                onClick = { onSelectSection(PortalSection.ACCOUNT) },
                icon = {
                    Icon(
                        imageVector = if (activeSection == PortalSection.ACCOUNT) {
                            Icons.Filled.Person
                        } else {
                            Icons.Outlined.Person
                        },
                        contentDescription = stringResource(R.string.nav_account)
                    )
                },
                colors = itemColors,
                modifier = Modifier
                    .padding(NavigationDrawerItemDefaults.ItemPadding)
                    .testTag("drawer_nav_account")
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (isDarkTheme) Icons.Filled.DarkMode else Icons.Filled.LightMode,
                        contentDescription = stringResource(R.string.drawer_dark_mode),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.drawer_dark_mode),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Switch(
                    checked = isDarkTheme,
                    onCheckedChange = { onToggleDarkMode() },
                    modifier = Modifier.testTag("drawer_dark_mode_switch")
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            NavigationDrawerItem(
                label = { Text(stringResource(R.string.nav_sign_out)) },
                selected = false,
                onClick = onSignOut,
                icon = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Logout,
                        contentDescription = stringResource(R.string.nav_sign_out),
                        tint = MaterialTheme.colorScheme.error
                    )
                },
                colors = NavigationDrawerItemDefaults.colors(
                    unselectedTextColor = MaterialTheme.colorScheme.error
                ),
                modifier = Modifier
                    .padding(NavigationDrawerItemDefaults.ItemPadding)
                    .testTag("drawer_nav_sign_out")
            )
        }
    }
}

@Composable
private fun DrawerSectionHeader(text: String) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp)
    )
}
