package dev.madhyam.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Button
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import dev.madhyam.CategoryGroups
import dev.madhyam.MainViewModel
import kotlinx.coroutines.delay

/**
 * Keep only…: tick the languages (or countries and other groups) to keep; everything else is
 * hidden in one go, on this page or in Live TV, Movies and Series together. The line above the
 * buttons counts what goes in each section before anything changes.
 */
@Composable
fun KeepOnlyDialog(vm: MainViewModel) {
    if (!vm.keepingOnly) return
    var sections by remember { mutableStateOf<List<MainViewModel.KeepSection>?>(null) }
    var byLanguage by remember { mutableStateOf(true) }
    var everywhere by remember { mutableStateOf(false) }
    // To start with: the languages of the search page, Nepali (often a single category, which would
    // be last in the list and hidden unnoticed) and Other (what can't be told is not hidden unasked).
    // They are the first rows.
    var languages by remember { mutableStateOf(vm.settings.searchLanguages + "Nepali" + CategoryGroups.OTHER) }
    var groups by remember { mutableStateOf(emptySet<String>()) }
    val firstRow = remember { FocusRequester() }
    val buttons = remember { FocusRequester() }
    val list = rememberLazyListState()
    val wrap = rememberWrap()
    var armed by remember { mutableStateOf(false) } // see CategoryVisibilityDialog
    LaunchedEffect(Unit) {
        sections = vm.keepSections()
        delay(80)
        runCatching { firstRow.requestFocus() }
    }
    val here = vm.section
    val chosen = remember(sections, everywhere) { sections.orEmpty().filter { everywhere || it.section == here } }
    val keep = if (byLanguage) languages else groups
    // The ones ticked at the start first, then the biggest; ticking moves nothing.
    val rows = remember(chosen, byLanguage) {
        val counts = chosen.flatMap { it.keys(byLanguage).values }.groupingBy { it }.eachCount()
        counts.entries.sortedWith(compareBy({ it.key !in keep }, { -it.value })).map { it.key to it.value }
    }
    val version = vm.settingsVersion
    val hides = remember(chosen, byLanguage, keep, version) { chosen.map { it.section.label to vm.keepOnlyHides(it, byLanguage, keep).size } }
    val none = rows.none { it.first in keep }

    Dialog(onDismissRequest = { vm.keepingOnly = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.width(640.dp).background(Panel, RoundedCornerShape(16.dp)).padding(20.dp)
                .onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) armed = true
                    false
                },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Keep only…", fontSize = 20.sp)
            Text("Tick what to keep; the rest is hidden. What you hid before stays hidden.", color = Muted, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToggleChip("Languages", byLanguage) { if (armed) byLanguage = true }
                ToggleChip("Countries and groups", !byLanguage) { if (armed) byLanguage = false }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToggleChip("${here.label} only", !everywhere) { if (armed) everywhere = false }
                ToggleChip("Live TV, Movies and Series", everywhere) { if (armed) everywhere = true }
                ToggleChip("New ones after a refresh too", vm.settings.keepRulesHideNew) {
                    if (armed) vm.changeSettings { keepRulesHideNew = !keepRulesHideNew }
                }
            }
            Text(
                when {
                    sections == null -> "Loading categories…"
                    none -> "Tick at least one to keep."
                    else -> "Will hide:  " + hides.joinToString("  ·  ") { (label, n) -> "$label $n" }
                },
                fontSize = 14.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val n = hides.sumOf { it.second }
                Button(
                    onClick = { if (armed && !none) vm.keepOnly(chosen, byLanguage, keep) },
                    modifier = Modifier.focusRequester(buttons),
                ) { Text(if (none) "Hide" else "Hide $n") }
                Button(onClick = { if (armed) vm.keepingOnly = false }) { Text("Cancel") }
            }
            LazyColumn(
                Modifier.heightIn(max = 250.dp).wrapColumn(
                    onTop = { runCatching { buttons.requestFocus() } },
                    onBottom = { wrap.focus { list.scrollToItem(0); 0 } },
                ),
                state = list,
            ) {
                itemsIndexed(rows, key = { _, r -> r.first }) { i, (key, count) ->
                    val on = key in keep
                    ListItem(
                        selected = false,
                        onClick = {
                            if (armed) {
                                val now = if (on) keep - key else keep + key
                                if (byLanguage) languages = now else groups = now
                            }
                        },
                        modifier = (if (i == 0) Modifier.focusRequester(firstRow) else Modifier).then(wrap.at(i)),
                        leadingContent = {
                            Icon(
                                if (on) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank,
                                contentDescription = if (on) "Keep" else null,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        headlineContent = {
                            Text(
                                if (key == CategoryGroups.OTHER && byLanguage) "Other (no language in the name)" else key,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
                            )
                        },
                        trailingContent = { Text("$count", color = RowMuted, fontSize = 12.sp) },
                    )
                }
            }
        }
    }
}
