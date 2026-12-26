package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey val id: String,
    val title: String,
    val author: String,
    val format: String,
    val localFilePath: String,
    val coverImagePath: String? = null,
    val fileSizeBytes: Long = 0L,
    val totalUnits: Int = 1,
    val currentChapterIndex: Int = 0,
    val currentBlockIndex: Int = 0,
    val currentPageIndex: Int = 0,
    val progressFraction: Float = 0f,
    val addedAt: Long = System.currentTimeMillis(),
    val lastOpenedAt: Long = System.currentTimeMillis(),
    val status: String = "TO_READ",
    val genre: String = "",
    val tagsCsv: String = "",
    val totalReadingTimeSeconds: Long = 0L,
    val totalWordsRead: Long = 0L,
    val sourceFingerprint: String? = null,
) {
    fun tagsList(): List<String> =
        tagsCsv.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
}

@Entity(
    tableName = "bookmarks",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("bookId")],
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val bookId: String,
    val chapterIndex: Int,
    val blockIndex: Int,
    val pageIndex: Int,
    val chapterTitle: String,
    val displayPageNumber: Int,
    val snippet: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "annotations",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("bookId")],
)
data class AnnotationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val bookId: String,
    val chapterIndex: Int,
    val blockIndex: Int,
    val pageIndex: Int,
    val chapterTitle: String,
    val displayPageNumber: Int,
    val quoteText: String,
    val startOffset: Int = 0,
    val endOffset: Int = 0,
    val colorKey: String,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "reading_sessions",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("bookId")],
)
data class ReadingSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val bookId: String,
    val bookTitle: String,
    val startedAt: Long = System.currentTimeMillis(),
    val durationSeconds: Long = 0L,
    val wordsRead: Int = 0,
    val pagesRead: Int = 0,
)

@Entity(tableName = "watched_folders")
data class WatchedFolderEntity(
    @PrimaryKey val uriString: String,
    val displayName: String,
    val addedAt: Long = System.currentTimeMillis(),
    val lastScannedAt: Long = 0L,
    val importedCount: Int = 0,
)
