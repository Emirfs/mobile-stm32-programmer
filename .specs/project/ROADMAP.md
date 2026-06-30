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
