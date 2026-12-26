package com.example.ui.reader

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.example.data.model.ReaderSettings
import com.example.data.model.ReadingBackground
import com.example.data.parser.PdfHelper
import com.example.ui.components.ReaderPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Composable
fun PdfReaderContent(
    renderer: PdfRenderer?,
    pageCount: Int,
    settings: ReaderSettings,
    palette: ReaderPalette,
    initialPageIndex: Int,
    jumpEvents: SharedFlow<JumpTarget>,
    onToggleBars: () -> Unit,
    onPageChanged: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeInitial = initialPageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(
        initialPage = safeInitial,
        pageCount = { pageCount.coerceAtLeast(1) },
    )

    val renderMutex = remember(renderer) { Mutex() }
    val bitmapCache = remember(renderer) {
        object : LruCache<Int, Bitmap>(6) {}
    }

    LaunchedEffect(jumpEvents, pageCount) {
        jumpEvents.collect { target ->
            val idx = target.pageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            pagerState.scrollToPage(idx)
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { page -> onPageChanged(page) }
    }

    val invertMatrix = remember {
        ColorMatrix(
            floatArrayOf(
                -1f, 0f, 0f, 0f, 232f,
                0f, -1f, 0f, 0f, 226f,
                0f, 0f, -1f, 0f, 218f,
                0f, 0f, 0f, 1f, 0f,
            )
        )
    }

    val density = LocalDensity.current

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val targetWidthPx = with(density) { (maxWidth * 1.6f).roundToPx().coerceIn(720, 1800) }

        HorizontalPager(
            state = pagerState,
            userScrollEnabled = true,
            modifier = Modifier.fillMaxSize(),
        ) { pageIndex ->
            var pageBitmap by remember(renderer, pageIndex, targetWidthPx) {
                mutableStateOf(bitmapCache.get(pageIndex))
            }
            var scale by remember(pageIndex) { mutableFloatStateOf(1f) }
            var offset by remember(pageIndex) { mutableStateOf(Offset.Zero) }

            LaunchedEffect(renderer, pageIndex, targetWidthPx) {
                if (pageBitmap == null && renderer != null) {
                    val bmp = withContext(Dispatchers.IO) {
                        renderMutex.withLock {
                            bitmapCache.get(pageIndex) ?: PdfHelper.renderPageToBitmap(
                                renderer = renderer,
                                pageIndex = pageIndex,
                                targetWidthPx = targetWidthPx,
                            )?.also { bitmapCache.put(pageIndex, it) }
                        }
                    }
                    pageBitmap = bmp
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(pageIndex) {
                        detectTapGestures(
                            onTap = { onToggleBars() },
                            onDoubleTap = {
                                if (scale > 1.1f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    scale = 2.2f
                                }
                            },
                        )
                    }
                    .pointerInput(pageIndex) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (scale * zoom).coerceIn(1f, 4f)
                            scale = newScale
                            if (newScale > 1.01f) {
                                val maxOffset = (newScale - 1f) * 600f
                                offset = Offset(
                                    x = (offset.x + pan.x).coerceIn(-maxOffset, maxOffset),
                                    y = (offset.y + pan.y).coerceIn(-maxOffset, maxOffset),
                                )
                            } else {
                                offset = Offset.Zero
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val bmp = pageBitmap
                if (bmp != null && !bmp.isRecycled) {
                    val colorFilter = when (settings.background) {
                        ReadingBackground.AMOLED -> ColorFilter.colorMatrix(invertMatrix)
                        ReadingBackground.PAPER -> ColorFilter.tint(
                            palette.background.copy(alpha = 0.25f + settings.paperIntensity * 0.35f),
                            BlendMode.Multiply,
                        )
                        ReadingBackground.WHITE -> null
                    }
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Page PDF ${pageIndex + 1}",
                        contentScale = ContentScale.Fit,
                        colorFilter = colorFilter,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offset.x
                                translationY = offset.y
                            },
                    )
                } else if (renderer == null) {
                    Text(
                        text = "Rendu PDF indisponible",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.mutedText,
                    )
                } else {
                    CircularProgressIndicator(
                        strokeCap = StrokeCap.Round,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                // Paper sepia tint layer when in Paper mode
                if (settings.background == ReadingBackground.PAPER) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Transparent)
                    )
                }
            }
        }
    }
}
