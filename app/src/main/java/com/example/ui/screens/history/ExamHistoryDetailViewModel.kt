package com.example.ui.screens.history

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.local.dao.ExamHistoryWithLogs
import com.example.data.repository.ExamHistoryRepository
import com.example.export.ExamReportExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ExamHistoryDetailUiState(
    val detail: ExamHistoryWithLogs? = null,
    val isLoaded: Boolean = false,
    val isExporting: Boolean = false,
    val errorMessage: String? = null
)

class ExamHistoryDetailViewModel(
    private val historyId: Long,
    private val examHistoryRepository: ExamHistoryRepository
) : ViewModel() {

    private val _localState = MutableStateFlow(LocalDetailFlags())

    private val safeDetailFlow = examHistoryRepository.observeHistoryDetail(historyId)
        .catch { emit(null) }

    val uiState: StateFlow<ExamHistoryDetailUiState> = combine(
        safeDetailFlow,
        _localState
    ) { detail, flags ->
        ExamHistoryDetailUiState(
            detail = detail,
            isLoaded = true,
            isExporting = flags.isExporting,
            errorMessage = flags.errorMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ExamHistoryDetailUiState()
    )

    fun exportDetailToPdf(context: Context) {
        exportSingle(context, asPdf = true)
    }

    fun exportDetailToCsv(context: Context) {
        exportSingle(context, asPdf = false)
    }

    private fun exportSingle(context: Context, asPdf: Boolean) {
        if (_localState.value.isExporting) return
        viewModelScope.launch {
            _localState.update { it.copy(isExporting = true, errorMessage = null) }
            val detail = examHistoryRepository.getHistoryDetailOnce(historyId)
            if (detail == null) {
                _localState.update {
                    it.copy(
                        isExporting = false,
                        errorMessage = context.getString(R.string.history_export_empty_error)
                    )
                }
                return@launch
            }
            val fileResult = withContext(Dispatchers.IO) {
                val list = listOf(detail)
                if (asPdf) {
                    ExamReportExporter.exportToPdf(context, list, singleHistoryId = historyId)
                } else {
                    ExamReportExporter.exportToCsv(context, list, singleHistoryId = historyId)
                }
            }
            val shareResult = fileResult.mapCatching { file ->
                ExamReportExporter.shareReportFile(
                    context = context,
                    file = file,
                    mimeType = if (asPdf) ExamReportExporter.MIME_PDF else ExamReportExporter.MIME_CSV,
                    chooserTitle = context.getString(
                        if (asPdf) R.string.history_share_pdf_title else R.string.history_share_csv_title
                    )
                ).getOrThrow()
            }
            _localState.update { flags ->
                flags.copy(
                    isExporting = false,
                    errorMessage = shareResult.exceptionOrNull()?.let { err ->
                        context.getString(
                            R.string.history_export_failed_error,
                            err.localizedMessage ?: err.javaClass.simpleName
                        )
                    }
                )
            }
        }
    }

    fun dismissError() {
        _localState.update { it.copy(errorMessage = null) }
    }

    private data class LocalDetailFlags(
        val isExporting: Boolean = false,
        val errorMessage: String? = null
    )

    class Factory(
        private val historyId: Long,
        private val examHistoryRepository: ExamHistoryRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ExamHistoryDetailViewModel(historyId, examHistoryRepository) as T
        }
    }
}
