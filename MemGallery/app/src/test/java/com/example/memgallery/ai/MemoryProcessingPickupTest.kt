package com.example.memgallery.ai

import androidx.room.Room
import com.example.memgallery.data.local.database.AppDatabase
import com.example.memgallery.data.local.entity.MemoryEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Issue #16: which memories the processing worker picks up, and what a killed process leaves behind.
 *
 * Before this: a memory left in PROCESSING (the app was closed, or a native MediaPipe crash/`OutOfMemoryError`
 * killed the worker) was never picked up again by anything, so it stayed on step 1 of 5 forever, even after a
 * restart. And every FAILED memory was retried by the 15-minute periodic run forever, silently.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MemoryProcessingPickupTest {

    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() = db.close()

    private fun memory(
        status: String,
        created: Long = System.currentTimeMillis(),
        error: String? = null,
        startedAt: Long? = null,
    ) = MemoryEntity(
        userText = "a note",
        imageUri = null,
        audioFilePath = null,
        aiTitle = null,
        aiSummary = null,
        aiTags = null,
        aiImageAnalysis = null,
        aiAudioTranscription = null,
        aiActions = null,
        creationTimestamp = created,
        status = status,
        aiError = error,
        processingStartedAt = startedAt,
    )

    @Test
    fun aNewMemoryIsPickedUp() = runBlocking {
        val id = db.memoryDao().insertMemory(memory("PENDING")).toInt()
        val ids = db.memoryDao().getMemoriesToProcess().map { it.id }
        assertEquals(listOf(id), ids)
    }

    @Test
    fun aFailureThatRecordedWhyIsNotRetriedOnEveryRun() = runBlocking {
        db.memoryDao().insertMemory(memory("FAILED", error = "That file is a web page, not a model."))
        assertTrue(db.memoryDao().getMemoriesToProcess().isEmpty())
    }

    @Test
    fun anOlderFailureWithoutAReasonGetsOneMoreTry() = runBlocking {
        db.memoryDao().insertMemory(memory("FAILED", error = null))
        assertEquals(1, db.memoryDao().getMemoriesToProcess().size)
    }

    @Test
    fun aMemoryLeftInProcessingByADeadProcessIsReleasedWithAReason() = runBlocking {
        val old = System.currentTimeMillis() - 60 * 60 * 1000L
        val id = db.memoryDao().insertMemory(memory("PROCESSING", created = old, startedAt = old)).toInt()
        val released = db.memoryDao().recoverStaleProcessing(
            cutoff = System.currentTimeMillis() - 15 * 60 * 1000L,
            error = "Processing stopped before it finished.",
        )
        assertEquals(1, released)
        val memory = db.memoryDao().getMemoryById(id).first()!!
        assertEquals("FAILED", memory.status)
        assertTrue(memory.aiError!!.contains("stopped before it finished"))
        // It is now visible to the person, and a tap on Try again puts it back in the queue.
        db.memoryDao().markPending(id)
        assertEquals(1, db.memoryDao().getMemoriesToProcess().size)
    }

    @Test
    fun aMemoryBeingProcessedRightNowIsLeftAlone() = runBlocking {
        val id = db.memoryDao().insertMemory(memory("PENDING")).toInt()
        // markAsProcessing is what the worker actually calls, and it stamps the start time.
        assertEquals(1, db.memoryDao().markAsProcessing(id, System.currentTimeMillis()))
        val released = db.memoryDao().recoverStaleProcessing(
            cutoff = System.currentTimeMillis() - 15 * 60 * 1000L,
            error = "Processing stopped before it finished.",
        )
        assertEquals(0, released)
    }

    @Test
    fun aCompletedMemoryIsNeverPickedUp() = runBlocking {
        db.memoryDao().insertMemory(memory("COMPLETED"))
        assertTrue(db.memoryDao().getMemoriesToProcess().isEmpty())
    }

    @Test
    fun markFailedKeepsTheReasonAndTheRestOfTheMemory() = runBlocking {
        val id = db.memoryDao().insertMemory(memory("PROCESSING")).toInt()
        db.memoryDao().markFailed(id, "The local model failed: no room")
        val value = db.memoryDao().getMemoryById(id).first()!!
        assertEquals("FAILED", value.status)
        assertEquals("The local model failed: no room", value.aiError)
        assertEquals("a note", value.userText)
    }

    @Test
    fun aFreshInstallHasNoErrorOnANewMemory() = runBlocking {
        val id = db.memoryDao().insertMemory(memory("PENDING")).toInt()
        val value = db.memoryDao().getMemoryById(id).first()!!
        assertNull(value.aiError)
    }

    @Test
    fun anOldMemoryBeingReprocessedRightNowIsNotMistakenForAStuckOne() = runBlocking {
        // Created a week ago and put back in the queue a moment ago: the creation date says "old", the start time
        // says "this second". The start time wins.
        val week = System.currentTimeMillis() - 7 * 24 * 60 * 60 * 1000L
        val id = db.memoryDao().insertMemory(memory("PENDING", created = week)).toInt()
        assertEquals(1, db.memoryDao().markAsProcessing(id, System.currentTimeMillis()))
        val released = db.memoryDao().recoverStaleProcessing(
            cutoff = System.currentTimeMillis() - 15 * 60 * 1000L,
            error = "Processing stopped before it finished.",
        )
        assertEquals(0, released)
        val value = db.memoryDao().getMemoryById(id).first()!!
        assertEquals("PROCESSING", value.status)
    }

    @Test
    fun onlyOneWorkerCanTakeAMemory() = runBlocking {
        val id = db.memoryDao().insertMemory(memory("PENDING")).toInt()
        assertEquals(1, db.memoryDao().markAsProcessing(id, System.currentTimeMillis()))
        assertEquals(0, db.memoryDao().markAsProcessing(id, System.currentTimeMillis()))
    }

}
