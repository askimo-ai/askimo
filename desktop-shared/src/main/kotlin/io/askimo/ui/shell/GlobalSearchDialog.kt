/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.askimo.core.db.DatabaseManager
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.search.DateFilter
import io.askimo.core.search.SearchResult
import io.askimo.core.search.SessionSearchService
import io.askimo.core.search.SortBy
import io.askimo.ui.common.components.clickableCard
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.onImeAwarePreviewKeyEvent
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.focusRequesterAutoFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.time.toJavaInstant

private val log = currentFileLogger()

/**
 * Global Search Dialog for searching across all chat sessions
 *
 * @param onDismiss Called when the dialog is dismissed
 * @param onNavigateToMessage Called when user clicks on a search result (sessionId, messageId)
 */
@Composable
fun globalSearchDialog(
    onDismiss: () -> Unit,
    onNavigateToMessage: (sessionId: String, messageId: String) -> Unit = { _, _ -> },
) {
    var searchQueryValue by remember { mutableStateOf(TextFieldValue()) }
    val searchQuery = searchQueryValue.text
    var isDateFilterExpanded by remember { mutableStateOf(false) }
    var isSortByExpanded by remember { mutableStateOf(false) }

    val allTime = stringResource("global.search.date.all.time")
    val today = stringResource("global.search.date.today")
    val last7Days = stringResource("global.search.date.last.7.days")
    val last30Days = stringResource("global.search.date.last.30.days")
    val last3Months = stringResource("global.search.date.last.3.months")
    val lastYear = stringResource("global.search.date.last.year")

    val relevance = stringResource("global.search.sort.relevance")
    val dateNewest = stringResource("global.search.sort.date.newest")
    val dateOldest = stringResource("global.search.sort.date.oldest")

    var selectedDateFilter by remember { mutableStateOf(allTime) }
    var selectedSortBy by remember { mutableStateOf(dateNewest) }

    var searchResults by remember { mutableStateOf<List<SearchResult>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var hasSearched by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }

    val searchService = remember {
        val dbManager = DatabaseManager.getInstance()
        SessionSearchService(
            sessionRepository = dbManager.getChatSessionRepository(),
            messageRepository = dbManager.getChatMessageRepository(),
        )
    }

    val dateFilterOptions = listOf(allTime, today, last7Days, last30Days, last3Months, lastYear)
    val sortByOptions = listOf(relevance, dateNewest, dateOldest)

    fun mapDateFilter(uiString: String): DateFilter = when (uiString) {
        today -> DateFilter.TODAY
        last7Days -> DateFilter.LAST_7_DAYS
        last30Days -> DateFilter.LAST_30_DAYS
        last3Months -> DateFilter.LAST_3_MONTHS
        lastYear -> DateFilter.LAST_YEAR
        else -> DateFilter.ALL_TIME
    }

    fun mapSortBy(uiString: String): SortBy = when (uiString) {
        dateNewest -> SortBy.DATE_DESC
        dateOldest -> SortBy.DATE_ASC
        else -> SortBy.RELEVANCE
    }

    fun performSearch() {
        if (searchQuery.isBlank()) return
        isSearching = true
        hasSearched = true
        scope.launch {
            try {
                val results = withContext(Dispatchers.IO) {
                    searchService.searchSessions(
                        query = searchQuery,
                        dateFilter = mapDateFilter(selectedDateFilter),
                        projectId = null,
                        sortBy = mapSortBy(selectedSortBy),
                        limit = 100,
                    )
                }
                searchResults = results
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Session search failed", e)
                searchResults = emptyList()
            } finally {
                isSearching = false
            }
        }
    }

    AppComponents.scaffoldDialogLazyColumn(
        onDismissRequest = onDismiss,
        onCloseRequest = onDismiss,
        width = 800.dp,
        maxHeightFraction = 0.85f,
        title = {
            Text(
                text = stringResource("global.search.title"),
            )
        },
        stickyHeader = {
            // Search Query Input
            OutlinedTextField(
                value = searchQueryValue,
                onValueChange = { searchQueryValue = it },
                label = { Text(stringResource("global.search.query")) },
                placeholder = { Text(stringResource("global.search.query.placeholder")) },
                leadingIcon = { Icon(imageVector = Icons.Default.Search, contentDescription = null) },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequesterAutoFocus(focusRequester)
                    .onImeAwarePreviewKeyEvent(searchQueryValue.composition) { keyEvent ->
                        val isEnter = keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Enter
                        if (isEnter && searchQuery.isNotBlank() && !isSearching) {
                            performSearch()
                            true
                        } else {
                            false
                        }
                    },
                singleLine = true,
                colors = AppColors.outlinedTextFieldColors(),
            )

            // Filters Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
            ) {
                // Date Filter
                filterDropdown(
                    modifier = Modifier.weight(1f),
                    label = stringResource("global.search.filter.date"),
                    selectedOption = selectedDateFilter,
                    options = dateFilterOptions,
                    expanded = isDateFilterExpanded,
                    onExpandedChange = { isDateFilterExpanded = it },
                    onOptionSelected = { selectedDateFilter = it },
                )

                // Sort By
                filterDropdown(
                    modifier = Modifier.weight(1f),
                    label = stringResource("global.search.sort.by"),
                    selectedOption = selectedSortBy,
                    options = sortByOptions,
                    expanded = isSortByExpanded,
                    onExpandedChange = { isSortByExpanded = it },
                    onOptionSelected = { selectedSortBy = it },
                )
            }
        },
        content = {
            when {
                isSearching -> item {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(200.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            AppComponents.loadingSpinner(
                                trackColor = AppColors.surfaceColor(AppColors.Elevation.RECESSED),
                            )
                            Spacer(modifier = Modifier.height(Spacing.large))
                            Text(
                                text = stringResource("global.search.searching"),
                                style = AppTextStyles.bodySecondary,
                            )
                        }
                    }
                }

                hasSearched && searchResults.isEmpty() -> item {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(200.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = AppColors.tertiaryIconColor(),
                            )
                            Spacer(modifier = Modifier.height(Spacing.large))
                            Text(
                                text = stringResource("global.search.no.results"),
                                style = AppTextStyles.sectionTitle,
                            )
                            Spacer(modifier = Modifier.height(Spacing.small))
                            Text(
                                text = stringResource("global.search.no.results.hint"),
                                style = AppTextStyles.bodySecondary,
                            )
                        }
                    }
                }

                searchResults.isNotEmpty() -> {
                    item {
                        Text(
                            text = if (searchResults.size == 1) {
                                stringResource("global.search.results.count", searchResults.size)
                            } else {
                                stringResource("global.search.results.count.plural", searchResults.size)
                            },
                            style = AppTextStyles.bodySecondary,
                        )
                    }
                    items(searchResults) { result ->
                        searchResultItem(
                            result = result,
                            searchQuery = searchQuery,
                            onClick = { onNavigateToMessage(result.sessionId, result.messageId) },
                        )
                    }
                }

                else -> item {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(200.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = AppColors.tertiaryIconColor(),
                            )
                            Spacer(modifier = Modifier.height(Spacing.large))
                            Text(
                                text = stringResource("global.search.initial.message"),
                                style = AppTextStyles.bodySecondary,
                            )
                        }
                    }
                }
            }
        },
        actions = {
            secondaryButton(onClick = onDismiss) {
                Text(stringResource("dialog.cancel"))
            }
            Spacer(Modifier.width(Spacing.small))
            primaryButton(
                onClick = { performSearch() },
                enabled = searchQuery.isNotBlank() && !isSearching,
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    modifier = Modifier.padding(end = Spacing.small),
                )
                Text(stringResource("global.search.button"))
            }
        },
    )
}

/**
 * A labeled, card-styled dropdown trigger used for the date-filter and sort-by selectors.
 * Shows [label] above a clickable [selectedOption] pill that opens a themed dropdown menu
 * listing [options]; selecting one calls [onOptionSelected] and closes the menu.
 */
@Composable
private fun filterDropdown(
    label: String,
    selectedOption: String,
    options: List<String>,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onOptionSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        Text(
            text = label,
            style = AppTextStyles.fieldLabel,
        )
        Box {
            Card(
                onClick = { onExpandedChange(true) },
                modifier = Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(Spacing.medium),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = selectedOption,
                        style = AppTextStyles.menuItem,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = Spacing.small),
                    )
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = null,
                        tint = AppTextStyles.primaryContent,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            AppComponents.dropdownMenu(
                expanded = expanded,
                onDismissRequest = { onExpandedChange(false) },
            ) {
                options.forEachIndexed { index, option ->
                    AppComponents.themedDropdownMenuItem(
                        text = { Text(option) },
                        onClick = {
                            onOptionSelected(option)
                            onExpandedChange(false)
                        },
                        isSelected = option == selectedOption,
                        showDivider = index < options.lastIndex,
                    )
                }
            }
        }
    }
}

@Composable
private fun searchResultItem(
    result: SearchResult,
    searchQuery: String,
    onClick: () -> Unit,
) {
    val dateFormatter = remember { DateTimeFormatter.ofPattern("MMM dd, yyyy HH:mm") }
    val formattedDate = remember(result.messageTimestamp) {
        result.messageTimestamp
            .toJavaInstant()
            .atZone(ZoneId.systemDefault())
            .format(dateFormatter)
    }

    // Get message preview with context around the search term
    val messagePreview = remember(result.messageContent, searchQuery) {
        getMessagePreviewWithContext(result.messageContent, searchQuery, 200)
    }

    // Create highlighted text with search terms highlighted
    val highlightedText = remember(messagePreview, searchQuery) {
        highlightSearchTerms(messagePreview, searchQuery)
    }

    clickableCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = AppColors.surfaceColor(AppColors.Elevation.RAISED),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.large),
        ) {
            // Session title and timestamp
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = result.sessionTitle,
                    style = AppTextStyles.itemTitle,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.width(Spacing.small))
                Text(
                    text = formattedDate,
                    style = AppTextStyles.caption,
                )
            }

            Spacer(modifier = Modifier.height(Spacing.small))

            // Message preview with sender icon and highlighted search terms
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = if (result.isUserMessage) Icons.Default.Person else Icons.Default.SmartToy,
                    contentDescription = if (result.isUserMessage) "User" else "Assistant",
                    modifier = Modifier.size(16.dp),
                    tint = AppTextStyles.secondaryContent,
                )
                Spacer(modifier = Modifier.width(Spacing.small))
                Text(
                    text = highlightedText,
                    style = AppTextStyles.body,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Get a preview of the message content with context around the search term.
 * If the search term is found, shows text around it. Otherwise, shows the start of the message.
 */
private fun getMessagePreviewWithContext(content: String, searchQuery: String, maxLength: Int): String {
    if (content.length <= maxLength) {
        return content
    }

    // Find the search term (case-insensitive)
    val lowerContent = content.lowercase()
    val lowerQuery = searchQuery.lowercase()
    val queryIndex = lowerContent.indexOf(lowerQuery)

    return when {
        queryIndex == -1 -> {
            // Search term not found (shouldn't happen), show start
            content.take(maxLength) + "..."
        }

        queryIndex < 80 -> {
            // Search term near the start, show from beginning
            val endIndex = minOf(content.length, maxLength)
            content.take(endIndex) + if (content.length > maxLength) "..." else ""
        }

        else -> {
            // Search term in the middle/end, show context around it
            val contextBefore = 80
            val contextAfter = maxLength - contextBefore - searchQuery.length

            val startIndex = maxOf(0, queryIndex - contextBefore)
            val endIndex = minOf(content.length, queryIndex + searchQuery.length + contextAfter)

            val prefix = if (startIndex > 0) "..." else ""
            val suffix = if (endIndex < content.length) "..." else ""

            prefix + content.substring(startIndex, endIndex) + suffix
        }
    }
}

/**
 * Highlight all occurrences of the search term in the text with a yellow background.
 */
private fun highlightSearchTerms(text: String, searchQuery: String): AnnotatedString {
    if (searchQuery.isBlank()) {
        return AnnotatedString(text)
    }

    return buildAnnotatedString {
        val lowerText = text.lowercase()
        val lowerQuery = searchQuery.lowercase()
        var lastIndex = 0

        while (lastIndex < text.length) {
            val index = lowerText.indexOf(lowerQuery, lastIndex)
            if (index == -1) {
                // No more matches, append remaining text
                append(text.substring(lastIndex))
                break
            }

            // Append text before the match
            append(text.substring(lastIndex, index))

            // Append the match with highlighting
            withStyle(
                SpanStyle(
                    background = Color(0xFFFFEB3B), // Yellow highlight
                    fontWeight = FontWeight.Bold,
                    color = Color.Black, // Ensure text is readable on yellow
                ),
            ) {
                append(text.substring(index, index + searchQuery.length))
            }

            lastIndex = index + searchQuery.length
        }
    }
}
