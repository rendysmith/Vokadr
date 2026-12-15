@file:OptIn(ExperimentalMaterial3Api::class)

package app.vokadr.editor.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.FilterVintage
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPicture
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.vokadr.editor.BuildConfig
import app.vokadr.editor.R
import app.vokadr.editor.export.ExportResolution
import app.vokadr.editor.export.OverlayPlan
import app.vokadr.editor.text.TextRenderer
import app.vokadr.editor.ui.theme.Vk

@Composable
fun EditorScreen(vm: EditorViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    val thumbs by vm.thumbnails.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var dpPerSec by remember { mutableFloatStateOf(40f) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { vm.import(it) }
    val pickVideos = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }
    val overlayPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let { u -> vm.importOverlay(listOf(u)) } }
    val pickOverlay = { overlayPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.importAudio(it) }
    val pickAudio = { audioPicker.launch(arrayOf("audio/*", "video/*")) }
    val saveAsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { it?.let(vm::saveAs) }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::open) }
    val saveAs = { saveAsLauncher.launch(vm.suggestedFileName()) }

    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) vm.startExport() else vm.toastStorageDenied()
    }
    val export = {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        else vm.startExport()
    }
    val defaultText = stringResource(R.string.text_default)

    // Translate view-model message codes into localized snackbars.
    val res = context.resources
    LaunchedEffect(s.message) {
        val m = s.message ?: return@LaunchedEffect
        val text = when {
            m == "unreadable" -> res.getString(R.string.msg_unreadable)
            m == "split_edge" -> res.getString(R.string.msg_split_edge)
            m == "storage" -> res.getString(R.string.msg_storage_denied)
            m == "restored" -> res.getString(R.string.msg_restored)
            m == "saved" -> res.getString(R.string.msg_saved)
            m == "noface" -> res.getString(R.string.msg_noface)
            m.startsWith("cuts:") -> res.getString(R.string.msg_cuts, m.removePrefix("cuts:").toInt())
            m.startsWith("words:") -> res.getString(R.string.msg_words, m.removePrefix("words:").toInt())
            else -> res.getString(R.string.msg_error, m.removePrefix("error:"))
        }
        vm.messageShown()
        snackbar.showSnackbar(text)
    }

    Box(Modifier.fillMaxSize().background(Vk.Ink).systemBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
            TopBar(
                s = s,
                onUndo = vm::undo, onRedo = vm::redo,
                onResolution = { vm.setResolution(it) },
                onExport = export,
                onNew = vm::newProject,
                onOpen = { openLauncher.launch(arrayOf("*/*")) },
                onSave = { if (!vm.save()) saveAs() },
                onSaveAs = saveAs,
            )
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (s.timeline.clips.isEmpty()) EmptyState(s.importing, pickVideos)
                else Preview(s, vm)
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
                    s = s,
                    dpPerSec = dpPerSec,
                    thumbs = thumbs,
                    onScrub = vm::scrubTo,
                    onScrubEnd = vm::scrubEnd,
                    onSelect = vm::selectItem,
                    onToggleCut = vm::toggleCut,
                    onMoveItem = vm::moveItem,
                    onAdd = pickVideos,
                    modifier = Modifier.height(timelineHeight(s)),
                )
                val tool = s.tool
                if (tool == null) {
                    ToolGrid(
                        s = s,
                        onAdd = pickVideos, onAudio = pickAudio, onOverlay = pickOverlay,
                        onText = { vm.addText(defaultText) },
                        onTool = vm::openTool, onSplit = vm::splitAtPlayhead,
                        onDelete = vm::delete, onDuplicate = vm::duplicate,
                        onBack = { vm.selectItem(null) },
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

private fun timelineHeight(s: EditorState) =
    (104 + 34 * (s.timeline.audio.size + s.timeline.overlays.size + if (s.timeline.texts.isEmpty()) 0 else 1)).coerceAtMost(230).dp

@Composable
private fun Preview(s: EditorState, vm: EditorViewModel) {
    val context = LocalContext.current
    val renderer = remember { TextRenderer(context) }
    val plan = remember(s.timeline) { OverlayPlan.of(s.timeline) }
    val outNow = remember(s.timeline, s.playheadUs) { s.timeline.displayToOutput(s.playheadUs) }
    val punch = remember(s.timeline, s.playheadUs, s.options.punchIn) {
        if (!s.options.punchIn) false else {
            val loc = s.timeline.displayToSource(s.playheadUs)
            loc != null && s.timeline.segments().firstOrNull {
                it.clipIndex == loc.first && loc.second < it.range.endUs
            }?.let { it.punchIn && it.clipHasCuts } == true
        }
    }
    val editingText = s.tool == Tool.TEXT && s.selectedText != null
    val vmNow by rememberUpdatedState(vm)
    val previewView = remember { arrayOfNulls<PlayerView>(1) }
    BoxWithConstraints(
        Modifier.padding(vertical = 8.dp).fillMaxHeight().aspectRatio(9f / 16f)
            .clip(RoundedCornerShape(10.dp)).background(Vk.Panel)
            .onSizeChanged {
                vmNow.previewResized {
                    previewView[0]?.let { pv -> pv.player = null; pv.player = vmNow.player }
                }
            }
    ) {
        val wPx = constraints.maxWidth.toFloat()
        val hPx = constraints.maxHeight.toFloat()
        AndroidView(
            factory = { ctx ->
                (android.view.LayoutInflater.from(ctx).inflate(R.layout.preview_player, null) as PlayerView).apply {
                    player = vm.player
                    previewView[0] = this
                }
            },
            modifier = Modifier.fillMaxSize().graphicsLayer {
                val k = if (punch) s.options.punchInScale else 1f
                scaleX = k; scaleY = k
            },
        )
        // Picture-in-picture overlays (each has its own preview player).
        val density = LocalDensity.current
        for ((o, start) in plan.pips) {
            if (outNow < start || outNow >= start + o.durationUs) continue
            val pw = wPx * o.scale
            val ph = if (o.width > 0 && o.height > 0) pw * o.height / o.width else pw * 16f / 9f
            val player = vm.pipPlayer(o.id)
            AndroidView(
                factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
                update = { player.setVideoTextureView(it) },
                modifier = with(density) {
                    Modifier.offset(x = (o.cx * wPx - pw / 2).toDp(), y = (o.cy * hPx - ph / 2).toDp())
                        .size(pw.toDp(), ph.toDp())
                        .clickable { vm.selectItem(Sel.OverlaySel(o.id)) }
                },
            )
        }
        // Texts and subtitles, drawn by the same renderer the export uses.
        Canvas(
            Modifier.fillMaxSize().then(
                if (editingText) Modifier.pointerInput(Unit) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        vmNow.updateText { it.copy(x = (it.x + drag.x / size.width).coerceIn(0f, 1f), y = (it.y + drag.y / size.height).coerceIn(0f, 1f)) }
                    }
                } else Modifier
            )
        ) {
            drawIntoCanvas {
                renderer.draw(
                    it.nativeCanvas, size.width.toInt(), size.height.toInt(), outNow, plan.texts, plan.phrases,
                    if (s.timeline.captionsVisible) s.timeline.captionStyle else null,
                )
            }
        }
    }
}

@Composable
private fun TopBar(
    s: EditorState,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onResolution: (ExportResolution) -> Unit,
    onExport: () -> Unit,
    onNew: () -> Unit,
    onOpen: () -> Unit,
    onSave: () -> Unit,
    onSaveAs: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(40.dp)) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.menu), tint = Vk.Sand) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.menu_new)) }, onClick = { menu = false; onNew() })
                DropdownMenuItem(text = { Text(stringResource(R.string.menu_open)) }, onClick = { menu = false; onOpen() })
                DropdownMenuItem(text = { Text(stringResource(R.string.menu_save)) }, onClick = { menu = false; onSave() })
                DropdownMenuItem(text = { Text(stringResource(R.string.menu_save_as)) }, onClick = { menu = false; onSaveAs() })
            }
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("V", color = Vk.Coral, fontWeight = FontWeight.Black, fontSize = 18.sp, maxLines = 1, softWrap = false)
                Text("okadr", color = Vk.Sand, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, softWrap = false)
            }
            Text(
                stringResource(R.string.version, BuildConfig.VERSION_NAME) + " · " +
                    (s.projectName.ifBlank { stringResource(R.string.untitled) }) + if (s.dirty) " •" else "",
                color = Vk.Muted, fontSize = 10.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onUndo, enabled = s.canUndo, modifier = Modifier.size(38.dp)) {
            Icon(Icons.AutoMirrored.Rounded.Undo, stringResource(R.string.undo), tint = if (s.canUndo) Vk.Sand else Vk.Line)
        }
        IconButton(onClick = onRedo, enabled = s.canRedo, modifier = Modifier.size(38.dp)) {
            Icon(Icons.AutoMirrored.Rounded.Redo, stringResource(R.string.redo), tint = if (s.canRedo) Vk.Sand else Vk.Line)
        }
        val res = s.options.resolution
        Text(
            if (res == ExportResolution.P1080) "1080p" else "720p",
            color = Vk.Sand, fontSize = 12.sp,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Vk.PanelHigh)
                .clickable { onResolution(if (res == ExportResolution.P1080) ExportResolution.P720 else ExportResolution.P1080) }
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
        Spacer(Modifier.width(6.dp))
        Button(
            onClick = onExport,
            enabled = s.timeline.clips.isNotEmpty(),
            shape = RoundedCornerShape(50),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Vk.Coral, contentColor = Vk.Ink),
        ) { Text(stringResource(R.string.export), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false) }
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
private fun ToolGrid(
    s: EditorState,
    onAdd: () -> Unit,
    onAudio: () -> Unit,
    onOverlay: () -> Unit,
    onText: () -> Unit,
    onTool: (Tool) -> Unit,
    onSplit: () -> Unit,
    onDelete: () -> Unit,
    onDuplicate: () -> Unit,
    onBack: () -> Unit,
) {
    val back = ToolItem(R.string.tool_back, Icons.AutoMirrored.Rounded.ArrowBack, onBack)
    val copy = ToolItem(R.string.tool_duplicate, Icons.Rounded.ContentCopy, onDuplicate)
    val drop = ToolItem(R.string.tool_delete, Icons.Rounded.DeleteOutline, onDelete)
    val items: List<ToolItem> = when (s.sel) {
        null -> listOf(
            ToolItem(R.string.tool_add, Icons.Rounded.VideoLibrary, onAdd),
            ToolItem(R.string.tool_audio, Icons.Rounded.MusicNote, onAudio),
            ToolItem(R.string.tool_text, Icons.Rounded.TextFields, onText),
            ToolItem(R.string.tool_captions, Icons.Rounded.ClosedCaption) { onTool(Tool.CAPTIONS) },
            ToolItem(R.string.tool_overlay, Icons.Rounded.PictureInPicture, onOverlay),
            ToolItem(R.string.tool_filters, Icons.Rounded.FilterVintage) { onTool(Tool.FILTERS) },
            ToolItem(R.string.tool_beauty, Icons.Rounded.Face) { onTool(Tool.BEAUTY) },
            ToolItem(R.string.tool_clean, Icons.Rounded.RecordVoiceOver) { onTool(Tool.VOICE) },
            ToolItem(R.string.tool_tighten, Icons.Rounded.Compress) { onTool(Tool.TIGHTEN) },
            ToolItem(R.string.tool_track, Icons.AutoMirrored.Rounded.VolumeUp) { onTool(Tool.TRACK) },
        )
        is Sel.ClipSel -> listOf(
            ToolItem(R.string.tool_audio, Icons.Rounded.MusicNote, onAudio),
            ToolItem(R.string.tool_text, Icons.Rounded.TextFields, onText),
            ToolItem(R.string.tool_overlay, Icons.Rounded.PictureInPicture, onOverlay),
            ToolItem(R.string.tool_captions, Icons.Rounded.ClosedCaption) { onTool(Tool.CAPTIONS) },
            ToolItem(R.string.tool_split, Icons.Rounded.CallSplit, onSplit),
            ToolItem(R.string.tool_speed, Icons.Rounded.Speed) { onTool(Tool.SPEED) },
            ToolItem(R.string.tool_volume, Icons.Rounded.GraphicEq) { onTool(Tool.VOLUME) },
            ToolItem(R.string.tool_clean, Icons.Rounded.RecordVoiceOver) { onTool(Tool.VOICE) },
            ToolItem(R.string.tool_tighten, Icons.Rounded.Compress) { onTool(Tool.TIGHTEN) },
            ToolItem(R.string.tool_filters, Icons.Rounded.FilterVintage) { onTool(Tool.FILTERS) },
            ToolItem(R.string.tool_adjust, Icons.Rounded.Tune) { onTool(Tool.ADJUST) },
            ToolItem(R.string.tool_beauty, Icons.Rounded.Face) { onTool(Tool.BEAUTY) },
            copy,
            ToolItem(R.string.tool_trim, Icons.Rounded.Straighten) { onTool(Tool.TRIM) },
            ToolItem(R.string.tool_order, Icons.Rounded.SwapHoriz) { onTool(Tool.ORDER) },
            drop,
            back,
        )
        is Sel.AudioSel -> listOf(ToolItem(R.string.tool_edit, Icons.Rounded.Edit) { onTool(Tool.AUDIO) }, copy, drop, back)
        is Sel.OverlaySel -> listOf(ToolItem(R.string.tool_edit, Icons.Rounded.Edit) { onTool(Tool.OVERLAY) }, copy, drop, back)
        is Sel.TextSel -> listOf(ToolItem(R.string.tool_edit, Icons.Rounded.Edit) { onTool(Tool.TEXT) }, copy, drop, back)
    }
    // Two rows, scrolling sideways when there are more tools than fit.
    Row(
        Modifier.fillMaxWidth().background(Vk.Panel).horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 6.dp)
    ) {
        items.chunked(2).forEach { col ->
            Column(Modifier.width(76.dp)) {
                col.forEach { t ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = t.action)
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
            }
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
