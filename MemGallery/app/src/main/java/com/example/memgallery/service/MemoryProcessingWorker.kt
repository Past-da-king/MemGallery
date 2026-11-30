package com.example.memgallery.service

import android.content.Context
import android.net.Uri
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.memgallery.data.local.dao.MemoryDao
import com.example.memgallery.data.repository.MemoryRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import android.util.Log
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import com.example.memgallery.R
import android.content.pm.ServiceInfo

private const val TAG = "MemoryProcessingWorker"

@HiltWorker
class MemoryProcessingWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val memoryRepository: MemoryRepository,
    private val memoryDao: MemoryDao,
    private val actionNotificationHandler: ActionNotificationHandler
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val KEY_IMAGE_URI = "image_uri"

        /** Longer than any real analysis; past this, the process that owned the memory is gone. */
        const val STALE_PROCESSING_MS = 15 * 60 * 1000L
        const val STALE_MESSAGE =
            "Processing stopped before it finished, usually because the app was closed or ran out of memory. " +
                "Open the memory and try again."
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        return createForegroundInfo()
    }

    override suspend fun doWork(): Result {
        Log.d(TAG, "doWork started")
        try {
            setForeground(createForegroundInfo())
        } catch (e: Exception) {
            // ForegroundServiceStartNotAllowedException on Android 12+ if app is in background
            Log.w(TAG, "Failed to run as foreground service: ${e.message}. Continuing as background worker.")
        }

        val imageUriString = inputData.getString(KEY_IMAGE_URI)
        if (imageUriString != null) {
            Log.d(TAG, "Processing screenshot from URI: $imageUriString")
            val imageUri = Uri.parse(imageUriString)
            memoryRepository.createMemoryFromUri(imageUri)
            return Result.success()
        }

        // A killed process (native crash, the system reclaiming memory) leaves a memory in PROCESSING that nothing
        // ever picks up again. Release those first, with a reason, so they can be retried instead of sitting on step
        // 1 of 5 forever.
        val recovered = memoryDao.recoverStaleProcessing(
            cutoff = System.currentTimeMillis() - STALE_PROCESSING_MS,
            error = STALE_MESSAGE
        )
        if (recovered > 0) Log.w(TAG, "Released $recovered memories left in PROCESSING by a stopped process")

        val pendingMemories = memoryDao.getMemoriesToProcess()
        if (pendingMemories.isEmpty()) {
            Log.d(TAG, "No pending memories to process")
            return Result.success()
        }

        Log.d(TAG, "Found ${pendingMemories.size} pending memories to process")

        for (memory in pendingMemories) {
            // Atomic check to ensure only one worker processes this memory
            if (memoryDao.markAsProcessing(memory.id, System.currentTimeMillis()) != 1) {
                Log.d(TAG, "Memory ${memory.id} is already being processed or finished by another worker. Skipping.")
                continue
            }
            
            Log.d(TAG, "Processing memory ${memory.id}")

            // Use imageUris if available, otherwise fallback to single imageUri wrapped in list
            val imagesToProcess = memory.imageUris ?: listOfNotNull(memory.imageUri)

            // For CHAT memories the conversation lives in chatExport; route it into userText
            // so the AI actually sees text content to summarize/tag.
            val textForAi = if (memory.type == "CHAT") memory.chatExport else memory.userText

            val result = memoryRepository.processMemoryWithAI(
                memoryId = memory.id,
                imageUris = imagesToProcess,
                audioUri = memory.audioFilePath,
                userText = textForAi,
                bookmarkUrl = memory.bookmarkUrl,
                bookmarkTitle = memory.bookmarkTitle,
                bookmarkDescription = memory.bookmarkDescription,
                bookmarkImageUrl = memory.bookmarkImageUrl
            )

            if (result.isSuccess) {
                Log.d(TAG, "Memory ${memory.id} successfully processed")
                val analysis = result.getOrNull()
                if (analysis?.actions?.isNotEmpty() == true) {
                    // Trigger notifications for each action
                    analysis.actions.forEach { action ->
                        actionNotificationHandler.notifyAction(action, memory.id)
                    }
                }
            } else {
                val e = result.exceptionOrNull()
                Log.e(TAG, "Failed to process memory ${memory.id}", e)
                // Only a real network failure is worth another try, and only a few times: a missing model, a bad
                // model file or a refused key would otherwise be retried every 15 minutes forever, with the memory
                // stuck on step 1 of 5 and no error on screen.
                val decision = ProcessingFailure.decide(e, runAttemptCount + 1)
                if (decision.retry) {
                    Log.w(TAG, "Retryable failure, will try again: ${decision.message}")
                    memoryDao.markPending(memory.id)
                    return Result.retry()
                }
                memoryDao.markFailed(memory.id, decision.message)
            }
        }

        return Result.success()
    }

    private fun createForegroundInfo(): ForegroundInfo {
        val id = "memory_processing_channel"
        val title = applicationContext.getString(R.string.notif_processing_title)
        val cancel = applicationContext.getString(R.string.notif_processing_cancel)

        // Create a Notification channel if necessary
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = applicationContext.getString(R.string.notif_channel_processing_name)
            val description = applicationContext.getString(R.string.notif_channel_processing_desc)
            val importance = NotificationManager.IMPORTANCE_LOW
            val channel = NotificationChannel(id, name, importance)
            channel.description = description

            val notificationManager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(applicationContext, id)
            .setContentTitle(title)
            .setTicker(title)
            .setContentText(applicationContext.getString(R.string.notif_processing_text))
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(1001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(1001, notification)
        }
    }

    private fun sendActionNotification(memoryId: Int, actions: List<com.example.memgallery.data.remote.dto.ActionDto>) {
        val notificationManager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "ai_actions_channel"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                applicationContext.getString(R.string.notif_channel_actions_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = applicationContext.getString(R.string.notif_channel_actions_desc)
            }
            notificationManager.createNotificationChannel(channel)
        }

        actions.forEachIndexed { index, action ->
            val intent = com.example.memgallery.utils.ActionHandler.getActionIntent(applicationContext, action)
            val pendingIntent = if (intent != null) {
                android.app.PendingIntent.getActivity(
                    applicationContext,
                    memoryId * 100 + index, // Unique request code
                    intent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                )
            } else null

            val builder = NotificationCompat.Builder(applicationContext, channelId)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(applicationContext.getString(R.string.notif_action_detected, action.type))
                .setContentText(action.description)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)

            if (pendingIntent != null) {
                val actionLabel = if (action.type == "EVENT") {
                    applicationContext.getString(R.string.notif_action_add_to_calendar)
                } else {
                    applicationContext.getString(R.string.notif_action_save_action)
                }
                builder.addAction(R.drawable.ic_launcher_foreground, actionLabel, pendingIntent)
                builder.setContentIntent(pendingIntent) // Also make the notification body clickable
            }

            notificationManager.notify(memoryId * 100 + index, builder.build())
        }
    }
}
