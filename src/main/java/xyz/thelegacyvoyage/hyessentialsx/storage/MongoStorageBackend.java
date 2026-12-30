package xyz.thelegacyvoyage.hyessentialsx.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.ReplaceOptions;
import org.bson.Document;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class MongoStorageBackend implements StorageBackend {

    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final MongoClient client;
    private final MongoCollection<Document> playersCollection;
    private final MongoCollection<Document> accountJournal;
    private boolean pendingTransaction;
    private final MongoCollection<Document> warpsCollection;
    private final MongoCollection<Document> kitsCollection;
    private final MongoCollection<Document> shopsCollection;
    private final MongoCollection<Document> ipBansCollection;
    private final MongoCollection<Document> auctionHouseCollection;
    private final MongoCollection<Document> staffActivityCollection;

    public MongoStorageBackend(@Nonnull String uri,
                               @Nonnull String databaseName,
                               @Nonnull String collectionPrefix) {
        String prefix = sanitizeCollectionPrefix(collectionPrefix);
        this.client = MongoClients.create(uri);
        MongoDatabase database = client.getDatabase(databaseName);
        this.playersCollection = database.getCollection(prefix + "players");
        this.warpsCollection = database.getCollection(prefix + "warps");
        this.kitsCollection = database.getCollection(prefix + "kits");
        this.shopsCollection = database.getCollection(prefix + "shops");
        this.ipBansCollection = database.getCollection(prefix + "ipbans");
        this.auctionHouseCollection = database.getCollection(prefix + "auctionhouse");
        this.staffActivityCollection = database.getCollection(prefix + "staff_activity");
        accountJournal = database.getCollection(prefix + "account_journal");
        try {
            pendingTransaction = true;
            replayAccounts();
            ensureIndexes();
        } catch (RuntimeException failure) {
            client.close();
            throw failure;
        }
    }

    private void ensureIndexes() {
        try {
            playersCollection.createIndex(Indexes.ascending("uuid"));
            warpsCollection.createIndex(Indexes.ascending("name"));
            kitsCollection.createIndex(Indexes.ascending("name"));
            shopsCollection.createIndex(Indexes.ascending("name"));
            ipBansCollection.createIndex(Indexes.ascending("ip"));
            auctionHouseCollection.createIndex(Indexes.ascending("id"));
            staffActivityCollection.createIndex(Indexes.ascending("id"));
        } catch (Exception e) {
            Log.warn("Failed to ensure MongoDB indexes: " + e.getMessage());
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
        try {
            Document document = playersCollection.find(Filters.eq("uuid", uuid.toString())).first();
            if (document == null) {
                return new PlayerDataModel();
            }
            String json = document.getString("json");
            if (json == null || json.isBlank()) return null;
            PlayerDataModel loaded = gson.fromJson(json, PlayerDataModel.class);
            return loaded;
        } catch (Exception e) {
            Log.warn("Failed to load player data from MongoDB for " + uuid + ": " + e.getMessage());
            return null;
        }
    }

    @Override
    public synchronized void commitAccounts(Map<UUID, PlayerDataModel> accounts) {
        replayAccounts();
        List<Document> writes = new ArrayList<>();
        accounts.forEach((id, data) -> writes.add(new Document("uuid", id.toString()).append("json", gson.toJson(data))));
        // Single-writer journal also works with standalone MongoDB installations.
        accountJournal.insertOne(new Document("_id", "pending").append("writes", writes));
        pendingTransaction = true;
        try {
            replayAccounts();
        } catch (RuntimeException failure) {
            Log.error("Account transaction committed. MongoDB replay pending.", failure);
        }
    }

    private void replayAccounts() {
        if (!pendingTransaction) return;
        Document pending = accountJournal.find(Filters.eq("_id", "pending")).first();
        if (pending != null) {
            for (Document doc : pending.getList("writes", Document.class)) {
                playersCollection.replaceOne(Filters.eq("uuid", doc.getString("uuid")), doc,
                        new ReplaceOptions().upsert(true));
            }
            accountJournal.deleteOne(Filters.eq("_id", "pending"));
        }
        pendingTransaction = false;
    }

    @Override
    public synchronized void savePlayerData(@Nonnull UUID uuid, @Nonnull PlayerDataModel data) {
        try {
            replayAccounts();
            Document document = new Document("uuid", uuid.toString())
                    .append("json", gson.toJson(data));
            playersCollection.replaceOne(
                    Filters.eq("uuid", uuid.toString()),
                    document,
                    new ReplaceOptions().upsert(true)
            );
        } catch (Exception e) {
            throw new IllegalStateException("Failed to save player data to MongoDB for " + uuid, e);
        }
    }

    @Override
    public void forEachPlayerData(java.util.function.BiConsumer<UUID, PlayerDataModel> consumer) {
        try (var cursor = playersCollection.find().projection(Projections.include("uuid", "json"))
                .batchSize(256).iterator()) {
            while (cursor.hasNext()) {
                Document document = cursor.next();
                UUID id;
                PlayerDataModel data;
                try {
                    id = UUID.fromString(document.getString("uuid"));
                    data = gson.fromJson(document.getString("json"), PlayerDataModel.class);
                    if (data == null) continue;
                } catch (RuntimeException invalid) {
                    Log.warn("Skipping invalid MongoDB player record during report scan: " + invalid.getMessage());
                    continue;
                }
                consumer.accept(id, data);
            }
        } catch (Exception failure) {
            throw new IllegalStateException("MongoDB player report scan failed", failure);
        }
    }

    @Override
    @Nonnull
    public Set<UUID> listPlayerIds() {
        Set<UUID> ids = new HashSet<>();
        try {
            for (Document document : playersCollection.find().projection(Projections.include("uuid"))) {
                String raw = document.getString("uuid");
                if (raw == null || raw.isBlank()) continue;
                try {
                    ids.add(UUID.fromString(raw));
                } catch (IllegalArgumentException ignored) {
                }
            }
        } catch (Exception e) {
            Log.warn("Failed to list player ids from MongoDB: " + e.getMessage());
        }
        return ids;
    }

    @Override
    @Nonnull
    public Map<String, WarpModel> loadWarps() {
        return loadNamedCollection(warpsCollection, "name", WarpModel.class);
    }

    @Override
    public void saveWarps(@Nonnull Map<String, WarpModel> warps) {
        saveNamedCollection(warpsCollection, "name", warps);
    }

    @Override
    @Nonnull
    public Map<String, KitModel> loadKits() {
        return loadNamedCollection(kitsCollection, "name", KitModel.class);
    }

    @Override
    public void saveKits(@Nonnull Map<String, KitModel> kits) {
        saveNamedCollection(kitsCollection, "name", kits);
    }

    @Override
    @Nonnull
    public Map<String, ShopModel> loadShops() {
        return loadNamedCollection(shopsCollection, "name", ShopModel.class);
    }

    @Override
    public void saveShops(@Nonnull Map<String, ShopModel> shops) {
        saveNamedCollection(shopsCollection, "name", shops);
    }

    @Override
    @Nonnull
    public Map<String, IpBanModel> loadIpBans() {
        return loadNamedCollection(ipBansCollection, "ip", IpBanModel.class);
    }

    @Override
    public void saveIpBans(@Nonnull Map<String, IpBanModel> bans) {
        saveNamedCollection(ipBansCollection, "ip", bans);
    }

    @Override
    @Nonnull
    public AuctionHouseDataModel loadAuctionHouseData() {
        try {
            Document document = auctionHouseCollection.find(Filters.eq("id", "global")).first();
            if (document == null) return new AuctionHouseDataModel();
            String json = document.getString("json");
            if (json == null || json.isBlank()) throw new IllegalStateException("Missing shared record payload");
            AuctionHouseDataModel loaded = gson.fromJson(json, AuctionHouseDataModel.class);
            if (loaded == null) throw new IllegalStateException("Null shared record");
            return loaded;
        } catch (Exception e) {
            Log.warn("Failed to load auction house data from MongoDB: " + e.getMessage());
            throw new IllegalStateException("Shared storage data could not be loaded", e);
        }
    }

    @Override
    public void saveAuctionHouseData(@Nonnull AuctionHouseDataModel data) {
        try {
            Document document = new Document("id", "global").append("json", gson.toJson(data));
            auctionHouseCollection.replaceOne(
                    Filters.eq("id", "global"),
                    document,
                    new ReplaceOptions().upsert(true)
            );
        } catch (Exception e) {
            throw new IllegalStateException("Auction checkpoint failed in MongoStorageBackend", e);
        }
    }

    @Override
    @Nonnull
    public StaffActivityLogDataModel loadStaffActivityLog() {
        try {
            Document document = staffActivityCollection.find(Filters.eq("id", "global")).first();
            if (document == null) return new StaffActivityLogDataModel();
            String json = document.getString("json");
            if (json == null || json.isBlank()) throw new IllegalStateException("Missing shared record payload");
            StaffActivityLogDataModel loaded = gson.fromJson(json, StaffActivityLogDataModel.class);
            if (loaded == null) throw new IllegalStateException("Null shared record");
            return loaded;
        } catch (Exception e) {
            Log.warn("Failed to load staff activity from MongoDB: " + e.getMessage());
            throw new IllegalStateException("Shared storage data could not be loaded", e);
        }
    }

    @Override
    public void saveStaffActivityLog(@Nonnull StaffActivityLogDataModel data) {
        try {
            Document document = new Document("id", "global").append("json", gson.toJson(data));
            staffActivityCollection.replaceOne(
                    Filters.eq("id", "global"),
                    document,
                    new ReplaceOptions().upsert(true)
            );
        } catch (Exception e) {
            throw new IllegalStateException("Failed to save staff activity to MongoDB", e);
        }
    }

    @Override
    public void shutdown() {
        try {
            client.close();
        } catch (Exception e) {
            Log.warn("Failed to close MongoDB client: " + e.getMessage());
        }
    }

    @Nonnull
    private <T> Map<String, T> loadNamedCollection(@Nonnull MongoCollection<Document> collection,
                                                   @Nonnull String keyField,
                                                   @Nonnull Class<T> type) {
        Map<String, T> out = new HashMap<>();
        try {
            Document pointer = collection.find(Filters.eq("_id", "__hex_snapshot")).first();
            String generation = pointer == null ? null : pointer.getString("current");
            if (pointer != null && generation == null) throw new IllegalStateException("Invalid snapshot pointer");
            var filter = generation == null ? Filters.exists("_hexGeneration", false)
                    : Filters.eq("_hexGeneration", generation);
            for (Document document : collection.find(filter)) {
                String key = document.getString(keyField);
                T parsed = gson.fromJson(document.getString("json"), type);
                if (key == null || key.isBlank() || parsed == null || out.put(key, parsed) != null) {
                    throw new IllegalStateException("Invalid or duplicate shared record");
                }
            }
            if (pointer != null && out.size() != pointer.getInteger("count")) {
                throw new IllegalStateException("Incomplete MongoDB snapshot");
            }
        } catch (Exception e) {
            Log.warn("Failed to load data from MongoDB collection '" + collection.getNamespace().getCollectionName()
                    + "': " + e.getMessage());
            throw new IllegalStateException("Shared storage data could not be loaded", e);
        }
        return out;
    }

    private <T> void saveNamedCollection(@Nonnull MongoCollection<Document> collection,
                                         @Nonnull String keyField,
                                         @Nonnull Map<String, T> values) {
        try {
            // One row per value avoids MongoDB's per-document size limit on a whole shop catalogue.
            String generation = UUID.randomUUID().toString();
            List<Document> staged = new ArrayList<>(values.size());
            values.forEach((key, value) -> staged.add(new Document("_hexGeneration", generation)
                    .append(keyField, key).append("json", gson.toJson(value))));
            var pointerId = Filters.eq("_id", "__hex_snapshot");
            Document old = collection.find(pointerId).first();
            String current = old == null ? null : old.getString("current");
            if (!staged.isEmpty()) collection.insertMany(staged);
            Document replacement = new Document("_id", "__hex_snapshot").append("current", generation)
                    .append("previous", current).append("count", staged.size());
            if (old == null) {
                collection.insertOne(replacement);
            } else {
                var expected = Filters.and(pointerId, Filters.eq("current", current));
                if (collection.replaceOne(expected, replacement).getMatchedCount() != 1) {
                    throw new IllegalStateException("Concurrent MongoDB snapshot update");
                }
                String obsolete = old.getString("previous");
                if (obsolete != null && !obsolete.equals(current) && !obsolete.equals(generation)) {
                    collection.deleteMany(Filters.eq("_hexGeneration", obsolete));
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to save data to " + collection.getNamespace(), e);
        }
    }

    @Nonnull
    private static String sanitizeCollectionPrefix(@Nullable String raw) {
        String prefix = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (prefix.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(prefix.length());
        for (int i = 0; i < prefix.length(); i++) {
            char c = prefix.charAt(i);
            boolean valid = (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9')
                    || c == '_';
            out.append(valid ? c : '_');
        }
        return out.toString();
    }
}
