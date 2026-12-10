package com.example.viewer

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.WindowManager
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.portal.PortalConfig
import com.example.security.SecureCacheManager
import com.example.ui.theme.DocumentPortalTheme
import com.example.ui.theme.PortalBarDark
import com.example.ui.theme.PortalBarLight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private sealed interface PdfViewerState {
    data object Loading : PdfViewerState
    data class Ready(val pdfFile: File) : PdfViewerState
    data class Error(val message: String, val canRetry: Boolean) : PdfViewerState
}

/**
 * Protected in-app PDF viewer for inline raw.php?p=<slug> documents.
 *
 * Security guarantees:
 * - Sets WindowManager.LayoutParams.FLAG_SECURE to block screenshots and screen recording.
 * - Fetches the PDF using the WebView's live cookies and User-Agent into private cacheDir/secure_docs.
 * - Renders natively via android.graphics.pdf.PdfRenderer with vertical scrolling, pinch zoom,
 *   and a live page indicator.
 * - Shows "You don't have access to this document." on HTTP 403.
 * - Deletes the cached PDF file whenever the viewer closes.
 */
class PdfViewerActivity : ComponentActivity() {

    private var uiState by mutableStateOf<PdfViewerState>(PdfViewerState.Loading)
    private var cachedPdfFile: File? = null

    private var pdfUrl: String = ""
    private var refererUrl: String = ""
    private var userAgent: String = ""
    private var portalHost: String = ""
    private var documentTitle: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Block screenshots, screen recording, and recent-apps thumbnail previews
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        enableEdgeToEdge()

        pdfUrl = intent.getStringExtra(EXTRA_PDF_URL).orEmpty()
        refererUrl = intent.getStringExtra(EXTRA_REFERER_URL).orEmpty()
        userAgent = intent.getStringExtra(EXTRA_USER_AGENT).orEmpty()
        portalHost = intent.getStringExtra(EXTRA_PORTAL_HOST).orEmpty()
        documentTitle = intent.getStringExtra(EXTRA_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: getString(R.string.pdf_viewer_title)

        if (pdfUrl.isBlank()) {
            finish()
            return
        }

        fetchProtectedPdf()

        setContent {
            val isDark = isSystemInDarkTheme()
            val barColor = if (isDark) PortalBarDark else PortalBarLight

            SideEffect {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = false
                controller.isAppearanceLightNavigationBars = false
            }

            DocumentPortalTheme(darkTheme = isDark) {
                PdfViewerScreen(
                    title = documentTitle,
                    barColor = barColor,
                    state = uiState,
                    onBack = {
                        deleteCachedFile()
                        finish()
                    },
                    onRetry = { fetchProtectedPdf() }
                )
            }
        }
    }

    /**
     * Fetches the PDF over HTTPS using standard HttpURLConnection (no third-party libraries),
     * forwarding CookieManager cookies, User-Agent, Referer, and Sec-Fetch-Dest: iframe.
     */
    private fun fetchProtectedPdf() {
        deleteCachedFile()
        uiState = PdfViewerState.Loading

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                downloadPdfToPrivateCache()
            }
            uiState = result
        }
    }

    private fun downloadPdfToPrivateCache(): PdfViewerState {
        var connection: HttpURLConnection? = null
        var tempFile: File? = null
        return try {
            val uri = Uri.parse(pdfUrl)
            if (!PortalConfig.isSamePortalHost(uri, portalHost)) {
                return PdfViewerState.Error(getString(R.string.pdf_access_denied), canRetry = false)
            }

            val cookies = CookieManager.getInstance().getCookie(pdfUrl)
                ?: CookieManager.getInstance().getCookie(refererUrl)

            connection = (URL(pdfUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 45_000
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/pdf,*/*;q=0.8")
                setRequestProperty("Sec-Fetch-Dest", "iframe")
                if (refererUrl.isNotBlank()) {
                    setRequestProperty("Referer", refererUrl)
                }
                if (userAgent.isNotBlank()) {
                    setRequestProperty("User-Agent", userAgent)
                }
                if (!cookies.isNullOrBlank()) {
                    setRequestProperty("Cookie", cookies)
                }
            }

            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_FORBIDDEN || code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                return PdfViewerState.Error(
                    message = getString(R.string.pdf_access_denied),
                    canRetry = false
                )
            }
            if (code !in 200..299) {
                return PdfViewerState.Error(
                    message = getString(R.string.pdf_load_error),
                    canRetry = true
                )
            }

            tempFile = SecureCacheManager.createTempFile(this, "pdf")
            connection.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output, bufferSize = 16 * 1024)
                }
            }

            if (tempFile.length() <= 0L) {
                SecureCacheManager.deleteFileQuietly(tempFile)
                return PdfViewerState.Error(getString(R.string.pdf_load_error), canRetry = true)
            }

            cachedPdfFile = tempFile
            PdfViewerState.Ready(tempFile)
        } catch (_: IOException) {
            SecureCacheManager.deleteFileQuietly(tempFile)
            PdfViewerState.Error(getString(R.string.pdf_load_error), canRetry = true)
        } catch (_: Exception) {
            SecureCacheManager.deleteFileQuietly(tempFile)
            PdfViewerState.Error(getString(R.string.pdf_load_error), canRetry = true)
        } finally {
            connection?.disconnect()
        }
    }

    private fun deleteCachedFile() {
        SecureCacheManager.deleteFileQuietly(cachedPdfFile)
        cachedPdfFile = null
        SecureCacheManager.wipeAll(this)
    }

    override fun onPause() {
        super.onPause()
        if (isFinishing) {
            deleteCachedFile()
        }
    }

    override fun onDestroy() {
        deleteCachedFile()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_PDF_URL = "extra_pdf_url"
        private const val EXTRA_REFERER_URL = "extra_referer_url"
        private const val EXTRA_USER_AGENT = "extra_user_agent"
        private const val EXTRA_PORTAL_HOST = "extra_portal_host"
        private const val EXTRA_TITLE = "extra_title"

        fun createIntent(
            context: Context,
            pdfUrl: String,
            refererUrl: String,
            userAgent: String,
            portalHost: String,
            title: String
        ): Intent {
            return Intent(context, PdfViewerActivity::class.java).apply {
                putExtra(EXTRA_PDF_URL, pdfUrl)
                putExtra(EXTRA_REFERER_URL, refererUrl)
                putExtra(EXTRA_USER_AGENT, userAgent)
                putExtra(EXTRA_PORTAL_HOST, portalHost)
                putExtra(EXTRA_TITLE, title)
            }
        }
    }
}

@Composable
private fun PdfViewerScreen(
    title: String,
    barColor: androidx.compose.ui.graphics.Color,
    state: PdfViewerState,
    onBack: () -> Unit,
    onRetry: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Top bar with Back button, document title, and View Only badge
        Surface(
            color = barColor,
            shadowElevation = 4.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("pdf_viewer_back")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.action_back),
                        tint = androidx.compose.ui.graphics.Color.White
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.action_back),
                        style = MaterialTheme.typography.labelLarge,
                        color = androidx.compose.ui.graphics.Color.White
                    )
                }

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = androidx.compose.ui.graphics.Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                )

                Row(
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = stringResource(R.string.pdf_protected_badge),
                        tint = androidx.compose.ui.graphics.Color.White,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = stringResource(R.string.pdf_protected_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = androidx.compose.ui.graphics.Color.White
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
        ) {
            when (state) {
                is PdfViewerState.Loading -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = stringResource(R.string.pdf_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                is PdfViewerState.Error -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Card(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ErrorOutline,
                                    contentDescription = state.message,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(46.dp)
                                )
                                Spacer(modifier = Modifier.height(14.dp))
                                Text(
                                    text = state.message,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(20.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    OutlinedButton(
                                        onClick = onBack,
                                        modifier = Modifier.testTag("pdf_error_back")
                                    ) {
                                        Text(stringResource(R.string.action_back))
                                    }
                                    if (state.canRetry) {
                                        Button(
                                            onClick = onRetry,
                                            modifier = Modifier.testTag("pdf_error_retry")
                                        ) {
                                            Text(stringResource(R.string.action_retry))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                is PdfViewerState.Ready -> {
                    ZoomablePdfPageList(pdfFile = state.pdfFile)
                }
            }
        }
    }
}

/**
 * Holds an open PdfRenderer and ParcelFileDescriptor guarded by a Mutex so pages render
 * safely on background threads and close cleanly when leaving the screen.
 */
private class PdfRendererSession(file: File) {
    private val parcelFd: ParcelFileDescriptor =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer: PdfRenderer = PdfRenderer(parcelFd)
    private val mutex = Mutex()

    @Volatile
    private var closed = false

    val pageCount: Int = renderer.pageCount

    suspend fun renderPage(index: Int, targetWidthPx: Int): Pair<Bitmap, Float>? {
        return mutex.withLock {
            if (closed || index < 0 || index >= renderer.pageCount) return null
            withContext(Dispatchers.IO) {
                try {
                    renderer.openPage(index).use { page ->
                        val aspect = page.width.toFloat() / page.height.coerceAtLeast(1).toFloat()
                        val w = targetWidthPx.coerceIn(720, 1800)
                        val h = (w / aspect).toInt().coerceIn(200, 3200)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bmp)
                        canvas.drawColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp to aspect
                    }
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    fun close() {
        closed = true
        try {
            renderer.close()
        } catch (_: Exception) {
        }
        try {
            parcelFd.close()
        } catch (_: Exception) {
        }
    }
}

/**
 * Vertically scrolling PDF page list with pinch-to-zoom (1x to 4x), double-tap zoom toggle,
 * and a live "Page X of Y" indicator.
 */
@Composable
private fun ZoomablePdfPageList(pdfFile: File) {
    val session = remember(pdfFile) {
        try {
            PdfRendererSession(pdfFile)
        } catch (_: Exception) {
            null
        }
    }

    DisposableEffect(session) {
        onDispose { session?.close() }
    }

    if (session == null || session.pageCount <= 0) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.pdf_load_error),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    val listState = rememberLazyListState()
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    val currentPage by remember(session.pageCount) {
        derivedStateOf {
            (listState.firstVisibleItemIndex + 1).coerceIn(1, session.pageCount)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { containerSize = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.2f
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.count { it.pressed }
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()

                        // Intercept only 2-finger pinch zoom OR panning while zoomed in,
                        // leaving 1-finger 1x vertical scrolling completely free for LazyColumn.
                        if (pointerCount >= 2 || scale > 1.05f) {
                            val newScale = (scale * zoomChange).coerceIn(1f, 4f)
                            if (newScale > 1.05f) {
                                val maxX = (containerSize.width * (newScale - 1f)) / 2f
                                val maxY = (containerSize.height * (newScale - 1f)) / 2f
                                val nextOffset = offset + panChange
                                offset = Offset(
                                    x = nextOffset.x.coerceIn(-maxX, maxX),
                                    y = nextOffset.y.coerceIn(-maxY, maxY)
                                )
                            } else {
                                offset = Offset.Zero
                            }
                            scale = newScale
                            event.changes.forEach { if (it.pressed) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        LazyColumn(
            state = listState,
            userScrollEnabled = scale <= 1.05f,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
                .testTag("pdf_pages_list")
        ) {
            items(count = session.pageCount, key = { it }) { pageIndex ->
                PdfPageCard(
                    session = session,
                    pageIndex = pageIndex,
                    totalPages = session.pageCount,
                    targetWidthPx = containerSize.width.coerceAtLeast(1080)
                )
            }
        }

        // Live floating page number badge (Page X of Y)
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp)
                .testTag("pdf_page_badge"),
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            shadowElevation = 4.dp
        ) {
            Text(
                text = stringResource(R.string.pdf_page_indicator, currentPage, session.pageCount),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }

        // Reset Zoom button shown whenever user pinches or double-taps to zoom
        if (scale > 1.05f) {
            FilledTonalButton(
                onClick = {
                    scale = 1f
                    offset = Offset.Zero
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .testTag("pdf_reset_zoom_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.ZoomOutMap,
                    contentDescription = stringResource(R.string.pdf_reset_zoom),
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.pdf_reset_zoom))
            }
        }
    }
}

@Composable
private fun PdfPageCard(
    session: PdfRendererSession,
    pageIndex: Int,
    totalPages: Int,
    targetWidthPx: Int
) {
    var pageBitmap by remember(session, pageIndex) { mutableStateOf<Bitmap?>(null) }
    var aspectRatio by remember(session, pageIndex) { mutableFloatStateOf(0.75f) }

    LaunchedEffect(session, pageIndex) {
        val rendered = session.renderPage(pageIndex, targetWidthPx)
        if (rendered != null) {
            pageBitmap = rendered.first
            aspectRatio = rendered.second
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        val bmp = pageBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = stringResource(R.string.pdf_page_indicator, pageIndex + 1, totalPages),
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspectRatio)
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.75f),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.5.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
