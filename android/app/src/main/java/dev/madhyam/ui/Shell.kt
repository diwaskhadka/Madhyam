@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package dev.madhyam.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.DenseListItem
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import dev.madhyam.MainViewModel
import dev.madhyam.Section
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch

private val RailCollapsed = 72.dp
private val RailExpanded = 230.dp

/** The rail and the category column open and close with the same motion (see [Motion.panel]). */
fun <T> panelMotion() = Motion.panel<T>()
private val PanelMotion = panelMotion<Float>()

fun Section.icon(): ImageVector = when (this) {
    Section.Home -> Icons.Filled.Home
    Section.Live -> Icons.Filled.LiveTv
    Section.Movies -> Icons.Filled.Movie
    Section.Series -> Icons.Filled.VideoLibrary
    Section.Favorites -> Icons.Filled.Star
    Section.Recent -> Icons.Filled.History
    Section.Search -> Icons.Filled.Search
    Section.Settings -> Icons.Filled.Settings
}

/**
 * The main page: a navigation rail on the left that widens to show labels while it has the
 * focus (drawn over the page, so the page never jumps), and the selected section beside it.
 */
@Composable
fun MainShell(vm: MainViewModel) {
    var railFocused by remember { mutableStateOf(false) }
    val railFocus = remember { FocusRequester() }
    var pickPlaylist by remember { mutableStateOf(false) }
    var askExit by remember { mutableStateOf(false) }
    // Back at the top of the app asks before closing it. Pages with their own Back (details,
    // guide, Settings' playlist page) are composed later, so theirs runs first.
    // Elsewhere Back climbs one level at a time: content, categories, this rail, then here.
    BackHandler { if (railFocused) askExit = true else runCatching { railFocus.requestFocus() } }

    // At start-up nothing has the focus yet, so the first key press would be spent finding one:
    // once the page is up, put the focus where coming in from the menu would.
    val pageFocus = remember { FocusRequester() }
    var pageFocused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withTimeoutOrNull(8000) { snapshotFlow { vm.sectionLoading }.first { !it } }
        delay(400)
        if (!pageFocused && !railFocused && !vm.searchOpen && !pickPlaylist && !askExit) runCatching { pageFocus.requestFocus() }
    }

    LaunchedEffect(vm.message) {
        if (vm.message != null) {
            delay(5000)
            vm.dismissMessage()
        }
    }

    Box(Modifier.fillMaxSize()) {
        // The open rail pushes the page aside at its own size, past the right edge: moved as a
        // layer, so a big grid is not laid out again on every frame.
        val railOpen = androidx.compose.animation.core.animateFloatAsState(if (railFocused) 1f else 0f, PanelMotion, label = "page")
        // Another section fades in (250 ms). Made at 0 in the same frame as the new page.
        val sectionFade = remember(vm.section) { androidx.compose.animation.core.Animatable(0f) }
        LaunchedEffect(sectionFade) { sectionFade.animateTo(1f, androidx.compose.animation.core.tween(Motion.SECTION_FADE_MS, easing = Motion.fadeEasing)) }
        // A details page fades in over the page and out again on Back (150 ms each way).
        val detailsId = vm.details?.id
        val detailsFade = remember(detailsId) { androidx.compose.animation.core.Animatable(0f) }
        LaunchedEffect(detailsFade) { if (detailsId != null) detailsFade.animateTo(1f, androidx.compose.animation.core.tween(Motion.DETAILS_FADE_MS, easing = Motion.fadeEasing)) }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        val currentFade by androidx.compose.runtime.rememberUpdatedState(detailsFade)
        val detailsBack = remember {
            var closing = false
            val back: () -> Unit = {
                if (!closing) {
                    closing = true
                    val fade = currentFade
                    scope.launch {
                        try {
                            fade.animateTo(0f, androidx.compose.animation.core.tween(Motion.DETAILS_FADE_MS, easing = Motion.fadeEasing))
                        } finally {
                            closing = false
                        }
                        vm.closeDetails()
                    }
                }
            }
            back
        }
        Box(
            Modifier.fillMaxSize().padding(start = RailCollapsed)
                .graphicsLayer {
                    translationX = railOpen.value * (RailExpanded - RailCollapsed).toPx()
                    alpha = sectionFade.value
                }
                .onFocusChanged { pageFocused = it.hasFocus }
                .focusRequester(pageFocus)
                .focusGroup(),
        ) {
            CompositionLocalProvider(LocalRailFocus provides railFocus, LocalDetailsBack provides detailsBack, LocalBringIntoViewSpec provides ListScrollSpec) {
            // Movies and Series stay composed under a details page, hidden: Back shows the grid as
            // it was, scrolled where it was, with the focus already on the poster that was opened.
            // (Built again from scratch it opened with that row at the top, the focus fell to the
            // menu, which slid open, and then the grid scrolled back down to the poster.)
            val keepGrid = vm.section.kind != null && vm.section != Section.Live
            when {
                vm.details != null && !keepGrid -> Box(Modifier.fillMaxSize().graphicsLayer { alpha = detailsFade.value }) {
                    DetailsScreen(vm) // also a film opened from the search page
                }
                vm.section == Section.Home -> HomeScreen(vm)
                vm.section == Section.Live -> LiveScreen(vm)
                vm.section == Section.Settings -> SettingsScreen(vm)
                else -> Box(
                    Modifier.fillMaxSize()
                        // Hidden; Left, Right, Up and Down never land in it (see DetailsScreen).
                        .graphicsLayer { alpha = if (vm.details != null) 1f - detailsFade.value else 1f },
                ) { BrowseScreen(vm) }
            }
            if (vm.details != null && keepGrid) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = detailsFade.value }.background(Background)) { DetailsScreen(vm, trapFocus = true) }
            }
            }
        }
        Rail(vm, railFocus, onFocus = { railFocused = it }, expanded = railFocused, onPlaylists = { pickPlaylist = true })

        // Select multiple: how many are ticked and what the keys do.
        if (vm.selecting) {
            Box(
                Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 24.dp)
                    .background(Accent, RoundedCornerShape(24.dp))
                    .padding(horizontal = 22.dp, vertical = 10.dp),
            ) {
                Text(
                    "${vm.selectedCount} selected  ·  OK ticks  ·  hold OK for actions  ·  Back stops",
                    color = androidx.compose.ui.graphics.Color.White, fontSize = 15.sp,
                )
            }
        }

        // Status line (busy / messages), bottom right, over everything.
        val status = vm.busy ?: vm.message
        if (status != null) {
            Box(
                Modifier.align(androidx.compose.ui.Alignment.BottomEnd).padding(24.dp)
                    .background(Panel.copy(alpha = 0.95f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
            ) {
                Text(status, color = if (vm.busy != null) Accent else TextColor, fontSize = 15.sp)
            }
        }
    }

    if (pickPlaylist) PlaylistDialog(vm) { pickPlaylist = false }
    if (askExit) ExitDialog { askExit = false }
    // Hidden behind a details page opened from it, and back when that closes.
    if (vm.searchOpen && vm.details == null) SearchPage(vm)
    // After the search page, so its window opens on top of that one.
    OptionsDialog(vm)
    CategoryVisibilityDialog(vm)
    KeepOnlyDialog(vm)
    // Last, so it runs before every other Back while items are being ticked.
    BackHandler(enabled = vm.selecting) { vm.stopSelecting() }
}

/** "Exit Madhyam?" with Cancel focused, so a Back pressed once too often changes nothing. */
@Composable
private fun ExitDialog(onDismiss: () -> Unit) {
    val activity = LocalContext.current as? android.app.Activity
    val cancel = remember { FocusRequester() }
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { cancel.requestFocus() }
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(420.dp).background(Panel, RoundedCornerShape(16.dp)).padding(24.dp)
                .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown) armed = true; false },
        ) {
            Text("Exit ${dev.madhyam.Brand.NAME}?", fontSize = 22.sp)
            Text("Press Back again or choose Cancel to stay.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp, bottom = 18.dp))
            androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                androidx.tv.material3.Button(onClick = { if (armed) onDismiss() }, modifier = Modifier.focusRequester(cancel)) { Text("Cancel") }
                androidx.tv.material3.OutlinedButton(onClick = { if (armed) activity?.finish() }) { Text("Exit") }
            }
        }
    }
}

@Suppress("DEPRECATION") // FocusProperties.enter
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Rail(vm: MainViewModel, selected: FocusRequester, onFocus: (Boolean) -> Unit, expanded: Boolean, onPlaylists: () -> Unit) {
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    // Laid out once at full width while open or moving, and uncovered by a clip that moves:
    // changing its width every frame laid the nine entries out again each frame, which skipped
    // about one frame in four on a TV.
    val open = androidx.compose.animation.core.animateFloatAsState(if (expanded) 1f else 0f, panelMotion(), label = "rail")
    val wide by remember { androidx.compose.runtime.derivedStateOf { expanded || open.value > 0.001f } }
    val wrap = rememberWrap()
    Column(
        Modifier
            .width(if (wide) RailExpanded else RailCollapsed)
            .fillMaxHeight()
            .graphicsLayer {
                val w = RailCollapsed.toPx() + open.value * (RailExpanded - RailCollapsed).toPx()
                clip = true
                shape = RailClip(w)
            }
            .background(if (expanded) Panel else Background)
            .onFocusChanged { onFocus(it.hasFocus) }
            // Coming in from the side lands on the page you're on.
            .focusProperties { enter = { if (wrapMoving) FocusRequester.Default else selected } }
            // Up from the top entry goes to the bottom one and back.
            .wrapColumn(onTop = { wrap.focus { 1 } }, onBottom = { wrap.focus { 0 } })
            .padding(horizontal = 10.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RailEntry(
            icon = Icons.AutoMirrored.Filled.PlaylistPlay,
            label = vm.source?.name ?: "Playlists",
            sub = if (vm.sources.size > 1) "Switch playlist" else "Playlists",
            expanded = expanded,
            selected = false,
            onClick = onPlaylists,
            modifier = wrap.at(0),
        )
        Spacer(Modifier.height(10.dp))
        for (s in Section.entries) {
            if (s == Section.Settings) {
                Spacer(Modifier.weight(1f))
                // Parental controls: the PIN was entered; OK locks again.
                if (vm.unlocked) {
                    RailEntry(
                        icon = Icons.Filled.LockOpen,
                        label = "Unlocked",
                        sub = "OK to lock again",
                        expanded = expanded,
                        selected = false,
                        onClick = { vm.lockNow() },
                    )
                }
            }
            RailEntry(
                icon = s.icon(),
                label = s.label,
                expanded = expanded,
                selected = vm.section == s,
                modifier = (if (vm.section == s) Modifier.focusRequester(selected) else Modifier)
                    .then(if (s == Section.entries.last()) wrap.at(1) else Modifier),
                onClick = {
                    if (s == Section.Search) {
                        vm.openSearch(scoped = false)
                        return@RailEntry
                    }
                    if (vm.section != s) {
                        vm.skipChannelFocus = s == Section.Live
                        vm.selectSection(s)
                    }
                    // OK closes the rail and goes into the page, once the page has its rows: a
                    // row of a list still loading would vanish with the focus on it.
                    scope.launch {
                        withTimeoutOrNull(5000) { snapshotFlow { vm.sectionLoading }.first { !it } }
                        if (vm.section != s) return@launch // waiting for a PIN, or another entry chosen
                        withFrameNanos { }
                        withFrameNanos { }
                        vm.enteringPage = true
                        if (!focusManager.moveFocus(FocusDirection.Right)) focusManager.moveFocus(FocusDirection.Next)
                        vm.enteringPage = false
                    }
                },
            )
        }
    }
}

/** The rail's visible part: its left [width] pixels. */
private data class RailClip(val width: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density) =
        androidx.compose.ui.graphics.Outline.Rectangle(androidx.compose.ui.geometry.Rect(0f, 0f, width.coerceAtMost(size.width), size.height))
}

@Composable
private fun RailEntry(
    icon: ImageVector,
    label: String,
    expanded: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    sub: String? = null,
) {
    // Dense: nine entries have to fit a 540 dp tall TV screen.
    DenseListItem(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        leadingContent = { Icon(icon, contentDescription = label, modifier = Modifier.size(24.dp)) },
        headlineContent = {
            if (expanded) Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = if (expanded && sub != null) {
            { Text(sub, fontSize = 11.sp, color = RowMuted, maxLines = 1) }
        } else {
            null
        },
    )
}

/** Choose the playlist the pages show, or add another one. */
@Composable
private fun PlaylistDialog(vm: MainViewModel, onDismiss: () -> Unit) {
    // Start on the current playlist, and ignore the key-up of the OK that opened the dialog.
    val current = remember { FocusRequester() }
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { current.requestFocus() }
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(460.dp).background(Panel, RoundedCornerShape(16.dp)).padding(20.dp)
                .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown) armed = true; false },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Playlists", fontSize = 22.sp, modifier = Modifier.padding(bottom = 8.dp))
            LazyColumn(Modifier.fillMaxWidth().height((vm.sources.size.coerceAtMost(6) * 64).dp)) {
                items(vm.sources, key = { it.id }) { s ->
                    ListItem(
                        selected = s.id == vm.source?.id,
                        onClick = {
                            if (!armed) return@ListItem
                            vm.selectSource(s)
                            onDismiss()
                        },
                        modifier = if (s.id == vm.source?.id) Modifier.focusRequester(current) else Modifier,
                        headlineContent = { Text(s.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = {
                            Text(
                                when {
                                    s.isFreeTv -> "Free TV · iptv-org"
                                    s.isXtream -> "Xtream Codes · ${s.username}"
                                    else -> "M3U playlist"
                                },
                                fontSize = 12.sp,
                                color = RowMuted,
                            )
                        },
                    )
                }
            }
            ListItem(
                selected = false,
                onClick = {
                    onDismiss()
                    vm.showSetup()
                },
                leadingContent = { Icon(Icons.Filled.Add, contentDescription = null) },
                headlineContent = { Text("Add playlist") },
            )
        }
    }
}

@Composable
fun SectionTitle(title: String, sub: String? = null, subLines: Int = 1) {
    Column(Modifier.padding(bottom = 10.dp)) {
        Text(title, fontSize = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (sub != null) Text(sub, color = Muted, fontSize = 12.sp, lineHeight = 15.sp, maxLines = subLines, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun EmptyNote(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
        Text(text, color = Muted)
    }
}

/** The rail's entry point, so a page can send Left from its first control straight to the rail. */
val LocalRailFocus = androidx.compose.runtime.staticCompositionLocalOf { FocusRequester.Default }

/** Back on a details page: fades it out, then closes it (see MainShell). */
val LocalDetailsBack = androidx.compose.runtime.staticCompositionLocalOf<(() -> Unit)?> { null }
