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
- `app/` — Android application shell, USB ST-LINK discovery, USB permission/open flow, bulk endpoint transport, GET_VERSION, GET_CURRENT_MODE, DFU_EXIT, GET_TARGET_VOLTAGE, SWD speed sweep, optional NRST low/high, ENTER_SWD, READ_IDCODES, DBGMCU_IDCODE, SCB_CPUID, flash-profile match + flash-size read. UI now has status panel + action buttons: Scan/Connect/Clear Log, Info, Dump 256B, Read 4KB, Options, FLASH Regs, RDP Recover, Reset, Halt, Run, Load .hex/.bin, Program + Verify, Erase Page 0 (!), Mass Erase / RDP Recover (!), Set RDP L0 (!), Set RDP L1 (!), Set OB Hex (!). Worker actions serialized via `busy` flag.
- `stlink-core/` — platform-neutral programmer abstractions, ST-LINK USB command constants, V2 GET_VERSION parser, current-mode reader, DFU exit command, target-voltage reader, SWD speed setter, NRST drive command, SWD enter command, RESETSYS, DHCSR force halt/run, DEMCR reset-vector-catch, DBGMCU low-power debug enable, core-ID parser, READDEBUGREG/WRITEDEBUGREG, STM32 debug ID parser, STM32 flash profile registry (`Stm32FlashProfile.kt`, deviceId -> family/flash-base/flash-size-reg/page-size), `TargetFlashInfo` (live flash-size), chunked `readMemory32`/`writeMemory32` (0x400 chunks), `FirmwareImage` .bin/.hex parser, `FOptionBytes` raw option payload parser/builder, `FlashOptionSummary` RDP classifier, and `Stm32FlashController` page/sector erase + program/verify/read + F0/F1/F3 option-byte programming helpers.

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
- 2026-06-30 device test: `readMemory32` returned valid F0 vector table at 0x08000000 (SP=0x20008000, reset=0x08002C5D). Target is deviceId `0x442` STM32F030xC, 256KB flash, 128 x 2048B pages.
- 2026-06-30 added `writeDebug32` (WRITEDEBUGREG 0x35) + `Stm32FlashController`: F0/F1/F3 unlock/lock/page erase/mass erase/read SR/CR/OBR; L0/L1 unlock/lock/page erase/page-loop mass erase/read SR/PECR/OBR. UI actions verify erase read-back == 0xFF. Erase not yet verified on device.
- 2026-06-30 added recovery/reset build: connect path now enters SWD under NRST, primes DEMCR reset-vector-catch + DHCSR halt before releasing NRST, then force-halts core. Added RESETSYS, Halt Core, Run Core, DBGMCU low-power debug bits, FLASH RDP status read, and Mass Erase / RDP Recover button. Build OK and `MobileStmProgrammer-debug.apk` copied. Next: verify on L-series + RDP Level-1 device, then flash PROGRAM via SRAM flashloader and .bin/.hex file load.
- 2026-06-30 device log after Mass Erase on F0 showed verify `NOT erased: 80 00 ...`, so mass erase sequence now mirrors stlink-org behavior more closely: clear F0 SR sticky flags before erase, clear CR.PG before setting MER, read-modify-write CR, clear MER after completion, log FLASH regs after erase, reset target, then verify read-back. Build OK and APK recopied. Needs retest on same F0 target.
- 2026-06-30 retest showed F0 `OBR=0xFFFFFF02 rdp=true` after MER, so RDP Level-1 needs option-byte transition, not plain MER. Added F0/F1/F3 RDP Level-1 recovery: unlock option bytes, erase option bytes, program RDP Level 0 halfword `0x55AA` while preserving/defaulting USER halfword, then set `OBL_LAUNCH`. `Mass Erase / RDP Recover` now runs this automatically when RDP remains active after MER and asks for reconnect. Build OK and APK recopied. Needs device retest.
- 2026-06-30 retest showed option-byte RDP program via `WRITEDEBUGREG_0x1FFFF800` fails with ST-LINK status `0x19`, leaving `CR=0x290` (OPTWRE+OPTPG+LOCK). Added `StlinkProbeClient.writeMemory32` (WRITEMEM_32BIT 0x08 + GETLASTRWSTATUS 0x3B), changed RDP option byte programming to use WRITEMEM_32BIT, and added cleanup for F option-operation CR bits on retry/failure. Build OK and APK recopied. Needs device retest.
- 2026-06-30 user pointed to stlink-org; upstream `option_bytes.c` shows F0 option bytes require full option-area write via SRAM flashloader because option memory is halfword-writable. Added minimal F0 SRAM flashloader path from stlink-org loader bytes: write loader+16B option buffer to SRAM, set R0/R1/R2/R3/PC through ST-LINK WRITEREG, run core with DHCSR MASKINTS, wait for BKPT halt, verify R2==0, then OBL_LAUNCH. RDP recovery now uses loader instead of direct WRITEMEM32 to 0x1FFFF800. Build OK and APK recopied. Needs device retest.
- 2026-06-30 device retest succeeded on STM32F05x/F030x8 deviceId `0x440`: RDP recovery via SRAM flashloader logged `RDP Level 0 option-byte reload requested`, reconnect showed `OBR=0xFFFFFF00 rdp=false`, subsequent mass erase verified `ERASED (all 0xFF)`. Connect-under-reset/halt path still stable at 100 kHz. RDP Level-1 recovery + F0 mass erase verified on device.
- 2026-06-30 expanded erase controller toward all registry families: F4/F7 sector mass/page-0 erase via 0x40023C00 FLASH CR/SR; G0/G4 page/mass erase via 0x40022000 FLASH CR/SR; F0/F1/F3 and L0/L1 retained. UI improved for readability: sections (Connection/Target/Danger zone/Event log), shorter button labels, timestamped color-coded log levels (INFO/OK/WARN/ERR), auto-scroll. Build OK and APK recopied. New F4/F7/G0/G4 erase paths compile but are not yet device-verified.
- 2026-07-01 added firmware programming MVP: Android file picker loads `.bin` at flash base or absolute-address Intel HEX (type 02/04 supported, checksum/overlap validated); UI can program touched pages/sectors and verify read-back, read 4KB with CRC32, read option/RDP summary, and run separate RDP recover. `Stm32FlashController.program` erases touched pages/sectors, programs via F0/F1/F3 SRAM halfword loader and register-driven F4/F7/G0/G4/L0/L1 paths, then verifies. Added stlink-core unit tests for FirmwareImage parsing/fit validation. `:stlink-core:testDebugUnitTest :app:assembleDebug` passed; `MobileStmProgrammer-debug.apk` recopied. Device verification for firmware programming and non-F0 program paths still pending.
- 2026-07-01 added F0/F1/F3 option byte setting controls: `Set RDP L0`, `Set RDP L1`, and raw 16-byte `Set OB Hex` dialog for option bytes at `0x1FFFF800`. RDP Level 2 (`0xCC`) is intentionally blocked. Raw option writes erase/program the 16-byte option area via SRAM halfword loader and request `OBL_LAUNCH`; user must reconnect after reload. Added `FOptionBytesTest` unit coverage. `:stlink-core:testDebugUnitTest :app:assembleDebug` passed; `MobileStmProgrammer-debug.apk` recopied. Device verification for setting RDP L1 and custom option bytes still pending.
