# MeloPair Multi-Agent Contract (`MeloPairAndroid`)

## Project Identity
- **App:** MeloPair cross-platform music app (Android client: Kotlin, Jetpack Compose, Media3 ExoPlayer v4.3.0).
- **Terminology:** Always use **"Melo Rooms"** — never "Echo Rooms".
- **Shared Task Board:** `D:\melopair-cloudflare\MULTI_AGENT_PLAN.md` (each agent may only edit its own queue section).

## Strict Ownership Boundaries (No File Collisions)
- **Antigravity (`main` branch / `D:\MeloPairAndroid`):** UI/UX, Jetpack Compose screens, Electron renderer styling/glassmorphism, browser/UI verification.
- **Claude Code (`feat/claude-part` worktree at `D:\worktrees\MeloPairAndroid-claude`):** Cloudflare Workers/Durable Objects state sync, Media3 ExoPlayer & Web Audio playback engines, complex debugging, running `npx tsc --noEmit`, `./gradlew compileDebugKotlin`, and `node --check`.
- **Codex (`feat/codex-part` worktree at `D:\worktrees\MeloPairAndroid-codex`):** Unit tests, D1 schema/migration helpers, LRCLIB/InnerTube parsers, isolated utility modules, and secondary parity ports.

## Verification Gate
Every agent **must** run this repo's syntax/build check before marking any subtask `[x]` in `D:\melopair-cloudflare\MULTI_AGENT_PLAN.md`:
- `./gradlew compileDebugKotlin` (or `.\gradlew.bat compileDebugKotlin` on Windows)
