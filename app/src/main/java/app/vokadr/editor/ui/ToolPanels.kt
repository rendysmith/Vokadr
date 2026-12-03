@file:OptIn(ExperimentalMaterial3Api::class)

package app.vokadr.editor.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vokadr.editor.R
import app.vokadr.editor.ui.theme.Vk
import kotlin.math.roundToInt

/** Card-style panel that replaces the tool strip while a tool is open. */
@Composable
fun ToolPanel(tool: Tool, s: EditorState, vm: EditorViewModel) {
    val clip = s.selected ?: return
    val title = when (tool) {
        Tool.TRIM -> R.string.trim_title
        Tool.SPEED -> R.string.speed_title
        Tool.VOLUME -> R.string.volume_title
        Tool.CLEAN -> R.string.clean_title
        Tool.TIGHTEN -> R.string.tighten_title
        Tool.ORDER -> R.string.order_title
    }
    Column(
        Modifier.fillMaxWidth().background(Vk.Panel, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .heightIn(max = 340.dp).padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(title), color = Vk.Sand, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { vm.stopAb(); vm.openTool(null) }) {
                Icon(Icons.Rounded.Check, stringResource(R.string.done), tint = Vk.Mint)
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            when (tool) {
                Tool.TRIM -> {
                    val d = clip.sourceDurationUs / 1_000_000f
                    RangeSlider(
                        value = clip.trimStartUs / 1_000_000f..clip.trimEndUs / 1_000_000f,
                        onValueChange = { r -> vm.trim((r.start * 1_000_000).toLong(), (r.endInclusive * 1_000_000).toLong()) },
                        onValueChangeFinished = vm::trimFinished,
                        valueRange = 0f..d,
                        colors = sliderColors(),
                    )
                    Text("${formatTime(clip.trimStartUs)} – ${formatTime(clip.trimEndUs)}", color = Vk.Muted, fontSize = 12.sp)
                }
                Tool.SPEED -> LabeledSlider("%.2f×".format(clip.speed), clip.speed, 0.25f..3f, steps = 10) {
                    vm.setSpeed((it * 4).roundToInt() / 4f)
                }
                Tool.VOLUME -> LabeledSlider("${(clip.volume * 100).roundToInt()}%", clip.volume, 0f..2f) {
                    vm.setVolume((it * 20).roundToInt() / 20f)
                }
                Tool.CLEAN -> CleanPanel(s, vm)
                Tool.TIGHTEN -> TightenPanel(s, vm)
                Tool.ORDER -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { vm.move(-1) }) { Text(stringResource(R.string.move_left)) }
                    OutlinedButton(onClick = { vm.move(1) }) { Text(stringResource(R.string.move_right)) }
                }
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
    Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps, colors = sliderColors())
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Vk.Sand, modifier = Modifier.weight(1f))
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Vk.Mint, checkedThumbColor = Vk.Ink),
        )
    }
}

@Composable
private fun ColumnScope.CleanPanel(s: EditorState, vm: EditorViewModel) {
    val clip = s.selected ?: return
    SwitchRow(stringResource(R.string.clean_enable), clip.denoise.enabled) {
        vm.setDenoise(clip.denoise.copy(enabled = it))
    }
    LabeledSlider(
        stringResource(R.string.clean_strength) + ": ${(clip.denoise.strength * 100).roundToInt()}%",
        clip.denoise.strength, 0f..1f,
    ) { vm.setDenoise(clip.denoise.copy(strength = it)) }
    Text(stringResource(R.string.ab_hint), color = Vk.Muted, fontSize = 12.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val busy = s.ab != AbMode.NONE
        OutlinedButton(onClick = { vm.playAb(false) }) {
            Text(stringResource(R.string.ab_original), color = if (s.ab == AbMode.ORIGINAL) Vk.Coral else Vk.Sand)
        }
        OutlinedButton(onClick = { vm.playAb(true) }) {
            Text(stringResource(R.string.ab_cleaned), color = if (s.ab == AbMode.CLEANED) Vk.Mint else Vk.Sand)
        }
        if (busy) TextButton(onClick = vm::stopAb) { Text(stringResource(R.string.ab_stop), color = Vk.Muted) }
    }
    if (s.ab == AbMode.LOADING) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Vk.Mint)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.clean_engine, vm.engineName), color = Vk.Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = { vm.setDenoiseAll(true) }) { Text(stringResource(R.string.clean_all), color = Vk.Mint) }
    }
}

@Composable
private fun ColumnScope.TightenPanel(s: EditorState, vm: EditorViewModel) {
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
            Button(
                onClick = { vm.findPauses(false) },
                colors = ButtonDefaults.buttonColors(containerColor = Vk.Coral, contentColor = Vk.Ink),
            ) { Text(stringResource(R.string.tighten_this)) }
            OutlinedButton(onClick = { vm.findPauses(true) }) { Text(stringResource(R.string.tighten_all), color = Vk.Sand) }
            TextButton(onClick = vm::restoreAllCuts) { Text(stringResource(R.string.tighten_restore), color = Vk.Muted) }
        }
    }
    Text(stringResource(R.string.tighten_hint), color = Vk.Muted, fontSize = 12.sp)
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
