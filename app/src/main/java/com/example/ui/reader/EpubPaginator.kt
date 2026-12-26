package com.example.ui.reader

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.ChapterContent
import com.example.data.model.EpubPage
import com.example.data.model.EpubPageBlock
import com.example.data.model.ReaderSettings
import com.example.data.model.TextBlock
import com.example.data.model.TextBlockType
import kotlin.math.max
import kotlin.math.roundToInt

data class EpubPaginationResult(
    val pages: List<EpubPage>,
    val chapterStartPages: List<Int>,
)

object EpubPaginator {

    fun paginate(
        chapters: List<ChapterContent>,
        settings: ReaderSettings,
        textMeasurer: TextMeasurer,
        density: Density,
        contentWidthPx: Int,
        contentHeightPx: Int,
    ): EpubPaginationResult {
        val safeWidthPx = contentWidthPx.coerceAtLeast(180)
        val safeHeightPx = contentHeightPx.coerceAtLeast(240)

        val spacingPx = with(density) { 10.dp.roundToPx() }
        val blockVerticalPaddingPx = with(density) { 4.dp.roundToPx() }
        val quoteIndentPx = with(density) { 25.dp.roundToPx() }
        val listIndentPx = with(density) { 30.dp.roundToPx() }
        val chapterLabelHeightPx = with(density) { 28.dp.roundToPx() }
        val chapterHeaderExtraBottomPx = with(density) { 12.dp.roundToPx() }
        val imageBlockHeightPx = with(density) { 228.dp.roundToPx() }
        val imageCaptionExtraPx = with(density) { 28.dp.roundToPx() }
        val safetyBufferPx = with(density) { 8.dp.roundToPx() }
        val maxPageHeightPx = (safeHeightPx - safetyBufferPx).coerceAtLeast(160)

        val allPages = mutableListOf<EpubPage>()
        val chapterStartPages = mutableListOf<Int>()

        fun styleFor(type: TextBlockType, isOpenerTitle: Boolean = false): TextStyle {
            val fontFamily = settings.font.toFontFamily()
            return when {
                isOpenerTitle -> TextStyle(
                    fontFamily = fontFamily,
                    fontSize = (settings.fontSizeSp + 6f).sp,
                    lineHeight = (settings.fontSizeSp + 12f).sp,
                    fontWeight = FontWeight.Bold,
                )
                type == TextBlockType.HEADING -> TextStyle(
                    fontFamily = fontFamily,
                    fontSize = (settings.fontSizeSp + 4f).sp,
                    lineHeight = (settings.fontSizeSp + 10.5f).sp,
                    fontWeight = FontWeight.Bold,
                )
                type == TextBlockType.SUBHEADING -> TextStyle(
                    fontFamily = fontFamily,
                    fontSize = (settings.fontSizeSp + 2f).sp,
                    lineHeight = (settings.fontSizeSp + 8.5f).sp,
                    fontWeight = FontWeight.Bold,
                )
                type == TextBlockType.QUOTE -> TextStyle(
                    fontFamily = fontFamily,
                    fontSize = (settings.fontSizeSp - 0.5f).sp,
                    lineHeight = (settings.fontSizeSp * 1.56f).sp,
                    fontWeight = FontWeight.Normal,
                    fontStyle = FontStyle.Italic,
                )
                else -> TextStyle(
                    fontFamily = fontFamily,
                    fontSize = settings.fontSizeSp.sp,
                    lineHeight = (settings.fontSizeSp * 1.56f).sp,
                    fontWeight = FontWeight.Normal,
                )
            }
        }

        fun maxWidthFor(type: TextBlockType): Int = when (type) {
            TextBlockType.QUOTE -> (safeWidthPx - quoteIndentPx).coerceAtLeast(120)
            TextBlockType.LIST_ITEM -> (safeWidthPx - listIndentPx).coerceAtLeast(120)
            else -> safeWidthPx
        }

        fun measureText(text: String, type: TextBlockType, isOpenerTitle: Boolean = false): TextLayoutResult {
            return textMeasurer.measure(
                text = AnnotatedString(text),
                style = styleFor(type, isOpenerTitle),
                constraints = Constraints(maxWidth = maxWidthFor(type)),
            )
        }

        fun heightOfLines(layout: TextLayoutResult, startLine: Int, endLineInclusive: Int): Int {
            if (layout.lineCount == 0 || endLineInclusive < startLine) return 0
            val top = layout.getLineTop(startLine)
            val bottom = layout.getLineBottom(endLineInclusive.coerceAtMost(layout.lineCount - 1))
            return (bottom - top).roundToInt() + 1
        }

        chapters.forEach { chapter ->
            val chapterGlobalStart = allPages.size
            chapterStartPages.add(chapterGlobalStart)

            val chapterRawPages = mutableListOf<MutableList<EpubPageBlock>>()
            var currentPageBlocks = mutableListOf<EpubPageBlock>()
            var usedHeightPx = 0

            fun commitCurrentPage() {
                if (currentPageBlocks.isNotEmpty()) {
                    chapterRawPages.add(currentPageBlocks)
                    currentPageBlocks = mutableListOf()
                    usedHeightPx = 0
                }
            }

            fun spacingBeforeNextBlock(): Int = if (currentPageBlocks.isEmpty()) 0 else spacingPx

            val effectiveBlocks: List<TextBlock> = buildList {
                val first = chapter.blocks.firstOrNull()
                val firstLooksLikeTitle = first != null &&
                    (first.type == TextBlockType.HEADING || first.type == TextBlockType.SUBHEADING) &&
                    first.text.length <= 120
                if (!firstLooksLikeTitle) {
                    add(
                        TextBlock(
                            index = -1,
                            type = TextBlockType.HEADING,
                            text = chapter.title,
                            charOffsetInChapter = 0,
                        )
                    )
                }
                addAll(chapter.blocks)
            }

            var blockIdx = 0
            while (blockIdx < effectiveBlocks.size) {
                val block = effectiveBlocks[blockIdx]

                // Dedicated image block layout preserving fixed height without distorting chapters
                if (block.type == TextBlockType.IMAGE && !block.imagePath.isNullOrBlank()) {
                    val imgHeight = imageBlockHeightPx + (if (block.imageCaption.isNotBlank()) imageCaptionExtraPx else 0)
                    val gap = spacingBeforeNextBlock()
                    if (currentPageBlocks.isNotEmpty() && usedHeightPx + gap + imgHeight > maxPageHeightPx) {
                        commitCurrentPage()
                    }
                    val actualGap = spacingBeforeNextBlock()
                    currentPageBlocks.add(
                        EpubPageBlock(
                            blockIndex = block.index,
                            type = TextBlockType.IMAGE,
                            text = block.imageCaption,
                            fullBlockText = block.imageCaption,
                            imagePath = block.imagePath,
                            imageCaption = block.imageCaption,
                            chapterNumber = chapter.index + 1,
                        )
                    )
                    usedHeightPx += actualGap + imgHeight
                    blockIdx++
                    continue
                }

                val isOpenerTitle = blockIdx == 0 && (block.type == TextBlockType.HEADING || block.type == TextBlockType.SUBHEADING)
                val fullText = block.text
                if (fullText.isBlank()) {
                    blockIdx++
                    continue
                }

                val isHeading = block.type == TextBlockType.HEADING || block.type == TextBlockType.SUBHEADING
                val headerChromeExtra = if (isOpenerTitle) chapterLabelHeightPx + chapterHeaderExtraBottomPx else 0

                val fullLayout = measureText(fullText, block.type, isOpenerTitle)
                val fullBlockHeight = fullLayout.size.height + blockVerticalPaddingPx + headerChromeExtra

                // Keep-with-next protection: headings never sit orphaned at the bottom of a page
                if (isHeading) {
                    val nextBlock = effectiveBlocks.getOrNull(blockIdx + 1)
                    val nextPreviewHeight = when {
                        nextBlock == null -> 0
                        nextBlock.type == TextBlockType.IMAGE -> spacingPx + (imageBlockHeightPx / 2)
                        nextBlock.text.isNotBlank() -> {
                            val nextLayout = measureText(nextBlock.text, nextBlock.type)
                            val minLines = nextLayout.lineCount.coerceAtMost(2)
                            spacingPx + heightOfLines(nextLayout, 0, minLines - 1) + blockVerticalPaddingPx
                        }
                        else -> 0
                    }

                    val neededPx = spacingBeforeNextBlock() + fullBlockHeight + nextPreviewHeight
                    if (currentPageBlocks.isNotEmpty() && usedHeightPx + neededPx > maxPageHeightPx) {
                        commitCurrentPage()
                    }
                }

                val gapBefore = spacingBeforeNextBlock()
                val availablePx = maxPageHeightPx - usedHeightPx - gapBefore

                if (fullBlockHeight <= availablePx) {
                    currentPageBlocks.add(
                        EpubPageBlock(
                            blockIndex = block.index,
                            type = block.type,
                            text = fullText,
                            fullBlockText = fullText,
                            sliceStartInBlock = 0,
                            sliceEndInBlock = fullText.length,
                            isContinuation = false,
                            isChapterOpener = isOpenerTitle,
                            chapterNumber = chapter.index + 1,
                            footnotes = block.footnotes,
                        )
                    )
                    usedHeightPx += gapBefore + fullBlockHeight
                    blockIdx++
                    continue
                }

                if (isHeading && currentPageBlocks.isNotEmpty()) {
                    commitCurrentPage()
                    continue
                }

                var charOffset = 0
                var isContinuation = false

                while (charOffset < fullText.length) {
                    val currentGap = spacingBeforeNextBlock()
                    val availForSlice = maxPageHeightPx - usedHeightPx - currentGap - blockVerticalPaddingPx - (if (isOpenerTitle && !isContinuation) headerChromeExtra else 0)

                    val remainingText = fullText.substring(charOffset)
                    val layout = measureText(remainingText, block.type, isOpenerTitle && !isContinuation)
                    val lineCount = layout.lineCount
                    if (lineCount <= 0) break

                    var lastFitLine = -1
                    for (line in 0 until lineCount) {
                        val bottom = layout.getLineBottom(line).roundToInt() + 1
                        if (bottom <= availForSlice) lastFitLine = line else break
                    }

                    if (lastFitLine == lineCount - 1) {
                        currentPageBlocks.add(
                            EpubPageBlock(
                                blockIndex = block.index,
                                type = block.type,
                                text = remainingText.trimEnd(),
                                fullBlockText = fullText,
                                sliceStartInBlock = charOffset,
                                sliceEndInBlock = fullText.length,
                                isContinuation = isContinuation,
                                isChapterOpener = isOpenerTitle && !isContinuation,
                                chapterNumber = chapter.index + 1,
                                footnotes = block.footnotes,
                            )
                        )
                        usedHeightPx += currentGap + layout.size.height + blockVerticalPaddingPx + (if (isOpenerTitle && !isContinuation) headerChromeExtra else 0)
                        break
                    }

                    if (lastFitLine < 1 && currentPageBlocks.isNotEmpty()) {
                        commitCurrentPage()
                        continue
                    }

                    val chosenLastLine = if (lastFitLine < 0) 0 else {
                        val remainingAfter = lineCount - (lastFitLine + 1)
                        if (remainingAfter == 1 && lastFitLine >= 2) lastFitLine - 1 else lastFitLine
                    }

                    val rawEndInRemaining = layout.getLineEnd(chosenLastLine, visibleEnd = true)
                    var sliceEnd = (charOffset + rawEndInRemaining).coerceIn(charOffset + 1, fullText.length)

                    if (sliceEnd < fullText.length && !fullText[sliceEnd].isWhitespace() && !fullText[sliceEnd - 1].isWhitespace()) {
                        val backSpace = fullText.lastIndexOf(' ', sliceEnd - 1)
                        if (backSpace > charOffset) sliceEnd = backSpace
                    }

                    val sliceText = fullText.substring(charOffset, sliceEnd).trimEnd()
                    if (sliceText.isNotEmpty()) {
                        val actualSliceEnd = charOffset + sliceText.length
                        currentPageBlocks.add(
                            EpubPageBlock(
                                blockIndex = block.index,
                                type = block.type,
                                text = sliceText,
                                fullBlockText = fullText,
                                sliceStartInBlock = charOffset,
                                sliceEndInBlock = actualSliceEnd,
                                isContinuation = isContinuation,
                                isChapterOpener = isOpenerTitle && !isContinuation,
                                chapterNumber = chapter.index + 1,
                                footnotes = block.footnotes,
                            )
                        )
                    }

                    charOffset = sliceEnd
                    while (charOffset < fullText.length && fullText[charOffset].isWhitespace()) charOffset++
                    isContinuation = true
                    commitCurrentPage()
                }

                blockIdx++
            }

            commitCurrentPage()
            if (chapterRawPages.isEmpty()) chapterRawPages.add(mutableListOf())

            val totalInChapter = chapterRawPages.size
            chapterRawPages.forEachIndexed { pageIdx, blocks ->
                val firstContentBlock = blocks.firstOrNull { it.blockIndex >= 0 }?.blockIndex ?: 0
                allPages.add(
                    EpubPage(
                        globalPageIndex = chapterGlobalStart + pageIdx,
                        chapterIndex = chapter.index,
                        pageInChapter = pageIdx,
                        totalPagesInChapter = totalInChapter,
                        startBlockIndex = max(0, firstContentBlock),
                        blocks = blocks,
                    )
                )
            }
        }

        return EpubPaginationResult(pages = allPages, chapterStartPages = chapterStartPages)
    }
}
