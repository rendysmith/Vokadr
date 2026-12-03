@file:OptIn(ExperimentalMaterial3Api::class)

package app.vokadr.editor.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.vokadr.editor.R
import app.vokadr.editor.export.ExportResolution
import app.vokadr.editor.ui.theme.Vk

@Composable
fun EditorScreen(vm: EditorViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    val thumbs by vm.thumbnails.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var dpPerSec by remember { mutableFloatStateOf(40f) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { uris ->
        vm.import(uris)
    }
    val pickVideos = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }

    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) vm.startExport() else vm.toastStorageDenied()
    }
    val export = {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        else vm.startExport()
    }

    // Translate view-model message codes into localized snackbars.
    val msgUnreadable = stringResource(R.string.msg_unreadable)
    val msgEdge = stringResource(R.string.msg_split_edge)
    val msgStorage = stringResource(R.string.msg_storage_denied)
    val res = context.resources
    LaunchedEffect(s.message) {
        val m = s.message ?: return@LaunchedEffect
        val text = when {
            m == "unreadable" -> msgUnreadable
            m == "split_edge" -> msgEdge
            m == "storage" -> msgStorage
            m.startsWith("cuts:") -> res.getString(R.string.msg_cuts, m.removePrefix("cuts:").toInt())
            else -> res.getString(R.string.msg_error, m.removePrefix("error:"))
        }
        vm.messageShown()
        snackbar.showSnackbar(text)
    }

    Box(Modifier.fillMaxSize().background(Vk.Ink).systemBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
            TopBar(
                resolution = s.options.resolution,
                canUndo = s.canUndo,
                canRedo = s.canRedo,
                onUndo = vm::undo,
                onRedo = vm::redo,
                canExport = s.timeline.clips.isNotEmpty(),
                onResolution = { vm.setResolution(it) },
                onExport = export,
            )
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (s.timeline.clips.isEmpty()) {
                    EmptyState(s.importing, pickVideos)
                } else {
                    val punch = remember(s.timeline, s.playheadUs, s.options.punchIn) {
                        if (!s.options.punchIn) false else {
                            val loc = s.timeline.displayToSource(s.playheadUs)
                            loc != null && s.timeline.segments().firstOrNull {
                                it.clipIndex == loc.first && loc.second < it.range.endUs
                            }?.let { it.punchIn && it.clip.cuts.any { c -> !c.restored } } == true
                        }
                    }
                    Box(
                        Modifier.padding(vertical = 8.dp).fillMaxHeight().aspectRatio(9f / 16f)
                            .clip(RoundedCornerShape(10.dp)).background(Vk.Panel)
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    useController = false
                                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                    player = vm.player
                                }
                            },
                            modifier = Modifier.fillMaxSize().graphicsLayer {
                                val k = if (punch) s.options.punchInScale else 1f
                                scaleX = k; scaleY = k
                            },
                        )
                    }
                }
            }
            if (s.timeline.clips.isNotEmpty()) {
                Transport(
                    playheadUs = s.playheadUs,
                    totalUs = s.timeline.displayDurationUs,
                    outputUs = s.timeline.outputDurationUs,
                    playing = s.playing,
                    onPlay = vm::togglePlay,
                    onZoom = { dpPerSec = (dpPerSec * it).coerceIn(6f, 160f) },
                )
                TimelineView(
                    timeline = s.timeline,
                    selectedId = s.selectedId,
                    playheadUs = s.playheadUs,
                    playing = s.playing,
                    dpPerSec = dpPerSec,
                    thumbs = thumbs,
                    onScrub = vm::scrubTo,
                    onScrubEnd = vm::scrubEnd,
                    onSelect = vm::select,
                    onToggleCut = vm::toggleCut,
                    onAdd = pickVideos,
                    modifier = Modifier.height(104.dp),
                )
                val tool = s.tool
                if (tool == null || s.selected == null) {
                    ToolStrip(
                        hasSelection = s.selected != null,
                        onAdd = pickVideos,
                        onTool = vm::openTool,
                        onSplit = vm::splitAtPlayhead,
                        onDelete = vm::delete,
                    )
                } else {
                    ToolPanel(tool, s, vm)
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp))
        ExportDialog(s.export, vm)
    }
}

@Composable
private fun TopBar(
    resolution: ExportResolution,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    canExport: Boolean,
    onResolution: (ExportResolution) -> Unit,
    onExport: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("V", color = Vk.Coral, fontWeight = FontWeight.Black, fontSize = 22.sp)
        Text("okadr", color = Vk.Sand, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onUndo, enabled = canUndo) {
            Icon(Icons.AutoMirrored.Rounded.Undo, stringResource(R.string.undo), tint = if (canUndo) Vk.Sand else Vk.Line)
        }
        IconButton(onClick = onRedo, enabled = canRedo) {
            Icon(Icons.AutoMirrored.Rounded.Redo, stringResource(R.string.redo), tint = if (canRedo) Vk.Sand else Vk.Line)
        }
        // Resolution toggle: tap to switch between the two presets.
        Text(
            if (resolution == ExportResolution.P1080) "1080p" else "720p",
            color = Vk.Sand,
            fontSize = 13.sp,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Vk.PanelHigh)
                .clickable {
                    onResolution(if (resolution == ExportResolution.P1080) ExportResolution.P720 else ExportResolution.P1080)
                }
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
        Spacer(Modifier.width(10.dp))
        Button(
            onClick = onExport,
            enabled = canExport,
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(containerColor = Vk.Coral, contentColor = Vk.Ink),
        ) { Text(stringResource(R.string.export), fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun EmptyState(importing: Boolean, onPick: () -> Unit) {
    Column(
        Modifier.padding(32.dp).clip(RoundedCornerShape(24.dp)).background(Vk.Panel).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(Vk.Coral), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.VideoLibrary, null, tint = Vk.Ink, modifier = Modifier.size(36.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.empty_title), color = Vk.Sand, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.empty_body), color = Vk.Muted, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        if (importing) CircularProgressIndicator(color = Vk.Mint)
        else Button(
            onClick = onPick,
            colors = ButtonDefaults.buttonColors(containerColor = Vk.Mint, contentColor = Vk.Ink),
        ) { Text(stringResource(R.string.pick_videos)) }
    }
}

@Composable
private fun Transport(
    playheadUs: Long,
    totalUs: Long,
    outputUs: Long,
    playing: Boolean,
    onPlay: () -> Unit,
    onZoom: (Float) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${formatTime(playheadUs)} / ${formatTime(totalUs)}",
            color = Vk.Sand, fontSize = 12.sp, modifier = Modifier.width(120.dp),
        )
        if (outputUs < totalUs) {
            Text("→ ${formatTime(outputUs)}", color = Vk.Mint, fontSize = 12.sp)
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onPlay) {
            Icon(
                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                stringResource(if (playing) R.string.pause else R.string.play),
                tint = Vk.Sand, modifier = Modifier.size(32.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = { onZoom(1f / 1.5f) }) { Icon(Icons.Rounded.ZoomOut, stringResource(R.string.zoom_out), tint = Vk.Muted) }
        IconButton(onClick = { onZoom(1.5f) }) { Icon(Icons.Rounded.ZoomIn, stringResource(R.string.zoom_in), tint = Vk.Muted) }
    }
}

private data class ToolItem(val label: Int, val icon: ImageVector, val action: () -> Unit)

@Composable
private fun ToolStrip(
    hasSelection: Boolean,
    onAdd: () -> Unit,
    onTool: (Tool) -> Unit,
    onSplit: () -> Unit,
    onDelete: () -> Unit,
) {
    val items = buildList {
        add(ToolItem(R.string.tool_add, Icons.Rounded.VideoLibrary, onAdd))
        if (hasSelection) {
            add(ToolItem(R.string.tool_clean, Icons.Rounded.AutoFixHigh) { onTool(Tool.CLEAN) })
            add(ToolItem(R.string.tool_tighten, Icons.Rounded.Compress) { onTool(Tool.TIGHTEN) })
            add(ToolItem(R.string.tool_split, Icons.Rounded.CallSplit, onSplit))
            add(ToolItem(R.string.tool_trim, Icons.Rounded.Straighten) { onTool(Tool.TRIM) })
            add(ToolItem(R.string.tool_speed, Icons.Rounded.Speed) { onTool(Tool.SPEED) })
            add(ToolItem(R.string.tool_volume, Icons.Rounded.GraphicEq) { onTool(Tool.VOLUME) })
            add(ToolItem(R.string.tool_order, Icons.Rounded.SwapHoriz) { onTool(Tool.ORDER) })
            add(ToolItem(R.string.tool_delete, Icons.Rounded.DeleteOutline, onDelete))
        }
    }
    Column(Modifier.fillMaxWidth().background(Vk.Panel).padding(vertical = 6.dp)) {
        val perRow = 5
        items.chunked(perRow).forEach { rowItems ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                rowItems.forEach { t ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(onClick = t.action)
                            .padding(vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(Vk.PanelHigh),
                            contentAlignment = Alignment.Center,
                        ) { Icon(t.icon, null, tint = Vk.Mint, modifier = Modifier.size(20.dp)) }
                        Spacer(Modifier.height(3.dp))
                        Text(stringResource(t.label), color = Vk.Sand, fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 1)
                    }
                }
                repeat(perRow - rowItems.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (!hasSelection) {
            Text(
                stringResource(R.string.select_clip_hint), color = Vk.Muted, fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
    }
}

fun formatTime(us: Long): String {
    val tenths = us / 100_000
    return "%d:%02d.%d".format(tenths / 600, (tenths / 10) % 60, tenths % 10)
}

fun shareIntent(uri: android.net.Uri): Intent = Intent.createChooser(
    Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null
)
