package xyz.thelegacyvoyage.hyessentialsx.managers;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel;
import xyz.thelegacyvoyage.hyessentialsx.storage.JsonStorageBackend;
import xyz.thelegacyvoyage.hyessentialsx.storage.SqliteStorageBackend;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class AuditRegressionTest {
    @TempDir Path dir;
    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();

    @Test void unavailableRecipientOrOverflowCannotConsumePaymentOrFee() throws Exception {
        StorageManager storage = new StorageManager(new JsonStorageBackend(dir));
        try {
            EconomyManager economy = new EconomyManager(storage, new ConfigManager(dir));
            economy.setBalance(a, 100);
            Path recipient = dir.resolve("players").resolve(b + ".json");
            Files.writeString(recipient, "{");
            assertFalse(economy.transfer(a, b, 30, 2));
            assertFalse(economy.tryDeposit(b, 5));
            assertEquals(100, economy.getBalance(a));
            assertEquals("{", Files.readString(recipient));
            Files.writeString(recipient, "{}");
            storage.reloadCaches();
            economy.setBalance(b, Long.MAX_VALUE - 5);
            assertFalse(economy.transfer(a, b, 10, 2));
            assertFalse(economy.tryDeposit(b, 10));
            assertEquals(100, economy.getBalance(a));
            assertEquals(Long.MAX_VALUE - 5, economy.getBalance(b));
            assertTrue(economy.transfer(a, b, 5, 2));
            storage.reloadCaches();
            assertEquals(93, economy.getBalance(a));
            assertEquals(Long.MAX_VALUE, economy.getBalance(b));
        } finally { storage.shutdown(); }
    }

    @Test void interruptedRewardIsNotAutomaticallyReplayed() {
        StorageManager storage = new StorageManager(new JsonStorageBackend(dir));
        try {
            var data = storage.getPlayerData(a);
            data.getRewardProgress().put("playtime:test", -1);
            assertTrue(storage.commitPlayers(Map.of(a, data)));
        } finally { storage.shutdown(); }
        StorageManager reopened = new StorageManager(new JsonStorageBackend(dir));
        try {
            assertNull(RewardDelivery.run(reopened, a, "playtime:test", List.of("first"), 0,
                    data -> fail("claimed interrupted reward"), command -> fail("replayed command")));
        } finally { reopened.shutdown(); }
    }

    @Test void nullPlayerRecordIsProtectedLikeMalformedJson() throws Exception {
        StorageManager storage = new StorageManager(new JsonStorageBackend(dir));
        Path file = dir.resolve("players").resolve(a + ".json");
        Files.writeString(file, "null");
        try {
            assertFalse(storage.isPlayerDataAvailable(a));
        } finally { storage.shutdown(); }
        assertEquals("null", Files.readString(file));
    }

    @Test void jsonJournalReplaysBothAccountsAfterInterruptedWrite() throws Exception {
        PlayerDataModel sender = new PlayerDataModel();
        PlayerDataModel recipient = new PlayerDataModel();
        sender.setBalance(70);
        recipient.setBalance(30);
        Path journal = dir.resolve("pending-accounts.json");
        Files.writeString(journal, new Gson().toJson(Map.of(a, sender, b, recipient)));
        var backend = new JsonStorageBackend(dir);
        assertEquals(70, backend.loadPlayerData(a).getBalance());
        assertEquals(30, backend.loadPlayerData(b).getBalance());
        assertFalse(Files.exists(journal));
        assertEquals(30, new JsonStorageBackend(dir).loadPlayerData(b).getBalance());
    }

    @Test void sqliteRollsBackRejectedPaymentAndCanRetry() throws Exception {
        Path db = dir.resolve("balances.db");
        StorageManager storage = new StorageManager(new SqliteStorageBackend(db));
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + db);
             var statement = connection.createStatement()) {
            EconomyManager economy = new EconomyManager(storage, new ConfigManager(dir));
            economy.setBalance(a, 100);
            economy.setBalance(b, 10);
            storage.flush();
            statement.execute("CREATE TRIGGER reject_credit BEFORE UPDATE ON hex_players WHEN NEW.uuid = '" + b +
                    "' BEGIN SELECT RAISE(ABORT, 'fixture'); END");
            assertFalse(economy.transfer(a, b, 20));
            assertEquals(100, economy.getBalance(a));
            storage.reloadCaches();
            assertEquals(100, economy.getBalance(a));
            assertEquals(10, economy.getBalance(b));
            statement.execute("DROP TRIGGER reject_credit");
            assertTrue(economy.transfer(a, b, 20));
            storage.reloadCaches();
            assertEquals(80, economy.getBalance(a));
            assertEquals(30, economy.getBalance(b));
        } finally { storage.shutdown(); }
    }

    @Test void onlineResetDeductionCheckpointAndReconnectUseOneClock() {
        StorageManager storage = new StorageManager(new JsonStorageBackend(dir));
        AtomicLong clock = new AtomicLong(1000);
        PlaytimeManager time = new PlaytimeManager(storage, clock::get);
        try {
            time.onJoin(a);
            clock.addAndGet(75_000);
            time.setPlaytimeSeconds(a, 0);
            assertEquals(0, time.getPlaytimeSeconds(a));
            clock.addAndGet(4700);
            time.addPlaytimeSeconds(a, -3);
            assertEquals(1, time.getPlaytimeSeconds(a));
            clock.addAndGet(1600);
            time.checkpointActiveSessions();
            clock.addAndGet(400);
            time.onQuit(a);
            time.onJoin(a);
            assertEquals(3, time.getPlaytimeSeconds(a));
        } finally { time.shutdown(); storage.shutdown(); }
    }

    @Test void failedSecondCommandRefundsAndResumesWithoutRepeatingFirst() {
        StorageManager storage = new StorageManager(new JsonStorageBackend(dir));
        try {
            EconomyManager economy = new EconomyManager(storage, new ConfigManager(dir));
            economy.setBalance(a, 100);
            var steps = List.of("first", "second");
            var seen = new ArrayList<String>();
            var pending = new CompletableFuture<Void>();
            var delivery = RewardDelivery.run(storage, a, "rank:test", steps, 10, data -> data.setRankupTier("test"),
                    cmd -> {
                        seen.add(cmd);
                        return cmd.equals("first") ? CompletableFuture.completedFuture(null) : pending;
                    });
            assertFalse(delivery.isDone());
            storage.unloadPlayer(a);
            storage.reloadCaches();
            assertNull(RewardDelivery.run(storage, a, "rank:test", steps, 10, data -> fail(), cmd -> fail()));
            pending.completeExceptionally(new IllegalStateException("fixture"));
            assertThrows(CompletionException.class, delivery::join);
            assertEquals(100, economy.getBalance(a));
            storage.reloadCaches();
            assertNotEquals("test", storage.getPlayerData(a).getRankupTier());
            RewardDelivery.run(storage, a, "rank:test", steps, 10, data -> data.setRankupTier("test"),
                    cmd -> { seen.add(cmd); return CompletableFuture.completedFuture(null); }).join();
            assertEquals(List.of("first", "second", "second"), seen);
            assertEquals(90, economy.getBalance(a));
            storage.reloadCaches();
            assertEquals("test", storage.getPlayerData(a).getRankupTier());
            assertTrue(storage.getPlayerData(a).getRewardProgress().isEmpty());
        } finally { storage.shutdown(); }
    }

    @Test void vanishFiltersOrdinaryViewersButAllowsSelfAndStaff() {
        VanishManager vanish = new VanishManager();
        vanish.setEnabled(b, true);
        assertFalse(vanish.visibleInList(a, b, false));
        assertTrue(vanish.visibleInList(b, b, false));
        assertTrue(vanish.visibleInList(a, b, true));
        vanish.clear(b);
        assertTrue(vanish.visibleInList(a, b, false));
    }

    @Test void reloadPreservesActiveHologramStateUntilRestart() throws Exception {
        ConfigManager config = new ConfigManager(dir);
        config.pinHologramStartupState();
        Path file = dir.resolve("config.json");
        var json = com.google.gson.JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        boolean active = config.isHologramsEnabled();
        json.getAsJsonObject("holograms").addProperty("enabled", !active);
        Files.writeString(file, json.toString());
        config.reload();
        assertEquals(active, config.isHologramsEnabled());
        assertTrue(config.isHologramRestartPending());
        assertEquals(!active, new ConfigManager(dir).isHologramsEnabled());
    }
}
