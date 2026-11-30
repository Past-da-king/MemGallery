package com.example.memgallery.ui.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.memgallery.data.local.entity.MemoryEntity
import com.example.memgallery.data.repository.MemoryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MemoryUpdateViewModel @Inject constructor(
    private val memoryRepository: MemoryRepository,
    settingsRepository: com.example.memgallery.data.repository.SettingsRepository
) : ViewModel() {

    private val _memory = MutableStateFlow<MemoryEntity?>(null)
    val memory: StateFlow<MemoryEntity?> = _memory.asStateFlow()

    /** Name of the active AI provider (GEMINI, GROQ, LOCAL, CUSTOM). */
    val providerKey: StateFlow<String> = settingsRepository.aiProviderFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, "GEMINI")

    fun loadMemory(memoryId: Int) {
        viewModelScope.launch {
            memoryRepository.getMemory(memoryId).collect {
                _memory.value = it
            }
        }
    }

    /** Try the analysis again after it failed, e.g. after importing a working model. */
    fun reprocess(memoryId: Int) {
        viewModelScope.launch { memoryRepository.reprocessMemory(memoryId) }
    }

    fun updateMemory(memory: MemoryEntity) {
        viewModelScope.launch {
            memoryRepository.updateMemory(memory)
            memoryRepository.reprocessMemory(memory.id)
        }
    }
}
