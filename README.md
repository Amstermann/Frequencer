# Frequncer

Android sample-chopping sequencer. Kotlin + Jetpack Compose UI, C++ audio engine on [Oboe](https://github.com/google/oboe).

## Status
Step 1 of 9: app skeleton with a low-latency test tone.

## Build
Open the folder in Android Studio (needs NDK and CMake from SDK Manager > SDK Tools) and press Run.

## Tests
C++ DSP unit test (desktop):

```
g++ -std=c++17 -I app/src/main/cpp app/src/test/cpp/sine_oscillator_test.cpp -o osc_test && ./osc_test
```
