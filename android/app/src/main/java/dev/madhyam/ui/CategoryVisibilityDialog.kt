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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.IndeterminateCheckBox
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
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
import dev.madhyam.CategoryGroup
import dev.madhyam.CategoryGroups
import dev.madhyam.Group
import dev.madhyam.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A group, or ([category]) one category inside an open group. */
private class VisibilityRow(val group: CategoryGroup, val category: Group? = null) {
    val id get() = if (category == null) "g:${group.key}" else "c:${category.name}"
}

/**
 * Hold OK on a category › Show and hide categories: every category of the page, hidden ones too,
 * in one row per prefix ("US", "UK"…). OK ticks a whole group; Right opens it to tick single
 * categories, Left closes it. Hide N hides the ticked ones that show, Show N brings back the
 * ticked hidden ones. Back from the list, or Up from the first row, reaches the buttons.
 */
@Composable
fun CategoryVisibilityDialog(vm: MainViewModel) {
    if (!vm.editingCategories) return
    var groups by remember { mutableStateOf<List<CategoryGroup>?>(null) }
    var open by remember { mutableStateOf(emptySet<String>()) }
    var ticked by remember { mutableStateOf(emptySet<String>()) }
    // Left inside a group: it closes once the focus is on its own row (a focused row that
    // disappears would drop the focus).
    var closing by remember { mutableStateOf<String?>(null) }
    val firstRow = remember { FocusRequester() }
    val buttons = remember { FocusRequester() }
    val showButton = remember { FocusRequester() }
    val list = rememberLazyListState()
    val wrap = rememberWrap()
    // Opened with OK: the release of that key must not tick the first row.
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val all = vm.allCategoriesHere()
        groups = withContext(Dispatchers.Default) { CategoryGroups.rows(all) }
        delay(80)
        runCatching { firstRow.requestFocus() }
    }
    val version = vm.settingsVersion // re-read the hidden marks when they change
    val hidden = remember(groups, version) {
        groups.orEmpty().flatMap { it.categories }.map { it.name }.filterTo(HashSet()) { vm.isCategoryHidden(it) }
    }
    val (toShow, toHide) = remember(ticked, hidden) { ticked.partition { it in hidden } }
    // One group only (a short or unusual list): its categories, without a row to open.
    val flat = groups?.size == 1
    val rows = remember(groups, open) {
        groups.orEmpty().flatMap { g ->
            val inside = if (flat || g.key in open) g.categories.map { VisibilityRow(g, it) } else emptyList()
            if (flat) inside else listOf(VisibilityRow(g)) + inside
        }
    }

    // With something ticked, Back in the list goes to Hide and Show first (the top can be 70 rows away).
    var inList by remember { mutableStateOf(false) }
    fun back() {
        if (inList && ticked.isNotEmpty()) {
            runCatching { (if (toHide.isEmpty()) showButton else buttons).requestFocus() }
        } else {
            vm.editingCategories = false
        }
    }
    Dialog(onDismissRequest = { back() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.width(640.dp).background(Panel, RoundedCornerShape(16.dp)).padding(20.dp)
                .onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) armed = true
                    false
                },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Show and hide categories", fontSize = 20.sp)
            Text(
                (if (flat) "OK ticks" else "OK ticks a whole group · Right opens it, Left closes it") +
                    if (ticked.isEmpty()) " · Back closes" else " · ${ticked.size} ticked: Back for the buttons",
                color = Muted, fontSize = 12.sp,
            )
            // The buttons are the top of the column: Up from them wraps to the last row.
            Row(
                Modifier.onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP && rows.isNotEmpty()) {
                        wrap.focus { rows.lastIndex.also { list.scrollToItem(it) } }
                        true
                    } else {
                        false
                    }
                },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = { if (armed && toHide.isNotEmpty()) vm.applyCategoryChoice(toHide, emptyList()) },
                    modifier = Modifier.focusRequester(buttons),
                ) { Text("Hide ${toHide.size}") }
                Button(
                    onClick = { if (armed && toShow.isNotEmpty()) vm.applyCategoryChoice(emptyList(), toShow) },
                    modifier = Modifier.focusRequester(showButton),
                ) {
                    Text("Show ${toShow.size}")
                }
                Button(onClick = {
                    if (armed) {
                        vm.editingCategories = false
                        vm.keepingOnly = true
                    }
                }) { Text("Keep only…") }
                if (vm.settings.hideUndo != null) {
                    Button(onClick = {
                        if (armed) {
                            vm.editingCategories = false
                            vm.undoHide()
                        }
                    }) { Text("Undo last") }
                }
                Button(onClick = { if (armed) vm.editingCategories = false }) { Text("Close") }
            }
            if (groups == null) Text("Loading categories…", color = Muted, fontSize = 14.sp)
            LazyColumn(
                Modifier.heightIn(max = 380.dp).onFocusChanged { inList = it.hasFocus }.wrapColumn(
                    onTop = { runCatching { buttons.requestFocus() } },
                    onBottom = { wrap.focus { list.scrollToItem(0); 0 } },
                ),
                state = list,
            ) {
                itemsIndexed(rows, key = { _, r -> r.id }, contentType = { _, r -> r.category == null }) { i, row ->
                    val key = row.group.key
                    val c = row.category
                    val isOpen = key in open
                    val names = remember(row) { if (c != null) listOf(c.name) else row.group.categories.map { it.name } }
                    val on = names.count { it in ticked }
                    val away = names.count { it in hidden }
                    ListItem(
                        selected = false,
                        onClick = {
                            if (armed) ticked = if (on == names.size) ticked - names.toSet() else ticked + names
                        },
                        modifier = (if (i == 0) Modifier.focusRequester(firstRow) else Modifier).then(wrap.at(i))
                            .padding(start = if (c != null && !flat) 28.dp else 0.dp)
                            .onFocusChanged {
                                if (it.isFocused && c == null && closing == key) {
                                    closing = null
                                    open = open - key
                                }
                            }
                            .onPreviewKeyEvent { ev ->
                                val code = ev.nativeKeyEvent.keyCode
                                val right = code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                                if (!right && code != android.view.KeyEvent.KEYCODE_DPAD_LEFT) return@onPreviewKeyEvent false
                                if (ev.type == KeyEventType.KeyDown && !flat) when {
                                    right -> if (c == null) open = open + key
                                    c == null -> open = open - key
                                    else -> {
                                        closing = key
                                        val at = rows.indexOfFirst { it.category == null && it.group.key == key }
                                        wrap.focus {
                                            if (list.layoutInfo.visibleItemsInfo.none { it.index == at }) list.scrollToItem(at)
                                            at
                                        }
                                    }
                                }
                                true // Left and Right stay in the list
                            },
                        leadingContent = {
                            Icon(
                                when (on) {
                                    0 -> Icons.Filled.CheckBoxOutlineBlank
                                    names.size -> Icons.Filled.CheckBox
                                    else -> Icons.Filled.IndeterminateCheckBox
                                },
                                contentDescription = if (on == 0) null else if (on == names.size) "Ticked" else "Partly ticked",
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        headlineContent = {
                            Text(
                                c?.name ?: key, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
                                color = if (away == names.size) RowMuted else Color.Unspecified,
                            )
                        },
                        supportingContent = if (c != null || row.group.languages.isEmpty() || row.group.languages == "$key ${names.size}") null else {
                            { Text(row.group.languages, color = RowMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (away > 0) Text(if (c != null || away == names.size) "Hidden  " else "$away hidden  ", color = RowAccent, fontSize = 12.sp)
                                Text("${c?.count ?: names.size}", color = RowMuted, fontSize = 12.sp)
                                if (c == null) {
                                    Icon(
                                        if (isOpen) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = if (isOpen) "Open" else "Closed",
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}
