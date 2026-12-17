package dev.madhyam.ui

import androidx.compose.foundation.lazy.itemsIndexed
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.filled.Coffee
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Switch
import androidx.tv.material3.Text
import dev.madhyam.Account
import dev.madhyam.Brand
import dev.madhyam.FreeTv
import dev.madhyam.Group
import dev.madhyam.MainViewModel
import dev.madhyam.Source

private enum class Page(val label: String) {
    Playlists("Playlists"),
    FreeTv("Free TV"),
    Appearance("Appearance"),
    Home("Home"),
    Live("Live TV"),
    Categories("Categories"),
    Playback("Playback"),
    Guide("Guide"),
    Online("Online services"),
    Parental("Parental controls"),
    About("About"),
}

/**
 * Settings (same style as Windows): sections on the left, rows of
 * "title + description … value" on the right. OK on a row toggles or cycles its value.
 *
 * Moving the focus down the sections shows a section only once the focus rests on it (so walking
 * past Categories doesn't build it); OK or Right opens it at once and puts the focus on its first row.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SettingsScreen(vm: MainViewModel) {
    var page by remember { mutableStateOf(Page.Playlists) }
    var openSource by remember { mutableStateOf<Source?>(null) }
    var editing by remember { mutableStateOf(false) }
    var styling by remember { mutableStateOf(false) } // Playback › Subtitle style
    // Back from a playlist's page: focus its row again (the page that had the focus is gone).
    val returnTo = remember { FocusRequester() }
    var lastOpened by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(openSource) {
        if (openSource == null && lastOpened != null) {
            kotlinx.coroutines.delay(60)
            runCatching { returnTo.requestFocus() }
        }
        lastOpened = openSource?.id ?: lastOpened
    }
    val currentPage = remember { FocusRequester() }
    // Entering the page from the left lands on its first row, not the row nearest the section.
    val pageFirst = remember { FocusRequester() }
    var enterPage by remember { mutableStateOf(0) }
    LaunchedEffect(enterPage) {
        if (enterPage == 0) return@LaunchedEffect
        kotlinx.coroutines.delay(60)
        runCatching { pageFirst.requestFocus() }
    }
    fun open(p: Page, fromFocus: Boolean = false) {
        if (page == p) return
        // Parental controls need the PIN once they are on; resting the focus on it doesn't ask.
        if (p == Page.Parental && vm.parentalActive && !vm.unlocked) {
            if (!fromFocus) vm.withPin("Enter the PIN to open Parental controls") { open(p) }
            return
        }
        page = p
        openSource = null
        editing = false
        styling = false
    }
    var resting by remember { mutableStateOf<Page?>(null) }
    LaunchedEffect(resting) {
        val p = resting ?: return@LaunchedEffect
        kotlinx.coroutines.delay(400)
        open(p, fromFocus = true)
    }

    BackHandler(enabled = openSource != null) {
        if (editing) editing = false else openSource = null
    }
    BackHandler(enabled = styling) { styling = false }

    val sideWrap = rememberWrap()
    val side = androidx.compose.foundation.lazy.rememberLazyListState()
    val pageWrap = rememberWrapByMoving()
    Row(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.width(220.dp).fillMaxHeight().background(Panel.copy(alpha = 0.55f)).padding(vertical = 16.dp, horizontal = 8.dp)
                .wrapColumn(
                    onTop = { sideWrap.focus { Page.entries.size.also { side.scrollToItem(it) } } },
                    onBottom = { sideWrap.focus { side.scrollToItem(0); 1 } },
                )
                // Entering lands on the open page: a row resting under the focus opens its page.
                .focusRestorer(currentPage),
            state = side,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item { Text("Settings", fontSize = 24.sp, modifier = Modifier.padding(start = 12.dp, bottom = 12.dp)) }
            itemsIndexed(Page.entries) { i, p ->
                ListItem(
                    selected = page == p,
                    onClick = {
                        resting = null
                        open(p)
                        enterPage++
                    },
                    modifier = (if (page == p) Modifier.focusRequester(currentPage) else Modifier)
                        .then(sideWrap.at(i + 1))
                        .onFocusChanged {
                            if (it.isFocused) resting = if (page != p) p else null
                            else if (resting == p) resting = null
                        }
                        .onPreviewKeyEvent {
                            // Right before the section showed: open it and go to its first row.
                            if (it.type != KeyEventType.KeyDown || it.nativeKeyEvent.keyCode != AndroidKeyEvent.KEYCODE_DPAD_RIGHT || page == p) {
                                return@onPreviewKeyEvent false
                            }
                            resting = null
                            open(p)
                            enterPage++
                            true
                        },
                    headlineContent = { Text(p.label) },
                )
            }
        }
        Column(
            Modifier.weight(1f).fillMaxHeight().padding(horizontal = 28.dp, vertical = 16.dp)
                .wrapByMoving(pageWrap),
        ) {
            val src = openSource?.let { o -> vm.sources.firstOrNull { it.id == o.id } }
            // A new page starts at the top, with no memory of the last page's focused row.
            key(page) {
                Box(Modifier.focusRequester(pageFirst)) {
                    when {
                        page == Page.Playlists && src != null && editing -> EditSource(vm, src) { editing = false }
                        page == Page.Playlists && src != null -> SourceDetails(vm, src, onEdit = { editing = true }, onRemoved = { openSource = null })
                        page == Page.Categories -> CategoriesPage(vm)
                        page == Page.Parental -> ParentalPage(vm)
                        page == Page.Playback && styling -> SubtitleStylePage(vm)
                        else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            when (page) {
                                Page.Playlists -> playlists(vm, returnTo, lastOpened) { openSource = it }
                                Page.FreeTv -> freeTv(vm)
                                Page.Appearance -> appearance(vm)
                                Page.Home -> home(vm)
                                Page.Live -> live(vm)
                                Page.Categories, Page.Parental -> {}
                                Page.Playback -> playback(vm) { styling = true }
                                Page.Guide -> guide(vm)
                                Page.Online -> item { OnlinePage(vm) }
                                Page.About -> about(vm)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------- rows

@Composable
internal fun SwitchRow(title: String, desc: String, on: Boolean, onToggle: (Boolean) -> Unit) {
    ListItem(
        selected = false,
        onClick = { onToggle(!on) },
        headlineContent = { Text(title) },
        supportingContent = { Text(desc, color = RowMuted, fontSize = 12.sp) },
        trailingContent = { Switch(checked = on, onCheckedChange = null) },
    )
}

/** OK cycles through [options] (value → label). */
@Composable
internal fun <T> ChoiceRow(title: String, desc: String, value: T, options: List<Pair<T, String>>, onPick: (T) -> Unit) {
    val i = options.indexOfFirst { it.first == value }.coerceAtLeast(0)
    ListItem(
        selected = false,
        onClick = { onPick(options[(i + 1) % options.size].first) },
        headlineContent = { Text(title) },
        supportingContent = { Text(desc, color = RowMuted, fontSize = 12.sp) },
        trailingContent = { Text(options[i].second, color = RowAccent) },
    )
}

@Composable
internal fun ActionRow(title: String, desc: String? = null, value: String? = null, modifier: Modifier = Modifier, onClick: () -> Unit) {
    ListItem(
        selected = false,
        onClick = onClick,
        modifier = modifier,
        headlineContent = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = desc?.let { { Text(it, color = RowMuted, fontSize = 12.sp, maxLines = 2) } },
        trailingContent = value?.let { { Text(it, color = RowMuted, fontSize = 13.sp) } },
    )
}

private fun Source.describe(): String = when {
    isFreeTv -> "Free TV · iptv-org"
    isXtream -> "Xtream Codes · $username"
    else -> "M3U · $location"
}

// ------------------------------------------------------------------ pages

private fun LazyListScope.playlists(vm: MainViewModel, returnTo: FocusRequester, lastOpened: Int?, open: (Source) -> Unit) {
    item { SectionTitle("Playlists", "OK on a playlist to refresh, edit or remove it") }
    items(vm.sources, key = { it.id }) { s ->
        ActionRow(
            s.name, s.describe(), if (s.updatedAt > 0) "Updated ${date(s.updatedAt)}" else null,
            modifier = if (s.id == lastOpened) Modifier.focusRequester(returnTo) else Modifier,
        ) { open(s) }
    }
    item { ActionRow("Add playlist", "Xtream Codes login or M3U playlist URL") { vm.showSetup() } }
}

@Composable
private fun SourceDetails(vm: MainViewModel, s: Source, onEdit: () -> Unit, onRemoved: () -> Unit) {
    var account by remember(s.id) { mutableStateOf<Account?>(null) }
    var accountError by remember(s.id) { mutableStateOf<String?>(null) }
    var confirmRemove by remember(s.id) { mutableStateOf(false) }
    var testResult by remember(s.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // The row that opened this page is gone: put the focus on the first action, not back on the rail.
    val first = remember { FocusRequester() }
    LaunchedEffect(s.id) {
        kotlinx.coroutines.delay(60)
        runCatching { first.requestFocus() }
    }
    if (s.isXtream) {
        LaunchedEffect(s.id) {
            try {
                account = vm.account(s)
            } catch (e: Exception) {
                accountError = e.message ?: "Account information unavailable."
            }
        }
    }
    LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item { SectionTitle(s.name, s.describe()) }
        if (s.isXtream) {
            item {
                val a = account
                Text(
                    when {
                        a != null -> buildString {
                            append("Account ${a.status.ifBlank { "unknown" }}")
                            if (a.isTrial) append(" (trial)")
                            a.expires?.let { append(" · expires ${date(it)}") }
                            if (a.maxConnections > 0) append(" · connections ${a.activeConnections} / ${a.maxConnections}")
                        }
                        accountError != null -> accountError!!
                        else -> "Checking the account…"
                    },
                    color = if (accountError != null) ErrorRed else Muted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(start = 12.dp, bottom = 8.dp),
                )
            }
        }
        item { ActionRow("Refresh playlist", "Download channels, films and series again", modifier = Modifier.focusRequester(first)) { vm.refreshSource(s) } }
        item { ActionRow("Update guide", "Download the programme guide (EPG) again") { vm.refreshGuide(s) } }
        item {
            ActionRow("Test connection", testResult ?: "Check that the playlist answers, and how fast") {
                testResult = "Testing…"
                scope.launch { testResult = vm.testConnection(s) }
            }
        }
        if (!s.isFreeTv) item { ActionRow("Edit", "Name, address and login") { onEdit() } }
        item {
            ActionRow("Remove playlist", "Removes its channels, favorites stay for when it comes back") { confirmRemove = true }
        }
    }
    if (confirmRemove) {
        ConfirmDialog(
            "Remove “${s.name}”?",
            "Its channels, movies and series are removed from ${Brand.NAME}. You can add the playlist again later.",
            "Remove",
            onConfirm = {
                vm.removeSource(s)
                onRemoved()
            },
            onDismiss = { confirmRemove = false },
        )
    }
}

@Composable
private fun EditSource(vm: MainViewModel, s: Source, onDone: () -> Unit) {
    var name by remember(s.id) { mutableStateOf(s.name) }
    var location by remember(s.id) { mutableStateOf(s.location) }
    var server by remember(s.id) { mutableStateOf(s.location) }
    var user by remember(s.id) { mutableStateOf(s.username) }
    var pass by remember(s.id) { mutableStateOf("") }
    var ua by remember(s.id) { mutableStateOf(vm.settings.sourceUserAgent[s.id].orEmpty()) }
    // Focus the Save button rather than a field (a focused field would open the keyboard at once).
    val save = remember { FocusRequester() }
    LaunchedEffect(s.id) {
        kotlinx.coroutines.delay(60)
        runCatching { save.requestFocus() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Edit ${s.name}", "Leave the password empty to keep the current one")
        Field("Name", name) { name = it }
        if (s.isXtream) {
            Field("Server", server, KeyboardType.Uri) { server = it }
            Field("Username", user) { user = it }
            Field("Password (unchanged if empty)", pass, KeyboardType.Password, secret = true) { pass = it }
        } else {
            Field("Playlist URL", location, KeyboardType.Uri) { location = it }
        }
        // Some providers only answer a particular player (Windows: per-playlist user agent).
        Field("User agent (optional)", ua) { ua = it }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(modifier = Modifier.focusRequester(save), onClick = {
                vm.setSourceUserAgent(s, ua)
                if (s.isXtream) vm.updateSource(s, name, null, server, user, pass) else vm.updateSource(s, name, location, null, null, null)
                onDone()
            }) { Text("Save and refresh") }
            OutlinedButton(onClick = onDone) { Text("Cancel") }
        }
    }
}

/**
 * A text setting the TV way: a row that shows the value; OK opens an editor with the
 * keyboard. (A bare text field opens the keyboard as soon as the focus passes over it, and
 * the remote then types instead of moving.)
 */
@Composable
fun Field(label: String, value: String, type: KeyboardType = KeyboardType.Text, secret: Boolean = false, onChange: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    ListItem(
        selected = false,
        onClick = { editing = true },
        modifier = Modifier.width(560.dp),
        headlineContent = { Text(label, fontSize = 13.sp, color = RowMuted) },
        supportingContent = {
            Text(
                when {
                    value.isEmpty() -> "Not set · OK to type"
                    secret -> "•".repeat(value.length.coerceAtMost(12))
                    else -> value
                },
                fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        },
    )
    if (editing) TextEditDialog(label, value, type, secret, onDone = { onChange(it) }) { editing = false }
}

/** Edit one line of text: the field has the focus (and the keyboard) at once; OK or Save keeps it. */
@Composable
internal fun TextEditDialog(label: String, initial: String, type: KeyboardType, secret: Boolean, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(100)
        runCatching { field.requestFocus() }
    }
    fun save() {
        onDone(text)
        onDismiss()
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(620.dp).background(Panel, androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(label, fontSize = 20.sp)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() }),
                modifier = Modifier.fillMaxWidth().focusRequester(field).tvTextField(atStart = { text.isEmpty() }),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { save() }) { Text("Save") }
                OutlinedButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    }
}

private fun LazyListScope.freeTv(vm: MainViewModel) {
    val on = vm.sources.any { it.isFreeTv }
    item {
        SectionTitle("Free TV", "Public channels collected by iptv-org (github.com/iptv-org/iptv)")
    }
    item {
        SwitchRow("Free TV channels", "Adds a \"${FreeTv.NAME}\" playlist with thousands of free channels", on) { vm.setFreeTv(it) }
    }
    if (on) {
        item {
            ChoiceRow(
                "Group channels by", "Also switchable at the top of the category list in Live TV",
                vm.settings.freeTvGroupBy, listOf("category" to "Categories", "country" to "Countries"),
            ) { by ->
                vm.changeSettings { freeTvGroupBy = by }
                if (vm.source?.isFreeTv == true) vm.groupLiveBy(by)
            }
        }
        item { Text("To hide countries, open Settings › Categories and choose \"Countries\".", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(12.dp)) }
    }
}

private fun LazyListScope.live(vm: MainViewModel) {
    val st = vm.settings
    item { SectionTitle("Live TV") }
    item {
        SwitchRow("Play in the preview first", "OK plays a channel in the small window; OK again goes full screen. Off: straight to full screen", st.previewOnSelect) {
            vm.changeSettings { previewOnSelect = it }
        }
    }
    item { SwitchRow("Channel numbers", "Show the position of each channel in the list", st.showNumbers) { vm.changeSettings { showNumbers = it } } }
    item {
        SwitchRow("Sort channels A–Z", "Off keeps the provider's order", st.liveSortAz) {
            vm.changeSettings { liveSortAz = it }
            vm.selectSection(vm.section)
        }
    }
    item { SwitchRow("Hide name prefixes", "\"UK: BBC One\" becomes \"BBC One\"", st.stripPrefixes) { vm.changeSettings { stripPrefixes = it } } }
    item {
        ChoiceRow(
            "Start in", "The page ${Brand.NAME} opens with",
            st.startupSection,
            listOf("Last" to "Last page", "Home" to "Home", "Live" to "Live TV", "Movies" to "Movies", "Series" to "Series", "Favorites" to "Favorites", "Recent" to "Recent"),
        ) { vm.changeSettings { startupSection = it } }
    }
}

/**
 * Show or hide the categories of the current playlist. One lazy row per category: a big
 * playlist has hundreds, and composing them all at once froze the TV until it ran out of memory.
 */
@Composable
private fun CategoriesPage(vm: MainViewModel) {
    val s = vm.source ?: run {
        Text("Add a playlist first.", color = Muted)
        return
    }
    val kinds = buildList {
        add("live" to "Live TV")
        add("movie" to "Movies")
        add("series" to "Series")
        if (s.isFreeTv) add("live:country" to "Countries")
    }
    var kind by remember(s.id) { mutableStateOf("live") }
    var groups by remember(s.id, kind) { mutableStateOf<List<Group>?>(null) }
    LaunchedEffect(s.id, kind) {
        groups = if (kind == "live:country") vm.groupsOf(s, "live", FreeTv.COUNTRY_FIELD) else vm.groupsOf(s, kind)
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item { SectionTitle("Categories of ${s.name}", "Hidden categories disappear from the list and from \"All\"") }
        item { ChoiceRow("Show categories of", "OK to switch", kind, kinds) { kind = it } }
        item {
            val orderKey = kind.substringBefore(':')
            // categorySort is a plain map: settingsVersion makes this row follow its changes.
            val order = vm.settingsVersion.let { vm.settings.categorySort[orderKey] } ?: if (kind == "live:country") "name_asc" else "provider"
            ChoiceRow(
                "Order", "How the category list is sorted (for every playlist)", order,
                listOf("provider" to "Provider order", "name_asc" to "A to Z", "name_desc" to "Z to A"),
            ) { vm.setCategoryOrder(orderKey, it) }
        }
        if (vm.settingsVersion.let { vm.settings.keepRules.isNotEmpty() }) {
            item {
                SwitchRow("Hide new categories too", "After a refresh, in the groups that Keep only… hid", vm.settings.keepRulesHideNew) {
                    vm.changeSettings { keepRulesHideNew = it }
                }
            }
        }
        val list = groups
        when {
            list == null -> item { Text("Loading categories…", color = Muted, modifier = Modifier.padding(12.dp)) }
            list.isEmpty() -> item { Text("No categories.", color = Muted, modifier = Modifier.padding(12.dp)) }
            else -> items(list) { g ->
                val k = kind
                val shown = vm.settingsVersion.let { !vm.settings.isHidden(s.id, k, g.name) }
                SwitchRow(g.name, "${g.count} items", shown) { on -> vm.setHidden(s, k, g.name, !on) }
            }
        }
    }
}

private fun LazyListScope.playback(vm: MainViewModel, openStyle: () -> Unit) {
    val st = vm.settings
    item { SectionTitle("Playback") }
    item {
        ActionRow("Subtitle style", "Size in points, font, colours, background, edges and position, with a preview",
            "${st.subFontPt} pt · ${st.subTextColor}") { openStyle() }
    }
    item {
        ChoiceRow(
            "Live stream format", "Xtream live channels: Auto uses what the panel lists; try the other one if channels stutter",
            st.liveFormat, listOf("Auto" to "Auto", "TS" to "MPEG-TS", "HLS" to "HLS (m3u8)"),
        ) { vm.changeSettings { liveFormat = it } }
    }
    item {
        ChoiceRow(
            "Buffer before playing", "Longer is steadier on slow networks but starts later. Applies after restarting ${Brand.NAME}",
            st.bufferMs, listOf(800 to "0.8 s", 1500 to "1.5 s", 3000 to "3 s", 6000 to "6 s"),
        ) { vm.changeSettings { bufferMs = it } }
    }
    item { SwitchRow("Resume films and episodes", "Continue where you stopped", st.resumePlayback) { vm.changeSettings { resumePlayback = it } } }
    item {
        SwitchRow("Subtitles", "Show subtitles when the stream has them", st.showSubtitles) {
            vm.changeSettings { showSubtitles = it }
            vm.playback.applyTrackPreferences()
        }
    }
    item {
        PickRow("Preferred audio language", "Used when a stream has several audio tracks", st.audioLanguage, LANGUAGES) {
            vm.changeSettings { audioLanguage = it }
            vm.playback.applyTrackPreferences()
        }
    }
    item {
        PickRow("Preferred subtitle language", "Used when a stream has several subtitle tracks", st.subtitleLanguage, LANGUAGES) {
            vm.changeSettings { subtitleLanguage = it }
            vm.playback.applyTrackPreferences()
        }
    }
    item {
        Text(
            "During playback press OK or Menu for audio, subtitles (and their style), speed and picture size.",
            color = Muted, fontSize = 12.sp, modifier = Modifier.padding(12.dp),
        )
    }
}

/** Language choices for the preferred-track settings: ISO 639-1 code → name. */
private val LANGUAGES = listOf(
    "" to "Stream default", "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German",
    "it" to "Italian", "pt" to "Portuguese", "nl" to "Dutch", "pl" to "Polish", "tr" to "Turkish",
    "ru" to "Russian", "uk" to "Ukrainian", "ar" to "Arabic", "hi" to "Hindi", "ne" to "Nepali",
    "bn" to "Bengali", "ur" to "Urdu", "zh" to "Chinese", "ja" to "Japanese", "ko" to "Korean",
)

private fun LazyListScope.guide(vm: MainViewModel) {
    val st = vm.settings
    @Suppress("UNUSED_EXPRESSION") vm.settingsVersion // the extra guide URLs are a plain list: rebuild the rows when it changes
    item { SectionTitle("Guide (EPG)") }
    item {
        ChoiceRow(
            "Update guides every", "Checked when ${Brand.NAME} starts",
            st.epgRefreshHours, listOf(6 to "6 hours", 12 to "12 hours", 24 to "24 hours", 48 to "2 days"),
        ) { vm.changeSettings { epgRefreshHours = it } }
    }
    item {
        PickRow(
            "Time offset", "Moves every programme when the guide is early or late (positive = later)",
            st.epgOffsetMinutes, OFFSETS.map { it to offsetLabel(it) },
        ) { vm.setEpgOffset(it) }
    }
    items(vm.sources, key = { it.id }) { s -> ActionRow("Update the guide of ${s.name}") { vm.refreshGuide(s) } }
    item { SectionTitle("Extra guide URLs", "XMLTV guides added to every playlist (.xml or .xml.gz)") }
    items(st.extraEpgUrls.toList(), key = { "epg:$it" }) { url -> ExtraEpgRow(vm, url) }
    item { Field("Add a guide URL", "") { vm.addExtraEpg(it) } }
    if (st.extraEpgUrls.isNotEmpty()) item { ActionRow("Update extra guides now") { vm.refreshExtraGuides() } }
}

/** One extra guide URL; OK asks before removing it. */
@Composable
private fun ExtraEpgRow(vm: MainViewModel, url: String) {
    var confirm by remember(url) { mutableStateOf(false) }
    ActionRow(url, "OK to remove") { confirm = true }
    if (confirm) {
        ConfirmDialog("Remove this guide?", url, "Remove", onConfirm = { vm.removeExtraEpg(url) }, onDismiss = { confirm = false })
    }
}

private val OFFSETS = (-24..24).map { it * 30 } // −12 h … +12 h in half hours

private fun offsetLabel(min: Int): String = when {
    min == 0 -> "None"
    min % 60 == 0 -> "%+d h".format(min / 60)
    else -> "%+.1f h".format(min / 60f)
}

private fun LazyListScope.about(vm: MainViewModel) {
    item { AboutRows(vm) }
}

@Composable
private fun AboutRows(vm: MainViewModel) {
    val ctx = LocalContext.current
    var confirmClear by remember { mutableStateOf(false) }
    var coffee by remember { mutableStateOf(false) }
    val version = remember {
        try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
        } catch (_: Exception) {
            "?"
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle("About ${Brand.NAME} · ${Brand.NATIVE_NAME}")
        ActionRow("Version", value = version) {}
        ActionRow("Engine (madhyam-core)", value = vm.engineVersion) {}
        ActionRow("Clear watch history", "Empties the Recent list") { confirmClear = true }
        if (confirmClear) {
            ConfirmDialog(
                "Clear watch history?",
                "Everything is removed from Recent. Favorites and resume positions are kept.",
                "Clear history",
                onConfirm = { vm.clearHistory() },
                onDismiss = { confirmClear = false },
            )
        }
        ListItem(
            selected = false,
            onClick = { coffee = true },
            leadingContent = { androidx.tv.material3.Icon(androidx.compose.material.icons.Icons.Filled.Coffee, contentDescription = null) },
            headlineContent = { Text("Buy me a coffee") },
            supportingContent = { Text(COFFEE_TEXT, color = RowMuted, fontSize = 12.sp) },
            trailingContent = { Text("QR code", color = RowMuted, fontSize = 13.sp) },
        )
        Text(
            "${Brand.NAME} plays your own playlists and ships with no channels. Free TV channels come from iptv-org.",
            color = Muted, fontSize = 12.sp, modifier = Modifier.padding(12.dp),
        )
    }
    if (coffee) CoffeeDialog { coffee = false }
}

/** OK opens a list of [options] to pick from (for long lists such as languages). */
@Composable
internal fun <T> PickRow(title: String, desc: String, value: T, options: List<Pair<T, String>>, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ListItem(
        selected = false,
        onClick = { open = true },
        headlineContent = { Text(title) },
        supportingContent = { Text(desc, color = RowMuted, fontSize = 12.sp) },
        trailingContent = { Text(options.firstOrNull { it.first == value }?.second ?: value.toString(), color = RowAccent) },
    )
    if (open) PickerDialog(title, options, value, onPick) { open = false }
}

/** API keys for IMDb / Rotten Tomatoes ratings (OMDb) and subtitle search (OpenSubtitles). */
@Composable
private fun OnlinePage(vm: MainViewModel) {
    val st = vm.settings
    var omdb by remember { mutableStateOf(st.omdbApiKey) }
    var osKey by remember { mutableStateOf(st.osApiKey) }
    var osUser by remember { mutableStateOf(st.osUsername) }
    var osPass by remember { mutableStateOf("") }
    var osLangs by remember { mutableStateOf(st.osLanguages) }
    val hasPassword = remember(vm.settingsVersion) { vm.openSubtitlesPassword.isNotEmpty() }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle("Online services", "Optional. Free keys; nothing is sent anywhere without one")
        Text("IMDb and Rotten Tomatoes ratings on film and series pages", fontSize = 15.sp)
        Text("Get a free key at omdbapi.com/apikey.aspx", color = Muted, fontSize = 12.sp)
        Field("OMDb API key", omdb) {
            omdb = it
            vm.changeSettings { omdbApiKey = it.trim() }
        }
        Spacer(Modifier.height(8.dp))
        Text("Subtitle search (Find subtitles in the player)", fontSize = 15.sp)
        Text("API key from opensubtitles.com › Consumers. Logging in raises the daily download limit.", color = Muted, fontSize = 12.sp)
        Field("OpenSubtitles API key", osKey) {
            osKey = it
            vm.changeSettings { osApiKey = it.trim() }
        }
        Field("Username (optional)", osUser) {
            osUser = it
            vm.changeSettings { osUsername = it.trim() }
        }
        Field(if (hasPassword) "Password (saved, type to replace)" else "Password (optional)", osPass, KeyboardType.Password, secret = true) {
            osPass = it
            vm.openSubtitlesPassword = it
        }
        Field("Languages, e.g. en,es,ne", osLangs) {
            osLangs = it
            vm.changeSettings { osLanguages = it.replace(" ", "") }
        }
    }
}

private fun LazyListScope.home(vm: MainViewModel) {
    val st = vm.settings
    item { SectionTitle("Home", "Choose the rows the Home page shows") }
    item { SwitchRow("Continue watching banner", "The film or episode you watched last, large at the top", st.dashHero) { vm.changeSettings { dashHero = it } } }
    item { SwitchRow("Continue watching", "Films and episodes you started", st.dashContinue) { vm.changeSettings { dashContinue = it } } }
    item { SwitchRow("Favorite channels", "Live channels you starred", st.dashLiveFavorites) { vm.changeSettings { dashLiveFavorites = it } } }
    item { SwitchRow("Recently watched channels", "The last live channels you watched", st.dashRecentLive) { vm.changeSettings { dashRecentLive = it } } }
    item { SwitchRow("Favorite movies and series", "Films and series you starred", st.dashFavoriteVod) { vm.changeSettings { dashFavoriteVod = it } } }
    item { SwitchRow("Recently added", "Newest films and series of the playlist (Xtream sends the dates)", st.dashRecentlyAdded) { vm.changeSettings { dashRecentlyAdded = it } } }
}

private fun LazyListScope.appearance(vm: MainViewModel) {
    val st = vm.settings
    item { SectionTitle("Appearance") }
    item {
        ChoiceRow("Theme", "Charcoal is the dark theme; Custom builds one from your colour", st.theme,
            listOf("Dark" to "Charcoal", "Navy" to "Navy & Crimson", "Light" to "Light", "System" to "Follow the TV", "Custom" to "Custom")) { vm.changeSettings { theme = it } }
    }
    item {
        var picking by remember { mutableStateOf(false) }
        ActionRow("Custom colour", "Pick any colour; the Custom theme is built from it", "${colorName(st.customColor)} · ${if (st.customLight) "Light" else "Dark"}") {
            picking = true
        }
        if (picking) {
            ColorPickerDialog(st.customColor, st.customLight, onDone = { c, light ->
                vm.changeSettings {
                    customColor = c
                    customLight = light
                    theme = "Custom"
                }
            }) { picking = false }
        }
    }
    item {
        ChoiceRow("Cover size", "Posters in Movies, Series, Search and Home", st.coverSize,
            listOf("Tiny" to "Tiny", "Extra small" to "Extra small", "Small" to "Small", "Medium" to "Medium", "Large" to "Large")) { vm.changeSettings { coverSize = it } }
    }
    item {
        SwitchRow("Titles under covers", "Off shows the title only on the focused poster", st.titlesUnderCovers) {
            vm.changeSettings { titlesUnderCovers = it }
        }
    }
}
