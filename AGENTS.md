# AGENTS.md

<!-- ghd:core:start -->
Work on a task branch. Use Conventional Commits. Never force-push, merge, or commit secrets, `local.properties`, APKs, and build outputs. Read `CONTEXT.md` before editing.
<!-- ghd:core:end -->

## This repository

- App: `app/`
- Platform-neutral programmer core: `stlink-core/`
- Verify: `.\gradlew.bat :stlink-core:testDebugUnitTest :app:assembleDebug`
