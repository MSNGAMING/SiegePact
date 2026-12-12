# SiegePact

Mutual opt-in raiding and Folia-safe siege claims for Paper, Purpur, and Folia SMPs.

Built natively for **Paper API 26.3** (`folia-supported: true`) and **Java 25**, SiegePact lets peaceful builders and competitive raiders coexist on the same survival multiplayer server without chest GUIs or NMS.

## Features

- **Mutual Consent Raid Engine**: Players start in `PEACEFUL` mode (claims are protected from grief, theft, fire spread, and mob griefing). Opting into `RAIDER` mode (`/raid enable`) starts a configurable warmup, grants bonus claim chunks, and enables mutual raiding between opted-in Raiders.
- **Persisted Siege Locks**: Breaching a Raider's claim activates a timed Siege Lock (persisted in SQLite across restarts) for both attacker and defender, blocking `/raid disable`, displaying live ActionBar countdowns, and suspending offline protection until the siege expires.
- **Offline Raid Protection**: Raiders who log out peacefully receive offline claim protection after a configurable grace period, unless they are under an active Siege Lock.
- **Folia-Safe Spatial Protection**:
  - O(1) lock-free spatial claim lookups using packed 64-bit chunk coordinates (`ChunkKey`) and 256-stripe locking for mutations.
  - Strictly uses Paper/Folia `EntityScheduler`, `GlobalRegionScheduler`, and `AsyncScheduler` — zero cross-region chunk/entity access.
  - PDC-attributed explosives (TNT, End Crystals, TNT Minecarts, Beds/Respawn Anchors) and cross-border guards for pistons, fluids, dispensers, Hopper Minecarts, portals, and tree growth.
- **Cross-Play Dashboards (Zero Chest GUIs)**:
  - **Java Edition**: Native Paper 26.3 `Dialog` UI for `/raid` and `/claim info`.
  - **Bedrock Edition**: Soft-hooked Floodgate Cumulus `SimpleForm` UI.
- **Particle Border Visualizer**: `/claim visualize` renders client-only `Particle.DUST` borders around nearby chunks, color-coded for your claims, Peaceful claims, Raider claims, and active Sieges.
- **SQLite WAL Persistence**: HikariCP + SQLite (`WAL` mode, `foreign_keys=ON`) with a single-draining FIFO async write queue to prevent `SQLITE_BUSY` contention.
- **Optional Integrations**:
  - **PlaceholderAPI**: `%siegepact_mode%`, `%siegepact_under_siege%`, `%siegepact_siege_remaining%`, `%siegepact_claims_used%`, `%siegepact_claims_max%`.
  - **Discord Webhooks**: Async embed notifications for Raider opt-ins and Siege Lock activations.

## Commands & Permissions

| Command | Description | Permission |
| --- | --- | --- |
| `/claim` (alias `/claims`) | Claim the current chunk | `siegepact.use` (default: `true`) |
| `/claim info` | Open the Claim Info dashboard | `siegepact.use` |
| `/claim unclaim` / `unclaimall` | Release current or all owned chunks | `siegepact.use` |
| `/claim list` | List owned claimed chunks | `siegepact.use` |
| `/claim visualize` | Toggle particle claim borders | `siegepact.use` |
| `/claim trust <player> [member\|manager]` | Trust a player in the current chunk | `siegepact.use` |
| `/claim untrust <player>` | Remove a player's trust in the current chunk | `siegepact.use` |
| `/raid` (alias `/siegepact`) | Open the Raid Status dashboard | `siegepact.use` |
| `/raid enable` / `disable` | Opt into or out of Raider mode | `siegepact.use` |
| `/raid status` | View stance, claims, warmup, and siege timers | `siegepact.use` |
| `/siege admin inspect` | Inspect ownership, mode, and trust of current chunk | `siegepact.admin` (default: `op`) |
| `/siege admin forcepeaceful <player>` | Force a player into Peaceful mode and clear Siege Lock | `siegepact.admin` |
| `/siege admin clearcooldown <player>` | Clear Raider opt-out cooldown and Siege Lock | `siegepact.admin` |
| `/siege admin unclaim` | Forcefully unclaim the current chunk | `siegepact.admin` |
| `/siege admin reload` | Reload `config.yml` | `siegepact.admin` |

> **Per-player claim caps** can be raised above `claims.base-max-chunks` using `siegepact.chunks.<amount>`.

## Building

Requires **Java 25** and **Maven**:

```bash
mvn clean package
```

The shaded plugin JAR will be output to `target/SiegePact-1.0.0.jar`.
