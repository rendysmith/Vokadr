@file:OptIn(ExperimentalMaterial3Api::class)

package app.vokadr.editor.ui

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vokadr.core.Captions
import app.vokadr.core.CurvePoint
import app.vokadr.core.Filters
import app.vokadr.core.Look
import app.vokadr.core.SpeedCurve
import app.vokadr.core.TextAnim
import app.vokadr.core.TextStyle
import app.vokadr.editor.R
import app.vokadr.editor.text.SpeechToText
import app.vokadr.editor.text.TextRenderer
import app.vokadr.editor.ui.theme.Vk
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/** Card-style panel that replaces the tool grid while a tool is open. */
@Composable
fun ToolPanel(tool: Tool, s: EditorState, vm: EditorViewModel) {
    val title = when (tool) {
        Tool.TRIM -> R.string.trim_title
        Tool.SPEED -> R.string.speed_title
        Tool.VOLUME -> R.string.volume_title
        Tool.VOICE -> R.string.voice_title
        Tool.TIGHTEN -> R.string.tighten_title
        Tool.ORDER -> R.string.order_title
        Tool.FILTERS -> R.string.tool_filters
        Tool.ADJUST -> R.string.tool_adjust
        Tool.BEAUTY -> R.string.tool_beauty
        Tool.TEXT -> R.string.text_title
        Tool.CAPTIONS -> R.string.captions_title
        Tool.AUDIO -> R.string.audio_title
        Tool.OVERLAY -> R.string.overlay_title
        Tool.TRACK -> R.string.track_title
    }
    val clipTool = tool in setOf(Tool.SPEED, Tool.VOLUME, Tool.VOICE, Tool.FILTERS, Tool.ADJUST, Tool.BEAUTY)
    Column(
        Modifier.fillMaxWidth().background(Vk.Panel, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .heightIn(max = 360.dp).padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(title), color = Vk.Sand, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            if (clipTool) {
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(if (s.selected != null) R.string.this_clip else R.string.all_clips),
                    color = Vk.Mint, fontSize = 11.sp,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(Vk.PanelHigh).padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { vm.stopAb(); vm.openTool(null) }) {
                Icon(Icons.Rounded.Check, stringResource(R.string.done), tint = Vk.Mint)
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            val clip = s.selected ?: s.timeline.clips.firstOrNull()
            when (tool) {
                Tool.TRIM -> s.selected?.let { c ->
                    val d = c.sourceDurationUs / 1_000_000f
                    RangeSlider(
                        value = c.trimStartUs / 1_000_000f..c.trimEndUs / 1_000_000f,
                        onValueChange = { r -> vm.trim((r.start * 1_000_000).toLong(), (r.endInclusive * 1_000_000).toLong()) },
                        onValueChangeFinished = vm::trimFinished,
                        valueRange = 0f..d,
                        colors = sliderColors(),
                    )
                    Text("${formatTime(c.trimStartUs)} – ${formatTime(c.trimEndUs)}", color = Vk.Muted, fontSize = 12.sp)
                }
                Tool.SPEED -> if (clip != null) SpeedPanel(clip.speed, clip.curve, vm)
                Tool.VOLUME -> if (clip != null) LabeledSlider("${(clip.volume * 100).roundToInt()}%", clip.volume, 0f..2f) {
                    vm.setVolume((it * 20).roundToInt() / 20f)
                }
                Tool.VOICE -> VoicePanel(s, vm)
                Tool.TIGHTEN -> TightenPanel(s, vm)
                Tool.ORDER -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { vm.move(-1) }) { Text(stringResource(R.string.move_left), color = Vk.Sand) }
                    OutlinedButton(onClick = { vm.move(1) }) { Text(stringResource(R.string.move_right), color = Vk.Sand) }
                }
                Tool.FILTERS -> if (clip != null) FiltersPanel(clip.look, vm)
                Tool.ADJUST -> if (clip != null) AdjustPanel(clip.look, vm)
                Tool.BEAUTY -> if (clip != null) BeautyPanel(clip.look, vm)
                Tool.TRACK -> {
                    LabeledSlider("${(s.timeline.mainVolume * 100).roundToInt()}%", s.timeline.mainVolume, 0f..2f) {
                        vm.setMainVolume((it * 20).roundToInt() / 20f)
                    }
                    SwitchRow(stringResource(R.string.mute), s.timeline.mainMuted) { vm.setMainMuted(it) }
                }
                Tool.AUDIO -> AudioPanel(s, vm)
                Tool.OVERLAY -> OverlayPanel(s, vm)
                Tool.TEXT -> TextPanel(s, vm)
                Tool.CAPTIONS -> CaptionsPanel(s, vm)
            }
        }
    }
}

@Composable
private fun sliderColors() = SliderDefaults.colors(
    thumbColor = Vk.Coral, activeTrackColor = Vk.Coral, inactiveTrackColor = Vk.Line,
)

@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onChange: (Float) -> Unit,
) {
    Text(label, color = Vk.Sand, fontSize = 13.sp)
    Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps, colors = sliderColors(), modifier = Modifier.height(32.dp))
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Vk.Sand, modifier = Modifier.weight(1f), fontSize = 13.sp)
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Vk.Mint, checkedThumbColor = Vk.Ink),
        )
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (selected) Vk.Ink else Vk.Sand,
        fontSize = 12.sp,
        maxLines = 1,
        modifier = Modifier.padding(end = 6.dp, bottom = 6.dp).clip(RoundedCornerShape(50))
            .background(if (selected) Vk.Mint else Vk.PanelHigh)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) { content() }
}

@Composable
private fun resName(prefix: String, id: String): String {
    val ctx = LocalContext.current
    val rid = ctx.resources.getIdentifier("${prefix}_$id", "string", ctx.packageName)
    return if (rid != 0) stringResource(rid) else id
}

// ------------------------------------------------------------------ speed

@Composable
private fun SpeedPanel(speed: Float, curve: SpeedCurve?, vm: EditorViewModel) {
    var curveMode by remember { mutableStateOf(curve != null) }
    ChipRow {
        Chip(stringResource(R.string.speed_normal), !curveMode) { curveMode = false; vm.setCurve(null) }
        Chip(stringResource(R.string.speed_curve), curveMode) { curveMode = true }
    }
    if (!curveMode) {
        // Log scale: 0.1× … 10×.
        LabeledSlider("%.2f×".format(speed), log10(speed), -1f..1f) {
            val v = 10f.pow(it)
            vm.setSpeed(if (v < 1f) (v * 20).roundToInt() / 20f else (v * 10).roundToInt() / 10f)
        }
        ChipRow {
            listOf(0.5f, 1f, 1.5f, 2f, 3f, 5f).forEach { v -> Chip("${v}×", speed == v) { vm.setSpeed(v) } }
        }
    } else {
        ChipRow {
            Chip(stringResource(R.string.curve_none), curve == null) { vm.setCurve(null) }
            SpeedCurve.PRESETS.forEach { p -> Chip(resName("curve", p.preset), curve?.preset == p.preset) { vm.setCurve(p) } }
            Chip(stringResource(R.string.curve_custom), curve?.preset == "custom") {
                vm.setCurve(curve?.copy(preset = "custom") ?: SpeedCurve.custom())
            }
        }
        if (curve != null) {
            CurveEditor(curve) { vm.setCurve(it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.speed_custom_hint), color = Vk.Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.setCurve(SpeedCurve.custom()) }) { Text(stringResource(R.string.speed_reset), color = Vk.Muted) }
            }
        }
    }
}

/** Speed curve editor: x = clip position, y = speed on a log scale (top 10×, bottom 0.1×). */
@Composable
private fun CurveEditor(curve: SpeedCurve, onChange: (SpeedCurve) -> Unit) {
    val current by rememberUpdatedState(curve)
    val change by rememberUpdatedState(onChange)
    var dragIndex by remember { mutableIntStateOf(-1) }
    fun yOf(speed: Float, h: Float) = h * (1f - log10(speed)) / 2f
    fun speedOf(y: Float, h: Float) = 10f.pow(1f - 2f * (y / h).coerceIn(0f, 1f))
    Canvas(
        Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(12.dp)).background(Vk.PanelHigh)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { o ->
                        // Editing a preset turns it into a custom curve.
                        val pts = current.points
                        dragIndex = pts.indices.minByOrNull { kotlin.math.abs(pts[it].x * size.width - o.x) } ?: -1
                    },
                    onDragEnd = { dragIndex = -1 },
                ) { ch, _ ->
                    ch.consume()
                    val i = dragIndex
                    if (i >= 0) {
                        val pts = current.points.toMutableList()
                        val v = speedOf(ch.position.y, size.height.toFloat())
                        pts[i] = CurvePoint(pts[i].x, (v * 10).roundToInt() / 10f)
                        change(SpeedCurve(pts, "custom"))
                    }
                }
            }
    ) {
        val w = size.width; val h = size.height
        // 1× guide line.
        drawLine(Vk.Line, Offset(0f, yOf(1f, h)), Offset(w, yOf(1f, h)), strokeWidth = 2f)
        val path = Path()
        val steps = 60
        for (i in 0..steps) {
            val x = i / steps.toFloat()
            val y = yOf(current.at(x), h)
            if (i == 0) path.moveTo(0f, y) else path.lineTo(x * w, y)
        }
        drawPath(path, Vk.Coral, style = Stroke(width = 5f))
        for (p in current.points) drawCircle(Vk.Sand, radius = 12f, center = Offset(p.x * w, yOf(p.speed, h)))
    }
}

// ------------------------------------------------------------------ voice

@Composable
private fun VoicePanel(s: EditorState, vm: EditorViewModel) {
    val clip = s.selected ?: s.timeline.clips.firstOrNull() ?: return
    SwitchRow(stringResource(R.string.clean_enable), clip.denoise.enabled) {
        vm.setDenoise(clip.denoise.copy(enabled = it))
    }
    LabeledSlider(
        stringResource(R.string.clean_strength) + ": ${(clip.denoise.strength * 100).roundToInt()}%",
        clip.denoise.strength, 0f..1f,
    ) { vm.setDenoise(clip.denoise.copy(strength = it)) }
    SwitchRow(stringResource(R.string.voice_enhance), clip.enhance) { vm.setEnhance(it) }
    Text(stringResource(R.string.ab_hint), color = Vk.Muted, fontSize = 12.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { vm.playAb(false) }) {
            Text(stringResource(R.string.ab_original), color = if (s.ab == AbMode.ORIGINAL) Vk.Coral else Vk.Sand)
        }
        OutlinedButton(onClick = { vm.playAb(true) }) {
            Text(stringResource(R.string.ab_cleaned), color = if (s.ab == AbMode.CLEANED) Vk.Mint else Vk.Sand)
        }
        if (s.ab != AbMode.NONE) TextButton(onClick = vm::stopAb) { Text(stringResource(R.string.ab_stop), color = Vk.Muted) }
    }
    if (s.ab == AbMode.LOADING) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Vk.Mint)
    Text(stringResource(R.string.clean_engine, vm.engineName), color = Vk.Muted, fontSize = 11.sp)
}

// ------------------------------------------------------------------ silence removal

@Composable
private fun TightenPanel(s: EditorState, vm: EditorViewModel) {
    val p = s.silence
    LabeledSlider(stringResource(R.string.tighten_threshold, p.thresholdDb.roundToInt()), p.thresholdDb, -60f..-15f) {
        vm.setSilenceParams(p.copy(thresholdDb = it.roundToInt().toFloat()))
    }
    LabeledSlider(stringResource(R.string.tighten_min_pause, p.minPauseSec), p.minPauseSec, 0.1f..1.5f) {
        vm.setSilenceParams(p.copy(minPauseSec = (it * 20).roundToInt() / 20f))
    }
    LabeledSlider(stringResource(R.string.tighten_padding, p.paddingSec), p.paddingSec, 0f..0.25f) {
        vm.setSilenceParams(p.copy(paddingSec = (it * 100).roundToInt() / 100f))
    }
    SwitchRow(stringResource(R.string.tighten_vad), p.useVad) { vm.setSilenceParams(p.copy(useVad = it)) }
    SwitchRow(stringResource(R.string.tighten_punch), s.options.punchIn) { vm.setOptions(s.options.copy(punchIn = it)) }
    val progress = s.analyzing
    if (progress != null) {
        Text(stringResource(R.string.analyzing, (progress * 100).roundToInt()), color = Vk.Sand, fontSize = 13.sp)
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = Vk.Coral)
        TextButton(onClick = vm::cancelAnalysis) { Text(stringResource(R.string.cancel), color = Vk.Muted) }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (s.selected != null) Button(
                onClick = { vm.findPauses(false) },
                colors = ButtonDefaults.buttonColors(containerColor = Vk.Coral, contentColor = Vk.Ink),
            ) { Text(stringResource(R.string.tighten_this)) }
            OutlinedButton(onClick = { vm.findPauses(true) }) { Text(stringResource(R.string.tighten_all), color = Vk.Sand) }
            TextButton(onClick = vm::restoreAllCuts) { Text(stringResource(R.string.tighten_restore), color = Vk.Muted) }
        }
    }
    Text(stringResource(R.string.tighten_hint), color = Vk.Muted, fontSize = 12.sp)
}

// ------------------------------------------------------------------ look

@Composable
private fun FiltersPanel(look: Look, vm: EditorViewModel) {
    ChipRow {
        Chip(stringResource(R.string.filter_none), look.filter == null) { vm.setLook { it.copy(filter = null) } }
        Filters.PRESETS.forEach { p -> Chip(resName("filter", p.id), look.filter == p.id) { vm.setLook { it.copy(filter = p.id) } } }
    }
    if (look.filter != null) {
        LabeledSlider(stringResource(R.string.intensity) + ": ${(look.intensity * 100).roundToInt()}%", look.intensity, 0f..1f) { v ->
            vm.setLook { it.copy(intensity = v) }
        }
    }
}

@Composable
private fun AdjustPanel(look: Look, vm: EditorViewModel) {
    @Composable
    fun row(label: Int, v: Float, set: (Look, Float) -> Look) =
        LabeledSlider(stringResource(label) + ": ${(v * 100).roundToInt()}", v, -1f..1f) { x -> vm.setLook { set(it, (x * 50).roundToInt() / 50f) } }
    row(R.string.adj_brightness, look.brightness) { l, x -> l.copy(brightness = x) }
    row(R.string.adj_contrast, look.contrast) { l, x -> l.copy(contrast = x) }
    row(R.string.adj_saturation, look.saturation) { l, x -> l.copy(saturation = x) }
    row(R.string.adj_warmth, look.warmth) { l, x -> l.copy(warmth = x) }
    row(R.string.adj_tint, look.tint) { l, x -> l.copy(tint = x) }
    LabeledSlider(stringResource(R.string.adj_fade) + ": ${(look.fade * 100).roundToInt()}", look.fade, 0f..1f) { x -> vm.setLook { it.copy(fade = x) } }
    LabeledSlider(stringResource(R.string.adj_vignette) + ": ${(look.vignette * 100).roundToInt()}", look.vignette, 0f..1f) { x -> vm.setLook { it.copy(vignette = x) } }
    LabeledSlider(stringResource(R.string.adj_sharpen) + ": ${(look.sharpen * 100).roundToInt()}", look.sharpen, 0f..1f) { x -> vm.setLook { it.copy(sharpen = x) } }
}

@Composable
private fun BeautyPanel(look: Look, vm: EditorViewModel) {
    @Composable
    fun row(label: Int, v: Float, set: (Look, Float) -> Look) =
        LabeledSlider(stringResource(label) + ": ${(v * 100).roundToInt()}", v, 0f..1f) { x -> vm.setLook { set(it, (x * 50).roundToInt() / 50f) } }
    row(R.string.beauty_smooth, look.smooth) { l, x -> l.copy(smooth = x) }
    row(R.string.beauty_glow, look.glow) { l, x -> l.copy(glow = x) }
    row(R.string.beauty_lift, look.lift) { l, x -> l.copy(lift = x) }
    row(R.string.beauty_younger, look.younger) { l, x -> l.copy(younger = x) }
    row(R.string.beauty_bright, look.bright) { l, x -> l.copy(bright = x) }
    TextButton(onClick = { vm.setLook { it.copy(smooth = 0f, glow = 0f, lift = 0f, younger = 0f, bright = 0f) } }) {
        Text(stringResource(R.string.beauty_reset), color = Vk.Muted)
    }
}

// ------------------------------------------------------------------ tracks

@Composable
private fun AudioPanel(s: EditorState, vm: EditorViewModel) {
    val a = s.selectedAudio ?: return
    Text(a.name, color = Vk.Muted, fontSize = 12.sp, maxLines = 1)
    LabeledSlider(stringResource(R.string.volume_title) + ": ${(a.volume * 100).roundToInt()}%", a.volume, 0f..2f) { v ->
        vm.updateAudio { it.copy(volume = (v * 20).roundToInt() / 20f) }
    }
    SwitchRow(stringResource(R.string.mute), a.muted) { m -> vm.updateAudio { it.copy(muted = m) } }
    RangeSlider(
        value = a.trimStartUs / 1_000_000f..a.trimEndUs / 1_000_000f,
        onValueChange = { r ->
            val st = (r.start * 1_000_000).toLong(); val en = (r.endInclusive * 1_000_000).toLong()
            if (en - st > 300_000) vm.updateAudio { it.copy(trimStartUs = st, trimEndUs = en) }
        },
        valueRange = 0f..a.sourceDurationUs / 1_000_000f,
        colors = sliderColors(),
    )
    Text("${formatTime(a.trimStartUs)} – ${formatTime(a.trimEndUs)}", color = Vk.Muted, fontSize = 12.sp)
    LabeledSlider(stringResource(R.string.fade_in, a.fadeInUs / 1e6f), a.fadeInUs / 1e6f, 0f..5f) { v ->
        vm.updateAudio { it.copy(fadeInUs = (v * 10).roundToInt() * 100_000L) }
    }
    LabeledSlider(stringResource(R.string.fade_out, a.fadeOutUs / 1e6f), a.fadeOutUs / 1e6f, 0f..5f) { v ->
        vm.updateAudio { it.copy(fadeOutUs = (v * 10).roundToInt() * 100_000L) }
    }
    SwitchRow(stringResource(R.string.clean_enable), a.denoise.enabled) { e -> vm.updateAudio { it.copy(denoise = it.denoise.copy(enabled = e)) } }
    SwitchRow(stringResource(R.string.voice_enhance), a.enhance) { e -> vm.updateAudio { it.copy(enhance = e) } }
}

@Composable
private fun OverlayPanel(s: EditorState, vm: EditorViewModel) {
    val o = s.selectedOverlay ?: return
    LabeledSlider(stringResource(R.string.overlay_size) + ": ${(o.scale * 100).roundToInt()}%", o.scale, 0.15f..1f) { v -> vm.updateOverlay { it.copy(scale = v) } }
    LabeledSlider(stringResource(R.string.overlay_x), o.cx, 0f..1f) { v -> vm.updateOverlay { it.copy(cx = v) } }
    LabeledSlider(stringResource(R.string.overlay_y), o.cy, 0f..1f) { v -> vm.updateOverlay { it.copy(cy = v) } }
    LabeledSlider(stringResource(R.string.volume_title) + ": ${(o.volume * 100).roundToInt()}%", o.volume, 0f..2f) { v ->
        vm.updateOverlay { it.copy(volume = (v * 20).roundToInt() / 20f) }
    }
    SwitchRow(stringResource(R.string.mute), o.muted) { m -> vm.updateOverlay { it.copy(muted = m) } }
}

// ------------------------------------------------------------------ text

private val SWATCHES = listOf(
    0xFFFFFFFF, 0xFF111619, 0xFFFF6B4A, 0xFF4FD1B0, 0xFFFFD54A, 0xFFF4E9DA, 0xFF7C5CFF, 0xFF2F9BFF, 0xFFFF4F9A,
).map { it.toInt() }

@Composable
private fun StyleEditor(style: TextStyle, showPosition: Boolean, onChange: (TextStyle) -> Unit) {
    val context = LocalContext.current
    val renderer = remember { TextRenderer(context) }
    Text(stringResource(R.string.text_style), color = Vk.Muted, fontSize = 12.sp)
    ChipRow {
        TextStyle.PRESETS.forEach { (id, st) -> Chip(resName("style", id), style == st.copy(y = style.y)) { onChange(st.copy(y = style.y)) } }
    }
    Text(stringResource(R.string.text_font), color = Vk.Muted, fontSize = 12.sp)
    ChipRow {
        TextRenderer.FONTS.keys.forEach { f ->
            val family = remember(f) { FontFamily(renderer.typeface(f)) }
            Text(
                "Аа Bb", fontFamily = family, fontSize = 15.sp,
                color = if (style.font == f) Vk.Ink else Vk.Sand,
                modifier = Modifier.padding(end = 6.dp, bottom = 6.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (style.font == f) Vk.Mint else Vk.PanelHigh)
                    .clickable { onChange(style.copy(font = f)) }.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
    Text(stringResource(R.string.text_color), color = Vk.Muted, fontSize = 12.sp)
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 6.dp)) {
        SWATCHES.forEach { c ->
            Box(
                Modifier.padding(end = 8.dp).size(28.dp).clip(CircleShape).background(Color(c))
                    .border(if (style.color == c) 3.dp else 1.dp, if (style.color == c) Vk.Coral else Vk.Line, CircleShape)
                    .clickable { onChange(style.copy(color = c)) }
            )
        }
    }
    Text(stringResource(R.string.text_anim), color = Vk.Muted, fontSize = 12.sp)
    ChipRow {
        TextAnim.entries.forEach { a -> Chip(resName("anim", a.name), style.anim == a) { onChange(style.copy(anim = a)) } }
    }
    LabeledSlider(stringResource(R.string.text_size), style.size, 0.02f..0.12f) { onChange(style.copy(size = it)) }
    if (showPosition) {
        LabeledSlider(stringResource(R.string.captions_position), style.y, 0.1f..0.92f) { onChange(style.copy(y = it)) }
    }
    SwitchRow("ABC", style.uppercase) { onChange(style.copy(uppercase = it)) }
}

@Composable
private fun TextPanel(s: EditorState, vm: EditorViewModel) {
    val t = s.selectedText ?: return
    OutlinedTextField(
        value = t.text,
        onValueChange = { v -> vm.updateText { it.copy(text = v) } },
        placeholder = { Text(stringResource(R.string.text_hint)) },
        modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Vk.Sand, unfocusedTextColor = Vk.Sand, focusedBorderColor = Vk.Mint),
    )
    Text(stringResource(R.string.text_drag_hint), color = Vk.Muted, fontSize = 11.sp)
    LabeledSlider(stringResource(R.string.text_duration, t.durationUs / 1e6f), t.durationUs / 1e6f, 0.5f..15f) { v ->
        vm.updateText { it.copy(durationUs = (v * 10).roundToInt() * 100_000L) }
    }
    StyleEditor(t.style, showPosition = false) { st -> vm.updateText { it.copy(style = st) } }
}

// ------------------------------------------------------------------ captions

@Composable
private fun CaptionsPanel(s: EditorState, vm: EditorViewModel) {
    Text(stringResource(R.string.captions_lang), color = Vk.Muted, fontSize = 12.sp)
    ChipRow {
        Chip("Русский", s.captionLang == SpeechToText.Lang.RU) { vm.setCaptionLang(SpeechToText.Lang.RU) }
        Chip("English", s.captionLang == SpeechToText.Lang.EN) { vm.setCaptionLang(SpeechToText.Lang.EN) }
    }
    val job = s.captionJob
    if (job != null) {
        val label = if (s.captionStage == 1) R.string.captions_downloading else R.string.captions_recognizing
        Text(stringResource(label, (job * 100).roundToInt()), color = Vk.Sand, fontSize = 13.sp)
        LinearProgressIndicator(progress = { job }, modifier = Modifier.fillMaxWidth(), color = Vk.Coral)
        TextButton(onClick = vm::cancelCaptions) { Text(stringResource(R.string.cancel), color = Vk.Muted) }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = vm::autoCaptions,
                colors = ButtonDefaults.buttonColors(containerColor = Vk.Coral, contentColor = Vk.Ink),
            ) { Text(stringResource(R.string.captions_run)) }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = vm::clearCaptions) { Text(stringResource(R.string.captions_clear), color = Vk.Muted) }
        }
        Text(stringResource(R.string.captions_note), color = Vk.Muted, fontSize = 11.sp)
    }
    SwitchRow(stringResource(R.string.captions_show), s.timeline.captionsVisible) { vm.setCaptionsVisible(it) }
    StyleEditor(s.timeline.captionStyle, showPosition = true) { vm.setCaptionStyle(it) }
    // Editable lines, per clip, in source time.
    val lines = s.timeline.clips.flatMap { c -> Captions.group(c.words).map { c.id to it } }.take(200)
    if (lines.isNotEmpty()) {
        Text(stringResource(R.string.captions_lines), color = Vk.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        lines.forEach { (clipId, phrase) -> PhraseRow(clipId, phrase, vm) }
    }
}

@Composable
private fun PhraseRow(clipId: Long, phrase: app.vokadr.core.Phrase, vm: EditorViewModel) {
    var text by remember(phrase.text, phrase.startUs) { mutableStateOf(phrase.text) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        Text(formatTime(phrase.startUs), color = Vk.Muted, fontSize = 10.sp, modifier = Modifier.width(44.dp))
        OutlinedTextField(
            value = text, onValueChange = { text = it }, singleLine = true,
            modifier = Modifier.weight(1f),
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = Vk.Sand),
        )
        if (text != phrase.text) IconButton(onClick = { vm.editPhrase(clipId, phrase.startUs, phrase.endUs, text) }) {
            Icon(Icons.Rounded.Check, stringResource(R.string.done), tint = Vk.Mint)
        }
    }
}

@Composable
fun ExportDialog(state: ExportState, vm: EditorViewModel) {
    if (state == ExportState.Idle) return
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = {},
        containerColor = Vk.Panel,
        title = { Text(stringResource(R.string.export_title), color = Vk.Sand) },
        text = {
            Column {
                when (state) {
                    is ExportState.Running -> {
                        Text(stringResource(R.string.export_running, (state.progress * 100).roundToInt()), color = Vk.Sand)
                        Spacer(Modifier.width(8.dp))
                        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), color = Vk.Coral)
                        Text(stringResource(R.string.export_keep_open), color = Vk.Muted, fontSize = 12.sp)
                    }
                    is ExportState.Done -> Text(stringResource(R.string.export_done), color = Vk.Mint)
                    is ExportState.Failed -> Text(stringResource(R.string.export_failed, state.message), color = Vk.Coral)
                    ExportState.Idle -> Unit
                }
            }
        },
        confirmButton = {
            when (state) {
                is ExportState.Running -> TextButton(onClick = vm::cancelExport) { Text(stringResource(R.string.cancel), color = Vk.Coral) }
                is ExportState.Done -> Row {
                    TextButton(onClick = {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW).setDataAndType(state.uri, "video/mp4")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        )
                    }) { Text(stringResource(R.string.export_open), color = Vk.Mint) }
                    TextButton(onClick = { context.startActivity(shareIntent(state.uri)) }) {
                        Text(stringResource(R.string.export_share), color = Vk.Mint)
                    }
                }
                else -> Unit
            }
        },
        dismissButton = {
            if (state !is ExportState.Running) TextButton(onClick = vm::dismissExport) { Text(stringResource(R.string.close), color = Vk.Muted) }
        },
    )
}
