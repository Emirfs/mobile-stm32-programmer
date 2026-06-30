# mobileestmprogrammer Context

## Goal
Android-first mobile STM32 programmer using a directly connected ST-LINK probe over USB Host. UART bootloader path is intentionally out of scope for this project.

## Current Decision
- Primary transport: Android USB Host -> ST-LINK -> SWD -> STM32 target.
- Initial implementation strategy: build clean Android/Kotlin project; port or adapt open-source ST-LINK protocol knowledge later, likely from `stlink-org/stlink` after license review.
- Do not depend on BOOT0. SWD connection is the recovery/programming path.
- iOS is out of scope until Android/ST-LINK backend proves viable.

## Local Environment Observed
- Java installed: 17.0.12.
- Git installed: 2.53.0.windows.1.
- System `gradle` command not installed, but cached Gradle 8.14 distribution works from `%USERPROFILE%\\.gradle\\wrapper\\dists`.
- Android SDK exists at `C:\\Users\\Emir Furkan\\AppData\\Local\\Android\\Sdk`.
- `adb` is not in PATH.

## Project Layout
- `.specs/project/` — project intent, roadmap, persistent state.
- `app/` — Android application shell, USB ST-LINK discovery, USB permission/open flow, bulk endpoint transport, GET_VERSION, GET_CURRENT_MODE, DFU_EXIT, GET_TARGET_VOLTAGE, SWD speed sweep, optional NRST low/high, ENTER_SWD, READ_IDCODES, DBGMCU_IDCODE, SCB_CPUID, flash-profile match + flash-size read. UI now has a status panel + action buttons (Scan/Connect/Clear Log + Read Flash Info/Dump 256B); action buttons enable only after a target is identified; worker actions serialized via `busy` flag.
- `stlink-core/` — platform-neutral programmer abstractions, ST-LINK USB command constants, V2 GET_VERSION parser, current-mode reader, DFU exit command, target-voltage reader, SWD speed setter, NRST drive command, SWD enter command, core-ID parser, READDEBUGREG, STM32 debug ID parser, STM32 flash profile registry (`Stm32FlashProfile.kt`, deviceId -> family/flash-base/flash-size-reg/page-size), `TargetFlashInfo` (live flash-size), `readFlashSizeKb`/`readTargetFlashInfo`, and chunked `readMemory32` (READMEM_32BIT, 0x400 chunk).

## Verification Status
- Debug APK builds successfully with `:app:assembleDebug`.
- Current output APK: `MobileStmProgrammer-debug.apk`.
- First device test observed ST-LINK PID `0x3748`, USB permission granted, interface claimed, bulk OUT endpoint 2 and bulk IN endpoint 1 opened, GET_VERSION returned `ST-LINK/V2 JTAG=45 SWIM=7`.
- 2026-06-30 device test showed current ST-LINK mode `DFU(0x00)` before SWD entry; app now sends `DFU_EXIT` before `ENTER_SWD`.
- 2026-06-30 device test showed `ENTER_SWD status 0x09` after mode `MASS`; app now reads target voltage first and stops if ST-LINK sees 0 mV target/VREF.
- 2026-06-30 device test showed target voltage `3219mV`, then `ENTER_SWD status 0x09`; app now sets SWD clock to 100 kHz before `ENTER_SWD`.
- 2026-06-30 app now tries connect-under-reset style sequence across SWD speeds 100/50/25/5 kHz: drive NRST low, enter SWD, drive NRST high, then read core ID.
- 2026-06-30 device test succeeded: ENTER_SWD OK at 100 kHz and READ_IDCODES returned core ID `0x0BB11477`; app now reads DBGMCU_IDCODE and SCB_CPUID.
- 2026-06-30 device test showed CPUID `0x410CC200` and DBGMCU at `0xE0042000` returned zero; app now probes alternate DBGMCU_IDCODE address `0x40015800` for Cortex-M0/F0-style targets.
- 2026-06-30 device test selected DBGMCU at `0x40015800` deviceId `0x440` (STM32F05x/F030x8, Cortex-M0); app now resolves a `Stm32FlashProfile` from the selected DBGMCU device ID and logs `STM32_FLASH_PROFILE matched/unknown`. Registry covers F0/F1/F3/F4/F7/L0/L1/G0/G4 device IDs.
- 2026-06-30 added flash-size read (`STM32_FLASH_INFO`) + chunked `readMemory32`; UI reworked with status panel and action buttons. Identify flow stores client/version/debugId/flashInfo and enables actions. Not yet verified on device. Next: flash erase + write (target FLASH peripheral unlock/erase/program), then .bin/.hex file load.
