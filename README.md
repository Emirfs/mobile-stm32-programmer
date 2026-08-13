# Mobile STM32 Programmer

Android/Kotlin STM32 programmer using a directly connected ST-LINK probe over USB Host and SWD.

## Build

```powershell
.\gradlew.bat :stlink-core:testDebugUnitTest :app:assembleDebug
```

See `CONTEXT.md` for supported devices, verification status, and project map.
