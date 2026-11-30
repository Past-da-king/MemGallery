package com.example.memgallery.data.remote.ai

import android.content.Context
import android.util.Log
import com.example.memgallery.data.remote.ChatStreamEvent
import com.example.memgallery.data.remote.dto.AiAnalysisDto
import com.example.memgallery.data.repository.SettingsRepository
import com.google.gson.Gson
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "LocalAIProvider"

/**
 * On-device inference through MediaPipe / LiteRT (`com.google.mediapipe:tasks-genai`).
 *
 * Loading and generation are native, blocking calls: they can hang, they can die with an `Error` rather than an
 * `Exception`, and nothing used to time out or report anything. A memory that hit any of those stayed on step 1 of 5
 * forever with no message. Every native call here now runs under a time limit ([LocalInference]), every failure is
 * turned into a sentence the person can act on ([LocalModelGuard.describeFailure]), and [selfTest] lets Settings
 * show whether the model really loads instead of claiming it does because a file was copied. Issue #16.
 */
@Singleton
class LocalAIProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val gson: Gson
) : AIProvider {

    override val providerName: String = "Local (Gemma)"

    private var llmInference: LlmInference? = null
    private var currentModelPath: String? = null

    /** Why the last load attempt failed, kept so the person is told the real reason instead of "not loaded". */
    private var lastLoadError: String? = null

    /** The reason the last load or test failed, for Settings to show again. */
    fun lastError(): String? = lastLoadError

    /** Overridable for tests. */
    internal var loadTimeoutMs: Long = LocalModelGuard.LOAD_TIMEOUT_MS
    internal var inferenceTimeoutMs: Long = LocalModelGuard.DEFAULT_INFERENCE_TIMEOUT_MS

    /** The token budget this model was converted with, read from its file name. */
    internal var maxTokens: Int = LocalModelGuard.DEFAULT_MAX_TOKENS
        private set

    override fun initialize(apiKey: String) {
        // The local provider is configured by the model path in settings, not by a key.
        Log.d(TAG, "Initialize called. Model path comes from settings.")
    }

    /**
     * Makes sure a model is open. Returns null when it is usable, or the reason it is not, in plain words.
     * Create this once per generation so a failed model cannot be reported as loaded again.
     */
    suspend fun modelError(): String? {
        val modelPath = settingsRepository.localModelPathFlow.first()
        if (modelPath.isNullOrBlank()) {
            return "No on-device model is set. Settings, AI, On-device model, then import a .task file."
        }

        if (llmInference != null && currentModelPath != modelPath) {
            closeQuietly()
        }
        if (llmInference != null && currentModelPath == modelPath) return null

        val file = File(modelPath)
        if (!file.exists()) {
            lastLoadError = "The model file is gone (${file.name}). Import it again in Settings."
            return lastLoadError
        }

        // Judge the file before handing it to native code, so a web page saved as .task fails with a real sentence.
        val head = readHead(file)
        val check = LocalModelGuard.checkFile(file.name, file.length(), head)
        if (!check.usable) {
            lastLoadError = check.message
            Log.e(TAG, "Refusing model file: ${check.message}")
            return check.message
        }
        check.message?.let { Log.w(TAG, it) }
        maxTokens = check.maxTokens
        Log.i(TAG, "Loading ${file.name} (${file.length() / 1024 / 1024}MB, ${check.format ?: "unknown format"}, maxTokens=$maxTokens)")

        // If loading takes longer than the limit the engine is closed the moment it finally arrives, so a slow
        // load cannot leak a model that nothing holds a reference to.
        val abandoned = java.util.concurrent.atomic.AtomicBoolean(false)
        val loaded = LocalInference.run(loadTimeoutMs, onTimeout = { abandoned.set(true) }) {
            val engine = LlmInference.createFromOptions(
                context,
                LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(modelPath)
                    .setMaxTokens(maxTokens)
                    .build()
            )
            if (abandoned.get()) {
                runCatching { engine.close() }
                throw LocalInferenceTimeout(loadTimeoutMs)
            }
            engine
        }
        return loaded.fold(
            onSuccess = {
                llmInference = it
                currentModelPath = modelPath
                lastLoadError = null
                Log.i(TAG, "Local model loaded")
                null
            },
            onFailure = {
                closeQuietly()
                val message = LocalModelGuard.describeFailure(it)
                lastLoadError = message
                Log.e(TAG, "Local model failed to load: $message", it)
                message
            }
        )
    }

    /** Kept for callers that only need a yes or no. */
    private suspend fun ensureModelLoaded(): Boolean = modelError() == null

    private fun readHead(file: File): ByteArray = try {
        file.inputStream().use { input ->
            val buffer = ByteArray(512)
            val read = input.read(buffer)
            if (read <= 0) ByteArray(0) else buffer.copyOf(read)
        }
    } catch (e: Exception) {
        ByteArray(0)
    }

    private fun closeQuietly() {
        try {
            llmInference?.close()
        } catch (t: Throwable) {
            Log.w(TAG, "Error closing model: ${t.message}")
        }
        llmInference = null
        currentModelPath = null
    }

    /**
     * One prompt through the model, run off the main thread under a time limit. A hang closes the engine so the next
     * attempt starts clean rather than waiting behind a dead native thread.
     */
    private suspend fun generate(prompt: String, timeoutMs: Long = inferenceTimeoutMs): Result<String> {
        val engine = llmInference ?: return Result.failure(IllegalStateException("The local model is not loaded."))
        val result = LocalInference.run(timeoutMs, onTimeout = { closeQuietly() }) {
            engine.generateResponse(prompt)
        }
        return result
            .mapCatching { response ->
                response?.takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("The local model returned nothing. It may be too small for this prompt.")
            }
            .recoverCatching { throw IllegalStateException(LocalModelGuard.describeFailure(it)) }
    }

    /**
     * Really load the model and ask it for one word. This is what Settings shows, so "the model says loaded" means
     * MediaPipe opened it and answered, not that a file was copied into the app's folder.
     */
    suspend fun selfTest(): Result<String> = withContext(Dispatchers.IO) {
        val error = modelError()
        if (error != null) return@withContext Result.failure(IllegalStateException(error))
        val prompt = "<start_of_turn>user\nReply with the single word: ready<end_of_turn>\n<start_of_turn>model\n"
        generate(prompt, timeoutMs = LocalModelGuard.LOAD_TIMEOUT_MS).map { it.trim().take(60) }
    }

    override fun isEnabled(): Boolean = true

    override fun disable() {
        closeQuietly()
    }

    override suspend fun validateApiKey(apiKey: String): Result<Boolean> {
        return try {
            if (apiKey.isBlank()) return Result.failure(Exception("No model file chosen."))
            val file = File(apiKey)
            if (!file.exists()) return Result.failure(Exception("That file does not exist any more."))
            val check = LocalModelGuard.checkFile(file.name, file.length(), readHead(file))
            if (check.usable) Result.success(true) else Result.failure(Exception(check.message ?: "That file is not a model."))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    // --- Chat ---

    override suspend fun sendMessage(
        conversationHistory: String,
        message: String,
        systemPrompt: String,
        toolExecutor: ToolExecutor?
    ): Result<String> = withContext(Dispatchers.IO) {
        val error = modelError()
        if (error != null) return@withContext Result.failure(IllegalStateException(error))
        generate(buildGemmaPrompt(conversationHistory, message, systemPrompt))
    }

    /** Gemma turn format. The local engine has no roles, so the system prompt rides inside the user turn. */
    private fun buildGemmaPrompt(history: String, message: String, system: String): String {
        val sb = StringBuilder()
        val actualSystem = if (system.isNotBlank()) "System Instruction:\n$system\n\n" else ""
        if (history.isNotBlank()) sb.append(history).append("\n")
        sb.append("<start_of_turn>user\n").append(actualSystem).append(message).append("<end_of_turn>\n")
        sb.append("<start_of_turn>model\n")
        return sb.toString()
    }

    override fun sendMessageStream(
        conversationHistory: String,
        message: String,
        systemPrompt: String,
        toolExecutor: ToolExecutor?
    ): Flow<ChatStreamEvent> = callbackFlow {
        // The MediaPipe API in use has no token callback, so the whole answer is generated and then emitted once.
        val result = sendMessage(conversationHistory, message, systemPrompt, toolExecutor)
        result.fold(
            onSuccess = {
                trySend(ChatStreamEvent.Content(it))
                trySend(ChatStreamEvent.Done)
            },
            onFailure = { trySend(ChatStreamEvent.Error(it as? Exception ?: Exception(it.message))) }
        )
        close()
        awaitClose { }
    }

    // --- Media: the local engine is text only. Voice and pictures arrive as text from the Voice and Images jobs. ---

    override suspend fun sendMessageWithMedia(
        conversationHistory: String,
        message: String?,
        audioData: AudioData?,
        imageData: ImageData?,
        systemPrompt: String,
        toolExecutor: ToolExecutor?
    ): Result<String> = sendMessage(
        conversationHistory,
        message ?: "[Media message - the on-device model reads text only]",
        systemPrompt,
        toolExecutor
    )

    override fun sendMessageWithMediaStream(
        conversationHistory: String,
        message: String?,
        audioData: AudioData?,
        imageData: ImageData?,
        systemPrompt: String,
        toolExecutor: ToolExecutor?
    ): Flow<ChatStreamEvent> = sendMessageStream(
        conversationHistory,
        message ?: "[Media message - the on-device model reads text only]",
        systemPrompt,
        toolExecutor
    )

    // --- Analysis ---

    override suspend fun processMemory(
        imageDataList: List<ImageData>,
        audioData: AudioData?,
        userText: String?,
        bookmarkUrl: String?,
        bookmarkTitle: String?,
        bookmarkDescription: String?,
        bookmarkImageUrl: String?,
        existingCollections: List<String>,
        systemPrompt: String,
        responseSchemaJson: String
    ): Result<AiAnalysisDto> = withContext(Dispatchers.IO) {
        val error = modelError()
        if (error != null) return@withContext Result.failure(IllegalStateException(error))

        // The cloud system prompt is far too long for a small model; this is the same job in a few lines.
        val sb = StringBuilder()
        sb.append("You are an expert memory assistant. Analyze the content and generate a structured analysis.\n")
        sb.append("Guidelines:\n")
        sb.append("- Title: Concise, descriptive, max 6 words.\n")
        sb.append("- Summary: Capture key details and context.\n")
        sb.append("- Tags: 3-5 relevant categorical tags.\n")
        sb.append("- Actions: List any actionable tasks (TODO, EVENT, REMINDER) found.\n")
        sb.append("- Suggested Collections: specific collection names.\n")
        sb.append("\nRespond ONLY with valid JSON matching this schema:\n$responseSchemaJson\n\n")
        if (userText != null) sb.append("User Text: $userText\n")
        if (bookmarkUrl != null) sb.append("Bookmark: $bookmarkUrl ($bookmarkTitle)\n")
        if (audioData != null) sb.append("[Audio attached - the on-device model reads text only]\n")
        if (imageDataList.isNotEmpty()) sb.append("[Images attached - the on-device model reads text only]\n")

        val fullPrompt = "<start_of_turn>user\n$sb<end_of_turn>\n<start_of_turn>model\n"
        Log.d(TAG, "Analysing memory with $maxTokens tokens of room")
        // A model converted with a 256 or 512 token cache cannot hold this prompt plus an answer. Saying so is a
        // hundred times better than a generation that never returns.
        if (!LocalModelGuard.fitsBudget(fullPrompt.length, maxTokens)) {
            return@withContext Result.failure(IllegalStateException(LocalModelGuard.budgetMessage(fullPrompt.length, maxTokens)))
        }

        val started = System.currentTimeMillis()
        val generated = generate(fullPrompt)
        generated.fold(
            onSuccess = { response ->
                Log.d(TAG, "Local analysis took ${System.currentTimeMillis() - started}ms")
                val json = response.replace("```json", "").replace("```", "").trim()
                val dto = try {
                    gson.fromJson(json, AiAnalysisDto::class.java)
                } catch (t: Throwable) {
                    null
                }
                if (dto == null || (dto.title.isNullOrBlank() && dto.summary.isNullOrBlank())) {
                    // Answering is not the same as answering usefully: a model with no room for the JSON gives
                    // prose. Say so instead of writing an empty "completed" memory.
                    Result.failure(
                        IllegalStateException(
                            "The local model answered, but not with an analysis, so nothing could be saved. " +
                                "A larger model (1B or more) handles this prompt better. It said: ${json.take(140)}"
                        )
                    )
                } else {
                    Result.success(dto)
                }
            },
            onFailure = { Result.failure(it) }
        )
    }

    override suspend fun generateUserContext(memoryText: String): Result<String> {
        val error = modelError()
        if (error != null) return Result.failure(IllegalStateException(error))
        val prompt = "<start_of_turn>user\nSummarize these memories into a profile:\n$memoryText<end_of_turn>\n<start_of_turn>model\n"
        return generate(prompt)
    }
}
