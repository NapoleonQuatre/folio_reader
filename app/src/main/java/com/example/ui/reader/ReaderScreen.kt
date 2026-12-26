package com.example.ui.reader

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.FootnoteRef
import com.example.data.model.ReadingBackground
import com.example.ui.components.BlueLightOverlay
import com.example.ui.components.PaperGrainOverlay
import com.example.ui.components.toReaderPalette
import kotlinx.coroutines.delay
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    onBackToLibrary: () -> Unit,
) {
    val contentState by viewModel.contentState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val pagination by viewModel.pagination.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val annotations by viewModel.annotations.collectAsStateWithLifecycle()
    val isBookmarked by viewModel.isCurrentPageBookmarked.collectAsStateWithLifecycle()
    val pendingSelection by viewModel.pendingSelection.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
    val isSearching by viewModel.isSearching.collectAsStateWithLifecycle()

    var barsVisible by remember { mutableStateOf(true) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showNavigationSheet by remember { mutableStateOf(false) }
    var showSearchSheet by remember { mutableStateOf(false) }
    var showRsvpOverlay by remember { mutableStateOf(false) }
    var activeFootnote by remember { mutableStateOf<FootnoteRef?>(null) }
    var activeZoomImage by remember { mutableStateOf<Pair<String, String>?>(null) }

    // Live gesture brightness override (-0.75 = ultra-dim below minimum .. 1.0 = max window brightness)
    var liveBrightness by remember { mutableStateOf<Float?>(null) }
    val effectiveBrightness = liveBrightness ?: settings.readerBrightness

    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember { mutableStateOf(true) }

    BackHandler {
        when {
            showRsvpOverlay -> showRsvpOverlay = false
            activeZoomImage != null -> activeZoomImage = null
            activeFootnote != null -> activeFootnote = null
            else -> onBackToLibrary()
        }
    }

    // Track active reading time only while screen is resumed & foregrounded
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isResumed = true
                Lifecycle.Event.ON_PAUSE -> {
                    isResumed = false
                    viewModel.flushReadingSession()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.flushReadingSession()
        }
    }

    LaunchedEffect(isResumed) {
        while (isResumed) {
            delay(5_000L)
            viewModel.tickReadingTime(5L)
        }
    }

    // Apply window brightness (and restore system brightness on exit)
    DisposableEffect(activity, effectiveBrightness) {
        activity?.window?.let { window ->
            val attrs = window.attributes
            attrs.screenBrightness = when {
                effectiveBrightness == null -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                effectiveBrightness < 0f -> 0.01f // Minimum hardware backlight; black veil dims further!
                else -> effectiveBrightness.coerceIn(0.01f, 1f)
            }
            window.attributes = attrs
        }
        onDispose { }
    }

    DisposableEffect(activity) {
        onDispose {
            activity?.window?.let { window ->
                val attrs = window.attributes
                attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = attrs
            }
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val palette = settings.toReaderPalette()
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()

    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collect { msg -> snackbarHostState.showSnackbar(msg) }
    }

    val bookTitle = when (val state = contentState) {
        is ReaderContentState.EpubReady -> state.book.title
        is ReaderContentState.PdfReady -> state.book.title
        else -> ""
    }
    val isPdf = contentState is ReaderContentState.PdfReady

    val statusBarTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background),
    ) {
        val widthDp = maxWidth.value.toInt()
        val heightDp = maxHeight.value.toInt()

        // Exact printable text area inside PaginatedEpubView (top 18dp, bottom 30dp, gap 14dp, footer 22dp)
        val contentWidthDp = (min(maxWidth.value, 700f) - 48f).coerceAtLeast(180f)
        val contentHeightDp = (maxHeight.value - statusBarTopDp.value - navBarBottomDp.value - 18f - 30f - 14f - 22f)
            .coerceAtLeast(220f)
        val contentWidthPx = with(density) { contentWidthDp.dp.roundToPx() }
        val contentHeightPx = with(density) { contentHeightDp.dp.roundToPx() }

        LaunchedEffect(widthDp, heightDp) {
            viewModel.onViewportMeasured(widthDp, heightDp)
        }

        val epubReady = contentState as? ReaderContentState.EpubReady
        val measureKey = remember(
            epubReady?.book?.id,
            epubReady?.chapters?.size,
            settings.font.name,
            settings.fontSizeSp.roundToInt(),
            contentWidthPx,
            contentHeightPx,
        ) {
            if (epubReady == null) "" else {
                "${epubReady.book.id}_${epubReady.chapters.size}_${settings.font.name}_${settings.fontSizeSp.roundToInt()}_${contentWidthPx}_${contentHeightPx}"
            }
        }

        LaunchedEffect(measureKey) {
            if (epubReady != null && measureKey.isNotEmpty() && contentWidthPx >= 180 && contentHeightPx >= 220) {
                val exactResult = EpubPaginator.paginate(
                    chapters = epubReady.chapters,
                    settings = settings,
                    textMeasurer = textMeasurer,
                    density = density,
                    contentWidthPx = contentWidthPx,
                    contentHeightPx = contentHeightPx,
                )
                viewModel.applyMeasuredPagination(exactResult, measureKey)
            }
        }

        if (settings.background == ReadingBackground.PAPER) {
            PaperGrainOverlay(
                intensity = settings.paperIntensity,
                modifier = Modifier.fillMaxSize(),
            )
        }

        when (val state = contentState) {
            is ReaderContentState.Loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        CircularProgressIndicator(strokeCap = StrokeCap.Round, color = MaterialTheme.colorScheme.primary)
                        Text("Ouverture du livre…", style = MaterialTheme.typography.bodyMedium, color = palette.mutedText)
                    }
                }
            }

            is ReaderContentState.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(56.dp),
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(state.message, style = MaterialTheme.typography.titleMedium, color = palette.text, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(24.dp))
                    Button(onClick = onBackToLibrary, shape = RoundedCornerShape(18.dp)) {
                        Text("Retour à la bibliothèque")
                    }
                }
            }

            is ReaderContentState.EpubReady -> {
                EpubReaderContent(
                    state = state,
                    settings = settings,
                    palette = palette,
                    annotations = annotations,
                    initialChapterIndex = state.book.currentChapterIndex,
                    initialBlockIndex = state.book.currentBlockIndex,
                    initialPageIndex = state.book.currentPageIndex,
                    jumpEvents = viewModel.jumpEvents,
                    onToggleBars = {
                        if (pendingSelection != null) {
                            viewModel.dismissHighlightSelection()
                        } else {
                            barsVisible = !barsVisible
                        }
                    },
                    onScrollPositionChanged = viewModel::onEpubScrollPositionChanged,
                    onPageChanged = viewModel::onEpubPageChanged,
                    onOpenFootnote = { activeFootnote = it },
                    onOpenImage = { path, caption -> activeZoomImage = path to caption },
                    onSelectPassage = viewModel::selectBlockForHighlight,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            is ReaderContentState.PdfReady -> {
                PdfReaderContent(
                    renderer = viewModel.getPdfRenderer(),
                    pageCount = state.pageCount,
                    settings = settings,
                    palette = palette,
                    initialPageIndex = state.book.currentPageIndex,
                    jumpEvents = viewModel.jumpEvents,
                    onToggleBars = { barsVisible = !barsVisible },
                    onPageChanged = viewModel::onPdfPageChanged,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // Adjustable blue-light filter
        BlueLightOverlay(
            intensity = settings.blueLightFilter,
            modifier = Modifier.fillMaxSize(),
        )

        // Smooth top toolbar
        AnimatedVisibility(
            visible = !showRsvpOverlay && barsVisible && (contentState is ReaderContentState.EpubReady || contentState is ReaderContentState.PdfReady),
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            ReaderTopBar(
                bookTitle = bookTitle,
                isBookmarked = isBookmarked,
                isPdf = isPdf,
                palette = palette,
                onBack = onBackToLibrary,
                onRsvpClick = { showRsvpOverlay = true },
                onSearchClick = { showSearchSheet = true },
                onToggleBookmark = viewModel::toggleBookmark,
                onAppearanceClick = { showSettingsSheet = true },
            )
        }

        // Smooth bottom progress bar
        AnimatedVisibility(
            visible = !showRsvpOverlay && barsVisible && pendingSelection == null && (contentState is ReaderContentState.EpubReady || contentState is ReaderContentState.PdfReady),
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            ReaderBottomBar(
                pagination = pagination,
                isPdf = isPdf,
                palette = palette,
                onScrubToFraction = viewModel::scrubToFraction,
                onOpenNavigation = { showNavigationSheet = true },
            )
        }

        // Full-screen RSVP speed-reading overlay
        if (showRsvpOverlay && epubReady != null) {
            val activeChapter = epubReady.chapters.getOrNull(pagination.currentChapterIndex)
                ?: epubReady.chapters.first()
            val startBlock = epubReady.pages.getOrNull(pagination.currentPage - 1)?.startBlockIndex ?: 0
            RsvpReaderOverlay(
                chapter = activeChapter,
                initialBlockIndex = startBlock,
                settings = settings,
                palette = palette,
                onWpmChange = viewModel::updateRsvpWpm,
                onClose = { syncedBlock ->
                    showRsvpOverlay = false
                    viewModel.jumpFromRsvp(syncedBlock)
                },
            )
        }

        // Ultra-dimming veil allowing brightness BELOW the Android system minimum
        val dimAlpha = if (effectiveBrightness != null && effectiveBrightness < 0f) {
            (-effectiveBrightness).coerceIn(0f, 0.78f)
        } else 0f
        if (dimAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = dimAlpha))
            )
        }

        // Left-edge vertical brightness gesture strip + HUD pill
        LeftEdgeBrightnessGesture(
            currentBrightness = effectiveBrightness,
            onBrightnessChange = { liveBrightness = it },
            onBrightnessCommit = { committed ->
                liveBrightness = committed
                viewModel.updateReaderBrightness(committed)
            },
        )

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = if (barsVisible) 140.dp else 24.dp),
        )
    }

    pendingSelection?.let { sel ->
        PrecisionTextSelectorSheet(
            selection = sel,
            settings = settings,
            palette = palette,
            onDismiss = viewModel::dismissHighlightSelection,
            onSave = viewModel::saveHighlight,
            onDeleteExisting = viewModel::deleteAnnotation,
        )
    }

    activeFootnote?.let { fn ->
        FootnotePopupDialog(
            footnote = fn,
            onDismiss = { activeFootnote = null },
        )
    }

    activeZoomImage?.let { (path, caption) ->
        FullScreenImageDialog(
            imagePath = path,
            caption = caption,
            onDismiss = { activeZoomImage = null },
        )
    }

    if (showSettingsSheet) {
        ReaderSettingsSheet(
            settings = settings,
            isPdf = isPdf,
            onDismiss = { showSettingsSheet = false },
            onFontChange = viewModel::updateFont,
            onFontSizeChange = viewModel::updateFontSize,
            onReadingModeChange = viewModel::updateReadingMode,
            onBackgroundChange = viewModel::updateBackground,
            onPaperIntensityChange = viewModel::updatePaperIntensity,
            onBlueLightChange = viewModel::updateBlueLightFilter,
        )
    }

    if (showNavigationSheet) {
        val epubState = contentState as? ReaderContentState.EpubReady
        val pdfState = contentState as? ReaderContentState.PdfReady
        BookNavigationSheet(
            tocEntries = epubState?.tocEntries.orEmpty(),
            pdfPageCount = pdfState?.pageCount,
            currentPdfPage = pagination.currentPage,
            bookmarks = bookmarks,
            annotations = annotations,
            onDismiss = { showNavigationSheet = false },
            onJumpToChapter = viewModel::jumpToChapter,
            onJumpToPdfPage = { pageIdx ->
                viewModel.scrubToFraction(
                    if ((pdfState?.pageCount ?: 1) <= 1) 0f
                    else pageIdx.toFloat() / (pdfState!!.pageCount - 1)
                )
            },
            onJumpToBookmark = viewModel::jumpToBookmark,
            onDeleteBookmark = viewModel::deleteBookmark,
            onJumpToAnnotation = viewModel::jumpToAnnotation,
            onUpdateAnnotation = viewModel::updateAnnotation,
            onDeleteAnnotation = viewModel::deleteAnnotation,
        )
    }

    if (showSearchSheet) {
        BookSearchSheet(
            query = searchQuery,
            results = searchResults,
            isSearching = isSearching,
            onQueryChange = viewModel::updateSearchQuery,
            onSelectResult = viewModel::jumpToSearchResult,
            onDismiss = { showSearchSheet = false },
        )
    }
}
