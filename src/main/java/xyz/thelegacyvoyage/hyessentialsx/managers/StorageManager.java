package xyz.thelegacyvoyage.hyessentialsx.managers;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import xyz.thelegacyvoyage.hyessentialsx.models.AuctionHouseDataModel;
import xyz.thelegacyvoyage.hyessentialsx.models.IpBanModel;
import xyz.thelegacyvoyage.hyessentialsx.models.KitModel;
import xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel;
import xyz.thelegacyvoyage.hyessentialsx.models.PlayerWarpModel;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopModel;
import xyz.thelegacyvoyage.hyessentialsx.models.StaffCaseModel;
import xyz.thelegacyvoyage.hyessentialsx.models.StaffActivityEntryModel;
import xyz.thelegacyvoyage.hyessentialsx.models.StaffActivityLogDataModel;
import xyz.thelegacyvoyage.hyessentialsx.models.StaffNoteModel;
import xyz.thelegacyvoyage.hyessentialsx.models.WarpModel;
import xyz.thelegacyvoyage.hyessentialsx.models.WarningEscalationRuleModel;
import xyz.thelegacyvoyage.hyessentialsx.models.WarningModel;
import xyz.thelegacyvoyage.hyessentialsx.storage.JsonStorageBackend;
import xyz.thelegacyvoyage.hyessentialsx.storage.MongoStorageBackend;
import xyz.thelegacyvoyage.hyessentialsx.storage.MysqlStorageBackend;
import xyz.thelegacyvoyage.hyessentialsx.storage.SqliteStorageBackend;
import xyz.thelegacyvoyage.hyessentialsx.storage.StorageBackend;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;
import xyz.thelegacyvoyage.hyessentialsx.util.Log;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

public final class StorageManager {

    private static final int MAX_STAFF_ACTIVITY_ENTRIES = 250;

    private final StorageBackend backend;
    private final ExecutorService ioPool;
    private final Gson snapshotGson;

    private final ConcurrentHashMap<UUID, PlayerDataModel> playerCache = new ConcurrentHashMap<>();
    private final Set<String> sharedLoadFailures = ConcurrentHashMap.newKeySet();
    private final Set<UUID> playerWriteFailures = ConcurrentHashMap.newKeySet();
    private final Set<UUID> playerLoadFailures = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, UUID> nameIndex = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, WarpModel> warps = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, KitModel> kits = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ShopModel> shops = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, IpBanModel> ipBans = new ConcurrentHashMap<>();
    private AuctionHouseDataModel auctionHouseData = new AuctionHouseDataModel();
    private StaffActivityLogDataModel staffActivityLog = new StaffActivityLogDataModel();

    public StorageManager(@Nonnull Path dataFolder, @Nonnull ConfigManager config) {
        this(createBackend(dataFolder, config), createIoExecutor());
    }

    StorageManager(@Nonnull StorageBackend backend) {
        this(backend, createIoExecutor());
    }

    private StorageManager(@Nonnull StorageBackend backend, @Nonnull ExecutorService ioPool) {
        this.backend = backend;
        this.ioPool = ioPool;
        this.snapshotGson = new GsonBuilder().create();
        loadAll();
    }

    @Nonnull
    private static ExecutorService createIoExecutor() {
        return Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "HyEssentialsX-IO");
            t.setDaemon(true);
            return t;
        });
    }

    private static StorageBackend createBackend(Path dataFolder, ConfigManager config) {
        String type = config.getStorageType().toLowerCase(Locale.ROOT);
        if ("sqlite".equals(type)) {
            try {
                StorageBackend backend = new SqliteStorageBackend(config.getSqliteFile(dataFolder));
                Log.info("Storage backend: sqlite (" + config.getSqliteFile(dataFolder) + ")");
                return backend;
            } catch (Exception e) {
                throw new IllegalStateException("Configured SQLite unavailable; refusing to switch storage. Restore database access and restart.", e);
            }
        }
        if ("mysql".equals(type) || "mariadb".equals(type)) {
            try {
                StorageBackend mysql = new MysqlStorageBackend(
                        config.getMysqlHost(),
                        config.getMysqlPort(),
                        config.getMysqlDatabase(),
                        config.getMysqlUser(),
                        config.getMysqlPassword()
                );
                Log.info("Storage backend: mysql (" + config.getMysqlHost() + ":" + config.getMysqlPort() + ")");
                return mysql;
            } catch (Exception e) {
                throw new IllegalStateException("Configured MySQL unavailable; refusing to switch storage. Restore database access and restart.", e);
            }
        }
        if ("mongodb".equals(type) || "mongo".equals(type)) {
            try {
                StorageBackend mongo = new MongoStorageBackend(
                        config.getMongoUri(),
                        config.getMongoDatabase(),
                        config.getMongoCollectionPrefix()
                );
                Log.info("Storage backend: mongodb (" + config.getMongoDatabase() + ")");
                return mongo;
            } catch (Exception e) {
                throw new IllegalStateException("Configured MongoDB unavailable; refusing to switch storage. Restore database access and restart.", e);
            }
        }
        if ("json".equals(type)) {
            Log.info("Storage backend: json");
        } else if (!"sqlite".equals(type)
                && !"mysql".equals(type)
                && !"mariadb".equals(type)
                && !"mongodb".equals(type)
                && !"mongo".equals(type)) {
            throw new IllegalStateException("Unknown storage type: " + type + ". Correct storage.type before starting.");
        }
        return new JsonStorageBackend(dataFolder);
    }


    private void loadAll() {
        loadShared("Warps", backend::loadWarps, value -> { var validated = Map.copyOf(value); warps.clear(); warps.putAll(validated); });
        loadShared("Kits", backend::loadKits, value -> { var validated = Map.copyOf(value); kits.clear(); kits.putAll(validated); });
        loadShared("Shops", backend::loadShops, value -> { var validated = Map.copyOf(value); shops.clear(); shops.putAll(validated); });
        loadShared("IpBans", backend::loadIpBans, value -> { var validated = Map.copyOf(value); ipBans.clear(); ipBans.putAll(validated); });
        loadShared("AuctionHouseData", backend::loadAuctionHouseData, value -> auctionHouseData = value);
        loadShared("StaffActivityLog", backend::loadStaffActivityLog, value -> {
            value.sanitize(MAX_STAFF_ACTIVITY_ENTRIES);
            staffActivityLog = value;
        });

        rebuildNameIndex();
    }

    private <T> void loadShared(String dataset, java.util.function.Supplier<T> load,
                                java.util.function.Consumer<T> install) {
        try {
            T value = java.util.Objects.requireNonNull(load.get(), "Null shared dataset");
            install.accept(value);
            sharedLoadFailures.remove(dataset);
        } catch (Exception e) {
            sharedLoadFailures.add(dataset);
            Log.error("Preserving last good " + dataset + " data and blocking saves until a successful reload: " + e.getMessage());
        }
    }

    public boolean isAuctionStorageAvailable() {
        return !sharedLoadFailures.contains("AuctionHouseData");
    }

    public boolean isShopStorageAvailable() {
        return !sharedLoadFailures.contains("Shops");
    }

    private void requireSharedWritable(String dataset) {
        if (sharedLoadFailures.contains(dataset)) {
            throw new IllegalStateException(dataset + " is unavailable after a failed storage read. Repair storage and reload before changing it.");
        }
    }

    private void saveShared(String dataset, Runnable save) {
        if (!sharedLoadFailures.contains(dataset)) {
            try {
                save.run();
            } catch (RuntimeException failure) {
                sharedLoadFailures.add(dataset);
                Log.error("Failed to save "+dataset+"; further changes blocked until reload",failure);
            }
        }
    }

    /** Loads the account and reports whether persistent data was read successfully. */
    public boolean isPlayerDataAvailable(@Nonnull UUID uuid) {
        getPlayerData(uuid);
        return !playerLoadFailures.contains(uuid) && !playerWriteFailures.contains(uuid);
    }

    /** Detached read for reports; offline records are never added to the mutable cache. */
    @Nullable
    public PlayerDataModel getPlayerDataSnapshot(@Nonnull UUID uuid) {
        PlayerDataModel cached = playerCache.get(uuid);
        if (cached != null) {
            return playerLoadFailures.contains(uuid) ? null : snapshotPlayerData(cached);
        }
        PlayerDataModel loaded = backend.loadPlayerData(uuid);
        return loaded == null ? null : snapshotPlayerData(loaded);
    }

    public synchronized void reloadCaches() {
        flush();
        for (UUID id : Set.copyOf(playerWriteFailures)) savePlayerData(id);
        flush();
        // Keep active command deliveries attached to their original records until settlement.
        playerCache.entrySet().removeIf(entry ->
                !playerWriteFailures.contains(entry.getKey()) && entry.getValue().getRewardProgress().values().stream().noneMatch(step -> step < 0));
        playerLoadFailures.clear();
        loadAll();
    }

    private void rebuildNameIndex() {
        Map<String, UUID> rebuilt = new java.util.HashMap<>();
        try {
            forEachPlayerDataSnapshot((id, data) -> {
                String name = data.getLastKnownName();
                if (name != null) rebuilt.put(name.toLowerCase(Locale.ROOT), id);
            });
            nameIndex.clear();
            nameIndex.putAll(rebuilt);
        } catch (RuntimeException failure) {
            Log.warn("Preserving player name index after failed scan: " + failure.getMessage());
        }
    }

    /** One backend scan with cached accounts taking precedence, without caching offline records. */
    public void forEachPlayerDataSnapshot(java.util.function.BiConsumer<UUID, PlayerDataModel> consumer) {
        Map<UUID, PlayerDataModel> cached = new java.util.HashMap<>(playerCache);
        backend.forEachPlayerData((id, data) -> {
            if (!cached.containsKey(id) && !playerLoadFailures.contains(id)) {
                PlayerDataModel snapshot;
                try {
                    snapshot = snapshotPlayerData(data);
                } catch (RuntimeException invalid) {
                    Log.warn("Skipping invalid report record for " + id + ": " + invalid.getMessage());
                    return;
                }
                consumer.accept(id, snapshot);
            }
        });
        cached.forEach((id, data) -> {
            if (!playerLoadFailures.contains(id)) consumer.accept(id, snapshotPlayerData(data));
        });
    }

    @Nonnull
    public PlayerDataModel getPlayerData(@Nonnull UUID uuid) {
        return playerCache.computeIfAbsent(uuid, this::loadPlayerDataSafely);
    }

    public void savePlayerData(@Nonnull UUID uuid) {
        PlayerDataModel data = playerCache.get(uuid);
        if (data == null) return;
        savePlayerDataAsync(uuid, data);
    }

    /** Serialize durable account changes behind any older queued snapshots. */
    synchronized boolean commitPlayers(Map<UUID, PlayerDataModel> players) {
        try {
            Map<UUID, PlayerDataModel> snapshots = new java.util.LinkedHashMap<>();
            for (var entry : players.entrySet()) {
                UUID id = entry.getKey();
                if (playerLoadFailures.contains(id) || playerCache.get(id) != entry.getValue()) return false;
                snapshots.put(id, snapshotPlayerData(entry.getValue()));
            }
            java.util.concurrent.CompletableFuture.runAsync(() -> {
                try {
                    backend.commitAccounts(snapshots);
                    playerWriteFailures.removeAll(snapshots.keySet());
                } catch (Exception failure) {
                    throw new java.util.concurrent.CompletionException(failure);
                }
            }, ioPool).join();
            return true;
        } catch (RuntimeException failure) {
            Log.error("Could not commit player changes", failure);
            return false;
        }
    }

    public synchronized void savePlayerDataAsync(@Nonnull UUID uuid, @Nonnull PlayerDataModel data) {
        if (playerLoadFailures.contains(uuid)) {
            Log.warn("Skipping save for " + uuid + " because player data failed to load. Fix or remove the stored record, then reload.");
            return;
        }
        PlayerDataModel current = playerCache.get(uuid);
        if (current != null && current != data) {
            Log.warn("Ignoring stale player snapshot for " + uuid);
            return;
        }
        PlayerDataModel snapshot = snapshotPlayerData(data);
        submitIoTask(() -> persistPlayer(uuid, snapshot));
    }

    private void persistPlayer(UUID uuid, PlayerDataModel snapshot) {
        try {
            backend.savePlayerData(uuid, snapshot);
            playerWriteFailures.remove(uuid);
        } catch (RuntimeException failed) {
            playerWriteFailures.add(uuid);
            Log.error("Failed to save " + uuid + ". Retaining cached data for retry.", failed);
        }
    }

    @Nullable
    public Path snapshotSqlite(Path folder, Path destination) throws Exception {
        if (!(backend instanceof SqliteStorageBackend sqlite)) return null;
        if (!sqlite.database().startsWith(folder.toAbsolutePath().normalize())) return null;
        sqlite.snapshot(destination);
        return sqlite.database();
    }

    public void requireMigrationStorage() {
        flush();
        requireSharedWritable("Warps");
        requireSharedWritable("Kits");
        if (!playerWriteFailures.isEmpty()) throw new IllegalStateException("Player saves are pending recovery");
        if (Thread.currentThread().isInterrupted()) throw new IllegalStateException("Migration interrupted");
    }

    public synchronized void unloadPlayer(@Nonnull UUID uuid) {
        PlayerDataModel data = playerCache.get(uuid);
        if (data != null) {
            savePlayerDataAsync(uuid, data);
            flush();
        }
        if (data != null && !playerWriteFailures.contains(uuid)
                && data.getRewardProgress().values().stream().noneMatch(step -> step < 0)) {
            playerCache.remove(uuid,data);
        }
    }

    public void updatePlayerName(@Nonnull UUID uuid, @Nonnull String name) {
        String key = name.toLowerCase(Locale.ROOT);
        nameIndex.put(key, uuid);
        PlayerDataModel data = getPlayerData(uuid);
        data.setLastKnownName(name);
        savePlayerDataAsync(uuid, data);
    }

    @Nullable
    public UUID resolvePlayerIdByName(@Nonnull String name) {
        return nameIndex.get(name.toLowerCase(Locale.ROOT));
    }

    @Nonnull
    public Set<UUID> listPlayerIds() {
        Set<UUID> ids = new java.util.HashSet<>(backend.listPlayerIds());
        ids.addAll(playerCache.keySet());
        return Set.copyOf(ids);
    }

    @Nonnull
    public Map<String, WarpModel> getWarps() {
        return Map.copyOf(warps);
    }

    @Nullable
    public WarpModel getWarp(@Nonnull String name) {
        return warps.get(name.toLowerCase(Locale.ROOT));
    }

    public void setWarp(@Nonnull String name, @Nonnull WarpModel warp) {
        requireSharedWritable("Warps");
        warps.put(name.toLowerCase(Locale.ROOT), warp);
        saveWarpsAsync();
    }

    public boolean deleteWarp(@Nonnull String name) {
        requireSharedWritable("Warps");
        WarpModel removed = warps.remove(name.toLowerCase(Locale.ROOT));
        if (removed != null) {
            saveWarpsAsync();
            return true;
        }
        return false;
    }

    private void saveWarpsAsync() {
        Map<String, WarpModel> snapshot = Map.copyOf(warps);
        submitIoTask(() -> saveShared("Warps", () -> backend.saveWarps(snapshot)));
    }

    @Nonnull
    public Map<String, KitModel> getKits() {
        return Map.copyOf(kits);
    }

    @Nullable
    public KitModel getKit(@Nonnull String name) {
        return kits.get(name.toLowerCase(Locale.ROOT));
    }

    public void setKit(@Nonnull String name, @Nonnull KitModel kit) {
        requireSharedWritable("Kits");
        kits.put(name.toLowerCase(Locale.ROOT), kit);
        saveKitsAsync();
    }

    public boolean deleteKit(@Nonnull String name) {
        requireSharedWritable("Kits");
        KitModel removed = kits.remove(name.toLowerCase(Locale.ROOT));
        if (removed != null) {
            saveKitsAsync();
            return true;
        }
        return false;
    }

    private void saveKitsAsync() {
        Map<String, KitModel> snapshot = Map.copyOf(kits);
        submitIoTask(() -> saveShared("Kits", () -> backend.saveKits(snapshot)));
    }

    @Nonnull
    public Map<String, ShopModel> getShops() {
        return Map.copyOf(shops);
    }

    @Nullable
    public ShopModel getShop(@Nonnull String name) {
        return shops.get(name.toLowerCase(Locale.ROOT));
    }

    public void setShop(@Nonnull String name, @Nonnull ShopModel shop) {
        requireSharedWritable("Shops");
        shops.put(name.toLowerCase(Locale.ROOT), shop);
        saveShopsAsync();
    }

    public boolean renameShop(@Nonnull String oldName, @Nonnull String newName, @Nonnull ShopModel shop) {
        requireSharedWritable("Shops");
        String oldKey = oldName.toLowerCase(Locale.ROOT);
        String newKey = newName.toLowerCase(Locale.ROOT);
        if (!oldKey.equals(newKey) && shops.containsKey(newKey)) {
            return false;
        }
        shops.remove(oldKey);
        shops.put(newKey, shop);
        saveShopsAsync();
        return true;
    }

    public boolean deleteShop(@Nonnull String name) {
        requireSharedWritable("Shops");
        ShopModel removed = shops.remove(name.toLowerCase(Locale.ROOT));
        if (removed != null) {
            saveShopsAsync();
            return true;
        }
        return false;
    }

    private void saveShopsAsync() {
        Map<String, ShopModel> snapshot = Map.copyOf(shops);
        submitIoTask(() -> saveShared("Shops", () -> backend.saveShops(snapshot)));
    }

    @Nonnull
    public Map<String, IpBanModel> getIpBans() {
        return Map.copyOf(ipBans);
    }

    @Nullable
    public IpBanModel getIpBan(@Nonnull String ip) {
        return ipBans.get(ip);
    }

    public void setIpBan(@Nonnull String ip, @Nonnull IpBanModel ban) {
        requireSharedWritable("IpBans");
        ipBans.put(ip, ban);
        saveIpBansAsync();
    }

    public boolean removeIpBan(@Nonnull String ip) {
        requireSharedWritable("IpBans");
        IpBanModel removed = ipBans.remove(ip);
        if (removed != null) {
            saveIpBansAsync();
            return true;
        }
        return false;
    }

    private void saveIpBansAsync() {
        Map<String, IpBanModel> snapshot = Map.copyOf(ipBans);
        submitIoTask(() -> saveShared("IpBans", () -> backend.saveIpBans(snapshot)));
    }

    @Nonnull
    public synchronized AuctionHouseDataModel getAuctionHouseData() {
        AuctionHouseDataModel snapshot = snapshotGson.fromJson(snapshotGson.toJson(auctionHouseData), AuctionHouseDataModel.class);
        return snapshot != null ? snapshot : new AuctionHouseDataModel();
    }

    synchronized boolean commitAuctions(AuctionHouseDataModel data) {
        try {
            requireSharedWritable("AuctionHouseData");
            var snapshot=snapshotGson.fromJson(snapshotGson.toJson(data),AuctionHouseDataModel.class);
            java.util.concurrent.CompletableFuture.runAsync(()->{
                requireSharedWritable("AuctionHouseData");
                backend.saveAuctionHouseData(snapshot);
            },ioPool).join();
            auctionHouseData=snapshot;
            return true;
        } catch (RuntimeException failure) {
            sharedLoadFailures.add("AuctionHouseData");
            Log.error("Auction checkpoint failed. Repair storage and reload before trading.",failure);
            return false;
        }
    }

    public synchronized void saveAuctionHouseData(@Nonnull AuctionHouseDataModel data) {
        requireSharedWritable("AuctionHouseData");
        AuctionHouseDataModel snapshot = snapshotGson.fromJson(snapshotGson.toJson(data), AuctionHouseDataModel.class);
        auctionHouseData = snapshot != null ? snapshot : new AuctionHouseDataModel();
        AuctionHouseDataModel asyncSnapshot = getAuctionHouseData();
        submitIoTask(() -> saveShared("AuctionHouseData", () -> backend.saveAuctionHouseData(asyncSnapshot)));
    }

    @Nonnull
    public synchronized StaffActivityLogDataModel getStaffActivityLog() {
        StaffActivityLogDataModel snapshot = snapshotGson.fromJson(snapshotGson.toJson(staffActivityLog), StaffActivityLogDataModel.class);
        if (snapshot == null) {
            snapshot = new StaffActivityLogDataModel();
        }
        snapshot.sanitize(MAX_STAFF_ACTIVITY_ENTRIES);
        return snapshot;
    }

    public synchronized void addStaffActivity(@Nonnull StaffActivityEntryModel entry) {
        requireSharedWritable("StaffActivityLog");
        staffActivityLog.getEntries().add(entry);
        staffActivityLog.sanitize(MAX_STAFF_ACTIVITY_ENTRIES);
        StaffActivityLogDataModel snapshot = getStaffActivityLog();
        submitIoTask(() -> saveShared("StaffActivityLog", () -> backend.saveStaffActivityLog(snapshot)));
    }

    @Nonnull
    public java.util.List<StaffActivityEntryModel> listRecentStaffActivity(int limit) {
        StaffActivityLogDataModel snapshot = getStaffActivityLog();
        int end = Math.min(Math.max(0, limit), snapshot.getEntries().size());
        return java.util.List.copyOf(snapshot.getEntries().subList(0, end));
    }

    public void addWarning(@Nonnull UUID uuid, @Nonnull WarningModel warning) {
        PlayerDataModel data = getPlayerData(uuid);
        data.getWarnings().add(warning);
        savePlayerDataAsync(uuid, data);
    }

    public int clearWarnings(@Nonnull UUID uuid) {
        PlayerDataModel data = getPlayerData(uuid);
        int before = data.getWarnings().size();
        data.getWarnings().clear();
        if (before > 0) {
            savePlayerDataAsync(uuid, data);
        }
        return before;
    }

    @Nonnull
    public java.util.List<WarningModel> getWarnings(@Nonnull UUID uuid) {
        return java.util.List.copyOf(getPlayerData(uuid).getWarnings());
    }

    public long countActiveWarnings(@Nonnull UUID uuid) {
        long count = 0L;
        for (WarningModel warning : getPlayerData(uuid).getWarnings()) {
            if (warning != null && warning.isActive()) {
                count++;
            }
        }
        return count;
    }

    @Nonnull
    public Map<String, PlayerWarpModel> getPlayerWarps(@Nonnull UUID ownerId) {
        PlayerDataModel data = getPlayerData(ownerId);
        data.sanitizeForStorage();
        return Map.copyOf(data.getPlayerWarps());
    }

    @Nullable
    public PlayerWarpModel getPlayerWarp(@Nonnull UUID ownerId, @Nonnull String name) {
        return getPlayerWarps(ownerId).get(PlayerWarpModel.normalizeName(name));
    }

    public void setPlayerWarp(@Nonnull UUID ownerId, @Nonnull PlayerWarpModel warp) {
        PlayerDataModel data = getPlayerData(ownerId);
        warp.sanitize();
        data.getPlayerWarps().put(warp.getName(), warp);
        data.sanitizeForStorage();
        savePlayerDataAsync(ownerId, data);
    }

    public boolean deletePlayerWarp(@Nonnull UUID ownerId, @Nonnull String name) {
        PlayerDataModel data = getPlayerData(ownerId);
        PlayerWarpModel removed = data.getPlayerWarps().remove(PlayerWarpModel.normalizeName(name));
        if (removed != null) {
            savePlayerDataAsync(ownerId, data);
            return true;
        }
        return false;
    }

    @Nonnull
    public java.util.List<PlayerWarpModel> listPlayerWarps() {
        java.util.List<PlayerWarpModel> result = new java.util.ArrayList<>();
        for (UUID id : listPlayerIds()) {
            PlayerDataModel data = getPlayerData(id);
            data.sanitizeForStorage();
            result.addAll(data.getPlayerWarps().values());
        }
        result.sort(java.util.Comparator.comparing(PlayerWarpModel::getName));
        return java.util.List.copyOf(result);
    }

    @Nonnull
    public synchronized java.util.List<WarningEscalationRuleModel> getWarningEscalationRules() {
        StaffActivityLogDataModel snapshot = getStaffActivityLog();
        return java.util.List.copyOf(snapshot.getWarningEscalationRules());
    }

    public synchronized void saveWarningEscalationRules(@Nonnull java.util.List<WarningEscalationRuleModel> rules) {
        requireSharedWritable("StaffActivityLog");
        staffActivityLog.setWarningEscalationRules(new java.util.ArrayList<>(rules));
        staffActivityLog.sanitize(MAX_STAFF_ACTIVITY_ENTRIES);
        StaffActivityLogDataModel snapshot = getStaffActivityLog();
        submitIoTask(() -> saveShared("StaffActivityLog", () -> backend.saveStaffActivityLog(snapshot)));
    }

    public synchronized void setWarningEscalationRule(@Nonnull WarningEscalationRuleModel rule) {
        java.util.List<WarningEscalationRuleModel> rules = new java.util.ArrayList<>(staffActivityLog.getWarningEscalationRules());
        String id = rule.getId();
        boolean replaced = false;
        for (int i = 0; i < rules.size(); i++) {
            WarningEscalationRuleModel existing = rules.get(i);
            if (existing != null && existing.getId().equalsIgnoreCase(id)) {
                rules.set(i, rule);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            rules.add(rule);
        }
        saveWarningEscalationRules(rules);
    }

    public void addStaffCase(@Nonnull UUID uuid, @Nonnull StaffCaseModel staffCase) {
        PlayerDataModel data = getPlayerData(uuid);
        data.getStaffCases().add(staffCase);
        data.sanitizeForStorage();
        savePlayerDataAsync(uuid, data);
    }

    @Nonnull
    public StaffCaseModel addStaffCase(@Nonnull UUID uuid,
                                       @Nonnull String type,
                                       @Nonnull String actor,
                                       @Nullable String detail) {
        PlayerDataModel data = getPlayerData(uuid);
        StaffCaseModel staffCase = new StaffCaseModel(
                nextCaseId(data),
                type,
                actor,
                detail,
                System.currentTimeMillis()
        );
        data.getStaffCases().add(staffCase);
        data.sanitizeForStorage();
        savePlayerDataAsync(uuid, data);
        return staffCase;
    }

    @Nonnull
    private String nextCaseId(@Nonnull PlayerDataModel data) {
        int max = 0;
        for (StaffCaseModel staffCase : data.getStaffCases()) {
            if (staffCase == null || staffCase.getId() == null) continue;
            String id = staffCase.getId().trim();
            if (!id.startsWith("CASE-")) continue;
            try {
                max = Math.max(max, Integer.parseInt(id.substring("CASE-".length())));
            } catch (NumberFormatException ignored) {
            }
        }
        return "CASE-" + String.format(Locale.ROOT, "%04d", max + 1);
    }

    public void addStaffNote(@Nonnull UUID uuid, @Nonnull StaffNoteModel note) {
        PlayerDataModel data = getPlayerData(uuid);
        data.getStaffNotes().add(note);
        data.sanitizeForStorage();
        savePlayerDataAsync(uuid, data);
    }

    @Nullable
    public xyz.thelegacyvoyage.hyessentialsx.models.MuteModel getMute(@Nonnull UUID uuid) {
        PlayerDataModel data = getPlayerData(uuid);
        return data.getMute();
    }

    public void setMute(@Nonnull UUID uuid, @Nonnull xyz.thelegacyvoyage.hyessentialsx.models.MuteModel mute) {
        PlayerDataModel data = getPlayerData(uuid);
        data.setMute(mute);
        savePlayerDataAsync(uuid, data);
    }

    public void removeMute(@Nonnull UUID uuid) {
        PlayerDataModel data = getPlayerData(uuid);
        if (data.getMute() != null) {
            data.setMute(null);
            savePlayerDataAsync(uuid, data);
        }
    }

    @Nullable
    public xyz.thelegacyvoyage.hyessentialsx.models.BanModel getBan(@Nonnull UUID uuid) {
        PlayerDataModel data = getPlayerData(uuid);
        return data.getBan();
    }

    public void setBan(@Nonnull UUID uuid, @Nonnull xyz.thelegacyvoyage.hyessentialsx.models.BanModel ban) {
        PlayerDataModel data = getPlayerData(uuid);
        data.setBan(ban);
        savePlayerDataAsync(uuid, data);
    }

    public void removeBan(@Nonnull UUID uuid) {
        PlayerDataModel data = getPlayerData(uuid);
        if (data.getBan() != null) {
            data.setBan(null);
            savePlayerDataAsync(uuid, data);
        }
    }

    public void shutdown() {
        try {
            flush();
            saveShared("Warps", () -> backend.saveWarps(Map.copyOf(warps)));
            saveShared("Kits", () -> backend.saveKits(Map.copyOf(kits)));
            saveShared("Shops", () -> backend.saveShops(Map.copyOf(shops)));
            saveShared("IpBans", () -> backend.saveIpBans(Map.copyOf(ipBans)));
            saveShared("AuctionHouseData", () -> backend.saveAuctionHouseData(getAuctionHouseData()));
            saveShared("StaffActivityLog", () -> backend.saveStaffActivityLog(getStaffActivityLog()));
            for (Map.Entry<UUID, PlayerDataModel> entry : playerCache.entrySet()) {
                if (playerLoadFailures.contains(entry.getKey())) {
                    Log.warn("Skipping shutdown save for " + entry.getKey() + " because player data failed to load.");
                    continue;
                }
                persistPlayer(entry.getKey(), snapshotPlayerData(entry.getValue()));
            }
        } catch (Exception e) {
            Log.error("Failed to flush storage on shutdown: " + e.getMessage());
        } finally {
            ioPool.shutdown();
            try {
                if (!ioPool.awaitTermination(5L, TimeUnit.SECONDS)) {
                    ioPool.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                ioPool.shutdownNow();
            }
            backend.shutdown();
        }
    }

    public void flush() {
        if (ioPool.isShutdown()) {
            return;
        }
        try {
            Future<?> barrier = ioPool.submit(() -> {});
            barrier.get();
        } catch (RejectedExecutionException ignored) {
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            Log.warn("Failed to flush storage queue: " + e.getMessage());
        } catch (Exception e) {
            Log.warn("Failed to flush storage queue: " + e.getMessage());
        }
    }

    @Nonnull
    private PlayerDataModel sanitizePlayerData(@Nullable PlayerDataModel data) {
        PlayerDataModel safe = data != null ? data : new PlayerDataModel();
        safe.sanitizeForStorage();
        return safe;
    }

    @Nonnull
    private PlayerDataModel loadPlayerDataSafely(@Nonnull UUID uuid) {
        PlayerDataModel loaded = backend.loadPlayerData(uuid);
        if (loaded == null) {
            playerLoadFailures.add(uuid);
            Log.error("Player data for " + uuid + " could not be loaded. Using temporary blank data and blocking saves for this UUID to avoid overwriting existing data.");
            return new PlayerDataModel();
        }
        playerLoadFailures.remove(uuid);
        return sanitizePlayerData(loaded);
    }

    @Nonnull
    private PlayerDataModel snapshotPlayerData(@Nonnull PlayerDataModel data) {
        data.sanitizeForStorage();
        PlayerDataModel snapshot = snapshotGson.fromJson(snapshotGson.toJson(data), PlayerDataModel.class);
        return sanitizePlayerData(snapshot);
    }

    private void submitIoTask(@Nonnull Runnable task) {
        if (ioPool.isShutdown()) {
            task.run();
            return;
        }
        try {
            ioPool.execute(task);
        } catch (RejectedExecutionException ignored) {
            task.run();
        }
    }
}

