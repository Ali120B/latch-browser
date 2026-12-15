@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package dev.latch.browser.ui

import dev.latch.browser.t

import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.unit.sp
import android.graphics.Insets
import android.os.Build
import android.view.View
import androidx.core.view.OnApplyWindowInsetsListener
import androidx.core.view.WindowInsetsCompat
import dev.latch.browser.net.Net
import kotlinx.coroutines.launch
import org.mozilla.geckoview.GeckoView
import kotlin.math.roundToInt

data class Snack(val message: String, val action: String?, val onAction: (() -> Unit)?, val id: Long = System.nanoTime())

/**
 * Bottom sheet that mirrors Arc's menu sheet: big rounded top corners, no handle, scrim, drag to dismiss,
 * sits above the keyboard. Animated with the M3 Expressive spatial springs.
 */
@Composable
fun ArcSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    dragEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(visible, enter = fadeIn(motion.defaultEffectsSpec()), exit = fadeOut(motion.fastEffectsSpec())) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                .pointerInputTap(onDismiss)
        )
    }
    AnimatedVisibility(
        visible,
        enter = slideInVertically(motion.defaultSpatialSpec()) { it },
        exit = slideOutVertically(motion.fastSpatialSpec()) { it },
        modifier = Modifier.fillMaxSize(),
    ) {
        if (visible) BackHandler(onBack = onDismiss)
        val drag = remember { Animatable(0f) }
        val scope = rememberCoroutineScope()
        val dismiss by rememberUpdatedState(onDismiss)
        // Scrollable content (e.g. the menu) swallows drags, so pulling down at its top moves the sheet
        // through nested scrolling instead; pushing back up takes the sheet back before the content scrolls.
        val pull = remember {
            object : NestedScrollConnection {
                // A drag that scrolled the content back to the top stops there; only a fresh pull moves the sheet.
                var scrolled = false
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (available.y >= 0f || drag.value <= 0f) return Offset.Zero
                    val take = maxOf(available.y, -drag.value)
                    scope.launch { drag.snapTo(drag.value + take) }
                    return Offset(0f, take)
                }
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (consumed.y != 0f) scrolled = true
                    if (scrolled || available.y <= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
                    scope.launch { drag.snapTo(drag.value + available.y) }
                    return Offset(0f, available.y)
                }
                override suspend fun onPreFling(available: Velocity): Velocity {
                    scrolled = false
                    if (drag.value <= 0f) return Velocity.Zero
                    if (drag.value > 220f || available.y > 2200f) dismiss()
                    drag.animateTo(0f, motion.fastSpatialSpec())
                    return available
                }
            }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Surface(
                shape = RoundedCornerShape(topStart = latchCorner(48.dp), topEnd = latchCorner(48.dp)),
                color = color,
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .offset { IntOffset(0, drag.value.roundToInt()) }
                    .then(
                        if (dragEnabled) Modifier
                            .nestedScroll(pull)
                            .draggable(
                                rememberDraggableState { d -> scope.launch { drag.snapTo((drag.value + d).coerceAtLeast(0f)) } },
                                Orientation.Vertical,
                                onDragStopped = { v ->
                                    if (drag.value > 220f || v > 2200f) onDismiss()
                                    drag.animateTo(0f, motion.fastSpatialSpec())
                                },
                            )
                        else Modifier
                    )
            ) {
                Column(
                    Modifier
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 12.dp)
                ) { content() }
            }
        }
    }
}

fun Modifier.pointerInputTap(onTap: () -> Unit): Modifier =
    this.pointerInput(Unit) { detectTapGestures { onTap() } }

/**
 * The keyboard height the page should end at, once the IME animation has settled:
 * [WindowInsets.imeAnimationSource] is the inset before the animation and
 * [WindowInsets.imeAnimationTarget] the final one, so the smaller of the two is the pre-animation
 * height while opening (no resize during the slide), zero while closing (full size immediately),
 * and the final height once settled. Read in layout, so this never recomposes per frame.
 */
internal fun settledImeBottomPx(source: WindowInsets, target: WindowInsets, density: Density): Int =
    minOf(source.getBottom(density), target.getBottom(density))

/**
 * Ends a webpage (GeckoView) near the keyboard's settled height — exactly one surface resize per
 * keyboard show/hide, never one per animation frame. Without this a textbox the user has scrolled
 * under the keyboard stays under it: Gecko scrolls the caret to the bottom of the full-height
 * layout viewport when typing resumes. Only apply this when the webpage owns the keyboard; Latch's
 * own text fields (search sheet, find bar, settings) must not resize the page behind them.
 *
 * The filler space under a revealed field is halved separately, by halving the keyboard height
 * GeckoView itself works with once settled (see installHalvedSettledKeyboardHeight): the surface
 * must still end at the keyboard top, or the field ends up under the keyboard again.
 */
internal fun Modifier.settledImePadding(
    source: WindowInsets,
    target: WindowInsets,
    active: Boolean,
    density: Density,
): Modifier {
    if (!active) return this
    return layout { measurable, constraints ->
        val bottom = settledImeBottomPx(source, target, density)
        val contentHeight = (constraints.maxHeight - bottom).coerceAtLeast(0)
        val placeable = measurable.measure(
            constraints.copy(
                minHeight = minOf(constraints.minHeight, contentHeight),
                maxHeight = contentHeight,
            ),
        )
        val height = if (constraints.hasFixedHeight) constraints.maxHeight else placeable.height + bottom
        layout(constraints.maxWidth, height) { placeable.place(0, 0) }
    }
}

private val UnitDensity = Density(1f, 1f)

/**
 * Halves the keyboard height GeckoView works with once a webpage-owned keyboard has settled.
 * GeckoView positions a revealed field at its visual-viewport bottom, which sits its own
 * keyboard-height below the surface bottom; with the surface already ending at the keyboard top
 * (see settledImePadding) that leaves roughly a keyboard-height of filler under the field.
 * Halving the inset GeckoView receives once settled halves that filler, without moving the surface.
 *
 * GeckoView forwards window insets to its internal keyboard listener by iterating its listener map,
 * keyed by string hash bucket: "half-ime" hashes to an earlier bucket than GeckoView's own
 * "KEYBOARD_WINDOW_INSETS_LISTENER" key at map capacity 16, so this listener runs first and the
 * modified insets are what the internal listener receives. If that ordering ever flips, GeckoView
 * simply receives the original insets — the unhalved 2.7.2 behaviour, nothing breaks. Children
 * (Compose) are dispatched the original insets before any map listener runs, so they are unaffected.
 * While the IME animation runs the original insets pass through; a posted re-dispatch after the
 * animation ends picks up the settled state (source == target) and applies the halving then.
 */
internal fun GeckoView.installHalvedSettledKeyboardHeight(
    source: WindowInsets,
    target: WindowInsets,
    active: () -> Boolean,
) {
    addWindowInsetsListener("half-ime", object : OnApplyWindowInsetsListener {
        private var repostPending = false

        override fun onApplyWindowInsets(view: View, insets: WindowInsetsCompat): WindowInsetsCompat {
            if (!active()) return insets
            val imeBottom = if (Build.VERSION.SDK_INT >= 30) {
                insets.toWindowInsets()?.getInsets(android.view.WindowInsets.Type.ime())?.bottom ?: 0
            } else {
                insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            }
            if (imeBottom <= 0) { repostPending = false; return insets }
            val settledBottom = target.getBottom(UnitDensity)
            val isSettled = settledBottom > 0 && source.getBottom(UnitDensity) == settledBottom
            if (!isSettled) {
                if (!repostPending) {
                    repostPending = true
                    view.post { repostPending = false; view.requestApplyInsets() }
                }
                return insets
            }
            repostPending = false
            if (Build.VERSION.SDK_INT < 30) return insets
            val platform = insets.toWindowInsets() ?: return insets
            val ime = platform.getInsets(android.view.WindowInsets.Type.ime())
            if (ime.bottom <= 0) return insets
            val modified = android.view.WindowInsets.Builder(platform)
                .setInsets(
                    android.view.WindowInsets.Type.ime(),
                    Insets.of(ime.left, ime.top, ime.bottom / 2, ime.right),
                )
                .build()
            return WindowInsetsCompat.toWindowInsetsCompat(modified)
        }
    })
}

/** Favicon in a tinted container; falls back to the site's first letter. */
@Composable
fun Favicon(url: String?, host: String, size: Dp, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(size / 3.2f), container: Color = MaterialTheme.colorScheme.surfaceContainerHighest) {
    var img by remember(url) { mutableStateOf(url?.let { Net.cachedImage(it) }) }
    LaunchedEffect(url) { if (img == null && url != null) img = Net.image(url) }
    Box(modifier.size(size).clip(shape).background(container), contentAlignment = Alignment.Center) {
        val i = img
        if (i != null && i.width > 1) {
            Image(i, null, Modifier.size(size * 0.6f).clip(RoundedCornerShape(size / 8)))
        } else {
            Text(
                host.removePrefix("www.").firstOrNull()?.uppercase() ?: "•",
                // The colour that belongs on this container (onPrimaryContainer on primaryContainer, and so on).
                color = androidx.compose.material3.contentColorFor(container).let { if (it == Color.Unspecified) MaterialTheme.colorScheme.onSurface else it },
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.42f).coerceAtLeast(11f).sp,
            )
        }
    }
}

/** Arc's two tilted squares, with the tab count in the front one. */
@Composable
fun TabsGlyph(count: Int, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Box(modifier.size(46.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(40.dp)) {
            val s = size.minDimension * 0.62f
            rotate(-14f, Offset(size.width * 0.42f, size.height * 0.58f)) {
                drawRoundRect(tint.copy(alpha = 0.45f), topLeft = Offset(size.width * 0.08f, size.height * 0.28f), size = Size(s, s), cornerRadius = CornerRadius(s * 0.24f))
            }
            rotate(10f, Offset(size.width * 0.6f, size.height * 0.42f)) {
                drawRoundRect(tint.copy(alpha = 0.85f), topLeft = Offset(size.width * 0.3f, size.height * 0.1f), size = Size(s, s), cornerRadius = CornerRadius(s * 0.24f))
            }
        }
        // The count sits on the front card: same box (40dp canvas, card at 30%,10% sized 62%), same 10° tilt.
        if (count > 0) Box(Modifier.size(40.dp)) {
            Box(
                Modifier.offset(x = 12.dp, y = 4.dp).size(24.8.dp).rotate(10f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (count > 99) "∞" else count.toString(),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    style = androidx.compose.ui.text.TextStyle(
                        fontSize = 12.sp, fontWeight = FontWeight.Black, lineHeight = 12.sp,
                        platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                        lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                            androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                            androidx.compose.ui.text.style.LineHeightStyle.Trim.Both,
                        ),
                    ),
                )
            }
        }
    }
}

/**
 * One segment of an M3 Expressive *connected button group*: outer corners stay round,
 * inner corners are tight and morph rounder while pressed.
 */
@Composable
fun ConnectedTile(
    index: Int,
    count: Int,
    icon: String,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    height: Dp = 84.dp,
    iconSize: Dp = 24.dp,
    container: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    topRow: Boolean = true,
    bottomRow: Boolean = true,
    onLongClick: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val motion = MaterialTheme.motionScheme
    val outer = 28.dp
    val inner = animateDpAsState(if (pressed) 16.dp else 8.dp, motion.fastSpatialSpec(), label = "inner")
    val first = index == 0
    val last = index == count - 1
    // Only the group's outside corners are round; in a multi-row grid the rows meet with tight corners.
    // Resolve the animated corner radius while drawing the shape so a press doesn't recompose the tile's text and icon.
    val shape = remember(first, last, topRow, bottomRow, inner) {
        object : Shape {
            override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: androidx.compose.ui.unit.Density): Outline {
                val radius = inner.value
                return RoundedCornerShape(
                    topStart = if (first && topRow) outer else radius,
                    bottomStart = if (first && bottomRow) outer else radius,
                    topEnd = if (last && topRow) outer else radius,
                    bottomEnd = if (last && bottomRow) outer else radius,
                ).createOutline(size, layoutDirection, density)
            }
        }
    }
    val cs = MaterialTheme.colorScheme
    val tileColor = if (selected) cs.primaryContainer else container
    val tileContent = if (selected) cs.onPrimaryContainer else cs.onSurface
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    val holdable = if (onLongClick == null) Modifier else Modifier.clip(shape).combinedClickable(
        interactionSource = interaction, indication = androidx.compose.material3.ripple(),
        onClick = onClick,
        onLongClick = { haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); onLongClick() },
    )
    val tile: @Composable (@Composable () -> Unit) -> Unit = { body ->
        if (onLongClick == null) Surface(onClick = onClick, shape = shape, color = tileColor, contentColor = tileContent, interactionSource = interaction, modifier = modifier.height(height)) { body() }
        else Surface(shape = shape, color = tileColor, contentColor = tileContent, modifier = modifier.height(height).then(holdable)) { body() }
    }
    tile {
        val compact = height < 76.dp
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            MIcon(icon, null, Modifier.size(iconSize))
            Spacer(Modifier.height(if (compact) 4.dp else 8.dp))
            // Keeps clear of the tile's edges and shrinks to fit (large system font sizes, long labels).
            val style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleSmall
            androidx.compose.foundation.text.BasicText(
                label,
                style = style.copy(color = androidx.compose.material3.LocalContentColor.current, textAlign = TextAlign.Center),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp),
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

@Composable
fun ConnectedRow(
    items: List<Triple<String, String, () -> Unit>>, modifier: Modifier = Modifier, height: Dp = 84.dp, selected: (Int) -> Boolean = { false },
    iconSize: Dp = 24.dp, container: Color = MaterialTheme.colorScheme.surfaceContainerHighest, topRow: Boolean = true, bottomRow: Boolean = true,
    onLongClick: ((Int) -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        items.forEachIndexed { i, (icon, label, action) ->
            ConnectedTile(i, items.size, icon, label, action, Modifier.weight(1f), selected(i), height, iconSize, container, topRow, bottomRow, onLongClick?.let { f -> { f(i) } })
        }
    }
}

/** Expressive segmented list group: first/last items get large corners, inner ones small. */
@Composable
fun SegmentedGroup(modifier: Modifier = Modifier, content: @Composable SegmentScope.() -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val scope = SegmentScope()
        scope.content()
    }
}

class SegmentScope

@Composable
fun segmentShape(index: Int, count: Int): Shape {
    val big = latchCorner(28.dp); val small = latchCorner(8.dp)
    return RoundedCornerShape(
        topStart = if (index == 0) big else small, topEnd = if (index == 0) big else small,
        bottomStart = if (index == count - 1) big else small, bottomEnd = if (index == count - 1) big else small,
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.t, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 8.dp, top = 22.dp, bottom = 10.dp).semantics { heading() }
    )
}
