package com.example.viewer

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.security.SecureCacheManager
import com.example.viewer.data.SourceSpec
import com.example.viewer.data.DocumentFetchRepository
import com.example.viewer.data.DocumentLoadResult
import com.example.viewer.data.RenderedDocument
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

sealed interface DocumentViewerUiState {
    data class Loading(val stage: String = "auth") : DocumentViewerUiState
    data class Ready(
        val document: RenderedDocument,
        val sources: List<SourceSpec> = emptyList()
    ) : DocumentViewerUiState
    data class Error(val message: String, val canRetry: Boolean = true) : DocumentViewerUiState
}

class DocumentViewerViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = DocumentFetchRepository(application.applicationContext)

    private val _uiState = MutableStateFlow<DocumentViewerUiState>(DocumentViewerUiState.Loading("auth"))
    val uiState: StateFlow<DocumentViewerUiState> = _uiState.asStateFlow()

    private var activeTempPdfFile: File? = null
    private var loadedSlug: String? = null

    fun load(slug: String, refererUrl: String, userAgent: String, forceReload: Boolean = false) {
        val existingReady = _uiState.value as? DocumentViewerUiState.Ready
        val existingPdfMissing = (existingReady?.document as? RenderedDocument.Pdf)?.file?.let {
            !it.exists() || it.length() == 0L
        } == true
        if (!forceReload && loadedSlug == slug && existingReady != null && !existingPdfMissing) {
            return
        }
        loadedSlug = slug
        cleanupTempFile()
        _uiState.value = DocumentViewerUiState.Loading("auth")

        viewModelScope.launch {
            val result = repository.loadDocument(
                slug = slug,
                refererUrl = refererUrl,
                userAgent = userAgent,
                onStageChanged = { stage ->
                    _uiState.value = DocumentViewerUiState.Loading(stage)
                }
            )
            when (result) {
                is DocumentLoadResult.Success -> {
                    val doc = result.document
                    if (doc is RenderedDocument.Pdf) {
                        activeTempPdfFile = doc.file
                    }
                    _uiState.value = DocumentViewerUiState.Ready(doc, result.sources)
                }
                is DocumentLoadResult.AccessDenied -> {
                    _uiState.value = DocumentViewerUiState.Error(result.message, canRetry = false)
                }
                is DocumentLoadResult.SessionRequired -> {
                    _uiState.value = DocumentViewerUiState.Error(result.message, canRetry = false)
                }
                is DocumentLoadResult.Error -> {
                    _uiState.value = DocumentViewerUiState.Error(result.message, canRetry = true)
                }
            }
        }
    }

    fun reportRenderError(message: String) {
        cleanupTempFile()
        _uiState.value = DocumentViewerUiState.Error(message = message, canRetry = true)
    }

    fun cleanupTempFile() {
        SecureCacheManager.deleteFileQuietly(activeTempPdfFile)
        activeTempPdfFile = null
    }

    override fun onCleared() {
        cleanupTempFile()
        super.onCleared()
    }
}
