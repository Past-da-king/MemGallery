package com.example.memgallery.data.remote.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

/**
 * What a picked model file turned out to be, judged without a device.
 * [message] is written for the person holding the phone, not for a log.
 */
data class LocalModelFileCheck(
    val usable: Boolean,
    val message: String? = null,
    val maxTokens: Int = LocalModelGuard.DEFAULT_MAX_TOKENS,
    val format: String? = null,
)

/** The failure a generation returns when the model did not answer in time. */
class LocalInferenceTimeout(val timeoutMs: Long) :
    Exception("The local model did not answer within ${timeoutMs / 1000} seconds.")

/**
 * Everything about on-device (MediaPipe / LiteRT) models that can be decided from plain values, so it can be
 * unit tested without a phone: is this file a model at all, how many tokens may we ask for, and what does a
 * native failure mean in words a person can act on.
 *
 * The rules here exist because a bad model used to fail silently: the import screen said "Model loaded" for a
 * file that was never opened, the worker caught only `Exception` (so a native abort or an `OutOfMemoryError`
 * killed it and left the memory on step 1 of 5 forever), and nothing ever timed out. Issue #16.
 */
object LocalModelGuard {

    /**
     * MediaPipe sizes its KV cache from `maxTokens` (input + output), and a value larger than the model was
     * converted with makes load or generation fail on many devices. The old code asked for 8192 blindly.
     */
    const val DEFAULT_MAX_TOKENS = 1024
    const val MIN_MAX_TOKENS = 256
    const val MAX_MAX_TOKENS = 4096

    /** No LLM that fits in a phone is under 1 MB; anything smaller is a truncated download or a stub. */
    const val MIN_MODEL_BYTES = 1L * 1024 * 1024

    /** Extensions MediaPipe can open. `.bin` is what older builds of this app saved models as. */
    val KNOWN_FORMATS = setOf("task", "tflite", "litertlm", "literlm", "bin")

    /** Loading a multi-hundred-megabyte model is slow, but it is not minutes-slow. */
    const val LOAD_TIMEOUT_MS = 120_000L

    /** One generation, including the prefill of the prompt. */
    const val DEFAULT_INFERENCE_TIMEOUT_MS = 180_000L

    /** Roughly four characters to a token, which is close enough to decide whether a prompt can fit. */
    const val CHARS_PER_TOKEN = 4

    /** Room kept back for the model's own answer. */
    const val ANSWER_RESERVE_TOKENS = 128

    private val EKV = Regex("ekv(\\d+)")
    private val SEQ = Regex("seq(\\d+)")

    /**
     * The token budget to ask the model for. A file name like `gemma3-1b-it-int4-ekv1280.task` or
     * `qwen2.5-1.5b_multi-prefill-seq_q8_ekv512.task` states the cache it was converted with (`256`, `512` are
     * common for small models); we never ask for more than that, and never more than [MAX_MAX_TOKENS].
     */
    fun resolveMaxTokens(fileName: String?): Int {
        val name = fileName?.lowercase().orEmpty()
        val found = listOfNotNull(
            EKV.find(name)?.groupValues?.get(1)?.toIntOrNull(),
            SEQ.find(name)?.groupValues?.get(1)?.toIntOrNull(),
        ).filter { it > 0 }
        val wanted = found.minOrNull() ?: DEFAULT_MAX_TOKENS
        return wanted.coerceIn(MIN_MAX_TOKENS, MAX_MAX_TOKENS)
    }

    /**
     * Can a prompt of [promptChars] be answered within [maxTokens]? MediaPipe counts input and output in the same
     * budget, so a prompt that fills the cache leaves nothing to generate with: the call hangs or returns nothing.
     * A 256-token model cannot do the memory analysis at all, and saying so is better than a memory stuck on step 1.
     */
    fun fitsBudget(promptChars: Int, maxTokens: Int, reserveForAnswer: Int = ANSWER_RESERVE_TOKENS): Boolean =
        promptChars / CHARS_PER_TOKEN + reserveForAnswer <= maxTokens

    /** What to tell the person when the model is simply too small for the job. */
    fun budgetMessage(promptChars: Int, maxTokens: Int): String =
        "This model has room for $maxTokens tokens and the analysis prompt needs about " +
            "${promptChars / CHARS_PER_TOKEN}. On-device analysis needs a larger model: 1B or more, or one converted " +
            "with a bigger cache (ekv1024 or more)."

    /**
     * Is this file worth handing to MediaPipe? [head] is the first few bytes of the file (empty when the caller
     * only knows the name and size); it is enough to catch the two things people actually download by mistake: a
     * web page saved under a `.task` name, and a file that is still being written.
     */
    fun checkFile(fileName: String?, sizeBytes: Long, head: ByteArray = ByteArray(0)): LocalModelFileCheck {
        val name = fileName?.substringAfterLast('/').orEmpty()
        val extension = name.substringAfterLast('.', "").lowercase()
        val maxTokens = resolveMaxTokens(name)

        if (name.isBlank()) {
            return LocalModelFileCheck(false, "No model file was chosen.", maxTokens)
        }
        if (sizeBytes <= 0L) {
            return LocalModelFileCheck(false, "That file is empty. Download the model again.", maxTokens, extension.ifBlank { null })
        }
        val start = sniff(head)
        if (start == Sniff.HTML) {
            return LocalModelFileCheck(
                false,
                "That file is a web page, not a model. On the model page use the download button (the .task file), not Save page.",
                maxTokens, extension.ifBlank { null },
            )
        }
        if (start == Sniff.PDF) {
            return LocalModelFileCheck(false, "That file is a PDF, not a model.", maxTokens, extension.ifBlank { null })
        }
        if (sizeBytes < MIN_MODEL_BYTES) {
            return LocalModelFileCheck(
                false,
                "That file is only ${sizeBytes / 1024} KB, far too small for a model. The download is incomplete.",
                maxTokens, extension.ifBlank { null },
            )
        }
        if (extension in KNOWN_FORMATS) {
            return LocalModelFileCheck(true, null, maxTokens, extension)
        }
        // An unusual name is not fatal: MediaPipe reads the file, not the extension. Say so instead of blocking.
        val looksBundled = start == Sniff.ZIP
        return LocalModelFileCheck(
            true,
            if (looksBundled) {
                "This file has no .task extension. It looks like a MediaPipe bundle, so it is loaded as a .task file."
            } else {
                "This file has no .task extension. If loading fails, download the .task file instead."
            },
            maxTokens,
            if (looksBundled) "task" else extension.ifBlank { null },
        )
    }

    private enum class Sniff { HTML, PDF, ZIP, OTHER }

    private fun sniff(head: ByteArray): Sniff {
        if (head.isEmpty()) return Sniff.OTHER
        var i = 0
        // Skip a UTF-8 BOM and leading whitespace before judging.
        if (head.size >= 3 && head[0] == 0xEF.toByte() && head[1] == 0xBB.toByte() && head[2] == 0xBF.toByte()) i = 3
        while (i < head.size && (head[i] == ' '.code.toByte() || head[i] == '\n'.code.toByte() || head[i] == '\r'.code.toByte() || head[i] == '\t'.code.toByte())) i++
        if (i < head.size && head[i] == '<'.code.toByte()) return Sniff.HTML
        if (i + 4 <= head.size && head[i] == '%'.code.toByte() && head[i + 1] == 'P'.code.toByte() &&
            head[i + 2] == 'D'.code.toByte() && head[i + 3] == 'F'.code.toByte()
        ) return Sniff.PDF
        if (i + 4 <= head.size && head[i] == 'P'.code.toByte() && head[i + 1] == 'K'.code.toByte() &&
            head[i + 2] == 0x03.toByte() && head[i + 3] == 0x04.toByte()
        ) return Sniff.ZIP
        return Sniff.OTHER
    }

    /**
     * A native MediaPipe failure, in words that tell the person what to do. These arrive as `Error`s
     * (`OutOfMemoryError`, `UnsatisfiedLinkError`) as often as `Exception`s, which is why the old
     * `catch (e: Exception)` let them escape and killed the worker.
     */
    fun describeFailure(t: Throwable?): String {
        if (t == null) return "The local model failed without saying why."
        if (t is LocalInferenceTimeout) return t.message ?: "The local model did not answer in time."
        val text = generateSequence(t) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" / ")
            .ifBlank { t::class.java.simpleName }
        val lower = text.lowercase()
        return when {
            t is OutOfMemoryError || lower.contains("out of memory") || lower.contains("failed to allocate") ->
                "The model is too big for this phone's free memory ($text). Close other apps, or use a smaller " +
                    "model (4-bit quantization, or a 0.5B / 1B model)."
            t is UnsatisfiedLinkError || t is NoSuchMethodError || lower.contains("no implementation found") ->
                "This build of the app cannot run MediaPipe on this phone ($text). Send this message to the developer."
            lower.contains("unsupported model") || lower.contains("ret_check") || lower.contains("check failed") ->
                "MediaPipe rejected the model ($text). Download the .task file for this library version; a " +
                    ".tflite or a renamed file often fails here."
            lower.contains("flatbuffer") || lower.contains("not a valid") || lower.contains("invalid model") ->
                "That file is not a MediaPipe model ($text). Download a .task file from the LiteRT / MediaPipe " +
                    "model page."
            lower.contains("no such file") || lower.contains("does not exist") || lower.contains("cannot open") ->
                "The model file is gone ($text). Import it again in Settings, AI, On-device model."
            else -> "The local model failed: $text"
        }
    }
}

/**
 * Runs one blocking native generation under a time limit.
 *
 * `LlmInference.generateResponse` is a plain blocking call into native code: it cannot be cancelled, so a coroutine
 * timeout alone would never fire while it is stuck. The call therefore runs on its own thread and this side waits
 * for it, which lets the timeout win, report a real error and close the engine (closing is what frees the native
 * thread). Before this, a hung generation left the memory on step 1 of 5 with no error and no way to retry.
 */
object LocalInference {

    suspend fun <T> run(
        timeoutMs: Long = LocalModelGuard.DEFAULT_INFERENCE_TIMEOUT_MS,
        onTimeout: () -> Unit = {},
        block: () -> T,
    ): Result<T> = withContext(Dispatchers.IO) {
        val task = FutureTask(Callable { block() })
        val thread = Thread(task, "memgallery-local-llm").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
        }
        try {
            thread.start()
        } catch (t: Throwable) {
            return@withContext Result.failure(t)
        }

        val finished = withTimeoutOrNull(if (timeoutMs > 0) timeoutMs else Long.MAX_VALUE) {
            while (!task.isDone) delay(25)
            true
        }
        if (finished == null) {
            runCatching { onTimeout() }
            task.cancel(true)
            return@withContext Result.failure(LocalInferenceTimeout(timeoutMs))
        }
        try {
            Result.success(task.get())
        } catch (e: ExecutionException) {
            Result.failure(e.cause ?: e)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }
}
