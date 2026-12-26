package com.example.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    @Query("SELECT * FROM books ORDER BY lastOpenedAt DESC")
    fun observeAllBooks(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books WHERE id = :bookId LIMIT 1")
    fun observeBook(bookId: String): Flow<BookEntity?>

    @Query("SELECT * FROM books WHERE id = :bookId LIMIT 1")
    suspend fun getBookById(bookId: String): BookEntity?

    @Query("SELECT sourceFingerprint FROM books WHERE sourceFingerprint IS NOT NULL")
    suspend fun getAllFingerprints(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBook(book: BookEntity)

    @Query(
        """
        UPDATE books
        SET currentChapterIndex = :chapterIndex,
            currentBlockIndex = :blockIndex,
            currentPageIndex = :pageIndex,
            progressFraction = :progressFraction,
            lastOpenedAt = :timestamp
        WHERE id = :bookId
        """
    )
    suspend fun updateProgress(
        bookId: String,
        chapterIndex: Int,
        blockIndex: Int,
        pageIndex: Int,
        progressFraction: Float,
        timestamp: Long = System.currentTimeMillis(),
    )

    @Query(
        """
        UPDATE books
        SET status = :status,
            genre = :genre,
            tagsCsv = :tagsCsv
        WHERE id = :bookId
        """
    )
    suspend fun updateOrganization(
        bookId: String,
        status: String,
        genre: String,
        tagsCsv: String,
    )

    @Query("UPDATE books SET status = :status WHERE id = :bookId")
    suspend fun updateStatus(bookId: String, status: String)

    @Query(
        """
        UPDATE books
        SET totalReadingTimeSeconds = totalReadingTimeSeconds + :deltaSeconds,
            totalWordsRead = totalWordsRead + :deltaWords
        WHERE id = :bookId
        """
    )
    suspend fun addReadingTime(bookId: String, deltaSeconds: Long, deltaWords: Long)

    @Query("UPDATE books SET lastOpenedAt = :timestamp WHERE id = :bookId")
    suspend fun touchLastOpened(bookId: String, timestamp: Long = System.currentTimeMillis())

    @Query("DELETE FROM books WHERE id = :bookId")
    suspend fun deleteBookById(bookId: String)
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY chapterIndex ASC, pageIndex ASC, blockIndex ASC")
    fun observeBookmarksForBook(bookId: String): Flow<List<BookmarkEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(bookmark: BookmarkEntity): Long

    @Delete
    suspend fun deleteBookmark(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE id = :bookmarkId")
    suspend fun deleteBookmarkById(bookmarkId: Long)
}

@Dao
interface AnnotationDao {
    @Query("SELECT * FROM annotations WHERE bookId = :bookId ORDER BY chapterIndex ASC, blockIndex ASC, startOffset ASC")
    fun observeAnnotationsForBook(bookId: String): Flow<List<AnnotationEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAnnotation(annotation: AnnotationEntity): Long

    @Update
    suspend fun updateAnnotation(annotation: AnnotationEntity)

    @Query("UPDATE annotations SET note = :note, colorKey = :colorKey, updatedAt = :updatedAt WHERE id = :annotationId")
    suspend fun updateAnnotationNoteAndColor(
        annotationId: Long,
        note: String,
        colorKey: String,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query(
        """
        UPDATE annotations
        SET quoteText = :quoteText,
            startOffset = :startOffset,
            endOffset = :endOffset,
            note = :note,
            colorKey = :colorKey,
            updatedAt = :updatedAt
        WHERE id = :annotationId
        """
    )
    suspend fun updateAnnotationRange(
        annotationId: Long,
        quoteText: String,
        startOffset: Int,
        endOffset: Int,
        note: String,
        colorKey: String,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query("DELETE FROM annotations WHERE id = :annotationId")
    suspend fun deleteAnnotationById(annotationId: Long)
}

@Dao
interface ReadingSessionDao {
    @Query("SELECT * FROM reading_sessions ORDER BY startedAt DESC LIMIT 50")
    fun observeRecentSessions(): Flow<List<ReadingSessionEntity>>

    @Query("SELECT * FROM reading_sessions ORDER BY startedAt DESC")
    fun observeAllSessions(): Flow<List<ReadingSessionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: ReadingSessionEntity): Long
}

@Dao
interface WatchedFolderDao {
    @Query("SELECT * FROM watched_folders ORDER BY addedAt DESC")
    fun observeAllFolders(): Flow<List<WatchedFolderEntity>>

    @Query("SELECT * FROM watched_folders")
    suspend fun getAllFolders(): List<WatchedFolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFolder(folder: WatchedFolderEntity)

    @Query(
        """
        UPDATE watched_folders
        SET lastScannedAt = :scannedAt,
            importedCount = importedCount + :addedCount
        WHERE uriString = :uriString
        """
    )
    suspend fun markScanned(uriString: String, scannedAt: Long, addedCount: Int)

    @Query("DELETE FROM watched_folders WHERE uriString = :uriString")
    suspend fun deleteFolder(uriString: String)
}
