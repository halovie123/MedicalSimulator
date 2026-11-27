# MedicalSimulator — Android controller for the PPG simulator

Android app (Java 11, XML layouts, Groovy Gradle DSL; AGP 8.3.2, Gradle 8.6, JDK 17, minSdk 26, target/compile 34) that controls and displays the Raspberry Pi PPG simulator over BLE (Nordic Android BLE Library 2.7.2). Source lives on branch `test-module`; `main` holds only docs. README.md (Vietnamese) is the reference for parameters, BLE protocol and CSV format.

## Build
- `./gradlew assembleDebug` — there are no unit or instrumented tests yet; BLE behaviour can only be confirmed on a real Android device with the Pi running.

## Constraints
- The BLE protocol (service/characteristic UUIDs, command/status JSON keys, `origin`, `seq`, `pb` values) is shared with the Pi server in `PPG_simulator_raspi`; change both sides together and keep README in sync.
- Slider changes send only changed fields plus `origin`; Run/Record/Playback go as separate commands. Don't merge them into full-state writes (overwrites Pi state).
- CSV header in `PpgRecorder` is a file format other tools read; treat changes as breaking.
- Output is a simulated signal for testing/teaching; never label it or UI values as clinically validated or diagnostic.
