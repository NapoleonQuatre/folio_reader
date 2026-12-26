package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.FolioDatabase
import com.example.data.local.SettingsStore
import com.example.data.repository.LibraryRepository
import com.example.ui.library.LibraryEvent
import com.example.ui.library.LibraryScreen
import com.example.ui.library.LibraryViewModel
import com.example.ui.reader.ReaderScreen
import com.example.ui.reader.ReaderViewModel
import com.example.ui.theme.FolioTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    private val incomingUriFlow = MutableStateFlow<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        consumeIncomingIntent(intent)

        val database = FolioDatabase.getInstance(applicationContext)
        val repository = LibraryRepository(
            context = applicationContext,
            bookDao = database.bookDao(),
            bookmarkDao = database.bookmarkDao(),
            annotationDao = database.annotationDao(),
            readingSessionDao = database.readingSessionDao(),
            watchedFolderDao = database.watchedFolderDao(),
        )
        val settingsStore = SettingsStore(applicationContext)

        setContent {
            FolioTheme {
                var activeBookId by rememberSaveable { mutableStateOf<String?>(null) }
                val libraryViewModel: LibraryViewModel = viewModel(
                    factory = remember(repository) { LibraryViewModel.Factory(repository) }
                )

                val pendingUri by incomingUriFlow.collectAsStateWithLifecycle()

                // Import & open any EPUB/PDF launched from external apps (Drive, Files, Mail, Share sheet)
                LaunchedEffect(pendingUri) {
                    val uri = pendingUri ?: return@LaunchedEffect
                    incomingUriFlow.value = null
                    activeBookId = null
                    libraryViewModel.importBook(uri)
                }

                // Also listen for OpenBook events when Folio is launched straight into a file
                LaunchedEffect(libraryViewModel) {
                    libraryViewModel.events.collect { event ->
                        if (event is LibraryEvent.OpenBook) {
                            activeBookId = event.bookId
                        }
                    }
                }

                AnimatedContent(
                    targetState = activeBookId,
                    transitionSpec = {
                        if (targetState != null) {
                            (fadeIn() + slideInHorizontally { it / 8 }) togetherWith
                                (fadeOut() + slideOutHorizontally { -it / 12 })
                        } else {
                            (fadeIn() + slideInHorizontally { -it / 12 }) togetherWith
                                (fadeOut() + slideOutHorizontally { it / 8 })
                        }
                    },
                    label = "folio_screen_transition",
                ) { bookId ->
                    if (bookId == null) {
                        LibraryScreen(
                            viewModel = libraryViewModel,
                            onOpenBook = { id -> activeBookId = id },
                        )
                    } else {
                        val readerViewModel: ReaderViewModel = viewModel(
                            key = "reader_$bookId",
                            factory = remember(bookId, repository, settingsStore) {
                                ReaderViewModel.Factory(bookId, repository, settingsStore)
                            },
                        )
                        ReaderScreen(
                            viewModel = readerViewModel,
                            onBackToLibrary = { activeBookId = null },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeIncomingIntent(intent)
    }

    private fun consumeIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val extractedUri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> {
                intent.data ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }
            Intent.ACTION_SEND -> {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }
            else -> null
        }

        if (extractedUri != null) {
            incomingUriFlow.value = extractedUri
            // Clear consumed intent data so screen rotation never re-imports the same file
            intent.action = Intent.ACTION_MAIN
            intent.data = null
            intent.clipData = null
        }
    }
}
