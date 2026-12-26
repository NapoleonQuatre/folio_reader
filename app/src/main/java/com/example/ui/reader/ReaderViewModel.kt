package com.example.ui.reader

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.AnnotationEntity
import com.example.data.local.BookEntity
import com.example.data.local.BookmarkEntity
import com.example.data.local.SettingsStore
import com.example.data.model.BookFormat
import com.example.data.model.ChapterContent
import com.example.data.model.EpubPage
import com.example.data.model.EpubPageBlock
import com.example.data.model.HighlightColor
import com.example.data.model.PaginationState
import com.example.data.model.ReaderFont
import com.example.data.model.ReaderSettings
import com.example.data.model.ReadingBackground
import com.example.data.model.ReadingMode
import com.example.data.model.SearchResult
import com.example.data.model.TextBlockType
import com.example.data.model.TocEntry
import com.example.data.model.countWords
import com.example.data.parser.CorruptedBookException
import com.example.data.parser.EpubParser
import com.example.data.parser.PdfHelper
import com.example.data.repository.LibraryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

data class JumpTarget(
    val chapterIndex: Int,
    val blockIndex: Int,
    val pageIndex: Int,
    val nonce: Long = System.nanoTime(),
)

data class PendingHighlightSelection(
    val chapterIndex: Int,
    val blockIndex: Int,
    val pageIndex: Int,
    val fullBlockText: String,
    val initialStartOffset: Int? = null,
    val initialEndOffset: Int? = null,
    val existingAnnotation: AnnotationEntity? = null,
)

sealed interface ReaderContentState {
    data object Loading : ReaderContentState
    data class Error(val message: String) : ReaderContentState
    data class EpubReady(
        val book: BookEntity,
        val chapters: List<ChapterContent>,
        val pages: List<EpubPage>,
        val tocEntries: List<TocEntry>,
        val chapterStartPages: List<Int>,
    ) : ReaderContentState
    data class PdfReady(
        val book: BookEntity,
        val pageCount: Int,
        val file: File,
    ) : ReaderContentState
}

class ReaderViewModel(
    private val bookId: String,
    private val repository: LibraryRepository,
    private val settingsStore: SettingsStore,
) : ViewModel() {

    val settings: StateFlow<ReaderSettings> = settingsStore.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ReaderSettings(),
    )

    val bookmarks: StateFlow<List<BookmarkEntity>> = repository.observeBookmarks(bookId).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    val annotations: StateFlow<List<AnnotationEntity>> = repository.observeAnnotations(bookId).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    private val _contentState = MutableStateFlow<ReaderContentState>(ReaderContentState.Loading)
    val contentState: StateFlow<ReaderContentState> = _contentState.asStateFlow()

    private val _pagination = MutableStateFlow(PaginationState())
    val pagination: StateFlow<PaginationState> = _pagination.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResults = MutableStateFlow<List<SearchResult>>(emptyList())
    val searchResults: StateFlow<List<SearchResult>> = _searchResults.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _pendingSelection = MutableStateFlow<PendingHighlightSelection?>(null)
    val pendingSelection: StateFlow<PendingHighlightSelection?> = _pendingSelection.asStateFlow()

    private val _jumpEvents = MutableSharedFlow<JumpTarget>(extraBufferCapacity = 4)
    val jumpEvents: SharedFlow<JumpTarget> = _jumpEvents.asSharedFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    val isCurrentPageBookmarked: StateFlow<Boolean> = combine(bookmarks, _pagination) { list, pag ->
        list.any { bm ->
            bm.displayPageNumber == pag.currentPage && bm.chapterIndex == pag.currentChapterIndex
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = false,
    )

    private var loadedBook: BookEntity? = null
    private var loadedChapters: List<ChapterContent> = emptyList()
    private var lastViewportCapacityKey: String = ""
    private var currentViewportWidthDp: Int = 380
    private var currentViewportHeightDp: Int = 720
    private var progressSaveJob: Job? = null
    private var searchJob: Job? = null
    private var currentBlockIndex: Int = 0
    private var pdfRenderer: PdfRenderer? = null
    private var pdfDescriptor: ParcelFileDescriptor? = null

    // Local reading session tracking for accurate stats and remaining-time estimates
    private var activeSessionSeconds: Long = 0L
    private var sessionPagesVisited: MutableSet<Int> = mutableSetOf()
    private var sessionWordsAccumulator: Long = 0L
    private var lastObservedPageForStats: Int = -1
    private var estimatedWordsPerPage: Int = 240
    private var userAvgWpm: Int = 220

    init {
        loadBook()
        observeSettingsForRepagination()
    }

    private fun loadBook() {
        viewModelScope.launch {
            _contentState.value = ReaderContentState.Loading
            val book = withContext(Dispatchers.IO) { repository.getBookById(bookId) }
            if (book == null) {
                _contentState.value = ReaderContentState.Error("Livre introuvable dans la bibliothèque locale.")
                return@launch
            }
            loadedBook = book
            if (book.totalReadingTimeSeconds >= 60L && book.totalWordsRead > 100L) {
                userAvgWpm = ((book.totalWordsRead * 60f) / book.totalReadingTimeSeconds).roundToInt().coerceIn(100, 650)
            }
            repository.touchLastOpened(book.id)

            val file = File(book.localFilePath)
            if (!file.exists()) {
                _contentState.value = ReaderContentState.Error("Le fichier local de ce livre a été déplacé ou supprimé.")
                return@launch
            }

            when (BookFormat.fromString(book.format)) {
                BookFormat.EPUB -> {
                    val parsed = withContext(Dispatchers.IO) {
                        runCatching {
                            EpubParser.parse(
                                file = file,
                                fallbackTitle = book.title,
                                assetsOutputDir = repository.getAssetsDirForBook(book.id),
                            )
                        }
                    }
                    parsed.onSuccess { epub ->
                        loadedChapters = epub.chapters
                        rebuildEpubPagination(
                            targetChapterIndex = book.currentChapterIndex,
                            targetBlockIndex = book.currentBlockIndex,
                            targetPageIndex = book.currentPageIndex,
                            emitJump = false,
                        )
                    }.onFailure { err ->
                        val msg = if (err is CorruptedBookException) err.message else null
                        _contentState.value = ReaderContentState.Error(
                            msg ?: "Impossible d'ouvrir cet EPUB : archive corrompue."
                        )
                    }
                }

                BookFormat.PDF -> {
                    val opened = withContext(Dispatchers.IO) {
                        runCatching {
                            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                            val renderer = PdfRenderer(pfd)
                            Triple(pfd, renderer, renderer.pageCount)
                        }
                    }
                    opened.onSuccess { (pfd, renderer, count) ->
                        if (count <= 0) {
                            renderer.close()
                            pfd.close()
                            _contentState.value = ReaderContentState.Error("Ce document PDF ne contient aucune page.")
                            return@onSuccess
                        }
                        closePdf()
                        pdfDescriptor = pfd
                        pdfRenderer = renderer
                        _contentState.value = ReaderContentState.PdfReady(
                            book = book,
                            pageCount = count,
                            file = file,
                        )
                        val startPage = book.currentPageIndex.coerceIn(0, count - 1)
                        updatePdfPagination(startPage, count)
                    }.onFailure {
                        _contentState.value = ReaderContentState.Error(
                            "Impossible d'ouvrir ce PDF : fichier corrompu ou protégé."
                        )
                    }
                }
            }
        }
    }

    private fun observeSettingsForRepagination() {
        viewModelScope.launch {
            settings.collect { currentSettings ->
                val state = _contentState.value
                if (state is ReaderContentState.EpubReady && loadedChapters.isNotEmpty() && lastMeasuredKey.isEmpty()) {
                    val key = "${currentSettings.fontSizeSp.roundToInt()}_${currentSettings.font.name}_${currentViewportWidthDp}_${currentViewportHeightDp}"
                    if (key != lastViewportCapacityKey) {
                        val pag = _pagination.value
                        rebuildEpubPagination(
                            targetChapterIndex = pag.currentChapterIndex,
                            targetBlockIndex = currentBlockIndex,
                            targetPageIndex = null,
                            emitJump = false,
                        )
                    }
                }
            }
        }
    }

    private var lastMeasuredKey: String = ""

    fun applyMeasuredPagination(
        result: EpubPaginationResult,
        measureKey: String,
    ) {
        if (result.pages.isEmpty() || measureKey == lastMeasuredKey) return
        val book = loadedBook ?: return
        val pag = _pagination.value
        val targetChapter = pag.currentChapterIndex
        val targetBlock = currentBlockIndex

        lastMeasuredKey = measureKey
        val tocEntries = loadedChapters.mapIndexed { idx, chapter ->
            val start = result.chapterStartPages.getOrNull(idx) ?: 0
            val nextStart = result.chapterStartPages.getOrNull(idx + 1) ?: result.pages.size
            TocEntry(
                chapterIndex = chapter.index,
                title = chapter.title,
                pageCount = (nextStart - start).coerceAtLeast(1),
                startPage = start + 1,
                isCurrent = chapter.index == targetChapter,
            )
        }

        val resolvedPageIndex = result.pages.indexOfFirst {
            it.chapterIndex == targetChapter &&
                it.blocks.any { b -> b.blockIndex >= targetBlock }
        }.takeIf { it >= 0 }
            ?: result.chapterStartPages.getOrNull(targetChapter)
            ?: 0

        val previousPageIndex = (pag.currentPage - 1).coerceAtLeast(0)
        val resolvedPage = result.pages[resolvedPageIndex]
        _contentState.value = ReaderContentState.EpubReady(
            book = book,
            chapters = loadedChapters,
            pages = result.pages,
            tocEntries = tocEntries.map { it.copy(isCurrent = it.chapterIndex == resolvedPage.chapterIndex) },
            chapterStartPages = result.chapterStartPages,
        )
        applyEpubPagination(resolvedPageIndex, result.pages, result.chapterStartPages, tocEntries)
        if (resolvedPageIndex != previousPageIndex) {
            _jumpEvents.tryEmit(
                JumpTarget(
                    chapterIndex = resolvedPage.chapterIndex,
                    blockIndex = resolvedPage.startBlockIndex,
                    pageIndex = resolvedPageIndex,
                )
            )
        }
    }

    fun getPdfRenderer(): PdfRenderer? = pdfRenderer

    fun onViewportMeasured(widthDp: Int, heightDp: Int) {
        if (widthDp < 160 || heightDp < 240) return
        val changed = kotlin.math.abs(widthDp - currentViewportWidthDp) > 24 ||
            kotlin.math.abs(heightDp - currentViewportHeightDp) > 40
        currentViewportWidthDp = widthDp
        currentViewportHeightDp = heightDp
        if (changed && _contentState.value is ReaderContentState.EpubReady && lastMeasuredKey.isEmpty()) {
            val pag = _pagination.value
            rebuildEpubPagination(
                targetChapterIndex = pag.currentChapterIndex,
                targetBlockIndex = currentBlockIndex,
                targetPageIndex = null,
                emitJump = false,
            )
        }
    }

    private fun estimateCharsPerPage(fontSizeSp: Float, font: ReaderFont): Int {
        val usableWidthDp = (currentViewportWidthDp - 52).coerceIn(220, 680)
        val usableHeightDp = (currentViewportHeightDp - 140).coerceIn(300, 960)
        val charWidthFactor = when (font) {
            ReaderFont.MONO -> 0.62f
            ReaderFont.READABLE -> 0.56f
            ReaderFont.SANS -> 0.52f
            ReaderFont.SERIF -> 0.50f
        }
        val charsPerLine = max(24, (usableWidthDp / (fontSizeSp * charWidthFactor)).toInt())
        val lineHeightDp = fontSizeSp * 1.62f
        val linesPerPage = max(10, (usableHeightDp / lineHeightDp).toInt())
        // Slight density factor accounts for paragraph gaps & headings
        return (charsPerLine * linesPerPage * 0.84f).toInt().coerceIn(280, 3200)
    }

    private fun rebuildEpubPagination(
        targetChapterIndex: Int,
        targetBlockIndex: Int,
        targetPageIndex: Int?,
        emitJump: Boolean,
    ) {
        val book = loadedBook ?: return
        val currentSettings = settings.value
        val charsPerPage = estimateCharsPerPage(currentSettings.fontSizeSp, currentSettings.font)
        lastViewportCapacityKey = "${currentSettings.fontSizeSp.roundToInt()}_${currentSettings.font.name}_${currentViewportWidthDp}_${currentViewportHeightDp}"

        val allPages = mutableListOf<EpubPage>()
        val chapterStartPages = mutableListOf<Int>()
        val tocEntries = mutableListOf<TocEntry>()

        loadedChapters.forEach { chapter ->
            val startGlobalIndex = allPages.size
            chapterStartPages.add(startGlobalIndex)
            val chapterPages = paginateChapter(chapter, charsPerPage, startGlobalIndex)
            allPages.addAll(chapterPages)
            tocEntries.add(
                TocEntry(
                    chapterIndex = chapter.index,
                    title = chapter.title,
                    pageCount = chapterPages.size,
                    startPage = startGlobalIndex + 1,
                    isCurrent = chapter.index == targetChapterIndex,
                )
            )
        }

        if (allPages.isEmpty()) return

        val resolvedPageIndex = when {
            targetPageIndex != null && targetPageIndex in allPages.indices -> targetPageIndex
            else -> allPages.indexOfFirst {
                it.chapterIndex == targetChapterIndex &&
                    it.blocks.any { b -> b.blockIndex >= targetBlockIndex }
            }.takeIf { it >= 0 }
                ?: chapterStartPages.getOrNull(targetChapterIndex)
                ?: 0
        }

        val currentPage = allPages[resolvedPageIndex]
        _contentState.value = ReaderContentState.EpubReady(
            book = book,
            chapters = loadedChapters,
            pages = allPages,
            tocEntries = tocEntries.map { it.copy(isCurrent = it.chapterIndex == currentPage.chapterIndex) },
            chapterStartPages = chapterStartPages,
        )
        applyEpubPagination(resolvedPageIndex, allPages, chapterStartPages, tocEntries)

        if (emitJump) {
            _jumpEvents.tryEmit(
                JumpTarget(
                    chapterIndex = currentPage.chapterIndex,
                    blockIndex = currentPage.startBlockIndex,
                    pageIndex = resolvedPageIndex,
                )
            )
        }
    }

    private fun paginateChapter(
        chapter: ChapterContent,
        charsPerPage: Int,
        globalStartIndex: Int,
    ): List<EpubPage> {
        val rawPages = mutableListOf<MutableList<EpubPageBlock>>()
        var currentBucket = mutableListOf<EpubPageBlock>()
        var currentWeight = 0

        for (block in chapter.blocks) {
            val weightBonus = when (block.type) {
                TextBlockType.HEADING -> 140
                TextBlockType.SUBHEADING -> 90
                else -> 48
            }
            val blockWeight = block.text.length + weightBonus

            if (currentBucket.isNotEmpty() && currentWeight + blockWeight > charsPerPage && block.text.length <= charsPerPage) {
                rawPages.add(currentBucket)
                currentBucket = mutableListOf()
                currentWeight = 0
            }

            if (block.text.length <= charsPerPage) {
                currentBucket.add(
                    EpubPageBlock(
                        blockIndex = block.index,
                        type = block.type,
                        text = block.text,
                        fullBlockText = block.text,
                        sliceStartInBlock = 0,
                    )
                )
                currentWeight += blockWeight
            } else {
                // Split very long paragraphs gracefully on whitespace / sentence boundaries
                var offset = 0
                val totalLen = block.text.length
                while (offset < totalLen) {
                    val remaining = (charsPerPage - currentWeight).coerceAtLeast(charsPerPage / 2)
                    var sliceEnd = (offset + remaining).coerceAtMost(totalLen)
                    if (sliceEnd < totalLen) {
                        val lastSpace = block.text.lastIndexOf(' ', sliceEnd)
                        if (lastSpace > offset + 60) sliceEnd = lastSpace
                    }
                    val sliceText = block.text.substring(offset, sliceEnd).trim()
                    if (sliceText.isNotEmpty()) {
                        currentBucket.add(
                            EpubPageBlock(
                                blockIndex = block.index,
                                type = block.type,
                                text = sliceText,
                                fullBlockText = block.text,
                                sliceStartInBlock = offset,
                            )
                        )
                        currentWeight += sliceText.length + 32
                    }
                    offset = sliceEnd
                    while (offset < totalLen && block.text[offset].isWhitespace()) offset++
                    if (offset < totalLen || currentWeight >= charsPerPage * 0.9f) {
                        rawPages.add(currentBucket)
                        currentBucket = mutableListOf()
                        currentWeight = 0
                    }
                }
            }
        }

        if (currentBucket.isNotEmpty()) {
            rawPages.add(currentBucket)
        }
        if (rawPages.isEmpty()) {
            rawPages.add(mutableListOf())
        }

        val totalInChapter = rawPages.size
        return rawPages.mapIndexed { idx, blocks ->
            EpubPage(
                globalPageIndex = globalStartIndex + idx,
                chapterIndex = chapter.index,
                pageInChapter = idx,
                totalPagesInChapter = totalInChapter,
                startBlockIndex = blocks.firstOrNull()?.blockIndex ?: 0,
                blocks = blocks,
            )
        }
    }

    private fun applyEpubPagination(
        pageIndex: Int,
        pages: List<EpubPage>,
        chapterStartPages: List<Int>,
        tocEntries: List<TocEntry>,
    ) {
        val safeIdx = pageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        val page = pages[safeIdx]
        val chapterTitle = loadedChapters.getOrNull(page.chapterIndex)?.title ?: "Chapitre ${page.chapterIndex + 1}"
        val totalBookWords = loadedChapters.sumOf { it.wordCount }.coerceAtLeast(1)
        estimatedWordsPerPage = (totalBookWords / pages.size.coerceAtLeast(1)).coerceIn(80, 650)

        val chapterRemaining = (page.totalPagesInChapter - 1 - page.pageInChapter).coerceAtLeast(0)
        val bookRemaining = (pages.size - 1 - safeIdx).coerceAtLeast(0)

        val currentChapterWordsRemaining = pages
            .asSequence()
            .filter { it.chapterIndex == page.chapterIndex && it.globalPageIndex >= safeIdx }
            .sumOf { p -> p.blocks.filter { it.type != TextBlockType.IMAGE && it.blockIndex >= 0 }.sumOf { countWords(it.text) } }
        val laterChaptersWords = loadedChapters
            .filter { it.index > page.chapterIndex }
            .sumOf { it.wordCount }
        val totalRemainingWords = currentChapterWordsRemaining + laterChaptersWords
        val wpm = userAvgWpm.coerceIn(100, 650).toDouble()
        val chapterMinutes = ceil(currentChapterWordsRemaining / wpm).toInt()
        val bookMinutes = ceil(totalRemainingWords / wpm).toInt()

        if (lastObservedPageForStats != -1 && safeIdx != lastObservedPageForStats && sessionPagesVisited.add(safeIdx)) {
            val pageWords = page.blocks
                .filter { it.type != TextBlockType.IMAGE && it.blockIndex >= 0 }
                .sumOf { countWords(it.text) }
            sessionWordsAccumulator += pageWords
        }
        lastObservedPageForStats = safeIdx

        val denom = (pages.size - 1).coerceAtLeast(1).toFloat()
        val progress = (safeIdx.toFloat() / denom).coerceIn(0f, 1f)
        val boundaries = chapterStartPages.drop(1).map { (it.toFloat() / denom).coerceIn(0f, 1f) }

        currentBlockIndex = page.startBlockIndex
        _pagination.value = PaginationState(
            currentPage = safeIdx + 1,
            totalPages = pages.size,
            currentChapterIndex = page.chapterIndex,
            currentChapterTitle = chapterTitle,
            chapterPagesRemaining = chapterRemaining,
            bookPagesRemaining = bookRemaining,
            chapterMinutesRemaining = chapterMinutes,
            bookMinutesRemaining = bookMinutes,
            progressFraction = if (pages.size == 1) 1f else progress,
            chapterBoundaryFractions = boundaries,
        )

        val currentState = _contentState.value
        if (currentState is ReaderContentState.EpubReady) {
            val updatedToc = tocEntries.map { it.copy(isCurrent = it.chapterIndex == page.chapterIndex) }
            if (currentState.tocEntries != updatedToc) {
                _contentState.value = currentState.copy(tocEntries = updatedToc)
            }
        }

        scheduleSaveProgress(page.chapterIndex, page.startBlockIndex, safeIdx, if (pages.size == 1) 1f else progress)
    }

    fun onEpubPageChanged(pageIndex: Int) {
        val state = _contentState.value as? ReaderContentState.EpubReady ?: return
        applyEpubPagination(pageIndex, state.pages, state.chapterStartPages, state.tocEntries)
    }

    fun onEpubScrollPositionChanged(chapterIndex: Int, blockIndex: Int) {
        val state = _contentState.value as? ReaderContentState.EpubReady ?: return
        currentBlockIndex = blockIndex
        val matchedPageIndex = state.pages.indexOfFirst { page ->
            page.chapterIndex == chapterIndex && page.blocks.any { it.blockIndex == blockIndex }
        }.takeIf { it >= 0 }
            ?: state.chapterStartPages.getOrNull(chapterIndex)
            ?: return
        applyEpubPagination(matchedPageIndex, state.pages, state.chapterStartPages, state.tocEntries)
    }

    fun onPdfPageChanged(pageIndex: Int) {
        val state = _contentState.value as? ReaderContentState.PdfReady ?: return
        updatePdfPagination(pageIndex, state.pageCount)
    }

    private fun updatePdfPagination(pageIndex: Int, pageCount: Int) {
        val safeIdx = pageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        val denom = (pageCount - 1).coerceAtLeast(1).toFloat()
        val progress = if (pageCount <= 1) 1f else (safeIdx.toFloat() / denom).coerceIn(0f, 1f)
        val remaining = (pageCount - 1 - safeIdx).coerceAtLeast(0)
        val minutesPerPage = (estimatedWordsPerPage.toDouble() / userAvgWpm.coerceIn(100, 650).toDouble()).coerceAtLeast(0.4)
        val remainingMinutes = ceil(remaining * minutesPerPage).toInt()

        if (lastObservedPageForStats != -1 && safeIdx != lastObservedPageForStats && sessionPagesVisited.add(safeIdx)) {
            sessionWordsAccumulator += estimatedWordsPerPage
        }
        lastObservedPageForStats = safeIdx

        _pagination.value = PaginationState(
            currentPage = safeIdx + 1,
            totalPages = pageCount,
            currentChapterIndex = 0,
            currentChapterTitle = "Page ${safeIdx + 1} sur $pageCount",
            chapterPagesRemaining = remaining,
            bookPagesRemaining = remaining,
            chapterMinutesRemaining = remainingMinutes,
            bookMinutesRemaining = remainingMinutes,
            progressFraction = progress,
            chapterBoundaryFractions = emptyList(),
        )
        scheduleSaveProgress(0, safeIdx, safeIdx, progress)
    }

    fun scrubToFraction(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        when (val state = _contentState.value) {
            is ReaderContentState.EpubReady -> {
                val targetPageIdx = (clamped * (state.pages.size - 1)).roundToInt()
                    .coerceIn(0, state.pages.lastIndex)
                val targetPage = state.pages[targetPageIdx]
                applyEpubPagination(targetPageIdx, state.pages, state.chapterStartPages, state.tocEntries)
                _jumpEvents.tryEmit(
                    JumpTarget(
                        chapterIndex = targetPage.chapterIndex,
                        blockIndex = targetPage.startBlockIndex,
                        pageIndex = targetPageIdx,
                    )
                )
            }
            is ReaderContentState.PdfReady -> {
                val targetPageIdx = (clamped * (state.pageCount - 1)).roundToInt()
                    .coerceIn(0, state.pageCount - 1)
                updatePdfPagination(targetPageIdx, state.pageCount)
                _jumpEvents.tryEmit(JumpTarget(0, targetPageIdx, targetPageIdx))
            }
            else -> Unit
        }
    }

    fun jumpToChapter(chapterIndex: Int) {
        val state = _contentState.value as? ReaderContentState.EpubReady ?: return
        val startPageIdx = state.chapterStartPages.getOrNull(chapterIndex) ?: return
        applyEpubPagination(startPageIdx, state.pages, state.chapterStartPages, state.tocEntries)
        _jumpEvents.tryEmit(JumpTarget(chapterIndex, 0, startPageIdx))
    }

    fun jumpToBookmark(bookmark: BookmarkEntity) {
        when (val state = _contentState.value) {
            is ReaderContentState.EpubReady -> {
                val pageIdx = state.pages.indexOfFirst {
                    it.chapterIndex == bookmark.chapterIndex && it.blocks.any { b -> b.blockIndex == bookmark.blockIndex }
                }.takeIf { it >= 0 }
                    ?: bookmark.pageIndex.coerceIn(0, state.pages.lastIndex)
                applyEpubPagination(pageIdx, state.pages, state.chapterStartPages, state.tocEntries)
                _jumpEvents.tryEmit(JumpTarget(bookmark.chapterIndex, bookmark.blockIndex, pageIdx))
            }
            is ReaderContentState.PdfReady -> {
                val pageIdx = bookmark.pageIndex.coerceIn(0, state.pageCount - 1)
                updatePdfPagination(pageIdx, state.pageCount)
                _jumpEvents.tryEmit(JumpTarget(0, pageIdx, pageIdx))
            }
            else -> Unit
        }
    }

    fun jumpToAnnotation(annotation: AnnotationEntity) {
        val state = _contentState.value as? ReaderContentState.EpubReady ?: return
        val pageIdx = state.pages.indexOfFirst {
            it.chapterIndex == annotation.chapterIndex && it.blocks.any { b -> b.blockIndex == annotation.blockIndex }
        }.takeIf { it >= 0 }
            ?: annotation.pageIndex.coerceIn(0, state.pages.lastIndex)
        applyEpubPagination(pageIdx, state.pages, state.chapterStartPages, state.tocEntries)
        _jumpEvents.tryEmit(JumpTarget(annotation.chapterIndex, annotation.blockIndex, pageIdx))
    }

    fun jumpToSearchResult(result: SearchResult) {
        when (val state = _contentState.value) {
            is ReaderContentState.EpubReady -> {
                val pageIdx = state.pages.indexOfFirst {
                    it.chapterIndex == result.chapterIndex && it.blocks.any { b -> b.blockIndex == result.blockIndex }
                }.takeIf { it >= 0 }
                    ?: (result.estimatedPage - 1).coerceIn(0, state.pages.lastIndex)
                applyEpubPagination(pageIdx, state.pages, state.chapterStartPages, state.tocEntries)
                _jumpEvents.tryEmit(JumpTarget(result.chapterIndex, result.blockIndex, pageIdx))
            }
            is ReaderContentState.PdfReady -> {
                val pageIdx = result.blockIndex.coerceIn(0, state.pageCount - 1)
                updatePdfPagination(pageIdx, state.pageCount)
                _jumpEvents.tryEmit(JumpTarget(0, pageIdx, pageIdx))
            }
            else -> Unit
        }
    }

    fun toggleBookmark() {
        viewModelScope.launch {
            val pag = _pagination.value
            val existing = bookmarks.value.firstOrNull {
                it.displayPageNumber == pag.currentPage && it.chapterIndex == pag.currentChapterIndex
            }
            if (existing != null) {
                repository.deleteBookmarkById(existing.id)
                _snackbarEvents.emit("Marque-page retiré")
            } else {
                val snippet = when (val state = _contentState.value) {
                    is ReaderContentState.EpubReady -> {
                        val page = state.pages.getOrNull(pag.currentPage - 1)
                        page?.blocks?.firstOrNull()?.text?.take(110).orEmpty()
                    }
                    is ReaderContentState.PdfReady -> "Page ${pag.currentPage} sur ${state.pageCount}"
                    else -> ""
                }
                repository.addBookmark(
                    BookmarkEntity(
                        bookId = bookId,
                        chapterIndex = pag.currentChapterIndex,
                        blockIndex = currentBlockIndex,
                        pageIndex = (pag.currentPage - 1).coerceAtLeast(0),
                        chapterTitle = pag.currentChapterTitle.ifBlank { "Page ${pag.currentPage}" },
                        displayPageNumber = pag.currentPage,
                        snippet = snippet,
                    )
                )
                _snackbarEvents.emit("Page ${pag.currentPage} ajoutée aux marque-pages")
            }
        }
    }

    fun deleteBookmark(bookmarkId: Long) {
        viewModelScope.launch {
            repository.deleteBookmarkById(bookmarkId)
        }
    }

    fun selectBlockForHighlight(
        chapterIndex: Int,
        blockIndex: Int,
        fullBlockText: String,
        existingAnnotation: AnnotationEntity? = null,
        initialStartOffset: Int? = null,
        initialEndOffset: Int? = null,
    ) {
        if (fullBlockText.isBlank()) return
        val pag = _pagination.value
        _pendingSelection.value = PendingHighlightSelection(
            chapterIndex = chapterIndex,
            blockIndex = blockIndex,
            pageIndex = (pag.currentPage - 1).coerceAtLeast(0),
            fullBlockText = fullBlockText,
            initialStartOffset = initialStartOffset,
            initialEndOffset = initialEndOffset,
            existingAnnotation = existingAnnotation,
        )
    }

    fun dismissHighlightSelection() {
        _pendingSelection.value = null
    }

    fun saveHighlight(
        color: HighlightColor,
        startOffset: Int,
        endOffset: Int,
        quoteText: String,
        note: String,
    ) {
        val selection = _pendingSelection.value ?: return
        _pendingSelection.value = null
        val fullLen = selection.fullBlockText.length
        val safeStart = startOffset.coerceIn(0, (fullLen - 1).coerceAtLeast(0))
        val safeEnd = endOffset.coerceIn((safeStart + 1).coerceAtMost(fullLen), fullLen)
        val cleanedQuote = if (safeEnd > safeStart) {
            selection.fullBlockText.substring(safeStart, safeEnd)
        } else {
            quoteText.trim().ifBlank { selection.fullBlockText.trim() }
        }
        val pag = _pagination.value

        viewModelScope.launch {
            if (selection.existingAnnotation != null) {
                repository.updateAnnotationRange(
                    annotationId = selection.existingAnnotation.id,
                    quoteText = cleanedQuote,
                    startOffset = safeStart,
                    endOffset = safeEnd,
                    note = note.trim(),
                    colorKey = color.name,
                )
                _snackbarEvents.emit("Annotation mise à jour")
            } else {
                repository.addAnnotation(
                    AnnotationEntity(
                        bookId = bookId,
                        chapterIndex = selection.chapterIndex,
                        blockIndex = selection.blockIndex,
                        pageIndex = selection.pageIndex,
                        chapterTitle = pag.currentChapterTitle.ifBlank { "Chapitre ${selection.chapterIndex + 1}" },
                        displayPageNumber = pag.currentPage,
                        quoteText = cleanedQuote,
                        startOffset = safeStart,
                        endOffset = safeEnd,
                        colorKey = color.name,
                        note = note.trim(),
                    )
                )
                _snackbarEvents.emit(
                    if (note.isNotBlank()) "Passage surligné avec note" else "Passage surligné"
                )
            }
        }
    }

    fun updateAnnotation(annotationId: Long, note: String, color: HighlightColor) {
        viewModelScope.launch {
            repository.updateAnnotationNoteAndColor(annotationId, note.trim(), color.name)
            _snackbarEvents.emit("Annotation mise à jour")
        }
    }

    fun deleteAnnotation(annotationId: Long) {
        _pendingSelection.value = null
        viewModelScope.launch {
            repository.deleteAnnotationById(annotationId)
            _snackbarEvents.emit("Annotation supprimée")
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        searchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            _searchResults.value = emptyList()
            _isSearching.value = false
            return
        }
        searchJob = viewModelScope.launch {
            _isSearching.value = true
            delay(220)
            val found = withContext(Dispatchers.Default) {
                when (val state = _contentState.value) {
                    is ReaderContentState.EpubReady -> searchInEpub(trimmed, state)
                    is ReaderContentState.PdfReady -> PdfHelper.searchTextInPdf(state.file, trimmed)
                    else -> emptyList()
                }
            }
            _searchResults.value = found
            _isSearching.value = false
        }
    }

    private fun searchInEpub(query: String, state: ReaderContentState.EpubReady): List<SearchResult> {
        val lowered = query.lowercase()
        val matches = mutableListOf<SearchResult>()
        val maxResults = 80

        for (chapter in state.chapters) {
            for (block in chapter.blocks) {
                if (matches.size >= maxResults) return matches
                val lowerText = block.text.lowercase()
                var idx = lowerText.indexOf(lowered)
                while (idx >= 0 && matches.size < maxResults) {
                    val snippetStart = (idx - 38).coerceAtLeast(0)
                    val snippetEnd = (idx + query.length + 54).coerceAtMost(block.text.length)
                    val prefix = if (snippetStart > 0) "…" else ""
                    val suffix = if (snippetEnd < block.text.length) "…" else ""
                    val snippet = prefix + block.text.substring(snippetStart, snippetEnd).replace('\n', ' ') + suffix
                    val matchStart = prefix.length + (idx - snippetStart)
                    val estimatedPage = state.pages.indexOfFirst {
                        it.chapterIndex == chapter.index && it.blocks.any { b -> b.blockIndex == block.index }
                    }.takeIf { it >= 0 }?.plus(1)
                        ?: state.chapterStartPages.getOrNull(chapter.index)?.plus(1)
                        ?: 1

                    matches.add(
                        SearchResult(
                            id = "${chapter.index}_${block.index}_$idx",
                            chapterIndex = chapter.index,
                            blockIndex = block.index,
                            chapterTitle = chapter.title,
                            estimatedPage = estimatedPage,
                            snippet = snippet,
                            matchStartInSnippet = matchStart,
                            matchEndInSnippet = (matchStart + query.length).coerceAtMost(snippet.length),
                        )
                    )
                    idx = lowerText.indexOf(lowered, idx + query.length)
                }
            }
        }
        return matches
    }

    fun tickReadingTime(deltaSeconds: Long) {
        if (deltaSeconds <= 0L) return
        activeSessionSeconds += deltaSeconds
        // Periodically persist every 20 seconds so progress survives sudden exits
        if (activeSessionSeconds >= 20L && activeSessionSeconds % 20L == 0L) {
            val words = sessionWordsAccumulator.coerceAtLeast(0L)
            sessionWordsAccumulator = 0L
            viewModelScope.launch {
                repository.addReadingTime(bookId, 20L, words)
            }
        }
    }

    fun flushReadingSession() {
        val book = loadedBook ?: return
        val totalSec = activeSessionSeconds
        val words = sessionWordsAccumulator
        val pages = sessionPagesVisited.size
        activeSessionSeconds = 0L
        sessionWordsAccumulator = 0L
        sessionPagesVisited.clear()
        if (totalSec < 5L) return
        val unsavedRemainder = totalSec % 20L
        viewModelScope.launch {
            if (unsavedRemainder > 0L || words > 0L) {
                repository.addReadingTime(book.id, unsavedRemainder, words)
            }
            repository.recordReadingSession(
                bookId = book.id,
                bookTitle = book.title,
                durationSeconds = totalSec,
                wordsRead = (words.coerceAtLeast(0L)).toInt(),
                pagesRead = pages,
            )
        }
    }

    fun jumpFromRsvp(blockIndex: Int) {
        val state = _contentState.value as? ReaderContentState.EpubReady ?: return
        val chapterIdx = _pagination.value.currentChapterIndex
        val pageIdx = state.pages.indexOfFirst {
            it.chapterIndex == chapterIdx && it.blocks.any { b -> b.blockIndex >= blockIndex }
        }.takeIf { it >= 0 }
            ?: state.chapterStartPages.getOrNull(chapterIdx)
            ?: 0
        applyEpubPagination(pageIdx, state.pages, state.chapterStartPages, state.tocEntries)
        _jumpEvents.tryEmit(JumpTarget(chapterIdx, blockIndex, pageIdx))
    }

    fun updateFont(font: ReaderFont) = viewModelScope.launch { settingsStore.updateFont(font) }
    fun updateFontSize(sizeSp: Float) = viewModelScope.launch { settingsStore.updateFontSize(sizeSp) }
    fun updateReadingMode(mode: ReadingMode) = viewModelScope.launch { settingsStore.updateReadingMode(mode) }
    fun updateBackground(bg: ReadingBackground) = viewModelScope.launch { settingsStore.updateBackground(bg) }
    fun updatePaperIntensity(intensity: Float) = viewModelScope.launch { settingsStore.updatePaperIntensity(intensity) }
    fun updateBlueLightFilter(intensity: Float) = viewModelScope.launch { settingsStore.updateBlueLightFilter(intensity) }
    fun updateRsvpWpm(wpm: Int) = viewModelScope.launch { settingsStore.updateRsvpWpm(wpm) }
    fun updateReaderBrightness(brightness: Float?) = viewModelScope.launch { settingsStore.updateReaderBrightness(brightness) }

    private fun scheduleSaveProgress(
        chapterIndex: Int,
        blockIndex: Int,
        pageIndex: Int,
        progress: Float,
    ) {
        progressSaveJob?.cancel()
        progressSaveJob = viewModelScope.launch {
            delay(350)
            repository.updateReadingProgress(bookId, chapterIndex, blockIndex, pageIndex, progress)
        }
    }

    private fun closePdf() {
        runCatching { pdfRenderer?.close() }
        runCatching { pdfDescriptor?.close() }
        pdfRenderer = null
        pdfDescriptor = null
    }

    override fun onCleared() {
        super.onCleared()
        flushReadingSession()
        closePdf()
    }

    class Factory(
        private val bookId: String,
        private val repository: LibraryRepository,
        private val settingsStore: SettingsStore,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ReaderViewModel(bookId, repository, settingsStore) as T
        }
    }
}
