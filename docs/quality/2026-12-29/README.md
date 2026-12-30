# HyEssentialsX 1.6.0 audit

29 December 2026 · local master `a89ff1b1e5f84d882fa5c4bc25ff299edf50fa16` · Hytale 0.8.1 · Java 25

## Follow-up on the working tree

All 18 findings have code changes. The original findings, line numbers and release recommendation below describe the baseline commit. See [upgrade and recovery](../../../README.md#upgrade-and-recovery) before deploying.

| Findings | Changes |
| --- | --- |
| 01, 04, 10, 16 | Protect failed reads, publish complete MongoDB generations, stop on database initialization failure and keep offline leaderboard reads out of the player cache. |
| 02, 09 | Validate both accounts and commit both balances together. Charge the payment screen fee only when payment succeeds. |
| 03, 06, 08 | Preserve exact stacks and restore slots on failed delivery. Count duplicate requirements together. |
| 05, 07 | Retain legacy settings and verify each split destination before updating the source. |
| 11, 12 | Record command progress durably and rebase online playtime adjustments. |
| 13, 14, 15 | Require restart for hologram enablement, preserve packs on failed scans and filter player visibility. |
| 17, 18 | Check locale keys and placeholders, validate the selected server API and fail compilation on removal warnings. |

The updated build passed 47 tests including SQLite rollback. AuditProbe now checks the coordinated payment path. AuditPack checks stale refresh, backup contents, corrupt sources, deliberate removal and a clean first boot. Test external databases, multiplayer inventory interactions and third-party reward commands on staging. Command completion alone cannot confirm a third-party plugin applied its intended effect.

## Original audit

**Release recommendation — address the six P1 findings before distributing this build.** They concern irreversible loss of money, inventory, settings or shared server data. For servers already running it, back up all storage and split configuration files before updates, retain original image folders, and avoid settling full-inventory purchases until delivery is fixed.

## Evidence and limits

- Scoped review across persistence, migration, payments, shops, auctions, kits, ranks, playtime, command visibility, plugin lifecycle, assets and localization. The project has 351 production Java files. This was a targeted audit of high-impact paths, not a line-by-line certification.
- Ran `gradlew.bat --offline test build --rerun-tasks --console=plain`. All 22 tests in 11 test source files passed with no skips. Compilation reported 57 warnings. The built JAR targets `^0.8.1` and contains all 55 UI layouts.
- **Reproduced** means a disposable fixture exercised the implementation. **API verified** means the installed JAR was inspected and the missing method confirmed. **Source** means the control flow was traced but the full scenario was not executed. **Scan** means static resource comparison.
- A fresh, offline, loopback-only server loaded the built JAR, regenerated a synthetic 0.7.4 pack, enabled the plugin and stopped cleanly. No player joined. No live server data, external database, in-game transaction, live permission provider or concurrent multi-world load test was used. The audit did not change production code.
- Java references below start under `src/main/java/xyz/thelegacyvoyage/hyessentialsx/`. Line numbers refer to the commit above. P1 means loss or corruption risk to resolve before release, P2 means a functional or operational issue for the next patch, P3 means maintenance work.

## P1 — release risks

### 01. A failed read can replace the warp file with an empty map • Reproduced

`storage/JsonStorageBackend.java:96–114` · `managers/StorageManager.java:134–151,578–594`

A truncated warp file caused the JSON backend to return an empty map. Starting and shutting down storage without editing a warp replaced the original bytes with `{}`. Atomic file replacement still commits the wrong contents. Kits, shops, IP bans, auction data and staff history warrant the same protection.

Return a distinct load failure for each dataset. Keep the last good snapshot and block writes to a failed dataset until recovery. Test unreadable, truncated, absent and legitimately empty inputs separately, including reload and shutdown. Assert byte preservation after failure and allow intentional deletion of the last warp.

### 02. Payments to a failed player record silently disappear • Reproduced

`managers/StorageManager.java:173–190,634–643` · `managers/EconomyManager.java:106–142` · `commands/economy/PayCommand.java:106–133`

Storage correctly protects an unreadable record from overwrites, but supplies a mutable temporary player and silently skips saves. Using the same debit and credit calls as /pay, a sender with 100 paid 30 into a malformed recipient record. Memory showed 70 and 30. Reload showed 70 and 0. The original invalid file remained protected. The payment command can still report success.

Expose account readiness to callers and reject the transfer before charging a fee or debiting either account. Use an atomic transaction where supported or a durable, replay-safe transfer journal. Test failed reads, failed writes and restart between debit and credit. Verify conserved balances and zero false success messages.

### 03. Full inventory can consume payment or a claim without delivering the remainder • API verified and source

`ui/AuctionHouseUI.java:288–301,392–462` · `ui/ShopBrowseUI.java:554–617` · `commands/kit/KitCommand.java:198–204,237–263` · `ui/KitsUI.java:309–314,356–380`

The public Player API, including inherited methods, had zero compatible one-argument methods named dropItemStack, dropItem, dropItemAt or spawnItemStack. Auction delivery returns true after the drop helper gives up. A seller can lose the claim, a buyer can pay for missing items, and a kit can be marked used. Admin shops also update stock and show success after overflow. This did not require a live trade to establish the API mismatch.

Replace duplicated reflective drop code with one delivery service returning inserted, dropped and outstanding quantities. Reserve stock and capacity, keep undelivered quantities claimable, and finalize once. Test full and partially full inventories, failed world spawning, disconnect and retries. Check that no quantity is lost or delivered twice.

### 04. MongoDB saves delete the previous collection before constructing its replacement • Source

`storage/MongoStorageBackend.java:138–171,267–286`

The shared save helper deletes every document, serializes entries and calls insertMany. A serialization exception, network interruption or partial insert can leave an empty or incomplete collection of warps, kits, shops or IP bans. The catch logs the failure.

Prepare a complete replacement first. Use a supported transaction or a separate generation with a single atomic pointer switch. Retain the old generation until verification. Inject a failure during serialization and midway through insertion. Restart and verify the entire previous generation remains visible.

### 05. Legacy rankup and reward settings revert to defaults • Reproduced

`util/ConfigManager.java:411–415,3695–3736,3847–3878`

With only a legacy config.json, rankup.confirmTimeoutSeconds of 87 and playtime.rewards.checkIntervalSeconds of 91 both became 30. The generated rewardsConfig.json contained those defaults. The merge chooses defaults before consulting the original main sections, then removes the originals from the active main file. Migration backups may help with recovery.

Define precedence per field, with existing split values first, older sources next and defaults last. Test a main-only migration, partial split files, conflicting values and a second restart. Verify both getters and serialized content.

### 06. Chest-backed trades discard the actual item state • Source

`ui/PlayerShopBrowseUI.java:607–645,670–710` · `util/ShopContainerUtil.java:118–153,273–276` · `util/InventoryUtil.java:318–337`

The shop removes actual stacks by ID and quantity, then constructs new stacks from the trade definition. The original durability and metadata are unavailable for delivery or rollback. A named or damaged item can change identity during purchase, sale or failed delivery.

Capture the exact removed stack portions, retain their metadata, and use those portions for both transfer and rollback. If a shop only accepts generic stock, reject customized items explicitly. Test two stacks with the same ID and different durability and names through both trade directions and an inventory-full rollback.

## P2 — functional and operational issues

### 07. Split migration can report success after a failed save • Source

`util/ConfigManager.java:1475–1482,3315–3322,3847–3886`

The stripped main file is written before the split destinations. The save wrapper logs exceptions and returns normally. The caller then clears the migration flag and reports success. Write and verify the destination files first, commit the main file last and propagate failure. Test a write failure at each destination, then restart. Backups should remain available and the migration should retry without losing customized values.

### 08. Repeated item requirements can partially consume stock • Source, conditional on duplicate rows

`util/InventoryUtil.java:231–280` · `util/ShopContainerUtil.java:68–82,118–153` · `ui/PlayerShopBrowseUI.java:683–687`

Two rows each requesting five units of the same ID pass separately against seven. Sequential removal consumes seven and then fails. The purchase path refunds money but does not restore those units on that branch. Aggregate compatible requirements with checked arithmetic, validate the total, and roll back any partial mutation. Test seven, ten and eleven units against the two rows, including a persisted trade. The editor was not tested for acceptance of duplicates.

### 09. An overflowing credit silently loses part of a transfer • Reproduced at the balance boundary

`managers/EconomyManager.java:106–123` · `commands/economy/PayCommand.java:112–133` · `ui/AuctionHouseUI.java:288–301`

With the recipient five minor units below Long.MAX_VALUE, depositing ten increased the balance by five. Callers report the nominal amount. This is an edge case, especially relevant to imported balances. Check recipient capacity and currency scale under the same transaction as the debit. Test a recipient at the limit and five below it. Reject the entire transfer without debiting the sender or a fee.

### 10. Economy and player data can split across storage backends during an outage • Source

`managers/StorageManager.java:82–130` · `storage/MysqlStorageBackend.java:34–65`

A configured database initialization failure can start the plugin on local JSON. A later successful restart switches back to the database without reconciling the intervening writes. Use an explicit operator-selected fallback policy, default to unavailable or read-only shared features, and show the selected backend and recovery steps. Test a database outage followed by recovery with different fixtures in each backend.

### 11. Rank and reward status advance even if the command was never dispatched • Source

`managers/PlaytimeRewardManager.java:95–103,135–160,190–213` · `managers/RankupManager.java:125–141,197–233`

The playtime path marks a command executed after a void helper that can return early or catch an exception. Rankup withdraws currency and records a tier before dispatch. Neither path checks asynchronous completion. A player can spend money or exhaust a reward without receiving the configured effect.

Record pending delivery, capture dispatch errors and track each command independently. Make retries explicit and avoid replaying already successful effects. Test an unavailable command manager, a failing second command and restart during delivery.

### 12. Online playtime cannot be reset below the current session segment • Reproduced

`managers/PlaytimeManager.java:35–96,111–136` · `api/DefaultHyEssentialsXApi.java:99–110`

After a two-second session, setting time to zero immediately returned two. The setter subtracts elapsed time and clamps the stored base to zero, but the getter adds elapsed time again. The live segment can span the 60-second checkpoint interval. Rebase the active timestamp when setting a total, coordinate with checkpoints and quit, and apply negative adjustments to the live total. Test reset, read, checkpoint and reconnect with a controllable clock.

### 13. Reload can register hologram commands without a running service • Source

`HyEssentialsXPlugin.java:290–371,467–469,789–791` · `managers/hologram/HologramService.java:40–73,104–106` · `commands/hologram/HologramCommand.java:154,209`

Start with holograms disabled, then enable and reload. Commands are registered from the new configuration, but the manager is created only by service startup. Command handlers dereference it. Disabling via reload also leaves existing work running. Reconcile lifecycle transitions or require restart for this setting and gate commands on actual readiness. Test both directions twice and check that scheduled work and listeners are registered only once.

### 14. Refreshing a stale ZIP can silently omit custom assets • Reproduced on an isolated server

`HyEssentialsXPlugin.java:375–385` · `managers/hologram/ImageManager.java:90–104,161–204,227–242,307–315,522`

The early refresh fixed the old-version warning. In a synthetic 1.5.9 pack with two custom images, only one still had a source file. Startup upgraded the manifest to 1.6.0 and ^0.8.1 and kept the source-backed image. The ZIP-only image disappeared. An unreadable folder can also yield an incomplete scan. Generated files are normally derived from source, so intentional removals and failed reads need different handling.

Keep one previous archive outside the scanned mods directory. Abort publication on scan or decoding errors and log a short summary of removals. Test unavailable source storage, a malformed image, deliberate deletion, and an unchanged second boot. Document that server owners should retain the original images.

### 15. Nearby results can cross worlds and list hidden players • Source

`commands/misc/NearCommand.java:48–98` · `commands/misc/ListCommand.java:54–63` · `managers/VanishManager.java:12–37`

Near walks the whole universe and compares coordinates without a world check. Two players at matching coordinates in unrelated worlds can appear adjacent. Near and list also omit an explicit vanish filter. Decide which staff should see hidden players and apply a shared viewer-aware predicate. Use the current world's player list for distance. Test two worlds with identical coordinates and ordinary versus authorized staff viewers.

### 16. A leaderboard read can retain and later rewrite every player record • Source

`commands/economy/BalanceTopCommand.java:101–115` · `managers/StorageManager.java:155–174,192–198,215–218,587–594` · `storage/MysqlStorageBackend.java:78–99,119–125`

Balance top loads each recorded player into the general cache. The unload method has no production callers. Shutdown snapshots and rewrites every cached record, including records loaded only for display. Startup and reload also read every record for the name index. MySQL opens a connection per player read. Large histories can increase latency, heap use and shutdown writes. Cross-server stale overwrites are a risk when multiple instances share a database.

Use a projected leaderboard query or bounded read-only snapshots, track dirty records and evict offline data after confirmed saves. Benchmark 10,000 synthetic players and count connections, cached records and writes after a read-only leaderboard request. Check two-instance changes before permitting shared writers.

## P3 — maintenance

### 17. Non-English bundles have substantial fallback gaps • Scan

`src/main/resources/lang/*.json` · `managers/LanguageManager.java:133–158` · `managers/NicknameManager.java:281`

English has 746 keys. Each of the other 11 files has 585 and lacks 161 English keys. German examples include 28 auction, 26 spawn-route and 17 player-warp messages. A literal-call scan found 653 distinct referenced keys, with `unknown` absent from English. Dynamic keys and hard-coded UI copy were outside that count. Add a key and placeholder parity check, prioritize common workflows and test fallback on a newly installed server.

### 18. Version-sensitive APIs and Gradle deprecations have no upgrade gate • Build and source

`managers/ShopNpcFixTask.java:145–148` · `managers/CombatLogManager.java:535` · `build.gradle:24–61`

The build succeeded with 57 compiler warnings, including APIs marked for removal. Gradle reported compatibility work for Gradle 10. The build selects the newest server JAR by modification time but uses a fixed manifest range. A newer launcher can therefore change the compile API independently of the declared target. Log the selected JAR version, validate it against the intended release in CI, and add a clean boot test per supported version. Track removal warnings separately from general build warnings.

## Fix and verification order

1. **Protect stored data.** Start with 01, 02, 04, 05, 07 and 10. Run the same failed-read, failed-write, retry and restart cases against disposable JSON, SQLite, MariaDB and MongoDB stores. Do not use a production database for fault injection.
2. **Conserve money and items.** Address 03, 06, 08, 09 and 11. Track currency and individual stack state before and after each operation. Assert that delivered plus outstanding quantities equal the initial obligation, including after a failed delivery or retry.
3. **Exercise the lifecycle.** Cover 12–15 with repeated reloads, joins, world changes and cold starts. Validate against a real client and a supported permission provider.
4. **Measure and maintain.** Tackle 16–18. Record a baseline for startup, leaderboard latency, heap retention, shutdown writes, translation gaps and compiler warnings.

## Repeating the local checks

From the audited checkout in PowerShell with Java 25 and the 0.8.1 server JAR in libs, use the following commands. The [Java diagnostic](AuditProbe.java) prints observed results and deliberately leaves its unique temp directory available for inspection. It uses only the JSON backend. The [pack check](AuditPack.py) requires Python 3 and local server/Assets.zip. It boots a fresh offline server bound to loopback port 15589 in a temporary directory, then removes that fixture. Neither script deploys a plugin to the project server.

```powershell
.\gradlew.bat --offline test build --rerun-tasks --console=plain
$classes = Join-Path $env:TEMP ([guid]::NewGuid().ToString())
New-Item -ItemType Directory -Path $classes | Out-Null
$cp = "build/libs/hyessentialsx-1.6.0.jar;libs/HytaleServer.jar"
javac -proc:none -classpath $cp -d $classes docs/quality/2026-12-29/AuditProbe.java
java -classpath "$classes;$cp" xyz.thelegacyvoyage.hyessentialsx.managers.AuditProbe
python docs/quality/2026-12-29/AuditPack.py
```

| Check | Observed on the audited build | Desired outcome |
|---|---|---|
| Malformed warps on shutdown | File became `{}` | Preserve original bytes |
| Transfer to unreadable record | Sender 70, recipient 0 after reload | Decline before debit or retain recoverable credit |
| Public compatible Player drop methods | 0 | Verified delivery or recoverable overflow |
| Legacy rankup and rewards timers | 30 and 30 | 87 and 91 |
| Deposit of 10 with room for 5 | Credited 5 | Reject entire transfer |
| Online reset after two seconds | 2 seconds | 0 seconds |
| Pack refresh with a missing source | Current version, one custom image remaining | Warn and retain a recoverable prior archive |

The probes provide observations, not passing regression assertions. Convert the desired outcomes to automated tests alongside the fixes.

