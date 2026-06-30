# Mobile STM Programmer

## Vision
Create an Android mobile STM32 programmer that connects directly to ST-LINK probes and programs STM32 targets over SWD without BOOT0 or UART bootloader dependency.

## Non-goals
- No UART bootloader backend in the first implementation.
- No iOS backend in the first implementation.
- No reverse-engineering-first workflow where official/open-source references exist.
- No reliance on desktop STM32CubeProgrammer binaries at runtime.

## Primary User Flow
1. User connects ST-LINK to Android phone via USB-C OTG.
2. User grants USB permission.
3. App detects ST-LINK generation/device.
4. App connects to STM32 target over SWD.
5. App erases/writes/verifies firmware.
6. App resets target.

## Technical Strategy
- Android USB Host transport.
- Platform-neutral core for programmer commands.
- ST-LINK backend first; CMSIS-DAP backend can be added later if needed.
- Open-source ST-LINK implementations may be used as protocol references after license review.
