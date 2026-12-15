package app.vokadr.editor

import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.vokadr.core.Filters
import app.vokadr.core.SpeedCurve
import app.vokadr.editor.export.ExportResolution
import app.vokadr.editor.ui.EditorViewModel
import app.vokadr.editor.ui.ExportState
import app.vokadr.editor.ui.Sel
import app.vokadr.editor.ui.Tool
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

/**
 * End-to-end scenarios on a real device/emulator: the real activity, the real preview player and the
 * real exporter. Every scenario ends with "does pressing play actually play?" — the check that was
 * missing before. Screenshots go to /data/local/tmp/vokadr-screens for review.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class EditorScenariosTest {

    private val instr = InstrumentationRegistry.getInstrumentation()
    private val ctx = instr.targetContext
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var vm: EditorViewModel

    @Before
    fun setUp() {
        File(ctx.filesDir, "autosave.vok").delete()
        ctx.getSharedPreferences("project", 0).edit().clear().commit()
        shell("mkdir -p $SHOTS")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { vm = ViewModelProvider(it)[EditorViewModel::class.java] }
        main { vm.newProject() }
        sleep(500)
    }

    @After
    fun tearDown() {
        runCatching { main { if (vm.player.isPlaying) vm.togglePlay() } }
        scenario.close()
    }

    // ------------------------------------------------------------------ helpers

    private fun <T> main(block: () -> T): T {
        var out: Result<T>? = null
        instr.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    private fun sleep(ms: Long) = Thread.sleep(ms)

    private fun waitUntil(what: String, timeoutMs: Long, cond: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            if (main(cond)) return
            sleep(150)
        }
        fail("Timed out waiting for: $what (messages=${vm.messageLog})")
    }

    private fun shell(cmd: String) {
        instr.uiAutomation.executeShellCommand(cmd).use { pfd ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).readBytes()
        }
    }

    private fun shot(name: String) = shell("screencap -p $SHOTS/${name.replace(Regex("[^A-Za-z0-9_-]"), "_")}.png")

    private fun asset(name: String): Uri {
        val f = File(ctx.cacheDir, name)
        if (!f.exists()) instr.context.assets.open(name).use { i -> f.outputStream().use { i.copyTo(it) } }
        return Uri.fromFile(f)
    }

    private fun importClip(name: String) {
        val before = main { vm.state.value.timeline.clips.size }
        main { vm.import(listOf(asset(name))) }
        waitUntil("import $name", 15_000) { vm.state.value.timeline.clips.size > before && !vm.state.value.importing }
        settle()
    }

    /** Lets the debounced playlist rebuild run. */
    private fun settle() = sleep(900)

    private fun seek(us: Long) {
        main { vm.scrubTo(us); vm.scrubEnd() }
        sleep(400)
    }

    private fun errorMessage(): String? = vm.messageLog.lastOrNull { it.startsWith("error:") }

    /** Waits for the next message after [count] messages and returns it. */
    private fun nextMessage(what: String, count: Int, timeoutMs: Long): String {
        waitUntil(what, timeoutMs) { vm.messageLog.size > count }
        return vm.messageLog[count]
    }

    /**
     * Presses play from [fromUs] and checks that the playhead really advances, the player reports no
     * error and the picture changes. This is exactly what the user does after each edit.
     */
    private fun assertPlays(
        label: String, fromUs: Long = 0, playMs: Long = 2_200, minAdvanceUs: Long = 900_000,
        /** Allowed playhead speed vs. real time. Speed curves are approximate in preview (exact in export). */
        maxRate: Int = 125,
    ) {
        main { if (vm.player.isPlaying) vm.togglePlay() }
        seek(fromUs)
        val start = main { vm.state.value.playheadUs }
        val t0 = SystemClock.uptimeMillis()
        main { vm.togglePlay() }
        sleep(playMs / 2)
        shot("${label}_a")
        sleep(playMs / 2)
        shot("${label}_b")
        val now = main { vm.state.value.playheadUs }
        val elapsedMs = SystemClock.uptimeMillis() - t0
        val playing = main { vm.player.isPlaying }
        val err = main { vm.player.playerError }
        val st = main { vm.player.playbackState }
        val rendered = main { vm.player.videoDecoderCounters?.renderedOutputBufferCount ?: -1 }
        main { if (vm.player.isPlaying) vm.togglePlay() }
        Log.i(TAG, "$label: playhead $start -> $now in $elapsedMs ms, playing=$playing, state=$st, rendered=$rendered, err=$err")
        assertNull("$label: preview player error: $err", err)
        assertNull("$label: error shown to the user", errorMessage())
        assertTrue(
            "$label: play does not work — playhead $start -> $now us, isPlaying=$playing, state=$st, rendered=$rendered",
            now - start >= minAdvanceUs,
        )
        // Playback must not stop by itself before the end (e.g. at a cut between differently filtered pieces).
        assertTrue("$label: playback stopped by itself at $now us (state=$st)", playing || st == 4 /* ENDED */)
        // The timeline plays in real time: jumping far ahead means pieces were skipped.
        val maxAdvanceUs = elapsedMs * 1000 * maxRate / 100 + 500_000
        assertTrue("$label: playback skipped ahead — playhead $start -> $now us in $elapsedMs ms", now - start <= maxAdvanceUs)
    }


    // ------------------------------------------------------------------ pixel checks

    /** Screen rectangle of the preview video view. */
    private fun previewRect(): android.graphics.Rect {
        var r: android.graphics.Rect? = null
        scenario.onActivity { a ->
            fun find(v: android.view.View): android.view.View? {
                if (v is androidx.media3.ui.PlayerView) return v
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
                return null
            }
            val v = find(a.window.decorView) ?: return@onActivity
            val loc = IntArray(2)
            v.getLocationOnScreen(loc)
            r = android.graphics.Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)
        }
        return r ?: error("preview view not found")
    }

    private fun screen(): android.graphics.Bitmap = instr.uiAutomation.takeScreenshot()

    /** Mean colourfulness (max-min channel) over the middle of the preview, 0..255. */
    private fun previewSaturation(): Double {
        val bmp = screen(); val r = previewRect()
        var sum = 0.0; var n = 0
        for (yi in 1..9) for (xi in 1..9) {
            val x = r.left + r.width() * xi / 10; val y = r.top + r.height() * yi / 10
            if (x !in 0 until bmp.width || y !in 0 until bmp.height) continue
            val c = bmp.getPixel(x, y)
            val rr = (c shr 16) and 255; val gg = (c shr 8) and 255; val bb = c and 255
            sum += maxOf(rr, gg, bb) - minOf(rr, gg, bb); n++
        }
        return if (n == 0) 0.0 else sum / n
    }

    /** Colour at a relative point inside the preview. */
    private fun previewPixel(fx: Float, fy: Float): Int {
        val bmp = screen(); val r = previewRect()
        return bmp.getPixel((r.left + r.width() * fx).toInt().coerceIn(0, bmp.width - 1), (r.top + r.height() * fy).toInt().coerceIn(0, bmp.height - 1))
    }

    private fun rgb(c: Int) = Triple((c shr 16) and 255, (c shr 8) and 255, c and 255)

    // ------------------------------------------------------------------ scenarios

    @Test
    fun s01_importAndPlay() {
        importClip("a.mp4")
        shot("s01_imported")
        assertPlays("s01_play")
    }

    @Test
    fun s02_splitSeveralTimesThenPlayAcrossCuts() {
        importClip("a.mp4")
        for (t in listOf(1_500_000L, 3_000_000L, 4_500_000L, 6_000_000L)) {
            seek(t)
            main { vm.splitAtPlayhead() }
            settle()
        }
        assertEquals(5, main { vm.state.value.timeline.clips.size })
        // Play straight through three cut points.
        assertPlays("s02_across_cuts", fromUs = 500_000, playMs = 4_500, minAdvanceUs = 2_500_000)
    }

    /** The exact flow reported from the phone: cut several times, then apply the "cinema" filter, then play. */
    @Test
    fun s03_splitThenCinemaFilterThenPlay() {
        importClip("a.mp4")
        for (t in listOf(2_000_000L, 4_000_000L, 6_000_000L)) { seek(t); main { vm.splitAtPlayhead() }; settle() }
        assertPlays("s03_before_filter", playMs = 3_000, minAdvanceUs = 2_000_000)
        main { vm.openTool(Tool.FILTERS); vm.setLook { it.copy(filter = "cinema") } }
        settle()
        shot("s03_filter_panel")
        assertPlays("s03_after_filter", playMs = 3_000, minAdvanceUs = 2_000_000)
        assertPlays("s03_after_filter_across_cut", fromUs = 1_000_000, playMs = 3_000, minAdvanceUs = 2_000_000)
    }

    @Test
    fun s04_everyFilterPlays() {
        importClip("a.mp4")
        main { vm.select(null) }
        for (p in Filters.PRESETS) {
            main { vm.setLook { it.copy(filter = p.id, intensity = 1f) } }
            settle()
            assertPlays("s04_filter_${p.id}", playMs = 1_600, minAdvanceUs = 600_000)
        }
        main { vm.setLook { it.copy(filter = null) } }
        settle()
        assertPlays("s04_filter_none", playMs = 1_600, minAdvanceUs = 600_000)
    }

    @Test
    fun s05_adjustAndBeautyPlay() {
        importClip("a.mp4")
        main { vm.select(null) }
        val steps: List<Pair<String, (app.vokadr.core.Look) -> app.vokadr.core.Look>> = listOf(
            "brightness" to { l -> l.copy(brightness = 0.4f) },
            "contrast" to { l -> l.copy(contrast = 0.4f) },
            "saturation" to { l -> l.copy(saturation = -0.5f) },
            "warmth" to { l -> l.copy(warmth = 0.5f) },
            "tint" to { l -> l.copy(tint = 0.3f) },
            "fade" to { l -> l.copy(fade = 0.5f) },
            "vignette" to { l -> l.copy(vignette = 0.7f) },
            "sharpen" to { l -> l.copy(sharpen = 0.7f) },
            "smooth" to { l -> l.copy(smooth = 0.8f) },
            "glow" to { l -> l.copy(glow = 0.8f) },
            "younger" to { l -> l.copy(younger = 0.8f) },
            "bright" to { l -> l.copy(bright = 0.8f) },
            "lift" to { l -> l.copy(lift = 0.8f) },
        )
        for ((name, f) in steps) {
            main { vm.openTool(if (name in setOf("smooth", "glow", "younger", "bright", "lift")) Tool.BEAUTY else Tool.ADJUST); vm.setLook(f) }
            settle()
            if (name == "lift") sleep(4_000) // face search
            assertPlays("s05_$name", playMs = 1_600, minAdvanceUs = 600_000)
        }
    }

    @Test
    fun s06_speedAndCurvesPlay() {
        importClip("a.mp4")
        main { vm.openTool(Tool.SPEED); vm.setSpeed(2f) }
        settle()
        assertPlays("s06_speed_2x", playMs = 2_000, minAdvanceUs = 1_000_000)
        main { vm.setSpeed(0.5f) }
        settle()
        assertPlays("s06_speed_half", playMs = 2_400, minAdvanceUs = 500_000)
        for (c in SpeedCurve.PRESETS) {
            main { vm.setCurve(c) }
            settle()
            assertPlays("s06_curve_${c.preset}", playMs = 2_000, minAdvanceUs = 500_000, maxRate = 200)
        }
        main { vm.setCurve(SpeedCurve.custom()) }
        settle()
        shot("s06_custom_curve_panel")
        assertPlays("s06_curve_custom", playMs = 2_000, minAdvanceUs = 900_000)
    }

    @Test
    fun s07_secondClipAudioTrackOverlayTextPlay() {
        importClip("a.mp4")
        importClip("b.mp4")
        assertEquals(2, main { vm.state.value.timeline.clips.size })
        assertPlays("s07_two_clips_across_boundary", fromUs = 7_000_000, playMs = 2_500, minAdvanceUs = 1_500_000)

        main { vm.select(null) }
        seek(0)
        main { vm.importAudio(listOf(asset("music.m4a"))) }
        waitUntil("audio track", 10_000) { vm.state.value.timeline.audio.isNotEmpty() }
        settle()
        val audioId = main { vm.state.value.timeline.audio.first().id }
        assertPlays("s07_with_music", playMs = 2_000)
        // Music player must run together with the video.
        seek(0)
        main { vm.togglePlay() }
        sleep(1_000)
        val m1 = main { vm.pipPlayer(audioId).currentPosition }
        sleep(1_500)
        val m2 = main { vm.pipPlayer(audioId).currentPosition }
        main { vm.togglePlay() }
        assertTrue("s07: music track does not play with the video ($m1 -> $m2 ms)", m2 - m1 >= 700)

        // A second, separate audio track.
        main { vm.importAudio(listOf(asset("music.m4a"))) }
        waitUntil("second audio track", 10_000) { vm.state.value.timeline.audio.size == 2 }
        settle()

        main { vm.select(null) }
        seek(0)
        main { vm.importOverlay(listOf(asset("b.mp4"))) }
        waitUntil("overlay", 10_000) { vm.state.value.timeline.overlays.isNotEmpty() }
        settle()
        val ovId = main { vm.state.value.timeline.overlays.first().id }
        assertPlays("s07_with_overlay", playMs = 2_000)
        seek(0)
        main { vm.togglePlay() }
        sleep(1_000)
        val ov1 = main { vm.pipPlayer(ovId).currentPosition }
        sleep(1_500)
        val ov2 = main { vm.pipPlayer(ovId).currentPosition }
        val ovState = main { vm.pipPlayer(ovId).playbackState }
        main { vm.togglePlay() }
        assertTrue("s07: overlay video does not play with the main video ($ov1 -> $ov2 ms, state=$ovState)", ov2 - ov1 >= 700)

        main { vm.select(null) }
        seek(500_000)
        main { vm.addText("Test text") }
        settle()
        assertEquals(1, main { vm.state.value.timeline.texts.size })
        main { vm.openTool(Tool.TEXT) }
        sleep(500)
        shot("s07_text_panel")
        main { vm.openTool(null) }
        assertPlays("s07_with_text", fromUs = 500_000, playMs = 2_000)

        // Duplicate each kind of item.
        main { vm.selectItem(Sel.AudioSel(audioId)); vm.duplicate() }
        main { vm.selectItem(Sel.OverlaySel(ovId)); vm.duplicate() }
        settle()
        assertEquals(3, main { vm.state.value.timeline.audio.size })
        assertEquals(2, main { vm.state.value.timeline.overlays.size })
        main { vm.select(null) }
        assertPlays("s07_after_duplicates", playMs = 2_000)
    }

    @Test
    fun s08_volumeVoiceUndoRedoPlay() {
        importClip("a.mp4")
        main { vm.setVolume(0.5f); vm.setMainVolume(0.8f) }
        main { vm.setDenoise(app.vokadr.core.DenoiseSettings(enabled = true, strength = 0.7f)); vm.setEnhance(true) }
        settle()
        assertPlays("s08_voice")
        seek(3_000_000); main { vm.splitAtPlayhead() }; settle()
        main { vm.undo() }; settle()
        assertEquals(1, main { vm.state.value.timeline.clips.size })
        assertPlays("s08_after_undo")
        main { vm.redo() }; settle()
        assertEquals(2, main { vm.state.value.timeline.clips.size })
        assertPlays("s08_after_redo")
        main { vm.setMainMuted(true) }; settle()
        assertPlays("s08_muted")
    }

    @Test
    fun s09_removePausesThenPlay() {
        importClip("pauses.mp4")
        val n = vm.messageLog.size
        main { vm.openTool(Tool.TIGHTEN); vm.findPauses(true) }
        val msg = nextMessage("pause analysis", n, 90_000)
        settle()
        val cuts = main { vm.state.value.timeline.clips.sumOf { c -> c.cuts.count { !it.restored } } }
        shot("s09_pauses")
        assertTrue("s09: no pauses found in a clip with 1 s gaps (message=$msg)", cuts >= 2)
        assertPlays("s09_play_without_pauses", playMs = 2_500, minAdvanceUs = 1_000_000)
    }

    @Test
    fun s10_exportEverything() {
        importClip("a.mp4")
        seek(4_000_000); main { vm.splitAtPlayhead() }; settle()
        main { vm.select(null); vm.setLook { it.copy(filter = "cinema", smooth = 0.5f) } }
        main { vm.setDenoise(app.vokadr.core.DenoiseSettings(enabled = true, strength = 0.7f)); vm.setEnhance(true) }
        seek(0)
        main { vm.importAudio(listOf(asset("music.m4a"))) }
        waitUntil("audio", 10_000) { vm.state.value.timeline.audio.isNotEmpty() }
        main { vm.select(null) }
        main { vm.importOverlay(listOf(asset("b.mp4"))) }
        waitUntil("overlay", 10_000) { vm.state.value.timeline.overlays.isNotEmpty() }
        main { vm.select(null); vm.addText("Export") }
        main { vm.setResolution(ExportResolution.P720) }
        settle()
        val expectUs = main { vm.state.value.timeline.outputDurationUs }
        main { vm.startExport() }
        waitUntil("export", 420_000) { vm.state.value.export.let { it is ExportState.Done || it is ExportState.Failed } }
        shot("s10_export_done")
        val st = main { vm.state.value.export }
        if (st is ExportState.Failed) fail("s10: export failed: ${st.message}")
        val uri = (st as ExportState.Done).uri
        val mmr = MediaMetadataRetriever()
        mmr.setDataSource(ctx, uri)
        val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        val hasVideo = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
        val hasAudio = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
        val w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
        mmr.release()
        Log.i(TAG, "export: $durMs ms (expected ${expectUs / 1000}), video=$hasVideo audio=$hasAudio ${w}x$h rot=$rot")
        val portrait = if (rot == "90" || rot == "270") (w!!.toInt() > h!!.toInt()) else (h!!.toInt() > w!!.toInt())
        assertTrue("s10: exported video is not vertical: ${w}x$h rotation=$rot", portrait)
        assertEquals("yes", hasVideo)
        assertEquals("s10: exported file has no sound", "yes", hasAudio)
        assertTrue("s10: duration $durMs ms, expected ${expectUs / 1000}", kotlin.math.abs(durMs - expectUs / 1000) < 600)
        main { vm.dismissExport() }
        assertPlays("s10_play_after_export")
    }

    @Test
    fun s11_saveOpenProject() {
        importClip("a.mp4")
        seek(3_000_000); main { vm.splitAtPlayhead() }; settle()
        main { vm.select(null); vm.setLook { it.copy(filter = "warm") }; vm.addText("Saved") }
        settle()
        val before = main { vm.state.value.timeline }
        val f = File(ctx.cacheDir, "test.vok").also { it.delete() }
        val n = vm.messageLog.size
        main { vm.saveAs(Uri.fromFile(f)) }
        assertEquals("saved", nextMessage("save", n, 10_000))
        assertTrue(f.length() > 0)
        main { vm.newProject() }
        settle()
        assertEquals(0, main { vm.state.value.timeline.clips.size })
        main { vm.open(Uri.fromFile(f)) }
        waitUntil("open", 10_000) { vm.state.value.timeline.clips.isNotEmpty() }
        settle()
        assertEquals(before, main { vm.state.value.timeline })
        assertPlays("s11_play_after_open")
    }

    /** Opens every panel once so the screenshots show each screen. */
    @Test
    fun s12_everyPanelOpens() {
        importClip("a.mp4")
        shot("s12_clip_selected_grid")
        main { vm.select(null) }
        sleep(400)
        shot("s12_root_grid")
        for (t in listOf(Tool.TRIM, Tool.SPEED, Tool.VOLUME, Tool.VOICE, Tool.TIGHTEN, Tool.ORDER, Tool.FILTERS, Tool.ADJUST, Tool.BEAUTY, Tool.CAPTIONS, Tool.TRACK)) {
            val first = main { vm.state.value.timeline.clips.first().id }
            main { vm.select(first); vm.openTool(t) }
            sleep(600)
            shot("s12_panel_${t.name}")
            assertNull("panel $t", errorMessage())
            main { vm.openTool(null) }
        }
    }

    @Test
    fun s13_autoCaptionsRun() {
        importClip("a.mp4")
        val n = vm.messageLog.size
        main { vm.openTool(Tool.CAPTIONS); vm.autoCaptions() }
        sleep(1_500)
        shot("s13_captions_running")
        val msg = nextMessage("captions", n, 360_000)
        shot("s13_captions_done")
        assertTrue("s13: captions failed: $msg", msg.startsWith("words:"))
        assertPlays("s13_play_after_captions")
    }

    /** A filter must change the picture in the preview, paused and while playing. */
    @Test
    fun s14_filterIsVisibleInPreview() {
        importClip("a.mp4")
        main { vm.select(null) }
        seek(1_000_000)
        sleep(1_500)
        val before = previewSaturation()
        main { vm.setLook { it.copy(filter = "mono", intensity = 1f) } }
        settle(); sleep(1_500)
        shot("s14_mono_paused")
        val pausedMono = previewSaturation()
        Log.i(TAG, "s14: saturation before=$before mono(paused)=$pausedMono")
        assertTrue("s14: B&W filter not visible while paused (colour $before -> $pausedMono)", pausedMono < before * 0.35)
        main { vm.setLook { it.copy(filter = null) } }
        settle(); sleep(1_000)
        main { vm.togglePlay() }
        sleep(800)
        main { vm.setLook { it.copy(filter = "mono", intensity = 1f) } }
        sleep(1_500)
        shot("s14_mono_playing")
        val playingMono = previewSaturation()
        main { if (vm.player.isPlaying) vm.togglePlay() }
        Log.i(TAG, "s14: mono(playing)=$playingMono")
        assertTrue("s14: B&W filter not visible while playing (colour $before -> $playingMono)", playingMono < before * 0.35)
    }

    /** The whole frame stays visible (not cropped) when a tool panel makes the preview smaller. */
    @Test
    fun s15_previewNotCroppedWithPanelOpen() {
        importClip("a.mp4")
        seek(1_000_000)
        for (t in listOf<Tool?>(null, Tool.CAPTIONS, Tool.TEXT, Tool.FILTERS)) {
            if (t == Tool.TEXT) { main { vm.select(null); vm.addText("Crop test") }; settle() }
            main { vm.openTool(t) }
            sleep(1_500)
            shot("s15_panel_${t ?: "none"}")
            // testsrc2 colour bars: red on the far left, cyan on the far right.
            val (lr, lg, lb) = rgb(previewPixel(0.04f, 0.35f))
            val (rr, rg, rb) = rgb(previewPixel(0.96f, 0.35f))
            Log.i(TAG, "s15 $t: left=($lr,$lg,$lb) right=($rr,$rg,$rb) rect=${previewRect()}")
            assertTrue("s15 $t: left edge is not the red bar ($lr,$lg,$lb) — preview cropped?", lr > 150 && lg < 110 && lb < 110)
            assertTrue("s15 $t: right edge is not the cyan bar ($rr,$rg,$rb) — preview cropped?", rr < 110 && rg > 150 && rb > 150)
        }
    }

    private companion object {
        const val TAG = "VokadrTest"
        const val SHOTS = "/data/local/tmp/vokadr-screens"
    }
}
