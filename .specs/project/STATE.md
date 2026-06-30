# State

## Decisions
- 2026-06-30: User chose direct ST-LINK phone connection over UART bootloader approach.
- 2026-06-30: Project starts as Android-first; UART backend explicitly excluded from initial scope.
- 2026-06-30: Open-source ST-LINK tooling can be used for reference/porting after license review.
- 2026-06-30: GitHub repository created at `https://github.com/Emirfs/mobileestmprogrammer`.

## Blockers
- `adb` is not in PATH on this workstation.
- System `gradle` command is not in PATH, but cached Gradle 8.14 distribution builds the APK.

## Next Actions
- Add Gradle wrapper to avoid relying on cached Gradle path.
- Use DBGMCU device ID to load first STM32 flash profile.
- Implement read/write memory primitives and flash-size detection.
