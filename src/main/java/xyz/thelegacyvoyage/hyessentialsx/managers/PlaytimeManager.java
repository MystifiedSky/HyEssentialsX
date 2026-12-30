package xyz.thelegacyvoyage.hyessentialsx.managers;

import xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class PlaytimeManager {

    private static final long CHECKPOINT_INTERVAL_SECONDS = 60L;

    private final StorageManager storage;
    private final Map<UUID, Long> joinTimes = new ConcurrentHashMap<>();
    private final ScheduledExecutorService checkpointExecutor;

    private final java.util.function.LongSupplier clock;

    public PlaytimeManager(@Nonnull StorageManager storage) {
        this(storage, System::currentTimeMillis);
    }

    PlaytimeManager(StorageManager storage, java.util.function.LongSupplier clock) {
        this.clock = clock;
        this.storage = storage;
        this.checkpointExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "HyEssentialsX-Playtime");
            t.setDaemon(true);
            return t;
        });
        this.checkpointExecutor.scheduleAtFixedRate(
                this::checkpointActiveSessionsSafely,
                CHECKPOINT_INTERVAL_SECONDS,
                CHECKPOINT_INTERVAL_SECONDS,
                TimeUnit.SECONDS
        );
    }

    public synchronized void onJoin(@Nonnull UUID uuid) {
        long now = clock.getAsLong();
        if (joinTimes.putIfAbsent(uuid, now) != null) return;
        PlayerDataModel data = storage.getPlayerData(uuid);
        data.setLastJoinAt(now);
        storage.savePlayerDataAsync(uuid, data);
    }

    public synchronized void onQuit(@Nonnull UUID uuid) {
        Long joined = joinTimes.remove(uuid);
        if (joined == null) return;
        PlayerDataModel data = storage.getPlayerData(uuid);
        data.setPlaytimeSeconds(adjust(data.getPlaytimeSeconds(), elapsed(joined)));
        data.setLastJoinAt(0L);
        storage.savePlayerDataAsync(uuid, data);
    }

    private long elapsed(long start) {
        return Math.max(0L, (clock.getAsLong() - start) / 1000L);
    }

    private static long adjust(long base, long change) {
        base = Math.max(0L, base);
        if (change > Long.MAX_VALUE - base) return Long.MAX_VALUE;
        return Math.max(0L, base + change);
    }

    private AfkManager afk;
    public void bind(AfkManager afk) { this.afk = afk; }
    public long rewardSeconds(UUID id) {
        long total=getPlaytimeSeconds(id);
        return afk==null?total:afk.activeSeconds(id,total);
    }

    public synchronized long getPlaytimeSeconds(@Nonnull UUID uuid) {
        Long start = joinTimes.get(uuid);
        return adjust(storage.getPlayerData(uuid).getPlaytimeSeconds(), start == null ? 0 : elapsed(start));
    }

    public synchronized void setPlaytimeSeconds(@Nonnull UUID uuid, long seconds) {
        PlayerDataModel data = storage.getPlayerData(uuid);
        long now = clock.getAsLong();
        if (joinTimes.replace(uuid, now) != null) data.setLastJoinAt(now);
        data.setPlaytimeSeconds(Math.max(0L, seconds));
        storage.savePlayerDataAsync(uuid, data);
    }

    public synchronized void addPlaytimeSeconds(@Nonnull UUID uuid, long seconds) {
        if (seconds != 0) setPlaytimeSeconds(uuid, adjust(getPlaytimeSeconds(uuid), seconds));
    }

    public void shutdown() {
        checkpointExecutor.shutdownNow();
        checkpointActiveSessions();
    }

    private void checkpointActiveSessionsSafely() {
        try {
            checkpointActiveSessions();
        } catch (Exception ignored) {
        }
    }

    synchronized void checkpointActiveSessions() {
        for (var entry : joinTimes.entrySet()) {
            UUID uuid = entry.getKey();
            long joined = entry.getValue();
            long seconds = elapsed(joined);
            if (seconds == 0) continue;
            // Preserve the fractional second for the next checkpoint.
            long checkpoint = joined + seconds * 1000L;
            joinTimes.put(uuid, checkpoint);
            PlayerDataModel data = storage.getPlayerData(uuid);
            data.setPlaytimeSeconds(adjust(data.getPlaytimeSeconds(), seconds));
            data.setLastJoinAt(checkpoint);
            storage.savePlayerDataAsync(uuid, data);
        }
    }
}
