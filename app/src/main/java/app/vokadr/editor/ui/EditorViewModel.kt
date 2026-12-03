package app.vokadr.editor.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import app.vokadr.core.Clip
import app.vokadr.core.Cut
import app.vokadr.core.DenoiseSettings
import app.vokadr.core.Segment
import app.vokadr.core.SilenceParams
import app.vokadr.core.Timeline
import app.vokadr.core.processAll
import app.vokadr.editor.audio.AudioAnalysis
import app.vokadr.editor.audio.AudioDecoder
import app.vokadr.editor.audio.Denoisers
import app.vokadr.editor.audio.LevelProfile
import app.vokadr.editor.export.ExportOptions
import app.vokadr.editor.export.ExportResolution
import app.vokadr.editor.export.Exporter
import app.vokadr.editor.media.MediaProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Tool { TRIM, SPEED, VOLUME, CLEAN, TIGHTEN, ORDER }

sealed interface ExportState {
    data object Idle : ExportState
    data class Running(val progress: Float) : ExportState
    data class Done(val uri: Uri) : ExportState
    data class Failed(val message: String) : ExportState
}

enum class AbMode { NONE, LOADING, ORIGINAL, CLEANED }

data class EditorState(
    val timeline: Timeline = Timeline(),
    val selectedId: Long? = null,
    val tool: Tool? = null,
    val playing: Boolean = false,
    /** Playhead in display coordinates (cuts visible, speed applied). */
    val playheadUs: Long = 0,
    val options: ExportOptions = ExportOptions(),
    val silence: SilenceParams = SilenceParams(),
    val analyzing: Float? = null,
    val export: ExportState = ExportState.Idle,
    val ab: AbMode = AbMode.NONE,
    val message: String? = null,
    val importing: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
) {
    val selected: Clip? get() = timeline.clips.firstOrNull { it.id == selectedId }
}

class EditorViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx get() = getApplication<Application>()
    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state.asStateFlow()

    val engineName: String = Denoisers.engine.name

    val player: ExoPlayer = ExoPlayer.Builder(app).build()
    private var segments: List<Segment> = emptyList()
    private var nextId = 1L
    private val profiles = HashMap<Long, LevelProfile>() // per clip id, invalidated on trim/split
    private val _thumbs = MutableStateFlow<Map<Long, List<Bitmap>>>(emptyMap())
    val thumbnails: StateFlow<Map<Long, List<Bitmap>>> = _thumbs.asStateFlow()

    private var exportJob: Job? = null
    private var analyzeJob: Job? = null
    private var abJob: Job? = null

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it.copy(playing = isPlaying) }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = applySegmentParams()
        })
        viewModelScope.launch {
            while (isActive) {
                delay(33)
                if (player.isPlaying) _state.update { it.copy(playheadUs = currentDisplayUs()) }
            }
        }
    }

    // ---------------------------------------------------------------- import

    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(importing = true) }
            val clips = uris.mapNotNull { uri ->
                val info = MediaProbe.info(ctx, uri) ?: return@mapNotNull null
                if (info.durationUs <= 0) return@mapNotNull null
                Clip(nextId++, uri.toString(), info.durationUs, width = info.width, height = info.height)
            }
            if (clips.size < uris.size) toast("unreadable")
            editTimeline { it.add(clips) }
            _state.update { s -> s.copy(importing = false, selectedId = s.selectedId ?: clips.firstOrNull()?.id) }
            clips.forEach { loadThumbs(it) }
        }
    }

    private fun loadThumbs(c: Clip) {
        viewModelScope.launch {
            val count = (c.trimmedDurationUs / 1_500_000L).toInt().coerceIn(1, 16)
            val list = MediaProbe.thumbnails(ctx, Uri.parse(c.uri), c.trimStartUs, c.trimEndUs, count, 96)
            _thumbs.update { it + (c.id to list) }
        }
    }

    // ---------------------------------------------------------------- editing

    private fun editTimeline(f: (Timeline) -> Timeline) {
        val before = _state.value.timeline
        val after = f(before)
        if (after == before) return
        val keepUs = _state.value.playheadUs
        // Undo history: a burst of edits (slider drag) counts as one step.
        val now = SystemClock.uptimeMillis()
        if (now - lastEditAt > 600) {
            undoStack.addLast(before)
            if (undoStack.size > 100) undoStack.removeFirst()
        }
        lastEditAt = now
        redoStack.clear()
        _state.update {
            it.copy(
                timeline = after,
                playheadUs = keepUs.coerceAtMost(after.displayDurationUs),
                canUndo = undoStack.isNotEmpty(),
                canRedo = false,
            )
        }
        // Debounced: sliders (trim, speed, volume) fire many edits per second.
        rebuildJob?.cancel()
        rebuildJob = viewModelScope.launch {
            delay(120)
            rebuildPlaylist()
        }
    }

    private var rebuildJob: Job? = null

    private val undoStack = ArrayDeque<Timeline>()
    private val redoStack = ArrayDeque<Timeline>()
    private var lastEditAt = 0L

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(_state.value.timeline)
        applyHistory(prev)
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(_state.value.timeline)
        applyHistory(next)
    }

    private fun applyHistory(t: Timeline) {
        val old = _state.value.timeline
        lastEditAt = 0
        _state.update { s ->
            s.copy(
                timeline = t,
                selectedId = if (t.clips.any { it.id == s.selectedId }) s.selectedId else t.clips.firstOrNull()?.id,
                playheadUs = s.playheadUs.coerceAtMost(t.displayDurationUs),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
            )
        }
        val oldById = old.clips.associateBy { it.id }
        t.clips.forEach { c ->
            val o = oldById[c.id]
            if (o == null || o.trimStartUs != c.trimStartUs || o.trimEndUs != c.trimEndUs) {
                profiles.remove(c.id)
                loadThumbs(c)
            }
        }
        rebuildJob?.cancel()
        rebuildJob = viewModelScope.launch {
            delay(60)
            rebuildPlaylist()
        }
    }

    fun select(id: Long?) = _state.update { it.copy(selectedId = id, tool = if (id == null) null else it.tool) }
    fun openTool(t: Tool?) = _state.update { it.copy(tool = t) }

    fun splitAtPlayhead() {
        val s = _state.value
        val (idx, src) = s.timeline.displayToSource(s.playheadUs) ?: return
        val c = s.timeline.clips[idx]
        val newId = nextId++
        editTimeline { it.split(c.id, src, newId) }
        if (_state.value.timeline.clips.size > s.timeline.clips.size) {
            profiles.remove(c.id)
            _state.value.timeline.clips.filter { it.id == c.id || it.id == newId }.forEach { loadThumbs(it) }
        } else toast("split_edge")
    }

    fun delete() {
        val id = _state.value.selectedId ?: return
        editTimeline { it.delete(id) }
        _state.update { it.copy(selectedId = it.timeline.clips.firstOrNull()?.id, tool = null) }
    }

    fun move(delta: Int) { val id = _state.value.selectedId ?: return; editTimeline { it.move(id, delta) } }

    fun trim(startUs: Long, endUs: Long) {
        val id = _state.value.selectedId ?: return
        editTimeline { it.trim(id, startUs, endUs) }
    }

    fun trimFinished() {
        _state.value.selected?.let { profiles.remove(it.id); loadThumbs(it) }
    }

    fun setSpeed(v: Float) = updateSelected { it.copy(speed = v) }
    fun setVolume(v: Float) = updateSelected { it.copy(volume = v) }
    fun setDenoise(d: DenoiseSettings) = updateSelected { it.copy(denoise = d) }
    fun setDenoiseAll(enabled: Boolean) = editTimeline { t ->
        t.copy(clips = t.clips.map { it.copy(denoise = it.denoise.copy(enabled = enabled)) })
    }

    private fun updateSelected(f: (Clip) -> Clip) {
        val id = _state.value.selectedId ?: return
        editTimeline { it.update(id, f) }
    }

    fun toggleCut(clipId: Long, cutIndex: Int) = editTimeline { t ->
        t.update(clipId) { c ->
            c.copy(cuts = c.cuts.mapIndexed { i, cut -> if (i == cutIndex) cut.copy(restored = !cut.restored) else cut })
        }
    }

    fun restoreAllCuts() = editTimeline { t -> t.copy(clips = t.clips.map { it.copy(cuts = emptyList()) }) }

    fun setSilenceParams(p: SilenceParams) {
        _state.update { it.copy(silence = p) }
    }

    fun setOptions(o: ExportOptions) = _state.update { it.copy(options = o) }

    // ---------------------------------------------------------------- silence removal

    /** Finds pauses in the selected clip (or all clips) on denoised audio, then cuts them. */
    fun findPauses(allClips: Boolean) {
        analyzeJob?.cancel()
        analyzeJob = viewModelScope.launch {
            val s = _state.value
            val targets = if (allClips) s.timeline.clips else listOfNotNull(s.selected)
            _state.update { it.copy(analyzing = 0f) }
            try {
                val newCuts = HashMap<Long, List<Cut>>()
                targets.forEachIndexed { i, clip ->
                    val profile = profiles[clip.id] ?: try {
                        AudioAnalysis.profile(ctx, clip) { p ->
                            _state.update { it.copy(analyzing = (i + p) / targets.size) }
                        }.also { profiles[clip.id] = it }
                    } catch (e: AudioDecoder.NoAudioTrackException) {
                        null
                    }
                    if (profile != null) {
                        newCuts[clip.id] = AudioAnalysis.cutsFor(clip, profile, _state.value.silence)
                    }
                }
                editTimeline { t -> newCuts.entries.fold(t) { acc, e -> acc.update(e.key) { it.copy(cuts = e.value) } } }
                val removed = _state.value.timeline.clips.sumOf { c -> c.cuts.count { !it.restored } }
                toast("cuts:$removed")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("error:${e.message}")
            } finally {
                _state.update { it.copy(analyzing = null) }
            }
        }
    }

    fun cancelAnalysis() { analyzeJob?.cancel() }

    // ---------------------------------------------------------------- before/after preview

    fun playAb(cleaned: Boolean) {
        val clip = _state.value.selected ?: return
        abJob?.cancel()
        player.pause()
        abJob = viewModelScope.launch {
            try {
                _state.update { it.copy(ab = AbMode.LOADING) }
                val dry = AudioAnalysis.loadPreview(ctx, clip)
                val audio = if (!cleaned) dry else withContext(Dispatchers.Default) {
                    Denoisers.create().use { it.processAll(dry, clip.denoise.strength).first }
                }
                _state.update { it.copy(ab = if (cleaned) AbMode.CLEANED else AbMode.ORIGINAL) }
                AudioAnalysis.play(audio)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("error:${e.message}")
            } finally {
                _state.update { it.copy(ab = AbMode.NONE) }
            }
        }
    }

    fun stopAb() { abJob?.cancel() }

    // ---------------------------------------------------------------- export

    fun startExport() {
        if (exportJob?.isActive == true) return
        val s = _state.value
        if (s.timeline.clips.isEmpty()) return
        player.pause()
        exportJob = viewModelScope.launch {
            _state.update { it.copy(export = ExportState.Running(0f)) }
            try {
                val uri = Exporter(ctx).export(s.timeline, s.options) { p ->
                    _state.update { it.copy(export = ExportState.Running(p)) }
                }
                _state.update { it.copy(export = ExportState.Done(uri)) }
            } catch (e: CancellationException) {
                _state.update { it.copy(export = ExportState.Idle) }
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(export = ExportState.Failed(e.message ?: e.javaClass.simpleName)) }
            }
        }
    }

    fun cancelExport() { exportJob?.cancel() }
    fun dismissExport() = _state.update { it.copy(export = ExportState.Idle) }
    fun setResolution(r: ExportResolution) = setOptions(_state.value.options.copy(resolution = r))

    // ---------------------------------------------------------------- playback

    private fun rebuildPlaylist() {
        val t = _state.value.timeline
        segments = t.segments()
        val items = segments.map { seg ->
            MediaItem.Builder()
                .setUri(seg.clip.uri)
                .setMediaId("${seg.clip.id}:${seg.ordinal}")
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(seg.range.startUs / 1000)
                        .setEndPositionMs(seg.range.endUs / 1000)
                        .build()
                )
                .build()
        }
        val wasPlaying = player.isPlaying
        player.setMediaItems(items, false)
        player.prepare()
        seekToDisplay(_state.value.playheadUs)
        if (wasPlaying) player.play()
    }

    private fun applySegmentParams() {
        val seg = segments.getOrNull(player.currentMediaItemIndex) ?: return
        player.volume = seg.clip.volume.coerceIn(0f, 1f)
        if (player.playbackParameters.speed != seg.clip.speed) {
            player.playbackParameters = PlaybackParameters(seg.clip.speed)
        }
    }

    /** Current segment, used by the preview to show punch-in zoom. */
    fun currentSegment(): Segment? = segments.getOrNull(player.currentMediaItemIndex)

    private fun currentDisplayUs(): Long {
        val seg = segments.getOrNull(player.currentMediaItemIndex) ?: return 0
        val src = seg.range.startUs + player.currentPosition * 1000
        return _state.value.timeline.sourceToDisplay(seg.clipIndex, src)
    }

    fun togglePlay() {
        if (player.isPlaying) { player.pause(); return }
        if (segments.isEmpty()) return
        player.setSeekParameters(SeekParameters.EXACT)
        if (player.playbackState == Player.STATE_ENDED) seekToDisplay(0)
        stopAb()
        player.play()
    }

    /** Called while the user scrubs the timeline. */
    fun scrubTo(displayUs: Long) {
        if (player.isPlaying) player.pause()
        // Snap to the nearest keyframe while scrubbing: much faster than frame-exact seeks.
        player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
        val d = displayUs.coerceIn(0, _state.value.timeline.displayDurationUs)
        _state.update { it.copy(playheadUs = d) }
        seekToDisplay(d)
    }

    /** Called when the user lets go of the timeline: settle on the exact frame. */
    fun scrubEnd() {
        player.setSeekParameters(SeekParameters.EXACT)
        seekToDisplay(_state.value.playheadUs)
    }

    private fun seekToDisplay(displayUs: Long) {
        val (clipIdx, src) = _state.value.timeline.displayToSource(displayUs) ?: return
        // Find the segment containing src, or the next one if src falls inside a cut.
        val i = segments.indexOfFirst { it.clipIndex == clipIdx && src < it.range.endUs }
            .takeIf { it >= 0 } ?: segments.indexOfFirst { it.clipIndex > clipIdx }.takeIf { it >= 0 } ?: return
        val seg = segments[i]
        val pos = (src - seg.range.startUs).coerceAtLeast(0) / 1000
        player.seekTo(i, pos)
        applySegmentParams()
    }

    // ---------------------------------------------------------------- misc

    private fun toast(code: String) = _state.update { it.copy(message = code) }
    fun messageShown() = _state.update { it.copy(message = null) }
    fun toastStorageDenied() = toast("storage")

    override fun onCleared() {
        player.release()
        super.onCleared()
    }
}
