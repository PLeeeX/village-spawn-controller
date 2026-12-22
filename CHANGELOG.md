# Changelog

All notable changes to **Village Spawn & Respawn Controller** (`spawnvillage`) are documented in this file.

## [1.0.0+mc26.x] - 2026-12-22
### Added
- Pre-chunk-load village spawn resolution for initial world spawn, first player join, and reset respawns (unset, bed destroyed/obstructed, respawn anchor destroyed/uncharged).
- Staged chunk search (`12 -> 16 -> 17..256` chunks) with single-pass spiral caching, MSPT timeout/candidate guards, and session-level abandoned village chunk caching.
- Abandoned (zombie) village exclusion at `ChunkStatus.STRUCTURE_STARTS`.
- Open-sky safe landing finder requiring solid ground, clear body air volume, and direct sky visibility.
- Temporary respawn persistence (`SavedData`) with village survival checks (structure + `>= 2` villagers + `>= 2` beds) and automatic re-search/overwrite on disappearance.
- Cross-dimension death respawn priority (valid Overworld respawn -> verified temporary respawn -> staged re-search).
- Versioned JSON config (`config/spawnvillage.json`, `configVersion: 4`) with validated `.bak` backup, atomic writes, and automatic migration.
- OP-only `/spawnvillage debug status` and `/spawnvillage config reload` commands with English fallback text (`translatableWithFallback`) and `en_us` / `ja_jp` translations.
- Automated `verifyLogic` verification suite and cross-version compatibility verified on Minecraft `26.3`, `26.4`, and `26.4.1` (`>=26.3 <27.0`).
