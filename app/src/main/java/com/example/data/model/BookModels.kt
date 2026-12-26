package com.example.data.model

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import com.example.ui.theme.AtkinsonHyperlegibleFontFamily
import com.example.ui.theme.HighlightCoral
import com.example.ui.theme.HighlightLavender
import com.example.ui.theme.HighlightSage
import com.example.ui.theme.HighlightSky
import com.example.ui.theme.HighlightSun
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LiterataFontFamily
import com.example.ui.theme.PlusJakartaSansFontFamily

enum class BookFormat(val label: String, val extension: String) {
    EPUB("EPUB", "epub"),
    PDF("PDF", "pdf");

    companion object {
        fun fromString(value: String): BookFormat =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: EPUB
    }
}

enum class BookStatus(val label: String) {
    TO_READ("À lire"),
    READING("En cours"),
    FINISHED("Terminé");

    companion object {
        fun fromString(value: String?): BookStatus =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: TO_READ
    }
}

val SuggestedGenres = listOf(
    "Roman",
    "Science-fiction",
    "Fantasy",
    "Polar",
    "Essai",
    "Histoire",
    "Biographie",
    "Poésie",
    "Technique",
    "BD / Manga",
)

enum class ReaderFont(val label: String, val sample: String) {
    SERIF("Serif", "Literata"),
    SANS("Sans-serif", "Plus Jakarta"),
    MONO("Monospace", "JetBrains"),
    READABLE("Lisible", "Atkinson");

    fun toFontFamily(): FontFamily = when (this) {
        SERIF -> LiterataFontFamily
        SANS -> PlusJakartaSansFontFamily
        MONO -> JetBrainsMonoFontFamily
        READABLE -> AtkinsonHyperlegibleFontFamily
    }

    companion object {
        fun fromString(value: String): ReaderFont =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: SERIF
    }
}

enum class ReadingBackground(val label: String) {
    WHITE("Blanc"),
    AMOLED("Noir pur"),
    PAPER("Papier");

    companion object {
        fun fromString(value: String): ReadingBackground =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: PAPER
    }
}

enum class ReadingMode(val label: String) {
    SCROLL("Défilement"),
    PAGINATED("Pagination");

    companion object {
        fun fromString(value: String): ReadingMode =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: SCROLL
    }
}

enum class HighlightColor(val label: String, val color: Color, val hex: String) {
    SUN("Soleil", HighlightSun, "#FFE57F"),
    SAGE("Sauge", HighlightSage, "#B9E5C1"),
    SKY("Ciel", HighlightSky, "#AEDBFF"),
    CORAL("Corail", HighlightCoral, "#FFC1B6"),
    LAVENDER("Lavande", HighlightLavender, "#D9C5FF");

    companion object {
        fun fromKey(key: String): HighlightColor =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: SUN
    }
}

data class ReaderSettings(
    val font: ReaderFont = ReaderFont.SERIF,
    val fontSizeSp: Float = 18f,
    val readingMode: ReadingMode = ReadingMode.SCROLL,
    val background: ReadingBackground = ReadingBackground.PAPER,
    val paperIntensity: Float = 0.45f,
    val blueLightFilter: Float = 0.12f,
    val rsvpWpm: Int = 320,
    val readerBrightness: Float? = null, // null = system auto; -0.75..1.0 override (negative = ultra-dim black veil)
)

enum class TextBlockType {
    HEADING,
    SUBHEADING,
    PARAGRAPH,
    QUOTE,
    LIST_ITEM,
    IMAGE,
}

data class FootnoteRef(
    val startOffset: Int,
    val endOffset: Int,
    val label: String,
    val noteText: String,
)

data class TextBlock(
    val index: Int,
    val type: TextBlockType,
    val text: String,
    val charOffsetInChapter: Int,
    val footnotes: List<FootnoteRef> = emptyList(),
    val imagePath: String? = null,
    val imageCaption: String = "",
)

data class ChapterContent(
    val index: Int,
    val title: String,
    val href: String,
    val blocks: List<TextBlock>,
    val totalChars: Int,
    val bookCharStart: Int,
) {
    val wordCount: Int by lazy {
        blocks.filter { it.type != TextBlockType.IMAGE }
            .sumOf { countWords(it.text) }
    }
    val fullText: String by lazy { blocks.joinToString("\n\n") { it.text } }
}

fun countWords(text: String): Int {
    if (text.isBlank()) return 0
    return Regex("""\S+""").findAll(text).count()
}

data class ParsedEpubBook(
    val title: String,
    val author: String,
    val chapters: List<ChapterContent>,
    val totalChars: Int,
    val coverBytes: ByteArray?,
    val coverExtension: String?,
)

data class TocEntry(
    val chapterIndex: Int,
    val title: String,
    val pageCount: Int,
    val startPage: Int,
    val isCurrent: Boolean,
)

data class SearchResult(
    val id: String,
    val chapterIndex: Int,
    val blockIndex: Int,
    val chapterTitle: String,
    val estimatedPage: Int,
    val snippet: String,
    val matchStartInSnippet: Int,
    val matchEndInSnippet: Int,
)

data class PaginationState(
    val currentPage: Int = 1,
    val totalPages: Int = 1,
    val currentChapterIndex: Int = 0,
    val currentChapterTitle: String = "",
    val chapterPagesRemaining: Int = 0,
    val bookPagesRemaining: Int = 0,
    val chapterMinutesRemaining: Int = 0,
    val bookMinutesRemaining: Int = 0,
    val progressFraction: Float = 0f,
    val chapterBoundaryFractions: List<Float> = emptyList(),
)

data class EpubPage(
    val globalPageIndex: Int,
    val chapterIndex: Int,
    val pageInChapter: Int,
    val totalPagesInChapter: Int,
    val startBlockIndex: Int,
    val blocks: List<EpubPageBlock>,
)

data class EpubPageBlock(
    val blockIndex: Int,
    val type: TextBlockType,
    val text: String,
    val fullBlockText: String,
    val sliceStartInBlock: Int = 0,
    val sliceEndInBlock: Int = fullBlockText.length,
    val isContinuation: Boolean = false,
    val isChapterOpener: Boolean = false,
    val chapterNumber: Int = 0,
    val footnotes: List<FootnoteRef> = emptyList(),
    val imagePath: String? = null,
    val imageCaption: String = "",
)

data class ReadingStatsSummary(
    val totalReadingSeconds: Long = 0L,
    val totalWordsRead: Long = 0L,
    val totalPagesRead: Int = 0,
    val averageWordsPerMinute: Int = 220,
    val averagePagesPerMinute: Float = 0.8f,
    val booksToRead: Int = 0,
    val booksReading: Int = 0,
    val booksFinished: Int = 0,
    val recentSessionsCount: Int = 0,
)
