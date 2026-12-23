# Mobile STM32 Programmer

An Android app (Kotlin) that programs **STM32** microcontrollers from a phone. An **ST-LINK** probe is
plugged directly into the phone over **USB OTG**; the app talks the ST-LINK USB protocol itself
(Android USB Host API) and drives the target over **SWD**. No PC, no BOOT0 jumper, no UART bootloader.

<p align="center">
  <img src="docs/images/app-ui-mockup.png" alt="App UI mockup" width="360">
  <br><sub>Main screen (static mockup rebuilt from <code>MainActivity.kt</code>; source: <a href="docs/mockup/app-ui.html">docs/mockup/app-ui.html</a>)</sub>
</p>

## How it works

```mermaid
flowchart LR
    A["Android phone<br/>app (Kotlin)"] -->|"USB Host API<br/>bulk endpoints"| B["USB OTG<br/>adapter"]
    B -->|USB| C["ST-LINK/V2 · V2-1 · V3<br/>VID 0x0483"]
    C -->|"SWD<br/>SWDIO · SWCLK · NRST · VREF · GND"| D["STM32 target<br/>Cortex-M"]
```

Connect sequence: find the ST-LINK by USB VID/PID → request USB permission → claim interface and open bulk
endpoints → `GET_VERSION` → leave DFU/mass-storage mode (`DFU_EXIT`) → check target voltage (stops at 0 mV) →
set SWD clock and try **connect-under-reset** at 100/50/25/5 kHz (NRST low → `ENTER_SWD` → NRST high) →
catch the reset vector and halt the core → read core ID, `DBGMCU_IDCODE` (also at `0x40015800` for
Cortex-M0 parts) and `SCB_CPUID` → match a flash profile and read the real flash size.

## Features

- **Firmware formats**: ELF32 (ARM, `PT_LOAD` segments), Intel HEX (record types 02/04), Motorola S-record
  (`.srec/.s19/.s28/.s37/.mot`), raw `.bin` with an editable base address.
- **Program + Verify**: computes an erase plan of the touched pages/sectors, asks for confirmation,
  erases, programs and verifies by read-back, with progress in the log.
- **Target tools**: device info, dump 256 B, read 4 KB window with CRC32, FLASH registers,
  reset / halt / run core.
- **Erase**: first page, full mass erase (with erased-state verification).
- **Option bytes / read protection** (F0/F1/F3): read RDP state, recover from RDP Level 1
  (mass erase + option-byte reprogram via an SRAM flash loader), set RDP L0 / L1, write a raw 16-byte
  option payload. **RDP Level 2 is blocked on purpose** (it is irreversible).
- **UI**: card-based screen (Connection, Target tools, Erasing & Programming, Danger zone), a live
  "Now:" status line, colour-coded log console, confirmations for every destructive action.

### ST-LINK commands used

| Area | Commands |
|---|---|
| Probe | `GET_VERSION`, `GET_CURRENT_MODE`, `DFU_EXIT`, `GET_TARGET_VOLTAGE` |
| SWD link | `SWD_SET_FREQ`, `DRIVE_NRST`, `ENTER_SWD`, `READ_IDCODES`, `RESETSYS` |
| Debug | `READDEBUGREG` / `WRITEDEBUGREG` (DHCSR halt/run, DEMCR reset-vector catch, DBGMCU), `WRITEREG` (R0–R3, PC) |
| Memory | `READMEM_32BIT` / `WRITEMEM_32BIT` (0x400-byte chunks), `GETLASTRWSTATUS` |

### Supported STM32 families

The device registry (`stlink-core/.../Stm32FlashProfile.kt`) recognises these device IDs. "Verified"
means tested on real hardware; the other paths are implemented and unit-tested but not yet confirmed on a chip.

| Family | Device IDs | Flash layout | Status |
|---|---|---|---|
| STM32F0 | 0x440, 0x442, 0x444, 0x445, 0x448 | 1 KB / 2 KB pages | **Verified** (F030/F05x: connect, RDP L1 recovery, mass erase) |
| STM32F1 | 0x410, 0x412, 0x414, 0x418, 0x420, 0x428, 0x430 | 1 KB / 2 KB pages | Implemented |
| STM32F3 | 0x422, 0x432, 0x438, 0x439, 0x446 | 2 KB pages | Implemented |
| STM32F4 | 0x413, 0x419, 0x423, 0x431, 0x433, 0x441, 0x458, 0x463 | sectors | Implemented |
| STM32F7 | 0x449, 0x451, 0x452 | sectors | Implemented |
| STM32L0 | 0x417, 0x425, 0x447, 0x457 | 128 B pages | Implemented |
| STM32L1 | 0x416, 0x427, 0x429, 0x436, 0x437 | 256 B pages | Implemented |
| STM32G0 | 0x456, 0x460, 0x466 | 2 KB pages | Implemented |
| STM32G4 | 0x468, 0x469, 0x479 | 2 KB pages | Implemented |

Recognised ST-LINK USB PIDs: `0x3744, 0x3748, 0x374B, 0x374E, 0x374F, 0x3752, 0x3753, 0x3754`
(plus anything in `0x3740–0x375F` from VID `0x0483`). Tested with an ST-LINK/V2 (`0x3748`).

## Wiring

| ST-LINK | STM32 target |
|---|---|
| SWDIO | SWDIO (PA13) |
| SWCLK | SWCLK (PA14) |
| GND | GND |
| VREF / 3V3 sense | target VDD (the app refuses to connect at 0 mV) |
| NRST | NRST (recommended: needed for connect-under-reset and RDP recovery) |

The phone needs USB OTG support; the ST-LINK is powered from the phone.

## Install

Download the APK from [Releases](https://github.com/Emirfs/mobile-stm32-programmer/releases) and open it on
the phone (Android 8.0 or newer; allow installs from your browser or file manager when asked). It is an early
pre-release: read [Status and roadmap](#status-and-roadmap) before you flash a board you care about.

## Build

Requirements: JDK 17 and the Android SDK (platform 35, build-tools 35). Point `local.properties`
(`sdk.dir=...`) at your SDK or set `ANDROID_HOME`. The Gradle wrapper (8.14) is included.

```powershell
# Windows
.\gradlew.bat :stlink-core:testDebugUnitTest :app:assembleDebug
```
```bash
# Linux / macOS
./gradlew :stlink-core:testDebugUnitTest :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. minSdk 26 (Android 8.0), targetSdk 35.
Install with `adb install -r app/build/outputs/apk/debug/app-debug.apk`, plug the ST-LINK in through an OTG
adapter and accept the USB permission prompt.

## Project layout

| Module | Contents |
|---|---|
| `app/` | Android app: USB discovery and permission (`StlinkUsbDiscovery.kt`), bulk-endpoint transport (`AndroidUsbStlinkTransport.kt`), UI and actions (`MainActivity.kt`) |
| `stlink-core/` | platform-neutral Kotlin: ST-LINK commands and client, STM32 device/flash registry, flash controller (erase/program/verify, option bytes), firmware parsers (ELF/HEX/SREC/BIN), erase planner, unit tests |
| `.specs/project/` | project intent, roadmap and state |

## Status and roadmap

Device-verified so far: probe detection, connect-under-reset, ID/flash detection, RDP Level 1 recovery and
mass erase on STM32F0. Pending hardware verification: program + verify on F0 and all non-F0 erase/program
paths, setting RDP L1 and custom option bytes. The goal is feature parity with the STM32CubeProgrammer CLI,
family by family, each verified on hardware before being called supported — see
[.specs/project/ROADMAP.md](.specs/project/ROADMAP.md). A UART bootloader backend and iOS are out of scope.

## Acknowledgements

ST-LINK protocol details and the STM32F0 SRAM flash-loader routine are based on the open-source
[stlink-org/stlink](https://github.com/stlink-org/stlink) project (BSD-3-Clause). STM32, ST-LINK and
STM32CubeProgrammer are trademarks of STMicroelectronics; this project is not affiliated with ST.

## License

[Apache License 2.0](LICENSE) © 2026 Emir Furkan Sarı
