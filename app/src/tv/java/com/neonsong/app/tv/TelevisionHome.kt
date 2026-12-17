package com.neonsong.app.tv

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.hilt.navigation.compose.hiltViewModel
import com.neonsong.app.tv.remote.PhonePairing
import com.neonsong.app.tv.remote.PairPhonePanel
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.playback.toPlayableTrack
import com.neonsong.app.ui.common.LiquidGlassCard
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.NeonAppLogo
import com.neonsong.app.ui.common.NeonBrand
import com.neonsong.app.ui.common.NeonLivingCanvas
import com.neonsong.app.ui.desktop.DesktopRemoteContent
import com.neonsong.app.ui.theme.LocalNeonCorners
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private enum class Destination(val label: String) {
    Home("Home"), Search("Search"), Library("Library"), Player("Now playing"),
    Queue("Queue"), Lyrics("Lyrics"), Sound("Sound & color"), Desktop("Desktop sync"), Phone("Pair phone")
}

@Composable
internal fun TelevisionHome(model: TelevisionLibrary, phone: PhonePairing = hiltViewModel()) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, phone) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) { phone.whileVisible() }
    }
    var page by rememberSaveable { mutableStateOf(Destination.Home) }
    var playlist by rememberSaveable { mutableStateOf<Long?>(null) }
    val state = model.playback.state
    val track by remember(state) { state.map { it.current }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(state.value.current)
    val rail = remember { FocusRequester() }
    var inRail by remember { mutableStateOf(false) }
    LaunchedEffect(page) { rail.requestFocus() }
    BackHandler(playlist != null || !inRail || page != Destination.Home) {
        when {
            playlist != null -> playlist = null
            !inRail -> rail.requestFocus()
            else -> page = Destination.Home
        }
    }
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        NeonLivingCanvas(currentTrack = track, subtleMotion = true) {
            Row(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Column(Modifier.width(174.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NeonAppLogo(size = 38.dp)
                        Text(NeonBrand.AppName, style = MaterialTheme.typography.titleMedium)
                    }
                    Column(Modifier.onFocusChanged { inRail = it.hasFocus }.focusGroup()
                        .verticalScroll(rememberScrollState()).padding(vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Destination.entries.forEach { tab ->
                            RemoteButton(tab.label, Modifier.fillMaxWidth().then(
                                if (tab == page) Modifier.focusRequester(rail) else Modifier
                            ), selected = tab == page, compact = true) {
                                playlist = null
                                page = tab
                            }
                        }
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(page.label, style = MaterialTheme.typography.headlineMedium)
                    key(page) {
                        when (page) {
                            Destination.Home, Destination.Search, Destination.Library -> BrowseMusic(
                                model, page, playlist, { playlist = it }, { page = it; playlist = null },
                            )
                            Destination.Queue -> QueueEditor(model)
                            Destination.Player -> ListeningPanel(model)
                            Destination.Sound -> SoundOptions(model)
                            Destination.Lyrics -> LyricsPanel(model, track)
                            Destination.Desktop -> DesktopRemoteContent(PaddingValues(10.dp))
                            Destination.Phone -> PairPhonePanel(phone)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RemoteButton(
    label: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    detail: String? = null,
    compact: Boolean = false,
    click: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val zoom by animateFloatAsState(if (focused) 1.035f else 1f, ExpressiveMotion.appleTactileSpring(), label = "TV focus")
    val colors = MaterialTheme.colorScheme
    val shape = LocalNeonCorners.current.trackRow
    val background = when {
        focused -> colors.primary
        selected -> colors.primaryContainer
        else -> colors.surfaceVariant.copy(alpha = .52f)
    }
    val foreground = when {
        focused -> colors.onPrimary
        selected -> colors.onPrimaryContainer
        else -> colors.onSurface
    }
    Column(
        modifier.graphicsLayer { scaleX = zoom; scaleY = zoom }
            .clip(shape).background(background)
            .border(2.dp, if (focused) colors.onSurface else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }.clickable(onClick = click)
            .padding(horizontal = 14.dp, vertical = if (compact) 5.dp else 10.dp),
    ) {
        Text(label, color = foreground, style = MaterialTheme.typography.titleSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!detail.isNullOrBlank()) Text(detail, color = foreground, style = MaterialTheme.typography.bodySmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun BrowseMusic(
    model: TelevisionLibrary, page: Destination, id: Long?, openList: (Long?) -> Unit, navigate: (Destination) -> Unit,
) {
    val openPlayer = { navigate(Destination.Player) }
    val lists by model.playlists.collectAsStateWithLifecycle()
    val downloads by model.offline.collectAsStateWithLifecycle()
    val selected = lists.firstOrNull { it.id == id }
    val libraryTracks = remember(selected) { selected?.tracks?.map { it.toPlayableTrack() }.orEmpty() }
    if (page == Destination.Search) SearchBar(model)
    if (page == Destination.Search && model.message.isNotBlank()) {
        Text(model.message, color = MaterialTheme.colorScheme.primary)
    }
    key(id) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            when (page) {
                Destination.Library -> if (selected != null) {
                    item { RemoteButton("‹  ${selected.title}", Modifier.fillMaxWidth()) { openList(null) } }
                    tracks(model, libraryTracks, openPlayer, selected.id.takeIf { selected.mode == "custom" })
                    if (libraryTracks.isEmpty()) item { Text("No tracks in this playlist.") }
                } else {
                    items(lists, key = { it.id }) { list ->
                        RemoteButton(list.title, Modifier.fillMaxWidth(), detail = "${list.tracks.size} tracks") {
                            openList(list.id)
                        }
                    }
                    item { Text("Downloads", style = MaterialTheme.typography.titleMedium) }
                    if (downloads.isEmpty()) item { Text("No downloads on this TV.") }
                    tracks(model, downloads, openPlayer)
                }
                Destination.Home -> {
                    val quickPlay = lists.filter { it.tracks.isNotEmpty() }.take(3)
                    if (quickPlay.isEmpty() && model.home.isEmpty()) {
                        item {
                            LiquidGlassCard(Modifier.fillMaxWidth()) {
                                Row(verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                    NeonAppLogo(size = 92.dp, shape = LocalNeonCorners.current.card)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("Music on your TV", style = MaterialTheme.typography.headlineSmall)
                                        Text("Find a song or bring over your desktop playlists.")
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            RemoteButton("Find music", selected = true) { navigate(Destination.Search) }
                                            RemoteButton("Desktop sync") { navigate(Destination.Desktop) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (quickPlay.isNotEmpty()) {
                        item { Text("Quick play", style = MaterialTheme.typography.titleMedium) }
                        items(quickPlay) { list ->
                            RemoteButton(list.title, Modifier.fillMaxWidth(), detail = "Play ${list.tracks.size} tracks") {
                                model.queue.playQueue(list.tracks.map { it.toPlayableTrack() }, 0, list.title)
                                openPlayer()
                            }
                        }
                    }
                    item {
                        if (model.loading && model.browsingHome) Text("Loading music…")
                        else RemoteButton("Refresh picks") { model.browse() }
                    }
                    tracks(model, model.home, openPlayer)
                }
                Destination.Search -> {
                    if (model.loading && !model.browsingHome) item { Text("Searching…") }
                    if (model.results.isNotEmpty() && model.query.isNotBlank()) {
                        item { RemoteButton("Save results as a playlist") { model.saveResults(model.query) } }
                    }
                    tracks(model, model.results, openPlayer)
                }
                else -> Unit
            }
        }
    }
}

private fun LazyListScope.tracks(
    model: TelevisionLibrary, tracks: List<PlayableTrack>, openPlayer: () -> Unit, playlist: Long? = null,
) {
    itemsIndexed(tracks) { index, song ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            RemoteButton(song.title, Modifier.weight(1f), detail = song.artist) {
                model.queue.playQueue(tracks, index, NeonBrand.AppName)
                openPlayer()
            }
            RemoteButton("Queue +") { model.queue.addToQueue(song) }
            if (playlist != null) {
                if (index > 0) RemoteButton("Up") { model.reorder(playlist, index, index - 1) }
                if (index < tracks.lastIndex) RemoteButton("Down") { model.reorder(playlist, index, index + 1) }
            }
        }
    }
}

@Composable
private fun SearchBar(model: TelevisionLibrary) {
    val keyboard = LocalSoftwareKeyboardController.current
    fun submit() {
        keyboard?.hide()
        if (model.query.isNotBlank()) model.browse(model.query)
    }
    var noSpeech by remember { mutableStateOf(false) }
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let {
                model.query = it
                submit()
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(model.query, { model.query = it.take(200) }, Modifier.weight(1f), singleLine = true,
            label = { Text("Song or artist") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }))
        RemoteButton("Find") { submit() }
        RemoteButton("Voice") {
            noSpeech = runCatching {
                speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))
            }.isFailure
        }
    }
    if (noSpeech) Text("Voice search is unavailable. Use the keyboard.")
}
