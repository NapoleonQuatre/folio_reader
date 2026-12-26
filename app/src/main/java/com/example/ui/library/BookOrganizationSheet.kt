package com.example.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.BookEntity
import com.example.data.model.BookStatus
import com.example.data.model.SuggestedGenres

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BookOrganizationSheet(
    book: BookEntity,
    allExistingTags: List<String>,
    onDismiss: () -> Unit,
    onSave: (status: BookStatus, genre: String, tags: List<String>) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var status by remember(book) { mutableStateOf(BookStatus.fromString(book.status)) }
    var genre by remember(book) { mutableStateOf(book.genre) }
    val selectedTags = remember(book) {
        mutableStateListOf<String>().apply { addAll(book.tagsList()) }
    }
    var newTagDraft by remember { mutableStateOf("") }

    val combinedTags = remember(allExistingTags, selectedTags.toList()) {
        (allExistingTags + selectedTags).distinct().sortedBy { it.lowercase() }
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
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Classer & étiquettes",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = book.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Reading status selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Statut de lecture",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    BookStatus.entries.forEachIndexed { idx, option ->
                        SegmentedButton(
                            selected = status == option,
                            onClick = { status = option },
                            shape = SegmentedButtonDefaults.itemShape(idx, BookStatus.entries.size),
                            modifier = Modifier.testTag("org_status_${option.name.lowercase()}"),
                        ) {
                            Text(option.label, maxLines = 1)
                        }
                    }
                }
            }

            // Genre picker + custom genre input
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Genre",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = genre,
                    onValueChange = { genre = it },
                    placeholder = { Text("Ex. : Roman, Essai, Science-fiction…") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    trailingIcon = {
                        if (genre.isNotEmpty()) {
                            IconButton(onClick = { genre = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Effacer")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SuggestedGenres.forEach { preset ->
                        val active = genre.equals(preset, ignoreCase = true)
                        FilterChip(
                            selected = active,
                            onClick = { genre = if (active) "" else preset },
                            label = { Text(preset) },
                            shape = RoundedCornerShape(12.dp),
                        )
                    }
                }
            }

            // Collections / custom tags
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Collections & étiquettes",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newTagDraft,
                        onValueChange = { newTagDraft = it },
                        placeholder = { Text("Nouvelle étiquette ou collection…") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("org_new_tag_input"),
                    )
                    IconButton(
                        onClick = {
                            val trimmed = newTagDraft.trim().replace(",", "")
                            if (trimmed.isNotEmpty() && selectedTags.none { it.equals(trimmed, true) }) {
                                selectedTags.add(trimmed)
                            }
                            newTagDraft = ""
                        },
                        modifier = Modifier.testTag("org_add_tag_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Ajouter l'étiquette",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                if (combinedTags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        combinedTags.forEach { tag ->
                            val isSelected = selectedTags.any { it.equals(tag, ignoreCase = true) }
                            InputChip(
                                selected = isSelected,
                                onClick = {
                                    if (isSelected) {
                                        selectedTags.removeAll { it.equals(tag, ignoreCase = true) }
                                    } else {
                                        selectedTags.add(tag)
                                    }
                                },
                                label = { Text(tag) },
                                leadingIcon = if (isSelected) {
                                    {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                } else null,
                                shape = RoundedCornerShape(12.dp),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                ).let {
                                    androidx.compose.material3.InputChipDefaults.inputChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    )
                                },
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        // Also capture any unsaved tag sitting in the input box
                        val trailing = newTagDraft.trim().replace(",", "")
                        val finalTags = if (trailing.isNotEmpty() && selectedTags.none { it.equals(trailing, true) }) {
                            selectedTags + trailing
                        } else selectedTags.toList()
                        onSave(status, genre, finalTags)
                    },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.testTag("org_save_button"),
                ) {
                    Text(stringResource(R.string.save))
                }
            }
        }
    }
}
