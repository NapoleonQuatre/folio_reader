package com.example.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TextFormat
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.PaginationState
import com.example.ui.components.ReaderPalette
import kotlin.math.roundToInt

private fun formatMinutesEta(minutes: Int): String = when {
    minutes <= 0 -> "< 1 min"
    minutes < 60 -> "~$minutes min"
    else -> {
        val h = minutes / 60
        val m = minutes % 60
        if (m == 0) "~$h h" else "~$h h ${m.toString().padStart(2, '0')}"
    }
}

@Composable
fun ReaderTopBar(
    bookTitle: String,
    isBookmarked: Boolean,
    isPdf: Boolean,
    palette: ReaderPalette,
    onBack: () -> Unit,
    onRsvpClick: () -> Unit,
    onSearchClick: () -> Unit,
    onToggleBookmark: () -> Unit,
    onAppearanceClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = palette.chromeBackground,
        contentColor = palette.text,
        shadowElevation = 4.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("reader_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = palette.text,
                )
            }

            Text(
                text = bookTitle,
                style = MaterialTheme.typography.titleMedium,
                color = palette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 2.dp),
            )

            if (!isPdf) {
                IconButton(
                    onClick = onRsvpClick,
                    modifier = Modifier.testTag("reader_rsvp_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = "Mode lecture rapide RSVP",
                        tint = palette.text,
                    )
                }
            }

            IconButton(
                onClick = onSearchClick,
                modifier = Modifier.testTag("reader_search_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = stringResource(R.string.cd_search),
                    tint = palette.text,
                )
            }

            IconButton(
                onClick = onToggleBookmark,
                modifier = Modifier.testTag("reader_bookmark_button"),
            ) {
                Icon(
                    imageVector = if (isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                    contentDescription = stringResource(R.string.cd_bookmark),
                    tint = if (isBookmarked) MaterialTheme.colorScheme.primary else palette.text,
                )
            }

            IconButton(
                onClick = onAppearanceClick,
                modifier = Modifier.testTag("reader_appearance_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.TextFormat,
                    contentDescription = stringResource(R.string.cd_appearance),
                    tint = palette.text,
                )
            }
        }
    }
}

@Composable
fun ReaderBottomBar(
    pagination: PaginationState,
    isPdf: Boolean,
    palette: ReaderPalette,
    onScrubToFraction: (Float) -> Unit,
    onOpenNavigation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(pagination.progressFraction) }
    val displayFraction = if (isDragging) dragFraction else pagination.progressFraction
    val percent = (displayFraction * 100f).roundToInt().coerceIn(0, 100)

    Surface(
        color = palette.chromeBackground,
        contentColor = palette.text,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        shadowElevation = 10.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    onClick = onOpenNavigation,
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(
                        alpha = if (palette.isDark) 0.25f else 0.85f
                    ),
                    contentColor = if (palette.isDark) palette.text else MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.testTag("reader_chapters_button"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                            contentDescription = stringResource(R.string.cd_chapters),
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = if (isPdf) "Pages" else "Sommaire",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.Start,
                ) {
                    Text(
                        text = if (isPdf) {
                            pagination.currentChapterTitle
                        } else {
                            "${pagination.currentChapterIndex + 1}. ${pagination.currentChapterTitle}"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Page ${pagination.currentPage} / ${pagination.totalPages} · $percent %",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.mutedText,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp),
                contentAlignment = Alignment.Center,
            ) {
                val tickColor = palette.text.copy(alpha = 0.45f)
                val activeColor = MaterialTheme.colorScheme.primary
                val trackColor = palette.text.copy(alpha = 0.16f)

                Slider(
                    value = displayFraction.coerceIn(0f, 1f),
                    onValueChange = { value ->
                        isDragging = true
                        dragFraction = value
                    },
                    onValueChangeFinished = {
                        isDragging = false
                        onScrubToFraction(dragFraction)
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = activeColor,
                        activeTrackColor = activeColor,
                        inactiveTrackColor = trackColor,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("reader_progress_slider"),
                )

                if (!isPdf && pagination.chapterBoundaryFractions.isNotEmpty()) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp)
                            .height(14.dp),
                    ) {
                        val cy = size.height / 2f
                        pagination.chapterBoundaryFractions.forEach { frac ->
                            val x = (frac * size.width).coerceIn(0f, size.width)
                            drawLine(
                                color = tickColor,
                                start = Offset(x, cy - 5.dp.toPx()),
                                end = Offset(x, cy + 5.dp.toPx()),
                                strokeWidth = 2.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                }
            }

            // Remaining pages AND estimated remaining reading time for chapter and entire book
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!isPdf) {
                    val chapterEta = formatMinutesEta(pagination.chapterMinutesRemaining)
                    val chapterText = when (pagination.chapterPagesRemaining) {
                        0 -> "Fin du chap. ($chapterEta)"
                        1 -> "1 p. · $chapterEta (chap.)"
                        else -> "${pagination.chapterPagesRemaining} p. · $chapterEta (chap.)"
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(MaterialTheme.colorScheme.primary, CircleShape)
                        )
                        Text(
                            text = chapterText,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = palette.text.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("chapter_pages_remaining_text"),
                        )
                    }
                } else {
                    Spacer(Modifier.width(1.dp))
                }

                val bookEta = formatMinutesEta(pagination.bookMinutesRemaining)
                val bookText = when (pagination.bookPagesRemaining) {
                    0 -> "Fin du livre"
                    1 -> "1 p. · $bookEta"
                    else -> "${pagination.bookPagesRemaining} p. · $bookEta"
                }
                Text(
                    text = bookText,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = palette.mutedText,
                    modifier = Modifier.testTag("book_pages_remaining_text"),
                )
            }
        }
    }
}
