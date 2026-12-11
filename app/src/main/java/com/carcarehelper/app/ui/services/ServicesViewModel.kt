package com.carcarehelper.app.ui.services

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.ServicePresetParams
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.ui.plan.PresetFormInput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** UI state of the Services tab; [historyService] != null opens its work history. */
data class ServicesUiState(
    val services: List<ServicePresetEntity> = emptyList(),
    /** The service whose work history is open; null = plain list. */
    val historyService: ServicePresetEntity? = null,
    /** The history rows of [historyService], newest first. */
    val history: List<ServiceWork> = emptyList(),
)

/**
 * Holds the services tab together: the preset list, the open service's work
 * history (timeline operations whose place matches the service name — see
 * [worksForService]) and the preset CRUD shared with the Plan tab's editor.
 */
class ServicesViewModel(
    private val servicePresetRepository: ServicePresetRepository,
    operationRepository: OperationRepository,
) : ViewModel() {
    /** Id of the service whose history is open; null = the plain list view. */
    private val historyServiceId = MutableStateFlow<Long?>(null)

    val uiState: StateFlow<ServicesUiState> =
        combine(
            servicePresetRepository.observeAll(),
            operationRepository.observeAll(),
            historyServiceId,
        ) { services, operations, selectedId ->
            val historyService = selectedId?.let { id -> services.firstOrNull { it.id == id } }
            ServicesUiState(
                services = services,
                historyService = historyService,
                history =
                    historyService
                        ?.let { service -> worksForService(operations, service.name) }
                        .orEmpty(),
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = ServicesUiState(),
        )

    fun openHistory(serviceId: Long) {
        historyServiceId.value = serviceId
    }

    fun closeHistory() {
        historyServiceId.value = null
    }

    /** Saves a service created or edited in [PresetFormDialog]; [id] == 0 inserts. */
    fun saveService(input: PresetFormInput) {
        viewModelScope.launch {
            servicePresetRepository.save(
                ServicePresetParams(
                    id = input.id,
                    name = input.name,
                    contact = input.contact,
                    address = input.address,
                    typicalWork = input.typicalWork,
                    mapsUrl = input.mapsUrl,
                ),
            )
        }
    }

    /**
     * Deletes a service. Timeline operations that named it keep their rows
     * (place is free text, no link), plans created from the preset keep their
     * titles — same soft-link semantics as the Plan tab.
     */
    fun deleteService(id: Long) {
        viewModelScope.launch { servicePresetRepository.deleteById(id) }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
