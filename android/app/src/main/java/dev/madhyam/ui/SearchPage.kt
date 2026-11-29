package dev.madhyam.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.madhyam.MY_LANGUAGES
import dev.madhyam.MainViewModel
import dev.madhyam.Language
import dev.madhyam.Quality
import kotlinx.coroutines.delay

/** In-app speech recognition; [listening] is true between start and the final result. */
@Stable
private class Speech(val recognizer: SpeechRecognizer?) {
    var listening by mutableStateOf(false)
    val available get() = recognizer != null

    fun start() {
        val r = recognizer ?: return
        listening = true
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true),
        )
    }

    fun stop() {
        if (listening) recognizer?.cancel()
        listening = false
    }
}

@Composable
private fun rememberSpeech(onText: (String, Boolean) -> Unit): Speech {
    val context = LocalContext.current
    val latest by rememberUpdatedState(onText)
    val speech = remember {
        Speech(if (SpeechRecognizer.isRecognitionAvailable(context)) SpeechRecognizer.createSpeechRecognizer(context) else null)
    }
    DisposableEffect(speech) {
        speech.listen { text, final -> latest(text, final) }
        onDispose {
            speech.stop()
            speech.recognizer?.destroy()
        }
    }
    return speech
}

private fun Speech.listen(onText: (String, Boolean) -> Unit) {
    recognizer?.setRecognitionListener(object : RecognitionListener {
        private fun first(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
        override fun onResults(b: Bundle?) {
            listening = false
            first(b)?.let { onText(it, true) }
        }
        override fun onPartialResults(b: Bundle?) {
            first(b)?.let { onText(it, false) }
        }
        override fun onError(error: Int) {
            listening = false
        }
        override fun onReadyForSpeech(p: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(v: Float) = Unit
        override fun onBufferReceived(b: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(t: Int, p: Bundle?) = Unit
    })
}

/**
 * Search as one full page over the app: the microphone first (it listens as the page opens), the
 * box beside it, earlier searches under them, then results. Back returns to where it was opened.
 */
@Composable
fun SearchPage(vm: MainViewModel) {
    Dialog(
        onDismissRequest = { vm.closeSearch() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val context = LocalContext.current
        val focusManager = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        val orb = remember { FocusRequester() }
        val speech = rememberSpeech { text, final ->
            vm.search(text)
            if (final) vm.addSearchHistory(text)
        }
        // Without the microphone permission the TV's own voice screen does the listening.
        val systemVoice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                vm.search(it)
                vm.addSearchHistory(it)
            }
        }
        fun openSystemVoice() {
            try {
                systemVoice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))
            } catch (_: android.content.ActivityNotFoundException) {
                android.widget.Toast.makeText(context, "Voice search isn't available on this TV", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted && speech.available) speech.start() else openSystemVoice()
        }
        val hasMic = { androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }
        LaunchedEffect(Unit) {
            delay(80)
            runCatching { orb.requestFocus() }
            if (hasMic() && speech.available) speech.start()
        }
        var filters by remember { mutableStateOf(false) }
        val where = if (vm.searchScoped) "Search in ${vm.group ?: vm.section.label}" else "Search"

        Column(Modifier.fillMaxSize().background(Background).padding(horizontal = 40.dp, vertical = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    onClick = {
                        when {
                            speech.listening -> speech.stop()
                            !speech.available -> openSystemVoice()
                            hasMic() -> speech.start()
                            else -> permission.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    modifier = Modifier.size(56.dp).focusRequester(orb),
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(28.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (speech.listening) Accent else Panel,
                        contentColor = if (speech.listening) Color.White else TextColor,
                        focusedContainerColor = if (speech.listening) Accent else TextColor,
                        focusedContentColor = if (speech.listening) Color.White else Background,
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Mic, contentDescription = "Voice search", modifier = Modifier.size(26.dp))
                    }
                }
                val field = TextColor.copy(alpha = 0.82f)
                OutlinedTextField(
                    value = vm.query,
                    onValueChange = vm::search,
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 16.sp, color = Background),
                    placeholder = {
                        androidx.compose.material3.Text(if (speech.listening) "Speak to search" else where, fontSize = 16.sp, color = Background.copy(alpha = 0.6f), maxLines = 1)
                    },
                    shape = RoundedCornerShape(6.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = TextColor,
                        unfocusedContainerColor = field,
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        cursorColor = Background,
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        vm.addSearchHistory(vm.query)
                        keyboard?.hide()
                        focusManager.moveFocus(FocusDirection.Down)
                    }),
                    modifier = Modifier.padding(start = 32.dp).width(600.dp)
                        .onFocusChanged { if (it.hasFocus) speech.stop() }
                        // Right goes on to the Tiles / Rows button and the gear (the text is edited with the keyboard).
                        .tvTextField(atStart = { vm.query.isEmpty() }, atEnd = { true }),
                )
                Spacer(Modifier.weight(1f))
                // Tiles that wrap, or one sliding row per kind; remembered.
                @Suppress("UNUSED_EXPRESSION") vm.settingsVersion
                val tiles = vm.settings.searchTiles
                SearchIcon(
                    if (tiles) "Tiles" else "Rows",
                    if (tiles) "Show results as rows" else "Show results as tiles",
                    Modifier.padding(end = 12.dp),
                    if (tiles) Icons.Filled.GridView else Icons.AutoMirrored.Filled.ViewList,
                ) { vm.changeSettings { searchTiles = !searchTiles } }
                if (!vm.searchScoped) SearchIcon("", "Search settings", Modifier, Icons.Filled.Settings) { filters = true }
            }
            Spacer(Modifier.height(20.dp))
            when {
                vm.query.isBlank() -> SearchHistory(vm)
                vm.searchResults.isNotEmpty() -> {
                    LanguageChips(vm)
                    QualityChips(vm)
                    val visible = vm.visibleSearchResults
                    if (visible.isEmpty()) EmptyNote("Every result is in a hidden language.")
                    else SearchCards(vm, vm.shownSearchResults)
                }
                vm.searchedFor == vm.query -> EmptyNote("No results.")
            }
        }
        if (filters) SearchFilters(vm) { filters = false }
    }
}

/**
 * All · 4K · Full HD · HD · Other over the results, with counts; only the qualities that have
 * results show. Moving onto a chip filters at once (no new search); Down goes into the results.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun QualityChips(vm: MainViewModel) {
    val byLanguage = vm.languageSearchResults
    val counts = byLanguage.groupingBy { vm.searchQualities[it.id] ?: Quality.Other }.eachCount()
    val present = Quality.entries.filter { (counts[it] ?: 0) > 0 }
    // A picked quality with no results left goes back to All.
    LaunchedEffect(present) { if (vm.searchQuality != null && vm.searchQuality !in present) vm.searchQuality = null }
    // One quality only: nothing to choose between.
    if (present.size < 2) return
    // Coming into the row (Down from the box, Up from the results) lands on the picked chip.
    val all = remember { FocusRequester() }
    val each = remember { Quality.entries.associateWith { FocusRequester() } }
    val picked = vm.searchQuality?.let { each[it] } ?: all
    Row(
        Modifier.padding(start = 88.dp, bottom = 14.dp)
            .focusProperties { enter = { picked } }
            .focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        QualityChip("All", byLanguage.size, vm.searchQuality == null, Modifier.focusRequester(all)) { vm.searchQuality = null }
        for (q in present) QualityChip(q.label, counts[q] ?: 0, vm.searchQuality == q, Modifier.focusRequester(each.getValue(q))) { vm.searchQuality = q }
    }
}

/**
 * All languages · English · German … over the results, most results first, with counts. Moving
 * onto a chip filters at once; hold OK on a language to leave it out of search from now on, and
 * Show N hidden brings them all back.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun LanguageChips(vm: MainViewModel) {
    @Suppress("UNUSED_EXPRESSION") vm.settingsVersion
    val visible = vm.visibleSearchResults
    val counts = visible.groupingBy { vm.searchLanguages[it.id] ?: Language.OTHER }.eachCount()
    val present = counts.keys.sortedWith(compareBy<String>({ it == Language.OTHER }, { -(counts[it] ?: 0) }))
    // English + Hindi (Settings' languages) together, picked when search opens.
    val mine = vm.settings.searchLanguages
    val mineCount = mine.sumOf { counts[it] ?: 0 }
    // A picked language with no results left goes back to All.
    LaunchedEffect(present, mineCount) {
        val l = vm.searchLanguage
        if (l != null && (if (l == MY_LANGUAGES) mineCount == 0 else l !in present)) vm.searchLanguage = null
    }
    val hidden = vm.settings.hiddenLanguages.size
    if (present.size < 2 && hidden == 0) return
    val all = remember { FocusRequester() }
    val each = remember { mutableMapOf<String, FocusRequester>() }
    fun req(l: String) = each.getOrPut(l) { FocusRequester() }
    val mineReq = remember { FocusRequester() }
    val picked = when (val l = vm.searchLanguage) {
        null -> all
        MY_LANGUAGES -> mineReq
        else -> req(l)
    }
    var focused by remember { mutableStateOf<String?>(null) }
    // A chip that goes away (hidden, or Show hidden) hands the focus to All languages.
    var refocus by remember { mutableStateOf(false) }
    LaunchedEffect(refocus) {
        if (refocus) {
            runCatching { all.requestFocus() }
            refocus = false
        }
    }
    Column(Modifier.padding(start = 88.dp, bottom = 8.dp)) {
        Row(
            Modifier.horizontalScroll(rememberScrollState())
                .focusProperties { enter = { picked } }
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (mineCount > 0 && mine.size > 1) {
                QualityChip(mine.joinToString(" + "), mineCount, vm.searchLanguage == MY_LANGUAGES, Modifier.focusRequester(mineReq).onFocusChanged { if (it.isFocused) focused = null }) {
                    vm.searchLanguage = MY_LANGUAGES
                }
            }
            QualityChip("All languages", visible.size, vm.searchLanguage == null, Modifier.focusRequester(all).onFocusChanged { if (it.isFocused) focused = null }) {
                vm.searchLanguage = null
            }
            for (l in present) {
                QualityChip(
                    l, counts[l] ?: 0, vm.searchLanguage == l,
                    Modifier.focusRequester(req(l)).onFocusChanged { if (it.isFocused) focused = l else if (focused == l) focused = null },
                    onLongClick = { vm.hideLanguage(l); refocus = true },
                ) { vm.searchLanguage = l }
            }
            if (hidden > 0) {
                QualityChip("Show $hidden hidden", null, false, Modifier, pickOnFocus = false) { vm.showHiddenLanguages(); refocus = true }
            }
        }
        Text(
            focused?.let { "Hold OK to hide $it from search" } ?: "",
            color = Muted, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(top = 4.dp).height(16.dp),
        )
    }
}

@Composable
private fun QualityChip(
    label: String,
    count: Int?,
    on: Boolean,
    modifier: Modifier,
    onLongClick: (() -> Unit)? = null,
    pickOnFocus: Boolean = true,
    pick: () -> Unit,
) {
    Surface(
        onClick = pick,
        onLongClick = onLongClick,
        modifier = modifier.onFocusChanged { if (it.isFocused && pickOnFocus) pick() },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (on) Accent else Panel,
            contentColor = if (on) Color.White else Muted,
            focusedContainerColor = TextColor,
            focusedContentColor = Background,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Text(if (count == null) label else "$label  $count", fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
    }
}

/** Earlier searches in two columns, as quiet pills; OK searches again. */
@Composable
private fun SearchHistory(vm: MainViewModel) {
    @Suppress("UNUSED_EXPRESSION") vm.settingsVersion
    val history = vm.settings.searchHistory
    if (history.isEmpty()) return
    Column(Modifier.padding(start = 88.dp).width(600.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Search history", color = Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
            SearchIcon("", "Clear search history", Modifier, Icons.Filled.Delete) { vm.clearSearchHistory() }
        }
        LazyColumn(contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(history.chunked(2)) { pair ->
                Row {
                    for (q in pair) Box(Modifier.weight(1f)) { HistoryPill(q) { vm.search(q) } }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun HistoryPill(text: String, onClick: () -> Unit) {
    val round = RoundedCornerShape(16.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(round),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Panel,
            contentColor = Muted,
            focusedContainerColor = TextColor,
            focusedContentColor = Background,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Text(text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
    }
}

/** What the whole-app search looks in (the gear on the search page). */
@Composable
private fun SearchFilters(vm: MainViewModel, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    @Suppress("UNUSED_EXPRESSION") vm.settingsVersion
    val st = vm.settings
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { first.requestFocus() }
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.background(Panel, RoundedCornerShape(16.dp)).padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Search in", fontSize = 20.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToggleChip("Live TV", st.searchLive, Modifier.focusRequester(first)) { vm.changeSearchFilter { searchLive = !searchLive } }
                ToggleChip("Movies", st.searchMovies) { vm.changeSearchFilter { searchMovies = !searchMovies } }
                ToggleChip("Series", st.searchSeries) { vm.changeSearchFilter { searchSeries = !searchSeries } }
                if (vm.sources.size > 1) {
                    ToggleChip("All playlists", st.searchAllSources) { vm.changeSearchFilter { searchAllSources = !searchAllSources } }
                }
            }
        }
    }
}
