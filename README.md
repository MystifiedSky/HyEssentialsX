# HyEssentialsX

HyEssentialsX is a modern essentials core for Hytale servers. It bundles the day-to-day systems server owners usually need across multiple plugins: economy, shops, auction house, moderation, teleportation, kits, stats, leaderboards, scoreboards, holograms, mail, custom commands, migration tools, storage backends, and Hytale-native UI pages.

This project is open source and actively developed by MystifiedSky. Expect active iteration while Hytale and its server API continue to evolve.

## Links

- Download: https://www.curseforge.com/hytale/mods/hyessentialsx
- Wiki: https://wiki.thelegacyvoyage.xyz/
- Community Discord: https://discord.gg/eNuWh2Urww
- License: GPL-3.0-or-later

## Highlights

- Staff command center with live server snapshots, player lookup, moderation state, health checks, and quick access to deeper admin panels.
- Admin shops, player shops, linked-container stock, barter trades, NPC access, searchable shop browsing, and bulk quantity controls.
- Server-wide auction house with search, sorting, listing creation, configurable fees, listing limits, duration limits, and auction NPCs.
- Economy system with balances, payments, balance leaderboards, admin economy tools, optional HUD, paychecks, block rewards, mob rewards, and VaultUnlocked support.
- Progression systems for playtime, playtime rewards, rankups, and configurable payouts.
- Holograms with text, images, GIFs, placeholders, animations, editor tools, and cleanup commands.
- Stats, leaderboards, and configurable scoreboard HUDs.
- Homes, warps, spawn, back, random teleport, TPA, TPA-here, top, through, and jump-to-block commands.
- Kits, kit editor, inventory utilities, repair, trash, clear inventory, invsee, fly, god, heal, freecam, and stamina tools.
- Moderation tools including mute, unmute, ban, tempban, unban, IP bans, ban lists, freeze, vanish, whois, seen, admin chat, broadcasts, combat log handling, and spawn protection.
- Storage support for SQLite, JSON, MySQL/MariaDB, and MongoDB.
- Integrations for PlaceholderAPI, VaultUnlocked, and LuckPerms/HyperPerms-aware formatting.
- Migration tooling for several essentials, economy, homes, warps, and playtime plugins.

## Screenshots

Screenshots live in `docs/screenshots/` so GitHub can render them directly in this README.

| Admin Shop Listing | Admin Shop NPC |
| --- | --- |
| ![Admin shop listing UI](docs/screenshots/AdminShopListing.png) | ![Admin shop NPC](docs/screenshots/AdminShopNPC.png) |

| Auction House | Economy Admin Panel |
| --- | --- |
| ![Auction house UI](docs/screenshots/AuctionHouse.png) | ![Economy admin panel](docs/screenshots/EconomyAdminPanel.png) |

| Shop Editor | Hologram Editor |
| --- | --- |
| ![Shop editor UI](docs/screenshots/ShopEditor.png) | ![Hologram editor UI](docs/screenshots/HologramEditor.png) |

## Status

HyEssentialsX is usable but still under active development. Public APIs, configuration shape, commands, UI layouts, and storage models may continue to change as the project matures and as Hytale server APIs stabilize.

For stable server setup instructions, use the wiki first. The README is a project overview for GitHub contributors and server owners evaluating the plugin.

## Requirements

- Java 25 toolchain.
- Gradle wrapper included in this repository.
- A compatible Hytale server jar available at one of the paths checked by `build.gradle`, usually `server/HytaleServer.jar` or `libs/HytaleServer.jar`.
- Hytale server version range currently targeted by the manifest: `^0.8.3`.

To upgrade, stop the server, replace the plugin jar, and start the server again. Keep your hologram and scoreboard source images in place. HyEssentialsX rebuilds an outdated `HyEssentialsX_Assets.zip` from those files before Hytale loads asset packs.

Optional runtime integrations:

- PlaceholderAPI for placeholders.
- VaultUnlocked for economy provider compatibility.
- LuckPerms- or HyperPerms-compatible permission/rank data where supported.

## Upgrade and recovery

Back up the selected storage backend, configuration and original images with the server stopped. Use one writer per player dataset. The plugin stops startup if its configured database cannot initialize. Repair connectivity or permissions and restart. A failed shared read blocks writes to that dataset until a successful reload. Setting `holograms.enabled` requires a restart.

When a payment cannot be committed, check both accounts and the server log before retrying. JSON uses `pending-accounts.json` in the plugin data directory. MongoDB uses the prefixed `account_journal` collection. Preserve pending records for automatic replay. SQLite and MySQL/MariaDB use a database transaction. MongoDB stores shared data in generations, so back up the entire collection, including its active pointer. Restore the pre-upgrade backup before downgrading.

Keep hologram and scoreboard sources. The previous generated pack is saved as `HyEssentialsX-backups/HyEssentialsX_Assets.zip.previous` beside the mods directory. If generation fails, repair the reported image or directory before restarting.

For command delivery, `rewardProgress` in player data records the next zero-based command index. A negative value marks a command whose completion was not confirmed. Stop the server and back up player data before intervention. Check external plugin logs and the player's balance and tier before reconciling a pending effect. Do not replay a partially executed grant blindly.

## Building

From the repository root:

```powershell
.\gradlew build
```

The build prints the selected API version and prefers the exact baseline release. Set `-PhytaleServerJar=path/to/HytaleServer.jar` to select a specific compatible JAR. The verification task rejects incompatible releases and compilation treats API removal warnings as errors.

For a quick Java compile check:

```powershell
.\gradlew compileJava
```

For tests:

```powershell
.\gradlew test
```

The default build creates the shaded plugin jar through the Shadow plugin. The project also creates a stable development jar name, `hyessentialsx-dev.jar`, so local run configs do not need to change on every version bump.

## Installing

For normal server use, download the latest release from CurseForge:

https://www.curseforge.com/hytale/mods/hyessentialsx

For local development builds, build the jar with Gradle and install it into your Hytale server's mods folder according to your local server workflow.

## Configuration

HyEssentialsX uses split configuration files for major systems, including:

- `config.json`
- `economyConfig.json`
- `rewardsConfig.json`
- `chatConfig.json`
- `scoreboardConfig.json`

Most major systems can be enabled, disabled, tuned, or permission-gated. See the wiki for current command, permission, storage, and setup documentation:

https://wiki.thelegacyvoyage.xyz/

## Contributing

Contributions are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md) for project expectations, local setup, testing, documentation rules, and pull request guidance.

## Reporting Issues

When reporting a bug, include:

- HyEssentialsX version.
- Hytale server version.
- Storage backend in use.
- Relevant config snippets.
- Exact command, UI workflow, or server action that triggered the issue.
- Server log output around the error.
- Whether the issue happens on a clean config.

Please avoid posting private database credentials, tokens, or full production config files.

## License

HyEssentialsX is licensed under the GNU General Public License v3.0 or later.

Copyright (C) 2026 MystifiedSky.

See [LICENSE](LICENSE) for the full license text.

