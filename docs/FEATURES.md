# HyEssentialsX server guide

## Finding the right command

Start with `/hex help`. Search by command, alias or description, or pass a page number. The directory uses the caller's permissions. Use `/hex doctor` to see conflicts and `/hex policy kit` to check an individual mapping. The examples below use the original names. A server with Hytale's teleport and macro commands may expose `/hexwarp`, `/hexspawn` and `/hexkit`. In that case type `/hexkit give Aria starter`, for example.

In `config.json`, `"commandNames": {"kit":"starterkits","moonwalk":"disabled"}` renames one command and skips another. If another owner has the requested name, HyEssentialsX tries the prefix `hex` and skips registration if both are occupied. Permissions keep their original names. Check aliases after reload. Help descriptions can be translated through `help.description.<original name>`.

## Player commands

| Task | Commands and behavior |
|---|---|
| Getting started | `/welcome` lists available commands. `/cooldowns` shows active waits. Use `/cooldowns all` or a rule name for warmups and prices. |
| Settings | `/prefs` opens a menu. Use `/prefs <key> on` or `off` with mail, pm, tpa, announcements, tips, sounds, effects, pmSound or stock. PM audio starts off. `/ecogui corner` positions the money display. |
| Privacy | `/ignore <player> [minutes]`, `/ignore list`, `/unignore <name or UUID>` and `/ignore clear confirm`. Ignores filter chat recipients, private messages, mail and travel requests. `/dm` aliases `/msg`. |
| Chat | `/channel local` uses a 64-block radius in the same world. `/channel <name>` selects a named channel with permission `hyessentialsx.channel.<name>`. Use `/channel mute <name>` to toggle incoming messages and `/channel leave` for global chat. `/me <action>` follows channel visibility. `/clearchat self` clears your chat. |
| Support | `/staff` respects vanish and marks AFK staff. `/helpop <message>` has a minute cooldown. Case IDs belong to individual accounts. `/appeal CASE-0001 <text>` adds an appeal to your own case. |
| Return points | `/back list`, `/back 2`, `/back death`, or select home, spawn, warp, rtp, teleport or tpa. History keeps up to 20 entries and preserves the latest death. |
| Destinations | `/travel` lists accessible destinations and recent stops. `/travel favorite warp town` and `/travel favorite home farm` toggle stars. Use `/warpinfo town` to inspect a warp. Coordinates need `hyessentialsx.warpinfo.coordinates`. |
| Homes | `/home rename farm ranch`, `/home default ranch`, `/home default off`, `/home invite ranch Aria`, `/home visit <code>`, `/home revoke ranch`. Passes last 15 minutes and depend on the original destination. Reload invalidates passes. |
| Travel requests | `/tpa pending` lists incoming and outgoing requests with age and remaining time. `/tpaccept <code>` selects a specific request. `/spawn world list` and `/spawn world <world>` use configured routes and world permissions. |
| Recovery | `/recover` lists reserved items. `/recover kit` collects one reserved kit. A reservation counts as a claim. `/recover <listing ID>` collects eligible auction items. `/trash undo` restores the last batch for 30 seconds. |
| Events and ranks | `/event join`, `/event leave`, `/rankup why`, `/joindate [player]`. Event return points are session state. The normal return history is persistent. |

## Economy

* `/payrequest Aria 25 [note]` asks Aria to pay. Only the payer can accept with `/payrequest confirm <id>` or decline with `/payrequest deny <id>`. A request expires after 60 seconds. The quoted fee is checked again.
* `/receipts [ID prefix]` shows up to ten matching transfers, shop trades, order payouts and auction transactions from the last 100 personal records.
* `/worth hand` compares eligible admin shop sales. Preview `/buy <shop> <item> [trade count]`, `/sell <shop> [trade count]` or `/sellall <shop> preview`. Append `confirm` to buy or sell, or replace `preview` with `confirm`. A matching quote lasts 30 seconds. Bulk sales use storage only. Special items and ambiguous hotbar stacks are excluded. Bulk sales commit per trade and share the shop?s available funds. An explicit sale quantity must be affordable in full.
* `/shop alerts` checks owned shops from the current world. A trade can notify online owners once a minute about low stock, space or unresolved links. Check a warning in the linked world with its chunks loaded.
* `/ah watch stone 20` saves a search with a price ceiling. `/ah watch off` clears it. `/ah sales [item]` shows up to ten recent completed listings.
* Hold a sample of a plain item and use `/orders create 10 2 confirm` to escrow the price of ten units at two each. `/orders list [buyer]` lists orders. Hold matching items to `/orders fill <buyer> <id> <count>`. The buyer uses `/orders claim <id>` to collect up to 64 units and `/orders cancel <id>` to refund remaining demand. Open units expire after 24 hours. Online accounts are checked every minute and offline accounts when accessed. Settle orders before changing currency precision.
* `/perks` shows available services, prices and remaining time. `/perks limit <amount|off>` sets a personal daily cap that resets at midnight UTC. `/perks stop` stops movement effects. Flight is sold in 60 airborne seconds. Ordinary stops, world changes and disconnects bank unused seconds. Walking speed lasts 60 seconds. Health and repair prices use the missing fraction rounded up. Color choices persist with a free reset. Gradients apply to formatted chat up to 160 code points.

## Staff reference

All permission examples use the `hyessentialsx.` prefix. Scope sensitive grants explicitly. `/hex policy` lists the base permission and supported rule fields. Subcommands can require additional nodes.

| Area | Usage |
|---|---|
| Diagnostics | `/hex doctor`, `/hex explain <online player> <command>`, `/hex routes test <player> [firstjoin or death]`, `/hex groups <player>` for read-only LuckPerms and HyperPerms differences. A missing provider can produce an empty group list. |
| Configuration | `/hex modules list`, `/hex modules enable <module>`, `/hex modules disable <module>`. Edits need `modules.edit`. Run `/hex reload preview` before `/hex reload`. Restart for storage or hologram enablement changes. Use `/hex lang check` or `/hex lang check es-es welcome.guide` for a sample. |
| Moderation | `/case <player> [CASE-0001]`, `/case <player> CASE-0001 note <text>`. Notes and appeals require `case.notes`. `/spy dm`, `/spy commands` and `/spy channels` retain separate checks. `/tempmute` aliases mute. `/clearchat <player>` and `/clearchat all` need `clearchat.other` and `clearchat.all` respectively in addition to self access. |
| Announcements | `/announcement preview <preset>` and `/announcement deliver <preset> <player>` render the preset without executing actions. Prefix scheduled tip names with `tip_` and essential notices with `staff_`. |
| Protection | `/buildlock <minutes>` locks the current world temporarily. Zero unlocks. `/worldborder round <x> <z> <radius>` or `square` selects the shape. `/worldborder corners <x1> <z1> <x2> <z2>` requires an even-sided square. |
| Travel | `/rtp range <min> <max>`, `/tppos <x> <y> <z>`, `/tpto <player>`, `/tpall confirm`, `/unstuck` and `/unstuck spawn`. Rescue checks nearby space, the border and the existing SimpleClaims placement adapter. Test your claims provider before granting rescue broadly. `/warpinfo <name> <description>` needs setwarp. |
| World operations | `/kickall world <world>` previews the count. `/kickall world <world> confirm <reason>` applies it. `/maintenance <minutes>` pauses new auction listings and travel requests immediately. Use `/maintenance cancel` to resume early. |
| Kits | `/kit give <player> <kit>` is a direct staff grant without a normal claim. Use `/kit loadout <kit>` then append `confirm` to swap your inventory. Use `/kit restore confirm` to restore the snapshot. Store extra items first. Limit `kit.loadout` to trusted staff since issued items can be moved or dropped. |
| Events | `/event start <name> <seconds>` uses your location. `/event cancel` attempts to return participants. `/moonwalk` changes jump height. `/leaderboard season <label> <stat>` previews tied ranks. Append `archive` to save standings without resetting lifetime stats or paying prizes. |
| Accounting | `/market report` summarizes the most recent audit records by source. CREATE and REMOVE indicate sources and sinks. Payments and auction transfers move money between players. This is a rolling report, not a complete accounting ledger. |

## Configuration examples

Merge the relevant fields into the existing `config.json` and preserve unrelated settings. These prices and durations are examples. A perk price of -1 disables that service. Zero enables it for free.

```json
{
  "perks": {"heal": 10, "repair": 20, "speed": 2, "flight": 5, "color": 15},
  "kitPolicies": {
    "starter": {
      "cooldownByPermission": {"example.vip": 3600},
      "claimCommands": ["say {player} claimed the starter kit"]
    }
  },
  "rankBenefits": {"Gold": "Two additional home slots"},
  "greetings": [
    {"event": "world", "world": "hub", "message": "Welcome to {world}, {player}!"}
  ],
  "rtp": {"ranges": [{"world": "default", "permission": "example.vip", "minRadius": 500, "radius": 4000}]},
  "afk": {"excludeFromSleep": true, "excludeFromRewards": false, "kickAfterSeconds": 0},
  "spawnProtection": {"minY": 0, "maxY": 180, "blockPvp": true},
  "migrationIpDays": 0
}
```

Kit policy names are lowercase. The shortest matching permission duration wins. Treat claim commands as trusted server commands. Rank benefits are descriptive. Configure actual grants separately. Greetings support join, world and respawn events plus first, group, permission and broadcast filters. RTP uses the first matching range. A playtime reward's `repeatSeconds` controls repeated milestones. In `commands.yml` a custom command can have an `actions` list of up to eight player-authorized commands with `{player}` substitution.

## Handling storage failures

After a player save fails, the plugin retains that account in memory through disconnects. Repair the storage problem and run `/hex reload` to retry pending saves before shutting down. Check the server log for failed retries. An interrupted server process can still lose unsaved changes. Migration stops if pending player writes or unavailable kit or warp storage would compromise the import.

## Migration and recovery

1. Back up the server, world and any external databases. Keep the server quiet during cutover. The plugin ZIP only contains files inside its data directory. Protect these files as they may contain connection credentials.
2. Run `/hex migrate preview essentialsplus` with the desired source. Review conflicts and conversion notices. Core TOML and supported JSON kits import additively. Review permissions, metadata, replacement behavior and actions before granting access. Plus balances round to whole units.
3. Run `/hex migrate essentialsplus` for a merge. The plugin takes a ZIP backup before applying. A local SQLite database inside the plugin directory is backed up as a consistent snapshot, including committed changes in the write-ahead log. Back up external databases separately. Balance credits are marked per source and account. Explicit non-merge mode replaces imported balances. Supported extras include arrays of ignored UUIDs and kit use timestamps. IP history requires a positive `migrationIpDays` window up to 365 days and an address-to-timestamp map. This filters at import time.
4. For an offline rollback, stop the server and run `python tools/restore_migration.py <backup.zip> <new-directory>` with Python 3.10 or newer. The utility checks local SQLite or JSON data and refuses existing destinations. Inspect the restored directory, preserve the current directory separately and switch the data directory before restarting. Restore external databases from their matching snapshots.

## Validation before rollout

The headless server cannot verify a client layout. Check both menus, multiple permission groups, hidden staff, cross-world movement, flight landing, and full inventories on a staging server. For auctions the reservation and account records support restart recovery before inventory collection. The game saves world inventories separately from plugin storage. A forced crash during a handoff or linked-chest exchange still needs reconciliation against world saves. Check provider selection with VaultUnlocked before enabling a second economy.
