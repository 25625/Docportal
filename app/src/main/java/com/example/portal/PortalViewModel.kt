package com.example.portal

import android.webkit.JsResult
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class PortalSection {
    OVERVIEW,
    DOCUMENTS,
    SPEC_LIBRARY,
    REQUESTS,
    ACCOUNT,
    USERS,
    GROUPS,
    ACTIVITY_LOG
}

sealed interface JsDialogRequest {
    val message: String
    val result: JsResult

    data class Confirm(
        override val message: String,
        override val result: JsResult
    ) : JsDialogRequest

    data class Alert(
        override val message: String,
        override val result: JsResult
    ) : JsDialogRequest
}

data class PortalUiState(
    val currentUrl: String = PortalConfig.PORTAL_BASE_URL,
    val pageTitle: String = "Document Portal",
    val progress: Int = 0,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isOffline: Boolean = false,
    val isLoggedIn: Boolean = false,
    val isAdmin: Boolean = false,
    val requestsWaiting: Int = 0,
    val activeSection: PortalSection = PortalSection.OVERVIEW,
    val canGoBack: Boolean = false,
    val jsDialog: JsDialogRequest? = null,
    val snackbarMessage: String? = null,
    val darkModeOverride: Boolean? = null
)

class PortalViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(PortalUiState())
    val uiState: StateFlow<PortalUiState> = _uiState.asStateFlow()

    fun onProgressChanged(progress: Int) {
        _uiState.update { state ->
            state.copy(
                progress = progress,
                isLoading = progress in 1..99,
                isRefreshing = if (progress >= 100) false else state.isRefreshing
            )
        }
    }

    fun onPageStarted(url: String) {
        _uiState.update { state ->
            state.copy(
                currentUrl = url,
                isLoading = true,
                isOffline = url == PortalConfig.OFFLINE_ASSET_URL
            )
        }
    }

    fun onPageFinished(url: String, canGoBack: Boolean) {
        _uiState.update { state ->
            state.copy(
                currentUrl = url,
                isLoading = false,
                isRefreshing = false,
                isOffline = url == PortalConfig.OFFLINE_ASSET_URL,
                canGoBack = canGoBack
            )
        }
    }

    fun onOfflineDetected() {
        _uiState.update { state ->
            state.copy(
                isOffline = true,
                isLoading = false,
                isRefreshing = false
            )
        }
    }

    /**
     * Called by the injected portal script after each page load. The portal tells the
     * app who is logged in, whether they are an admin and how many access requests
     * are waiting (a <meta name="dp-user"> tag); older portals fall back to page text.
     */
    fun onPortalStateSynced(
        sectionName: String,
        isLoggedIn: Boolean,
        isAdmin: Boolean,
        title: String,
        requestsWaiting: Int
    ) {
        _uiState.update { state ->
            val resolvedAdmin = isLoggedIn && isAdmin
            val section = when (sectionName.lowercase()) {
                "documents" -> PortalSection.DOCUMENTS
                "library" -> PortalSection.SPEC_LIBRARY
                "requests" -> PortalSection.REQUESTS
                "account" -> PortalSection.ACCOUNT
                "users" -> if (resolvedAdmin) PortalSection.USERS else PortalSection.OVERVIEW
                "groups" -> if (resolvedAdmin) PortalSection.GROUPS else PortalSection.OVERVIEW
                "activity" -> if (resolvedAdmin) PortalSection.ACTIVITY_LOG else PortalSection.OVERVIEW
                else -> PortalSection.OVERVIEW
            }
            state.copy(
                isLoggedIn = isLoggedIn,
                isAdmin = resolvedAdmin,
                requestsWaiting = if (isLoggedIn) requestsWaiting.coerceAtLeast(0) else 0,
                activeSection = section,
                pageTitle = title.ifBlank { "Document Portal" }
            )
        }
    }

    fun onSelectSection(section: PortalSection) {
        _uiState.update { it.copy(activeSection = section) }
    }

    fun onSignedOut() {
        _uiState.update {
            it.copy(
                isLoggedIn = false,
                isAdmin = false,
                requestsWaiting = 0,
                activeSection = PortalSection.OVERVIEW
            )
        }
    }

    fun setRefreshing(refreshing: Boolean) {
        _uiState.update { it.copy(isRefreshing = refreshing) }
    }

    fun showJsDialog(request: JsDialogRequest) {
        _uiState.value.jsDialog?.result?.cancel()
        _uiState.update { it.copy(jsDialog = request) }
    }

    fun resolveJsDialog(confirmed: Boolean) {
        val current = _uiState.value.jsDialog ?: return
        _uiState.update { it.copy(jsDialog = null) }
        if (confirmed) {
            current.result.confirm()
        } else {
            current.result.cancel()
        }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun toggleDarkMode(currentlyDark: Boolean) {
        _uiState.update { it.copy(darkModeOverride = !currentlyDark) }
    }

    override fun onCleared() {
        _uiState.value.jsDialog?.result?.cancel()
        super.onCleared()
    }
}
