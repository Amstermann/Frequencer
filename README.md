# Frequncer

Android sample-chopping sequencer. Kotlin + Jetpack Compose UI, C++ audio engine on [Oboe](https://github.com/google/oboe).

## Status
Step 2 of 9: load sounds (file picker, built-in, mic recording), waveform, playback.

## Build
Open the folder in Android Studio (needs NDK and CMake from SDK Manager > SDK Tools) and press Run.

## Tests
C++ DSP unit test (desktop):

```
for t in sine_oscillator sample_player; do g++ -std=c++17 -pthread -I app/src/main/cpp app/src/test/cpp/${t}_test.cpp -o $t && ./$t; done
```
