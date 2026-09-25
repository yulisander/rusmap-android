package com.alex.rusmap.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alex.rusmap.core.domain.offline.OfflineMapUse
import com.alex.rusmap.core.domain.offline.OfflinePackage
import com.alex.rusmap.data.offline.OfflineImportResult
import com.alex.rusmap.data.offline.OfflineMapsState
import com.alex.rusmap.data.offline.OfflinePackages
import com.alex.rusmap.platform.BinaryDocumentSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

sealed interface OfflineImportState {
    data object Idle : OfflineImportState
    data class Copying(val copiedBytes: Long, val totalBytes: Long?) : OfflineImportState
    data class Imported(val pkg: OfflinePackage) : OfflineImportState
    data class Rejected(val problems: List<String>) : OfflineImportState
}

data class OfflineMapsUiState(
    val maps: OfflineMapsState = OfflineMapsState(),
    val import: OfflineImportState = OfflineImportState.Idle,
)

/** Settings → Офлайн-карты: import (with progress and cancel), choice of package and when to use it, removal. */
class OfflineMapsViewModel(
    private val packages: OfflinePackages,
    private val documents: BinaryDocumentSource,
) : ViewModel() {
    private val importState = MutableStateFlow<OfflineImportState>(OfflineImportState.Idle)
    private var importJob: Job? = null

    val state: StateFlow<OfflineMapsUiState> = combine(packages.state, importState, ::OfflineMapsUiState)
        .stateIn(viewModelScope, SharingStarted.Eagerly, OfflineMapsUiState(packages.state.value))

    fun import(uri: String) {
        if (importJob?.isActive == true) return
        importJob = viewModelScope.launch {
            importState.value = try {
                val info = documents.describe(uri)
                importState.value = OfflineImportState.Copying(0, info.sizeBytes)
                var reported = 0L
                val result = packages.import(info.displayName, info.sizeBytes, { documents.open(uri) }) { copied ->
                    if (copied - reported >= PROGRESS_STEP_BYTES) {
                        reported = copied
                        importState.value = OfflineImportState.Copying(copied, info.sizeBytes)
                    }
                }
                when (result) {
                    is OfflineImportResult.Imported -> OfflineImportState.Imported(result.pkg)
                    is OfflineImportResult.Rejected -> OfflineImportState.Rejected(result.problems)
                }
            } catch (e: CancellationException) {
                importState.value = OfflineImportState.Idle
                throw e
            } catch (_: IOException) {
                OfflineImportState.Rejected(listOf("не удалось открыть файл"))
            } catch (_: SecurityException) {
                OfflineImportState.Rejected(listOf("нет доступа к файлу"))
            }
        }
    }

    fun cancelImport() {
        importJob?.cancel()
        importState.value = OfflineImportState.Idle
    }

    fun select(id: String?) {
        viewModelScope.launch { packages.select(id, packages.state.value.use) }
    }

    fun setUse(use: OfflineMapUse) {
        viewModelScope.launch { packages.select(packages.state.value.activeId, use) }
    }

    fun remove(id: String) {
        viewModelScope.launch { packages.remove(id) }
    }

    fun dismissResult() {
        if (importState.value !is OfflineImportState.Copying) importState.value = OfflineImportState.Idle
    }

    private companion object {
        const val PROGRESS_STEP_BYTES = 4L * 1024 * 1024
    }
}
