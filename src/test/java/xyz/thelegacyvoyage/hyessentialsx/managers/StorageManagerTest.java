package xyz.thelegacyvoyage.hyessentialsx.managers;

import com.google.gson.Gson;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import xyz.thelegacyvoyage.hyessentialsx.models.AuctionHouseDataModel;
import xyz.thelegacyvoyage.hyessentialsx.models.HomeModel;
import xyz.thelegacyvoyage.hyessentialsx.models.IpBanModel;
import xyz.thelegacyvoyage.hyessentialsx.models.KitModel;
import xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopModel;
import xyz.thelegacyvoyage.hyessentialsx.models.StaffActivityLogDataModel;
import xyz.thelegacyvoyage.hyessentialsx.models.WarpModel;
import xyz.thelegacyvoyage.hyessentialsx.storage.StorageBackend;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StorageManagerTest {

    private StorageManager storage;

    @AfterEach
    void tearDown() {
        if (storage != null) {
            storage.shutdown();
        }
    }

    @Test
    void savePlayerDataAsyncSnapshotsStateAtSubmissionTime() throws Exception {
        BlockingBackend backend = new BlockingBackend();
        storage = new StorageManager(backend);

        UUID uuid = UUID.randomUUID();
        PlayerDataModel data = storage.getPlayerData(uuid);
        data.setLastKnownName("before");
        data.getCommandCooldowns().put("home", 1L);

        backend.blockNextSave();
        storage.savePlayerDataAsync(uuid, data);
        assertTrue(backend.awaitSaveStarted());

        data.setLastKnownName("after");
        data.getCommandCooldowns().put("warp", 2L);

        backend.releaseBlockedSave();
        storage.flush();

        PlayerDataModel saved = backend.getStoredPlayer(uuid);
        assertEquals("before", saved.getLastKnownName());
        assertTrue(saved.getCommandCooldowns().containsKey("home"));
        assertFalse(saved.getCommandCooldowns().containsKey("warp"));
    }

    @Test
    void reloadCachesWaitsForQueuedWritesBeforeClearingPlayerCache() throws Exception {
        BlockingBackend backend = new BlockingBackend();
        storage = new StorageManager(backend);

        UUID uuid = UUID.randomUUID();
        PlayerDataModel data = storage.getPlayerData(uuid);
        data.setLastKnownName("persisted");

        backend.blockNextSave();
        storage.savePlayerDataAsync(uuid, data);
        assertTrue(backend.awaitSaveStarted());

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> reloadFuture = executor.submit(storage::reloadCaches);
            assertThrows(TimeoutException.class, () -> reloadFuture.get(150L, TimeUnit.MILLISECONDS));

            backend.releaseBlockedSave();
            reloadFuture.get(5L, TimeUnit.SECONDS);

            PlayerDataModel reloaded = storage.getPlayerData(uuid);
            assertEquals("persisted", reloaded.getLastKnownName());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void failedPlayerLoadDoesNotOverwriteStoredData() {
        FailingLoadBackend backend = new FailingLoadBackend();
        storage = new StorageManager(backend);

        UUID uuid = UUID.randomUUID();
        PlayerDataModel data = storage.getPlayerData(uuid);
        data.setLastKnownName("replacement");
        data.setPlaytimeSeconds(0L);
        data.getHomes().put("base", new HomeModel("base", null, "default", 1.0, 2.0, 3.0, 0.0F, 0.0F));

        storage.savePlayerDataAsync(uuid, data);
        storage.flush();
        storage.shutdown();
        storage = null;

        assertNull(backend.savedPlayer);
    }

    @Test
    void playtimeShutdownCheckpointsActiveSession() throws Exception {
        BlockingBackend backend = new BlockingBackend();
        storage = new StorageManager(backend);
        PlaytimeManager playtime = new PlaytimeManager(storage);

        UUID uuid = UUID.randomUUID();
        playtime.onJoin(uuid);
        Thread.sleep(1100L);
        playtime.shutdown();
        storage.flush();

        assertTrue(storage.getPlayerData(uuid).getPlaytimeSeconds() >= 1L);
    }

    @Test
    void bulkReportUsesOneScanAndOverlaysCachedAccounts() {
        UUID cachedId = UUID.randomUUID();
        UUID offlineId = UUID.randomUUID();
        int[] scans = {0};
        int[] singleReads = {0};
        BlockingBackend backend = new BlockingBackend() {
            @Override public void forEachPlayerData(java.util.function.BiConsumer<UUID, PlayerDataModel> consumer) {
                scans[0]++;
                PlayerDataModel first = new PlayerDataModel();
                first.setLastKnownName("stored");
                first.setBalance(10L);
                consumer.accept(cachedId, first);
                PlayerDataModel second = new PlayerDataModel();
                second.setLastKnownName("offline");
                second.setBalance(20L);
                consumer.accept(offlineId, second);
            }
            @Override public PlayerDataModel loadPlayerData(UUID id) {
                singleReads[0]++;
                return new PlayerDataModel();
            }
            @Override public Set<UUID> listPlayerIds() {
                throw new AssertionError("Bulk reports must not list then load every account");
            }
        };
        storage = new StorageManager(backend);
        assertEquals(1, scans[0]);
        assertEquals(0, singleReads[0]);
        assertEquals(cachedId, storage.resolvePlayerIdByName("stored"));
        storage.getPlayerData(cachedId).setBalance(99L);
        Map<UUID, Long> balances = new HashMap<>();
        storage.forEachPlayerDataSnapshot((id, data) -> balances.put(id, data.getBalance()));
        assertEquals(2, scans[0]);
        assertEquals(1, singleReads[0]);
        assertEquals(99L, balances.get(cachedId));
        assertEquals(20L, balances.get(offlineId));
    }

    private static class BlockingBackend implements StorageBackend {

        private static final Gson GSON = new Gson();

        private final Map<UUID, PlayerDataModel> players = new HashMap<>();
        private volatile CountDownLatch saveStarted = new CountDownLatch(0);
        private volatile CountDownLatch allowSave = new CountDownLatch(0);

        void blockNextSave() {
            saveStarted = new CountDownLatch(1);
            allowSave = new CountDownLatch(1);
        }

        boolean awaitSaveStarted() throws InterruptedException {
            return saveStarted.await(5L, TimeUnit.SECONDS);
        }

        void releaseBlockedSave() {
            allowSave.countDown();
        }

        @Override
        public PlayerDataModel loadPlayerData(UUID uuid) {
            PlayerDataModel data = players.get(uuid);
            return data == null ? new PlayerDataModel() : copy(data);
        }

        @Override
        public void savePlayerData(UUID uuid, PlayerDataModel data) {
            saveStarted.countDown();
            try {
                allowSave.await(5L, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
            players.put(uuid, copy(data));
        }

        PlayerDataModel getStoredPlayer(UUID uuid) {
            PlayerDataModel data = players.get(uuid);
            if (data == null) {
                return new PlayerDataModel();
            }
            return copy(data);
        }

        @Override
        public Set<UUID> listPlayerIds() {
            return Set.copyOf(players.keySet());
        }

        @Override
        public Map<String, WarpModel> loadWarps() {
            return Map.of();
        }

        @Override
        public void saveWarps(Map<String, WarpModel> warps) {}

        @Override
        public Map<String, KitModel> loadKits() {
            return Map.of();
        }

        @Override
        public void saveKits(Map<String, KitModel> kits) {}

        @Override
        public Map<String, ShopModel> loadShops() {
            return Map.of();
        }

        @Override
        public void saveShops(Map<String, ShopModel> shops) {}

        @Override
        public Map<String, IpBanModel> loadIpBans() {
            return Map.of();
        }

        @Override
        public void saveIpBans(Map<String, IpBanModel> bans) {}

        @Override
        public AuctionHouseDataModel loadAuctionHouseData() {
            return new AuctionHouseDataModel();
        }

        @Override
        public void saveAuctionHouseData(AuctionHouseDataModel data) {}

        @Override
        public StaffActivityLogDataModel loadStaffActivityLog() {
            return new StaffActivityLogDataModel();
        }

        @Override
        public void saveStaffActivityLog(StaffActivityLogDataModel data) {}

        @Override
        public void shutdown() {}

        private PlayerDataModel copy(PlayerDataModel data) {
            if (data == null) {
                return null;
            }
            return GSON.fromJson(GSON.toJson(data), PlayerDataModel.class);
        }
    }

    private static final class FailingLoadBackend extends BlockingBackend {
        private PlayerDataModel savedPlayer;

        @Override
        public PlayerDataModel loadPlayerData(UUID uuid) {
            return null;
        }

        @Override
        public void savePlayerData(UUID uuid, PlayerDataModel data) {
            savedPlayer = data;
        }
    }
}
