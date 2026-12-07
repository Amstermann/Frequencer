package com.frequncer.app

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.view.WindowManager
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.border
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.mutableStateListOf
import android.os.Build
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.MainScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

class MainActivity : ComponentActivity() {

    // UI state lives here so it survives the engine being stopped in the background.
    private var engineReady by mutableStateOf(true)
    private var toneOn by mutableStateOf(false)
    private var frequency by mutableFloatStateOf(440f)
    private var sound by mutableStateOf<Sound?>(null)
    private var status by mutableStateOf("")
    private val recorder = Recorder()
    private var recording by mutableStateOf(false)

    // Start/end locators and playhead, as fractions (0..1) of the loaded sound.
    private var startLoc by mutableFloatStateOf(0f)
    private var endLoc by mutableFloatStateOf(1f)
    private var playhead by mutableFloatStateOf(-1f)
    // Where Play starts: set by tapping the waveform (-1 = from the start locator).
    private var cue by mutableFloatStateOf(-1f)

    // Analysis results for the loaded sound, and the "chop amount" (0..1).
    private var chops by mutableStateOf<List<Chop>>(emptyList())
    private var chopAmount by mutableFloatStateOf(0.5f)
    private var analysing by mutableStateOf(false)

    // Stems of the original sound as (label, sound); the first is the full mix.
    private var stems by mutableStateOf<List<Pair<String, Sound>>>(emptyList())
    private var separating by mutableStateOf(false)
    private var stemProgress by mutableFloatStateOf(0f)
    private var aiStatus by mutableStateOf("")

    // Drum kit rebuilt from a drum track: hit count per drum (0 = not found), in pad order.
    private var drumHits by mutableStateOf<List<Int>>(emptyList())
    // Hits that sounded like each drum (drumHits of them matched well enough to be combined).
    private var drumFound by mutableStateOf<List<Int>>(emptyList())
    // Every hit of the drums stem the kit was made from, for the hit squares.
    private var hitMarks by mutableStateOf<List<HitMark>>(emptyList())
    private var hitSource by mutableStateOf<Sound?>(null)

    private val library by lazy { SoundLibrary(this) }
    // Undo / redo, 15 steps back: categories, locators, analyse results, drum machine edits.
    private val undo = UndoStack(15)
    private val drumMachine by lazy { DrumMachine(library, undo).also { it.outputFx = { x, rate -> withFx(x, rate, loop = true, source = FX_DRUMS) } } }
    private val homeBeats by lazy { HomeBeats(drumMachine, library) }
    // Why the app stopped last time (crash or killed), shown once so it can be reported.
    private var crashReport by mutableStateOf<String?>(null)
    // Start times of long jobs, for the elapsed / time-left display.
    private var stemsStartedAt = 0L
    private var analyseStartedAt = 0L
    private var kitStartedAt = 0L
    private var kitComparing by mutableStateOf(false)
    private var kitProgress by mutableFloatStateOf(0f)
    private var aiSeparating by mutableStateOf(false)
    // Index (in chops) of the chop the user tapped, -1 = none.
    private var selectedChop by mutableIntStateOf(-1)
    // Locators when a flag drag started, for undo.
    private var locatorsBeforeDrag: Pair<Float, Float>? = null

    // Loop playback; snap the start flag to the start of the attack; loop length in bars (0 = free).
    private var loopOn by mutableStateOf(false)
    private var snapAttack by mutableStateOf(true)
    private var loopBars by mutableIntStateOf(0)
    // Bottom bar: sound playing, metronome; the side rail hides with a swipe left.
    private var samplePlaying by mutableStateOf(false)
    private var metronomeOn by mutableStateOf(false)
    // Keep playing when the app is in the background or the screen is off (saved).
    private var backgroundPlay by mutableStateOf(false)
    private var inBackground = false
    private var railShown by mutableStateOf(true)
    /** The drum sequencer fills the screen, phone sideways. */
    private var seqFull by mutableStateOf(false)
    // Stem mixer channels (one per stem, without the full mix) and the job making the mix.
    private var mixChannels by mutableStateOf<List<MixChannel>>(emptyList())
    private var mixJob: Job? = null
    private val uiScope = MainScope()
    // Count-in before recording (bars of 4 clicks, 0 = off), clicks left, and tap tempo.
    private var countInBars by mutableIntStateOf(0)
    private var countLeft by mutableIntStateOf(0)
    private var countJob: Job? = null
    private var tappedBpm by mutableStateOf<Float?>(null)
    private val taps = ArrayList<Long>()
    // Folder that Save on the Edit page puts the sound in.
    private var editCat by mutableStateOf(DrumType.OTHER)
    // Edit page: settings, the sound they apply to, the result on screen, and the My sounds
    // file the sound was opened from (for its stars).
    private var editParams by mutableStateOf(EditParams())
    // The flags (fractions) the envelope was last rendered between.
    private var editRegion = 0f to 1f
    private var flagDragging by mutableStateOf(false)
    private var editSource: Sound? = null
    private var editResult: Sound? = null
    private var editFile by mutableStateOf<java.io.File?>(null)
    private var editStarsVersion by mutableIntStateOf(0)
    /** The last thing picked on Chop, Parts, Drums, Kit or Sounds: what the Edit page opens. */
    private var editPick by mutableStateOf<EditPick?>(null)
    /** The pick loaded in Edit now, and the song as it was before (put back when leaving Edit). */
    private var editOpen by mutableStateOf<EditPick?>(null)
    private var editStash: EditStash? = null
    private var editJob: Job? = null
    // FX page: its settings, the sound they apply to and the result on screen.
    private var fxState by mutableStateOf(FxState())
    private var fxSource: Sound? = null
    private var fxResult: Sound? = null
    private var fxJob: Job? = null
    private var fxBusy by mutableStateOf(false)
    // Tempo / key detection switches, and the results for the sound they were found in.
    private var tempoOn by mutableStateOf(true)
    private var keyOn by mutableStateOf(true)
    private var tempo by mutableStateOf<Tempo?>(null)
    private var tempoSound by mutableStateOf<Sound?>(null)
    private var musicKey by mutableStateOf<MusicKey?>(null)
    private var keySound by mutableStateOf<Sound?>(null)
    // Song parts of the sound on screen, and the drum groove found last.
    private var foundParts by mutableStateOf<List<FoundPart>>(emptyList())
    private var partsSound by mutableStateOf<Sound?>(null)
    private var findingParts by mutableStateOf(false)
    private var groove by mutableStateOf<Groove?>(null)
    private var grooveBusy by mutableStateOf(false)
    private var grooveStartedAt = 0L
    private var grooveProgressValue by mutableFloatStateOf(0f)
    private val partsLibrary by lazy { PartsLibrary(this) }
    // AI beat finder: on the phone or not, downloading, busy finding beats.
    private var beatModelReady by mutableStateOf(false)
    private var beatDownloading by mutableStateOf(false)
    private var beatDownloadProgress by mutableFloatStateOf(0f)
    private var tempoBusy by mutableStateOf(false)
    private var tempoProgress by mutableFloatStateOf(0f)

    /**
     * Tempo, beats and bars of [s]: with the AI beat finder when it is on the phone (falls
     * back to the quick finder if it fails), else the quick finder.
     */
    private suspend fun findTempo(s: Sound): Tempo = withContext(Dispatchers.Default) {
        val quick = { Tempo(NativeAudio.detectTempo(s.samples, s.sampleRate)) }
        if (!BeatModel.isReady(this@MainActivity)) return@withContext quick()
        try {
            BeatModel.findBeats(this@MainActivity, s)
        } catch (e: AiStems.StoppedException) {
            throw e
        } catch (e: Throwable) {
            android.util.Log.e("Frequncer", "AI beat finder failed", e)
            withContext(Dispatchers.Main) { status = "AI beat finder failed (${e.message}), used the quick one" }
            quick()
        }
    }
    // The page picked in the side rail.
    private var page by mutableStateOf(Page.SOUND)
    // Colour scheme (one of SCHEMES) and light or dark, kept between visits.
    private lateinit var themePrefs: ThemePrefs
    private var schemeIndex by mutableIntStateOf(0)
    private var darkMode by mutableStateOf(true)
    // Export: what goes in suggested file names, and a folder the user picked (saved).
    private var nameParts by mutableStateOf(NAME_PARTS.map { it.first }.toSet())
    private var exportFolder by mutableStateOf<Uri?>(null)
    // The Synth page's sound, kept while moving between pages.
    private var synthPatch by mutableStateOf(DrumSynth.PRESETS[0])
    // Metronome click loudness, 0..1 (0.5 = normal), saved.
    private var clickVolume by mutableFloatStateOf(.5f)
    private var buildingKit by mutableStateOf(false)

    private val builtInSounds: List<String> by lazy {
        assets.list(BUILT_IN_DIR).orEmpty().filterNot { it.endsWith(".txt") }.sorted()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashReport.install(this)
        crashReport = runCatching { CrashReport.takeLastReport(this) }.getOrNull()
        themePrefs = ThemePrefs(this)
        backgroundPlay = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("backgroundPlay", false)
        clickVolume = getSharedPreferences("settings", MODE_PRIVATE).getFloat("clickVolume", .5f)
        // The drums that come with the app: made once, in the background.
        uiScope.launch(Dispatchers.Default) { runCatching { library.makeBuiltins() } }
        getSharedPreferences("settings", MODE_PRIVATE).let { p ->
            p.getStringSet("nameParts", null)?.let { nameParts = it.toSet() }
            exportFolder = p.getString("exportFolder", null)?.let { Uri.parse(it) }
        }
        schemeIndex = themePrefs.scheme
        darkMode = themePrefs.dark
        setContent {
            val (colors, appCols) = appColors(SCHEMES[schemeIndex], darkMode)
            CompositionLocalProvider(LocalAppColors provides appCols) {
                MaterialTheme(colorScheme = colors) {
                    // Keep clear of the status bar, camera cut-out and Android's navigation buttons
                    // (apps are drawn edge to edge on Android 15+).
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().safeDrawingPadding()) { Tabs() }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        engineReady = NativeAudio.start()
        NativeAudio.setMetronomeVolume(clickVolume * 2f)
        NativeAudio.setFrequency(frequency)
        NativeAudio.setToneOn(toneOn)
    }

    override fun onResume() {
        super.onResume()
        if (inBackground) {
            inBackground = false
            PlaybackService.stop(this)
        }
    }

    override fun onDestroy() {
        // The app was closed: stop playing in the background too.
        if (isFinishing && inBackground) {
            inBackground = false
            PlaybackService.stop(this)
            drumMachine.stop()
            NativeAudio.stop()
        }
        super.onDestroy()
    }

    // Still visible here, so the foreground service may start.
    override fun onPause() {
        super.onPause()
        if (backgroundPlay && (drumMachine.playing || samplePlaying || metronomeOn)) {
            inBackground = true
            PlaybackService.start(this)
        }
    }

    override fun onStop() {
        // Playing on in the background: leave the engine and what is playing alone.
        if (inBackground) {
            super.onStop()
            return
        }
        if (recording) finishRecording()
        metronomeOn = false
        samplePlaying = false
        // Release the audio device when the app is not visible.
        drumMachine.stop()
        NativeAudio.stop()
        super.onStop()
    }

    // Counts sounds loaded (not stem switches), so stems that finish late can tell if the
    // user has moved on to another sound meanwhile.
    private var loadId = 0
    // The sound as loaded (not a stem of it): what "All file" makes stems from.
    private var baseSound: Sound? = null
    // Stems from the part between the locators (true) or from the whole file (false).
    private var stemsFromSelection by mutableStateOf(true)
    private var analyseProgress by mutableFloatStateOf(0f)

    /**
     * What the stem buttons work on: the whole loaded file, or with "Selection" on, the part
     * of the sound on screen between the green and red locators. Null if that is too short.
     */
    private fun stemInput(): Pair<String, Sound>? {
        val s = sound ?: return null
        if (!stemsFromSelection || (startLoc <= 0f && endLoc >= 1f)) return "Full mix" to (baseSound ?: s)
        val a = (startLoc * s.samples.size).toInt().coerceIn(0, s.samples.size)
        val b = (endLoc * s.samples.size).toInt().coerceIn(a, s.samples.size)
        if (b - a < s.sampleRate / 4) return null
        val name = "%s %.1f-%.1f s".format(s.name, a.toFloat() / s.sampleRate, b.toFloat() / s.sampleRate)
        return "Selection" to Sound(name, s.samples.copyOfRange(a, b), s.sampleRate)
    }

    /** Frees the old stems before making new ones: long sounds need the memory. */
    /** The drums stem of the last separation (the stems list holds the 6 categories). */
    private var drumsStemRaw: Sound? = null
    private val drumsStem: Sound? get() = drumsStemRaw.takeIf { stems.isNotEmpty() }

    /**
     * Turns a separation into the 6 category stems: Analyse finds the hits in [drums], each goes
     * to its drum's stem; [rest] (bass, vocals, ...) and what is left of the drums are Other.
     */
    private suspend fun sixStems(label: String, input: Sound, drums: Sound, rest: List<FloatArray>): List<Pair<String, Sound>> {
        val amount = chopAmount
        val six = withContext(Dispatchers.Default) {
            val chopsFound = parseChops(NativeAudio.analyze(drums.samples, drums.sampleRate, amount, 0f, 1f))
            SixStems.split(drums.samples, rest, drums.sampleRate, SixStems.hitsOf(chopsFound, drums.samples.size))
        }
        drumsStemRaw = drums
        return listOf(label to input) + DrumType.SHOWN.mapIndexed { i, t ->
            t.label to Sound("${input.name} - ${t.label}", six[i], drums.sampleRate)
        }
    }

    private fun dropOldStems() {
        stems = emptyList()
        drumsStemRaw = null
        hitMarks = emptyList()
        undo.clear(HITS_SCOPE)
        hitSource = null
    }

    private fun stopStems() {
        NativeAudio.cancelStems()
        AiStems.cancel()
        status = "Stopping..."
    }

    /** keepStems: switching between stems of the same sound keeps the stem list. */
    private fun useSound(s: Sound, keepStems: Boolean = false) {
        if (!keepStems) {
            loadId++
            baseSound = s
            stems = emptyList()
            drumHits = emptyList()
            drumFound = emptyList()
            hitMarks = emptyList()
            hitSource = null
            undo.clear(HITS_SCOPE)
        }
        // Edits of the previous sound (locators, chops, hit categories) no longer apply.
        undo.clear(SOUND_SCOPE)
        selectedChop = -1
        NativeAudio.stopSample()
        NativeAudio.loadSample(s.samples, s.sampleRate)
        startLoc = 0f
        endLoc = 1f
        moveCue(-1f)
        chops = emptyList()
        NativeAudio.setSampleRange(startLoc, endLoc)
        NativeAudio.setSampleLoop(loopOn)
        sound = s
        status = "Loaded ${s.name} (%.1f s, %d Hz)".format(s.seconds, s.sampleRate)
    }

    /**
     * Quick stems (signal processing): drums, bass, other, made from [input] (labelled
     * [label] in the stem list). Returns false if the user pressed Stop.
     */
    private suspend fun makeQuickStems(label: String, input: Sound): Boolean {
        separating = true
        stemProgress = 0f
        stemsStartedAt = System.currentTimeMillis()
        val id = loadId
        dropOldStems()
        try {
            val parts = withContext(Dispatchers.Default) { NativeAudio.separateStems(input.samples, input.sampleRate) }
            if (parts.isEmpty() || parts[0].isEmpty()) return false  // stopped
            if (id != loadId) return true
            val six = sixStems(label, input, Sound("${input.name} - Drums", parts[0], input.sampleRate), listOf(parts[1], parts[2]))
            if (id == loadId) stems = six
            return true
        } finally {
            separating = false
        }
    }

    /**
     * AI stems: drums, bass, other, vocals, made from [input]. Downloads the model the first
     * time. Returns false if the user pressed Stop; throws on failure.
     */
    private suspend fun makeAiStems(label: String, input: Sound): Boolean {
        separating = true
        stemProgress = 0f
        stemsStartedAt = System.currentTimeMillis()
        val id = loadId
        dropOldStems()
        try {
            val ctx = this
            if (!AiStems.isModelReady(ctx)) {
                aiStatus = "Downloading AI model (166 MB, once)"
                withContext(Dispatchers.IO) { AiStems.downloadModel(ctx) { stemProgress = it } }
            }
            aiStatus = "AI separating (can take a few minutes)"
            stemProgress = 0f
            stemsStartedAt = System.currentTimeMillis()
            aiSeparating = true
            val parts = withContext(Dispatchers.Default) { AiStems.separate(ctx, input) { } }
            if (id != loadId) return true
            val d = AiStems.STEM_NAMES.indexOf("Drums")
            val six = sixStems(label, input, Sound("${input.name} - Drums", parts[d], AiStems.SAMPLE_RATE),
                parts.filterIndexed { i, _ -> i != d })
            if (id == loadId) stems = six
            return true
        } catch (e: AiStems.StoppedException) {
            return false
        } catch (e: OutOfMemoryError) {
            throw IllegalStateException("not enough memory for a sound this long. Use Selection to do it in parts")
        } finally {
            aiStatus = ""
            aiSeparating = false
            separating = false
        }
    }

    private fun moveCue(frac: Float) {
        cue = frac
        NativeAudio.setSampleCue(frac)
        if (!NativeAudio.isSamplePlaying()) playhead = frac
    }

    /**
     * Snaps the start flag to the start of the nearest attack (if [snap] and snapping is on)
     * and, with a loop length chosen and a tempo found, puts the end flag that many bars later.
     */
    private fun fitLoop(s: Sound, snap: Boolean) {
        val n = s.samples.size
        if (n == 0) return
        var a = startLoc
        if (snap && snapAttack) {
            val pos = (a * n).toInt()
            a = NativeAudio.nearestAttack(s.samples, s.sampleRate, pos, s.sampleRate * 15 / 100).toFloat() / n
        }
        var b = endLoc
        val t = tempo
        if (loopBars > 0 && t != null && t.found && tempoSound === s) {
            b = (a + loopBars * t.barSeconds / s.seconds).coerceAtMost(1f)
        }
        if (b <= a) b = endLoc.coerceAtLeast(a)
        applyLocators(a, b)
    }

    private fun applyLocators(a: Float, b: Float) {
        startLoc = a
        endLoc = b
        NativeAudio.setSampleRange(a, b)
    }

    /** Moves the locators as one undoable edit. */
    private fun setLocators(label: String, a: Float, b: Float) {
        val before = startLoc to endLoc
        if (before == (a to b)) return
        undo.run(label, SOUND_SCOPE, { applyLocators(before.first, before.second) }, { applyLocators(a, b) })
    }

    /** Replaces the found sounds as one undoable edit. */
    private fun setChops(label: String, new: List<Chop>, clearSelection: Boolean = false) {
        val before = chops
        undo.run(label, SOUND_SCOPE, {
            chops = before
            if (clearSelection) selectedChop = -1
        }, {
            chops = new
            if (clearSelection) selectedChop = -1
        })
    }

    /** Step 2: one clean sound per drum from the hits the user put in each category. */
    private fun makeKitFromCategories(scope: kotlinx.coroutines.CoroutineScope, drums: Sound) {
        val marks = IntArray(hitMarks.size * 3)
        hitMarks.forEachIndexed { i, h ->
            marks[3 * i] = h.start
            marks[3 * i + 1] = h.end
            // Kick, snare, hat, crash, tom are 0..4 in both; Other is not built.
            marks[3 * i + 2] = if (h.drum < DrumType.OTHER.ordinal) h.drum else -1
        }
        buildingKit = true
        kitProgress = 0f
        kitStartedAt = System.currentTimeMillis()
        kitComparing = true
        status = "Making the drum kit from your categories..."
        scope.launch {
            try {
                val kit = withContext(Dispatchers.Default) { NativeAudio.buildDrumKitFrom(drums.samples, drums.sampleRate, marks) }
                drumMachine.edit("Drum kit from song") {
                    for (i in DRUM_NAMES.indices) {
                        val sound = kit[i] as FloatArray
                        drumMachine.setSound(
                            i,
                            if (sound.isEmpty()) null else KitSound("${DRUM_NAMES[i]} (song)", sound, drums.sampleRate),
                        )
                    }
                }
                val counts = (kit[DRUM_NAMES.size] as FloatArray).map { it.toInt() }
                drumHits = counts.take(DRUM_NAMES.size)
                drumFound = counts.drop(DRUM_NAMES.size)
                status = if (drumHits.all { it == 0 }) "No hits in Kick, Snare, Hat, Crash or Tom" else
                    "Drum kit ready, made from your categories. It is in the drum machine too."
            } catch (e: Throwable) {
                status = "Drum kit failed: ${e.message}"
            } finally {
                kitComparing = false
                buildingKit = false
            }
        }
    }

    /**
     * Puts a sound in my sounds under [type]: moves its file if it was saved already, else
     * saves it. Null if there was nothing to save or it failed.
     */
    private fun fileInMySounds(old: java.io.File?, type: DrumType, audio: () -> Pair<FloatArray, Int>): java.io.File? =
        runCatching {
            if (old != null && old.exists()) library.move(old, type)
            else audio().let { (x, rate) -> if (x.isEmpty()) null else library.save(type, x, rate) }
        }.onFailure { status = "Could not save in my sounds: ${it.message}" }.getOrNull()

    /** Undoes [fileInMySounds]: back to the folder it was in, or removed if it wasn't saved. */
    private fun restoreFile(cur: java.io.File?, prev: java.io.File?, prevType: DrumType): java.io.File? = when {
        cur == null || !cur.exists() -> prev
        prev != null -> runCatching { library.move(cur, prevType) }.getOrDefault(cur)
        else -> {
            library.delete(cur)
            null
        }
    }

    /** A drum machine pad that is still empty gets the sound just saved in its category. */
    private fun fillEmptyPad(type: DrumType, f: java.io.File) {
        if (drumMachine.kit.getOrNull(type.ordinal) == null) {
            runCatching { drumMachine.setSound(type.ordinal, library.load(f)) }
        }
    }

    private fun hitAudio(h: HitMark): Pair<FloatArray, Int> {
        val src = hitSource ?: return FloatArray(0) to 44100
        return NativeAudio.cleanHit(src.samples, src.sampleRate, h.start, h.end, h.found) to src.sampleRate
    }

    /** Moves a hit to another category and saves it there in my sounds (undoable). */
    private fun setHitCategory(index: Int, type: DrumType) {
        val h = hitMarks.getOrNull(index) ?: return
        if (h.drum == type.ordinal) return
        undo.run("${h.category.label} to ${type.label}", HITS_SCOPE, {
            hitMarks.getOrNull(index)?.let { cur ->
                val f = restoreFile(cur.file, h.file, h.category)
                hitMarks = hitMarks.toMutableList().also { it[index] = cur.copy(drum = h.drum, file = f) }
            }
        }, {
            hitMarks.getOrNull(index)?.let { cur ->
                val f = fileInMySounds(cur.file, type) { hitAudio(cur) }
                hitMarks = hitMarks.toMutableList().also { it[index] = cur.copy(drum = type.ordinal, file = f) }
                if (f != null) {
                    fillEmptyPad(type, f)
                    status = "Saved in my sounds as ${f.nameWithoutExtension}"
                }
            }
        })
    }

    /** Saves a hit in my sounds in its current category. */
    private fun saveHit(index: Int) {
        val h = hitMarks.getOrNull(index) ?: return
        val f = fileInMySounds(h.file, h.category) { hitAudio(h) } ?: return
        hitMarks = hitMarks.toMutableList().also { it[index] = h.copy(file = f) }
        fillEmptyPad(h.category, f)
        status = "Saved in my sounds as ${f.nameWithoutExtension}"
    }

    private fun chopAudio(c: Chop, src: Sound): Pair<FloatArray, Int> {
        val a = (c.start * src.samples.size).toInt().coerceIn(0, src.samples.size)
        val b = (c.end * src.samples.size).toInt().coerceIn(a, src.samples.size)
        return src.samples.copyOfRange(a, b) to src.sampleRate
    }

    /** Moves an analysed sound to another category and saves it there in my sounds (undoable). */
    private fun setChopCategory(index: Int, type: DrumType, src: Sound) {
        val c = chops.getOrNull(index) ?: return
        if (c.category == type) return
        undo.run("${c.category.label} to ${type.label}", SOUND_SCOPE, {
            chops.getOrNull(index)?.let { cur ->
                val f = restoreFile(cur.file, c.file, c.category)
                chops = chops.toMutableList().also { it[index] = cur.copy(userCategory = c.userCategory, file = f) }
            }
        }, {
            chops.getOrNull(index)?.let { cur ->
                val f = fileInMySounds(cur.file, type) { chopAudio(cur, src) }
                chops = chops.toMutableList().also { it[index] = cur.copy(userCategory = type, file = f) }
                if (f != null) {
                    fillEmptyPad(type, f)
                    status = "Saved in my sounds as ${f.nameWithoutExtension}"
                }
            }
        })
    }

    private fun startRecording() {
        NativeAudio.stopSample()
        recording = recorder.start()
        status = if (recording) "Recording..." else "Could not open the microphone"
    }

    private fun finishRecording() {
        val samples = recorder.stop()
        recording = false
        if (samples.isEmpty()) {
            status = "Recording was empty"
        } else {
            useSound(Sound("Recording", samples, Recorder.SAMPLE_RATE))
        }
    }

    /** Tempo for the metronome: the loaded sound's tempo if found (not on the drum pages), else the drum machine's. */
    private fun metronomeBpm(): Float {
        tappedBpm?.let { return it }
        val t = tempo
        val drumPage = page == Page.DRUMS || page == Page.KIT
        return if (!drumPage && t != null && t.found && tempoSound === sound) t.bpm else drumMachine.bpm
    }

    /** The loop (between the flags) as sample indices, or null if it is too short. */
    private fun loopRange(s: Sound): Pair<Int, Int>? {
        val a = (startLoc * s.samples.size).toInt().coerceIn(0, s.samples.size)
        val b = (endLoc * s.samples.size).toInt().coerceIn(a, s.samples.size)
        return if (b - a < s.sampleRate / 20) null else a to b
    }

    /** Saves the part between the flags to My sounds (in [type]'s folder). */
    private fun saveLoop(type: DrumType = DrumType.OTHER) {
        val s = sound ?: return
        val (a, b) = loopRange(s) ?: run { status = "Too short: drag the green and red flags apart"; return }
        val part = withFx(s.samples.copyOfRange(a, b), s.sampleRate, loop = true)
        status = try {
            val f = library.save(type, part, s.sampleRate)
            // A copy in Music/Frequncer too, so the phone's file manager and other apps see it.
            val copy = runCatching {
                library.export("${s.name.substringBeforeLast('.').take(40)} ${f.nameWithoutExtension} ${stamp()}.wav", "audio/wav",
                    NativeAudio.encodeWav(part, s.sampleRate))
            }.getOrElse { "(copy to Music failed: ${it.message})" }
            "Saved to My sounds > ${type.label} as ${f.nameWithoutExtension}, and to $copy"
        } catch (e: Exception) {
            "Could not save: ${e.message}"
        }
    }

    /** Cuts the sound down to the loop (undo brings the whole sound back). */
    private fun trimToLoop() {
        val s = sound ?: return
        val (a, b) = loopRange(s) ?: run { status = "Too short: drag the green and red flags apart"; return }
        if (a == 0 && b == s.samples.size) {
            status = "Nothing to trim: drag the flags in first"
            return
        }
        val before = startLoc to endLoc
        val trimmed = Sound("${s.name} (trimmed)", s.samples.copyOfRange(a, b), s.sampleRate)
        samplePlaying = false
        useSound(trimmed)
        status = "Trimmed to the flags (%.2f s)".format(trimmed.seconds)
        // useSound has cleared the old sound's edits; this one brings the old sound back.
        undo.add("Trim", SOUND_SCOPE, {
            samplePlaying = false
            useSound(s)
            applyLocators(before.first, before.second)
        }, {
            samplePlaying = false
            useSound(trimmed)
        })
    }

    /**
     * Plays the stems as the mixer sets them: makes the mix (a moment after the last fader
     * move) and puts it on screen in place of the stem, keeping the flags.
     */
    private fun applyMix() {
        val parts = stems.drop(1)
        if (parts.isEmpty()) return
        val channels = mixChannels
        mixJob?.cancel()
        mixJob = uiScope.launch {
            delay(200)
            val rate = parts[0].second.sampleRate
            val (left, right) = withContext(Dispatchers.Default) { mixStemsStereo(parts.map { it.second.samples }, channels, rate) }
            if (stems.drop(1) != parts) return@launch  // new stems meanwhile
            val wasPlaying = samplePlaying
            // On screen (and for Trim, Save, Chop) the mix is mono; it plays in stereo with the pans.
            val data = FloatArray(left.size) { (left[it] + right[it]) * .5f }
            val mix = Sound("${parts[0].second.name.substringBeforeLast(" - ")} - Mix", data, rate)
            NativeAudio.stopSample()
            NativeAudio.loadSampleStereo(left, right, rate)
            NativeAudio.setSampleRange(startLoc, endLoc)
            NativeAudio.setSampleLoop(loopOn)
            NativeAudio.setSampleCue(cue)
            sound = mix
            if (wasPlaying) NativeAudio.playSample()
        }
    }

    /** Renders the Edit page's settings onto the sound (a moment after the last change) and plays the result. */
    private fun applyEdit(p: EditParams) {
        val cur = sound ?: return
        val base = if (editResult != null && cur === editResult) editSource ?: cur else cur
        editSource = base
        editParams = p
        editJob?.cancel()
        val region = startLoc to endLoc
        editRegion = region
        editJob = uiScope.launch {
            delay(150)
            val data = withContext(Dispatchers.Default) { Dsp.edit(base.samples, base.sampleRate, p, region.first, region.second) }
            val result = Sound(if (p.isNeutral) base.name else "${base.name} (edited)", data, base.sampleRate)
            val wasPlaying = samplePlaying
            NativeAudio.stopSample()
            NativeAudio.loadSample(result.samples, result.sampleRate)
            NativeAudio.setSampleRange(startLoc, endLoc)
            NativeAudio.setSampleLoop(loopOn)
            NativeAudio.setSampleCue(-1f)
            editResult = result
            sound = result
            if (wasPlaying) NativeAudio.playSample()
            editOpen?.kitPad?.let { onPad(it) }
        }
    }

    /** The flags (fractions) last put on the kit pad being edited. */
    private var padRegion = 0f to 1f

    /** A kit pad open in Edit plays what you hear in Edit: the edited sound between the flags. */
    private fun onPad(pad: Int) {
        val s = sound ?: return
        val a = (startLoc * s.samples.size).toInt().coerceIn(0, s.samples.size)
        val b = (endLoc * s.samples.size).toInt().coerceIn(a, s.samples.size)
        if (b - a < 16) return
        padRegion = startLoc to endLoc
        val name = drumMachine.kit.getOrNull(pad)?.name ?: s.name
        drumMachine.setSound(pad, KitSound(name, s.samples.copyOfRange(a, b), s.sampleRate))
    }

    /** Renders the FX page's noise reduction and effects onto the sound and plays the result. */
    private var liveTypes = IntArray(0)
    private var cleanedNoise = 0f
    private var cleanedSound: Sound? = null

    /** Sends the FX page's effects to the audio engine: heard live on everything played. */
    private fun pushFx(st: FxState) {
        val slots = st.slots
        val types = IntArray(slots.size) { EFFECTS.indexOf(slots[it].name) }
        if (!types.contentEquals(liveTypes)) {
            NativeAudio.fxSetChain(types)
            liveTypes = types
        }
        slots.forEachIndexed { i, slot -> NativeAudio.fxSetAmount(i, slot.amount) }
        st.sends.forEachIndexed { i, on -> NativeAudio.fxSetSend(i, on) }
        NativeAudio.fxSetOn(st.sends.any { it })
    }

    /** [x] through the live effects, for exports and saves (what you hear is what you get). */
    private fun withFx(x: FloatArray, rate: Int, loop: Boolean, source: Int = FX_SOUND): FloatArray {
        val live = if (fxState.saveWithFx) fxState.liveFor(source) else emptyList()
        return if (live.isEmpty() || x.isEmpty()) x else Fx.chain(x, rate, metronomeBpm(), 0f, live, loop)
    }

    /**
     * The FX page changed: the effects go live at once; noise reduction cleans the loaded sound
     * (a moment after the last change) and plays the result.
     */
    private fun applyFx(st: FxState) {
        fxState = st
        pushFx(st)
        if (st.noiseAmount == 0f && cleanedNoise == 0f) return
        if (st.noiseAmount == cleanedNoise && sound === cleanedSound) return
        val cur = sound ?: return
        val base = if (fxResult != null && cur === fxResult) fxSource ?: cur else cur
        fxSource = base
        fxJob?.cancel()
        fxJob = uiScope.launch {
            delay(200)
            fxBusy = true
            try {
                val noise = st.noiseAmount
                val data = withContext(Dispatchers.Default) { if (noise == 0f) base.samples else Fx.denoise(base.samples, noise) }
                val result = if (noise == 0f) base else Sound("${base.name} (clean)", data, base.sampleRate)
                cleanedNoise = noise
                cleanedSound = result
                val wasPlaying = samplePlaying
                NativeAudio.stopSample()
                NativeAudio.loadSample(result.samples, result.sampleRate)
                NativeAudio.setSampleRange(startLoc, endLoc)
                NativeAudio.setSampleLoop(loopOn)
                NativeAudio.setSampleCue(cue)
                fxResult = result
                sound = result
                if (wasPlaying) NativeAudio.playSample()
            } finally {
                fxBusy = false
            }
        }
    }

    /** Apply to sound: writes the live effects into the loaded sound (undoable), then switches them off. */
    private fun bakeFx() {
        val s = sound ?: return
        val live = fxState.liveFor(FX_SOUND)
        if (live.isEmpty()) return
        val data = Fx.chain(s.samples, s.sampleRate, metronomeBpm(), 0f, live)
        val baked = Sound("${s.name} (fx)", data, s.sampleRate)
        val flags = startLoc to endLoc
        val before = fxState
        samplePlaying = false
        useSound(baked)
        applyLocators(flags.first, flags.second)
        cleanedSound = baked  // already cleaned, if noise reduction is on
        applyFx(fxState.soundOff())
        status = "Effects written into the sound; Sound is switched off on the FX page so they are not heard twice"
        undo.add("Apply effects", SOUND_SCOPE, {
            samplePlaying = false
            useSound(s)
            applyLocators(flags.first, flags.second)
            cleanedSound = s
            applyFx(before)
        }, {
            samplePlaying = false
            useSound(baked)
            applyLocators(flags.first, flags.second)
            cleanedSound = baked
            applyFx(before.soundOff())
        })
    }

    private fun pickFile(f: java.io.File, k: KitSound) {
        val cat = DrumType.entries.firstOrNull { t -> f.parentFile?.name == t.folder } ?: DrumType.OTHER
        editPick = EditPick(f.nameWithoutExtension, Sound(f.nameWithoutExtension, k.samples, k.sampleRate), cat, file = f)
    }

    private fun pickPad(i: Int) {
        val k = drumMachine.kit.getOrNull(i) ?: return
        val t = DrumType.entries[i]
        editPick = EditPick("${t.label} pad: ${k.name}", Sound("${t.label} pad: ${k.name}", k.samples, k.sampleRate), t, file = k.file, kitPad = i)
    }

    private fun pickChop(s: Sound, chop: Chop, index: Int) {
        val a = (chop.start * s.samples.size).toInt().coerceIn(0, s.samples.size)
        val b = (chop.end * s.samples.size).toInt().coerceIn(a, s.samples.size)
        if (b - a < 16) return
        val name = "${chop.category.label} chop ${index + 1}"
        editPick = EditPick(name, Sound(name, s.samples.copyOfRange(a, b), s.sampleRate), chop.category, file = chop.file)
    }

    /** Entering Edit: the last pick goes in (the song is kept aside), as it was left last time. */
    private fun openPick() {
        val p = editPick ?: return
        if (editOpen === p) return
        if (editOpen != null) closePick()
        editStash = EditStash(sound, startLoc, endLoc, chops, selectedChop, cue)
        samplePlaying = false
        val s = p.working ?: p.sound
        if (p.working != null) {
            editSource = p.source
            editResult = p.working
            editParams = p.params
        }
        editOpen = p
        useSound(s, keepStems = true)
        applyLocators(p.flags.first, p.flags.second)
        editCat = p.cat
        editFile = p.file
        status = "Editing ${p.name}"
    }

    /** Leaving Edit: the pick keeps its edits for next time and the song comes back. */
    private fun closePick() {
        val p = editOpen ?: return
        p.working = sound
        p.source = editSource
        p.params = editParams
        p.flags = startLoc to endLoc
        editOpen = null
        editSource = null
        editResult = null
        editParams = EditParams()
        val st = editStash ?: return
        editStash = null
        samplePlaying = false
        NativeAudio.stopSample()
        undo.clear(SOUND_SCOPE)
        val song = st.sound
        if (song != null) NativeAudio.loadSample(song.samples, song.sampleRate)
        sound = song
        chops = st.chops
        selectedChop = st.selectedChop
        applyLocators(st.start, st.end)
        NativeAudio.setSampleLoop(loopOn)
        moveCue(st.cue)
    }

    /** The "with effects" choice for Save and exports (the same one as on the FX page). */
    @Composable
    private fun SaveFxChip() {
        FilterChip(
            selected = fxState.saveWithFx,
            onClick = { applyFx(fxState.copy(saveWithFx = !fxState.saveWithFx)) },
            label = { Text(if (fxState.saveWithFx) "With effects" else "Without effects") },
        )
    }

    /** Tap tempo: the average of the last taps (a pause over 2 s starts again). */
    private fun tapTempo() {
        val now = android.os.SystemClock.uptimeMillis()
        if (taps.isNotEmpty() && now - taps.last() > 2000) taps.clear()
        taps.add(now)
        while (taps.size > 8) taps.removeAt(0)
        if (taps.size >= 2) {
            val bpm = (60000f * (taps.size - 1) / (taps.last() - taps.first())).coerceIn(40f, 240f)
            tappedBpm = bpm
            if (metronomeOn) NativeAudio.setMetronome(true, bpm)
        }
    }

    /** Moves the green ([start] = true) or red flag by [ms] milliseconds. */
    private fun nudge(start: Boolean, ms: Int) {
        val s = sound ?: return
        val d = ms / 1000f / s.seconds
        if (start) setLocators("Nudge green flag", (startLoc + d).coerceIn(0f, endLoc), endLoc)
        else setLocators("Nudge red flag", startLoc, (endLoc + d).coerceIn(startLoc, 1f))
    }

    private fun toggleMetronome() {
        metronomeOn = !metronomeOn
        NativeAudio.setMetronome(metronomeOn, metronomeBpm())
    }

    private fun playPause() {
        if (page == Page.DRUMS || page == Page.KIT) {
            drumMachine.togglePlay()
            if (drumMachine.playing && metronomeOn) NativeAudio.setMetronome(true, metronomeBpm())
            return
        }
        if (sound == null) {
            status = "Load or record a sound first"
            return
        }
        if (samplePlaying) {
            // Pause: Play carries on from here.
            val at = NativeAudio.samplePosition()
            NativeAudio.stopSample()
            samplePlaying = false
            moveCue(at)
        } else {
            NativeAudio.playSample()
            samplePlaying = true
            if (metronomeOn) NativeAudio.setMetronome(true, metronomeBpm())
        }
    }

    private fun stopAll() {
        countJob?.cancel()
        if (recording) finishRecording()
        if (separating) stopStems()
        NativeAudio.stopSample()
        samplePlaying = false
        drumMachine.stop()
        moveCue(-1f)
    }

    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment ?: "Sound"

    @Composable
    private fun Tabs() {
        val tabsScope = rememberCoroutineScope()
        // Record, after the count-in clicks if one is chosen.
        fun beginRecording() {
            // A new recording replaces the song, not the sound open in Edit.
            if (editOpen != null) {
                editPick = null
                closePick()
            }
            if (countInBars == 0) {
                startRecording()
                return
            }
            countJob = tabsScope.launch {
                val bpm = metronomeBpm()
                NativeAudio.stopSample()
                NativeAudio.setMetronome(true, bpm)
                try {
                    for (left in countInBars * 4 downTo 1) {
                        countLeft = left
                        delay((60000f / bpm).toLong())
                    }
                    countLeft = 0
                    startRecording()
                } finally {
                    countLeft = 0
                    // The click goes on while recording only if the metronome is switched on.
                    if (!metronomeOn) NativeAudio.setMetronome(false, bpm)
                }
            }
        }
        val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) beginRecording() else status = "Microphone permission is needed to record"
        }
        // Edit opens the last pick; leaving Edit puts the song back.
        LaunchedEffect(page, editPick) { if (page == Page.EDIT && editPick != null) openPick() else closePick() }
        // Tempo effects (Tempo delay, Stutter, Gate, ...) follow the tempo.
        val fxBpm = metronomeBpm()
        LaunchedEffect(fxBpm) { NativeAudio.fxSetBpm(fxBpm) }
        // Follow the engine every frame while playing: playhead position, and stop
        // when playback reaches the end locator.
        LaunchedEffect(samplePlaying) {
            while (samplePlaying) {
                withFrameNanos { }
                playhead = NativeAudio.samplePosition()
                if (!NativeAudio.isSamplePlaying()) {
                    samplePlaying = false
                    playhead = cue
                }
            }
        }
        // Keep the click at the tempo in use (drum tempo changes, a tempo found, page changes).
        val clickBpm = metronomeBpm()
        LaunchedEffect(clickBpm) { if (metronomeOn) NativeAudio.setMetronome(true, clickBpm) }
        // Keep the screen (and so the app and its sound) on while something plays or records.
        val busy = samplePlaying || drumMachine.playing || recording
        LaunchedEffect(busy) {
            if (busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        // Bottom bar of every page; the full-screen sequencer has it in its top bar.
        val transportBar: @Composable () -> Unit = {
            TransportBar(
                playing = if (page == Page.DRUMS || page == Page.KIT) drumMachine.playing else samplePlaying,
                recording = recording || countLeft > 0,
                metronomeOn = metronomeOn,
                metronomeBpm = clickBpm,
                loopOn = loopOn,
                hasSound = sound != null,
                onPlayPause = { playPause() },
                onStop = { stopAll() },
                onRecord = {
                    when {
                        recording -> finishRecording()
                        countLeft > 0 -> countJob?.cancel()
                        ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED -> beginRecording()
                        else -> askMic.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                undoLabel = undo.undoLabel,
                redoLabel = undo.redoLabel,
                onUndo = { undo.undo()?.let { status = "Undid: $it" } },
                onRedo = { undo.redo()?.let { status = "Redid: $it" } },
                onMetronome = { toggleMetronome() },
                onLoop = {
                    loopOn = !loopOn
                    NativeAudio.setSampleLoop(loopOn)
                },
                onSaveLoop = { saveLoop() },
                onTrim = { trimToLoop() },
            )
        }
        // Full-screen sequencer: the phone turns sideways; Back or the corner button leaves it.
        LaunchedEffect(seqFull) {
            requestedOrientation = if (seqFull) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        if (seqFull) {
            androidx.activity.compose.BackHandler { seqFull = false }
            FullSequencer(drumMachine, onClose = { seqFull = false }, transport = transportBar)
            return
        }
        val swipe = with(LocalDensity.current) { 60.dp.toPx() }
        Row(Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = railShown,
                enter = slideInHorizontally { -it } + expandHorizontally(),
                exit = slideOutHorizontally { -it } + shrinkHorizontally(),
            ) {
            SideRail(
                page = page,
                onPage = { page = it },
            )
            }
            if (!railShown) {
                // Thin edge strip: tap (or swipe right anywhere) to bring the rail back.
                Box(
                    Modifier.width(14.dp).fillMaxHeight().background(LocalAppColors.current.rail)
                        .clickable(onClickLabel = "Show menu") { railShown = true },
                    contentAlignment = Alignment.Center,
                ) { Text("›", color = LocalAppColors.current.muted) }
            }
            Column(
                Modifier.weight(1f).fillMaxHeight().pointerInput(Unit) {
                    // Swipe left hides the side rail, swipe right brings it back. Drags that a
                    // control uses itself (flags, sliders, pads) don't count.
                    var total = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { total = 0f },
                        onDragEnd = {
                            if (total < -swipe) railShown = false
                            else if (total > swipe) railShown = true
                        },
                    ) { _, dx -> total += dx }
                },
            ) {
                crashReport?.let { report ->
                    Column(
                        Modifier.fillMaxWidth().background(Color(0xFF4A2326)).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("The app stopped last time. Please send a screenshot of this:", style = MaterialTheme.typography.titleSmall, color = Color.White)
                        SelectionContainer {
                            Text(report, style = MaterialTheme.typography.bodySmall, maxLines = 30, color = Color.White)
                        }
                        OutlinedButton(onClick = { crashReport = null }) { Text("Close", color = Color.White) }
                    }
                }
                if (recording || countLeft > 0) RecordingWave(recorder, countLeft)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                when (page) {
                    Page.SOUND, Page.CHOP, Page.STEMS, Page.KIT, Page.EXPORT, Page.EDIT, Page.PARTS -> Screen(page)
                    else -> Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (status.isNotEmpty() && page != Page.HOME && page != Page.EDIT && page != Page.FX) {
                            Text(status, style = MaterialTheme.typography.bodySmall)
                        }
                        when (page) {
                            Page.HOME -> {
                                HomePage(homeBeats, drumMachine) { status = it }
                            }
                            Page.SYNTH -> SynthPage(
                                patch = synthPatch,
                                onPatch = { synthPatch = it },
                                onSave = { x, t ->
                                    status = runCatching { "Saved to My sounds as ${library.save(t, x, DrumSynth.RATE).nameWithoutExtension}" }
                                        .getOrElse { "Could not save: ${it.message}" }
                                },
                                onPad = { x, t ->
                                    drumMachine.edit("Synth ${t.label}") { drumMachine.setSound(t.ordinal, KitSound("Synth ${synthPatch.name}", x, DrumSynth.RATE)) }
                                    status = "The ${t.label} pad plays the synth sound"
                                },
                                onEdit = { x, t ->
                                    val name = "Synth ${synthPatch.name}"
                                    editPick = EditPick(name, Sound(name, x, DrumSynth.RATE), t)
                                    page = Page.EDIT
                                },
                            )
                            Page.SETTINGS -> SettingsPage(
                                dark = darkMode,
                                onDark = { darkMode = it; themePrefs.dark = it },
                                scheme = schemeIndex,
                                onScheme = { schemeIndex = it; themePrefs.scheme = it },
                                click = clickVolume,
                                onClick = {
                                    clickVolume = it
                                    NativeAudio.setMetronomeVolume(it * 2f)
                                    getSharedPreferences("settings", MODE_PRIVATE).edit().putFloat("clickVolume", it).apply()
                                },
                                background = backgroundPlay,
                                onBackground = { on ->
                                    backgroundPlay = on
                                    getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("backgroundPlay", on).apply()
                                    // The "playing" notification needs this on Android 13 and later.
                                    if (on && Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 7)
                                },
                                nameParts = nameParts,
                                onNameParts = {
                                    nameParts = it
                                    getSharedPreferences("settings", MODE_PRIVATE).edit().putStringSet("nameParts", it).apply()
                                },
                            )
                            Page.FX -> FxPage(fxState, sound != null, fxBusy, { applyFx(it) }) { bakeFx() }
                            Page.SOUNDS -> {
                                MySoundsScreen(library, drumMachine, onOpen = { f ->
                                    runCatching { library.load(f) }.onSuccess {
                                        pickFile(f, it)
                                        page = Page.EDIT
                                    }.onFailure { status = "Could not open ${f.name}: ${it.message}" }
                                }, onPick = { f, k -> pickFile(f, k) }) { status = it }
                            }
                            Page.DRUMS -> {
                                DrumMachineScreen(drumMachine, onPick = { pickPad(it) }, onFull = { seqFull = true }) { status = it }
                                sound?.let { s -> MusicSection(s, Page.DRUMS) {} }
                            }
                            else -> {}  // the other pages use Screen
                        }
                    }
                }
                }
                // The latest message (saved, exported, failed...), shown for a few seconds over the bar
                // so it is seen wherever the page is scrolled.
                var shownStatus by remember { mutableStateOf("") }
                LaunchedEffect(status) {
                    if (status.isEmpty()) return@LaunchedEffect
                    shownStatus = status
                    delay(if (status.endsWith("...")) 60_000L else 5_000L)
                    shownStatus = ""
                }
                if (shownStatus.isNotEmpty()) {
                    Text(
                        shownStatus,
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 12.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                transportBar()
            }
        }
    }

    /**
     * F7 / P2: the song's parts as coloured blocks, in rows, each as wide as it is long.
     * Tap one to put the flags round it and hear it.
     */
    @Composable
    private fun PartBlocks(s: Sound) {
        if (partsSound !== s || foundParts.isEmpty()) return
        val rowLength = s.seconds / 3f
        val rows = mutableListOf(mutableListOf<FoundPart>())
        var filled = 0f
        for (p in foundParts) {
            val len = p.end - p.start
            if (filled > 0f && filled + len > rowLength * 1.15f) {
                rows += mutableListOf<FoundPart>()
                filled = 0f
            }
            rows.last() += p
            filled += len
        }
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    row.forEach { p ->
                        val on = kotlin.math.abs(startLoc * s.seconds - p.start) < 0.05f && kotlin.math.abs(endLoc * s.seconds - p.end) < 0.05f
                        Box(
                            Modifier.weight((p.end - p.start).coerceAtLeast(0.5f)).height(42.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(p.label.color))
                                .then(if (on) Modifier.border(3.dp, Color.White, RoundedCornerShape(8.dp)) else Modifier)
                                .clickable {
                                    setLocators("Select ${p.label.label}", p.start / s.seconds, (p.end / s.seconds).coerceAtMost(1f))
                                    moveCue(-1f)
                                    NativeAudio.playSample()
                                    samplePlaying = true
                                }
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) { Text(p.label.label, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, maxLines = 1) }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Screen(page: Page) {
        val scope = rememberCoroutineScope()

        fun load(label: String, block: () -> Sound) {
            status = "Loading $label..."
            scope.launch {
                try {
                    val s = withContext(Dispatchers.IO) { block() }
                    useSound(s)
                } catch (e: Exception) {
                    status = "Could not load $label: ${e.message}"
                }
            }
        }

        val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                val name = displayName(uri)
                load(name) { AudioDecoder.decode(this, uri, name) }
            }
        }

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (page == Page.SOUND) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { pickFile.launch(arrayOf("audio/*")) }, enabled = !recording) {
                    Text("Load sound")
                }
                OutlinedButton(onClick = { tapTempo() }) {
                    Text(tappedBpm?.let { "Tap %.0f BPM".format(it) } ?: "Tap tempo")
                }
            }
            // Count-in: Rec waits this many bars of clicks (at the tapped or found tempo) before recording.
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Count-in:", style = MaterialTheme.typography.bodySmall)
                listOf(0 to "Off", 1 to "1 bar", 2 to "2 bars").forEach { (bars, label) ->
                    FilterChip(selected = countInBars == bars, onClick = { countInBars = bars }, label = { Text(label) }, enabled = !recording)
                }
            }

            if (builtInSounds.isNotEmpty()) {
                Text("Built-in sounds", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    builtInSounds.forEach { file ->
                        FilterChip(
                            selected = sound?.name == file,
                            onClick = { load(file) { AudioDecoder.decodeAsset(this@MainActivity, "$BUILT_IN_DIR/$file") } },
                            label = { Text(file) },
                            enabled = !recording,
                        )
                    }
                }
            }
            }

            if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
            if (sound == null && page != Page.SOUND && page != Page.KIT) {
                Text("Load or record a sound on the Sound page first.", color = LocalAppColors.current.muted)
            }

            sound?.let { s ->
                if (page == Page.PARTS) PartBlocks(s)
                if (page == Page.SOUND || page == Page.CHOP || page == Page.STEMS || page == Page.EXPORT || page == Page.EDIT || page == Page.PARTS) {
                // F1: on the Sound page the wave runs top to bottom; a strip on the right is free
                // for scrolling the page and shows the flag times.
                val vertical = page == Page.SOUND || page == Page.PARTS
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BoxWithConstraints(if (vertical) Modifier.weight(1f) else Modifier.fillMaxWidth()) {
                val across = maxWidth
                WaveformEditor(
                    modifier = if (vertical) Modifier.verticalTrack(length = 440.dp, thickness = across) else Modifier,
                    thickness = if (vertical) across else 180.dp,
                    samples = s.samples,
                    start = startLoc,
                    end = endLoc,
                    playhead = playhead,
                    chops = chops,
                    beats = if (tempoSound === s) tempo?.beats.orEmpty().map { it / s.seconds } else emptyList(),
                    bars = if (tempoSound === s) tempo?.bars.orEmpty().map { it / s.seconds } else emptyList(),
                    parts = if (partsSound === s) foundParts.map { Triple(it.start / s.seconds, it.end / s.seconds, Color(it.label.color)) } else emptyList(),
                    onLocatorChange = { which, frac ->
                        // Keep start before end.
                        when (which) {
                            Locator.START -> startLoc = min(frac, endLoc)
                            Locator.END -> endLoc = max(frac, startLoc)
                        }
                        NativeAudio.setSampleRange(startLoc, endLoc)
                    },
                    onSeek = { moveCue(it) },
                    onDragStart = { locatorsBeforeDrag = startLoc to endLoc; flagDragging = true },
                    onDragEnd = {
                        val before = locatorsBeforeDrag
                        locatorsBeforeDrag = null
                        flagDragging = false
                        // A moved start flag snaps to the attack and keeps the loop length.
                        if (before != null && before.first != startLoc) fitLoop(s, snap = true)
                        val after = startLoc to endLoc
                        if (before != null && before != after) {
                            undo.add("Move flags", SOUND_SCOPE,
                                { applyLocators(before.first, before.second) }, { applyLocators(after.first, after.second) })
                        }
                    },
                    // Edit: the ADSR lives on the wave, between the flags.
                    envelope = if (page == Page.EDIT) editParams.let { p ->
                        WaveEnvelope(p.attack, p.decay, p.sustain, p.release, p.peak, MaterialTheme.colorScheme.primary,
                            onDrag = { a, d, su, r, pk -> editParams = editParams.copy(attack = a, decay = d, sustain = su, release = r, peak = pk) },
                            onDragEnd = { applyEdit(editParams) })
                    } else null,
                )
                }
                if (vertical) {
                    Column(Modifier.width(52.dp).height(440.dp), verticalArrangement = Arrangement.SpaceBetween) {
                        Text("%.2f s".format(startLoc * s.seconds), color = Color(0xFF3FB950), style = MaterialTheme.typography.bodySmall)
                        Text("%.1f s\ntotal".format(s.seconds), color = LocalAppColors.current.muted, style = MaterialTheme.typography.bodySmall)
                        Text("%.2f s".format(endLoc * s.seconds), color = Color(0xFFF85149), style = MaterialTheme.typography.bodySmall)
                    }
                }
                }
                Text(
                    "Start %.2f s   End %.2f s   (tap to set the playhead, drag a flag, pinch to zoom)"
                        .format(startLoc * s.seconds, endLoc * s.seconds),
                    style = MaterialTheme.typography.bodySmall,
                )
                // Nudge the flags 10 ms at a time (not on Edit: Home has the beat nudge instead).
                if (page != Page.EDIT) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Green", color = Color(0xFF3FB950), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { nudge(true, -10) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("◀") }
                    OutlinedButton(onClick = { nudge(true, 10) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("▶") }
                    Spacer(Modifier.width(8.dp))
                    Text("Red", color = Color(0xFFF85149), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { nudge(false, -10) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("◀") }
                    OutlinedButton(onClick = { nudge(false, 10) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("▶") }
                }
                if (page == Page.SOUND || page == Page.EDIT) {
                    // Work on the part between the green and red flags.
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = { trimToLoop() }, enabled = !recording) { Text("Trim") }
                        OutlinedButton(onClick = { saveLoop(if (page == Page.EDIT) editCat else DrumType.OTHER) }, enabled = !recording) { Text("Save") }
                        SaveFxChip()
                    }
                }
                if (page == Page.EDIT) {
                    // Flags moved: the envelope follows them (once they are let go).
                    LaunchedEffect(startLoc, endLoc, flagDragging) {
                        if (flagDragging) return@LaunchedEffect
                        if (editParams.hasEnvelope && s === editResult && editRegion != (startLoc to endLoc)) applyEdit(editParams)
                        else if (editOpen?.kitPad != null && padRegion != (startLoc to endLoc) &&
                            (editResult != null || startLoc > 0f || endLoc < 1f)) editOpen?.kitPad?.let { onPad(it) }
                    }
                    // Another sound opened: start again from neutral settings.
                    LaunchedEffect(s) {
                        if (s !== editResult) {
                            editSource = null
                            editResult = null
                            editParams = EditParams()
                            if (editOpen == null && editFile?.let { f -> s.name == f.nameWithoutExtension } != true) editFile = null
                        }
                    }
                    editOpen?.let {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = { editPick = null }) { Text("Edit the song instead") }
                        }
                    }
                    val file = editFile
                    val stars = remember(file, editStarsVersion) { file?.let { library.stars(it) } }
                    EditPage(s.name, editCat, { editCat = it }, editParams, { applyEdit(it) }, stars) { n ->
                        file?.let { library.setStars(it, n) }
                        editStarsVersion++
                    }
                }
                }
                MusicSection(s, page) {
                    moveCue(-1f)
                    NativeAudio.playSample()
                    samplePlaying = true
                }

                // Stems: quick (signal processing: drums / bass / other) or AI (adds vocals),
                // from the whole file or only the part between the green and red locators.
                if (page == Page.STEMS) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Stems from:", style = MaterialTheme.typography.bodySmall)
                    FilterChip(
                        selected = !stemsFromSelection,
                        onClick = { stemsFromSelection = false },
                        label = { Text("All file") },
                        enabled = !separating,
                    )
                    FilterChip(
                        selected = stemsFromSelection,
                        onClick = { stemsFromSelection = true },
                        label = { Text("Selection") },
                        enabled = !separating,
                    )
                }
                fun startStems(ai: Boolean) {
                    val input = stemInput()
                    if (input == null) {
                        status = "Selection is too short: drag the green and red flags apart"
                        return
                    }
                    status = if (ai) "Making AI stems of ${input.second.name}..." else "Separating ${input.second.name}..."
                    scope.launch {
                        status = try {
                            val done = if (ai) makeAiStems(input.first, input.second) else makeQuickStems(input.first, input.second)
                            if (!done) "Stopped"
                            else "${if (ai) "AI stems" else "Stems"} ready: tap one to hear it, analyse it, or chop it"
                        } catch (e: Throwable) {
                            "AI stems failed: ${e.message}"
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { startStems(ai = false) }, enabled = !recording && !separating) { Text("Quick stems") }
                    Button(onClick = { startStems(ai = true) }, enabled = !recording && !separating) { Text("AI stems + vocals") }
                }
                }
                if (separating && (page == Page.STEMS || page == Page.KIT)) {
                    JobProgress(aiStatus.ifEmpty { "Separating" }, stemProgress, stemsStartedAt)
                    OutlinedButton(onClick = { stopStems() }) { Text("Stop") }
                }
                LaunchedEffect(separating, aiStatus, aiSeparating) {
                    // Quick stems report progress from C++, AI stems estimate it between chunks;
                    // the model download sets it directly.
                    while (separating) {
                        if (aiStatus.isEmpty()) stemProgress = NativeAudio.stemProgress()
                        else if (aiSeparating) stemProgress = AiStems.liveProgress()
                        delay(200)
                    }
                }
                if (stems.isNotEmpty() && page == Page.STEMS) {
                    // F3: song and stems side by side, the mixer under them.
                    fun pickStem(i: Int) {
                        if (samplePlaying) {
                            NativeAudio.stopSample()
                            samplePlaying = false
                        }
                        useSound(stems[i].second, keepStems = true)
                    }
                    Text("Tap a column to hear and work on it.", style = MaterialTheme.typography.bodySmall)
                    StemColumns(stems, sound, startLoc, endLoc) { pickStem(it) }
                    val names = stems.drop(1).map { it.first }
                    LaunchedEffect(stems) { mixChannels = List(names.size) { MixChannel() } }
                    Text("Mixer: drag a fader or knob up and down, double-tap to reset. Play plays the mix.", style = MaterialTheme.typography.bodySmall)
                    StemMixer(names, mixChannels, knobs = listOf(PanKnob, ToneKnob)) { i, ch ->
                        mixChannels = mixChannels.toMutableList().also { list ->
                            while (list.size < names.size) list.add(MixChannel())
                            list[i] = ch
                        }
                        applyMix()
                    }
                    OutlinedButton(onClick = { this@MainActivity.page = Page.CHOP }) { Text("Chop this stem") }
                }
                if (stems.isNotEmpty() && page == Page.CHOP) {
                    Text("Stems", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        stems.forEach { (label, stem) ->
                            FilterChip(
                                selected = sound === stem,
                                onClick = {
                                    if (samplePlaying) {
                                        NativeAudio.stopSample()
                                        samplePlaying = false
                                    }
                                    useSound(stem, keepStems = true)
                                },
                                label = { Text(label) },
                            )
                        }
                    }
                    Text("Pick a stem above, then Analyse to chop it.", style = MaterialTheme.typography.bodySmall)
                }

                // Drum kit in 2 steps. 1: from the Drums stem (made first if needed: AI stems when
                // the model is on the phone, else quick stems), cut every hit and sort it into a
                // category. The user checks and changes the categories. 2: build one clean kick,
                // snare, hat, crash and tom from the hits in each category.
                if (page == Page.KIT) {
                Text("Drum kit", style = MaterialTheme.typography.titleSmall)
                Button(
                    onClick = {
                        buildingKit = true
                        hitMarks = emptyList()  // step 1 again: sort afresh
                        drumHits = emptyList()
                        scope.launch {
                            try {
                                if (drumsStem == null) {
                                    val input = stemInput()
                                    if (input == null) {
                                        status = "Selection is too short: drag the green and red flags apart"
                                        return@launch
                                    }
                                    val done = if (AiStems.isModelReady(this@MainActivity)) {
                                        status = "Making AI stems first..."
                                        makeAiStems(input.first, input.second)
                                    } else {
                                        status = "Making stems first..."
                                        makeQuickStems(input.first, input.second)
                                    }
                                    if (!done) {
                                        status = "Stopped"
                                        return@launch
                                    }
                                }
                                val drums = drumsStem
                                if (drums == null) {
                                    status = "Could not make the drums stem"
                                    return@launch
                                }
                                status = "Cutting and comparing every drum hit in ${drums.name}..."
                                val amount = chopAmount
                                kitProgress = 0f
                                kitStartedAt = System.currentTimeMillis()
                                kitComparing = true
                                val kit = try {
                                    withContext(Dispatchers.Default) {
                                        NativeAudio.buildDrumKit(drums.samples, drums.sampleRate, amount)
                                    }
                                } finally {
                                    kitComparing = false
                                }
                                // Only the sorted hits: the kit is made in step 2, from the user's categories.
                                hitMarks = parseHitMarks(kit[DRUM_NAMES.size + 1] as IntArray)
                                undo.clear(HITS_SCOPE)
                                hitSource = drums
                                drumHits = emptyList()
                                drumFound = emptyList()
                                status = if (hitMarks.isEmpty()) "No drum hits found in the drums stem" else
                                    "Found ${hitMarks.size} hits. Check their categories below (hold a square to change it), " +
                                        "then tap 2. Make drum kit"
                            } catch (e: Throwable) {
                                status = "Drum kit failed: ${e.message}"
                            } finally {
                                buildingKit = false
                            }
                        }
                    },
                    enabled = !recording && !buildingKit && !separating,
                ) { Text(if (buildingKit && hitMarks.isEmpty()) "Finding drum hits..." else "1. Find and sort drum hits (Drums stem)") }
                if (kitComparing) {
                    LaunchedEffect(Unit) {
                        while (true) {
                            kitProgress = NativeAudio.drumKitProgress()
                            delay(150)
                        }
                    }
                    JobProgress(if (hitMarks.isEmpty()) "Finding and sorting drum hits" else "Making the drum kit", kitProgress, kitStartedAt)
                }
                val source = hitSource
                if (hitMarks.isNotEmpty() && source != null) {
                    HitGrid(hitMarks, source, library, onCategory = { i, t -> setHitCategory(i, t) }, onSave = { saveHit(it) }) { status = it }
                    Button(
                        onClick = { makeKitFromCategories(scope, source) },
                        enabled = !buildingKit && !separating,
                    ) { Text(if (buildingKit) "Making drum kit..." else "2. Make drum kit from my categories") }
                    Text(
                        "Each drum is made only from the hits in its category. Other is not used for the kit.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray,
                    )
                }
                if (drumHits.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        DRUM_NAMES.forEachIndexed { i, name -> DrumPad(name, drumHits[i], drumFound.getOrElse(i) { 0 }, i) }
                    }
                }

                }

                // Analyse: chop between the locators and sort each chop by sound type.
                if (page == Page.CHOP) {
                Text("Chop amount: ${(chopAmount * 100).toInt()}%", style = MaterialTheme.typography.titleSmall)
                Slider(value = chopAmount, onValueChange = { chopAmount = it })
                Button(
                    onClick = {
                        analysing = true
                        analyseProgress = 0f
                        analyseStartedAt = System.currentTimeMillis()
                        status = "Analysing..."
                        val from = startLoc
                        val to = endLoc
                        val amount = chopAmount
                        scope.launch {
                            val found = withContext(Dispatchers.Default) {
                                parseChops(NativeAudio.analyze(s.samples, s.sampleRate, amount, from, to))
                            }
                            if (sound === s) {
                                setChops("Analyse", found, clearSelection = true)
                                status = "Found ${found.size} sounds: tap one to hear it and choose its category"
                            }
                            analysing = false
                        }
                    },
                    enabled = !recording && !analysing,
                ) { Text(if (analysing) "Analysing..." else "Analyse") }
                if (analysing) {
                    LaunchedEffect(Unit) {
                        while (true) {
                            withFrameNanos { }
                            analyseProgress = NativeAudio.analyzeProgress()
                        }
                    }
                    JobProgress("Analysing", analyseProgress, analyseStartedAt)
                }

                chops.getOrNull(selectedChop)?.let { chop ->
                    val n = selectedChop
                    // In Other, the analysis type says what it is (e.g. Bass); the note if it has a pitch.
                    val about = listOfNotNull(
                        chop.type.label.takeIf { chop.category == DrumType.OTHER && chop.userCategory == null && chop.type.category == DrumType.OTHER },
                        chop.note,
                    ).joinToString(" ")
                    Text("${chop.category.label}${if (about.isNotEmpty()) " ($about)" else ""}: put it in", style = MaterialTheme.typography.bodySmall)
                    CategoryButtons(chop.category) { t -> setChopCategory(n, t, s) }
                    if (chop.file != null) {
                        Text(
                            "Saved in my sounds as ${chop.file.nameWithoutExtension} (moves with its category)",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.Gray,
                        )
                    } else {
                        Button(onClick = {
                            val f = fileInMySounds(null, chop.category) { chopAudio(chop, s) }
                            if (f != null) {
                                chops = chops.toMutableList().also { it[n] = chop.copy(file = f) }
                                fillEmptyPad(chop.category, f)
                                status = "Saved in my sounds as ${f.nameWithoutExtension}"
                            }
                        }) { Text("Add to my sounds as ${chop.category.label}") }
                    }
                }
                // F2: found sounds in six coloured columns. Tap one to hear it, then put it in
                // any category above or add it to my sounds.
                if (chops.isNotEmpty()) {
                    Text("Tap a hit to hear it and choose its category.", style = MaterialTheme.typography.bodySmall)
                    ChopColumns(s.samples, chops, selectedChop) { index ->
                        val chop = chops[index]
                        selectedChop = index
                        pickChop(s, chop, index)
                        applyLocators(chop.start, chop.end)
                        moveCue(-1f)
                        NativeAudio.playSample()
                        samplePlaying = true
                    }
                }
                if (chops.isNotEmpty()) {
                    OutlinedButton(onClick = { setLocators("Reset flags", 0f, 1f) }) { Text("Reset locators") }
                }
                }
            }

            if (page == Page.PARTS) {
                Text("Saved parts", style = MaterialTheme.typography.titleSmall)
                PartsScreen(partsLibrary, onOpen = { p ->
                    runCatching { AudioDecoder.decodeFile(p.file) }.onSuccess {
                        samplePlaying = false
                        useSound(Sound("${p.song} - ${p.label.label}", it.samples, it.sampleRate))
                        this@MainActivity.page = Page.SOUND
                    }.onFailure { status = "Could not open the part: ${it.message}" }
                }, onPick = { p, snd ->
                    editPick = EditPick("${p.song} - ${p.label.label}", Sound("${p.song} - ${p.label.label}", snd.samples, snd.sampleRate), DrumType.OTHER)
                }) { status = it }
            }
            if (page == Page.KIT) {
                // F5: the drum machine's kit as pads, with its mixer.
                Text("Pads", style = MaterialTheme.typography.titleSmall)
                KitPads(drumMachine, library, onPick = { pickPad(it) }) { status = it }
            }

            if (page == Page.SOUND) {
            Text("Test tone", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = {
                    toneOn = !toneOn
                    NativeAudio.setToneOn(toneOn)
                }) { Text(if (toneOn) "Tone off" else "Tone on") }
                Text("${frequency.toInt()} Hz", modifier = Modifier.padding(top = 12.dp))
            }
            Slider(
                value = frequency,
                onValueChange = {
                    frequency = it
                    NativeAudio.setFrequency(it)
                },
                valueRange = 55f..1760f,
            )

            if (!engineReady) {
                Text("Audio engine failed to start", color = MaterialTheme.colorScheme.error)
            }
            }
        }
    }

    /**
     * Loop, attack snap and loop length; tempo and key; song parts; drum groove and exports.
     */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun MusicSection(s: Sound, page: Page, play: () -> Unit) {
        val scope = rememberCoroutineScope()

        // Loop controls.
        if (page == Page.SOUND) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilterChip(selected = snapAttack, onClick = {
                snapAttack = !snapAttack
                if (snapAttack) {
                    val before = startLoc to endLoc
                    fitLoop(s, snap = true)
                    val after = startLoc to endLoc
                    if (before != after) undo.add("Snap to attack", SOUND_SCOPE,
                        { applyLocators(before.first, before.second) }, { applyLocators(after.first, after.second) })
                }
            }, label = { Text("Snap to attack") })
        }
        Text("Loop length:", style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0, 2, 4, 8).forEach { bars ->
                FilterChip(
                    selected = loopBars == bars,
                    onClick = {
                        loopBars = bars
                        if (bars > 0) {
                            if (tempo?.found != true || tempoSound !== s) {
                                status = "Turn on Tempo first: the loop length needs the tempo"
                            }
                            val before = startLoc to endLoc
                            fitLoop(s, snap = true)
                            val after = startLoc to endLoc
                            if (before != after) undo.add("Loop $bars bars", SOUND_SCOPE,
                                { applyLocators(before.first, before.second) }, { applyLocators(after.first, after.second) })
                        }
                    },
                    label = { Text(if (bars == 0) "Free" else "$bars bars") },
                )
            }
        }

        }

        // Tempo and key, each with its own switch; found again for every sound or stem.
        LaunchedEffect(Unit) { beatModelReady = BeatModel.isReady(this@MainActivity) }
        LaunchedEffect(s, tempoOn, beatModelReady) {
            if (tempoOn && tempoSound !== s) {
                tempoBusy = true
                tempoProgress = 0f
                try {
                    val t = findTempo(s)
                    if (sound === s) {
                        tempo = t
                        tempoSound = s
                    }
                } finally {
                    tempoBusy = false
                }
            }
        }
        if (tempoBusy && beatModelReady) {
            LaunchedEffect(Unit) {
                while (true) {
                    tempoProgress = BeatModel.progress()
                    delay(200)
                }
            }
        }
        LaunchedEffect(s, keyOn) {
            if (keyOn && keySound !== s) {
                val k = withContext(Dispatchers.Default) { MusicKey(NativeAudio.detectKey(s.samples, s.sampleRate)) }
                if (sound === s) {
                    musicKey = k
                    keySound = s
                }
            }
        }
        if (page == Page.SOUND) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(checked = tempoOn, onCheckedChange = { tempoOn = it })
            Text(
                "Tempo: " + when {
                    !tempoOn -> "off"
                    tempoSound !== s -> if (beatModelReady) "AI finding beats and bars... ${(tempoProgress * 100).toInt()}%" else "finding..."
                    else -> tempo?.label ?: ""
                },
            )
        }
        if (!beatModelReady) {
            if (beatDownloading) {
                Text("Downloading the AI beat finder: ${(beatDownloadProgress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { beatDownloadProgress }, modifier = Modifier.fillMaxWidth())
            } else {
                OutlinedButton(onClick = {
                    beatDownloading = true
                    beatDownloadProgress = 0f
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { BeatModel.download(this@MainActivity) { beatDownloadProgress = it } }
                            tempoSound = null  // find the beats again, now with the AI
                            beatModelReady = BeatModel.isReady(this@MainActivity)
                            status = "AI beat finder ready: beats and bars are now found by the AI"
                        } catch (e: Throwable) {
                            status = "Download failed: ${e.message}"
                        } finally {
                            beatDownloading = false
                        }
                    }
                }) { Text("Get the AI beat finder (83 MB, once)") }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(checked = keyOn, onCheckedChange = { keyOn = it })
            Text(
                "Key: " + when {
                    !keyOn -> "off"
                    keySound !== s -> "finding..."
                    else -> musicKey?.label ?: ""
                },
            )
        }

        }

        // Song parts: found in the sound on screen and saved in the Parts list.
        if (page == Page.PARTS) {
        Text("Song parts", style = MaterialTheme.typography.titleSmall)
        Button(
            onClick = {
                findingParts = true
                status = "Finding beats, bars and song parts..."
                scope.launch {
                    try {
                        val t = if (tempoSound === s && tempo != null) tempo!! else
                            findTempo(s)
                        val k = if (keySound === s) musicKey else null
                        val found = withContext(Dispatchers.Default) {
                            parseParts(NativeAudio.detectSongParts(s.samples, s.sampleRate, t.raw))
                        }
                        val added = withContext(Dispatchers.IO) {
                            partsLibrary.addAll(s, found, t.bpm, k?.takeIf { it.tonic >= 0 }?.label ?: "")
                        }
                        if (sound === s) {
                            if (tempoOn) {
                                tempo = t
                                tempoSound = s
                            }
                            foundParts = found
                            partsSound = s
                        }
                        status = "Found ${found.size} parts" +
                            (if (added > 0) ", $added saved on the Parts page" else "")
                    } catch (e: Throwable) {
                        status = "Finding parts failed: ${e.message}"
                    } finally {
                        findingParts = false
                    }
                }
            },
            enabled = !findingParts && !recording,
        ) { Text(if (findingParts) "Finding song parts..." else "Find song parts") }

        }

        // Drum groove: from the Drums stem if there is one, else the sound on screen.
        if (page == Page.DRUMS) {
        Text("Drum groove", style = MaterialTheme.typography.titleSmall)
        Button(
            onClick = {
                val drums = drumsStem ?: s
                grooveBusy = true
                grooveProgressValue = 0f
                grooveStartedAt = System.currentTimeMillis()
                status = "Finding the drum groove in ${drums.name}..."
                val amount = chopAmount
                scope.launch {
                    try {
                        val g = withContext(Dispatchers.Default) {
                            // Same timeline as the sound on screen: reuse its beats.
                            val t = if (tempoSound === s && drums.samples.size == s.samples.size && tempo != null) tempo!!
                                else findTempo(drums)
                            Groove(NativeAudio.detectGroove(drums.samples, drums.sampleRate, amount, t.raw), if (t.found) t.bpm else 120f, drums.name)
                        }
                        groove = g
                        // The groove sequences the drum machine: pattern, tempo, timing and loudness.
                        drumMachine.edit("Groove into drum machine") { drumMachine.useGroove(g) }
                        status = "Groove found (${g.summary}) and put in the drum machine with its feel"
                    } catch (e: Throwable) {
                        status = "Finding the groove failed: ${e.message}"
                    } finally {
                        grooveBusy = false
                    }
                }
            },
            enabled = !grooveBusy && !recording && !separating,
        ) { Text(if (grooveBusy) "Finding groove..." else "Find drum groove (MIDI)") }
        if (grooveBusy) {
            LaunchedEffect(Unit) {
                while (true) {
                    grooveProgressValue = NativeAudio.grooveProgress()
                    delay(150)
                }
            }
            JobProgress("Finding groove", grooveProgressValue, grooveStartedAt)
        }

        }

        // F8 / E4: tick several and export them together, or the arrow saves one now.
        if (page == Page.EXPORT) {
        val base = s.name.substringBeforeLast('.').take(40)
        var drumBars by remember { mutableIntStateOf(1) }
        var ticked by remember { mutableStateOf(setOf(0)) }
        var exporting by remember { mutableStateOf(false) }
        var useFolder by remember { mutableStateOf(exportFolder != null) }
        val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                runCatching {
                    contentResolver.takePersistableUriPermission(uri,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }
                exportFolder = uri
                useFolder = true
                getSharedPreferences("settings", MODE_PRIVATE).edit().putString("exportFolder", uri.toString()).apply()
            }
        }
        class Item(val name: String, val about: String, val ready: Boolean, val kind: String, val drum: Boolean = false, val run: () -> String)
        var saving by remember { mutableStateOf<List<Item>?>(null) }
        val g = groove
        val gName = g?.let { "${it.source.substringBeforeLast('.').take(40)} ${it.bpm.toInt()}bpm" }
        val items = listOf(
            Item("Audio between flags", "WAV of the part you picked", true, "loop") {
                val a = (startLoc * s.samples.size).toInt().coerceIn(0, s.samples.size)
                val b = (endLoc * s.samples.size).toInt().coerceIn(a, s.samples.size)
                library.export("$base loop ${stamp()}.wav", "audio/wav", NativeAudio.encodeWav(withFx(s.samples.copyOfRange(a, b), s.sampleRate, loop = loopOn), s.sampleRate))
            },
            Item("Groove MIDI", if (g != null) "Notes with the song's timing feel" else "Find the groove on the Drums page first", g != null, "groove") {
                library.export("$gName groove ${stamp()}.mid", "audio/midi", g!!.midi)
            },
            Item("Straight MIDI", if (g != null) "Notes right on the grid" else "Find the groove on the Drums page first", g != null, "straight") {
                library.export("$gName straight ${stamp()}.mid", "audio/midi", g!!.midiQuantized)
            },
            Item("Groove template", if (g != null) "Timing and velocity only" else "Find the groove on the Drums page first", g != null, "groove template") {
                library.export("$gName groove ${stamp()}.json", "application/json", g!!.templateJson().toByteArray())
            },
            Item("MIDI loop", "Drum machine pattern, $drumBars bar", true, "drums ${drumBars}bar", drum = true) { drumMachine.exportMidi(drumBars) },
            Item("WAV loop", "Drum machine as audio, $drumBars bar", drumMachine.kit.any { it != null }, "drums ${drumBars}bar", drum = true) { drumMachine.exportAudio(drumBars) },
            Item("Sample pack", "My sounds as a zip", true, "sample pack") {
                library.exportPack("Frequncer pack " + java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date()))
            },
        )
        fun runExports(which: List<Item>, names: List<String>, folder: Uri?) {
            exporting = true
            status = "Exporting ${which.size} file${if (which.size == 1) "" else "s"}..."
            scope.launch {
                val results = which.mapIndexed { i, item ->
                    try {
                        "${item.name}: ${withContext(Dispatchers.IO) {
                            library.plan = SoundLibrary.Plan(names.getOrNull(i), folder)
                            try { item.run() } finally { library.plan = null }
                        }}"
                    } catch (e: Throwable) {
                        "${item.name} failed: ${e.message}"
                    }
                }
                status = results.joinToString("\n")
                exporting = false
            }
        }
        Text("Tick several and export them together, or use the arrow to save one now.", style = MaterialTheme.typography.bodySmall)
        items.forEachIndexed { i, item ->
            val on = i in ticked && item.ready
            val accent = MaterialTheme.colorScheme.primary
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier.size(28.dp).clip(RoundedCornerShape(7.dp))
                        .border(2.dp, if (on) accent else LocalAppColors.current.muted, RoundedCornerShape(7.dp))
                        .background(if (on) accent else Color.Transparent)
                        .clickable(enabled = item.ready) { ticked = if (i in ticked) ticked - i else ticked + i },
                    contentAlignment = Alignment.Center,
                ) { if (on) Text("✓", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold) }
                Column(Modifier.weight(1f)) {
                    Text(item.name, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                        color = if (item.ready) MaterialTheme.colorScheme.onSurface else LocalAppColors.current.muted)
                    Text(item.about, fontSize = 11.sp, color = LocalAppColors.current.muted)
                }
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(LocalAppColors.current.surface2)
                        .clickable(enabled = item.ready && !exporting) { saving = listOf(item) },
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.material3.Icon(Icons.of(Icons.EXPORT), contentDescription = "Save ${item.name} now",
                        tint = if (item.ready) MaterialTheme.colorScheme.onSurface else LocalAppColors.current.muted, modifier = Modifier.size(18.dp))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Drum loop bars:", style = MaterialTheme.typography.bodySmall)
            listOf(1, 2, 4).forEach { b -> FilterChip(selected = drumBars == b, onClick = { drumBars = b }, label = { Text("$b") }) }
        }
        SaveFxChip()
        val chosen = items.filterIndexed { i, it -> i in ticked && it.ready }
        Button(
            onClick = { saving = chosen },
            enabled = chosen.isNotEmpty() && !exporting,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (exporting) "Exporting..." else "Export ${chosen.size} file${if (chosen.size == 1) "" else "s"}") }
        g?.let {
            OutlinedButton(onClick = {
                drumMachine.edit("Groove to drum machine") { drumMachine.useGroove(it) }
                status = "The groove's pattern, tempo and feel are in the drum machine"
            }) { Text("Groove to drum machine") }
        }
        Text("Saving asks for the file names and where to put them: Music/Frequncer or a folder you choose. Settings picks what goes in the suggested names.",
            style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.muted)
        // The save menu: a name for each file (suggested, editable) and the place to save to.
        saving?.let { list ->
            val names = remember(list) { mutableStateListOf(*list.map { autoName(it.kind, it.drum) }.toTypedArray()) }
            AlertDialog(
                onDismissRequest = { saving = null },
                title = { Text(if (list.size == 1) "Save ${list[0].name}" else "Save ${list.size} files") },
                text = {
                    Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        list.forEachIndexed { i, item ->
                            OutlinedTextField(names[i], { names[i] = it }, label = { Text(item.name) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                        Text("Save to", style = MaterialTheme.typography.titleSmall)
                        Row(Modifier.fillMaxWidth().clickable { useFolder = false }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = !useFolder || exportFolder == null, onClick = { useFolder = false })
                            Text("Music/Frequncer")
                        }
                        Row(Modifier.fillMaxWidth().clickable { if (exportFolder != null) useFolder = true else pickFolder.launch(null) },
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = useFolder && exportFolder != null, onClick = { if (exportFolder != null) useFolder = true else pickFolder.launch(null) })
                            Text(exportFolder?.let { SoundLibrary.folderLabel(it) } ?: "A folder you choose", modifier = Modifier.weight(1f))
                        }
                        OutlinedButton(onClick = { pickFolder.launch(null) }) { Text(if (exportFolder == null) "Choose folder..." else "Choose another folder...") }
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        val folder = if (useFolder) exportFolder else null
                        saving = null
                        runExports(list, names.toList(), folder)
                    }) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { saving = null }) { Text("Cancel") } },
            )
        }
        }
    }

    private fun stamp() = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())

    /**
     * Suggested export name from the parts ticked in Settings: the sound's name, key and tempo
     * (for drum loops: the Home mood, kit, groove and FX, and the drum machine tempo), what it is
     * ([kind]), and the date and time.
     */
    private fun autoName(kind: String, drum: Boolean): String {
        val p = nameParts
        val s = sound
        val parts = mutableListOf<String>()
        if ("sample" in p && !drum && s != null) parts += s.name.substringBeforeLast('.').take(40)
        if (drum && homeBeats.made) {
            if ("mood" in p) parts += homeBeats.moods[homeBeats.mood].name
            if ("kit" in p) parts += homeBeats.kits[homeBeats.kit] + " kit"
            if ("groove" in p) parts += homeBeats.grooves[homeBeats.groove]
            if ("fx" in p) parts += homeBeats.fxs[homeBeats.fx]
        }
        if ("key" in p && !drum) musicKey?.takeIf { keySound === s && it.short.isNotEmpty() }?.let { parts += it.short }
        if ("bpm" in p) {
            val b = if (drum) drumMachine.bpm else tempo?.takeIf { it.found && tempoSound === s }?.bpm
            b?.let { parts += (if (it % 1f == 0f) "${it.toInt()}" else "%.1f".format(it)) + "bpm" }
        }
        parts += kind
        if ("date" in p) parts += stamp()
        return SoundLibrary.cleanName(parts.joinToString(" "))
    }

    /**
     * A long job's progress: percentage, bar, time so far and, once it can be estimated,
     * time left. Updates continuously.
     */
    @Composable
    private fun JobProgress(label: String, progress: Float, startedAt: Long) {
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(startedAt) {
            while (true) {
                now = System.currentTimeMillis()
                delay(250)
            }
        }
        fun clock(ms: Long): String {
            val sec = (ms / 1000).coerceAtLeast(0)
            return "%d:%02d".format(sec / 60, sec % 60)
        }
        val elapsed = now - startedAt
        val p = progress.coerceIn(0f, 1f)
        val left = if (p > 0.03f && elapsed > 2000) ", about ${clock((elapsed * (1 - p) / p).toLong())} left" else ""
        Text(
            "$label: ${(p * 100).toInt()}%   (${clock(elapsed)}$left)",
            style = MaterialTheme.typography.bodySmall,
        )
        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
    }

    /** A drum pad: sounds the moment it is touched. Greyed out when that drum wasn't found. */
    @Composable
    private fun DrumPad(name: String, hits: Int, found: Int, pad: Int) {
        val ok = hits > 0
        Box(
            modifier = Modifier
                .size(width = 96.dp, height = 64.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (ok) Color(0xFF3A4A66) else Color(0xFF2A2D33))
                .pointerInput(ok) {
                    if (ok) detectTapGestures(onPress = { NativeAudio.triggerPad(pad) })
                },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(name, color = if (ok) Color.White else Color.Gray)
                Text(
                    if (ok) "best $hits of $found" else "not found",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray,
                )
            }
        }
    }

    companion object {
        /** Same order as the pads and Drum in DrumKit.h. */
        val DRUM_NAMES = listOf("Kick", "Snare", "Hat", "Crash", "Tom")

        /** Put your own sounds in app/src/main/assets/samples to ship them with the app. */
        const val BUILT_IN_DIR = "samples"

        /** Undo scope of edits to the loaded sound (forgotten when another sound is loaded). */
        const val SOUND_SCOPE = "sound"
        /** Undo scope of hit category changes (forgotten when the hits are made again). */
        const val HITS_SCOPE = "hits"
    }
}
