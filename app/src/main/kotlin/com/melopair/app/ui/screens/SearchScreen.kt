package com.melopair.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.melopair.app.cache.RecentSearchEntity
import com.melopair.app.innertube.InnerTubeAudioPlugin
import com.melopair.app.model.Track
import com.melopair.app.ui.MeloPairViewModel
import com.melopair.app.ui.components.FrostedCard
import com.melopair.app.ui.components.GlassTier
import com.melopair.app.ui.components.LiquidGlassSurface
import com.melopair.app.ui.components.TrackItemRow
import com.melopair.app.ui.components.formatTrackTitle
import com.melopair.app.ui.theme.BorderSubtle
import com.melopair.app.ui.theme.GlassCardBorder
import com.melopair.app.ui.theme.GlassCardFill
import com.melopair.app.ui.theme.TextMuted
import com.melopair.app.ui.theme.TextPrimary
import com.melopair.app.ui.theme.TextSecondary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    viewModel: MeloPairViewModel,
    modifier: Modifier = Modifier
) {
    val query by viewModel.searchQuery.collectAsState()
    // The text field is driven by local state so fast IME input can never be reordered
    // by the ViewModel round trip. Programmatic changes (suggestion tap, clear, history)
    // are pulled in from the flow below.
    var queryText by remember { mutableStateOf(query) }
    LaunchedEffect(query) {
        if (query != queryText) queryText = query
    }
    val suggestions by viewModel.searchSuggestions.collectAsState()
    val localHistoryMatches by viewModel.localHistoryMatches.collectAsState()
    val artistRefinementChips by viewModel.artistRefinementChips.collectAsState()
    val searchHistoryItems by viewModel.searchHistoryItems.collectAsState()
    val searchResults by viewModel.searchResults.collectAsState()
    val isSearching by viewModel.isSearching.collectAsState()
    val playerState by viewModel.playerUiState.collectAsState()
    val likedTracks by viewModel.likedTracks.collectAsState()
    val downloadedTracks by viewModel.downloadedTracks.collectAsState()

    val likedIds = remember(likedTracks) { likedTracks.map { it.effectiveId }.toSet() }
    val downloadedIds = remember(downloadedTracks) { downloadedTracks.map { it.effectiveId }.toSet() }
    val selectedFilter by viewModel.selectedSearchFilter.collectAsState()
    val focusManager = LocalFocusManager.current
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(if (com.melopair.app.ui.theme.MeloTheme.isLite) Color(0xFF000000) else Color.Transparent)
    ) {
        // Search Input Bar wrapped in LiquidGlassSurface (Chrome tier)
        LiquidGlassSurface(
            tier = GlassTier.Chrome,
            shape = RoundedCornerShape(28.dp),
            cornerRadiusDp = 28.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            OutlinedTextField(
                value = queryText,
                onValueChange = {
                    queryText = it
                    viewModel.onSearchQueryChanged(it)
                },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search songs, artists, albums...", color = TextMuted, fontSize = 14.sp) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "Search",
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onSearchQueryChanged("") }) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = "Clear",
                                tint = TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    focusManager.clearFocus()
                    viewModel.performSearch(query)
                })
            )
        }

        // YT Music Search Filter Chips (All, Songs, Albums, Artists, Playlists)
        val searchFilters = listOf("All", "Songs", "Albums", "Artists", "Playlists")
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(searchFilters, key = { it }, contentType = { "filter_chip" }) { filter ->
                val isSelected = selectedFilter.equals(filter, ignoreCase = true)
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(primary)
                            .border(1.dp, primary, RoundedCornerShape(50))
                            .clickable { viewModel.onSearchFilterChanged(filter) }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(filter, color = onPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    LiquidGlassSurface(
                        tier = GlassTier.Subtle,
                        shape = RoundedCornerShape(50),
                        cornerRadiusDp = 20.dp,
                        modifier = Modifier.clickable { viewModel.onSearchFilterChanged(filter) }
                    ) {
                        Text(
                            text = filter,
                            color = TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Artist-aware quick refinement chips (e.g. "hoor starboy x")
        if (query.isNotBlank() && artistRefinementChips.isNotEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(artistRefinementChips, key = { "refine_$it" }) { refinedQuery ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0x1FFFFFFF))
                            .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(50))
                            .clickable {
                                focusManager.clearFocus()
                                viewModel.performSearch(refinedQuery)
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = primary,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = refinedQuery,
                            color = TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        // Live Autocomplete Dropdown (0ms Local History Matches + Network Suggestions)
        val hasDropdownItems = query.isNotBlank() && (localHistoryMatches.isNotEmpty() || suggestions.isNotEmpty())
        if (hasDropdownItems) {
            val localTrackIds = remember(localHistoryMatches) {
                localHistoryMatches.filterIsInstance<RecentSearchEntity.TrackItem>().map { it.videoId }.toSet()
            }
            val localQueries = remember(localHistoryMatches) {
                localHistoryMatches.filterIsInstance<RecentSearchEntity.QueryItem>().map { it.id }.toSet()
            }
            val filteredSuggestions = remember(suggestions, localTrackIds, localQueries) {
                suggestions.filter { sug ->
                    when (sug) {
                        is InnerTubeAudioPlugin.SearchSuggestion.Entity -> sug.track.effectiveId !in localTrackIds
                        is InnerTubeAudioPlugin.SearchSuggestion.Query -> sug.text.trim().lowercase() !in localQueries
                    }
                }
            }

            LiquidGlassSurface(
                tier = GlassTier.Sheet,
                shape = RoundedCornerShape(20.dp),
                cornerRadiusDp = 20.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Column(modifier = Modifier.padding(vertical = 6.dp)) {
                // 1. Instant 0ms Local History Matches (Saved Tracks first, then Saved Queries)
                localHistoryMatches.take(5).forEach { item ->
                    when (item) {
                        is RecentSearchEntity.TrackItem -> {
                            AutocompleteTrackRow(
                                title = item.title,
                                artist = item.artist,
                                thumbnailUrl = item.thumbnailUrl,
                                isHistory = true,
                                primaryColor = primary,
                                onClick = {
                                    focusManager.clearFocus()
                                    viewModel.onSearchTrackClicked(item.toTrack())
                                },
                                onRemoveClick = { viewModel.removeSearchHistoryItem(item.id) }
                            )
                        }
                        is RecentSearchEntity.QueryItem -> {
                            AutocompleteQueryRow(
                                text = item.query,
                                isHistory = true,
                                onClick = {
                                    focusManager.clearFocus()
                                    viewModel.performSearch(item.query)
                                },
                                onRemoveClick = { viewModel.removeSearchHistoryItem(item.id) }
                            )
                        }
                    }
                }

                // 2. Live Network Autocomplete (Direct Songs + Query Completions)
                filteredSuggestions.take(6).forEach { sug ->
                    when (sug) {
                        is InnerTubeAudioPlugin.SearchSuggestion.Entity -> {
                            AutocompleteTrackRow(
                                title = sug.track.title,
                                artist = sug.track.artist,
                                thumbnailUrl = sug.track.effectiveArtwork,
                                isHistory = false,
                                primaryColor = primary,
                                onClick = {
                                    focusManager.clearFocus()
                                    viewModel.onSearchTrackClicked(sug.track)
                                },
                                onRemoveClick = null
                            )
                        }
                        is InnerTubeAudioPlugin.SearchSuggestion.Query -> {
                            AutocompleteQueryRow(
                                text = sug.text,
                                isHistory = false,
                                onClick = {
                                    focusManager.clearFocus()
                                    viewModel.performSearch(sug.text)
                                },
                                onRemoveClick = null
                            )
                        }
                    }
                }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        // Loading Indicator
        if (isSearching) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = primary, modifier = Modifier.size(32.dp))
            }
        }

        // Results List with 156dp bottom content padding
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 156.dp)
        ) {
            // Idle Search State: Two-Tier Search History (Saved Tracks + Saved Queries) + Browse Moods
            if (query.isBlank() && !isSearching) {
                if (searchHistoryItems.isNotEmpty()) {
                    item(key = "recent_searches_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "RECENT SEARCHES",
                                color = Color(0x99FFFFFF),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                            TextButton(
                                onClick = { viewModel.clearRecentSearches() },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text("Clear history", color = primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    val recentTracks = searchHistoryItems.filterIsInstance<RecentSearchEntity.TrackItem>()
                    val recentQueries = searchHistoryItems.filterIsInstance<RecentSearchEntity.QueryItem>()

                    if (recentQueries.isNotEmpty()) {
                        item(key = "recent_searches_flow") {
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                recentQueries.take(10).forEach { qItem ->
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(GlassCardFill)
                                            .border(1.dp, GlassCardBorder, RoundedCornerShape(50))
                                            .clickable {
                                                focusManager.clearFocus()
                                                viewModel.performSearch(qItem.query)
                                            }
                                            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.History,
                                            contentDescription = null,
                                            tint = TextMuted,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = qItem.query,
                                            color = TextPrimary,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        IconButton(
                                            onClick = { viewModel.removeSearchHistoryItem(qItem.id) },
                                            modifier = Modifier.size(20.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Remove",
                                                tint = TextMuted,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }

                    items(
                        items = recentTracks.take(10),
                        key = { "hist_track_${it.id}" },
                        contentType = { "history_track" }
                    ) { tItem ->
                        AutocompleteTrackRow(
                            title = tItem.title,
                            artist = tItem.artist,
                            thumbnailUrl = tItem.thumbnailUrl,
                            isHistory = true,
                            primaryColor = primary,
                            modifier = Modifier.padding(horizontal = 12.dp),
                            onClick = {
                                focusManager.clearFocus()
                                viewModel.onSearchTrackClicked(tItem.toTrack())
                            },
                            onRemoveClick = { viewModel.removeSearchHistoryItem(tItem.id) }
                        )
                    }

                    item(key = "recent_history_spacer") {
                        Spacer(modifier = Modifier.height(14.dp))
                    }
                }

                item(key = "browse_moods_header") {
                    Text(
                        text = "BROWSE MOODS",
                        color = Color(0x99FFFFFF),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                    )
                }

                val moodItems = listOf(
                    "Energize" to "Upbeat & high-tempo",
                    "Relax" to "Ambient & acoustic",
                    "Workout" to "Gym & running fuel",
                    "Commute" to "Easy roadtrip flow",
                    "Focus" to "Lo-fi & instrumental",
                    "Party" to "Dance & club hits"
                )
                items(moodItems.chunked(2), key = { it.first().first }) { pair ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        pair.forEach { (mood, subtitle) ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(GlassCardFill)
                                    .border(1.dp, GlassCardBorder, RoundedCornerShape(14.dp))
                                    .clickable {
                                        focusManager.clearFocus()
                                        viewModel.performSearch(mood)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 14.dp)
                            ) {
                                Column {
                                    Text(
                                        text = mood,
                                        color = TextPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = subtitle,
                                        color = TextMuted,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            if (!isSearching && searchResults.isEmpty() && query.isNotBlank()) {
                item(key = "no_results") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 32.dp, vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No songs found for \"$query\"\nTry another spelling or filter",
                            color = TextMuted,
                            fontSize = 14.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }

            // Top Result Card if available
            val topResult = searchResults.firstOrNull()
            if (topResult != null && !isSearching) {
                item {
                    Text(
                        text = "TOP RESULT",
                        color = Color(0x99FFFFFF),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                    )

                    FrostedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .clickable { viewModel.onSearchTrackClicked(topResult) }
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val context = androidx.compose.ui.platform.LocalContext.current
                            AsyncImage(
                                model = coil.request.ImageRequest.Builder(context)
                                    .data(topResult.effectiveArtwork)
                                    .size(160)
                                    .crossfade(true)
                                    .build(),
                                contentDescription = topResult.title,
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(14.dp)),
                                contentScale = ContentScale.Crop
                            )

                            Spacer(modifier = Modifier.width(14.dp))

                            val (cleanTopTitle, _) = remember(topResult.title) { formatTrackTitle(topResult.title) }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = cleanTopTitle,
                                    color = TextPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "${topResult.artist} • ${topResult.durationString}",
                                    color = TextSecondary,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(primary),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "Play",
                                    tint = onPrimary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "SONGS",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                    )
                }
            }

            // Remaining Search Results
            items(
                items = searchResults.drop(1),
                key = { it.effectiveId.ifBlank { it.title + it.artist } },
                contentType = { "track_row" }
            ) { track ->
                TrackItemRow(
                    track = track,
                    isPlaying = track.effectiveId == playerState.currentTrack?.effectiveId && playerState.isPlaying,
                    isLiked = likedIds.contains(track.effectiveId),
                    isDownloaded = downloadedIds.contains(track.effectiveId),
                    onClick = { viewModel.onSearchTrackClicked(track) },
                    onLikeClick = { viewModel.toggleLike(track) },
                    onDownloadClick = { viewModel.toggleDownload(track) },
                    onQueueAddClick = { viewModel.addToUpNext(track) },
                    onPlayNextClick = { viewModel.playNext(track) }
                )
            }
        }
    }
}

@Composable
private fun AutocompleteTrackRow(
    title: String,
    artist: String,
    thumbnailUrl: String,
    isHistory: Boolean,
    primaryColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onRemoveClick: (() -> Unit)?
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val (cleanTitle, _) = remember(title) { formatTrackTitle(title) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = coil.request.ImageRequest.Builder(context)
                .data(thumbnailUrl)
                .size(96)
                .crossfade(true)
                .build(),
            contentDescription = cleanTitle,
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0x1AFFFFFF)),
            contentScale = ContentScale.Crop
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = cleanTitle,
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (isHistory) "Recent • $artist" else artist,
                color = TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (onRemoveClick != null) {
            IconButton(
                onClick = onRemoveClick,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Remove from history",
                    tint = TextMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
        } else {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = "Play",
                tint = primaryColor,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun AutocompleteQueryRow(
    text: String,
    isHistory: Boolean,
    onClick: () -> Unit,
    onRemoveClick: (() -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (isHistory) Icons.Default.History else Icons.Default.Search,
            contentDescription = null,
            tint = TextMuted,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = text,
            color = TextPrimary,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (onRemoveClick != null) {
            IconButton(
                onClick = onRemoveClick,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Remove from history",
                    tint = TextMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
