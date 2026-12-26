package com.example.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.HighlightColor
import com.example.data.model.ReaderSettings
import com.example.data.model.ReadingBackground
import com.example.ui.components.PaperGrainOverlay
import com.example.ui.components.ReaderPalette
import kotlin.math.abs

private enum class ActiveHandle { NONE, START, END }

/**
 * Character-exact interactive text selection sheet.
 * Supports:
 * - Direct touch-drag on rendered text with visible Material 3 teardrop selection handles.
 * - Tap on any character to snap the nearest handle directly to it.
 * - Fine -1 / +1 character & word adjustment steppers with full 48.dp touch targets.
 * - Live highlight preview in the reader's font & paper texture.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrecisionTextSelectorSheet(
    selection: PendingHighlightSelection,
    settings: ReaderSettings,
    palette: ReaderPalette,
    onDismiss: () -> Unit,
    onSave: (color: HighlightColor, startOffset: Int, endOffset: Int, quote: String, note: String) -> Unit,
    onDeleteExisting: (Long) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboardManager = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    val fullText = selection.fullBlockText
    val textLen = fullText.length.coerceAtLeast(1)

    var startOffset by remember(selection) {
        val initial = selection.existingAnnotation?.startOffset
            ?: selection.initialStartOffset
            ?: 0
        mutableIntStateOf(initial.coerceIn(0, textLen - 1))
    }
    var endOffset by remember(selection) {
        val initial = selection.existingAnnotation?.endOffset
            ?: selection.initialEndOffset
            ?: fullText.length
        mutableIntStateOf(initial.coerceIn((startOffset + 1).coerceAtMost(textLen), textLen))
    }
    var selectedColor by remember(selection) {
        mutableStateOf(
            selection.existingAnnotation?.let { HighlightColor.fromKey(it.colorKey) }
                ?: HighlightColor.SUN
        )
    }
    var showNoteEditor by remember(selection) {
        mutableStateOf(selection.existingAnnotation?.note?.isNotBlank() == true)
    }
    var noteText by remember(selection) {
        mutableStateOf(selection.existingAnnotation?.note.orEmpty())
    }
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

    val selectedQuote = fullText.substring(
        startOffset.coerceIn(0, fullText.length),
        endOffset.coerceIn(startOffset.coerceIn(0, fullText.length), fullText.length),
    )

    fun setStartSafe(newStart: Int, triggerHaptic: Boolean = true) {
        val clamped = newStart.coerceIn(0, (endOffset - 1).coerceAtLeast(0))
        if (clamped != startOffset) {
            startOffset = clamped
            if (triggerHaptic) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    fun setEndSafe(newEnd: Int, triggerHaptic: Boolean = true) {
        val clamped = newEnd.coerceIn((startOffset + 1).coerceAtMost(textLen), textLen)
        if (clamped != endOffset) {
            endOffset = clamped
            if (triggerHaptic) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    fun moveWordStart(delta: Int) {
        if (delta < 0) {
            var i = (startOffset - 1).coerceAtLeast(0)
            while (i > 0 && fullText[i].isWhitespace()) i--
            while (i > 0 && !fullText[i - 1].isWhitespace()) i--
            setStartSafe(i)
        } else {
            var i = startOffset
            while (i < endOffset - 1 && !fullText[i].isWhitespace()) i++
            while (i < endOffset - 1 && fullText[i].isWhitespace()) i++
            setStartSafe(i)
        }
    }

    fun moveWordEnd(delta: Int) {
        if (delta < 0) {
            var i = (endOffset - 1).coerceAtLeast(startOffset + 1)
            while (i > startOffset + 1 && fullText[i - 1].isWhitespace()) i--
            while (i > startOffset + 1 && !fullText[i - 1].isWhitespace()) i--
            setEndSafe(i)
        } else {
            var i = endOffset
            while (i < textLen && fullText[i].isWhitespace()) i++
            while (i < textLen && !fullText[i].isWhitespace()) i++
            setEndSafe(i)
        }
    }

    val previewAnnotated = remember(fullText, startOffset, endOffset, selectedColor, palette.isDark) {
        val safeStart = startOffset.coerceIn(0, fullText.length)
        val safeEnd = endOffset.coerceIn(safeStart, fullText.length)
        buildAnnotatedString {
            append(fullText)
            if (safeEnd > safeStart) {
                addStyle(
                    SpanStyle(
                        background = if (palette.isDark) {
                            selectedColor.color.copy(alpha = 0.44f)
                        } else {
                            selectedColor.color.copy(alpha = 0.85f)
                        },
                        color = if (palette.isDark) Color(0xFFFFFDF9) else Color(0xFF1A1612),
                    ),
                    safeStart,
                    safeEnd,
                )
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = if (selection.existingAnnotation != null) "Ajuster la sélection" else "Sélection précise",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Glissez les repères ou utilisez ±1 car. · ${selectedQuote.length} car.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.close),
                    )
                }
            }

            // Interactive character-exact text surface
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = palette.background,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                val handleColor = MaterialTheme.colorScheme.primary
                val textPaddingDp = 18.dp
                val textBottomPaddingDp = 28.dp

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 300.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (settings.background == ReadingBackground.PAPER) {
                        PaperGrainOverlay(
                            intensity = settings.paperIntensity,
                            modifier = Modifier.matchParentSize(),
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = textPaddingDp,
                                end = textPaddingDp,
                                top = textPaddingDp,
                                bottom = textBottomPaddingDp,
                            )
                            .pointerInput(fullText) {
                                detectTapGestures { pos ->
                                    val lr = layoutResult ?: return@detectTapGestures
                                    val charIdx = lr.getOffsetForPosition(pos).coerceIn(0, textLen)
                                    val distStart = abs(charIdx - startOffset)
                                    val distEnd = abs(charIdx - endOffset)
                                    if (distStart <= distEnd) {
                                        setStartSafe(charIdx)
                                    } else {
                                        setEndSafe(charIdx)
                                    }
                                }
                            }
                            .pointerInput(fullText) {
                                var activeHandle = ActiveHandle.NONE
                                detectDragGestures(
                                    onDragStart = { pos ->
                                        val lr = layoutResult ?: return@detectDragGestures
                                        val startRect = lr.getCursorRect(startOffset.coerceIn(0, fullText.length))
                                        val endRect = lr.getCursorRect(endOffset.coerceIn(0, fullText.length))
                                        val startHandleCenter = Offset(startRect.left, startRect.bottom + 14f)
                                        val endHandleCenter = Offset(endRect.left, endRect.bottom + 14f)
                                        val dStart = (pos - startHandleCenter).getDistance()
                                        val dEnd = (pos - endHandleCenter).getDistance()
                                        activeHandle = if (dStart <= dEnd) ActiveHandle.START else ActiveHandle.END
                                    },
                                    onDragEnd = { activeHandle = ActiveHandle.NONE },
                                    onDragCancel = { activeHandle = ActiveHandle.NONE },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val lr = layoutResult ?: return@detectDragGestures
                                        // Slight upward offset so finger doesn't occlude the line being dragged
                                        val adjustedPos = Offset(change.position.x, (change.position.y - 18f).coerceAtLeast(0f))
                                        val charIdx = lr.getOffsetForPosition(adjustedPos).coerceIn(0, textLen)
                                        when (activeHandle) {
                                            ActiveHandle.START -> {
                                                if (charIdx >= endOffset) {
                                                    setEndSafe((charIdx + 1).coerceAtMost(textLen))
                                                }
                                                setStartSafe(charIdx.coerceAtMost(endOffset - 1))
                                            }
                                            ActiveHandle.END -> {
                                                if (charIdx <= startOffset) {
                                                    setStartSafe((charIdx - 1).coerceAtLeast(0))
                                                }
                                                setEndSafe(charIdx.coerceAtLeast(startOffset + 1))
                                            }
                                            ActiveHandle.NONE -> Unit
                                        }
                                    },
                                )
                            },
                    ) {
                        Text(
                            text = previewAnnotated,
                            fontFamily = settings.font.toFontFamily(),
                            fontSize = settings.fontSizeSp.coerceIn(15f, 20f).sp,
                            lineHeight = (settings.fontSizeSp.coerceIn(15f, 20f) * 1.62f).sp,
                            color = palette.text,
                            onTextLayout = { layoutResult = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("precision_selector_text"),
                        )

                        // Render crisp start & end teardrop handles + carets
                        Canvas(modifier = Modifier.matchParentSize()) {
                            val lr = layoutResult ?: return@Canvas
                            val startRect: Rect = lr.getCursorRect(startOffset.coerceIn(0, fullText.length))
                            val endRect: Rect = lr.getCursorRect(endOffset.coerceIn(0, fullText.length))
                            val r = 7.dp.toPx()

                            // Start caret
                            drawLine(
                                color = handleColor,
                                start = Offset(startRect.left, startRect.top),
                                end = Offset(startRect.left, startRect.bottom),
                                strokeWidth = 2.2.dp.toPx(),
                            )
                            // Start teardrop pointing top-right to start caret
                            val startDrop = Path().apply {
                                moveTo(startRect.left, startRect.bottom)
                                lineTo(startRect.left, startRect.bottom + r)
                                arcTo(
                                    rect = Rect(
                                        left = startRect.left - r * 2f,
                                        top = startRect.bottom,
                                        right = startRect.left,
                                        bottom = startRect.bottom + r * 2f,
                                    ),
                                    startAngleDegrees = 0f,
                                    sweepAngleDegrees = 270f,
                                    forceMoveTo = false,
                                )
                                close()
                            }
                            drawPath(startDrop, color = handleColor)

                            // End caret
                            drawLine(
                                color = handleColor,
                                start = Offset(endRect.left, endRect.top),
                                end = Offset(endRect.left, endRect.bottom),
                                strokeWidth = 2.2.dp.toPx(),
                            )
                            // End teardrop pointing top-left to end caret
                            val endDrop = Path().apply {
                                moveTo(endRect.left, endRect.bottom)
                                lineTo(endRect.left, endRect.bottom + r)
                                arcTo(
                                    rect = Rect(
                                        left = endRect.left,
                                        top = endRect.bottom,
                                        right = endRect.left + r * 2f,
                                        bottom = endRect.bottom + r * 2f,
                                    ),
                                    startAngleDegrees = 180f,
                                    sweepAngleDegrees = -270f,
                                    forceMoveTo = false,
                                )
                                close()
                            }
                            drawPath(endDrop, color = handleColor)
                        }
                    }
                }
            }

            // Character-by-character fine-adjustment steppers (Start & End)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FineBoundStepper(
                    label = "Début ($startOffset)",
                    onMinusChar = { setStartSafe(startOffset - 1) },
                    onPlusChar = { setStartSafe(startOffset + 1) },
                    onMinusWord = { moveWordStart(-1) },
                    onPlusWord = { moveWordStart(1) },
                    testPrefix = "start",
                    modifier = Modifier.weight(1f),
                )
                FineBoundStepper(
                    label = "Fin ($endOffset)",
                    onMinusChar = { setEndSafe(endOffset - 1) },
                    onPlusChar = { setEndSafe(endOffset + 1) },
                    onMinusWord = { moveWordEnd(-1) },
                    onPlusWord = { moveWordEnd(1) },
                    testPrefix = "end",
                    modifier = Modifier.weight(1f),
                )
            }

            // Live extracted quote snippet chip
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "« $selectedQuote »",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                )
            }

            // Color swatches & actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    HighlightColor.entries.forEach { swatch ->
                        val isSelected = swatch == selectedColor
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(swatch.color)
                                .clickable { selectedColor = swatch }
                                .testTag("highlight_color_${swatch.name.lowercase()}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF1E1A16))
                                )
                            }
                        }
                    }
                }

                Row {
                    IconButton(
                        onClick = { showNoteEditor = !showNoteEditor },
                        modifier = Modifier.testTag("highlight_note_toggle"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.EditNote,
                            contentDescription = stringResource(R.string.note),
                            tint = if (showNoteEditor) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    IconButton(
                        onClick = {
                            clipboardManager.setText(AnnotatedString(selectedQuote))
                            onDismiss()
                        },
                        modifier = Modifier.testTag("highlight_copy_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(R.string.copy),
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    selection.existingAnnotation?.let { existing ->
                        IconButton(
                            onClick = { onDeleteExisting(existing.id) },
                            modifier = Modifier.testTag("highlight_delete_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = stringResource(R.string.delete),
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = showNoteEditor) {
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text("Note courte (optionnelle)") },
                    maxLines = 4,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("highlight_note_input"),
                )
            }

            // Primary Save row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        onSave(selectedColor, startOffset, endOffset, selectedQuote, noteText)
                    },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.testTag("highlight_save_button"),
                ) {
                    Text(if (selection.existingAnnotation != null) "Mettre à jour" else "Surligner")
                }
            }
        }
    }
}

@Composable
private fun FineBoundStepper(
    label: String,
    onMinusChar: () -> Unit,
    onPlusChar: () -> Unit,
    onMinusWord: () -> Unit,
    onPlusWord: () -> Unit,
    testPrefix: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
                modifier = Modifier.fillMaxWidth(),
            ) {
                IconButton(
                    onClick = onMinusChar,
                    modifier = Modifier.testTag("${testPrefix}_minus_char"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Remove,
                        contentDescription = "Reculer d'un caractère",
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = "1 car.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(
                    onClick = onPlusChar,
                    modifier = Modifier.testTag("${testPrefix}_plus_char"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Avancer d'un caractère",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(
                    onClick = onMinusWord,
                    modifier = Modifier.testTag("${testPrefix}_minus_word"),
                ) {
                    Text("‹ mot", fontSize = 11.sp)
                }
                TextButton(
                    onClick = onPlusWord,
                    modifier = Modifier.testTag("${testPrefix}_plus_word"),
                ) {
                    Text("mot ›", fontSize = 11.sp)
                }
            }
        }
    }
}
