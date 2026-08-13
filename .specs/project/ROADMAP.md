# Roadmap

## Milestone 1 — Android ST-LINK USB Discovery
- Detect ST-LINK USB devices by STMicroelectronics VID.
- Request Android USB permission.
- Open USB connection and identify interfaces/endpoints.
- Show probe connection state in the app.

## Milestone 2 — ST-LINK Transport Layer
- Implement raw USB command transfer abstraction.
- Add ST-LINK command framing based on selected protocol reference.
- Query probe version/serial if supported.

## Milestone 3 — SWD Target Connection
- Enter SWD debug mode through ST-LINK.
- Read target voltage/status where supported.
- Read STM32 debug ID / core ID.
- Support connect-under-reset when NRST is wired.

## Milestone 4 — Flash Programming MVP
- Parse `.bin` firmware.
- Mass erase supported target families.
- Program internal flash.
- Read-back verify.
- Reset/run target.

## Milestone 5 — Device Database
- Add STM32 target profiles: flash base, size, erase model, programming granularity.
- Start with a small supported family set.

## Milestone 6 — Hardened Programmer
- Intel HEX parser.
- Option byte read/write for supported profiles.
- Error classification and recovery.
- USB disconnect/reconnect handling.

## Milestone 7 — STM32CubeProgrammer CLI Parity
- Treat STM32CubeProgrammer CLI as the feature target, not only as visual inspiration.
- Firmware inputs: `.elf`, `.hex`, Motorola S-record (`.srec/.s19/.s28/.s37/.mot`), `.bin`; preserve file-defined addresses for ELF/HEX/SREC and explicit base address for BIN.
- Connection modes: normal SWD, connect-under-reset, frequency selection, reset/halt/run, target-voltage checks.
- Memory operations: read arbitrary address/length, write flash ranges, verify, CRC/checksum, dump/export.
- Erase operations: page/sector erase, full-chip mass erase, family-specific erase models.
- Option bytes/security: read, preset safe changes, raw expert mode, block irreversible RDP Level 2 unless explicitly designed.
- Device coverage: expand flash/option implementations family by family with hardware verification before marking supported.
- UX: expose commands as grouped mobile panels with live operation state and destructive confirmations.

## Milestone 8 — StLinkP-Compatible Programmer Logic
- Keep current app UI; use StLinkP public docs/listing only as behavior reference.
- Match the field-programming flow: phone USB-OTG -> ST-LINK -> target identify -> choose firmware -> erase/program/verify -> log progress.
- Supported file formats target: Intel HEX, Motorola S-record, raw binary; ELF remains extra for STM32CubeProgrammer-style workflows.
- Supported family target follows public StLinkP checked list first: F0/F1/F3/F4/F7/L0/L1/G0/G4, then add F2/L4 only after flash algorithm work and hardware verification.
- Clean-room rule: never decompile, clone proprietary code, or copy protected UI/assets; reproduce public behavior with own implementation.
