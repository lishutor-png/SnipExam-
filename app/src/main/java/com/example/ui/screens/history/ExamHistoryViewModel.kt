package com.example.ui.screens.history

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.local.dao.ExamHistoryWithLogs
import com.example.data.local.entity.ExamHistoryStatus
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

data class ExamHistoryStats(
    val total: Int = 0,
    val completed: Int = 0,
    val timeExpired: Int = 0,
    val interrupted: Int = 0,
    val cancelled: Int = 0,
    val inProgress: Int = 0
) {
    val deletableCount: Int
        get() = total - inProgress
}

data class ExamHistoryUiState(
    val items: List<ExamHistoryWithLogs> = emptyList(),
    val stats: ExamHistoryStats = ExamHistoryStats(),
    val isLoading: Boolean = false,
    val pendingDeleteHistoryId: Long? = null,
    val showDeleteAllDialog: Boolean = false,
    val isBusy: Boolean = false,
    val errorMessage: String? = null
)

class ExamHistoryViewModel(
    private val examHistoryRepository: ExamHistoryRepository
) : ViewModel() {

    private val _localState = MutableStateFlow(LocalFlags())

    private val safeHistoryFlow = examHistoryRepository.observeAllHistoryWithLogs()
        .catch { emit(emptyList()) }

    val uiState: StateFlow<ExamHistoryUiState> = combine(
        safeHistoryFlow,
        _localState
    ) { items, flags ->
        val stats = ExamHistoryStats(
            total = items.size,
            completed = items.count { it.history.status == ExamHistoryStatus.SELESAI },
            timeExpired = items.count { it.history.status == ExamHistoryStatus.WAKTU_HABIS },
            interrupted = items.count { it.history.status == ExamHistoryStatus.TERGANGGU },
            cancelled = items.count { it.history.status == ExamHistoryStatus.DIBATALKAN },
            inProgress = items.count { it.history.status == ExamHistoryStatus.SEDANG_BERLANGSUNG }
        )
        ExamHistoryUiState(
            items = items,
            stats = stats,
            isLoading = false,
            pendingDeleteHistoryId = flags.pendingDeleteHistoryId,
            showDeleteAllDialog = flags.showDeleteAllDialog,
            isBusy = flags.isBusy,
            errorMessage = flags.errorMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ExamHistoryUiState(isLoading = true)
    )

    fun requestDeleteSingle(historyId: Long) {
        _localState.update { it.copy(pendingDeleteHistoryId = historyId, errorMessage = null) }
    }

    fun dismissDeleteSingle() {
        _localState.update { it.copy(pendingDeleteHistoryId = null) }
    }

    fun confirmDeleteSingle(errorFallback: String) {
        val targetId = _localState.value.pendingDeleteHistoryId ?: return
        _localState.update { it.copy(pendingDeleteHistoryId = null, isBusy = true, errorMessage = null) }
        viewModelScope.launch {
            val result = examHistoryRepository.deleteFinishedHistory(targetId)
            _localState.update { flags ->
                flags.copy(
                    isBusy = false,
                    errorMessage = if (result.isFailure) errorFallback else null
                )
            }
        }
    }

    fun requestDeleteAllFinished() {
        _localState.update { it.copy(showDeleteAllDialog = true, errorMessage = null) }
    }

    fun dismissDeleteAllFinished() {
        _localState.update { it.copy(showDeleteAllDialog = false) }
    }

    fun confirmDeleteAllFinished(errorFallback: String) {
        _localState.update { it.copy(showDeleteAllDialog = false, isBusy = true, errorMessage = null) }
        viewModelScope.launch {
            val result = examHistoryRepository.deleteAllFinishedHistory()
            _localState.update { flags ->
                flags.copy(
                    isBusy = false,
                    errorMessage = if (result.isFailure) errorFallback else null
                )
            }
        }
    }

    fun exportAllToPdf(context: Context) {
        exportAll(context, asPdf = true)
    }

    fun exportAllToCsv(context: Context) {
        exportAll(context, asPdf = false)
    }

    private fun exportAll(context: Context, asPdf: Boolean) {
        if (_localState.value.isBusy) return
        viewModelScope.launch {
            _localState.update { it.copy(isBusy = true, errorMessage = null) }
            val items = examHistoryRepository.getAllHistoryWithLogsOnce()
            if (items.isEmpty()) {
                _localState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = context.getString(R.string.history_export_empty_error)
                    )
                }
                return@launch
            }

            val fileResult = withContext(Dispatchers.IO) {
                if (asPdf) {
                    ExamReportExporter.exportToPdf(context, items)
                } else {
                    ExamReportExporter.exportToCsv(context, items)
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
                    isBusy = false,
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

    private data class LocalFlags(
        val pendingDeleteHistoryId: Long? = null,
        val showDeleteAllDialog: Boolean = false,
        val isBusy: Boolean = false,
        val errorMessage: String? = null
    )

    class Factory(
        private val examHistoryRepository: ExamHistoryRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ExamHistoryViewModel(examHistoryRepository) as T
        }
    }
}
