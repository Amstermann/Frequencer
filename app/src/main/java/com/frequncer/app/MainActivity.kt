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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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

    // Analysis results for the loaded sound, and the "chop amount" (0..1).
    private var chops by mutableStateOf<List<Chop>>(emptyList())
    private var chopAmount by mutableFloatStateOf(0.5f)
    private var analysing by mutableStateOf(false)

    // Stems of the original sound: index 0 is the full mix, then drums, bass, other.
    private var stems by mutableStateOf<List<Sound>>(emptyList())
    private var separating by mutableStateOf(false)
    private var stemProgress by mutableFloatStateOf(0f)

    private val builtInSounds: List<String> by lazy {
        assets.list(BUILT_IN_DIR).orEmpty().filterNot { it.endsWith(".txt") }.sorted()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) { Screen() }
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
        NativeAudio.stop()
        super.onStop()
    }

    /** keepStems: switching between stems of the same sound keeps the stem list. */
    private fun useSound(s: Sound, keepStems: Boolean = false) {
        if (!keepStems) stems = emptyList()
        NativeAudio.stopSample()
        NativeAudio.loadSample(s.samples, s.sampleRate)
        startLoc = 0f
        endLoc = 1f
        playhead = -1f
        chops = emptyList()
        NativeAudio.setSampleRange(startLoc, endLoc)
        sound = s
        status = "Loaded ${s.name} (%.1f s, %d Hz)".format(s.seconds, s.sampleRate)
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
                    playhead = -1f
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
                )
                Text(
                    "Start %.2f s   End %.2f s   (pinch to zoom, drag a flag to move it)"
                        .format(startLoc * s.seconds, endLoc * s.seconds),
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(
                    onClick = {
                        if (samplePlaying) {
                            NativeAudio.stopSample()
                            samplePlaying = false
                            playhead = -1f
                        } else {
                            NativeAudio.playSample()
                            samplePlaying = true
                        }
                    },
                    enabled = !recording,
                ) { Text(if (samplePlaying) "Stop" else "Play") }

                // Stems: split the sound into drums / bass / other, then pick one to work on.
                if (stems.isEmpty()) {
                    Button(
                        onClick = {
                            separating = true
                            stemProgress = 0f
                            status = "Separating stems..."
                            scope.launch {
                                val parts = withContext(Dispatchers.Default) {
                                    NativeAudio.separateStems(s.samples, s.sampleRate)
                                }
                                if (sound === s) {
                                    stems = listOf(
                                        s,
                                        Sound("${s.name} - Drums", parts[0], s.sampleRate),
                                        Sound("${s.name} - Bass", parts[1], s.sampleRate),
                                        Sound("${s.name} - Other", parts[2], s.sampleRate),
                                    )
                                    status = "Stems ready: tap one to hear it, analyse it, or chop it"
                                }
                                separating = false
                            }
                        },
                        enabled = !recording && !separating,
                    ) {
                        Text(if (separating) "Separating ${(stemProgress * 100).toInt()}%" else "Separate stems")
                    }
                    LaunchedEffect(separating) {
                        while (separating) {
                            delay(200)
                            stemProgress = NativeAudio.stemProgress()
                        }
                    }
                } else {
                    Text("Stems", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Full mix", "Drums", "Bass", "Other").forEachIndexed { i, label ->
                            FilterChip(
                                selected = sound === stems[i],
                                onClick = {
                                    if (samplePlaying) {
                                        NativeAudio.stopSample()
                                        samplePlaying = false
                                    }
                                    useSound(stems[i], keepStems = true)
                                },
                                label = { Text(label) },
                            )
                        }
                    }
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

    companion object {
        /** Put your own sounds in app/src/main/assets/samples to ship them with the app. */
        const val BUILT_IN_DIR = "samples"
    }
}
