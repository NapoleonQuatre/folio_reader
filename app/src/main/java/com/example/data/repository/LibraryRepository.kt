package com.example.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.data.local.AnnotationDao
import com.example.data.local.AnnotationEntity
import com.example.data.local.BookDao
import com.example.data.local.BookEntity
import com.example.data.local.BookmarkDao
import com.example.data.local.BookmarkEntity
import com.example.data.local.ReadingSessionDao
import com.example.data.local.ReadingSessionEntity
import com.example.data.local.WatchedFolderDao
import com.example.data.local.WatchedFolderEntity
import com.example.data.model.BookFormat
import com.example.data.model.BookStatus
import com.example.data.parser.CorruptedBookException
import com.example.data.parser.EpubParser
import com.example.data.parser.PdfHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

sealed interface ImportResult {
    data class Success(val book: BookEntity) : ImportResult
    data class Error(val message: String) : ImportResult
}

data class FolderScanResult(
    val importedBooks: List<BookEntity>,
    val skippedDuplicates: Int,
    val failedCount: Int,
)

class LibraryRepository(
    private val context: Context,
    private val bookDao: BookDao,
    private val bookmarkDao: BookmarkDao,
    private val annotationDao: AnnotationDao,
    private val readingSessionDao: ReadingSessionDao,
    private val watchedFolderDao: WatchedFolderDao,
) {
    private val booksDir: File
        get() = File(context.filesDir, "books").apply { mkdirs() }

    private val coversDir: File
        get() = File(context.filesDir, "covers").apply { mkdirs() }

    private val assetsBaseDir: File
        get() = File(context.filesDir, "book_assets").apply { mkdirs() }

    val allBooks: Flow<List<BookEntity>> = bookDao.observeAllBooks()
    val allSessions: Flow<List<ReadingSessionEntity>> = readingSessionDao.observeAllSessions()
    val recentSessions: Flow<List<ReadingSessionEntity>> = readingSessionDao.observeRecentSessions()
    val watchedFolders: Flow<List<WatchedFolderEntity>> = watchedFolderDao.observeAllFolders()

    fun getAssetsDirForBook(bookId: String): File = File(assetsBaseDir, bookId)

    fun observeBook(bookId: String): Flow<BookEntity?> = bookDao.observeBook(bookId)

    suspend fun getBookById(bookId: String): BookEntity? = bookDao.getBookById(bookId)

    fun observeBookmarks(bookId: String): Flow<List<BookmarkEntity>> =
        bookmarkDao.observeBookmarksForBook(bookId)

    fun observeAnnotations(bookId: String): Flow<List<AnnotationEntity>> =
        annotationDao.observeAnnotationsForBook(bookId)

    suspend fun importDocument(uri: Uri, knownSize: Long? = null): ImportResult = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(uri) ?: "Livre"
        val cleanBaseTitle = displayName
            .substringBeforeLast('.')
            .replace('_', ' ')
            .replace('-', ' ')
            .trim()
            .ifBlank { "Livre sans titre" }

        val tempFile = File(context.cacheDir, "import_${UUID.randomUUID()}.tmp")
        try {
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: return@withContext ImportResult.Error("Impossible de lire le fichier sélectionné.")

            inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output, bufferSize = 16 * 1024)
                }
            }

            if (tempFile.length() < 16L) {
                return@withContext ImportResult.Error("Le fichier sélectionné est vide.")
            }

            val format = detectFormat(tempFile, displayName, context.contentResolver.getType(uri))
                ?: return@withContext ImportResult.Error(
                    "Format non pris en charge. Choisissez un fichier EPUB ou PDF."
                )

            val actualSize = knownSize?.takeIf { it > 0 } ?: tempFile.length()
            val fingerprint = "${displayName.lowercase().trim()}|$actualSize"

            val bookId = UUID.randomUUID().toString()
            val destinationFile = File(booksDir, "$bookId.${format.extension}")
            tempFile.copyTo(destinationFile, overwrite = true)

            val entity = when (format) {
                BookFormat.EPUB -> {
                    val bookAssetsDir = getAssetsDirForBook(bookId)
                    val parsed = try {
                        EpubParser.parse(destinationFile, cleanBaseTitle, bookAssetsDir)
                    } catch (e: CorruptedBookException) {
                        destinationFile.delete()
                        runCatching { bookAssetsDir.deleteRecursively() }
                        return@withContext ImportResult.Error(
                            e.message ?: "Impossible d'ouvrir cet EPUB : fichier corrompu."
                        )
                    }

                    val coverPath = parsed.coverBytes?.let { bytes ->
                        val ext = parsed.coverExtension ?: "jpg"
                        val coverFile = File(coversDir, "$bookId.$ext")
                        runCatching {
                            PdfHelper.saveBytesToFile(bytes, coverFile)
                            coverFile.absolutePath
                        }.getOrNull()
                    }

                    BookEntity(
                        id = bookId,
                        title = parsed.title,
                        author = parsed.author,
                        format = BookFormat.EPUB.name,
                        localFilePath = destinationFile.absolutePath,
                        coverImagePath = coverPath,
                        fileSizeBytes = destinationFile.length(),
                        totalUnits = parsed.chapters.size.coerceAtLeast(1),
                        status = BookStatus.TO_READ.name,
                        sourceFingerprint = fingerprint,
                    )
                }

                BookFormat.PDF -> {
                    val meta = try {
                        PdfHelper.inspectAndExtractCover(destinationFile, cleanBaseTitle)
                    } catch (e: CorruptedBookException) {
                        destinationFile.delete()
                        return@withContext ImportResult.Error(
                            e.message ?: "Impossible d'ouvrir ce PDF : fichier illisible ou protégé."
                        )
                    }

                    val coverPath = meta.coverBytes?.let { bytes ->
                        val coverFile = File(coversDir, "$bookId.jpg")
                        runCatching {
                            PdfHelper.saveBytesToFile(bytes, coverFile)
                            coverFile.absolutePath
                        }.getOrNull()
                    }

                    BookEntity(
                        id = bookId,
                        title = meta.title,
                        author = "Document PDF",
                        format = BookFormat.PDF.name,
                        localFilePath = destinationFile.absolutePath,
                        coverImagePath = coverPath,
                        fileSizeBytes = destinationFile.length(),
                        totalUnits = meta.pageCount,
                        status = BookStatus.TO_READ.name,
                        sourceFingerprint = fingerprint,
                    )
                }
            }

            bookDao.insertBook(entity)
            ImportResult.Success(entity)
        } catch (e: Exception) {
            ImportResult.Error("Erreur lors de l'importation : ${e.localizedMessage ?: "inconnue"}")
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    suspend fun updateReadingProgress(
        bookId: String,
        chapterIndex: Int,
        blockIndex: Int,
        pageIndex: Int,
        progressFraction: Float,
    ) {
        val clamped = progressFraction.coerceIn(0f, 1f)
        bookDao.updateProgress(
            bookId = bookId,
            chapterIndex = chapterIndex,
            blockIndex = blockIndex,
            pageIndex = pageIndex,
            progressFraction = clamped,
        )
        // Auto-promote status gently without overriding manual FINISHED back to READING
        val current = bookDao.getBookById(bookId)
        if (current != null) {
            val status = BookStatus.fromString(current.status)
            if (clamped >= 0.99f && status != BookStatus.FINISHED) {
                bookDao.updateStatus(bookId, BookStatus.FINISHED.name)
            } else if (clamped in 0.01f..0.989f && status == BookStatus.TO_READ) {
                bookDao.updateStatus(bookId, BookStatus.READING.name)
            }
        }
    }

    suspend fun updateBookOrganization(
        bookId: String,
        status: BookStatus,
        genre: String,
        tags: List<String>,
    ) {
        val csv = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(",")
        bookDao.updateOrganization(bookId, status.name, genre.trim(), csv)
    }

    suspend fun addReadingTime(bookId: String, deltaSeconds: Long, deltaWords: Long) {
        if (deltaSeconds <= 0L) return
        bookDao.addReadingTime(bookId, deltaSeconds, deltaWords.coerceAtLeast(0L))
    }

    suspend fun recordReadingSession(
        bookId: String,
        bookTitle: String,
        durationSeconds: Long,
        wordsRead: Int,
        pagesRead: Int,
    ) {
        if (durationSeconds < 10L) return
        readingSessionDao.insertSession(
            ReadingSessionEntity(
                bookId = bookId,
                bookTitle = bookTitle,
                durationSeconds = durationSeconds,
                wordsRead = wordsRead.coerceAtLeast(0),
                pagesRead = pagesRead.coerceAtLeast(0),
            )
        )
    }

    suspend fun addWatchedFolder(treeUri: Uri): FolderScanResult = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        val displayName = resolveTreeDisplayName(treeUri)
        val folder = WatchedFolderEntity(
            uriString = treeUri.toString(),
            displayName = displayName,
            addedAt = System.currentTimeMillis(),
            lastScannedAt = 0L,
            importedCount = 0,
        )
        watchedFolderDao.insertFolder(folder)
        scanSingleFolder(folder)
    }

    suspend fun removeWatchedFolder(uriString: String) = withContext(Dispatchers.IO) {
        watchedFolderDao.deleteFolder(uriString)
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(uriString),
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }

    suspend fun scanAllWatchedFolders(): FolderScanResult = withContext(Dispatchers.IO) {
        val folders = watchedFolderDao.getAllFolders()
        val allImported = mutableListOf<BookEntity>()
        var skipped = 0
        var failed = 0
        folders.forEach { folder ->
            val res = scanSingleFolder(folder)
            allImported.addAll(res.importedBooks)
            skipped += res.skippedDuplicates
            failed += res.failedCount
        }
        FolderScanResult(allImported, skipped, failed)
    }

    suspend fun scanSingleFolder(folder: WatchedFolderEntity): FolderScanResult = withContext(Dispatchers.IO) {
        val treeUri = Uri.parse(folder.uriString)
        val existingFingerprints = bookDao.getAllFingerprints().toMutableSet()
        val imported = mutableListOf<BookEntity>()
        var skipped = 0
        var failed = 0

        val candidates = mutableListOf<Triple<Uri, String, Long>>()
        runCatching {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            collectSupportedDocuments(treeUri, rootDocId, 0, candidates)
        }

        candidates.forEach { (docUri, name, size) ->
            val fingerprint = "${name.lowercase().trim()}|$size"
            if (size > 0 && existingFingerprints.contains(fingerprint)) {
                skipped++
                return@forEach
            }
            when (val res = importDocument(docUri, knownSize = size)) {
                is ImportResult.Success -> {
                    existingFingerprints.add(fingerprint)
                    imported.add(res.book)
                }
                is ImportResult.Error -> failed++
            }
        }

        watchedFolderDao.markScanned(
            uriString = folder.uriString,
            scannedAt = System.currentTimeMillis(),
            addedCount = imported.size,
        )
        FolderScanResult(imported, skipped, failed)
    }

    private fun collectSupportedDocuments(
        treeUri: Uri,
        parentDocId: String,
        depth: Int,
        out: MutableList<Triple<Uri, String, Long>>,
    ) {
        if (depth > 3 || out.size > 200) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            while (cursor.moveToNext()) {
                val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L

                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    collectSupportedDocuments(treeUri, docId, depth + 1, out)
                } else {
                    val lower = name.lowercase()
                    val isEbook = lower.endsWith(".epub") || lower.endsWith(".pdf") ||
                        mime == "application/epub+zip" || mime == "application/pdf"
                    if (isEbook) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        out.add(Triple(docUri, name, size))
                    }
                }
            }
        }
    }

    private fun resolveTreeDisplayName(treeUri: Uri): String {
        return runCatching {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: treeUri.lastPathSegment?.substringAfterLast(':')?.ifBlank { "Dossier surveillé" }
            ?: "Dossier surveillé"
    }

    suspend fun touchLastOpened(bookId: String) {
        bookDao.touchLastOpened(bookId)
    }

    suspend fun deleteBook(book: BookEntity) = withContext(Dispatchers.IO) {
        bookDao.deleteBookById(book.id)
        runCatching { File(book.localFilePath).delete() }
        book.coverImagePath?.let { path -> runCatching { File(path).delete() } }
        runCatching { getAssetsDirForBook(book.id).deleteRecursively() }
    }

    suspend fun addBookmark(bookmark: BookmarkEntity): Long =
        bookmarkDao.insertBookmark(bookmark)

    suspend fun deleteBookmarkById(bookmarkId: Long) =
        bookmarkDao.deleteBookmarkById(bookmarkId)

    suspend fun addAnnotation(annotation: AnnotationEntity): Long =
        annotationDao.insertAnnotation(annotation)

    suspend fun updateAnnotationNoteAndColor(annotationId: Long, note: String, colorKey: String) =
        annotationDao.updateAnnotationNoteAndColor(annotationId, note, colorKey)

    suspend fun updateAnnotationRange(
        annotationId: Long,
        quoteText: String,
        startOffset: Int,
        endOffset: Int,
        note: String,
        colorKey: String,
    ) = annotationDao.updateAnnotationRange(annotationId, quoteText, startOffset, endOffset, note, colorKey)

    suspend fun deleteAnnotationById(annotationId: Long) =
        annotationDao.deleteAnnotationById(annotationId)

    private fun detectFormat(file: File, displayName: String, mimeType: String?): BookFormat? {
        val header = ByteArray(5)
        file.inputStream().use { it.read(header) }
        val ascii = String(header, Charsets.US_ASCII)
        if (ascii.startsWith("%PDF-")) return BookFormat.PDF
        if (header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()) return BookFormat.EPUB

        val lowerName = displayName.lowercase()
        val lowerMime = mimeType?.lowercase().orEmpty()
        return when {
            lowerName.endsWith(".pdf") || lowerMime == "application/pdf" -> BookFormat.PDF
            lowerName.endsWith(".epub") ||
                lowerMime == "application/epub+zip" ||
                lowerMime == "application/x-epub" ||
                lowerMime == "application/epub" -> BookFormat.EPUB
            else -> null
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            } ?: uri.lastPathSegment?.substringAfterLast('/')
        } catch (_: Exception) {
            uri.lastPathSegment?.substringAfterLast('/')
        }
    }
}
