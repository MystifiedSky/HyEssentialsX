package xyz.thelegacyvoyage.hyessentialsx.managers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import xyz.thelegacyvoyage.hyessentialsx.storage.JsonStorageBackend;
import xyz.thelegacyvoyage.hyessentialsx.models.WarpModel;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class StorageFailureProtectionTest {
    @TempDir Path folder;

    @Test void corruptSharedFilesSurviveReloadAndShutdown() throws Exception {
        List<String> files = List.of("warps.json", "kits.json", "shops.json", "ipbans.json",
                "auctionhouse.json", "staff_activity.json");
        for (String file : files) Files.writeString(folder.resolve(file), "{broken");
        StorageManager storage = new StorageManager(new JsonStorageBackend(folder));
        storage.reloadCaches();
        storage.shutdown();
        for (String file : files) assertEquals("{broken", Files.readString(folder.resolve(file)), file);
    }

    @Test void reloadPreservesLastGoodCacheAndSuccessfulRecoveryAllowsDeletion() throws Exception {
        Files.writeString(folder.resolve("warps.json"), "{\"spawn\":{}}");
        StorageManager storage = new StorageManager(new JsonStorageBackend(folder));
        assertNotNull(storage.getWarp("spawn"));
        Files.writeString(folder.resolve("warps.json"), "{broken");
        storage.reloadCaches();
        assertNotNull(storage.getWarp("spawn"));
        Files.writeString(folder.resolve("warps.json"), "{\"spawn\":{}}");
        storage.reloadCaches();
        assertTrue(storage.deleteWarp("spawn"));
        storage.flush();
        storage.shutdown();
        assertTrue(new JsonStorageBackend(folder).loadWarps().isEmpty());
    }

    @Test void missingAndEmptyDatasetsRemainWritable() throws Exception {
        StorageManager storage = new StorageManager(new JsonStorageBackend(folder));
        storage.shutdown();
        assertEquals("{}", Files.readString(folder.resolve("warps.json")).trim());
    }

    @Test void reportSnapshotsDoNotRetainOrRewriteOfflinePlayers() throws Exception {
        UUID id = UUID.randomUUID();
        Path players = Files.createDirectories(folder.resolve("players"));
        Path record = players.resolve(id + ".json");
        String original = "{\"lastKnownName\":\"report-only\"}";
        Files.writeString(record, original);
        StorageManager storage = new StorageManager(new JsonStorageBackend(folder));
        assertNotNull(storage.getPlayerDataSnapshot(id));
        storage.shutdown();
        assertEquals(original, Files.readString(record));
    }

    @Test void readinessReportsFailedPlayerReads() throws Exception {
        UUID id = UUID.randomUUID();
        Files.createDirectories(folder.resolve("players"));
        Files.writeString(folder.resolve("players").resolve(id + ".json"), "{broken");
        StorageManager storage = new StorageManager(new JsonStorageBackend(folder));
        assertFalse(storage.isPlayerDataAvailable(id));
        assertNull(storage.getPlayerDataSnapshot(id));
        storage.shutdown();
    }
}
