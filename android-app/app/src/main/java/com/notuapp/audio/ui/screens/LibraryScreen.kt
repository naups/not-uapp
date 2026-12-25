package com.notuapp.audio.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notuapp.audio.AppThemeId
import com.notuapp.audio.LocalAudioTrack
import com.notuapp.audio.YouTubeTrackItem
import com.notuapp.audio.ui.LibraryFilter
import com.notuapp.audio.ui.NotUappUiState
import com.notuapp.audio.ui.formatTimeMs
import com.notuapp.audio.ui.theme.LocalNotUappPalette

@Composable
fun LibraryScreen(
    state: NotUappUiState,
    onSelectFilter: (LibraryFilter) -> Unit,
    onSearchInputChange: (String) -> Unit,
    onSubmitYouTube: () -> Unit,
    onPickSafFile: () -> Unit,
    onRequestScanPermissionOrRescan: () -> Unit,
    onPlayLocalTrack: (LocalAudioTrack) -> Unit,
    onPlayYouTubeItem: (YouTubeTrackItem, Boolean) -> Unit,
    onPlayPlaylistAll: (Boolean) -> Unit,
    onClearScannedPlaylist: () -> Unit = {},
    onToggleFavorite: (String) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val p = LocalNotUappPalette.current
    val tracks = state.filteredLocalTracks
    val folderGroups = tracks.groupBy { it.folderName }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(p.canvasTop, p.canvasBottom)))
            .statusBarsPadding()
            .imePadding()
            .testTag("screen_library")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Theme-specific top header
            when (state.activeTheme) {
                AppThemeId.MATERIAL_3_EXPRESSIVE -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(p.headerSurface)
                            .padding(horizontal = 18.dp, vertical = 14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Library", color = p.secondaryAccent, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF15376D))
                                        .testTag("btn_pick_file")
                                        .clickable(onClick = onPickSafFile),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.FolderOpen, contentDescription = "Pick File", tint = p.secondaryAccent, modifier = Modifier.size(19.dp))
                                }
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF15376D))
                                        .clickable(onClick = onOpenSettings),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = p.secondaryAccent, modifier = Modifier.size(19.dp))
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        LibraryFilterChipRow(
                            selectedFilter = state.libraryFilter,
                            onSelectFilter = onSelectFilter,
                            selectedBg = p.secondaryAccent,
                            unselectedBg = Color(0xFF071329),
                            selectedText = p.onSecondaryAccent,
                            unselectedText = p.textPrimary,
                            uppercase = true
                        )
                    }
                }
                AppThemeId.MIDNIGHT_VIOLET_WAVE -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(p.cardSurface)
                                    .border(1.dp, p.cardBorder, RoundedCornerShape(14.dp))
                                    .testTag("btn_pick_file")
                                    .clickable(onClick = onPickSafFile),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Menu, contentDescription = "Pick Audio File", tint = p.textPrimary, modifier = Modifier.size(20.dp))
                            }
                            UnifiedUrlSearchBar(
                                value = state.searchOrUrlInput,
                                placeholder = "Search or paste YouTube URL...",
                                onValueChange = onSearchInputChange,
                                onSubmit = onSubmitYouTube,
                                isLoading = state.isResolvingYouTube,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = if (state.scannedPlaylist != null) state.scannedPlaylist.title else "Featured & Queue",
                            color = p.textPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(10.dp))
                        // Hero carousel card with floating muted dusky violet overlay box + white circular Play button!
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            MidnightVioletHeroCard(
                                title = state.scannedPlaylist?.title ?: state.trackTitle,
                                subtitle = state.scannedPlaylist?.let { "${it.items.size} YouTube tracks · Ready" }
                                    ?: "${state.dacName} · ${state.sampleRateDisplay}",
                                onPlayClick = {
                                    if (state.scannedPlaylist != null) onPlayPlaylistAll(false) else onOpenPlayer()
                                }
                            )
                            MidnightVioletHeroCard(
                                title = "Pick Local FLAC / WAV",
                                subtitle = "Direct dr_flac integer decode",
                                onPlayClick = onPickSafFile
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        LibraryFilterChipRow(
                            selectedFilter = state.libraryFilter,
                            onSelectFilter = onSelectFilter,
                            selectedBg = p.primaryAccent,
                            unselectedBg = Color.Transparent,
                            selectedText = Color.White,
                            unselectedText = p.textSecondary,
                            songsLabel = "All Tracks"
                        )
                    }
                }
                AppThemeId.SAMSUNG_ONE_UI_85 -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = p.textSecondary, modifier = Modifier.size(18.dp))
                            Text("not-uapp", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Icon(Icons.Rounded.Usb, contentDescription = null, tint = p.primaryAccent, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("Library", color = p.textPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        UnifiedUrlSearchBar(
                            value = state.searchOrUrlInput,
                            placeholder = "Search tracks or paste YouTube URL...",
                            onValueChange = onSearchInputChange,
                            onSubmit = onSubmitYouTube,
                            isLoading = state.isResolvingYouTube,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        LibraryFilterChipRow(
                            selectedFilter = state.libraryFilter,
                            onSelectFilter = onSelectFilter,
                            selectedBg = p.primaryAccent,
                            unselectedBg = p.cardSurface,
                            selectedText = p.onPrimaryAccent,
                            unselectedText = p.textSecondary
                        )
                    }
                }
            }

            // Main scrollable library content
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // M3 Expressive URL paste bar inside rounded dark tray
                if (state.activeTheme == AppThemeId.MATERIAL_3_EXPRESSIVE) {
                    item {
                        Spacer(Modifier.height(6.dp))
                        UnifiedUrlSearchBar(
                            value = state.searchOrUrlInput,
                            placeholder = "Paste YouTube URL or search...",
                            onValueChange = onSearchInputChange,
                            onSubmit = onSubmitYouTube,
                            isLoading = state.isResolvingYouTube,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // One UI 8.5 grouped Sources card
                if (state.activeTheme == AppThemeId.SAMSUNG_ONE_UI_85) {
                    item {
                        Text("Sources", color = p.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
                        Spacer(Modifier.height(6.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(26.dp))
                                .background(p.cardSurface)
                        ) {
                            OneUiSourceRow(
                                icon = Icons.Rounded.MusicNote,
                                iconTint = p.primaryAccent,
                                title = "FLAC / WAV Lossless",
                                subtitle = "${state.localTracks.count { it.isLossless }} lossless files · Bit-Perfect Direct",
                                subtitleTint = p.primaryAccent,
                                tag = "source_hires",
                                onClick = { onSelectFilter(LibraryFilter.HIRES) }
                            )
                            HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
                            OneUiSourceRow(
                                icon = Icons.Rounded.SmartDisplay,
                                iconTint = Color(0xFFFF8A4C),
                                title = "YouTube Audio Stream",
                                subtitle = if (state.settings.preferOpus48k) "Opus 251 · 48 kHz Direct" else "AAC 140 · 44.1 kHz Direct",
                                subtitleTint = p.textSecondary,
                                tag = "source_youtube",
                                onClick = { onSelectFilter(LibraryFilter.YOUTUBE) }
                            )
                            HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
                            OneUiSourceRow(
                                icon = Icons.Rounded.Folder,
                                iconTint = p.textSecondary,
                                title = "Pick File (SAF) / Scan Folders",
                                subtitle = "${state.localTracks.size} scanned tracks",
                                subtitleTint = p.textSecondary,
                                tag = "btn_pick_file",
                                onClick = onPickSafFile
                            )
                        }
                    }
                }

                if (state.isScanningLibrary) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp).testTag("indicator_scanning"),
                                strokeWidth = 2.dp,
                                color = p.accentForeground
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Scanning local library...", color = p.textSecondary, fontSize = 12.sp)
                        }
                    }
                }

                // Filter-specific content
                when (state.libraryFilter) {
                    LibraryFilter.YOUTUBE -> {
                        val playlist = state.scannedPlaylist
                        if (playlist != null) {
                            item {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(p.cardCornerRadius))
                                        .background(p.cardSurface)
                                        .border(
                                            width = if (p.cardBorder.alpha > 0f) 1.dp else 0.dp,
                                            color = p.cardBorder,
                                            shape = RoundedCornerShape(p.cardCornerRadius)
                                        )
                                        .padding(14.dp)
                                        .testTag("card_scanned_playlist")
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(playlist.title, color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${playlist.items.size} tracks · ${playlist.uploader}", color = p.textSecondary, fontSize = 12.sp)
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .background(p.primaryAccent)
                                                    .testTag("btn_play_playlist")
                                                    .clickable { onPlayPlaylistAll(false) }
                                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                                            ) {
                                                Text("Play All", color = p.onPrimaryAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .size(34.dp)
                                                    .clip(CircleShape)
                                                    .background(p.cardSurfaceElevated)
                                                    .clickable { onPlayPlaylistAll(true) },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(Icons.Rounded.Shuffle, contentDescription = "Shuffle playlist", tint = p.textPrimary, modifier = Modifier.size(16.dp))
                                            }
                                            IconButton(
                                                onClick = onClearScannedPlaylist,
                                                modifier = Modifier.size(34.dp).testTag("btn_clear_playlist")
                                            ) {
                                                Icon(Icons.Rounded.Close, contentDescription = "Dismiss playlist", tint = p.textSecondary, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }
                                }
                            }
                            itemsIndexed(playlist.items) { idx, yt ->
                                TrackListRow(
                                    title = yt.title,
                                    subtitle = "${idx + 1}. ${yt.uploader} · ${formatTimeMs(yt.durationMs)}",
                                    badge = if (state.settings.preferOpus48k) "OPUS" else "AAC",
                                    isFav = "yt_${yt.url}" in state.favoriteTrackIds,
                                    onClick = { onPlayYouTubeItem(yt, true) },
                                    onToggleFav = { onToggleFavorite("yt_${yt.url}") }
                                )
                            }
                        } else {
                            item {
                                EmptyActionCard(
                                    title = "YouTube Video & Playlist Direct",
                                    subtitle = "Paste any YouTube video or playlist link above, or Share directly from YouTube / Morphe to not-uapp.",
                                    actionLabel = "Scan / Play URL",
                                    onAction = onSubmitYouTube
                                )
                            }
                        }
                        if (state.recentYouTubeTracks.isNotEmpty()) {
                            item {
                                Text("Recent YouTube", color = p.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
                            }
                            items(state.recentYouTubeTracks) { yt ->
                                TrackListRow(
                                    title = yt.title,
                                    subtitle = "${yt.uploader} · ${formatTimeMs(yt.durationMs)}",
                                    badge = "YT",
                                    isFav = "yt_${yt.url}" in state.favoriteTrackIds,
                                    onClick = { onPlayYouTubeItem(yt, false) },
                                    onToggleFav = { onToggleFavorite("yt_${yt.url}") }
                                )
                            }
                        }
                    }
                    LibraryFilter.FOLDERS -> {
                        if (folderGroups.isEmpty()) {
                            item {
                                EmptyActionCard(
                                    title = "No Local Folders Scanned",
                                    subtitle = "Grant media audio access to auto-scan /Music & /Download, or pick a FLAC/WAV file directly via SAF.",
                                    actionLabel = if (state.hasMediaPermission) "Rescan Library" else "Scan Local Library",
                                    onAction = onRequestScanPermissionOrRescan
                                )
                            }
                        } else {
                            items(folderGroups.entries.toList()) { (folder, folderTracks) ->
                                TrackListRow(
                                    title = folder,
                                    subtitle = "${folderTracks.size} tracks · ${folderTracks.count { it.isLossless }} lossless",
                                    badge = "DIR",
                                    isFav = false,
                                    onClick = {
                                        folderTracks.firstOrNull()?.let(onPlayLocalTrack)
                                    },
                                    onToggleFav = null
                                )
                            }
                        }
                    }
                    else -> {
                        if (tracks.isEmpty()) {
                            item {
                                EmptyActionCard(
                                    title = if (state.hasMediaPermission) "No Audio Tracks Found" else "Local Hi-Res Library",
                                    subtitle = "Auto-scan /Music & /Download for FLAC/WAV or pick any audio file with SAF (no storage permission needed).",
                                    actionLabel = if (state.hasMediaPermission) "Pick FLAC / WAV (SAF)" else "Scan /Music & /Download",
                                    onAction = if (state.hasMediaPermission) onPickSafFile else onRequestScanPermissionOrRescan
                                )
                            }
                        } else {
                            item {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("${tracks.size} Local Tracks", color = p.textSecondary, fontSize = 12.sp)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.clickable(onClick = onRequestScanPermissionOrRescan)
                                    ) {
                                        Icon(Icons.Rounded.Refresh, contentDescription = "Rescan", tint = p.textSecondary, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Rescan", color = p.textSecondary, fontSize = 12.sp)
                                    }
                                }
                            }
                            items(tracks, key = { it.id }) { track ->
                                TrackListRow(
                                    title = track.title,
                                    subtitle = "${track.artist} · ${formatTimeMs(track.durationMs)}",
                                    badge = track.formatBadge,
                                    isFav = "local_${track.id}" in state.favoriteTrackIds,
                                    onClick = { onPlayLocalTrack(track) },
                                    onToggleFav = { onToggleFavorite("local_${track.id}") }
                                )
                            }
                        }
                    }
                }

                item { Spacer(Modifier.height(82.dp)) }
            }
        }

        // Theme-matched floating Mini-Player bar above Bottom Nav
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 14.dp, vertical = 8.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(999.dp))
                .background(p.miniPlayerSurface)
                .border(1.dp, p.cardBorder, RoundedCornerShape(999.dp))
                .testTag("mini_player_bar")
                .clickable(onClick = onOpenPlayer)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(p.cardSurfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Album, contentDescription = null, tint = p.accentForeground, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(state.trackTitle, color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = "${state.trackArtist} · ${state.sampleRateDisplay}",
                    color = p.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(p.primaryAccent)
                    .clickable(onClick = onTogglePlayPause),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = "Mini Play Pause",
                    tint = p.onPrimaryAccent,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(onClick = onSkipNext, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Mini Next", tint = p.textPrimary, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun UnifiedUrlSearchBar(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    isLoading: Boolean,
    modifier: Modifier = Modifier
) {
    val p = LocalNotUappPalette.current
    Row(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(p.cardSurface)
            .border(
                width = if (p.cardBorder.alpha > 0f) 1.dp else 0.dp,
                color = p.cardBorder,
                shape = RoundedCornerShape(999.dp)
            )
            .padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (value.startsWith("http", ignoreCase = true)) Icons.Rounded.Link else Icons.Rounded.Search,
            contentDescription = null,
            tint = p.textSecondary,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(8.dp))
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(placeholder, color = p.textMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = p.textPrimary, fontSize = 13.sp),
                cursorBrush = SolidColor(p.primaryAccent),
                modifier = Modifier.fillMaxWidth().testTag("input_url_search")
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(p.primaryAccent)
                .testTag("btn_load_url")
                .clickable(onClick = onSubmit)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = if (isLoading) "..." else "Load",
                color = p.onPrimaryAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun MidnightVioletHeroCard(
    title: String,
    subtitle: String,
    onPlayClick: () -> Unit
) {
    val p = LocalNotUappPalette.current
    Box(
        modifier = Modifier
            .width(238.dp)
            .height(142.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF1F2748), Color(0xFF3F2B63), Color(0xFF211C38))
                )
            )
            .clickable(onClick = onPlayClick)
            .padding(12.dp)
    ) {
        // Floating muted dusky slate-violet overlay pill (#524B7A) with pure white Play circle
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(p.primaryAccent.copy(alpha = 0.92f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = Color.White.copy(alpha = 0.78f), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.White),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = "Play Featured", tint = p.playerCtaContent, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun OneUiSourceRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    subtitleTint: Color,
    tag: String,
    onClick: () -> Unit
) {
    val p = LocalNotUappPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = subtitleTint, fontSize = 12.sp)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.textMuted)
    }
}

@Composable
private fun TrackListRow(
    title: String,
    subtitle: String,
    badge: String,
    isFav: Boolean,
    onClick: () -> Unit,
    onToggleFav: (() -> Unit)?
) {
    val p = LocalNotUappPalette.current
    val bgColor = if (p.themeId == AppThemeId.MIDNIGHT_VIOLET_WAVE) Color.Transparent else p.cardSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(if (p.themeId == AppThemeId.SAMSUNG_ONE_UI_85) 22.dp else 18.dp))
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(p.cardSurfaceElevated),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = p.secondaryAccent, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = p.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(p.cardSurfaceElevated)
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(badge, color = p.secondaryAccent, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        }
        if (onToggleFav != null) {
            IconButton(onClick = onToggleFav, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "Favorite track",
                    tint = if (isFav) p.accentForeground else p.textMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun LibraryFilterChipRow(
    selectedFilter: LibraryFilter,
    onSelectFilter: (LibraryFilter) -> Unit,
    selectedBg: Color,
    unselectedBg: Color,
    selectedText: Color,
    unselectedText: Color,
    songsLabel: String = LibraryFilter.SONGS.label,
    uppercase: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        LibraryFilter.entries.forEach { f ->
            val selected = selectedFilter == f
            val rawLabel = if (f == LibraryFilter.SONGS) songsLabel else f.label
            Box(
                modifier = Modifier
                    .testTag("filter_${f.name.lowercase()}")
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (selected) selectedBg else unselectedBg)
                    .clickable { onSelectFilter(f) }
                    .padding(horizontal = if (uppercase) 16.dp else 14.dp, vertical = if (uppercase) 8.dp else 6.dp)
            ) {
                Text(
                    text = if (uppercase) rawLabel.uppercase() else rawLabel,
                    color = if (selected) selectedText else unselectedText,
                    fontSize = if (uppercase) 11.sp else 12.sp,
                    fontWeight = if (uppercase || selected) FontWeight.Bold else FontWeight.Normal
                )
            }
        }
    }
}

@Composable
private fun EmptyActionCard(
    title: String,
    subtitle: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    val p = LocalNotUappPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(p.cardCornerRadius))
            .background(p.cardSurface)
            .padding(18.dp)
    ) {
        Text(title, color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(subtitle, color = p.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)
        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(p.primaryAccent)
                .clickable(onClick = onAction)
                .padding(horizontal = 16.dp, vertical = 9.dp)
        ) {
            Text(actionLabel, color = p.onPrimaryAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}
