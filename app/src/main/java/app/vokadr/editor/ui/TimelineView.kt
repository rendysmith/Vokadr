package app.vokadr.editor.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vokadr.core.Clip
import app.vokadr.editor.ui.theme.Vk

/**
 * Horizontal timeline with a fixed centre playhead. Scrolling scrubs; during playback the strip follows.
 * [pxPerSec] is the zoom level in dp per second of display time.
 */
@Composable
fun TimelineView(
    s: EditorState,
    dpPerSec: Float,
    thumbs: Map<Long, List<Bitmap>>,
    onScrub: (Long) -> Unit,
    onScrubEnd: () -> Unit,
    onSelect: (Sel?) -> Unit,
    onToggleCut: (Long, Int) -> Unit,
    onMoveItem: (Sel, Long) -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val timeline = s.timeline
    val playheadUs = s.playheadUs
    val playing = s.playing
    val density = LocalDensity.current
    val pxPerUs = with(density) { dpPerSec.dp.toPx() } / 1_000_000f
    val scroll = rememberScrollState()
    val dragged by scroll.interactionSource.collectIsDraggedAsState()
    var userScrolling by remember { mutableStateOf(false) }
    val pxPerUsNow by rememberUpdatedState(pxPerUs)
    val scrub by rememberUpdatedState(onScrub)
    val scrubEnd by rememberUpdatedState(onScrubEnd)

    LaunchedEffect(dragged) { if (dragged) userScrolling = true }
    LaunchedEffect(scroll.isScrollInProgress, dragged) {
        if (!scroll.isScrollInProgress && !dragged && userScrolling) {
            userScrolling = false
            scrubEnd()
        }
    }
    LaunchedEffect(scroll) {
        snapshotFlow { scroll.value }.collect { v -> if (userScrolling) scrub((v / pxPerUsNow).toLong()) }
    }
    LaunchedEffect(playheadUs, pxPerUs, playing) {
        if (!userScrolling) scroll.scrollTo((playheadUs * pxPerUs).toInt())
    }

    BoxWithConstraints(modifier.fillMaxWidth().background(Vk.Ink)) {
        val half = maxWidth / 2
        Row(
            Modifier.fillMaxSize().horizontalScroll(scroll),
            verticalAlignment = Alignment.Top,
        ) {
            Spacer(Modifier.width(half))
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Ruler(timeline.displayDurationUs, dpPerSec)
                // Overlay (picture-in-picture) tracks above the main track, like layers.
                timeline.overlays.forEach { o ->
                    TrackItem(
                        label = "PiP", startUs = o.startUs, durationUs = o.durationUs, dpPerSec = dpPerSec,
                        color = Vk.Mint, selected = s.sel == Sel.OverlaySel(o.id),
                        onClick = { onSelect(Sel.OverlaySel(o.id)) },
                        onMove = { onMoveItem(Sel.OverlaySel(o.id), it) },
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    timeline.clips.forEach { c ->
                        ClipBlock(c, c.id == s.selectedId, dpPerSec, thumbs[c.id].orEmpty(), { onSelect(Sel.ClipSel(c.id)) }) { i ->
                            onToggleCut(c.id, i)
                        }
                        Spacer(Modifier.width(2.dp))
                    }
                    Box(
                        Modifier.padding(start = 10.dp).size(48.dp).clip(RoundedCornerShape(14.dp))
                            .background(Vk.Sand).clickable(onClick = onAdd),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Rounded.Add, null, tint = Vk.Ink) }
                }
                if (timeline.texts.isNotEmpty()) {
                    Box(Modifier.height(32.dp)) {
                        timeline.texts.forEach { t ->
                            TrackItem(
                                label = t.text, startUs = t.startUs, durationUs = t.durationUs, dpPerSec = dpPerSec,
                                color = Vk.Sand, selected = s.sel == Sel.TextSel(t.id),
                                onClick = { onSelect(Sel.TextSel(t.id)) },
                                onMove = { onMoveItem(Sel.TextSel(t.id), it) },
                            )
                        }
                    }
                }
                timeline.audio.forEach { a ->
                    TrackItem(
                        label = "♪ " + a.name, startUs = a.startUs, durationUs = a.durationUs, dpPerSec = dpPerSec,
                        color = Vk.Coral, selected = s.sel == Sel.AudioSel(a.id), muted = a.muted,
                        onClick = { onSelect(Sel.AudioSel(a.id)) },
                        onMove = { onMoveItem(Sel.AudioSel(a.id), it) },
                    )
                }
            }
            Spacer(Modifier.width(half))
        }
        // Playhead: a mint needle with a small diamond head.
        Box(Modifier.align(Alignment.Center).width(2.dp).fillMaxHeight().background(Vk.Mint))
        Box(
            Modifier.align(Alignment.TopCenter).offset(y = 2.dp).size(10.dp)
                .clip(RoundedCornerShape(2.dp)).background(Vk.Mint)
        )
    }
}

/** An item on a secondary track. Long-press and drag to move it in time. */
@Composable
private fun TrackItem(
    label: String,
    startUs: Long,
    durationUs: Long,
    dpPerSec: Float,
    color: Color,
    selected: Boolean,
    muted: Boolean = false,
    onClick: () -> Unit,
    onMove: (Long) -> Unit,
) {
    val density = LocalDensity.current
    var dragUs by remember { mutableStateOf(0L) }
    val start = startUs + dragUs
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier.padding(vertical = 2.dp)
            .offset(x = (start / 1_000_000f * dpPerSec).dp)
            .width((durationUs / 1_000_000f * dpPerSec).dp.coerceAtLeast(12.dp)).height(28.dp)
            .clip(shape).background(color.copy(alpha = if (muted) 0.18f else 0.38f))
            .border(if (selected) 2.dp else 0.dp, if (selected) Vk.Sand else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .pointerInput(startUs, dpPerSec) {
                val pxPerUs = with(density) { dpPerSec.dp.toPx() } / 1_000_000f
                detectDragGesturesAfterLongPress(
                    onDragEnd = { onMove(startUs + dragUs); dragUs = 0 },
                    onDragCancel = { dragUs = 0 },
                ) { change, drag ->
                    change.consume()
                    dragUs = maxOf(-startUs, dragUs + (drag.x / pxPerUs).toLong())
                }
            }
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(label, color = Vk.Sand, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Ruler(totalUs: Long, dpPerSec: Float) {
    val seconds = (totalUs / 1_000_000L).toInt() + 1
    val step = when {
        dpPerSec >= 60 -> 1
        dpPerSec >= 25 -> 2
        dpPerSec >= 12 -> 5
        else -> 10
    }
    Box(Modifier.height(18.dp).width((seconds * dpPerSec).dp)) {
        for (s in 0..seconds step step) {
            Text(
                "%d:%02d".format(s / 60, s % 60),
                color = Vk.Muted,
                fontSize = 9.sp,
                modifier = Modifier.offset(x = (s * dpPerSec).dp),
            )
        }
    }
}

@Composable
private fun ClipBlock(
    clip: Clip,
    selected: Boolean,
    dpPerSec: Float,
    thumbs: List<Bitmap>,
    onClick: () -> Unit,
    onCut: (Int) -> Unit,
) {
    val width: Dp = (clip.displayDurationUs / 1_000_000f * dpPerSec).dp
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier.width(width).height(64.dp).clip(shape).background(Vk.PanelHigh)
            .border(if (selected) 2.dp else 0.dp, if (selected) Vk.Coral else Vk.PanelHigh, shape)
            .clickable(onClick = onClick)
    ) {
        Row(Modifier.fillMaxSize()) {
            thumbs.forEach { bmp ->
                Image(
                    bmp.asImageBitmap(), null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
        // Removed pauses: coral hatching; restored ones: outlined only.
        clip.cuts.forEachIndexed { i, cut ->
            val a = clip.sourceToLocalDisplay(cut.range.startUs)
            val b = clip.sourceToLocalDisplay(cut.range.endUs)
            val x = (a / 1_000_000f * dpPerSec).dp
            val w = ((b - a) / 1_000_000f * dpPerSec).dp.coerceAtLeast(3.dp)
            Box(
                Modifier.offset(x = x).width(w).fillMaxHeight()
                    .background(if (cut.restored) Vk.Mint.copy(alpha = 0.18f) else Vk.CutTint)
                    .clickable { onCut(i) }
            )
        }
        Row(Modifier.align(Alignment.BottomStart).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (clip.denoise.enabled) {
                Icon(Icons.Rounded.AutoFixHigh, null, tint = Vk.Mint, modifier = Modifier.size(14.dp))
            }
            if (clip.speed != 1f || clip.curve != null) {
                Text(
                    if (clip.curve != null) "∿" else "%.2g×".format(clip.speed), color = Vk.Sand, fontSize = 10.sp,
                    modifier = Modifier.background(Vk.Ink.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 3.dp),
                )
            }
        }
    }
}
