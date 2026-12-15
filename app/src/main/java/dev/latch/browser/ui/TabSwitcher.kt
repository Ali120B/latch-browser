@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package dev.latch.browser.ui

import dev.latch.browser.t

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.IconButton
import androidx.compose.animation.animateColorAsState
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.offset
import dev.latch.browser.browser.Browser
import dev.latch.browser.data.Prefs
import dev.latch.browser.data.Space
import dev.latch.browser.browser.Tab
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

@Composable
fun TabSwitcher(onClose: () -> Unit, onNewTab: (Boolean) -> Unit, onSettings: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var privateMode by rememberSaveable { mutableStateOf(Browser.current?.private == true) }
    val screenW = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    // Remembered between visits; until the user picks one, tablets get the grid and phones the cards.
    val grid = when (Prefs.tabView) { 1 -> false; 2 -> true; else -> screenW >= 600 }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var newSpace by remember { mutableStateOf(false) }
    var editSpace by remember { mutableStateOf<Space?>(null) }
    var moveTab by remember { mutableStateOf<Tab?>(null) }
    val needle = query.trim()
    val spaceFilter = if (privateMode) 0L else Prefs.activeSpace
    val list = Browser.tabs.filter {
        it.profileId == Prefs.activeProfileId && it.private == privateMode && (spaceFilter == 0L || it.space == spaceFilter) &&
            (!searching || needle.isEmpty() || it.title.contains(needle, true) || it.url.contains(needle, true))
    }
    fun spaceOf(t: Tab): Space? = Prefs.spaces.firstOrNull { it.id == t.space }

    Box(
        Modifier
            .fillMaxSize()
            .background(cs.surface)
            .background(
                Brush.verticalGradient(
                    listOf(
                        if (privateMode) cs.tertiaryContainer else cs.primaryContainer.copy(alpha = 0.55f),
                        cs.surface,
                        if (privateMode) cs.tertiaryContainer.copy(alpha = 0.6f) else cs.secondaryContainer.copy(alpha = 0.5f),
                    )
                )
            )
            .clickable(interactionSource = null, indication = null) {}
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            // Header: Tabs / Private toggle group
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                    val profileTabs = Browser.tabs.filter { it.profileId == Prefs.activeProfileId }
                    val normalCount = profileTabs.count { !it.private }
                    val privCount = profileTabs.count { it.private }
                    ToggleButton(checked = !privateMode, onCheckedChange = { privateMode = false }, shapes = androidx.compose.material3.ButtonGroupDefaults.connectedLeadingButtonShapes()) {
                        Text("Tabs · $normalCount")
                    }
                    ToggleButton(checked = privateMode, onCheckedChange = { privateMode = true }, shapes = androidx.compose.material3.ButtonGroupDefaults.connectedTrailingButtonShapes()) {
                        Text("Private · $privCount")
                    }
                }
                // Reopen the tab closed last (the full list is in History).
                if (!privateMode && Browser.closed.any { it.profileId == Prefs.activeProfileId }) IconButton(onClick = { Browser.reopenLast(); onClose() }) { MIcon(Sym.History, "Reopen closed tab") }
                IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { MIcon(if (searching) Sym.Close else Sym.Search, if (searching) "Stop searching tabs" else "Search tabs") }
                IconButton(onClick = onSettings) { MIcon(Sym.Settings, "Settings") }
            }
            if (searching) {
                val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                androidx.compose.material3.OutlinedTextField(
                    query, { query = it }, placeholder = { Text("Search open tabs".t) }, singleLine = true, shape = CircleShape,
                    leadingIcon = { MIcon(Sym.Search, null) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp).focusRequester(focus),
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (list.isEmpty()) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = true,
                        enter = fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.94f),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier.size(140.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(cs.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) { MIcon(Sym.Add, null, Modifier.size(56.dp), tint = cs.onPrimaryContainer) }
                            Spacer(Modifier.height(20.dp))
                            val nothingFound = searching && needle.isNotEmpty()
                            Text(if (nothingFound) "No tab matches" else if (privateMode) "No private tabs" else "No open tabs", style = MaterialTheme.typography.headlineSmall)
                            Text(if (nothingFound) "Try a word from its title or address" else "Tap + to start browsing", color = cs.onSurfaceVariant)
                        }
                    }
                } else if (grid || searching) {
                    LazyVerticalGrid(
                        GridCells.Adaptive(160.dp), modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        items(list, key = { it.id }) { t ->
                            TabCard(
                                t, compact = true, modifier = Modifier.animateItem(),
                                onOpen = { Browser.select(t, wake = false); onClose() },
                                onCloseTab = { Browser.close(t, wake = false) },
                                space = spaceOf(t),
                                onMoveSpace = if (Prefs.spaces.isEmpty()) null else ({ moveTab = t }),
                            )
                        }
                    }
                } else {
                    val start = list.indexOfFirst { it.id == Browser.currentId }.coerceAtLeast(0)
                    val pager = rememberPagerState(initialPage = start) { list.size }
                    // The list can shrink under the pager (a swipe-to-close, Clear, Undo). With "Keep switcher
                    // position" on, stay on the card the user is looking at; otherwise (or when the current tab
                    // itself changed) slide to the current tab.
                    val ids = list.map { it.id }
                    var lastCurrent by remember { mutableStateOf(Browser.currentId) }
                    var previousIds by remember { mutableStateOf(ids) }
                    LaunchedEffect(ids, Browser.currentId) {
                        if (ids.isEmpty()) { previousIds = ids; return@LaunchedEffect }
                        val target = ids.indexOf(Browser.currentId).coerceAtLeast(0)
                        val currentChanged = Browser.currentId != lastCurrent
                        lastCurrent = Browser.currentId
                        if (currentChanged || !Prefs.keepSwitcherPosition) {
                            if (pager.currentPage != target) {
                                pager.animateScrollToPage(target, animationSpec = tween(200, easing = FastOutSlowInEasing))
                            }
                        } else {
                            val shown = previousIds.getOrNull(pager.currentPage)
                            val keep = shown?.let { ids.indexOf(it) } ?: -1
                            val wanted = if (keep >= 0) keep else pager.currentPage.coerceIn(0, ids.lastIndex)
                            if (pager.currentPage != wanted) pager.scrollToPage(wanted)
                        }
                        previousIds = ids
                    }
                    HorizontalPager(
                        state = pager,
                        contentPadding = PaddingValues(horizontal = maxOf(64, (screenW - 480) / 2).dp),
                        pageSpacing = 14.dp,
                        modifier = Modifier.fillMaxSize(),
                        key = { list[it].id },
                    ) { page ->
                        val t = list[page]
                        Box(
                            // The swipe position is read in the layer, not in composition: swiping only redraws the
                            // cards instead of recomposing every one of them on every frame.
                            Modifier.fillMaxSize().graphicsLayer {
                                val offset = ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                                val s = 1f - 0.08f * offset
                                scaleX = s; scaleY = s; alpha = 1f - 0.35f * offset
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            // The incoming card (the next tab after a close) fades and scales in instead of
                            // snapping into the slot.
                            androidx.compose.animation.AnimatedVisibility(
                                visible = true,
                                enter = fadeIn(tween(160)) + scaleIn(tween(160), initialScale = 0.92f),
                            ) {
                                TabCard(
                                    t, compact = false,
                                    onOpen = { Browser.select(t, wake = false); onClose() },
                                    onCloseTab = { Browser.close(t, wake = false) },
                                    space = spaceOf(t),
                                    onMoveSpace = if (Prefs.spaces.isEmpty()) null else ({ moveTab = t }),
                                )
                            }
                        }
                    }
                }
            }

            // Spaces: local tab groups, above the bottom bar. Hidden in private mode.
            if (!privateMode && (Prefs.spaces.isNotEmpty() || true)) {
                SpaceRow(
                    spaces = Prefs.spaces,
                    active = Prefs.activeSpace,
                    onPick = { id -> Prefs.activeSpace = if (Prefs.activeSpace == id) 0L else id },
                    onEdit = { editSpace = it },
                    onNew = { newSpace = true },
                )
            }

            // Bottom bar: view mode · new tab · clear all (Arc's switcher layout)
            Row(
                Modifier.fillMaxWidth().height(84.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    IconButton(onClick = { Prefs.tabView = if (grid) 1 else 2 }, modifier = Modifier.size(56.dp)) {
                        MIcon(if (grid) Sym.ViewCarousel else Sym.GridView, if (grid) "Card view" else "Grid view", Modifier.size(28.dp))
                    }
                }
                Surface(onClick = { onNewTab(privateMode) }, shape = CircleShape, color = cs.surfaceContainerHighest, modifier = Modifier.width(118.dp).height(58.dp)) {
                    Box(contentAlignment = Alignment.Center) { MIcon(Sym.Add, "New tab", Modifier.size(30.dp)) }
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    androidx.compose.material3.TextButton(
                        enabled = list.isNotEmpty(),
                        onClick = {
                            Browser.closeAll(privateMode)
                        },
                    ) { Text("Clear".t, style = MaterialTheme.typography.titleMedium) }
                }
            }
        }
    }

    if (newSpace) SpaceDialog(
        editing = null,
        onDismiss = { newSpace = false },
        onSave = { name, color, emoji -> Prefs.addSpace(name, color, emoji)?.let { Prefs.activeSpace = it.id }; newSpace = false },
    )
    editSpace?.let { sp ->
        SpaceDialog(
            editing = sp,
            onDismiss = { editSpace = null },
            onSave = { name, color, emoji -> Prefs.updateSpace(sp.copy(name = name, color = color, emoji = emoji.trim().take(4))); editSpace = null },
            onDelete = { Prefs.removeSpace(sp.id); editSpace = null },
        )
    }
    moveTab?.let { t ->
        AlertDialog(
            onDismissRequest = { moveTab = null },
            title = { Text("Move tab to…".t) },
            text = {
                Column {
                    TextButton(onClick = { t.space = 0L; Browser.save(); moveTab = null }) { Text("No space".t) }
                    Prefs.spaces.forEach { sp ->
                        TextButton(onClick = { t.space = sp.id; Browser.save(); moveTab = null }) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(SpaceColor(sp.color)))
                            Spacer(Modifier.width(10.dp))
                            Text(sp.name)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { moveTab = null }) { Text("Done".t) } },
        )
    }
}

private val SpacePalette = listOf(
    0xFF8E3F63, 0xFF2F6B5F, 0xFF3D5A96, 0xFF8A5A2B, 0xFF6B4E8E, 0xFF3F6B33,
)
private val SpaceColorNames = listOf("Rose", "Forest", "Ocean", "Amber", "Violet", "Leaf")

internal fun SpaceColor(index: Int): Color = Color(SpacePalette[index.coerceIn(0, SpacePalette.size - 1)])

@Composable
private fun SpaceRow(
    spaces: List<Space>,
    active: Long,
    onPick: (Long) -> Unit,
    onEdit: (Space) -> Unit,
    onNew: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    // Floats centred above the new-tab pill; adding a space shifts the row left. The + disappears at five.
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (spaces.isNotEmpty()) {
            Surface(
                onClick = { onPick(0L) },
                shape = CircleShape,
                color = if (active == 0L) cs.primaryContainer else cs.surfaceContainerHighest,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("All".t, style = MaterialTheme.typography.labelMedium, color = if (active == 0L) cs.onPrimaryContainer else cs.onSurfaceVariant)
                }
            }
        }
        spaces.forEach { sp ->
            val selected = active == sp.id
            Box(
                Modifier.size(44.dp).clip(CircleShape)
                    .background(if (selected) SpaceColor(sp.color) else SpaceColor(sp.color).copy(alpha = 0.26f))
                    .combinedClickable(onClick = { onPick(sp.id) }, onLongClick = { onEdit(sp) }),
                contentAlignment = Alignment.Center,
            ) {
                if (sp.emoji.isNotBlank()) {
                    Text(sp.emoji, style = MaterialTheme.typography.titleMedium)
                } else {
                    Text(
                        sp.name.take(1).uppercase(),
                        style = MaterialTheme.typography.titleMedium,
                        color = if (selected) Color.White else cs.onSurface,
                    )
                }
            }
        }
        if (spaces.size < 5) Surface(
            onClick = onNew,
            shape = CircleShape,
            color = cs.surfaceContainerHighest,
            modifier = Modifier.size(44.dp),
        ) {
            Box(contentAlignment = Alignment.Center) { MIcon(Sym.Add, "New space", Modifier.size(22.dp), tint = cs.onSurfaceVariant) }
        }
    }
}

@Composable
private fun SpaceDialog(editing: Space?, onDismiss: () -> Unit, onSave: (String, Int, String) -> Unit, onDelete: (() -> Unit)? = null) {
    var name by remember { mutableStateOf(editing?.name ?: "") }
    var color by remember { mutableStateOf(editing?.color ?: 0) }
    var emoji by remember { mutableStateOf(editing?.emoji ?: "") }
    var picking by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (editing == null) "New space" else "Edit space") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Surface(
                    shape = RoundedCornerShape(latchCorner(24.dp)),
                    color = cs.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(52.dp).clip(CircleShape)
                                .background(SpaceColor(color))
                                .clickable(role = Role.Button) { picking = true }
                                .semantics { contentDescription = "Choose space emoji" },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (emoji.isNotBlank()) {
                                Text(emoji, style = MaterialTheme.typography.headlineSmall, maxLines = 1)
                            } else if (name.isNotBlank()) {
                                Text(name.trim().take(1).uppercase(), style = MaterialTheme.typography.titleLarge, color = Color.White)
                            } else {
                                MIcon(Sym.Add, "Choose space emoji", Modifier.size(22.dp), tint = Color.White)
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("SPACE PREVIEW".t, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            Spacer(Modifier.height(3.dp))
                            Text(
                                name.ifBlank { "Your space" },
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text("Tap icon to choose emoji".t, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                        if (emoji.isNotBlank()) TextButton(onClick = { emoji = "" }) { Text("Clear".t) }
                    }
                }
                OutlinedTextField(
                    value = name, onValueChange = { if (it.length <= 24) name = it },
                    label = { Text("Name".t) }, placeholder = { Text("Work, Recipes…".t) }, singleLine = true,
                    shape = RoundedCornerShape(latchCorner(18.dp)),
                    supportingText = { Text("${name.length}/24", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("COLOR".t, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                        Spacer(Modifier.width(8.dp))
                        Text(SpaceColorNames[color], style = MaterialTheme.typography.labelMedium, color = cs.primary)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        repeat(SpacePalette.size) { i ->
                            Box(
                                Modifier.size(34.dp).clip(CircleShape)
                                    .background(SpaceColor(i))
                                    .selectable(selected = color == i, role = Role.RadioButton) { color = i }
                                    .semantics { contentDescription = SpaceColorNames[i] },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (color == i) MIcon(Sym.Check, "Selected color", Modifier.size(18.dp), tint = Color.White)
                            }
                        }
                    }
                }
                Surface(shape = RoundedCornerShape(latchCorner(16.dp)), color = cs.surfaceContainerLow) {
                    Text("Spaces stay on this phone. Their tabs and pins are not synced.".t,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name, color, emoji) }) { Text(if (editing == null) "Create" else "Save") } },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete".t, color = cs.error) }
                TextButton(onClick = onDismiss) { Text("Cancel".t) }
            }
        },
    )
    if (picking) EmojiPickerDialog(emoji, onDismiss = { picking = false }) { e -> emoji = e; picking = false }
}

/** One emoji at most: the first grapheme cluster, so ZWJ families and flags stay whole. */
private fun firstGrapheme(s: String): String {
    if (s.isEmpty()) return ""
    return runCatching {
        val it = java.text.BreakIterator.getCharacterInstance()
        it.setText(s)
        val end = it.next()
        if (end == java.text.BreakIterator.DONE) s else s.substring(0, end)
    }.getOrDefault(s.take(1))
}

/**
 * The phone's own emoji keyboard, not a hand-built grid: a focused text field opens the keyboard, and
 * its emoji key opens the picker the user already knows.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun EmojiPickerDialog(initial: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var typed by remember { mutableStateOf(firstGrapheme(initial)) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        delay(160)
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Space icon".t) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (typed.isBlank()) "🙂" else typed,
                        style = MaterialTheme.typography.displaySmall,
                        maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
                    )
                }
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = firstGrapheme(it) },
                    label = { Text("Emoji".t) },
                    placeholder = { Text("Tap the emoji key on your keyboard".t) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (typed.isNotBlank()) onPick(typed.trim()) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                Spacer(Modifier.height(8.dp))
                Text("Use the emoji key on your keyboard, or type/paste one.".t,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = typed.isNotBlank(), onClick = { onPick(typed.trim()) }) { Text("Use".t) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel".t) } },
    )
}

@Composable
private fun TabCard(
    t: Tab,
    compact: Boolean,
    onOpen: () -> Unit,
    onCloseTab: () -> Unit,
    modifier: Modifier = Modifier,
    space: Space? = null,
    onMoveSpace: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val drag = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme
    val selected = t.id == Browser.currentId
    val borderColor by animateColorAsState(
        if (selected) cs.primary else Color.Transparent,
        tween(160), label = "tabBorder",
    )
    val cardScale = animateFloatAsState(if (selected) 1f else 0.97f, tween(160), label = "tabScale")
    Column(
        modifier
            .offset { IntOffset(0, drag.value.roundToInt()) }
            .graphicsLayer { alpha = 1f - (-drag.value / 900f).coerceIn(0f, 0.8f) }
            .pointerInput(t.id) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        scope.launch {
                            // A short, deliberate throw: the next card's focus animation covers the rest, so the
                            // switcher never sits on an empty slot while a sleeping tab restores.
                            if (drag.value < -260f) { drag.animateTo(-1600f, tween(150, easing = FastOutLinearInEasing)); onCloseTab() }
                            else drag.animateTo(0f, motion.defaultSpatialSpec())
                        }
                    },
                ) { change, dy -> change.consume(); scope.launch { drag.snapTo((drag.value + dy).coerceAtMost(40f)) } }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().padding(bottom = if (compact) 0.dp else 12.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Favicon(t.favicon, t.host, if (compact) 22.dp else 30.dp, container = cs.surfaceContainerHigh)
            Spacer(Modifier.width(10.dp))
            Text(
                t.displayTitle, style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleLarge,
                color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            // A sleeping tab: its page isn't loaded, it comes back when you open it.
            if (t.asleep) MIcon(Sym.Bedtime, "Asleep", Modifier.padding(horizontal = 4.dp).size(if (compact) 15.dp else 18.dp), tint = cs.onSurfaceVariant)
            if (compact) IconButton(onClick = onCloseTab, modifier = Modifier.size(48.dp)) { MIcon(Sym.Close, "Close tab", Modifier.size(20.dp), tint = cs.onSurfaceVariant) }
        }
        val shape = RoundedCornerShape(latchCorner(if (compact) 24.dp else 40.dp))
        Box(Modifier.fillMaxWidth().aspectRatio(if (compact) 0.72f else 0.6f)) {
        Surface(
            onClick = onOpen, shape = shape, color = cs.surfaceContainerHigh,
            // Kept at 3 dp even when transparent, so gaining focus animates the colour instead of nudging layout.
            border = androidx.compose.foundation.BorderStroke(3.dp, borderColor),
            modifier = Modifier.fillMaxSize()
                // Apply the scale animation at the layer boundary; don't recompose the card contents each frame.
                .graphicsLayer { scaleX = cardScale.value; scaleY = cardScale.value }.semantics {
                contentDescription = "Open " + t.displayTitle
                customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction("Close tab") { onCloseTab(); true })
            },
        ) {
            // Previews live on disk and are read in when a card comes into view; only a handful stay decoded.
            val version = t.thumbVersion
            var thumb by remember(t.id) { mutableStateOf(dev.latch.browser.data.SessionStore.cachedThumb(t.id)) }
            androidx.compose.runtime.LaunchedEffect(t.id, version) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { dev.latch.browser.data.SessionStore.loadThumb(t.id) }?.let { thumb = it }
            }
            val shown = thumb
            Box(Modifier.fillMaxSize()) {
                if (shown != null) Image(shown, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
                else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Favicon(t.favicon, t.host, if (compact) 56.dp else 88.dp, shape = MaterialShapes.Cookie9Sided.toShape(), container = cs.primaryContainer)
                        Spacer(Modifier.height(14.dp))
                        Text(t.host, color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        // Space badge at the card's top-left, above the rounded thumbnail: emoji, or its colour.
        // Tapping it moves the tab, which is also the only place a space can be picked.
        if (onMoveSpace != null) {
            Box(
                Modifier.align(Alignment.TopStart).padding(10.dp)
                    .size(if (compact) 28.dp else 32.dp).clip(CircleShape)
                    .background(cs.surfaceContainerHighest.copy(alpha = 0.95f))
                    .clickable(onClick = onMoveSpace),
                contentAlignment = Alignment.Center,
            ) {
                if (!space?.emoji.isNullOrBlank()) Text(space.emoji, style = MaterialTheme.typography.labelLarge)
                else Box(
                    Modifier.size(if (compact) 13.dp else 15.dp).clip(CircleShape)
                        .background(space?.let { SpaceColor(it.color) } ?: cs.outline),
                )
            }
        }
        }
    }
}
