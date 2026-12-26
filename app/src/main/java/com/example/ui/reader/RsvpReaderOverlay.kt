package com.example.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.ChapterContent
import com.example.data.model.ReaderSettings
import com.example.data.model.ReadingBackground
import com.example.data.model.TextBlockType
import com.example.ui.components.BlueLightOverlay
import com.example.ui.components.PaperGrainOverlay
import com.example.ui.components.ReaderPalette
import kotlinx.coroutines.delay
import kotlin.math.ceil
import kotlin.math.roundToInt

private data class RsvpWord(
    val text: String,
    val blockIndex: Int,
)

/** Computes the Optimal Recognition Point index for rapid reading focal alignment. */
private fun orpIndex(word: String): Int {
    val cleanLen = word.trim { !it.isLetterOrDigit() }.length
    return when {
        cleanLen <= 1 -> 0
        cleanLen <= 5 -> 1
        cleanLen <= 9 -> 2
        cleanLen <= 13 -> 3
        else -> 4
    }.coerceAtMost((word.length - 1).coerceAtLeast(0))
}

private fun rsvpDelayMs(word: String, wpm: Int): Long {
    val baseMs = 60_000f / wpm.coerceIn(100, 900)
    val last = word.lastOrNull()
    val multiplier = when {
        last == '.' || last == '!' || last == '?' || last == '…' -> 2.15f
        last == ':' || last == ';' || last == '—' -> 1.65f
        last == ',' -> 1.35f
        word.length >= 11 -> 1.25f
        else -> 1.0f
    }
    return (baseMs * multiplier).toLong().coerceAtLeast(45L)
}

@Composable
fun RsvpReaderOverlay(
    chapter: ChapterContent,
    initialBlockIndex: Int,
    settings: ReaderSettings,
    palette: ReaderPalette,
    onWpmChange: (Int) -> Unit,
    onClose: (syncedBlockIndex: Int) -> Unit,
) {
    val words = remember(chapter) {
        buildList {
            chapter.blocks.filter { it.type != TextBlockType.IMAGE }.forEach { block ->
                Regex("""\S+""").findAll(block.text).forEach { match ->
                    add(RsvpWord(match.value, block.index))
                }
            }
        }
    }

    val startIdx = remember(words, initialBlockIndex) {
        words.indexOfFirst { it.blockIndex >= initialBlockIndex }.coerceAtLeast(0)
    }

    var currentIndex by remember(chapter) { mutableIntStateOf(startIdx) }
    var isPlaying by remember { mutableStateOf(false) }

    val safeWpm = settings.rsvpWpm.coerceIn(100, 900)
    val activeWord = words.getOrNull(currentIndex)?.text.orEmpty()

    LaunchedEffect(isPlaying, currentIndex, safeWpm, words.size) {
        if (isPlaying && currentIndex < words.lastIndex) {
            delay(rsvpDelayMs(activeWord, safeWpm))
            currentIndex = (currentIndex + 1).coerceAtMost(words.lastIndex)
        } else if (isPlaying && currentIndex >= words.lastIndex) {
            isPlaying = false
        }
    }

    val progress = if (words.size <= 1) 1f else currentIndex.toFloat() / words.lastIndex.toFloat()
    val wordsLeft = (words.size - 1 - currentIndex).coerceAtLeast(0)
    val minutesLeft = ceil(wordsLeft.toDouble() / safeWpm.toDouble()).toInt()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background),
    ) {
        if (settings.background == ReadingBackground.PAPER) {
            PaperGrainOverlay(
                intensity = settings.paperIntensity,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "LECTURE RAPIDE · RSVP",
                        style = MaterialTheme.typography.labelSmall.copy(
                            letterSpacing = 1.4.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = chapter.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = {
                        val targetBlock = words.getOrNull(currentIndex)?.blockIndex ?: initialBlockIndex
                        onClose(targetBlock)
                    },
                    modifier = Modifier.testTag("rsvp_close_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Quitter le mode RSVP",
                        tint = palette.text,
                    )
                }
            }

            // Center focal stage with fixed ORP alignment reticle
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Upper reticle line + pointer
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(palette.text.copy(alpha = 0.14f))
                )
                Box(
                    modifier = Modifier
                        .width(2.5.dp)
                        .height(14.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                )

                // Word rendered with focal character pinned strictly at horizontal center
                val focal = orpIndex(activeWord)
                val prefix = if (activeWord.isNotEmpty()) activeWord.substring(0, focal) else ""
                val centerChar = if (activeWord.isNotEmpty()) activeWord[focal].toString() else ""
                val suffix = if (focal + 1 < activeWord.length) activeWord.substring(focal + 1) else ""

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(72.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = prefix,
                        fontFamily = settings.font.toFontFamily(),
                        fontSize = 38.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.text,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = centerChar,
                        fontFamily = settings.font.toFontFamily(),
                        fontSize = 38.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                    Text(
                        text = suffix,
                        fontFamily = settings.font.toFontFamily(),
                        fontSize = 38.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.text,
                        textAlign = TextAlign.Start,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                }

                Box(
                    modifier = Modifier
                        .width(2.5.dp)
                        .height(14.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(palette.text.copy(alpha = 0.14f))
                )

                Text(
                    text = if (words.isEmpty()) {
                        "Aucun mot dans ce chapitre"
                    } else {
                        "Mot ${currentIndex + 1} / ${words.size} · ~$minutesLeft min restante(s)"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.mutedText,
                )
            }

            // Bottom playback & WPM controls
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = palette.chromeBackground,
                tonalElevation = 6.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        strokeCap = StrokeCap.Round,
                        trackColor = palette.text.copy(alpha = 0.14f),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = {
                                isPlaying = false
                                currentIndex = 0
                            },
                            modifier = Modifier.testTag("rsvp_restart_button"),
                        ) {
                            Icon(Icons.Rounded.Replay, contentDescription = "Recommencer", tint = palette.text)
                        }
                        IconButton(
                            onClick = { currentIndex = (currentIndex - 10).coerceAtLeast(0) },
                            modifier = Modifier.testTag("rsvp_rewind_button"),
                        ) {
                            Icon(Icons.Rounded.FastRewind, contentDescription = "Reculer de 10 mots", tint = palette.text)
                        }
                        FilledIconButton(
                            onClick = { if (words.isNotEmpty()) isPlaying = !isPlaying },
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            modifier = Modifier
                                .size(60.dp)
                                .testTag("rsvp_play_pause_button"),
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Lecture",
                                modifier = Modifier.size(30.dp),
                            )
                        }
                        IconButton(
                            onClick = { currentIndex = (currentIndex + 10).coerceAtMost(words.lastIndex.coerceAtLeast(0)) },
                            modifier = Modifier.testTag("rsvp_forward_button"),
                        ) {
                            Icon(Icons.Rounded.FastForward, contentDescription = "Avancer de 10 mots", tint = palette.text)
                        }
                        Spacer(Modifier.width(48.dp))
                    }

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Vitesse",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.mutedText,
                            )
                            Text(
                                text = "$safeWpm mots/min",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Slider(
                            value = safeWpm.toFloat(),
                            onValueChange = { onWpmChange((it / 10f).roundToInt() * 10) },
                            valueRange = 100f..900f,
                            modifier = Modifier.testTag("rsvp_speed_slider"),
                        )
                    }
                }
            }
        }

        BlueLightOverlay(
            intensity = settings.blueLightFilter,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
