# State

## Decisions
- 2026-06-30: User chose direct ST-LINK phone connection over UART bootloader approach.
- 2026-06-30: Project starts as Android-first; UART backend explicitly excluded from initial scope.
- 2026-06-30: Open-source ST-LINK tooling can be used for reference/porting after license review.

## Blockers
- Android SDK/adb not found in PATH on this workstation.
- Gradle command not found; project currently has Gradle files but no generated wrapper.

## Next Actions
- Install/open with Android Studio or add Gradle wrapper.
- Decide whether ST-LINK backend uses Android-native Kotlin implementation or NDK port of `stlink-org/stlink`.
- Verify target hardware wiring: SWDIO, SWCLK, GND, VREF, NRST.
