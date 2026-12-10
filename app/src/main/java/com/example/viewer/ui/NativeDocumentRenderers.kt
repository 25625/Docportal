package com.example.viewer.ui

import android.annotation.SuppressLint
import com.example.portal.openOutsideApp
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.portal.PortalHardeningScripts
import com.example.viewer.data.SpreadsheetSheet
import java.io.File

private val NoOpActionModeCallback = object : ActionMode.Callback {
    override fun onCreateActionMode(mode: ActionMode?, menu: Menu?): Boolean = false
    override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean = false
    override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean = false
    override fun onDestroyActionMode(mode: ActionMode?) {}
}

/**
 * 1. Native PDF Renderer inside a scrollable RecyclerView.
 */
@Composable
fun PdfNativeRenderer(
    pdfFile: File,
    isDarkTheme: Boolean,
    onRenderError: (String) -> Unit
) {
    val context = LocalContext.current
    val adapterResult = remember(pdfFile, isDarkTheme) {
        PdfRecyclerAdapter.createSafely(
            context = context,
            pdfFile = pdfFile,
            isDarkTheme = isDarkTheme
        )
    }

    val adapter = adapterResult.getOrNull()
    if (adapter == null) {
        val error = adapterResult.exceptionOrNull()
        val message = when (error) {
            is SecurityException ->
                "This PDF is password-protected and cannot be opened in the native viewer."
            else ->
                "Unable to load this PDF document. The file may be corrupted or in an unsupported format."
        }
        LaunchedEffect(adapterResult) {
            onRenderError(message)
        }
        Box(modifier = Modifier.fillMaxSize())
        return
    }

    DisposableEffect(adapter) {
        onDispose {
            adapter.close()
        }
    }

    AndroidView(
        modifier = Modifier
            .fillMaxSize()
            .testTag("viewer_pdf_recyclerview"),
        factory = { ctx ->
            RecyclerView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                layoutManager = LinearLayoutManager(ctx)
                this.adapter = adapter
                isLongClickable = false
                setOnLongClickListener { true }
                clipToPadding = false
                val pad = (8 * resources.displayMetrics.density).toInt()
                setPadding(0, pad, 0, pad)
            }
        },
        update = { recyclerView ->
            if (recyclerView.adapter !== adapter) {
                recyclerView.adapter = adapter
            }
        }
    )
}

/**
 * 2. Native Pinch-to-Zoom ImageView.
 */
@Composable
fun ImageNativeRenderer(
    bitmap: Bitmap,
    title: String
) {
    val zoomViewRef = remember { arrayOfNulls<ZoomableImageView>(1) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .testTag("viewer_image_zoomable"),
            factory = { ctx ->
                ZoomableImageView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    contentDescription = title
                    setImageBitmap(bitmap)
                    zoomViewRef[0] = this
                }
            },
            update = { view ->
                zoomViewRef[0] = view
            }
        )

        FilledTonalButton(
            onClick = { zoomViewRef[0]?.resetZoom() },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .testTag("viewer_image_reset_zoom")
        ) {
            Icon(
                imageVector = Icons.Filled.ZoomOutMap,
                contentDescription = stringResource(R.string.viewer_image_reset_zoom),
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.size(6.dp))
            Text(stringResource(R.string.viewer_image_reset_zoom))
        }
    }
}

/**
 * 3. Locked Sandboxed HTML WebView (about:blank base URL, file/content access disabled,
 *    external links blocked, downloads blocked, copy/selection disabled).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SandboxedHtmlNativeRenderer(
    htmlContent: String,
    onBlockedAction: () -> Unit,
    sourceUrl: String? = null
) {
    val webViewRef = remember { arrayOfNulls<WebView>(1) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef[0]?.apply {
                stopLoading()
                loadUrl("about:blank")
                destroy()
            }
            webViewRef[0] = null
        }
    }

    AndroidView(
        modifier = Modifier
            .fillMaxSize()
            .testTag("viewer_html_sandbox"),
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = sourceUrl != null
                    databaseEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = false
                    setSupportMultipleWindows(false)
                    javaScriptCanOpenWindowsAutomatically = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    builtInZoomControls = true
                    displayZoomControls = false
                    useWideViewPort = true
                    loadWithOverviewMode = true
                }

                isLongClickable = false
                isHapticFeedbackEnabled = false
                setOnLongClickListener { true }
                setDownloadListener { _, _, _, _, _ -> onBlockedAction() }

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest
                    ): Boolean {
                        val url = request.url?.toString().orEmpty()
                        // The page's own inner frames (its tools) load normally.
                        if (!request.isForMainFrame) {
                            return false
                        }
                        if (url.startsWith("about:") || (sourceUrl != null && url == sourceUrl)) {
                            return false
                        }
                        // Web links (e.g. "Open in EDA Playground") open in the phone's browser;
                        // the document itself never navigates away.
                        val scheme = request.url?.scheme?.lowercase().orEmpty()
                        if (request.isForMainFrame && (scheme == "https" || scheme == "http")) {
                            openOutsideApp(view.context, request.url) { onBlockedAction() }
                            return true
                        }
                        onBlockedAction()
                        return true
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        super.onPageFinished(view, url)
                        view.evaluateJavascript(
                            PortalHardeningScripts.SANDBOXED_HTML_SECURITY_JS,
                            null
                        )
                    }
                }

                if (sourceUrl != null) {
                    // Straight from the portal: the portal's sandbox keeps the page away from
                    // the login session, as in the browser.
                    loadUrl(sourceUrl, mapOf(com.example.viewer.data.APP_VIEW_HEADER to "1"))
                } else {
                    // Older portals: show the fetched page with an about:blank base URL
                    loadDataWithBaseURL(
                        "about:blank",
                        htmlContent,
                        "text/html",
                        "UTF-8",
                        null
                    )
                }
                webViewRef[0] = this
            }
        }
    )
}

/**
 * 4. Native Scrollable TableLayout for CSV & XLSX spreadsheets (non-selectable cells).
 */
@Composable
fun SpreadsheetTableNativeRenderer(
    sheets: List<SpreadsheetSheet>,
    isDarkTheme: Boolean
) {
    var selectedSheetIndex by remember(sheets) { mutableIntStateOf(0) }
    val activeSheet = sheets.getOrNull(selectedSheetIndex)

    Column(modifier = Modifier.fillMaxSize()) {
        if (sheets.size > 1) {
            ScrollableTabRow(
                selectedTabIndex = selectedSheetIndex,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary,
                edgePadding = 12.dp
            ) {
                sheets.forEachIndexed { idx, sheet ->
                    Tab(
                        selected = idx == selectedSheetIndex,
                        onClick = { selectedSheetIndex = idx },
                        text = { Text(sheet.name) },
                        modifier = Modifier.testTag("viewer_sheet_tab_$idx")
                    )
                }
            }
        }

        if (activeSheet == null || activeSheet.rows.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.viewer_empty_content),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("viewer_spreadsheet_table"),
                factory = { ctx ->
                    ScrollView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        isFillViewport = true
                        isLongClickable = false
                        setOnLongClickListener { true }

                        val hScroll = HorizontalScrollView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            )
                            isLongClickable = false
                            setOnLongClickListener { true }
                        }

                        val table = TableLayout(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            )
                            isStretchAllColumns = false
                            isLongClickable = false
                            setOnLongClickListener { true }
                        }

                        populateSpreadsheetTable(table, activeSheet, isDarkTheme)
                        hScroll.addView(table)
                        addView(hScroll)
                    }
                },
                update = { scrollView ->
                    val hScroll = scrollView.getChildAt(0) as? HorizontalScrollView
                    val table = hScroll?.getChildAt(0) as? TableLayout
                    if (table != null) {
                        populateSpreadsheetTable(table, activeSheet, isDarkTheme)
                    }
                }
            )
        }
    }
}

private fun populateSpreadsheetTable(
    table: TableLayout,
    sheet: SpreadsheetSheet,
    isDarkTheme: Boolean
) {
    table.removeAllViews()
    val ctx = table.context
    val density = ctx.resources.displayMetrics.density
    val padH = (12 * density).toInt()
    val padV = (9 * density).toInt()
    val borderWidth = (1 * density).toInt().coerceAtLeast(1)

    val headerBg = if (isDarkTheme) Color.parseColor("#283996") else Color.parseColor("#4357C9")
    val headerText = Color.WHITE
    val evenBg = if (isDarkTheme) Color.parseColor("#1E293B") else Color.WHITE
    val oddBg = if (isDarkTheme) Color.parseColor("#162033") else Color.parseColor("#F3F6F8")
    val bodyText = if (isDarkTheme) Color.parseColor("#F1F5F9") else Color.BLACK
    val borderColor = if (isDarkTheme) Color.parseColor("#334155") else Color.parseColor("#D5DFEA")

    val maxCols = sheet.rows.maxOfOrNull { it.size } ?: 0
    val font = ResourcesCompat.getFont(ctx, R.font.plus_jakarta_sans)

    sheet.rows.forEachIndexed { rowIndex, rowCells ->
        val isHeader = rowIndex == 0
        val rowBg = when {
            isHeader -> headerBg
            rowIndex % 2 == 0 -> evenBg
            else -> oddBg
        }

        val tableRow = TableRow(ctx).apply {
            isLongClickable = false
            setOnLongClickListener { true }
        }

        for (col in 0 until maxCols) {
            val cellValue = rowCells.getOrElse(col) { "" }
            val cellView = TextView(ctx).apply {
                text = cellValue
                textSize = if (isHeader) 13.5f else 13f
                typeface = if (isHeader) {
                    Typeface.create(font ?: Typeface.DEFAULT, Typeface.BOLD)
                } else {
                    font ?: Typeface.DEFAULT
                }
                setTextColor(if (isHeader) headerText else bodyText)
                setPadding(padH, padV, padH, padV)
                maxWidth = (280 * density).toInt()
                background = GradientDrawable().apply {
                    setColor(rowBg)
                    setStroke(borderWidth, borderColor)
                }
                // Strictly non-selectable
                setTextIsSelectable(false)
                isLongClickable = false
                isFocusable = false
                setOnLongClickListener { true }
                customSelectionActionModeCallback = NoOpActionModeCallback
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                    customInsertionActionModeCallback = NoOpActionModeCallback
                }
            }
            tableRow.addView(cellView)
        }
        table.addView(tableRow)
    }
}

/**
 * 5. Native Non-Selectable TextView for DOCX, PPTX, ODT, ODS, ODP, RTF, TXT, MD, JSON.
 */
@Composable
fun NonSelectableTextNativeRenderer(
    text: String,
    monospace: Boolean,
    isDarkTheme: Boolean
) {
    val displayText = text.ifBlank { stringResource(R.string.viewer_empty_content) }

    AndroidView(
        modifier = Modifier
            .fillMaxSize()
            .testTag("viewer_text_nonselectable"),
        factory = { ctx ->
            val density = ctx.resources.displayMetrics.density
            val pad = (18 * density).toInt()
            val textColor = if (isDarkTheme) Color.parseColor("#F1F5F9") else Color.BLACK
            val bgColor = if (isDarkTheme) Color.parseColor("#0F172A") else Color.parseColor("#FFFFFF")

            ScrollView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(bgColor)
                isFillViewport = true
                isLongClickable = false
                setOnLongClickListener { true }

                val tv = TextView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    this.text = displayText
                    setTextColor(textColor)
                    textSize = if (monospace) 13f else 15f
                    setLineSpacing(6f, 1.25f)
                    setPadding(pad, pad, pad, pad * 2)
                    typeface = ResourcesCompat.getFont(
                        ctx,
                        if (monospace) R.font.jetbrains_mono else R.font.plus_jakarta_sans
                    ) ?: if (monospace) Typeface.MONOSPACE else Typeface.DEFAULT

                    // Strictly non-selectable & zero copy/paste/action mode
                    setTextIsSelectable(false)
                    isLongClickable = false
                    isFocusable = false
                    setOnLongClickListener { true }
                    customSelectionActionModeCallback = NoOpActionModeCallback
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                        customInsertionActionModeCallback = NoOpActionModeCallback
                    }
                }
                addView(tv)
            }
        }
    )
}

/**
 * 6. Clear In-App Security Notice for legacy binary .doc / .xls / .ppt files.
 */
@Composable
fun LegacyFormatNoticeView(
    extension: String
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("viewer_legacy_notice_card"),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_hex_portal_mark),
                    contentDescription = stringResource(R.string.viewer_legacy_title),
                    modifier = Modifier.size(64.dp)
                )
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = stringResource(R.string.viewer_legacy_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.viewer_legacy_message, extension.uppercase()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
