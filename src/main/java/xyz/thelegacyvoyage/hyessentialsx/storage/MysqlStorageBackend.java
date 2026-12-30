package xyz.thelegacyvoyage.hyessentialsx.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import xyz.thelegacyvoyage.hyessentialsx.models.AuctionHouseDataModel;
import xyz.thelegacyvoyage.hyessentialsx.models.IpBanModel;
import xyz.thelegacyvoyage.hyessentialsx.models.KitModel;
import xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopModel;
import xyz.thelegacyvoyage.hyessentialsx.models.StaffActivityLogDataModel;
import xyz.thelegacyvoyage.hyessentialsx.models.WarpModel;
import xyz.thelegacyvoyage.hyessentialsx.util.Log;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class MysqlStorageBackend implements StorageBackend {

    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final String url;
    private final String user;
    private final String pass;
    private boolean available;

    public MysqlStorageBackend(@Nonnull String host,
                               int port,
                               @Nonnull String database,
                               @Nonnull String user,
                               @Nonnull String pass) {
        this.url = "jdbc:mariadb://" + host + ":" + port + "/" + database;
        this.user = user;
        this.pass = pass;
        init();
        if (!available) {
            throw new IllegalStateException("MySQL backend unavailable");
        }
    }

    private void init() {
        ensureDriverLoaded();
        try (Connection conn = open()) {
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("CREATE TABLE IF NOT EXISTS hex_players (uuid VARCHAR(36) PRIMARY KEY, json LONGTEXT)");
                st.executeUpdate("CREATE TABLE IF NOT EXISTS hex_warps (name VARCHAR(64) PRIMARY KEY, json LONGTEXT)");
                st.executeUpdate("CREATE TABLE IF NOT EXISTS hex_kits (name VARCHAR(64) PRIMARY KEY, json LONGTEXT)");
                st.executeUpdate("CREATE TABLE IF NOT EXISTS hex_shops (name VARCHAR(64) PRIMARY KEY, json LONGTEXT)");
                st.executeUpdate("CREATE TABLE IF NOT EXISTS hex_ipbans (ip VARCHAR(64) PRIMARY KEY, json LONGTEXT)");
                st.executeUpdate("CREATE TABLE IF NOT EXISTS hex_auctionhouse (id VARCHAR(64) PRIMARY KEY, json LONGTEXT)");
                st.executeUpdate("CREATE TABLE IF NOT EXISTS hex_staff_activity (id VARCHAR(64) PRIMARY KEY, json LONGTEXT)");
            }
            available = true;
        } catch (Exception e) {
            Log.warn("MySQL initialization failed: " + e.getMessage());
            available = false;
        }
    }



    private void ensureDriverLoaded() {
        try {
            Class.forName("org.mariadb.jdbc.Driver");
        } catch (ClassNotFoundException e) {
            Log.warn("MariaDB driver not found on classpath.");
        }
    }

    private Connection open() throws Exception {
        return DriverManager.getConnection(url, user, pass);
    }

    @Override
    @Nullable
    public PlayerDataModel loadPlayerData(@Nonnull UUID uuid) {
        if (!available) return null;
        try (Connection conn = open();
             PreparedStatement ps = conn.prepareStatement("SELECT json FROM hex_players WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String json = rs.getString(1);
                    PlayerDataModel data = gson.fromJson(json, PlayerDataModel.class);
                    return data;
                }
            }
        } catch (Exception e) {
            Log.warn("Failed to load player data from MySQL: " + e.getMessage());
            return null;
        }
        return new PlayerDataModel();
    }

    @Override
    public void commitAccounts(Map<UUID, PlayerDataModel> accounts) throws Exception {
        if (!available) throw new IllegalStateException("Player storage unavailable");
        try (Connection conn = open()) {
            conn.setAutoCommit(false);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO hex_players (uuid, json) VALUES (?, ?) ON DUPLICATE KEY UPDATE json = VALUES(json)")) {
                for (var entry : accounts.entrySet()) {
                    ps.setString(1, entry.getKey().toString());
                    ps.setString(2, gson.toJson(entry.getValue()));
                    ps.executeUpdate();
                }
                conn.commit();
            } catch (Exception failure) {
                conn.rollback();
                throw failure;
            }
        }
    }

    @Override
    public void savePlayerData(@Nonnull UUID uuid, @Nonnull PlayerDataModel data) {
        if (!available) throw new IllegalStateException("MySQL is not writable");
        try (Connection conn = open();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO hex_players (uuid, json) VALUES (?, ?) ON DUPLICATE KEY UPDATE json = VALUES(json)")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, gson.toJson(data));
            ps.executeUpdate();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to save player data to MySQL", e);
        }
    }

    @Override
    public void forEachPlayerData(java.util.function.BiConsumer<UUID, PlayerDataModel> consumer) {
        if (!available) throw new IllegalStateException("Player storage unavailable");
        try (Connection conn = open();
             PreparedStatement ps = conn.prepareStatement("SELECT uuid, json FROM hex_players")) {
            ps.setFetchSize(256);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID id;
                    PlayerDataModel data;
                    try {
                        id = UUID.fromString(rs.getString(1));
                        data = gson.fromJson(rs.getString(2), PlayerDataModel.class);
                        if (data == null) continue;
                    } catch (RuntimeException invalid) {
                        Log.warn("Skipping invalid player record during report scan: " + invalid.getMessage());
                        continue;
                    }
                    consumer.accept(id, data);
                }
            }
        } catch (Exception failure) {
            throw new IllegalStateException("Player report scan failed", failure);
        }
    }

    @Override
    @Nonnull
    public Set<UUID> listPlayerIds() {
        Set<UUID> ids = new HashSet<>();
        if (!available) return ids;
        try (Connection conn = open();
             PreparedStatement ps = conn.prepareStatement("SELECT uuid FROM hex_players")) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    try {
                        ids.add(UUID.fromString(rs.getString(1)));
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return ids;
    }

    @Override
    @Nonnull
    public Map<String, WarpModel> loadWarps() {
        Map<String, WarpModel> out = new HashMap<>();
        if (!available) return out;
        try (Connection conn = open();
             PreparedStatement ps = conn.prepareStatement("SELECT name, json FROM hex_warps")) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString(1);
                    String json = rs.getString(2);
                    WarpModel model = gson.fromJson(json, WarpModel.class);
                    if (name == null || model == null) throw new IllegalStateException("Invalid shared record");
                    out.put(name, model);
                }
            }
        } catch (Exception e) {
            Log.warn("Failed to load warps from MySQL: " + e.getMessage());
            throw new IllegalStateException("Shared storage data could not be loaded", e);
        }
        return out;
    }

    @Override
    public void saveWarps(@Nonnull Map<String, WarpModel> warps) {
        replaceMap(MapTable.WARPS, warps, "warps");
    }

    @Override
    @Nonnull
    public Map<String, KitModel> loadKits() {
        Map<String, KitModel> out = new HashMap<>();
        if (!available) return out;
        try (Connection conn = open();
             PreparedStatement ps = conn.prepareStatement("SELECT name, json FROM hex_kits")) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString(1);
                    String json = rs.getString(2);
                    KitModel model = gson.fromJson(json, KitModel.class);
                    if (name == null || model == null) throw new IllegalStateException("Invalid shared record");
                    out.put(name, model);
                }
            }
        } catch (Exception e) {
            Log.warn("Failed to load kits from MySQL: " + e.getMessage());
            throw new IllegalStateException("Shared storage data could not be loaded", e);
        }
        return out;
    }

    @Override
    public void saveKits(@Nonnull Map<String, KitModel> kits) {
        replaceMap(MapTable.KITS, kits, "kits");
    }

    @Override
    @Nonnull
    public Map<String, ShopModel> loadShops() {
        Map<String, ShopModel> out = new HashMap<>();
        if (!available) return out;
        try (Connection conn = open();
             PreparedStatement ps = conn.prepareStatement("SELECT name, json FROM hex_shops")) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString(1);
                    String json = rs.getString(2);
                    ShopModel model = gson.fromJson(json, ShopModel.class);
                    if (name == null || model == null) throw new IllegalStateException("Invalid shared record");
                    out.put(name, model);
                }
            }
        } catch (Exception e) {
            Log.warn("Failed to load shops from MySQL: " + e.getMessage());
            throw new IllegalStateException("Shared storage data could not be loaded", e);
        }
        return out;
    }

    @Override
    public void saveShops(@Nonnull Map<String, ShopModel> shops) {
        replaceMap(MapTable.SHOPS, shops, "shops");
    }

    @Override
    @Nonnull
    public Map<String, IpBanModel> loadIpBans() {
        Map<String, IpBanModel> out = new HashMap<>();
        if (!available) return out;
        try (Connection conn = open();
             PreparedStatement ps = conn.prepareStatement("SELECT ip, json FROM hex_ipbans")) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String ip = rs.getString(1);
                    String json = rs.getString(2);
                    IpBanModel model = gson.fromJson(json, IpBanModel.class);
                    if (ip == null || model == null) throw new IllegalStateException("Invalid shared record");
                    out.put(ip, model);
                }
            }
        } catch (Exception e) {
            Log.warn("Failed to load ip bans from MySQL: " + e.getMessage());
            throw new IllegalStateException("Shared storage data could not be loaded", e);
        }
        return out;
    }

    @Override
    public void saveIpBans(@Nonnull Map<String, IpBanModel> bans) {
        replaceMap(MapTable.IP_BANS, bans, "ip bans");
    }

    // Only these fixed statements may be used for full-map replacement.
    enum MapTable {
        WARPS("DELETE FROM hex_warps", "INSERT INTO hex_warps (name, json) VALUES (?, ?)"),
        KITS("DELETE FROM hex_kits", "INSERT INTO hex_kits (name, json) VALUES (?, ?)"),
        SHOPS("DELETE FROM hex_shops", "INSERT INTO hex_shops (name, json) VALUES (?, ?)"),
        IP_BANS("DELETE FROM hex_ipbans", "INSERT INTO hex_ipbans (ip, json) VALUES (?, ?)");

        final String deleteSql;
        final String insertSql;

        MapTable(String deleteSql, String insertSql) {
            this.deleteSql = deleteSql;
            this.insertSql = insertSql;
        }
    }

    private <T> void replaceMap(@Nonnull MapTable table,
                                @Nonnull Map<String, T> values,
                                @Nonnull String label) {
        if (!available) throw new IllegalStateException("MySQL is not writable");
        try (Connection conn = open()) {
            conn.setAutoCommit(false);
            try {
                try (Statement st = conn.createStatement()) {
                    st.executeUpdate(table.deleteSql);
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        table.insertSql)) {
                    for (Map.Entry<String, T> entry : values.entrySet()) {
                        ps.setString(1, entry.getKey());
                        ps.setString(2, gson.toJson(entry.getValue()));
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                conn.commit();
            } catch (Exception e) {
                try {
                    conn.rollback();
                } catch (Exception rollbackError) {
                    e.addSuppressed(rollbackError);
                }
                throw e;
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to save " + label + " to MySQL", e);
        }
    }

    @Override
    @Nonnull
    public AuctionHouseDataModel loadAuctionHouseData() {
        if (!available) return new AuctionHouseDataModel();
        try (Connection conn = open();
             PreparedStatement ps = conn.prepareStatement("SELECT json FROM hex_auctionhouse WHERE id = ?")) {
            ps.setString(1, "global");
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    AuctionHouseDataModel data = gson.fromJson(rs.getString(1), AuctionHouseDataModel.class);
                    if (data == null) throw new IllegalStateException("Null shared record");
                    return data;
                }
            }
        } catch (Exception e) {
            Log.warn("Failed to load auction house data from MySQL: " + e.getMessage());
            throw new IllegalStateException("Shared storage data could not be loaded", e);
        }
        return new AuctionHouseDataModel();
    }

    @Override
    public void saveAuctionHouseData(@Nonnull AuctionHouseDataModel data) {
        if (!available) throw new IllegalStateException("Auction storage is unavailable");
        try (Connection conn = open();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO hex_auctionhouse (id, json) VALUES (?, ?) ON DUPLICATE KEY UPDATE json = VALUES(json)")) {
            ps.setString(1, "global");
            ps.setString(2, gson.toJson(data));
            ps.executeUpdate();
        } catch (Exception e) {
            throw new IllegalStateException("Auction checkpoint failed in MysqlStorageBackend", e);
        }
    }

    @Override
    @Nonnull
    public StaffActivityLogDataModel loadStaffActivityLog() {
        if (!available) return new StaffActivityLogDataModel();
        try (Connection conn = open();
             PreparedStatement ps = conn.prepareStatement("SELECT json FROM hex_staff_activity WHERE id = ?")) {
            ps.setString(1, "global");
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    StaffActivityLogDataModel data = gson.fromJson(rs.getString(1), StaffActivityLogDataModel.class);
                    if (data == null) throw new IllegalStateException("Null shared record");
                    return data;
                }
            }
        } catch (Exception e) {
            Log.warn("Failed to load staff activity from MySQL: " + e.getMessage());
            throw new IllegalStateException("Shared storage data could not be loaded", e);
        }
        return new StaffActivityLogDataModel();
    }

    @Override
    public void saveStaffActivityLog(@Nonnull StaffActivityLogDataModel data) {
        if (!available) throw new IllegalStateException("MySQL is not writable");
        try (Connection conn = open();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO hex_staff_activity (id, json) VALUES (?, ?) ON DUPLICATE KEY UPDATE json = VALUES(json)")) {
            ps.setString(1, "global");
            ps.setString(2, gson.toJson(data));
            ps.executeUpdate();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to save staff activity to MySQL", e);
        }
    }

    @Override
    public void shutdown() {
        // no-op
    }
}

