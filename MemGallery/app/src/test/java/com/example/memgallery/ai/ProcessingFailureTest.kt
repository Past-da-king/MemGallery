package com.example.memgallery.ai

import com.example.memgallery.service.ProcessingFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Issue #16: a memory could sit on step 1 of 5 forever because every failure that happened to be an `IOException`
 * was treated as a network error, put back to PENDING and retried, with nothing written on the memory.
 *
 * `MediaPreprocessor` wraps its own user-facing messages ("Voice transcription (GEMINI) failed: ...") in an
 * `IOException` — that is a message, not a network call, and retrying it can never work.
 */
class ProcessingFailureTest {

    @Test
    fun aRefusedTranscriptionIsNotRetriedForEver() {
        val e = IOException("Voice transcription (GEMINI) failed: API key not set")
        assertFalse(ProcessingFailure.isRetryable(e))
    }

    @Test
    fun aMissingModelIsNotRetried() {
        val e = IllegalStateException("No on-device model is set. Settings, AI, On-device model.")
        assertFalse(ProcessingFailure.isRetryable(e))
    }

    @Test
    fun aWrongModelFileIsNotRetried() {
        val e = IllegalStateException("That file is a web page, not a model.")
        assertFalse(ProcessingFailure.isRetryable(e))
    }

    @Test
    fun aRealNetworkFailureIsStillRetried() {
        assertTrue(ProcessingFailure.isRetryable(UnknownHostException("generativelanguage.googleapis.com")))
        assertTrue(ProcessingFailure.isRetryable(SocketTimeoutException("timeout")))
        assertTrue(ProcessingFailure.isRetryable(ConnectException("connection refused")))
    }

    @Test
    fun aNetworkFailureWrappedInsideAnotherExceptionIsStillFound() {
        val wrapped = RuntimeException("upload failed", IOException("outer", UnknownHostException("api.groq.com")))
        assertTrue(ProcessingFailure.isRetryable(wrapped))
    }

    @Test
    fun aNativeOutOfMemoryIsNeverRetried() {
        assertFalse(ProcessingFailure.isRetryable(OutOfMemoryError("no room")))
    }

    @Test
    fun nothingAtAllIsNotARetry() {
        assertFalse(ProcessingFailure.isRetryable(null))
    }

    @Test
    fun theAttemptCapStopsANetworkThatNeverComesBack() {
        val e = UnknownHostException("offline")
        assertTrue(ProcessingFailure.decide(e, attempt = 1).retry)
        assertTrue(ProcessingFailure.decide(e, attempt = 2).retry)
        val last = ProcessingFailure.decide(e, attempt = ProcessingFailure.MAX_ATTEMPTS)
        assertFalse("no more retries once the attempts are spent", last.retry)
        assertTrue(last.message.contains("offline"))
    }

    @Test
    fun aHopelessFailureIsReportedOnTheFirstTry() {
        val decision = ProcessingFailure.decide(IOException("Voice transcription (GEMINI) failed: no key"), attempt = 1)
        assertFalse(decision.retry)
        assertTrue(decision.message.contains("no key"))
    }

    @Test
    fun theReasonComesFromTheDeepestCause() {
        val e = RuntimeException("wrapped", IllegalStateException("The model file is gone (model.task)."))
        assertEquals("The model file is gone (model.task).", ProcessingFailure.message(e))
    }

    @Test
    fun aFailureWithNoMessageStillSaysSomething() {
        val message = ProcessingFailure.message(IllegalStateException())
        assertTrue(message.contains("IllegalStateException"))
        assertTrue(message.contains("Try again"))
    }
}
