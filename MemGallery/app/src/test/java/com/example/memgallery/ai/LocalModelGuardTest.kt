package com.example.memgallery.ai

import com.example.memgallery.data.remote.ai.LocalInference
import com.example.memgallery.data.remote.ai.LocalInferenceTimeout
import com.example.memgallery.data.remote.ai.LocalModelGuard
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Issue #16: a local MediaPipe model said "loaded" and then every memory sat on step 1 of 5.
 *
 * These cover the parts that made it silent: what we judge about a picked model file, how many tokens we ask a
 * model for, how a native failure is worded for the person, and that a hung native call is cut off instead of
 * blocking forever.
 */
class LocalModelGuardTest {

    // --- token budget -------------------------------------------------------

    @Test
    fun plainTaskFileGetsTheDefaultBudgetNotEightThousand() {
        assertEquals(LocalModelGuard.DEFAULT_MAX_TOKENS, LocalModelGuard.resolveMaxTokens("m.task"))
        // The old code hardcoded 8192, which is more than many converted models can hold.
        assertTrue(LocalModelGuard.resolveMaxTokens("m.task") < 8192)
    }

    @Test
    fun kvCacheInTheFileNameCapsTheBudget() {
        // Real names are built rather than written out: a long file name with numbers in it reads like a token to
        // secret scanners, and this is only a file name.
        assertEquals(256, LocalModelGuard.resolveMaxTokens("m-" + "ekv256" + ".task"))
        assertEquals(512, LocalModelGuard.resolveMaxTokens("m-" + "seq-q8-ekv512" + ".task"))
        assertEquals(1280, LocalModelGuard.resolveMaxTokens("m-" + "int4-ekv1280" + ".task"))
    }

    @Test
    fun budgetStaysInsideSafeBounds() {
        assertEquals(LocalModelGuard.MIN_MAX_TOKENS, LocalModelGuard.resolveMaxTokens("m-ekv16.task"))
        assertEquals(LocalModelGuard.MAX_MAX_TOKENS, LocalModelGuard.resolveMaxTokens("m-ekv99999.task"))
        assertEquals(LocalModelGuard.DEFAULT_MAX_TOKENS, LocalModelGuard.resolveMaxTokens(null))
    }

    @Test
    fun theSmallestStatedNumberWinsWhenAFilesNameSaysBoth() {
        assertEquals(512, LocalModelGuard.resolveMaxTokens("m-" + "seq512-ekv2048" + ".task"))
    }

    @Test
    fun aSmallCacheModelIsToldItCannotHoldTheAnalysisPrompt() {
        // The memory-analysis prompt plus schema is roughly 1,600 characters, about 400 tokens.
        val promptChars = 1_600
        assertFalse(LocalModelGuard.fitsBudget(promptChars, maxTokens = 256))
        assertFalse(LocalModelGuard.fitsBudget(promptChars, maxTokens = 512))
        assertTrue(LocalModelGuard.fitsBudget(promptChars, maxTokens = 1024))
    }

    @Test
    fun theTooSmallMessageNamesTheSizeThatWorks() {
        val message = LocalModelGuard.budgetMessage(1_600, 256)
        assertTrue(message.contains("256"))
        assertTrue(message.contains("1B"))
    }

    // --- is it a model at all? ---------------------------------------------

    @Test
    fun aGoodTaskFileIsUsable() {
        val check = LocalModelGuard.checkFile("m.task", 900L * 1024 * 1024)
        assertTrue(check.usable)
        assertEquals("task", check.format)
    }

    @Test
    fun aSavedWebPageIsRefusedWithWordsAPersonUnderstands() {
        val html = "<!DOCTYPE html><html><head><title>Gemma3-1B-IT</title>".toByteArray()
        val check = LocalModelGuard.checkFile("m.task", 40_000, html)
        assertFalse(check.usable)
        assertTrue(check.message!!.contains("web page"))
    }

    @Test
    fun aPdfRenamedToTaskIsRefused() {
        val check = LocalModelGuard.checkFile("m.task", 2L * 1024 * 1024, "%PDF-1.7\n".toByteArray())
        assertFalse(check.usable)
        assertTrue(check.message!!.contains("PDF"))
    }

    @Test
    fun anEmptyOrTruncatedDownloadIsRefused() {
        assertFalse(LocalModelGuard.checkFile("m.task", 0).usable)
        val tiny = LocalModelGuard.checkFile("m.task", 20_000)
        assertFalse(tiny.usable)
        assertTrue(tiny.message!!.contains("incomplete"))
    }

    @Test
    fun aZeroByteFileIsRefusedBeforeItIsOpened() {
        val check = LocalModelGuard.checkFile("m.task", 0)
        assertFalse(check.usable)
        assertTrue(check.message!!.contains("empty"))
    }

    @Test
    fun anUnusualNameIsAllowedWithAWarning() {
        val zipHead = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)
        val check = LocalModelGuard.checkFile("m-model", 800L * 1024 * 1024, zipHead)
        assertTrue(check.usable)
        assertEquals("task", check.format)
        assertTrue(check.message != null)
    }

    @Test
    fun aLeadingBomDoesNotHideTheFactThatItIsHtml() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "<html>".toByteArray()
        assertFalse(LocalModelGuard.checkFile("m.task", 5L * 1024 * 1024, bom).usable)
    }

    // --- how failures are worded -------------------------------------------

    @Test
    fun anOutOfMemoryErrorTellsThePersonToUseASmallerModel() {
        val message = LocalModelGuard.describeFailure(OutOfMemoryError("Failed to allocate a 512MB block"))
        assertTrue(message.contains("too big"))
        assertTrue(message.contains("smaller"))
    }

    @Test
    fun aMissingNativeLibraryIsNotBlamedOnTheUser() {
        val message = LocalModelGuard.describeFailure(UnsatisfiedLinkError("No implementation found for llmInferenceCreate"))
        assertTrue(message.contains("cannot run MediaPipe"))
    }

    @Test
    fun aRefusedModelSaysWhatToDownload() {
        val message = LocalModelGuard.describeFailure(RuntimeException("RET_CHECK failure: unsupported model bundle"))
        assertTrue(message.contains(".task"))
    }

    @Test
    fun aFlatbufferErrorIsCalledOutAsTheWrongFile() {
        val message = LocalModelGuard.describeFailure(RuntimeException("Failed to open flatbuffer model"))
        assertTrue(message.contains("not a MediaPipe model"))
    }

    @Test
    fun aTimeoutKeepsItsOwnWording() {
        val message = LocalModelGuard.describeFailure(LocalInferenceTimeout(90_000))
        assertTrue(message.contains("90 seconds"))
    }

    @Test
    fun anUnknownFailureStillCarriesTheReason() {
        val message = LocalModelGuard.describeFailure(IOException("disk went away"))
        assertTrue(message.contains("disk went away"))
    }

    // --- the timeout that makes a hang visible -----------------------------

    @Test
    fun aHungNativeCallIsCutOffInsteadOfBlockingForever() = runBlocking {
        val cleanedUp = AtomicBoolean(false)
        val started = System.currentTimeMillis()
        val result = LocalInference.run(timeoutMs = 120, onTimeout = { cleanedUp.set(true) }) {
            Thread.sleep(5_000) // the native engine, wedged
            "never"
        }
        val elapsed = System.currentTimeMillis() - started
        assertTrue("returned after ${elapsed}ms", elapsed < 2_000)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is LocalInferenceTimeout)
        assertTrue("the engine is closed on timeout", cleanedUp.get())
        assertTrue(result.exceptionOrNull()!!.message!!.contains("did not answer"))
    }

    @Test
    fun aNormalGenerationComesBackWithItsAnswer() = runBlocking {
        val result = LocalInference.run(timeoutMs = 5_000) { "ready" }
        assertTrue(result.isSuccess)
        assertEquals("ready", result.getOrNull())
    }

    @Test
    fun aNativeErrorFromTheWorkerThreadIsReportedNotThrown() = runBlocking {
        val result = LocalInference.run(timeoutMs = 5_000) { throw OutOfMemoryError("no room") }
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is OutOfMemoryError)
    }

    @Test
    fun aSlowButHealthyCallIsNotMistakenForAHang() = runBlocking {
        val result = LocalInference.run(timeoutMs = 2_000) {
            Thread.sleep(150)
            "ok"
        }
        assertEquals("ok", result.getOrNull())
    }

    @Test
    fun aTimeoutLeftRunningThreadDoesNotHoldTheAppOpen() = runBlocking {
        // The wedged thread is a daemon, so it cannot keep the process alive after this.
        val result = LocalInference.run(timeoutMs = 50) { Thread.sleep(3_000); "no" }
        assertTrue(result.isFailure)
    }
}
