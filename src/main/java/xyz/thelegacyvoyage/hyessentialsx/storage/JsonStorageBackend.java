package xyz.thelegacyvoyage.hyessentialsx.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import xyz.thelegacyvoyage.hyessentialsx.models.AuctionHouseDataModel;
import xyz.thelegacyvoyage.hyessentialsx.models.IpBanModel;
import xyz.thelegacyvoyage.hyessentialsx.models.KitModel;
import xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopModel;
import xyz.thelegacyvoyage.hyessentialsx.models.StaffActivityLogDataModel;
import xyz.thelegacyvoyage.hyessentialsx.models.WarpModel;
import xyz.thelegacyvoyage.hyessentialsx.util.AtomicFileUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.Log;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class JsonStorageBackend implements StorageBackend {

    private final Path dataFolder;
    private final Gson gson;

    public JsonStorageBackend(@Nonnull Path dataFolder) {
        this.dataFolder = dataFolder;
        this.gson = new GsonBuilder().setPrettyPrinting().create();

        try {
            Files.createDirectories(this.dataFolder);
            Files.createDirectories(playersFolder());
        } catch (Exception e) {
            throw new IllegalStateException("Cannot create player storage", e);
        }
        try {
            replayAccounts();
        } catch (Exception failure) {
            throw new IllegalStateException("Cannot recover pending account transaction", failure);
        }
    }

    @Override
    @Nullable
    public synchronized PlayerDataModel loadPlayerData(@Nonnull UUID uuid) {
        try {
            replayAccounts();
        } catch (Exception pending) {
            Log.error("Cannot read accounts until pending changes are recovered", pending);
            return null;
        }
        Path file = playerFile(uuid);
        if (Files.notExists(file)) {
            return new PlayerDataModel();
        }
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            PlayerDataModel loaded = gson.fromJson(json, PlayerDataModel.class);
            return loaded;
        } catch (Exception e) {
            Log.warn("Failed to load player data for " + uuid + ": " + e.getMessage());
            return null;
        }
    }

    @Override
    public synchronized void commitAccounts(Map<UUID, PlayerDataModel> accounts) throws Exception {
        replayAccounts();
        AtomicFileUtil.writeStringAtomically(journal(), gson.toJson(accounts), StandardCharsets.UTF_8);
        // Publishing the journal is the commit point. Replaying complete snapshots is idempotent.
        try {
            replayAccounts();
        } catch (Exception pending) {
            Log.error("Account transaction committed. Player files pending recovery.", pending);
        }
    }

    private Path journal() {
        return dataFolder.resolve("pending-accounts.json");
    }

    private void replayAccounts() throws Exception {
        if (Files.notExists(journal())) return;
        Map<UUID, PlayerDataModel> accounts = gson.fromJson(Files.readString(journal()),
                new TypeToken<Map<UUID, PlayerDataModel>>() {}.getType());
        if (accounts == null || accounts.isEmpty() || accounts.containsValue(null)) {
            throw new IllegalStateException("Invalid pending account transaction");
        }
        for (var entry : accounts.entrySet()) {
            AtomicFileUtil.writeStringAtomically(playerFile(entry.getKey()), gson.toJson(entry.getValue()), StandardCharsets.UTF_8);
        }
        Files.delete(journal());
    }

    @Override
    public synchronized void savePlayerData(@Nonnull UUID uuid, @Nonnull PlayerDataModel data) {
        try {
            replayAccounts();
            AtomicFileUtil.writeStringAtomically(playerFile(uuid), gson.toJson(data), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to save player data for " + uuid, e);
        }
    }

    @Override
    @Nonnull
    public Set<UUID> listPlayerIds() {
        Set<UUID> ids = new HashSet<>();
        if (!Files.exists(playersFolder())) {
            return ids;
        }
        try (var stream = Files.list(playersFolder())) {
            stream.forEach(path -> {
                String name = path.getFileName().toString();
                if (!name.endsWith(".json")) return;
                String raw = name.substring(0, name.length() - 5);
                try {
                    ids.add(UUID.fromString(raw));
                } catch (IllegalArgumentException ignored) {
                }
            });
        } catch (Exception ignored) {
        }
        return ids;
    }

    @Override
    @Nonnull
    public Map<String, WarpModel> loadWarps() {
        Path file = warpsFile();
        if (Files.notExists(file)) return new HashMap<>();
        try {
            Type type = new TypeToken<Map<String, WarpModel>>() {}.getType();
            String json = Files.readString(file, StandardCharsets.UTF_8);
            Map<String, WarpModel> loaded = gson.fromJson(json, type);
            if (loaded == null) throw new IllegalStateException("Null shared dataset");
            return new HashMap<>(loaded);
        } catch (Exception e) {
            Log.warn("Failed to load warps.json: " + e.getMessage());
            throw new IllegalStateException("Shared storage data could not be loaded", e);
        }
    }

    @Override
    public void saveWarps(@Nonnull Map<String, WarpModel> warps) {
        try {
            AtomicFileUtil.writeStringAtomically(warpsFile(), gson.toJson(warps), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to save warps.json", e);
        }
    }

    @Override
    @Nonnull
    public Map<String, KitModel> loadKits() {
        Path file = kitsFile();
        if (Files.notExists(file)) return new HashMap<>();
        try {
            Type type = new TypeToken<Map<String, KitModel>>() {}.getType();
            String json = Files.readString(file, StandardCharsets.UTF_8);
            Map<String, KitModel> loaded = gson.fromJson(json, type);
            if (loaded == null) throw new IllegalStateException("Null shared dataset");
            return new HashMap<>(loaded);
        } catch (Exception e) {
            Log.warn("Failed to load kits.json: " + e.getMessage());
            throw new IllegalStateException("Shared storage data could not be loaded", e);
        }
    }

    @Override
    public void saveKits(@Nonnull Map<String, KitModel> kits) {
        try {
            AtomicFileUtil.writeStringAtomically(kitsFile(), gson.toJson(kits), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to save kits.json", e);
        }
    }

    @Override
    @Nonnull
    public Map<String, ShopModel> loadShops() {
        Path file = shopsFile();
        if (Files.notExists(file)) return new HashMap<>();
        try {
            Type type = new TypeToken<Map<String, ShopModel>>() {}.getType();
            String json = Files.readString(file, StandardCharsets.UTF_8);
            Map<String, ShopModel> loaded = gson.fromJson(json, type);
            if (loaded == null) throw new IllegalStateException("Null shared dataset");
            return new HashMap<>(loaded);
        } catch (Exception e) {
            Log.warn("Failed to load shops.json: " + e.getMessage());
            throw new IllegalStateException("Shared storage data could not be loaded", e);
        }
    }

    @Override
    public void saveShops(@Nonnull Map<String, ShopModel> shops) {
        try {
            AtomicFileUtil.writeStringAtomically(shopsFile(), gson.toJson(shops), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to save shops.json", e);
        }
    }

    @Override
    @Nonnull
    public Map<String, IpBanModel> loadIpBans() {
        Path file = ipBansFile();
        if (Files.notExists(file)) return new HashMap<>();
        try {
            Type type = new TypeToken<Map<String, IpBanModel>>() {}.getType();
            String json = Files.readString(file, StandardCharsets.UTF_8);
            Map<String, IpBanModel> loaded = gson.fromJson(json, type);
            if (loaded == null) throw new IllegalStateException("Null shared dataset");
            return new HashMap<>(loaded);
        } catch (Exception e) {
            Log.warn("Failed to load ipbans.json: " + e.getMessage());
            throw new IllegalStateException("Shared storage data could not be loaded", e);
        }
    }

    @Override
    public void saveIpBans(@Nonnull Map<String, IpBanModel> bans) {
        try {
            AtomicFileUtil.writeStringAtomically(ipBansFile(), gson.toJson(bans), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to save ipbans.json", e);
        }
    }

    @Override
    @Nonnull
    public AuctionHouseDataModel loadAuctionHouseData() {
        Path file = auctionHouseFile();
        if (Files.notExists(file)) return new AuctionHouseDataModel();
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            AuctionHouseDataModel loaded = gson.fromJson(json, AuctionHouseDataModel.class);
            if (loaded == null) throw new IllegalStateException("Null auction house dataset");
            return loaded;
        } catch (Exception e) {
            Log.warn("Failed to load auctionhouse.json: " + e.getMessage());
            throw new IllegalStateException("Shared storage data could not be loaded", e);
        }
    }

    @Override
    public void saveAuctionHouseData(@Nonnull AuctionHouseDataModel data) {
        try {
            AtomicFileUtil.writeStringAtomically(auctionHouseFile(), gson.toJson(data), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Auction checkpoint failed in JsonStorageBackend", e);
        }
    }

    @Override
    @Nonnull
    public StaffActivityLogDataModel loadStaffActivityLog() {
        Path file = staffActivityFile();
        if (Files.notExists(file)) return new StaffActivityLogDataModel();
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            StaffActivityLogDataModel loaded = gson.fromJson(json, StaffActivityLogDataModel.class);
            if (loaded == null) throw new IllegalStateException("Null staff activity dataset");
            return loaded;
        } catch (Exception e) {
            Log.warn("Failed to load staff_activity.json: " + e.getMessage());
            throw new IllegalStateException("Shared storage data could not be loaded", e);
        }
    }

    @Override
    public void saveStaffActivityLog(@Nonnull StaffActivityLogDataModel data) {
        try {
            AtomicFileUtil.writeStringAtomically(staffActivityFile(), gson.toJson(data), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to save staff_activity.json", e);
        }
    }

    @Override
    public void shutdown() {
        // no-op
    }

    private Path playersFolder() {
        return dataFolder.resolve("players");
    }

    private Path playerFile(@Nonnull UUID uuid) {
        return playersFolder().resolve(uuid.toString() + ".json");
    }

    private Path warpsFile() {
        return dataFolder.resolve("warps.json");
    }

    private Path kitsFile() {
        return dataFolder.resolve("kits.json");
    }

    private Path shopsFile() {
        return dataFolder.resolve("shops.json");
    }

    private Path ipBansFile() {
        return dataFolder.resolve("ipbans.json");
    }

    private Path auctionHouseFile() {
        return dataFolder.resolve("auctionhouse.json");
    }

    private Path staffActivityFile() {
        return dataFolder.resolve("staff_activity.json");
    }

    
}

