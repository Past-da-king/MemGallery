package com.example.memgallery.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,

    // User-provided inputs
    val userText: String?,
    val imageUri: String?, // Stores the local content URI of the image (Primary/Cover)
    val imageUris: List<String>? = null, // Stores all image URIs
    val audioFilePath: String?, // Stores the local file path of the recording
    val originalMediaUri: String? = null, // Stores the original MediaStore URI for sync deletion
    
    // Bookmark Data
    val bookmarkUrl: String? = null,
    val bookmarkTitle: String? = null,
    val bookmarkDescription: String? = null,
    val bookmarkImageUrl: String? = null,
    val bookmarkFaviconUrl: String? = null,

    // AI-generated data
    val aiTitle: String?,
    val aiSummary: String?,
    val aiTags: List<String>?, // Room will use a TypeConverter for this
    val aiImageAnalysis: String?,
    val aiAudioTranscription: String?,
    val aiActions: List<com.example.memgallery.data.remote.dto.ActionDto>?,

    // Metadata
    val creationTimestamp: Long,
    val status: String, // e.g., "PENDING", "PROCESSING", "COMPLETED", "FAILED"
    val isHidden: Boolean = false,
    
    // Chat Memory Support
    val type: String = "MEMORY", // "MEMORY" or "CHAT"
    val chatExport: String? = null, // Full chat content if type is "CHAT"

    // Why the last analysis failed, in words the person can read. Null when nothing failed.
    val aiError: String? = null,

    // When the analysis actually started. A memory left in PROCESSING by a dead process is recognised by this,
    // so an old memory that is being reprocessed right now is never mistaken for a stuck one.
    val processingStartedAt: Long? = null
)
