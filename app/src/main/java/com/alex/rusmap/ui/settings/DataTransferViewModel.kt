package com.alex.rusmap.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alex.rusmap.core.data.transfer.ImportParseResult
import com.alex.rusmap.core.data.transfer.UserDataJson
import com.alex.rusmap.core.domain.repository.UserDataRepository
import com.alex.rusmap.core.domain.transfer.ImportMode
import com.alex.rusmap.core.domain.transfer.ImportSummary
import com.alex.rusmap.core.domain.transfer.UserDataBundle
import com.alex.rusmap.core.domain.util.WallClock
import com.alex.rusmap.platform.FileTooLargeException
import com.alex.rusmap.platform.TextDocumentStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException

sealed interface TransferState {
    data object Idle : TransferState
    data object Working : TransferState
    data class Exported(val favorites: Int, val groups: Int, val historyEntries: Int) : TransferState
    data object ExportFailed : TransferState
    data class Preview(val bundle: UserDataBundle, val exportedAt: String) : TransferState
    data class Imported(val summary: ImportSummary) : TransferState
    data class Invalid(val errors: List<String>) : TransferState
    data object ReadFailed : TransferState
}

/** Versioned JSON export/import through the Storage Access Framework, with preview and strict validation. */
class DataTransferViewModel(
    private val userDataRepository: UserDataRepository,
    private val documents: TextDocumentStore,
    private val wallClock: WallClock,
    private val appVersion: String,
) : ViewModel() {
    private val _state = MutableStateFlow<TransferState>(TransferState.Idle)
    val state: StateFlow<TransferState> = _state.asStateFlow()

    fun export(uri: String) {
        _state.value = TransferState.Working
        viewModelScope.launch {
            _state.value = try {
                val bundle = userDataRepository.exportBundle()
                documents.write(uri, UserDataJson.encode(bundle, Instant.ofEpochMilli(wallClock.nowMillis()), appVersion))
                TransferState.Exported(bundle.favorites.size, bundle.groups.size, bundle.searchHistory.size + bundle.routeHistory.size)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                TransferState.ExportFailed
            } catch (_: SecurityException) {
                TransferState.ExportFailed
            }
        }
    }

    fun readForImport(uri: String) {
        _state.value = TransferState.Working
        viewModelScope.launch {
            val text = try {
                documents.read(uri, UserDataJson.MAX_FILE_BYTES)
            } catch (e: CancellationException) {
                throw e
            } catch (_: FileTooLargeException) {
                _state.value = TransferState.Invalid(listOf("Файл слишком большой (максимум 5 МБ)."))
                return@launch
            } catch (_: IOException) {
                _state.value = TransferState.ReadFailed
                return@launch
            } catch (_: SecurityException) {
                _state.value = TransferState.ReadFailed
                return@launch
            }
            _state.value = when (val parsed = UserDataJson.decode(text, wallClock.nowMillis())) {
                is ImportParseResult.Valid -> TransferState.Preview(parsed.bundle, parsed.exportedAt)
                is ImportParseResult.Invalid -> TransferState.Invalid(parsed.errors)
            }
        }
    }

    fun confirmImport(mode: ImportMode) {
        val preview = _state.value as? TransferState.Preview ?: return
        _state.value = TransferState.Working
        viewModelScope.launch {
            _state.value = TransferState.Imported(userDataRepository.importBundle(preview.bundle, mode))
        }
    }

    fun dismiss() {
        _state.value = TransferState.Idle
    }
}
