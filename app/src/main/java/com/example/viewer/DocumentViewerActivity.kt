package com.example.viewer

import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import com.example.MainActivity
import com.example.viewer.data.SourceSpec
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.portal.PortalConfig
import com.example.security.ScreenSecurityHelper
import com.example.ui.theme.DocumentPortalTheme
import com.example.viewer.data.RenderedDocument
import com.example.viewer.ui.ImageNativeRenderer
import com.example.viewer.ui.LegacyFormatNoticeView
import com.example.viewer.ui.NonSelectableTextNativeRenderer
import com.example.viewer.ui.PdfNativeRenderer
import com.example.viewer.ui.SandboxedHtmlNativeRenderer
import com.example.viewer.ui.SpreadsheetTableNativeRenderer

/**
 * Dedicated full-screen native zero-export document viewer Activity.
 * Launched whenever the user taps Open (view.php?p=<slug>) in the portal.
 */
class DocumentViewerActivity : ComponentActivity() {

    private val viewModel: DocumentViewerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Enforce FLAG_SECURE on all physical devices and release builds
        ScreenSecurityHelper.applyScreenSecurity(this)

        enableEdgeToEdge()

        val slug = intent.getStringExtra(EXTRA_SLUG)?.trim().orEmpty()
        val refererUrl = intent.getStringExtra(EXTRA_REFERER_URL) ?: PortalConfig.PORTAL_BASE_URL
        val userAgent = intent.getStringExtra(EXTRA_USER_AGENT).orEmpty()
        val darkOverride: Boolean? = when (intent.getIntExtra(EXTRA_DARK_MODE_OVERRIDE, -1)) {
            1 -> true
            0 -> false
            else -> null
        }

        if (slug.isEmpty()) {
            finish()
            return
        }

        viewModel.load(slug = slug, refererUrl = refererUrl, userAgent = userAgent)

        setContent {
            val systemDark = isSystemInDarkTheme()
            val isDark = darkOverride ?: systemDark
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            SideEffect {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !isDark
                controller.isAppearanceLightNavigationBars = !isDark
            }

            // HTML documents are shown by the portal's own viewer page in the main screen.
            val portalPage = ((uiState as? DocumentViewerUiState.Ready)?.document as? RenderedDocument.Html)?.openInPortalUrl
            LaunchedEffect(portalPage) {
                if (portalPage != null) {
                    startActivity(
                        Intent(this@DocumentViewerActivity, MainActivity::class.java).apply {
                            data = Uri.parse(portalPage)
                            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        }
                    )
                    finish()
                }
            }

            DocumentPortalTheme(darkTheme = isDark) {
                DocumentViewerScreen(
                    uiState = uiState,
                    isDarkTheme = isDark,
                    onOpenSpec = { specSlug ->
                        startActivity(
                            createIntent(
                                context = this@DocumentViewerActivity,
                                slug = specSlug,
                                refererUrl = refererUrl,
                                userAgent = userAgent,
                                darkModeOverride = darkOverride
                            )
                        )
                    },
                    onRequestSpec = {
                        // Requests are made in the Spec library, inside the main portal screen.
                        startActivity(
                            Intent(this@DocumentViewerActivity, MainActivity::class.java).apply {
                                data = Uri.parse(PortalConfig.PORTAL_BASE_URL + "library.php")
                                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            }
                        )
                        finish()
                    },
                    onBackClick = {
                        viewModel.cleanupTempFile()
                        finish()
                    },
                    onRetryClick = {
                        viewModel.load(
                            slug = slug,
                            refererUrl = refererUrl,
                            userAgent = userAgent,
                            forceReload = true
                        )
                    },
                    onRenderError = { message ->
                        viewModel.reportRenderError(message)
                    }
                )
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (isFinishing) {
            viewModel.cleanupTempFile()
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            viewModel.cleanupTempFile()
        }
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_SLUG = "extra_slug"
        private const val EXTRA_REFERER_URL = "extra_referer_url"
        private const val EXTRA_USER_AGENT = "extra_user_agent"
        private const val EXTRA_DARK_MODE_OVERRIDE = "extra_dark_mode_override"

        fun createIntent(
            context: Context,
            slug: String,
            refererUrl: String,
            userAgent: String,
            darkModeOverride: Boolean? = null
        ): Intent {
            return Intent(context, DocumentViewerActivity::class.java).apply {
                putExtra(EXTRA_SLUG, slug)
                putExtra(EXTRA_REFERER_URL, refererUrl)
                putExtra(EXTRA_USER_AGENT, userAgent)
                putExtra(
                    EXTRA_DARK_MODE_OVERRIDE,
                    when (darkModeOverride) {
                        true -> 1
                        false -> 0
                        null -> -1
                    }
                )
            }
        }
    }
}

@Composable
private fun DocumentViewerScreen(
    uiState: DocumentViewerUiState,
    isDarkTheme: Boolean,
    onOpenSpec: (String) -> Unit,
    onRequestSpec: () -> Unit,
    onBackClick: () -> Unit,
    onRetryClick: () -> Unit,
    onRenderError: (String) -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var blockedNoticeCounter by remember { mutableStateOf(0) }
    val blockedMsg = stringResource(R.string.security_export_blocked)

    LaunchedEffect(blockedNoticeCounter) {
        if (blockedNoticeCounter > 0) {
            snackbarHostState.showSnackbar(blockedMsg)
        }
    }

    val title = when (uiState) {
        is DocumentViewerUiState.Ready -> uiState.document.title
        else -> stringResource(R.string.viewer_title_default)
    }
    val formatBadge = when (uiState) {
        is DocumentViewerUiState.Ready -> uiState.document.formatLabel
        else -> null
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            Column {
                ViewerTopBar(
                    title = title,
                    formatBadge = formatBadge,
                    onBackClick = onBackClick
                )
                if (uiState is DocumentViewerUiState.Ready && uiState.sources.isNotEmpty()) {
                    SourceSpecsBar(
                        sources = uiState.sources,
                        onOpenSpec = onOpenSpec,
                        onRequestSpec = onRequestSpec
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(WindowInsets.navigationBars)
        ) {
            when (uiState) {
                is DocumentViewerUiState.Loading -> {
                    ViewerLoadingState(stage = uiState.stage)
                }

                is DocumentViewerUiState.Error -> {
                    ViewerErrorState(
                        message = uiState.message,
                        canRetry = uiState.canRetry,
                        onRetryClick = onRetryClick,
                        onBackClick = onBackClick
                    )
                }

                is DocumentViewerUiState.Ready -> {
                    when (val doc = uiState.document) {
                        is RenderedDocument.Pdf -> PdfNativeRenderer(
                            pdfFile = doc.file,
                            isDarkTheme = isDarkTheme,
                            onRenderError = onRenderError
                        )

                        is RenderedDocument.Image -> ImageNativeRenderer(
                            bitmap = doc.bitmap,
                            title = doc.title
                        )

                        is RenderedDocument.Html -> SandboxedHtmlNativeRenderer(
                            htmlContent = doc.htmlContent,
                            onBlockedAction = { blockedNoticeCounter++ },
                            sourceUrl = doc.sourceUrl
                        )

                        is RenderedDocument.Spreadsheet -> SpreadsheetTableNativeRenderer(
                            sheets = doc.sheets,
                            isDarkTheme = isDarkTheme
                        )

                        is RenderedDocument.TextContent -> NonSelectableTextNativeRenderer(
                            text = doc.text,
                            monospace = doc.monospace,
                            isDarkTheme = isDarkTheme
                        )

                        is RenderedDocument.LegacyNotice -> LegacyFormatNoticeView(
                            extension = doc.extension
                        )
                    }
                }
            }
        }
    }
}

/** "Source spec" row: the original specifications linked to this document. */
@Composable
private fun SourceSpecsBar(
    sources: List<SourceSpec>,
    onOpenSpec: (String) -> Unit,
    onRequestSpec: () -> Unit
) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.viewer_source_specs),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            sources.forEach { spec ->
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = spec.title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.width(4.dp))
                when (spec.access) {
                    "open" -> TextButton(onClick = { onOpenSpec(spec.slug) }) {
                        Text(stringResource(R.string.viewer_source_open))
                    }
                    "waiting" -> Text(
                        text = stringResource(R.string.viewer_source_waiting),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                    else -> TextButton(onClick = onRequestSpec) {
                        Text(stringResource(R.string.viewer_source_request))
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerTopBar(
    title: String,
    formatBadge: String?,
    onBackClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 3.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = onBackClick,
                modifier = Modifier.testTag("viewer_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.action_back),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_hex_portal_mark),
                        contentDescription = stringResource(R.string.security_badge),
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = stringResource(R.string.security_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!formatBadge.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = formatBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun ViewerLoadingState(stage: String) {
    val label = when (stage) {
        "auth" -> stringResource(R.string.viewer_loading_auth)
        "content" -> stringResource(R.string.viewer_loading_content)
        else -> stringResource(R.string.viewer_loading_rendering)
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_hex_portal_mark),
            contentDescription = stringResource(R.string.app_name),
            modifier = Modifier.size(56.dp)
        )
        Spacer(modifier = Modifier.height(18.dp))
        CircularProgressIndicator(
            color = MaterialTheme.colorScheme.primary,
            strokeWidth = 3.dp
        )
        Spacer(modifier = Modifier.height(18.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun ViewerErrorState(
    message: String,
    canRetry: Boolean,
    onRetryClick: () -> Unit,
    onBackClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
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
                    contentDescription = stringResource(R.string.viewer_error_title),
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.viewer_error_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(22.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        onClick = onBackClick,
                        modifier = Modifier.testTag("viewer_error_back")
                    ) {
                        Text(stringResource(R.string.action_back))
                    }
                    if (canRetry) {
                        Button(
                            onClick = onRetryClick,
                            modifier = Modifier.testTag("viewer_error_retry")
                        ) {
                            Text(stringResource(R.string.action_retry))
                        }
                    }
                }
            }
        }
    }
}
