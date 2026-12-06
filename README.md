# Frequncer

Android sample-chopping sequencer. Kotlin + Jetpack Compose UI, C++ audio engine on [Oboe](https://github.com/google/oboe).

## Status
Load sounds (file, built-in, mic), waveform with locators/zoom, stem separation (drums/bass/other), and Analyse: chop and sort into kick/snare/hihat/sub/bass/keys/pad/drone.

## Build
Open the folder in Android Studio (needs NDK and CMake from SDK Manager > SDK Tools) and press Run.

## Tests
C++ DSP unit test (desktop):

```
for t in sine_oscillator sample_player; do g++ -std=c++17 -pthread -I app/src/main/cpp app/src/test/cpp/${t}_test.cpp -o $t && ./$t; done
g++ -std=c++17 -O2 -I app/src/main/cpp app/src/test/cpp/analyzer_test.cpp app/src/main/cpp/Analyzer.cpp -o analyzer_test && ./analyzer_test
g++ -std=c++17 -O2 -I app/src/main/cpp app/src/test/cpp/stem_separator_test.cpp app/src/main/cpp/StemSeparator.cpp -o stem_test && ./stem_test
g++ -std=c++17 -O2 -I app/src/main/cpp app/src/test/cpp/drum_kit_test.cpp app/src/main/cpp/DrumKit.cpp app/src/main/cpp/Analyzer.cpp -o drum_kit_test && ./drum_kit_test
g++ -std=c++17 -O2 -I app/src/main/cpp app/src/test/cpp/drum_machine_test.cpp app/src/main/cpp/DrumExport.cpp -o drum_machine_test && ./drum_machine_test
g++ -std=c++17 -O2 -pthread -I app/src/main/cpp app/src/test/cpp/master_fx_test.cpp -o master_fx_test && ./master_fx_test
```
