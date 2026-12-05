package com.frequncer.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {

    // UI state lives here so it survives the engine being stopped in the background.
    private var engineReady by mutableStateOf(true)
    private var playing by mutableStateOf(false)
    private var frequency by mutableFloatStateOf(440f)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    TestToneScreen(
                        engineReady = engineReady,
                        playing = playing,
                        frequency = frequency,
                        onTogglePlay = {
                            playing = !playing
                            NativeAudio.setToneOn(playing)
                        },
                        onFrequencyChange = {
                            frequency = it
                            NativeAudio.setFrequency(it)
                        },
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        engineReady = NativeAudio.start()
        NativeAudio.setFrequency(frequency)
        NativeAudio.setToneOn(playing)
    }

    override fun onStop() {
        // Release the audio device when the app is not visible.
        NativeAudio.stop()
        super.onStop()
    }
}

@Composable
private fun TestToneScreen(
    engineReady: Boolean,
    playing: Boolean,
    frequency: Float,
    onTogglePlay: () -> Unit,
    onFrequencyChange: (Float) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Frequncer", style = MaterialTheme.typography.headlineMedium)
        Text("Step 1: audio engine test tone")

        Button(onClick = onTogglePlay) {
            Text(if (playing) "Stop tone" else "Play tone")
        }

        Text("${frequency.toInt()} Hz")
        Slider(
            value = frequency,
            onValueChange = onFrequencyChange,
            valueRange = 55f..1760f,
        )

        if (!engineReady) {
            Text("Audio engine failed to start", color = MaterialTheme.colorScheme.error)
        }
    }
}
