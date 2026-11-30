package com.example.memgallery.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.memgallery.data.local.entity.MemoryEntity
import com.example.memgallery.data.local.model.PulseMemory
import kotlinx.coroutines.flow.Flow

data class TaskSourceMemory(val id: Int, val aiTitle: String?, val imageUri: String?)

@Dao
interface MemoryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemory(memory: MemoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemories(memories: List<MemoryEntity>): List<Long>


    @Update
    suspend fun updateMemory(memory: MemoryEntity)

    @Delete
    suspend fun deleteMemory(memory: MemoryEntity)

    @Query("SELECT * FROM memories WHERE isHidden = 0 ORDER BY creationTimestamp DESC")
    fun getAllMemories(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories ORDER BY creationTimestamp DESC")
    fun getAllMemoriesIncludingHidden(): Flow<List<MemoryEntity>>

    @Query("SELECT id, aiTitle, imageUri FROM memories WHERE id IN (SELECT DISTINCT memoryId FROM tasks WHERE memoryId IS NOT NULL)")
    fun observeTaskSources(): Flow<List<TaskSourceMemory>>

    @Query("SELECT * FROM memories WHERE id = :id")
    fun getMemoryById(id: Int): Flow<MemoryEntity?>

    @Query("SELECT * FROM memories WHERE id IN (:ids)")
    fun getMemoriesByIds(ids: List<Int>): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories WHERE originalMediaUri = :uri LIMIT 1")
    suspend fun getMemoryByOriginalUri(uri: String): MemoryEntity?

    @Query(
        "UPDATE memories SET status = 'PROCESSING', processingStartedAt = :startedAt, aiError = NULL " +
            "WHERE id = :id AND (status = 'PENDING' OR status = 'FAILED')"
    )
    suspend fun markAsProcessing(id: Int, startedAt: Long): Int

    /**
     * The memories the worker should pick up: new ones, plus a failed one that has never recorded why it failed
     * (older installs). A failure that carries a reason waits for the person to retry it, so the worker never
     * retries a refused request every 15 minutes forever.
     */
    @Query("SELECT * FROM memories WHERE status = 'PENDING' OR (status = 'FAILED' AND aiError IS NULL) ORDER BY creationTimestamp ASC")
    suspend fun getMemoriesToProcess(): List<MemoryEntity>

    /** Records the failure with its reason, without touching fields the person may have edited. */
    @Query("UPDATE memories SET status = 'FAILED', aiError = :error, processingStartedAt = NULL WHERE id = :id")
    suspend fun markFailed(id: Int, error: String)

    @Query("UPDATE memories SET status = 'PENDING', aiError = NULL, processingStartedAt = NULL WHERE id = :id")
    suspend fun markPending(id: Int)

    /**
     * Releases memories a killed process left in PROCESSING. Nothing else ever picks those up (the worker only asks
     * for PENDING), which is how a memory could sit on step 1 of 5 forever, even across restarts. Issue #16.
     */
    @Query(
        "UPDATE memories SET status = 'FAILED', aiError = :error " +
            "WHERE status = 'PROCESSING' AND COALESCE(processingStartedAt, creationTimestamp) < :cutoff"
    )
    suspend fun recoverStaleProcessing(cutoff: Long, error: String): Int

    @Query("""
        SELECT m.*, t.dueDate as taskDueDate, t.dueTime as taskDueTime 
        FROM memories as m
        INNER JOIN tasks as t ON m.id = t.memoryId
        WHERE t.dueDate >= :currentDate
        AND t.isCompleted = 0
        ORDER BY t.dueDate ASC, t.dueTime ASC
        LIMIT 10
    """)
    suspend fun getPulseMemories(currentDate: String): List<com.example.memgallery.data.local.model.PulseMemory>

    @Query("SELECT creationTimestamp FROM memories WHERE isHidden = 0")
    fun getAllCreationTimestamps(): Flow<List<Long>>

    // --- Agent Bridge ---

    @Query("SELECT * FROM memories WHERE id = :id LIMIT 1")
    suspend fun getMemoryByIdOnce(id: Int): MemoryEntity?

    @Query("SELECT * FROM memories ORDER BY creationTimestamp DESC")
    suspend fun getAllMemoriesOnce(): List<MemoryEntity>

    @Query("SELECT COUNT(*) FROM memories WHERE status = :status")
    suspend fun countByStatus(status: String): Int

    @Query("SELECT COUNT(*) FROM memories WHERE creationTimestamp >= :since AND isHidden = 0")
    suspend fun countCreatedSince(since: Long): Int
}
