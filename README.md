# Village Spawn & Respawn Controller (`spawnvillage`)

> **日本語の解説・使い方ドキュメント**: [README.ja.md](README.ja.md)

A server-authoritative Fabric mod for **Minecraft 26.x** (Java 25) that resolves living villages **before full chunk loading** for initial world spawn and reset respawns—eliminating post-spawn warps, avoiding abandoned (zombie) villages, and guaranteeing open-sky safe landing coordinates.

## Key Features
- **Pre-Chunk-Load Spawn Resolution**: Resolves village coordinates during world spawn determination and player respawn rather than teleporting after spawning.
- **Staged Chunk Search (`12 -> 16 -> 17..256` chunks)**: Expands smoothly in stages with MSPT time/candidate guards and an in-memory session cache for abandoned chunks.
- **Abandoned Village Exclusion**: Filters out zombie/abandoned villages at `ChunkStatus.STRUCTURE_STARTS`.
- **Open-Sky Safe Landing**: Requires solid ground, clear air volume, and direct sky visibility (no roofs or cave ceilings), with configurable fallback.
- **Temporary Respawn & Survival Verification**: Persists per-player temporary village respawn points (`RECORD_TEMPORARY` default or `ALWAYS_RESEARCH`), verifying structure presence, `>= 2` villagers, and `>= 2` beds before reusing—re-searching and overwriting automatically if the village no longer survives.
- **Cross-Dimension Death Priority**: Prefers a valid Overworld respawn point, falls back to the verified temporary village respawn, and re-searches if missing.
- **Server-Side Ready**: Works cleanly on dedicated servers even with vanilla clients (all command responses include English fallbacks alongside full `en_us` / `ja_jp` translations).

## Requirements
- **Minecraft**: `26.1` – `26.x` (`>=26.1 <27.0`; verified on `26.3` and built with `26.4.1`)
- **Mod Loader**: Fabric Loader `>=0.18.4`
- **Dependencies**: Fabric API
- **Java**: Java 25+

## Commands (OP / Gamemaster Required)
- `/spawnvillage debug status` — Displays active config, last death coordinates/dimension, reset reason, search origin, reached radius, stop reason, survival check counts, landing safety, and config health.
- `/spawnvillage config reload` — Validates and reloads `config/spawnvillage.json` (preserving previous valid config and `.bak` backup on invalid input).

## Configuration
Generated automatically at `config/spawnvillage.json` (with validated backup `config/spawnvillage.json.bak` and automatic schema migration up to `configVersion: 4`).

## Building & Verification
```bash
./gradlew clean build
```
Runs compilation, `verifyLogic` (staged search, abandoned exclusion, landing safety, config migration, Brigadier command & permission tests), and builds `build/libs/spawnvillage-<version>+mc26.x.jar`.

## AI Assistance Disclosure
This mod was designed, specified, reviewed, and tested by **yatztaki** with coding, documentation, and icon generation assistance from AI tools. All gameplay requirements, edge cases, MC 26.3 cross-version bytecode audits, and in-game verification were directed and validated by the author.

## License
MIT License — see [LICENSE](LICENSE).
