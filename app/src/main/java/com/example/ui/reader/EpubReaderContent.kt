package com.example.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.StickyNote2
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.local.AnnotationEntity
import com.example.data.model.EpubPage
import com.example.data.model.FootnoteRef
import com.example.data.model.HighlightColor
import com.example.data.model.ReaderSettings
import com.example.data.model.ReadingMode
import com.example.data.model.TextBlockType
import com.example.ui.components.ReaderPalette
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import java.io.File

private sealed interface ScrollReaderItem {
    val chapterIndex: Int
    val blockIndex: Int

    data class ChapterHeader(
        override val chapterIndex: Int,
        val title: String,
    ) : ScrollReaderItem {
        override val blockIndex: Int = 0
    }

    data class Block(
        override val chapterIndex: Int,
        override val blockIndex: Int,
        val type: TextBlockType,
        val text: String,
        val footnotes: List<FootnoteRef> = emptyList(),
        val imagePath: String? = null,
        val imageCaption: String = "",
    ) : ScrollReaderItem
}

@Composable
fun EpubReaderContent(
    state: ReaderContentState.EpubReady,
    settings: ReaderSettings,
    palette: ReaderPalette,
    annotations: List<AnnotationEntity>,
    initialChapterIndex: Int,
    initialBlockIndex: Int,
    initialPageIndex: Int,
    jumpEvents: SharedFlow<JumpTarget>,
    onToggleBars: () -> Unit,
    onScrollPositionChanged: (chapterIndex: Int, blockIndex: Int) -> Unit,
    onPageChanged: (pageIndex: Int) -> Unit,
    onOpenFootnote: (FootnoteRef) -> Unit,
    onOpenImage: (path: String, caption: String) -> Unit,
    onSelectPassage: (
        chapterIndex: Int,
        blockIndex: Int,
        fullText: String,
        existing: AnnotationEntity?,
        initialStart: Int?,
        initialEnd: Int?,
    ) -> Unit,
    modifier: Modifier = Modifier,
) {
    val annotationsByKey = remember(annotations) {
        annotations.groupBy { it.chapterIndex to it.blockIndex }
    }

    if (settings.readingMode == ReadingMode.PAGINATED) {
        PaginatedEpubView(
            pages = state.pages,
            settings = settings,
            palette = palette,
            annotationsByKey = annotationsByKey,
            initialPageIndex = initialPageIndex,
            jumpEvents = jumpEvents,
            onToggleBars = onToggleBars,
            onPageChanged = onPageChanged,
            onOpenFootnote = onOpenFootnote,
            onOpenImage = onOpenImage,
            onSelectPassage = onSelectPassage,
            modifier = modifier,
        )
    } else {
        ScrollableEpubView(
            state = state,
            settings = settings,
            palette = palette,
            annotationsByKey = annotationsByKey,
            initialChapterIndex = initialChapterIndex,
            initialBlockIndex = initialBlockIndex,
            jumpEvents = jumpEvents,
            onToggleBars = onToggleBars,
            onScrollPositionChanged = onScrollPositionChanged,
            onOpenFootnote = onOpenFootnote,
            onOpenImage = onOpenImage,
            onSelectPassage = onSelectPassage,
            modifier = modifier,
        )
    }
}

@Composable
private fun ScrollableEpubView(
    state: ReaderContentState.EpubReady,
    settings: ReaderSettings,
    palette: ReaderPalette,
    annotationsByKey: Map<Pair<Int, Int>, List<AnnotationEntity>>,
    initialChapterIndex: Int,
    initialBlockIndex: Int,
    jumpEvents: SharedFlow<JumpTarget>,
    onToggleBars: () -> Unit,
    onScrollPositionChanged: (Int, Int) -> Unit,
    onOpenFootnote: (FootnoteRef) -> Unit,
    onOpenImage: (String, String) -> Unit,
    onSelectPassage: (Int, Int, String, AnnotationEntity?, Int?, Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val flatItems = remember(state.chapters) {
        buildList {
            state.chapters.forEach { chapter ->
                add(ScrollReaderItem.ChapterHeader(chapter.index, chapter.title))
                chapter.blocks.forEach { block ->
                    add(
                        ScrollReaderItem.Block(
                            chapterIndex = chapter.index,
                            blockIndex = block.index,
                            type = block.type,
                            text = block.text,
                            footnotes = block.footnotes,
                            imagePath = block.imagePath,
                            imageCaption = block.imageCaption,
                        )
                    )
                }
            }
        }
    }

    val initialIndex = remember(flatItems) {
        flatItems.indexOfFirst {
            it.chapterIndex == initialChapterIndex && it.blockIndex >= initialBlockIndex
        }.coerceAtLeast(0)
    }

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)

    LaunchedEffect(jumpEvents, flatItems) {
        jumpEvents.collect { target ->
            val idx = flatItems.indexOfFirst {
                it.chapterIndex == target.chapterIndex && it.blockIndex >= target.blockIndex
            }.takeIf { it >= 0 }
                ?: flatItems.indexOfFirst { it.chapterIndex == target.chapterIndex }.coerceAtLeast(0)
            listState.scrollToItem(idx)
        }
    }

    LaunchedEffect(listState, flatItems) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { idx ->
                val item = flatItems.getOrNull(idx) ?: return@collect
                onScrollPositionChanged(item.chapterIndex, item.blockIndex)
            }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 88.dp, bottom = 160.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .widthIn(max = 700.dp)
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures(onTap = { onToggleBars() }) },
        ) {
            itemsIndexed(
                items = flatItems,
                key = { idx, item ->
                    when (item) {
                        is ScrollReaderItem.ChapterHeader -> "ch_${item.chapterIndex}_$idx"
                        is ScrollReaderItem.Block -> "b_${item.chapterIndex}_${item.blockIndex}_$idx"
                    }
                },
            ) { _, item ->
                when (item) {
                    is ScrollReaderItem.ChapterHeader -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 28.dp, bottom = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "CHAPITRE ${item.chapterIndex + 1}",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    letterSpacing = 1.6.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = item.title,
                                fontFamily = settings.font.toFontFamily(),
                                fontSize = (settings.fontSizeSp + 7f).sp,
                                lineHeight = (settings.fontSizeSp + 14f).sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.text,
                            )
                            Box(
                                modifier = Modifier
                                    .width(42.dp)
                                    .height(2.5.dp)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), CircleShape)
                            )
                        }
                    }

                    is ScrollReaderItem.Block -> {
                        if (item.type == TextBlockType.IMAGE && !item.imagePath.isNullOrBlank()) {
                            EpubImageBlock(
                                imagePath = item.imagePath,
                                caption = item.imageCaption,
                                palette = palette,
                                onToggleBars = onToggleBars,
                                onDoubleTapZoom = { onOpenImage(item.imagePath, item.imageCaption) },
                            )
                        } else {
                            val blockAnnotations = annotationsByKey[item.chapterIndex to item.blockIndex].orEmpty()
                            StyledEpubBlock(
                                text = item.text,
                                fullBlockText = item.text,
                                type = item.type,
                                settings = settings,
                                palette = palette,
                                annotations = blockAnnotations,
                                footnotes = item.footnotes,
                                sliceStart = 0,
                                isChapterOpener = false,
                                chapterNumber = item.chapterIndex + 1,
                                onTapOutsideHighlight = onToggleBars,
                                onTapFootnote = onOpenFootnote,
                                onTapAnnotation = { existing ->
                                    onSelectPassage(
                                        item.chapterIndex,
                                        item.blockIndex,
                                        item.text,
                                        existing,
                                        existing.startOffset,
                                        existing.endOffset,
                                    )
                                },
                                onLongPressAt = { charStart, charEnd ->
                                    onSelectPassage(
                                        item.chapterIndex,
                                        item.blockIndex,
                                        item.text,
                                        null,
                                        charStart,
                                        charEnd,
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PaginatedEpubView(
    pages: List<EpubPage>,
    settings: ReaderSettings,
    palette: ReaderPalette,
    annotationsByKey: Map<Pair<Int, Int>, List<AnnotationEntity>>,
    initialPageIndex: Int,
    jumpEvents: SharedFlow<JumpTarget>,
    onToggleBars: () -> Unit,
    onPageChanged: (Int) -> Unit,
    onOpenFootnote: (FootnoteRef) -> Unit,
    onOpenImage: (String, String) -> Unit,
    onSelectPassage: (Int, Int, String, AnnotationEntity?, Int?, Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeInitial = initialPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(
        initialPage = safeInitial,
        pageCount = { pages.size.coerceAtLeast(1) },
    )

    LaunchedEffect(jumpEvents, pages.size) {
        jumpEvents.collect { target ->
            val idx = target.pageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
            pagerState.scrollToPage(idx)
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .filterNotNull()
            .collect { pageIdx -> onPageChanged(pageIdx) }
    }

    HorizontalPager(
        state = pagerState,
        modifier = modifier.fillMaxSize(),
    ) { pageIndex ->
        val page = pages.getOrNull(pageIndex) ?: return@HorizontalPager
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures(onTap = { onToggleBars() }) },
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 700.dp)
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 30.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    page.blocks.forEach { block ->
                        if (block.type == TextBlockType.IMAGE && !block.imagePath.isNullOrBlank()) {
                            EpubImageBlock(
                                imagePath = block.imagePath,
                                caption = block.imageCaption,
                                palette = palette,
                                onToggleBars = onToggleBars,
                                onDoubleTapZoom = { onOpenImage(block.imagePath, block.imageCaption) },
                            )
                        } else {
                            val isSyntheticHeading = block.blockIndex < 0
                            val blockAnnotations = if (isSyntheticHeading) {
                                emptyList()
                            } else {
                                annotationsByKey[page.chapterIndex to block.blockIndex].orEmpty()
                            }
                            StyledEpubBlock(
                                text = block.text,
                                fullBlockText = block.fullBlockText,
                                type = block.type,
                                settings = settings,
                                palette = palette,
                                annotations = blockAnnotations,
                                footnotes = block.footnotes,
                                sliceStart = block.sliceStartInBlock,
                                isChapterOpener = block.isChapterOpener,
                                chapterNumber = block.chapterNumber,
                                onTapOutsideHighlight = onToggleBars,
                                onTapFootnote = onOpenFootnote,
                                onTapAnnotation = { existing ->
                                    onSelectPassage(
                                        page.chapterIndex,
                                        block.blockIndex,
                                        block.fullBlockText,
                                        existing,
                                        existing.startOffset,
                                        existing.endOffset,
                                    )
                                },
                                onLongPressAt = { charStart, charEnd ->
                                    if (!isSyntheticHeading) {
                                        onSelectPassage(
                                            page.chapterIndex,
                                            block.blockIndex,
                                            block.fullBlockText,
                                            null,
                                            charStart,
                                            charEnd,
                                        )
                                    }
                                },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${page.globalPageIndex + 1} / ${pages.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.mutedText.copy(alpha = 0.72f),
                    )
                    val leftInChap = (page.totalPagesInChapter - 1 - page.pageInChapter).coerceAtLeast(0)
                    Text(
                        text = when (leftInChap) {
                            0 -> "Dernière page du chapitre"
                            1 -> "1 p. dans le chapitre"
                            else -> "$leftInChap p. dans le chapitre"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.mutedText.copy(alpha = 0.72f),
                    )
                }
            }
        }
    }
}

@Composable
private fun EpubImageBlock(
    imagePath: String,
    caption: String,
    palette: ReaderPalette,
    onToggleBars: () -> Unit,
    onDoubleTapZoom: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(224.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(palette.text.copy(alpha = 0.05f))
                .pointerInput(imagePath) {
                    detectTapGestures(
                        onTap = { onToggleBars() },
                        onDoubleTap = { onDoubleTapZoom() },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = File(imagePath),
                contentDescription = caption.ifBlank { "Illustration EPUB" },
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.55f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ZoomIn,
                    contentDescription = "Double-taper pour zoomer",
                    tint = Color.White,
                    modifier = Modifier
                        .padding(6.dp)
                        .size(16.dp),
                )
            }
        }
        if (caption.isNotBlank()) {
            Text(
                text = caption,
                style = MaterialTheme.typography.labelSmall.copy(fontStyle = FontStyle.Italic),
                color = palette.mutedText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun StyledEpubBlock(
    text: String,
    fullBlockText: String,
    type: TextBlockType,
    settings: ReaderSettings,
    palette: ReaderPalette,
    annotations: List<AnnotationEntity>,
    footnotes: List<FootnoteRef>,
    sliceStart: Int,
    isChapterOpener: Boolean,
    chapterNumber: Int,
    onTapOutsideHighlight: () -> Unit,
    onTapFootnote: (FootnoteRef) -> Unit,
    onTapAnnotation: (AnnotationEntity) -> Unit,
    onLongPressAt: (startOffset: Int, endOffset: Int) -> Unit,
) {
    var layoutResult by remember(text, settings.font, settings.fontSizeSp) {
        mutableStateOf<TextLayoutResult?>(null)
    }

    val hasVisibleNote by remember(annotations, sliceStart, text.length) {
        derivedStateOf {
            annotations.any { ann ->
                ann.note.isNotBlank() && ann.startOffset < sliceStart + text.length && ann.endOffset > sliceStart
            }
        }
    }

    val footnoteColor = MaterialTheme.colorScheme.primary
    val footnoteBg = MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (palette.isDark) 0.35f else 0.72f)

    val annotated = remember(text, annotations, footnotes, sliceStart, palette.isDark, footnoteColor) {
        buildAnnotatedString {
            append(text)
            annotations.forEach { ann ->
                val color = HighlightColor.fromKey(ann.colorKey).color
                val bgColor = if (palette.isDark) color.copy(alpha = 0.38f) else color.copy(alpha = 0.76f)
                val hasExactRange = ann.endOffset > ann.startOffset && ann.endOffset <= fullBlockText.length
                val start: Int
                val end: Int
                if (hasExactRange) {
                    start = (ann.startOffset - sliceStart).coerceIn(0, text.length)
                    end = (ann.endOffset - sliceStart).coerceIn(0, text.length)
                } else {
                    val matchIdx = text.indexOf(ann.quoteText)
                    if (matchIdx >= 0) {
                        start = matchIdx
                        end = (matchIdx + ann.quoteText.length).coerceAtMost(text.length)
                    } else {
                        start = 0
                        end = 0
                    }
                }
                if (end > start) {
                    addStyle(
                        style = SpanStyle(
                            background = bgColor,
                            color = if (palette.isDark) Color(0xFFFDFBF7) else Color(0xFF1F1A14),
                        ),
                        start = start,
                        end = end,
                    )
                }
            }
            // Style inline footnote call markers as clean superscript accent pills
            footnotes.forEach { fn ->
                val start = (fn.startOffset - sliceStart).coerceIn(0, text.length)
                val end = (fn.endOffset - sliceStart).coerceIn(0, text.length)
                if (end > start) {
                    addStyle(
                        style = SpanStyle(
                            color = footnoteColor,
                            background = footnoteBg,
                            fontSize = (settings.fontSizeSp * 0.72f).sp,
                            fontWeight = FontWeight.Bold,
                            baselineShift = BaselineShift.Superscript,
                        ),
                        start = start,
                        end = end,
                    )
                }
            }
        }
    }

    val fontSize = when {
        isChapterOpener -> (settings.fontSizeSp + 6f).sp
        type == TextBlockType.HEADING -> (settings.fontSizeSp + 4f).sp
        type == TextBlockType.SUBHEADING -> (settings.fontSizeSp + 2f).sp
        type == TextBlockType.QUOTE -> (settings.fontSizeSp - 0.5f).sp
        else -> settings.fontSizeSp.sp
    }
    val lineHeight = when {
        isChapterOpener -> (settings.fontSizeSp + 12f).sp
        type == TextBlockType.HEADING -> (settings.fontSizeSp + 10.5f).sp
        type == TextBlockType.SUBHEADING -> (settings.fontSizeSp + 8.5f).sp
        else -> (settings.fontSizeSp * 1.56f).sp
    }
    val weight = when {
        isChapterOpener || type == TextBlockType.HEADING || type == TextBlockType.SUBHEADING -> FontWeight.Bold
        else -> FontWeight.Normal
    }

    fun findFootnoteAt(pos: Offset): FootnoteRef? {
        val lr = layoutResult ?: return null
        val localChar = lr.getOffsetForPosition(pos).coerceIn(0, text.length)
        val blockChar = sliceStart + localChar
        return footnotes.firstOrNull { fn ->
            blockChar in (fn.startOffset - 1)..fn.endOffset
        }
    }

    fun findAnnotationAt(pos: Offset): AnnotationEntity? {
        val lr = layoutResult ?: return null
        val localChar = lr.getOffsetForPosition(pos).coerceIn(0, text.length)
        val blockChar = sliceStart + localChar
        return annotations.firstOrNull { ann ->
            blockChar in ann.startOffset until ann.endOffset
        }
    }

    fun computeWordBoundsAt(pos: Offset): Pair<Int, Int> {
        val lr = layoutResult ?: return sliceStart to (sliceStart + text.length).coerceAtMost(fullBlockText.length)
        val localChar = lr.getOffsetForPosition(pos).coerceIn(0, (text.length - 1).coerceAtLeast(0))
        val blockChar = (sliceStart + localChar).coerceIn(0, (fullBlockText.length - 1).coerceAtLeast(0))
        var start = blockChar
        var end = (blockChar + 1).coerceAtMost(fullBlockText.length)
        while (start > 0 && !fullBlockText[start - 1].isWhitespace()) start--
        while (end < fullBlockText.length && !fullBlockText[end].isWhitespace()) end++
        return start to end
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 2.dp),
    ) {
        if (isChapterOpener) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = "CHAPITRE $chapterNumber",
                    style = MaterialTheme.typography.labelSmall.copy(
                        letterSpacing = 1.6.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .padding(start = if (type == TextBlockType.QUOTE || type == TextBlockType.LIST_ITEM) 12.dp else 0.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (type == TextBlockType.QUOTE) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(22.dp)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.65f), CircleShape)
                )
                Spacer(Modifier.width(10.dp))
            } else if (type == TextBlockType.LIST_ITEM) {
                Text(
                    text = "•",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = fontSize,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(end = 8.dp),
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = annotated,
                    fontFamily = settings.font.toFontFamily(),
                    fontSize = fontSize,
                    lineHeight = lineHeight,
                    fontWeight = weight,
                    fontStyle = if (type == TextBlockType.QUOTE) FontStyle.Italic else FontStyle.Normal,
                    color = palette.text,
                    onTextLayout = { layoutResult = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(text, annotations, footnotes, sliceStart) {
                            detectTapGestures(
                                onTap = { pos ->
                                    val fn = findFootnoteAt(pos)
                                    val ann = findAnnotationAt(pos)
                                    when {
                                        fn != null -> onTapFootnote(fn)
                                        ann != null -> onTapAnnotation(ann)
                                        else -> onTapOutsideHighlight()
                                    }
                                },
                                onLongPress = { pos ->
                                    val (wordStart, wordEnd) = computeWordBoundsAt(pos)
                                    onLongPressAt(wordStart, wordEnd)
                                },
                            )
                        },
                )

                if (hasVisibleNote) {
                    val firstNote = annotations.firstOrNull {
                        it.note.isNotBlank() && it.startOffset < sliceStart + text.length && it.endOffset > sliceStart
                    }?.note.orEmpty()
                    Row(
                        modifier = Modifier.padding(top = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.StickyNote2,
                            contentDescription = "Contient une note",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = firstNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (isChapterOpener) {
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .width(42.dp)
                    .height(2.5.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), CircleShape)
            )
            Spacer(Modifier.height(2.dp))
        }
    }
}
