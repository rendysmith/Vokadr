package app.vokadr.editor.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import app.vokadr.core.AudioItem
import app.vokadr.core.Captions
import app.vokadr.core.Clip
import app.vokadr.core.Cut
import app.vokadr.core.DenoiseSettings
import app.vokadr.core.FaceBox
import app.vokadr.core.Look
import app.vokadr.core.OverlayItem
import app.vokadr.core.Project
import app.vokadr.core.Segment
import app.vokadr.core.SilenceParams
import app.vokadr.core.SpeedCurve
import app.vokadr.core.TextItem
import app.vokadr.core.TextStyle
import app.vokadr.core.TimeRange
import app.vokadr.core.Timeline
import app.vokadr.core.VoiceEnhancer
import app.vokadr.core.Word
import app.vokadr.core.processAll
import app.vokadr.editor.audio.AudioAnalysis
import app.vokadr.editor.audio.AudioDecoder
import app.vokadr.editor.audio.Denoisers
import app.vokadr.editor.audio.LevelProfile
import app.vokadr.editor.effects.FaceFinder
import app.vokadr.editor.effects.LookEffects
import app.vokadr.editor.export.ExportOptions
import app.vokadr.editor.export.ExportResolution
import app.vokadr.editor.export.Exporter
import app.vokadr.editor.media.MediaProbe
import app.vokadr.editor.project.ProjectStore
import app.vokadr.editor.text.SpeechToText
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

enum class Tool { TRIM, SPEED, VOLUME, VOICE, TIGHTEN, ORDER, FILTERS, ADJUST, BEAUTY, TEXT, CAPTIONS, AUDIO, OVERLAY, TRACK }

/** What the user has tapped on the timeline. */
sealed interface Sel {
    data class ClipSel(val id: Long) : Sel
    data class AudioSel(val id: Long) : Sel
    data class OverlaySel(val id: Long) : Sel
    data class TextSel(val id: Long) : Sel
}

sealed interface ExportState {
    data object Idle : ExportState
    data class Running(val progress: Float) : ExportState
    data class Done(val uri: Uri) : ExportState
    data class Failed(val message: String) : ExportState
}

enum class AbMode { NONE, LOADING, ORIGINAL, CLEANED }

data class EditorState(
    val timeline: Timeline = Timeline(),
    val sel: Sel? = null,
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
    val projectName: String = "",
    val dirty: Boolean = false,
    /** Subtitle job: model download or recognition progress, null when idle. */
    val captionJob: Float? = null,
    val captionStage: Int = 0,
    val captionLang: SpeechToText.Lang = SpeechToText.Lang.RU,
) {
    val selectedId: Long? get() = (sel as? Sel.ClipSel)?.id
    val selected: Clip? get() = timeline.clips.firstOrNull { it.id == selectedId }
    val selectedAudio: AudioItem? get() = (sel as? Sel.AudioSel)?.let { s -> timeline.audio.firstOrNull { it.id == s.id } }
    val selectedOverlay: OverlayItem? get() = (sel as? Sel.OverlaySel)?.let { s -> timeline.overlays.firstOrNull { it.id == s.id } }
    val selectedText: TextItem? get() = (sel as? Sel.TextSel)?.let { s -> timeline.texts.firstOrNull { it.id == s.id } }
}

class EditorViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx get() = getApplication<Application>()
    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state.asStateFlow()

    val engineName: String = Denoisers.engine.name
    private val store = ProjectStore(app)

    val player: ExoPlayer = ExoPlayer.Builder(app).build()
    private var segments: List<Segment> = emptyList()
    private var nextId = 1L
    private val profiles = HashMap<Long, LevelProfile>()
    private val _thumbs = MutableStateFlow<Map<Long, List<Bitmap>>>(emptyMap())
    val thumbnails: StateFlow<Map<Long, List<Bitmap>>> = _thumbs.asStateFlow()

    /** Extra players for music tracks and picture-in-picture overlays (preview only). */
    private val auxPlayers = HashMap<Long, ExoPlayer>()

    private var exportJob: Job? = null
    private var analyzeJob: Job? = null
    private var abJob: Job? = null
    private var captionJob: Job? = null
    private var autosaveJob: Job? = null
    private var rebuildJob: Job? = null
    private var appliedLook: Pair<Look, FaceBox?>? = null
    /** Read by the preview shaders on the GL thread for every frame. */
    @Volatile private var liveLook: Pair<Look, FaceBox?> = Look() to null
    /** Every message shown to the user, in order (the UI consumes [EditorState.message] at once). */
    val messageLog: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())

    init {
        // Effects pipeline: must be set before the first prepare, or the renderer never creates it.
        player.setVideoEffects(LookEffects.live { liveLook })
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                // Never stay silently stuck: report the cause and rebuild the playlist.
                android.util.Log.e("Vokadr", "Preview player error", error)
                toast("error:" + (error.errorCodeName))
                viewModelScope.launch { delay(200); rebuildPlaylist() }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it.copy(playing = isPlaying) }
                syncAux(force = true)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = applySegmentParams()
        })
        viewModelScope.launch {
            var tick = 0
            var stuckTicks = 0
            var stuckPos = -1L
            while (isActive) {
                delay(33)
                // Watchdog: the effects pipeline can stall in BUFFERING after quick seeks. If play was
                // requested and nothing moves for ~1.5 s, seek to the same spot to restart it.
                if (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING) {
                    val pos = player.currentPosition
                    if (pos == stuckPos) stuckTicks++ else { stuckTicks = 0; stuckPos = pos }
                    if (stuckTicks >= 45) {
                        android.util.Log.w("Vokadr", "Preview stalled while buffering at $pos ms; re-seeking")
                        stuckTicks = 0
                        player.seekTo(player.currentMediaItemIndex, pos)
                    }
                } else { stuckTicks = 0; stuckPos = -1L }
                if (player.isPlaying) {
                    applyCurveSpeed()
                    _state.update { it.copy(playheadUs = currentDisplayUs()) }
                }
                if (++tick % 8 == 0) syncAux(force = false)
            }
        }
        viewModelScope.launch { restoreAutosave() }
    }

    // ================================================================ project files

    private fun project(): Project {
        val s = _state.value
        return Project(
            name = s.projectName, timeline = s.timeline, silence = s.silence, punchIn = s.options.punchIn,
            resolution = if (s.options.resolution == ExportResolution.P720) 720 else 1080,
            nextId = nextId,
        )
    }

    private fun load(p: Project, name: String) {
        nextId = maxOf(p.nextId, maxId(p.timeline) + 1)
        undoStack.clear(); redoStack.clear()
        profiles.clear()
        _thumbs.value = emptyMap()
        _state.update {
            it.copy(
                timeline = p.timeline, sel = p.timeline.clips.firstOrNull()?.let { c -> Sel.ClipSel(c.id) }, tool = null,
                playheadUs = 0, silence = p.silence, projectName = name,
                options = it.options.copy(punchIn = p.punchIn, resolution = if (p.resolution == 720) ExportResolution.P720 else ExportResolution.P1080),
                canUndo = false, canRedo = false,
            )
        }
        p.timeline.clips.forEach { loadThumbs(it) }
        rebuildPlaylist()
    }

    private fun maxId(t: Timeline): Long =
        (t.clips.map { it.id } + t.audio.map { it.id } + t.overlays.map { it.id } + t.texts.map { it.id }).maxOrNull() ?: 0

    private suspend fun restoreAutosave() {
        val p = store.readAutosave() ?: return
        if (p.timeline.clips.isEmpty() && p.timeline.audio.isEmpty()) return
        load(p, p.name)
        _state.update { it.copy(dirty = store.currentUri == null) }
        toast("restored")
    }

    private fun scheduleAutosave() {
        autosaveJob?.cancel()
        autosaveJob = viewModelScope.launch {
            delay(1200)
            runCatching { store.writeAutosave(project()) }
        }
    }

    fun newProject() {
        player.stop(); player.clearMediaItems()
        store.currentUri = null
        load(Project(), "")
        _state.update { it.copy(dirty = false, sel = null) }
        viewModelScope.launch { store.clearAutosave() }
    }

    /** Save to the current file; returns false when a "Save as" dialog is needed. */
    fun save(): Boolean {
        val uri = store.currentUri ?: return false
        saveAs(uri)
        return true
    }

    fun saveAs(uri: Uri) {
        viewModelScope.launch {
            try {
                val name = store.displayName(uri)?.removeSuffix(".${Project.EXTENSION}") ?: _state.value.projectName
                _state.update { it.copy(projectName = name) }
                store.saveTo(uri, project())
                store.writeAutosave(project())
                _state.update { it.copy(dirty = false) }
                toast("saved")
            } catch (e: Exception) {
                toast("error:${e.message}")
            }
        }
    }

    fun open(uri: Uri) {
        viewModelScope.launch {
            try {
                val p = store.open(uri)
                load(p, store.displayName(uri)?.removeSuffix(".${Project.EXTENSION}") ?: p.name)
                store.writeAutosave(project())
                _state.update { it.copy(dirty = false) }
            } catch (e: Exception) {
                toast("error:${e.message}")
            }
        }
    }

    fun suggestedFileName(): String = (_state.value.projectName.ifBlank { "Vokadr" }) + ".${Project.EXTENSION}"

    // ================================================================ import

    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(importing = true) }
            val clips = uris.mapNotNull { uri ->
                store.keepMediaAccess(uri)
                val info = MediaProbe.info(ctx, uri) ?: return@mapNotNull null
                if (info.durationUs <= 0) return@mapNotNull null
                Clip(nextId++, uri.toString(), info.durationUs, width = info.width, height = info.height)
            }
            if (clips.size < uris.size) toast("unreadable")
            editTimeline { it.add(clips) }
            _state.update { s -> s.copy(importing = false, sel = s.sel ?: clips.firstOrNull()?.let { Sel.ClipSel(it.id) }) }
            clips.forEach { loadThumbs(it) }
        }
    }

    /** Music, voice-over or the sound of a video, placed at the playhead on a new audio track. */
    fun importAudio(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            var at = _state.value.playheadUs
            val items = uris.mapNotNull { uri ->
                store.keepMediaAccess(uri)
                val dur = MediaProbe.duration(ctx, uri) ?: return@mapNotNull null
                AudioItem(nextId++, uri.toString(), MediaProbe.displayName(ctx, uri) ?: "Audio", dur, startUs = at).also { at += dur }
            }
            if (items.isEmpty()) { toast("unreadable"); return@launch }
            editTimeline { it.copy(audio = it.audio + items) }
            _state.update { it.copy(sel = Sel.AudioSel(items.first().id), tool = null) }
        }
    }

    /** Picture-in-picture video placed at the playhead. */
    fun importOverlay(uris: List<Uri>) {
        val uri = uris.firstOrNull() ?: return
        viewModelScope.launch {
            store.keepMediaAccess(uri)
            val info = MediaProbe.info(ctx, uri)
            if (info == null) { toast("unreadable"); return@launch }
            val item = OverlayItem(nextId++, uri.toString(), info.durationUs, startUs = _state.value.playheadUs, width = info.width, height = info.height)
            editTimeline { it.copy(overlays = it.overlays + item) }
            _state.update { it.copy(sel = Sel.OverlaySel(item.id), tool = Tool.OVERLAY) }
        }
    }

    private fun loadThumbs(c: Clip) {
        viewModelScope.launch {
            val count = (c.trimmedDurationUs / 1_500_000L).toInt().coerceIn(1, 16)
            val list = MediaProbe.thumbnails(ctx, Uri.parse(c.uri), c.trimStartUs, c.trimEndUs, count, 96)
            _thumbs.update { it + (c.id to list) }
        }
    }

    // ================================================================ editing + history

    private val undoStack = ArrayDeque<Timeline>()
    private val redoStack = ArrayDeque<Timeline>()
    private var lastEditAt = 0L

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
                dirty = true,
            )
        }
        scheduleRebuild(120)
        scheduleAutosave()
    }

    private fun scheduleRebuild(delayMs: Long) {
        rebuildJob?.cancel()
        rebuildJob = viewModelScope.launch {
            delay(delayMs)
            rebuildPlaylist()
        }
    }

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
                sel = s.sel?.takeIf { selExists(t, it) } ?: t.clips.firstOrNull()?.let { Sel.ClipSel(it.id) },
                playheadUs = s.playheadUs.coerceAtMost(t.displayDurationUs),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                dirty = true,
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
        scheduleRebuild(60)
        scheduleAutosave()
    }

    private fun selExists(t: Timeline, s: Sel) = when (s) {
        is Sel.ClipSel -> t.clips.any { it.id == s.id }
        is Sel.AudioSel -> t.audio.any { it.id == s.id }
        is Sel.OverlaySel -> t.overlays.any { it.id == s.id }
        is Sel.TextSel -> t.texts.any { it.id == s.id }
    }

    fun select(id: Long?) = selectItem(id?.let { Sel.ClipSel(it) })

    fun selectItem(s: Sel?) = _state.update {
        val tool = when (s) {
            null -> null
            is Sel.TextSel -> if (it.tool == Tool.TEXT) Tool.TEXT else null
            else -> null
        }
        it.copy(sel = s, tool = tool)
    }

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
        when (val s = _state.value.sel ?: return) {
            is Sel.ClipSel -> editTimeline { it.delete(s.id) }
            is Sel.AudioSel -> editTimeline { t -> t.copy(audio = t.audio.filterNot { it.id == s.id }) }
            is Sel.OverlaySel -> editTimeline { t -> t.copy(overlays = t.overlays.filterNot { it.id == s.id }) }
            is Sel.TextSel -> editTimeline { t -> t.copy(texts = t.texts.filterNot { it.id == s.id }) }
        }
        _state.update { it.copy(sel = null, tool = null) }
    }

    /** Copies the selected item: clips go right after themselves, track items after their end. */
    fun duplicate() {
        val id = nextId++
        when (val s = _state.value.sel ?: return) {
            is Sel.ClipSel -> {
                editTimeline { it.duplicate(s.id, id) }
                _state.value.timeline.clips.firstOrNull { it.id == id }?.let { loadThumbs(it) }
                _state.update { it.copy(sel = Sel.ClipSel(id)) }
            }
            is Sel.AudioSel -> editTimeline { t ->
                val a = t.audio.first { it.id == s.id }
                t.copy(audio = t.audio + a.copy(id = id, startUs = a.startUs + a.durationUs))
            }.also { _state.update { it.copy(sel = Sel.AudioSel(id)) } }
            is Sel.OverlaySel -> editTimeline { t ->
                val o = t.overlays.first { it.id == s.id }
                t.copy(overlays = t.overlays + o.copy(id = id, startUs = o.startUs + o.durationUs))
            }.also { _state.update { it.copy(sel = Sel.OverlaySel(id)) } }
            is Sel.TextSel -> editTimeline { t ->
                val x = t.texts.first { it.id == s.id }
                t.copy(texts = t.texts + x.copy(id = id, startUs = x.startUs + x.durationUs))
            }.also { _state.update { it.copy(sel = Sel.TextSel(id)) } }
        }
    }

    fun move(delta: Int) { val id = _state.value.selectedId ?: return; editTimeline { it.move(id, delta) } }

    fun trim(startUs: Long, endUs: Long) {
        val id = _state.value.selectedId ?: return
        editTimeline { it.trim(id, startUs, endUs) }
    }

    fun trimFinished() {
        _state.value.selected?.let { profiles.remove(it.id); loadThumbs(it) }
    }

    /** Clips a tool acts on: the selected clip, or every clip when nothing is selected. */
    private fun targets(): List<Long> = _state.value.selectedId?.let { listOf(it) } ?: _state.value.timeline.clips.map { it.id }

    private fun updateTargets(f: (Clip) -> Clip) {
        val ids = targets().toSet()
        editTimeline { t -> t.copy(clips = t.clips.map { if (it.id in ids) f(it) else it }) }
    }

    fun setSpeed(v: Float) = updateTargets { it.copy(speed = v, curve = null) }
    fun setCurve(c: SpeedCurve?) = updateTargets { it.copy(curve = c) }
    fun setVolume(v: Float) = updateTargets { it.copy(volume = v) }
    fun setDenoise(d: DenoiseSettings) = updateTargets { it.copy(denoise = d) }
    fun setEnhance(on: Boolean) = updateTargets { it.copy(enhance = on) }
    fun setDenoiseAll(enabled: Boolean) = editTimeline { t ->
        t.copy(clips = t.clips.map { it.copy(denoise = it.denoise.copy(enabled = enabled)) })
    }

    fun setLook(f: (Look) -> Look) {
        updateTargets { it.copy(look = f(it.look)) }
        val needFace = _state.value.timeline.clips.filter { it.id in targets() && it.look.lift > 0f && it.face == null }
        needFace.forEach { c -> findFace(c) }
    }

    private val faceJobs = HashSet<Long>()
    private fun findFace(c: Clip) {
        if (!faceJobs.add(c.id)) return
        viewModelScope.launch {
            val box = runCatching { FaceFinder.find(ctx, Uri.parse(c.uri), c.trimStartUs, c.trimEndUs) }.getOrNull()
            faceJobs.remove(c.id)
            if (box != null) {
                // Not an undo step: it is derived data.
                _state.update { s -> s.copy(timeline = s.timeline.update(c.id) { it.copy(face = box) }) }
                appliedLook = null
                applySegmentParams()
                scheduleAutosave()
            } else toast("noface")
        }
    }

    fun setMainVolume(v: Float) = editTimeline { it.copy(mainVolume = v) }
    fun setMainMuted(m: Boolean) = editTimeline { it.copy(mainMuted = m) }

    fun updateAudio(f: (AudioItem) -> AudioItem) {
        val id = (_state.value.sel as? Sel.AudioSel)?.id ?: return
        editTimeline { it.updateAudio(id, f) }
    }

    fun updateOverlay(f: (OverlayItem) -> OverlayItem) {
        val id = (_state.value.sel as? Sel.OverlaySel)?.id ?: return
        editTimeline { it.updateOverlay(id, f) }
    }

    fun moveItem(s: Sel, startUs: Long) = editTimeline { t ->
        val v = startUs.coerceAtLeast(0)
        when (s) {
            is Sel.AudioSel -> t.updateAudio(s.id) { it.copy(startUs = v) }
            is Sel.OverlaySel -> t.updateOverlay(s.id) { it.copy(startUs = v) }
            is Sel.TextSel -> t.updateText(s.id) { it.copy(startUs = v) }
            is Sel.ClipSel -> t
        }
    }

    fun toggleCut(clipId: Long, cutIndex: Int) = editTimeline { t ->
        t.update(clipId) { c ->
            c.copy(cuts = c.cuts.mapIndexed { i, cut -> if (i == cutIndex) cut.copy(restored = !cut.restored) else cut })
        }
    }

    fun restoreAllCuts() = editTimeline { t -> t.copy(clips = t.clips.map { it.copy(cuts = emptyList()) }) }

    fun setSilenceParams(p: SilenceParams) {
        _state.update { it.copy(silence = p, dirty = true) }
        scheduleAutosave()
    }

    fun setOptions(o: ExportOptions) {
        _state.update { it.copy(options = o) }
        scheduleAutosave()
    }

    // ================================================================ texts and subtitles

    fun addText(defaultText: String) {
        val item = TextItem(nextId++, defaultText, startUs = _state.value.playheadUs)
        editTimeline { it.copy(texts = it.texts + item) }
        _state.update { it.copy(sel = Sel.TextSel(item.id), tool = Tool.TEXT) }
    }

    fun updateText(f: (TextItem) -> TextItem) {
        val id = (_state.value.sel as? Sel.TextSel)?.id ?: return
        editTimeline { it.updateText(id, f) }
    }

    fun setCaptionStyle(st: TextStyle) = editTimeline { it.copy(captionStyle = st) }
    fun setCaptionsVisible(v: Boolean) = editTimeline { it.copy(captionsVisible = v) }
    fun setCaptionLang(l: SpeechToText.Lang) = _state.update { it.copy(captionLang = l) }
    fun clearCaptions() = editTimeline { t -> t.copy(clips = t.clips.map { it.copy(words = emptyList()) }) }

    /** Replaces one subtitle line of a clip ([start], [end] in source time). */
    fun editPhrase(clipId: Long, start: Long, end: Long, text: String) = editTimeline { t ->
        t.update(clipId) { c ->
            val keep = c.words.filter { it.endUs <= start || it.startUs >= end }
            c.copy(words = (keep + Captions.retime(start, end, text)).sortedBy { it.startUs })
        }
    }

    /** Downloads the speech model if needed and recognizes speech in every clip. */
    fun autoCaptions() {
        captionJob?.cancel()
        captionJob = viewModelScope.launch {
            val lang = _state.value.captionLang
            try {
                if (!SpeechToText.isModelReady(ctx, lang)) {
                    _state.update { it.copy(captionJob = 0f, captionStage = 1) }
                    SpeechToText.ensureModel(ctx, lang) { p -> _state.update { it.copy(captionJob = p) } }
                }
                val clips = _state.value.timeline.clips
                val result = HashMap<Long, List<Word>>()
                clips.forEachIndexed { i, c ->
                    _state.update { it.copy(captionJob = i.toFloat() / clips.size, captionStage = 2) }
                    result[c.id] = try {
                        SpeechToText.transcribe(ctx, c, lang) { p -> _state.update { it.copy(captionJob = (i + p) / clips.size) } }
                    } catch (e: AudioDecoder.NoAudioTrackException) {
                        emptyList()
                    }
                }
                editTimeline { t -> t.copy(clips = t.clips.map { c -> result[c.id]?.let { c.copy(words = it) } ?: c }, captionsVisible = true) }
                toast("words:${result.values.sumOf { it.size }}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("error:${e.message ?: e.javaClass.simpleName}")
            } finally {
                _state.update { it.copy(captionJob = null, captionStage = 0) }
            }
        }
    }

    fun cancelCaptions() { captionJob?.cancel() }

    // ================================================================ silence removal

    /** Finds pauses in the selected clip (or all clips) on denoised audio, then cuts them. */
    fun findPauses(allClips: Boolean) {
        analyzeJob?.cancel()
        analyzeJob = viewModelScope.launch {
            val s = _state.value
            val targets = if (allClips || s.selected == null) s.timeline.clips else listOfNotNull(s.selected)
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
                    if (profile != null) newCuts[clip.id] = AudioAnalysis.cutsFor(clip, profile, _state.value.silence)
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

    // ================================================================ before/after preview

    fun playAb(cleaned: Boolean) {
        val clip = _state.value.selected ?: _state.value.timeline.clips.firstOrNull() ?: return
        abJob?.cancel()
        player.pause()
        abJob = viewModelScope.launch {
            try {
                _state.update { it.copy(ab = AbMode.LOADING) }
                val dry = AudioAnalysis.loadPreview(ctx, clip)
                val audio = if (!cleaned) dry else withContext(Dispatchers.Default) {
                    var x = dry
                    if (clip.denoise.enabled || !clip.enhance) {
                        x = Denoisers.create().use { it.processAll(x, if (clip.denoise.enabled) clip.denoise.strength else 0.8f).first }
                    }
                    if (clip.enhance) VoiceEnhancer(48_000, 1).process(x)
                    x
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

    // ================================================================ export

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

    // ================================================================ playback

    private fun rebuildPlaylist() {
        val t = _state.value.timeline
        segments = mergeCurveSlices(t.segments())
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
        applySegmentParams()
        if (wasPlaying) player.play()
        syncAux(force = true)
    }

    private fun applySegmentParams() {
        val seg = segments.getOrNull(player.currentMediaItemIndex) ?: return
        val t = _state.value.timeline
        val clip = t.clips.firstOrNull { it.id == seg.clip.id } ?: seg.clip
        player.volume = if (t.mainMuted) 0f else (clip.volume * t.mainVolume).coerceIn(0f, 1f)
        applyCurveSpeed()
        applyLook(clip.look to clip.face)
    }

    /**
     * The preview shaders read [liveLook] every frame, so a new look needs no player restart.
     * While paused the current frame is drawn again to show it.
     */
    private fun applyLook(look: Pair<Look, FaceBox?>) {
        if (look == appliedLook) return
        appliedLook = look
        liveLook = look
        redrawFrame()
    }

    private var resizeJob: Job? = null

    /**
     * The preview changed size. While paused the old frame keeps its old pixel size, so draw it again
     * once the video output has picked up the new size.
     */
    fun previewResized(reattachSurface: () -> Unit) {
        resizeJob?.cancel()
        resizeJob = viewModelScope.launch {
            delay(250)
            // The GL output keeps the old buffer size of the TextureView (picture shrinks into a
            // corner); attaching the view again makes a surface of the new size.
            reattachSurface()
            redrawFrame()
        }
    }

    private fun redrawFrame() {
        if (player.isPlaying || player.mediaItemCount == 0) return
        player.seekTo(player.currentMediaItemIndex, player.currentPosition)
    }

    /**
     * Preview plays a curved clip as one item and follows the curve by changing the playback speed
     * (24 separate playlist items stutter). The speed steps match [Clip.speedSlices] exactly, so the
     * timeline mapping stays the same as in export.
     */
    private fun mergeCurveSlices(list: List<Segment>): List<Segment> {
        val out = ArrayList<Segment>()
        for (seg in list) {
            val last = out.lastOrNull()
            if (last != null && seg.clip.curve != null && last.clip.id == seg.clip.id &&
                last.cutIndex == seg.cutIndex && last.range.endUs == seg.range.startUs
            ) {
                out[out.size - 1] = last.copy(range = TimeRange(last.range.startUs, seg.range.endUs))
            } else out += seg
        }
        return out
    }

    private fun applyCurveSpeed() {
        val seg = segments.getOrNull(player.currentMediaItemIndex) ?: return
        val c = seg.clip
        val speed = c.curve?.let { curve ->
            val src = seg.range.startUs + player.currentPosition * 1000
            val n = SpeedCurve.SLICES
            val i = ((src - c.trimStartUs).toDouble() / c.trimmedDurationUs.coerceAtLeast(1) * n).toInt().coerceIn(0, n - 1)
            curve.at((i + 0.5f) / n)
        } ?: seg.speed
        if (player.playbackParameters.speed != speed) player.playbackParameters = PlaybackParameters(speed)
    }

    private fun currentDisplayUs(): Long {
        val seg = segments.getOrNull(player.currentMediaItemIndex) ?: return 0
        // ExoPlayer positions are media time (source time inside the clipped item), even at speed != 1.
        val src = seg.range.startUs + (player.currentPosition * 1000).coerceIn(0, seg.range.durationUs)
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
        syncAux(force = true)
    }

    private fun seekToDisplay(displayUs: Long) {
        val (clipIdx, src) = _state.value.timeline.displayToSource(displayUs) ?: return
        val i = segments.indexOfFirst { it.clipIndex == clipIdx && src < it.range.endUs }
            .takeIf { it >= 0 } ?: segments.indexOfFirst { it.clipIndex > clipIdx }.takeIf { it >= 0 } ?: return
        val seg = segments[i]
        val pos = (src - seg.range.startUs).coerceAtLeast(0) / 1000
        player.seekTo(i, pos)
        applySegmentParams()
    }

    // ---------------------------------------------------------------- aux tracks (preview)

    /** Player for a picture-in-picture overlay; the UI attaches it to a TextureView. */
    fun pipPlayer(id: Long): ExoPlayer = auxPlayers.getOrPut(id) { ExoPlayer.Builder(ctx).build() }

    private data class AuxSpec(val id: Long, val uri: String, val startOut: Long, val trimStart: Long, val dur: Long, val volume: Float)

    private val auxUris = HashMap<Long, String>()

    /** Keeps music and overlay players in step with the main player. */
    private fun syncAux(force: Boolean) {
        val t = _state.value.timeline
        val specs = t.audio.map { AuxSpec(it.id, it.uri, t.displayToOutput(it.startUs), it.trimStartUs, it.durationUs, if (it.muted) 0f else it.volume) } +
            t.overlays.map { AuxSpec(it.id, it.uri, t.displayToOutput(it.startUs), it.trimStartUs, it.durationUs, if (it.muted) 0f else it.volume) }
        val ids = specs.map { it.id }.toSet()
        val videoAux = t.overlays.map { it.id }.toSet()
        (auxPlayers.keys - ids).forEach { id -> auxPlayers.remove(id)?.release(); auxUris.remove(id) }
        if (specs.isEmpty()) return
        val outNow = t.displayToOutput(_state.value.playheadUs)
        val playing = player.isPlaying
        for (s in specs) {
            val p = auxPlayers.getOrPut(s.id) { ExoPlayer.Builder(ctx).build() }
            if (auxUris[s.id] != s.uri) {
                p.setMediaItem(MediaItem.fromUri(s.uri))
                p.prepare()
                auxUris[s.id] = s.uri
            }
            p.volume = s.volume.coerceIn(0f, 1f)
            val local = outNow - s.startOut
            if (local < 0 || local >= s.dur) {
                if (p.isPlaying) p.pause()
                continue
            }
            val target = (s.trimStart + local) / 1000
            // Video seeks are slow: re-seeking an overlay on every small drift would keep it buffering forever.
            val tolerance = if (s.id in videoAux) 450 else 180
            val busy = p.playbackState == Player.STATE_BUFFERING
            if (force || (!busy && kotlin.math.abs(p.currentPosition - target) > tolerance)) p.seekTo(target)
            if (playing && !p.isPlaying) p.play() else if (!playing && p.isPlaying) p.pause()
        }
    }

    // ---------------------------------------------------------------- misc

    private fun toast(code: String) {
        messageLog += code
        _state.update { it.copy(message = code) }
    }
    fun messageShown() = _state.update { it.copy(message = null) }
    fun toastStorageDenied() = toast("storage")

    override fun onCleared() {
        player.release()
        auxPlayers.values.forEach { it.release() }
        super.onCleared()
    }
}
