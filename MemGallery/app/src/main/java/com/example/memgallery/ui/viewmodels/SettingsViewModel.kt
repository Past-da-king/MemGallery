package com.example.memgallery.ui.viewmodels

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.memgallery.R
import com.example.memgallery.data.remote.GeminiService
import com.example.memgallery.data.repository.SettingsRepository
import com.example.memgallery.service.EdgeGestureService
import com.example.memgallery.BuildConfig
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface ApiKeyUiState {
    object Idle : ApiKeyUiState
    object Loading : ApiKeyUiState
    data class Success(val message: String) : ApiKeyUiState
    data class Error(val message: String) : ApiKeyUiState
}

sealed interface BackupUiState {
    object Idle : BackupUiState
    object Loading : BackupUiState
    data class Success(val message: String) : BackupUiState
    data class Error(val message: String) : BackupUiState
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val geminiService: GeminiService,
    private val chatGeminiService: com.example.memgallery.data.remote.ChatGeminiService,
    private val backupRepository: com.example.memgallery.data.repository.BackupRepository,
    private val githubService: com.example.memgallery.data.remote.github.GitHubService,
    private val openAICompatibleProvider: com.example.memgallery.data.remote.ai.OpenAICompatibleProvider,
    private val geminiProvider: com.example.memgallery.data.remote.ai.GeminiProvider,
    private val groqProvider: com.example.memgallery.data.remote.ai.GroqProvider,
    private val deepSeekProvider: com.example.memgallery.data.remote.ai.DeepSeekProvider,
    private val localAIProvider: com.example.memgallery.data.remote.ai.LocalAIProvider
) : ViewModel() {

    // Backup State
    private val _backupUiState = MutableStateFlow<BackupUiState>(BackupUiState.Idle)
    val backupUiState: StateFlow<BackupUiState> = _backupUiState.asStateFlow()


    val autoIndexScreenshots: StateFlow<Boolean> = settingsRepository.autoIndexScreenshotsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    // API Key State
    private val _apiKeyUiState = MutableStateFlow<ApiKeyUiState>(ApiKeyUiState.Idle)
    val apiKeyUiState: StateFlow<ApiKeyUiState> = _apiKeyUiState.asStateFlow()

    private val _apiKey = MutableStateFlow("")
    val apiKey: StateFlow<String> = _apiKey.asStateFlow()

    // AI Provider Selection
    val aiProvider: StateFlow<String> = settingsRepository.aiProviderFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = "GEMINI"
        )

    // Groq API Key State
    private val _groqApiKey = MutableStateFlow("")
    val groqApiKey: StateFlow<String> = _groqApiKey.asStateFlow()

    private val _groqApiKeyUiState = MutableStateFlow<ApiKeyUiState>(ApiKeyUiState.Idle)
    val groqApiKeyUiState: StateFlow<ApiKeyUiState> = _groqApiKeyUiState.asStateFlow()

    // Groq Model State
    val groqModelId: StateFlow<String> = settingsRepository.groqModelIdFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = "meta-llama/llama-4-maverick-17b-128e-instruct"
        )

    // Gemini Model State
    val geminiModelId: StateFlow<String> = settingsRepository.geminiModelIdFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = com.example.memgallery.data.remote.ai.GeminiModels.FALLBACK_DEFAULT
        )

    private val _availableGeminiModels = MutableStateFlow<List<String>>(emptyList())
    val availableGeminiModels: StateFlow<List<String>> = _availableGeminiModels.asStateFlow()

    private val _isLoadingGeminiModels = MutableStateFlow(false)
    val isLoadingGeminiModels: StateFlow<Boolean> = _isLoadingGeminiModels.asStateFlow()

    val maxToolCalls: StateFlow<Int> = settingsRepository.maxToolCallsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 3
        )

    // Notification Preferences
    val notificationsEnabled: StateFlow<Boolean> = settingsRepository.notificationsEnabledFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = true
        )

    val notificationFilter: StateFlow<String> = settingsRepository.notificationFilterFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = "ALL"
        )

    // Share Sheet Preference
    val showInShareSheet: StateFlow<Boolean> = settingsRepository.showInShareSheetFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = true
        )

    // Onboarding State
    val isOnboardingCompleted: StateFlow<Boolean> = settingsRepository.isOnboardingCompletedFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    // Task Screen State
    val taskScreenEnabled: StateFlow<Boolean> = settingsRepository.taskScreenEnabledFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = true
        )

    // Highlights State
    val showHighlights: StateFlow<Boolean> = settingsRepository.showHighlightsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = true
        )

    // User System Prompt State
    private val _userSystemPrompt = MutableStateFlow("")
    val userSystemPrompt: StateFlow<String> = _userSystemPrompt.asStateFlow()

    // User Context State
    private val _userContextSummary = MutableStateFlow("")
    val userContextSummary: StateFlow<String> = _userContextSummary.asStateFlow()

    val userContextGenerationFrequency: StateFlow<String> = settingsRepository.userContextGenerationFrequencyFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = "DAILY"
        )

    private val _isGeneratingContext = MutableStateFlow(false)
    val isGeneratingContext: StateFlow<Boolean> = _isGeneratingContext.asStateFlow()

    // Theme Settings
    val dynamicThemingEnabled: StateFlow<Boolean> = settingsRepository.dynamicThemingEnabledFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = true
        )

    val appThemeMode: StateFlow<String> = settingsRepository.appThemeModeFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = "SYSTEM"
        )

    val amoledModeEnabled: StateFlow<Boolean> = settingsRepository.amoledModeEnabledFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    val selectedColor: StateFlow<Int> = settingsRepository.selectedColorFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = -1
        )

    // Edge Gesture Settings
    val edgeGestureEnabled: StateFlow<Boolean> = settingsRepository.edgeGestureEnabledFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    val edgeGestureSide: StateFlow<String> = settingsRepository.edgeGestureSideFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = "RIGHT"
        )

    val edgeGestureActionSwipeUp: StateFlow<String> = settingsRepository.edgeGestureActionSwipeUpFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = "NONE"
        )

    val edgeGestureActionSwipeDown: StateFlow<String> = settingsRepository.edgeGestureActionSwipeDownFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = "NONE"
        )

    val edgeGestureActionDoubleTap: StateFlow<String> = settingsRepository.edgeGestureActionDoubleTapFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = "NONE"
        )

    // New Edge Gesture Appearance Settings
    val edgeGesturePositionY: StateFlow<Int> = settingsRepository.edgeGesturePositionYFlow
        .stateIn(scope = viewModelScope, started = SharingStarted.WhileSubscribed(5000), initialValue = 50)

    val edgeGestureHeightPercent: StateFlow<Int> = settingsRepository.edgeGestureHeightPercentFlow
        .stateIn(scope = viewModelScope, started = SharingStarted.WhileSubscribed(5000), initialValue = 30)

    val edgeGestureWidth: StateFlow<Int> = settingsRepository.edgeGestureWidthFlow
        .stateIn(scope = viewModelScope, started = SharingStarted.WhileSubscribed(5000), initialValue = 20)

    val edgeGestureDualHandles: StateFlow<Boolean> = settingsRepository.edgeGestureDualHandlesFlow
        .stateIn(scope = viewModelScope, started = SharingStarted.WhileSubscribed(5000), initialValue = false)

    val edgeGestureVisible: StateFlow<Boolean> = settingsRepository.edgeGestureVisibleFlow
        .stateIn(scope = viewModelScope, started = SharingStarted.WhileSubscribed(5000), initialValue = true)

    // New Behavior Settings
    val audioAutoStart: StateFlow<Boolean> = settingsRepository.audioAutoStartFlow
        .stateIn(scope = viewModelScope, started = SharingStarted.WhileSubscribed(5000), initialValue = true)

    val postCaptureBehavior: StateFlow<String> = settingsRepository.postCaptureBehaviorFlow
        .stateIn(scope = viewModelScope, started = SharingStarted.WhileSubscribed(5000), initialValue = "FOREGROUND")

    val autoRemindersEnabled: StateFlow<Boolean> = settingsRepository.autoRemindersEnabledFlow
        .stateIn(scope = viewModelScope, started = SharingStarted.WhileSubscribed(5000), initialValue = true)

    val syncDeletionEnabled: StateFlow<Boolean> = settingsRepository.syncDeletionEnabledFlow
        .stateIn(scope = viewModelScope, started = SharingStarted.WhileSubscribed(5000), initialValue = false)


    // External Task Manager Integration
    val externalTaskManager: StateFlow<String> = settingsRepository.externalTaskManagerFlow
        .stateIn(scope = viewModelScope, started = SharingStarted.WhileSubscribed(5000), initialValue = "NONE")

    // Custom / OpenAI Compatible Settings
    private val _customBaseUrl = MutableStateFlow("https://api.openai.com/v1/")
    val customBaseUrl: StateFlow<String> = _customBaseUrl.asStateFlow()

    private val _customModelName = MutableStateFlow("gpt-4o")
    val customModelName: StateFlow<String> = _customModelName.asStateFlow()

    private val _customApiKey = MutableStateFlow("")
    val customApiKey: StateFlow<String> = _customApiKey.asStateFlow()

    private val _customUiState = MutableStateFlow<ApiKeyUiState>(ApiKeyUiState.Idle)
    val customUiState: StateFlow<ApiKeyUiState> = _customUiState.asStateFlow()

    // Local Model Configuration
    val localModelPath: StateFlow<String?> = settingsRepository.localModelPathFlow
        .stateIn(scope = viewModelScope, started = SharingStarted.WhileSubscribed(5000), initialValue = null)

    private val _localModelImportState = MutableStateFlow<ApiKeyUiState>(ApiKeyUiState.Idle) // Reuse ApiKeyUiState for simplicity or create new
    val localModelImportState: StateFlow<ApiKeyUiState> = _localModelImportState.asStateFlow()

    /** The result of really loading the on-device model and asking it one question. */
    private val _localModelTestState = MutableStateFlow<ApiKeyUiState>(ApiKeyUiState.Idle)
    val localModelTestState: StateFlow<ApiKeyUiState> = _localModelTestState.asStateFlow()

    // Version Information
    val latestAvailableVersion: StateFlow<String?> = settingsRepository.latestAvailableVersionFlow
        .stateIn(scope = viewModelScope, started = SharingStarted.WhileSubscribed(5000), initialValue = null)

    val latestChangeLog: StateFlow<String?> = settingsRepository.latestChangeLogFlow
        .stateIn(scope = viewModelScope, started = SharingStarted.WhileSubscribed(5000), initialValue = null)

    val lastSeenVersion: StateFlow<String?> = settingsRepository.lastSeenVersionFlow
        .stateIn(scope = viewModelScope, started = SharingStarted.WhileSubscribed(5000), initialValue = null)

    val hasShownUpdateLog: StateFlow<Boolean> = settingsRepository.hasShownUpdateLogFlow
        .stateIn(scope = viewModelScope, started = SharingStarted.WhileSubscribed(5000), initialValue = true)

    init {
        // Initialize custom settings from repository
        viewModelScope.launch {
            _customBaseUrl.value = settingsRepository.customBaseUrlFlow.first()
            _customModelName.value = settingsRepository.customModelNameFlow.first()
            _customApiKey.value = settingsRepository.customApiKeyFlow.first() ?: ""
        }
    }

    private val _updateCheckState = MutableStateFlow<ApiKeyUiState>(ApiKeyUiState.Idle)
    val updateCheckState: StateFlow<ApiKeyUiState> = _updateCheckState.asStateFlow()

    fun setAutoIndexScreenshots(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutoIndexScreenshots(enabled)
        }
    }

    fun setAutoRemindersEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutoRemindersEnabled(enabled)
        }
    }

    fun setSyncDeletionEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setSyncDeletionEnabled(enabled)
        }
    }

    // API Key Actions
    fun onApiKeyChange(newKey: String) {
        _apiKey.value = newKey
    }

    fun validateAndSaveKey() {
        viewModelScope.launch {
            _apiKeyUiState.value = ApiKeyUiState.Loading
            val key = _apiKey.value
            if (key.isBlank()) {
                _apiKeyUiState.value = ApiKeyUiState.Error(context.getString(R.string.vm_api_key_empty))
                return@launch
            }

            // Check the key against Gemini itself, whatever the Main brain is.
            val result = geminiProvider.validateApiKey(key)

            result.onSuccess {
                settingsRepository.saveApiKey(key)
                geminiProvider.initialize(key)
                chatGeminiService.initialize(key)
                _apiKeyUiState.value = ApiKeyUiState.Success(context.getString(R.string.vm_api_key_valid))
            }.onFailure {
                _apiKeyUiState.value = ApiKeyUiState.Error(context.getString(R.string.vm_api_key_invalid))
            }
        }
    }

    fun clearKey() {
        viewModelScope.launch {
            settingsRepository.clearApiKey()
            geminiService.disable()
            _apiKey.value = ""
            _apiKeyUiState.value = ApiKeyUiState.Idle
        }
    }

    // AI Provider Selection Actions
    fun setAiProvider(provider: String) {
        viewModelScope.launch {
            settingsRepository.setAiProvider(provider)
        }
    }

    // Per-job providers: Main brain, Voice transcription, Images
    val voiceProvider: StateFlow<String> = settingsRepository.voiceProviderFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "GEMINI")
    val imageProvider: StateFlow<String> = settingsRepository.imageProviderFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "GEMINI")

    fun setVoiceProvider(provider: String) { viewModelScope.launch { settingsRepository.setVoiceProvider(provider) } }
    fun setImageProvider(provider: String) { viewModelScope.launch { settingsRepository.setImageProvider(provider) } }

    // Which providers have a saved key (shown as "Key saved" on each provider row)
    private val _savedKeys = MutableStateFlow<Set<String>>(emptySet())
    val savedKeys: StateFlow<Set<String>> = _savedKeys.asStateFlow()
    fun refreshSavedKeys() {
        viewModelScope.launch {
            val out = mutableSetOf<String>()
            if (!settingsRepository.apiKeyFlow.first().isNullOrBlank()) out += "GEMINI"
            if (!settingsRepository.groqApiKeyFlow.first().isNullOrBlank()) out += "GROQ"
            if (!settingsRepository.deepSeekApiKeyFlow.first().isNullOrBlank()) out += "DEEPSEEK"
            if (!settingsRepository.customApiKeyFlow.first().isNullOrBlank()) out += "OPENAI_COMPATIBLE"
            if (!settingsRepository.braveApiKeyFlow.first().isNullOrBlank()) out += "BRAVE"
            if (!settingsRepository.tavilyApiKeyFlow.first().isNullOrBlank()) out += "TAVILY"
            _savedKeys.value = out
        }
    }

    // DeepSeek
    private val _deepSeekApiKey = MutableStateFlow("")
    val deepSeekApiKey: StateFlow<String> = _deepSeekApiKey.asStateFlow()
    private val _deepSeekUiState = MutableStateFlow<ApiKeyUiState>(ApiKeyUiState.Idle)
    val deepSeekUiState: StateFlow<ApiKeyUiState> = _deepSeekUiState.asStateFlow()
    val deepSeekModelId: StateFlow<String> = settingsRepository.deepSeekModelIdFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.example.memgallery.data.remote.ai.DeepSeekConfig.DEFAULT_MODEL)
    val deepSeekThinking: StateFlow<Boolean> = settingsRepository.deepSeekThinkingFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    private val _deepSeekModels = MutableStateFlow(com.example.memgallery.data.remote.ai.DeepSeekConfig.KNOWN_MODELS)
    val deepSeekModels: StateFlow<List<String>> = _deepSeekModels.asStateFlow()

    fun onDeepSeekApiKeyChange(k: String) { _deepSeekApiKey.value = k }
    fun setDeepSeekModelId(id: String) { viewModelScope.launch { settingsRepository.setDeepSeekModelId(id) } }
    fun setDeepSeekThinking(on: Boolean) { viewModelScope.launch { settingsRepository.setDeepSeekThinking(on) } }

    /** Key check and model list in one call (GET /models). Saves the key only when DeepSeek accepts it. */
    fun validateAndSaveDeepSeekKey() {
        viewModelScope.launch {
            val key = _deepSeekApiKey.value.trim()
            if (key.isBlank()) { _deepSeekUiState.value = ApiKeyUiState.Error(context.getString(R.string.vm_api_key_empty)); return@launch }
            _deepSeekUiState.value = ApiKeyUiState.Loading
            deepSeekProvider.fetchModels(key)
                .onSuccess { ids ->
                    settingsRepository.saveDeepSeekApiKey(key)
                    deepSeekProvider.initialize(key)
                    if (ids.isNotEmpty()) _deepSeekModels.value = ids
                    _deepSeekUiState.value = ApiKeyUiState.Success(context.getString(R.string.vm_deepseek_saved))
                    refreshSavedKeys()
                }
                .onFailure { _deepSeekUiState.value = ApiKeyUiState.Error(context.getString(R.string.vm_deepseek_invalid, it.message ?: "")) }
        }
    }

    fun clearDeepSeekKey() {
        viewModelScope.launch {
            settingsRepository.clearDeepSeekApiKey()
            deepSeekProvider.disable()
            _deepSeekApiKey.value = ""
            _deepSeekUiState.value = ApiKeyUiState.Idle
            refreshSavedKeys()
        }
    }

    // Web search
    val searchProvider: StateFlow<String> = settingsRepository.searchProviderFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "AUTO")
    private val _searchKey = MutableStateFlow("")
    val searchKey: StateFlow<String> = _searchKey.asStateFlow()
    private val _searchUiState = MutableStateFlow<ApiKeyUiState>(ApiKeyUiState.Idle)
    val searchUiState: StateFlow<ApiKeyUiState> = _searchUiState.asStateFlow()

    fun setSearchProvider(p: String) {
        viewModelScope.launch {
            settingsRepository.setSearchProvider(p)
            _searchKey.value = when (p) {
                "BRAVE" -> settingsRepository.braveApiKeyFlow.first().orEmpty()
                "TAVILY" -> settingsRepository.tavilyApiKeyFlow.first().orEmpty()
                else -> ""
            }
            _searchUiState.value = ApiKeyUiState.Idle
        }
    }
    fun onSearchKeyChange(k: String) { _searchKey.value = k }

    fun saveSearchKey() {
        viewModelScope.launch {
            val key = _searchKey.value.trim()
            when (settingsRepository.searchProviderFlow.first()) {
                "BRAVE" -> if (key.isBlank()) settingsRepository.clearBraveApiKey() else settingsRepository.saveBraveApiKey(key)
                "TAVILY" -> if (key.isBlank()) settingsRepository.clearTavilyApiKey() else settingsRepository.saveTavilyApiKey(key)
            }
            refreshSavedKeys()
            testSearch()
        }
    }

    /** One real search with the current setup, so the user sees which engine answers. */
    fun testSearch() {
        viewModelScope.launch {
            _searchUiState.value = ApiKeyUiState.Loading
            val outcome = com.example.memgallery.data.remote.search.WebSearchFactory(settingsRepository).searchOnce("memgallery test")
            _searchUiState.value = if (outcome.results.isEmpty()) ApiKeyUiState.Error(context.getString(R.string.vm_search_failed))
            else ApiKeyUiState.Success(context.getString(R.string.vm_search_ok, outcome.engine ?: ""))
        }
    }

    // Groq API Key Actions
    fun onGroqApiKeyChange(newKey: String) {
        _groqApiKey.value = newKey
    }

    fun validateAndSaveGroqKey() {
        viewModelScope.launch {
            _groqApiKeyUiState.value = ApiKeyUiState.Loading
            val key = _groqApiKey.value
            if (key.isBlank()) {
                _groqApiKeyUiState.value = ApiKeyUiState.Error(context.getString(R.string.vm_api_key_empty))
                return@launch
            }

            try {
                // Simple validation - try to create a client and make a test request
                settingsRepository.saveGroqApiKey(key)
                groqProvider.initialize(key)
                _groqApiKeyUiState.value = ApiKeyUiState.Success(context.getString(R.string.vm_groq_saved))
            } catch (e: Exception) {
                _groqApiKeyUiState.value = ApiKeyUiState.Error(context.getString(R.string.vm_error_with_msg, e.message ?: ""))
            }
        }
    }

    fun clearGroqKey() {
        viewModelScope.launch {
            settingsRepository.clearGroqApiKey()
            _groqApiKey.value = ""
            _groqApiKeyUiState.value = ApiKeyUiState.Idle
        }
    }

    fun setGroqModelId(modelId: String) {
        viewModelScope.launch {
            settingsRepository.setGroqModelId(modelId)
        }
    }

    fun setGeminiModelId(modelId: String) {
        viewModelScope.launch {
            settingsRepository.setGeminiModelId(modelId)
        }
    }

    /**
     * Fetch the list of Gemini models for the saved API key (or the typed-but-not-yet-saved
     * one in the editor). Result is empty on failure; UI falls back to a hardcoded list.
     */
    fun fetchGeminiModels() {
        viewModelScope.launch {
            val key = _apiKey.value.ifBlank { settingsRepository.apiKeyFlow.first().orEmpty() }
            if (key.isBlank()) return@launch
            _isLoadingGeminiModels.value = true
            geminiProvider.listAvailableModels(key)
                .onSuccess { _availableGeminiModels.value = it }
            _isLoadingGeminiModels.value = false
        }
    }

    fun setMaxToolCalls(count: Int) {
        viewModelScope.launch {
            settingsRepository.setMaxToolCalls(count)
        }
    }

    // Notification Actions
    fun toggleNotifications(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setNotificationsEnabled(enabled)
        }
    }

    fun setNotificationFilter(filter: String) {
        viewModelScope.launch {
            settingsRepository.setNotificationFilter(filter)
        }
    }

    // Share Sheet Actions
    fun setShowInShareSheet(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowInShareSheet(enabled)
        }
    }

    // Onboarding Actions
    fun completeOnboarding() {
        viewModelScope.launch {
            settingsRepository.setOnboardingCompleted(true)
        }
    }

    // Task Screen Actions
    fun setTaskScreenEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setTaskScreenEnabled(enabled)
        }
    }

    // Highlights Actions
    fun setShowHighlights(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowHighlights(enabled)
        }
    }

    // User System Prompt Actions
    fun onUserSystemPromptChange(prompt: String) {
        _userSystemPrompt.value = prompt
    }

    fun saveUserSystemPrompt() {
        viewModelScope.launch {
            settingsRepository.saveUserSystemPrompt(_userSystemPrompt.value)
        }
    }

    // User Context Actions
    fun onUserContextSummaryChange(summary: String) {
        _userContextSummary.value = summary
    }

    fun saveUserContextSummary() {
        viewModelScope.launch {
            settingsRepository.saveUserContextSummary(_userContextSummary.value)
        }
    }

    fun setUserContextGenerationFrequency(frequency: String) {
        viewModelScope.launch {
            settingsRepository.setUserContextGenerationFrequency(frequency)
        }
    }

    fun generateUserContext() {
        viewModelScope.launch {
            _isGeneratingContext.value = true
            try {
                val result = chatGeminiService.generateUserContext()
                result.onSuccess { summary ->
                    onUserContextSummaryChange(summary)
                    // The repo call inside service already saves it, but we can save explicitly to be sure or just rely on flow
                    // Actually, generateUserContext in service calls settingsRepository.saveUserContextSummary(summary)
                    // So we just update our local state to reflect it immediately if needed (or rely on the flow collection)
                }
            } catch (e: Exception) {
               // Handle error
            } finally {
                _isGeneratingContext.value = false
            }
        }
    }

    fun setDynamicThemingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDynamicThemingEnabled(enabled)
        }
    }

    fun setAppThemeMode(mode: String) {
        viewModelScope.launch {
            settingsRepository.setAppThemeMode(mode)
        }
    }

    fun setAmoledModeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAmoledModeEnabled(enabled)
        }
    }

    fun setSelectedColor(color: Int) {
        viewModelScope.launch {
            settingsRepository.setSelectedColor(color)
        }
    }

    fun setEdgeGestureEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setEdgeGestureEnabled(enabled)
            if (enabled) {
                startEdgeGestureService()
            } else {
                stopEdgeGestureService()
            }
        }
    }

    private fun startEdgeGestureService() {
        val intent = Intent(context, EdgeGestureService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    private fun stopEdgeGestureService() {
        val intent = Intent(context, EdgeGestureService::class.java)
        context.stopService(intent)
    }

    fun setEdgeGestureSide(side: String) {
        viewModelScope.launch {
            settingsRepository.setEdgeGestureSide(side)
        }
    }

    fun setEdgeGestureActionSwipeUp(action: String) {
        viewModelScope.launch {
            settingsRepository.setEdgeGestureActionSwipeUp(action)
        }
    }

    fun setEdgeGestureActionSwipeDown(action: String) {
        viewModelScope.launch {
            settingsRepository.setEdgeGestureActionSwipeDown(action)
        }
    }

    fun setEdgeGestureActionDoubleTap(action: String) {
        viewModelScope.launch {
            settingsRepository.setEdgeGestureActionDoubleTap(action)
        }
    }

    // New Setters
    fun setEdgeGesturePositionY(percent: Int) {
        viewModelScope.launch { settingsRepository.setEdgeGesturePositionY(percent) }
    }

    fun setEdgeGestureHeightPercent(percent: Int) {
        viewModelScope.launch { settingsRepository.setEdgeGestureHeightPercent(percent) }
    }

    fun setEdgeGestureWidth(width: Int) {
        viewModelScope.launch { settingsRepository.setEdgeGestureWidth(width) }
    }

    fun setEdgeGestureDualHandles(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setEdgeGestureDualHandles(enabled) }
    }

    fun setEdgeGestureVisible(visible: Boolean) {
        viewModelScope.launch { settingsRepository.setEdgeGestureVisible(visible) }
    }

    fun setAudioAutoStart(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAudioAutoStart(enabled) }
    }

    fun setPostCaptureBehavior(behavior: String) {
        viewModelScope.launch { settingsRepository.setPostCaptureBehavior(behavior) }
    }


    fun setExternalTaskManager(manager: String) {
        viewModelScope.launch { settingsRepository.setExternalTaskManager(manager) }
    }


    fun importLocalModel(uri: android.net.Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            _localModelImportState.value = ApiKeyUiState.Loading
            try {
                // First, delete any existing local model files to prevent accumulation
                context.filesDir.listFiles()?.filter { 
                    it.name.startsWith("local_model_") 
                }?.forEach { oldFile ->
                    oldFile.delete()
                    android.util.Log.d("SettingsViewModel", "Deleted old model: ${oldFile.name}")
                }
                
                // Determine the file extension from the URI
                val contentResolver = context.contentResolver
                val mimeType = contentResolver.getType(uri)
                val extension = when {
                    uri.path?.contains(".task") == true -> "task"
                    uri.path?.contains(".tflite") == true -> "tflite"
                    uri.path?.contains(".literlm") == true -> "literlm"
                    mimeType?.contains("octet-stream") == true -> "bin"
                    else -> uri.lastPathSegment?.substringAfterLast('.', "bin") ?: "bin"
                }
                
                val inputStream = contentResolver.openInputStream(uri) 
                    ?: throw java.io.IOException("Cannot open input stream")
                
                val fileName = "local_model_" + System.currentTimeMillis() + "." + extension
                val file = java.io.File(context.filesDir, fileName)
                
                file.outputStream().use { output ->
                    inputStream.copyTo(output)
                }

                val absolutePath = file.absolutePath
                settingsRepository.setLocalModelPath(absolutePath)
                _localModelImportState.value = ApiKeyUiState.Success(context.getString(R.string.vm_local_model_imported))
                // The import used to stop here and the screen said "Model loaded", which only meant a file had been
                // copied. Open it now, so a file MediaPipe cannot use fails here with a reason instead of later in
                // silence (issue #16).
                _localModelTestState.value = ApiKeyUiState.Loading
                _localModelTestState.value = loadAndAskLocalModel()
            } catch (e: Throwable) {
                _localModelImportState.value = ApiKeyUiState.Error(context.getString(R.string.vm_local_import_failed, e.message ?: ""))
            }
        }
    }

    /** Tap Test in Settings: load the model and let it answer, so "loaded" means loaded. */
    fun testLocalModel() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            _localModelTestState.value = ApiKeyUiState.Loading
            _localModelTestState.value = loadAndAskLocalModel()
        }
    }

    private suspend fun loadAndAskLocalModel(): ApiKeyUiState = try {
        localAIProvider.selfTest().fold(
            onSuccess = { ApiKeyUiState.Success(context.getString(R.string.vm_local_model_loaded_ok, it)) },
            onFailure = { ApiKeyUiState.Error(context.getString(R.string.vm_local_model_load_failed, it.message ?: "")) }
        )
    } catch (e: Throwable) {
        ApiKeyUiState.Error(context.getString(R.string.vm_local_model_load_failed, e.message ?: ""))
    }

    fun clearLocalModel() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // Get the current model path before clearing
                val currentPath = settingsRepository.localModelPathFlow.first()
                if (!currentPath.isNullOrBlank()) {
                    val file = java.io.File(currentPath)
                    if (file.exists()) {
                        val deleted = file.delete()
                        android.util.Log.d("SettingsViewModel", "Model file deleted: $deleted, path: $currentPath")
                    }
                }
                
                // Also clean up any orphaned model files in filesDir
                context.filesDir.listFiles()?.filter { 
                    it.name.startsWith("local_model_") 
                }?.forEach { orphanFile ->
                    orphanFile.delete()
                    android.util.Log.d("SettingsViewModel", "Cleaned up orphan model: ${orphanFile.name}")
                }
                
            } catch (e: Exception) {
                android.util.Log.e("SettingsViewModel", "Error deleting model file", e)
            }
            
            // Clear the path reference
            settingsRepository.setLocalModelPath("")
            _localModelImportState.value = ApiKeyUiState.Idle
            _localModelTestState.value = ApiKeyUiState.Idle
        }
    }

    init {
        viewModelScope.launch {
            _apiKey.value = settingsRepository.apiKeyFlow.first() ?: ""
            _groqApiKey.value = settingsRepository.groqApiKeyFlow.first() ?: ""
            _deepSeekApiKey.value = settingsRepository.deepSeekApiKeyFlow.first() ?: ""
            refreshSavedKeys()
            val sp = settingsRepository.searchProviderFlow.first()
            _searchKey.value = when (sp) {
                "BRAVE" -> settingsRepository.braveApiKeyFlow.first().orEmpty()
                "TAVILY" -> settingsRepository.tavilyApiKeyFlow.first().orEmpty()
                else -> ""
            }
            _userSystemPrompt.value = settingsRepository.userSystemPromptFlow.first()
            _userContextSummary.value = settingsRepository.userContextSummaryFlow.first()
        }
    }

    // Backup Actions
    fun exportBackup(uri: android.net.Uri) {
        viewModelScope.launch {
            _backupUiState.value = BackupUiState.Loading
            backupRepository.exportBackup(uri).collect { result ->
                result.onSuccess {
                    _backupUiState.value = BackupUiState.Success(context.getString(R.string.vm_backup_exported))
                }.onFailure { e ->
                    _backupUiState.value = BackupUiState.Error(context.getString(R.string.vm_backup_export_failed, e.localizedMessage ?: ""))
                }
            }
        }
    }

    fun importBackup(uri: android.net.Uri) {
        viewModelScope.launch {
            _backupUiState.value = BackupUiState.Loading
            backupRepository.importBackup(uri).collect { result ->
                result.onSuccess { count ->
                    _backupUiState.value = BackupUiState.Success(context.getString(R.string.vm_backup_imported, count))
                }.onFailure { e ->
                    _backupUiState.value = BackupUiState.Error(context.getString(R.string.vm_backup_import_failed, e.localizedMessage ?: ""))
                }
            }
        }
    }

    fun resetBackupState() {
        _backupUiState.value = BackupUiState.Idle
    }

    fun checkForUpdates() {
        viewModelScope.launch {
            _updateCheckState.value = ApiKeyUiState.Loading
            try {
                val response = githubService.getLatestRelease()
                if (response.isSuccessful) {
                    val latestRelease = response.body()
                    if (latestRelease != null) {
                        settingsRepository.setLatestAvailableVersion(latestRelease.tagName)
                        settingsRepository.setLatestChangeLog(latestRelease.body)
                        
                        val isNewer = isNewerVersion(latestRelease.tagName, BuildConfig.VERSION_NAME)
                        if (isNewer) {
                            _updateCheckState.value = ApiKeyUiState.Success(context.getString(R.string.vm_update_new_version, latestRelease.tagName))
                        } else {
                            _updateCheckState.value = ApiKeyUiState.Success(context.getString(R.string.vm_update_up_to_date))
                        }
                    } else {
                        _updateCheckState.value = ApiKeyUiState.Error(context.getString(R.string.vm_update_parse_failed))
                    }
                } else {
                    _updateCheckState.value = ApiKeyUiState.Error(context.getString(R.string.vm_update_failed_with_msg, response.message() ?: ""))
                }
            } catch (e: Exception) {
                _updateCheckState.value = ApiKeyUiState.Error(context.getString(R.string.vm_update_network_error, e.message ?: ""))
            }
        }
    }

    private fun isNewerVersion(latest: String, current: String): Boolean {
        val latestClean = latest.removePrefix("v").split(".")
        val currentClean = current.removePrefix("v").split(".")

        for (i in 0 until minOf(latestClean.size, currentClean.size)) {
            val l = latestClean[i].toIntOrNull() ?: 0
            val c = currentClean[i].toIntOrNull() ?: 0
            if (l > c) return true
            if (l < c) return false
        }
        return latestClean.size > currentClean.size
    }

    fun setHasShownUpdateLog(shown: Boolean) {
        viewModelScope.launch {
            settingsRepository.setHasShownUpdateLog(shown)
        }
    }

    // Custom AI Settings Actions
    fun setCustomBaseUrl(url: String) {
        _customBaseUrl.value = url
    }

    fun setCustomModelName(name: String) {
        _customModelName.value = name
    }

    fun onCustomApiKeyChange(key: String) {
        _customApiKey.value = key
    }

    fun validateAndSaveCustomSettings() {
        viewModelScope.launch {
            _customUiState.value = ApiKeyUiState.Loading
            
            val url = _customBaseUrl.value
            val model = _customModelName.value
            val key = _customApiKey.value

            val result = openAICompatibleProvider.validateCustomSettings(
                apiKey = key,
                baseUrl = url,
                modelName = model
            )

            result.onSuccess {
                settingsRepository.setCustomBaseUrl(url)
                settingsRepository.setCustomModelName(model)
                settingsRepository.saveCustomApiKey(key)
                _customUiState.value = ApiKeyUiState.Success(context.getString(R.string.vm_custom_validated))
            }.onFailure { e ->
                _customUiState.value = ApiKeyUiState.Error(context.getString(R.string.vm_custom_validation_failed, e.message ?: ""))
            }
        }
    }

    fun clearCustomKey() {
        viewModelScope.launch {
            _customApiKey.value = ""
            settingsRepository.clearCustomApiKey()
            _customUiState.value = ApiKeyUiState.Idle
        }
    }
}