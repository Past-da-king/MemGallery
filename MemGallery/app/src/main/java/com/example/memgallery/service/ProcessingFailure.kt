package com.example.memgallery.service

import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * What to do with a memory whose analysis failed.
 *
 * Everything that failed used to be retried forever when it was an `IOException`, and `MediaPreprocessor` wraps
 * every "voice transcription failed" / "image reading failed" message in an `IOException` (it is a text message, not
 * a network call). WorkManager then looped: pending, retry, pending, retry, with the memory permanently on step 1 of
 * 5 and no error on screen. Issue #16.
 *
 * Now only a real network failure is retried, the reason is written on the memory, and an attempt cap stops a
 * network that never comes back from looping all night.
 */
object ProcessingFailure {

    const val MAX_ATTEMPTS = 3

    /** The message shown on the memory, so "nothing happens" becomes something the person can read. */
    fun message(t: Throwable?): String {
        if (t == null) return "Processing failed. Try again."
        // The deepest cause is the most specific ("The model file is gone"), the outer one is often just "wrapped".
        val text = generateSequence(t) { it.cause }
            .mapNotNull { it.message?.trim() }
            .filter { it.isNotEmpty() }
            .lastOrNull()
        return if (text.isNullOrEmpty()) "Processing failed (${t::class.java.simpleName}). Try again." else text
    }

    /**
     * Only a failure that a retry can plausibly fix: the network being unreachable, a slow server, a dropped TLS
     * connection. A wrong API key, a missing model, a bad model file or a refused request will fail the same way
     * forever, so those are reported instead of retried.
     */
    fun isRetryable(t: Throwable?): Boolean {
        var cause = t
        while (cause != null) {
            when (cause) {
                is UnknownHostException,
                is ConnectException,
                is SocketTimeoutException,
                is InterruptedIOException,
                is NoRouteToHostException,
                is PortUnreachableException,
                is SSLException,
                -> return true
            }
            cause = cause.cause
        }
        return false
    }

    data class Decision(val retry: Boolean, val message: String)

    /** Retry only while it can help and while attempts are left; otherwise record why it failed. */
    fun decide(t: Throwable?, attempt: Int): Decision {
        val canRetry = isRetryable(t) && attempt < MAX_ATTEMPTS
        val text = message(t)
        return Decision(
            retry = canRetry,
            message = if (canRetry && attempt > 0) "$text (attempt $attempt of $MAX_ATTEMPTS)" else text,
        )
    }
}
