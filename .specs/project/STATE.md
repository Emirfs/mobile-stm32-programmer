# State

## Decisions
- 2026-06-30: User chose direct ST-LINK phone connection over UART bootloader approach.
- 2026-06-30: Project starts as Android-first; UART backend explicitly excluded from initial scope.
- 2026-06-30: Open-source ST-LINK tooling can be used for reference/porting after license review.
- 2026-06-30: GitHub repository created at `https://github.com/Emirfs/mobileestmprogrammer`.
- 2026-07-01: Firmware programming MVP added: `.bin`/Intel HEX load, touched-page/sector erase, program, verify, readback CRC, option/RDP summary, separate RDP recover.
- 2026-07-01: F0/F1/F3 option-byte setting added: RDP L0/L1 presets plus raw 16-byte option payload dialog; RDP Level 2 intentionally blocked.
- 2026-07-01: Programmer hardening/UI polish added: Gradle wrapper, programming preflight erase plan, `.bin` base-address control, destructive program confirmation, progress logging, and scrollable phone layout.
- 2026-07-01: STM32CubeProgrammer CLI parity is now an explicit roadmap target; features must be implemented family-by-family and hardware-verified before being called supported.
- 2026-07-01: StLinkP compatibility is a clean-room behavior target based on public docs/listing only; current UI stays, no proprietary code/assets/decompilation.

## Blockers
- `adb` is not in PATH on this workstation.
- System `gradle` command is not in PATH, but cached Gradle 8.14 distribution builds the APK.

## Next Actions
- Device-test `Set RDP L1`, reconnect, verify Options show protected, then `Set RDP L0`/recover and verify mass erase behavior.
- Device-test raw `Set OB Hex` only with known-safe F0 payloads; never attempt RDP Level 2.
- Device-test `.bin` and `.hex` Program + Verify on verified F0 target.
- Device-test F4/F7/G0/G4/L0/L1 program/erase paths before calling those families supported.
