package com.example.ui.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.BookEntity
import com.example.data.local.ReadingSessionEntity
import com.example.data.local.WatchedFolderEntity
import com.example.data.model.BookStatus
import com.example.data.model.ReadingStatsSummary
import com.example.data.repository.ImportResult
import com.example.data.repository.LibraryRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class LibrarySort(val label: String) {
    RECENT("Dernière lecture"),
    TITLE("Titre"),
    AUTHOR("Auteur"),
    PROGRESS("Progression"),
}

data class LibraryUiState(
    val allBooks: List<BookEntity> = emptyList(),
    val visibleBooks: List<BookEntity> = emptyList(),
    val sort: LibrarySort = LibrarySort.RECENT,
    val statusFilter: BookStatus? = null,
    val selectedTagOrGenre: String? = null,
    val availableTags: List<String> = emptyList(),
    val availableGenres: List<String> = emptyList(),
    val isImporting: Boolean = false,
    val isScanningFolders: Boolean = false,
)

class LibraryViewModel(
    private val repository: LibraryRepository,
) : ViewModel() {

    private val sortFlow = MutableStateFlow(LibrarySort.RECENT)
    private val statusFilterFlow = MutableStateFlow<BookStatus?>(null)
    private val tagOrGenreFilterFlow = MutableStateFlow<String?>(null)
    private val importingFlow = MutableStateFlow(false)
    private val scanningFlow = MutableStateFlow(false)

    val uiState: StateFlow<LibraryUiState> = combine(
        repository.allBooks,
        sortFlow,
        statusFilterFlow,
        tagOrGenreFilterFlow,
        combine(importingFlow, scanningFlow) { imp, scan -> imp to scan },
    ) { books, sort, statusFilter, tagOrGenre, flags ->
        val (isImporting, isScanning) = flags
        val availableTags = books.flatMap { it.tagsList() }.distinct().sortedBy { it.lowercase() }
        val availableGenres = books.map { it.genre.trim() }.filter { it.isNotEmpty() }.distinct().sortedBy { it.lowercase() }

        val filtered = books.filter { book ->
            val matchStatus = statusFilter == null || BookStatus.fromString(book.status) == statusFilter
            val matchTagOrGenre = tagOrGenre == null ||
                book.genre.equals(tagOrGenre, ignoreCase = true) ||
                book.tagsList().any { it.equals(tagOrGenre, ignoreCase = true) }
            matchStatus && matchTagOrGenre
        }

        val sorted = when (sort) {
            LibrarySort.RECENT -> filtered.sortedByDescending { it.lastOpenedAt }
            LibrarySort.TITLE -> filtered.sortedBy { it.title.lowercase() }
            LibrarySort.AUTHOR -> filtered.sortedBy { it.author.lowercase() }
            LibrarySort.PROGRESS -> filtered.sortedByDescending { it.progressFraction }
        }

        LibraryUiState(
            allBooks = books,
            visibleBooks = sorted,
            sort = sort,
            statusFilter = statusFilter,
            selectedTagOrGenre = tagOrGenre,
            availableTags = availableTags,
            availableGenres = availableGenres,
            isImporting = isImporting,
            isScanningFolders = isScanning,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = LibraryUiState(),
    )

    val watchedFolders: StateFlow<List<WatchedFolderEntity>> = repository.watchedFolders.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    val recentSessions: StateFlow<List<ReadingSessionEntity>> = repository.recentSessions.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    val statsSummary: StateFlow<ReadingStatsSummary> = combine(
        repository.allBooks,
        repository.allSessions,
    ) { books, sessions ->
        val totalSeconds = books.sumOf { it.totalReadingTimeSeconds }
        val totalWords = books.sumOf { it.totalWordsRead }
        val totalPagesRead = sessions.sumOf { it.pagesRead }
        val minutes = totalSeconds / 60f
        val avgWpm = if (minutes >= 0.5f && totalWords > 20L) {
            (totalWords / minutes).roundToInt().coerceIn(80, 900)
        } else 220
        val avgPpm = if (minutes >= 0.5f && totalPagesRead > 0) {
            (totalPagesRead / minutes).coerceIn(0.2f, 6f)
        } else 0.8f

        ReadingStatsSummary(
            totalReadingSeconds = totalSeconds,
            totalWordsRead = totalWords,
            totalPagesRead = totalPagesRead,
            averageWordsPerMinute = avgWpm,
            averagePagesPerMinute = avgPpm,
            booksToRead = books.count { BookStatus.fromString(it.status) == BookStatus.TO_READ },
            booksReading = books.count { BookStatus.fromString(it.status) == BookStatus.READING },
            booksFinished = books.count { BookStatus.fromString(it.status) == BookStatus.FINISHED },
            recentSessionsCount = sessions.size,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ReadingStatsSummary(),
    )

    private val _events = MutableSharedFlow<LibraryEvent>()
    val events: SharedFlow<LibraryEvent> = _events.asSharedFlow()

    private val _bookPendingDelete = MutableStateFlow<BookEntity?>(null)
    val bookPendingDelete: StateFlow<BookEntity?> = _bookPendingDelete.asStateFlow()

    private val _bookPendingOrganization = MutableStateFlow<BookEntity?>(null)
    val bookPendingOrganization: StateFlow<BookEntity?> = _bookPendingOrganization.asStateFlow()

    fun setSort(sort: LibrarySort) {
        sortFlow.value = sort
    }

    fun setStatusFilter(status: BookStatus?) {
        statusFilterFlow.value = if (statusFilterFlow.value == status) null else status
    }

    fun setTagOrGenreFilter(value: String?) {
        tagOrGenreFilterFlow.value = if (tagOrGenreFilterFlow.value == value) null else value
    }

    fun importBook(uri: Uri) {
        if (importingFlow.value) return
        viewModelScope.launch {
            importingFlow.value = true
            when (val result = repository.importDocument(uri)) {
                is ImportResult.Success -> {
                    _events.emit(
                        LibraryEvent.ShowMessage("« ${result.book.title} » ajouté à la bibliothèque")
                    )
                    _events.emit(LibraryEvent.OpenBook(result.book.id))
                }
                is ImportResult.Error -> {
                    _events.emit(LibraryEvent.ShowMessage(result.message, isError = true))
                }
            }
            importingFlow.value = false
        }
    }

    fun addWatchedFolder(treeUri: Uri) {
        if (scanningFlow.value) return
        viewModelScope.launch {
            scanningFlow.value = true
            val res = repository.addWatchedFolder(treeUri)
            scanningFlow.value = false
            val msg = if (res.importedBooks.isNotEmpty()) {
                "${res.importedBooks.size} nouveau(x) livre(s) importé(s) automatiquement"
            } else {
                "Dossier ajouté · aucun nouveau livre trouvé"
            }
            _events.emit(LibraryEvent.ShowMessage(msg))
        }
    }

    fun scanWatchedFolders(silentIfEmpty: Boolean = true) {
        if (scanningFlow.value || watchedFolders.value.isEmpty()) return
        viewModelScope.launch {
            scanningFlow.value = true
            val res = repository.scanAllWatchedFolders()
            scanningFlow.value = false
            if (res.importedBooks.isNotEmpty()) {
                _events.emit(
                    LibraryEvent.ShowMessage("${res.importedBooks.size} nouveau(x) livre(s) importé(s) depuis vos dossiers")
                )
            } else if (!silentIfEmpty) {
                _events.emit(LibraryEvent.ShowMessage("Bibliothèque déjà à jour"))
            }
        }
    }

    fun removeWatchedFolder(uriString: String) {
        viewModelScope.launch {
            repository.removeWatchedFolder(uriString)
            _events.emit(LibraryEvent.ShowMessage("Dossier retiré de la surveillance"))
        }
    }

    fun openOrganization(book: BookEntity) {
        _bookPendingOrganization.value = book
    }

    fun dismissOrganization() {
        _bookPendingOrganization.value = null
    }

    fun saveOrganization(bookId: String, status: BookStatus, genre: String, tags: List<String>) {
        _bookPendingOrganization.value = null
        viewModelScope.launch {
            repository.updateBookOrganization(bookId, status, genre, tags)
            _events.emit(LibraryEvent.ShowMessage("Classement mis à jour"))
        }
    }

    fun requestDelete(book: BookEntity) {
        _bookPendingDelete.value = book
    }

    fun cancelDelete() {
        _bookPendingDelete.value = null
    }

    fun confirmDelete() {
        val target = _bookPendingDelete.value ?: return
        _bookPendingDelete.value = null
        viewModelScope.launch {
            repository.deleteBook(target)
            _events.emit(LibraryEvent.ShowMessage("Livre supprimé de l'appareil"))
        }
    }

    class Factory(private val repository: LibraryRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return LibraryViewModel(repository) as T
        }
    }
}

sealed interface LibraryEvent {
    data class ShowMessage(val message: String, val isError: Boolean = false) : LibraryEvent
    data class OpenBook(val bookId: String) : LibraryEvent
}
