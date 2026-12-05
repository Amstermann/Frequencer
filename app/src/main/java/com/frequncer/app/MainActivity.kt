package com.frequncer.app

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
    private val drumMachine by lazy { DrumMachine(library) }
    // 0 = Sound, 1 = My sounds, 2 = Drum machine.
    private var tab by mutableIntStateOf(0)
    private var buildingKit by mutableStateOf(false)

    private val builtInSounds: List<String> by lazy {
        assets.list(BUILT_IN_DIR).orEmpty().filterNot { it.endsWith(".txt") }.sorted()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) { Tabs() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        engineReady = NativeAudio.start()
        NativeAudio.setFrequency(frequency)
        NativeAudio.setToneOn(toneOn)
    }

    override fun onStop() {
        if (recording) finishRecording()
        // Release the audio device when the app is not visible.
        drumMachine.stop()
        NativeAudio.stop()
        super.onStop()
    }

    /** False if the user loaded a different sound while stems were being made. */
    private fun stillCurrent(mix: Sound): Boolean {
        val cur = sound ?: return false
        return cur === mix || stems.any { it.second === cur }
    }

    /** keepStems: switching between stems of the same sound keeps the stem list. */
    private fun useSound(s: Sound, keepStems: Boolean = false) {
        if (!keepStems) {
            stems = emptyList()
            drumHits = emptyList()
            drumFound = emptyList()
            hitMarks = emptyList()
            hitSource = null
        }
        NativeAudio.stopSample()
        NativeAudio.loadSample(s.samples, s.sampleRate)
        startLoc = 0f
        endLoc = 1f
        moveCue(-1f)
        chops = emptyList()
        NativeAudio.setSampleRange(startLoc, endLoc)
        sound = s
        status = "Loaded ${s.name} (%.1f s, %d Hz)".format(s.seconds, s.sampleRate)
    }

    /** Quick stems (signal processing): drums, bass, other. Sets [stems] if [mix] is still loaded. */
    private suspend fun makeQuickStems(mix: Sound) {
        separating = true
        stemProgress = 0f
        try {
            val parts = withContext(Dispatchers.Default) { NativeAudio.separateStems(mix.samples, mix.sampleRate) }
            if (stillCurrent(mix)) stems = listOf("Full mix" to mix) +
                listOf("Drums", "Bass", "Other").mapIndexed { i, label ->
                    label to Sound("${mix.name} - $label", parts[i], mix.sampleRate)
                }
        } finally {
            separating = false
        }
    }

    /** AI stems: drums, bass, other, vocals. Downloads the model the first time. Throws on failure. */
    private suspend fun makeAiStems(mix: Sound) {
        separating = true
        stemProgress = 0f
        try {
            val ctx = this
            if (!AiStems.isModelReady(ctx)) {
                aiStatus = "Downloading AI model (166 MB, once)"
                withContext(Dispatchers.IO) { AiStems.downloadModel(ctx) { stemProgress = it } }
            }
            aiStatus = "AI separating (can take a few minutes)"
            stemProgress = 0f
            val parts = withContext(Dispatchers.Default) { AiStems.separate(ctx, mix) { stemProgress = it } }
            if (stillCurrent(mix)) stems = listOf("Full mix" to mix) +
                AiStems.STEM_NAMES.mapIndexed { i, label ->
                    label to Sound("${mix.name} - $label", parts[i], AiStems.SAMPLE_RATE)
                }
        } finally {
            aiStatus = ""
            separating = false
        }
    }

    private fun moveCue(frac: Float) {
        cue = frac
        NativeAudio.setSampleCue(frac)
        if (!NativeAudio.isSamplePlaying()) playhead = frac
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

    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment ?: "Sound"

    @Composable
    private fun Tabs() {
        Column(Modifier.fillMaxSize()) {
            TabRow(selectedTabIndex = tab) {
                listOf("Sound", "My sounds", "Drum machine").forEachIndexed { i, label ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) })
                }
            }
            when (tab) {
                0 -> Screen()
                else -> Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
                    if (tab == 1) MySoundsScreen(library, drumMachine) { status = it }
                    else DrumMachineScreen(drumMachine) { status = it }
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Screen() {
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
        val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startRecording() else status = "Microphone permission is needed to record"
        }

        // Follow the engine every frame while playing: playhead position, and stop
        // when playback reaches the end locator.
        var samplePlaying by remember { mutableStateOf(false) }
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

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Frequncer", style = MaterialTheme.typography.headlineMedium)

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { pickFile.launch(arrayOf("audio/*")) }, enabled = !recording) {
                    Text("Load sound")
                }
                Button(onClick = {
                    when {
                        recording -> finishRecording()
                        ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED -> startRecording()
                        else -> askMic.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }) {
                    Text(if (recording) "Stop recording" else "Record")
                }
            }

            if (builtInSounds.isNotEmpty()) {
                Text("Built-in sounds", style = MaterialTheme.typography.titleSmall)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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

            if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)

            sound?.let { s ->
                WaveformEditor(
                    samples = s.samples,
                    start = startLoc,
                    end = endLoc,
                    playhead = playhead,
                    chops = chops,
                    onLocatorChange = { which, frac ->
                        // Keep start before end.
                        when (which) {
                            Locator.START -> startLoc = min(frac, endLoc)
                            Locator.END -> endLoc = max(frac, startLoc)
                        }
                        NativeAudio.setSampleRange(startLoc, endLoc)
                    },
                    onSeek = { moveCue(it) },
                )
                Text(
                    "Start %.2f s   End %.2f s   (tap to set the playhead, drag a flag, pinch to zoom)"
                        .format(startLoc * s.seconds, endLoc * s.seconds),
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(
                    onClick = {
                        if (samplePlaying) {
                            NativeAudio.stopSample()
                            samplePlaying = false
                            playhead = cue
                        } else {
                            NativeAudio.playSample()
                            samplePlaying = true
                        }
                    },
                    enabled = !recording,
                ) { Text(if (samplePlaying) "Stop" else "Play") }

                // Stems: quick (signal processing: drums / bass / other) or AI (adds vocals).
                val mix = stems.firstOrNull()?.second ?: s
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = {
                            status = "Separating stems..."
                            scope.launch {
                                makeQuickStems(mix)
                                status = "Stems ready: tap one to hear it, analyse it, or chop it"
                            }
                        },
                        enabled = !recording && !separating,
                    ) { Text("Quick stems") }
                    Button(
                        onClick = {
                            scope.launch {
                                try {
                                    makeAiStems(mix)
                                    status = "AI stems ready: tap one to hear it, analyse it, or chop it"
                                } catch (e: Throwable) {
                                    status = "AI stems failed: ${e.message}"
                                }
                            }
                        },
                        enabled = !recording && !separating,
                    ) { Text("AI stems + vocals") }
                }
                if (separating) {
                    val what = aiStatus.ifEmpty { "Separating" }
                    Text("$what: ${(stemProgress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                }
                LaunchedEffect(separating, aiStatus) {
                    // The quick separator reports progress from C++; the AI path sets it directly.
                    while (separating && aiStatus.isEmpty()) {
                        delay(200)
                        stemProgress = NativeAudio.stemProgress()
                    }
                }
                if (stems.isNotEmpty()) {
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
                }

                // Drum kit: always from the Drums stem. Makes the stems first if needed (AI stems
                // when the model is on the phone, else quick stems), then cuts every hit, compares
                // them all and rebuilds one clean kick, snare, hi-hat, crash and tom.
                Text("Drum kit", style = MaterialTheme.typography.titleSmall)
                Button(
                    onClick = {
                        buildingKit = true
                        scope.launch {
                            try {
                                if (stems.none { it.first == "Drums" }) {
                                    if (AiStems.isModelReady(this@MainActivity)) {
                                        status = "Making AI stems first..."
                                        makeAiStems(mix)
                                    } else {
                                        status = "Making stems first..."
                                        makeQuickStems(mix)
                                    }
                                }
                                val drums = stems.firstOrNull { it.first == "Drums" }?.second
                                if (drums == null) {
                                    status = "Could not make the drums stem"
                                    return@launch
                                }
                                status = "Cutting and comparing every drum hit in ${drums.name}..."
                                val amount = chopAmount
                                val kit = withContext(Dispatchers.Default) {
                                    NativeAudio.buildDrumKit(drums.samples, drums.sampleRate, amount)
                                }
                                // The rebuilt drums become the drum machine's kit (pads 0..4).
                                for (i in DRUM_NAMES.indices) {
                                    val sound = kit[i] as FloatArray
                                    drumMachine.setSound(
                                        i,
                                        if (sound.isEmpty()) null else KitSound("${DRUM_NAMES[i]} (song)", sound, drums.sampleRate),
                                    )
                                }
                                val counts = (kit[DRUM_NAMES.size] as FloatArray).map { it.toInt() }
                                hitMarks = parseHitMarks(kit[DRUM_NAMES.size + 1] as IntArray)
                                hitSource = drums
                                drumHits = counts.take(DRUM_NAMES.size)
                                drumFound = counts.drop(DRUM_NAMES.size)
                                status = if (drumHits.all { it == 0 }) "No drum hits found in the drums stem" else
                                    "Drum kit ready, made from the drums stem only"
                            } catch (e: Throwable) {
                                status = "Drum kit failed: ${e.message}"
                            } finally {
                                buildingKit = false
                            }
                        }
                    },
                    enabled = !recording && !buildingKit && !separating,
                ) { Text(if (buildingKit) "Building drum kit..." else "Make drum kit (from Drums stem)") }
                if (drumHits.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        DRUM_NAMES.forEachIndexed { i, name -> DrumPad(name, drumHits[i], drumFound.getOrElse(i) { 0 }, i) }
                    }
                }
                val source = hitSource
                if (hitMarks.isNotEmpty() && source != null) {
                    HitGrid(hitMarks, source, library) { status = it }
                }

                // Analyse: chop between the locators and sort each chop by sound type.
                Text("Chop amount: ${(chopAmount * 100).toInt()}%", style = MaterialTheme.typography.titleSmall)
                Slider(value = chopAmount, onValueChange = { chopAmount = it })
                Button(
                    onClick = {
                        analysing = true
                        status = "Analysing..."
                        val from = startLoc
                        val to = endLoc
                        val amount = chopAmount
                        scope.launch {
                            val found = withContext(Dispatchers.Default) {
                                parseChops(NativeAudio.analyze(s.samples, s.sampleRate, amount, from, to))
                            }
                            if (sound === s) {
                                chops = found
                                status = "Found ${found.size} sounds"
                            }
                            analysing = false
                        }
                    },
                    enabled = !recording && !analysing,
                ) { Text(if (analysing) "Analysing..." else "Analyse") }

                // Found sounds, grouped by type. Tap one to hear it.
                SoundType.entries.forEach { type ->
                    val ofType = chops.filter { it.type == type }
                    if (ofType.isNotEmpty()) {
                        Text("${type.label} (${ofType.size})", color = type.color, style = MaterialTheme.typography.titleSmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ofType.forEachIndexed { i, chop ->
                                AssistChip(
                                    onClick = {
                                        startLoc = chop.start
                                        endLoc = chop.end
                                        NativeAudio.setSampleRange(startLoc, endLoc)
                                        moveCue(-1f)
                                        NativeAudio.playSample()
                                        samplePlaying = true
                                    },
                                    label = { Text(listOfNotNull("${i + 1}", chop.note).joinToString(" ")) },
                                )
                            }
                        }
                    }
                }
                if (chops.isNotEmpty()) {
                    OutlinedButton(onClick = {
                        startLoc = 0f
                        endLoc = 1f
                        NativeAudio.setSampleRange(startLoc, endLoc)
                    }) { Text("Reset locators") }
                }
            }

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
        val DRUM_NAMES = listOf("Kick", "Snare", "Hi-hat", "Crash", "Tom")

        /** Put your own sounds in app/src/main/assets/samples to ship them with the app. */
        const val BUILT_IN_DIR = "samples"
    }
}
