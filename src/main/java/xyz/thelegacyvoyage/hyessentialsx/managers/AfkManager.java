package xyz.thelegacyvoyage.hyessentialsx.managers;

import com.hypixel.hytale.math.vector.Transform;
import org.joml.Vector3d;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;
import xyz.thelegacyvoyage.hyessentialsx.util.Log;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class AfkManager {

    private static final double MOVE_EPSILON_SQ = 0.0001;

    private final ConfigManager config;
    private final ScheduledExecutorService scheduler;
    private final Map<UUID, Boolean> afkStatus = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> manualAfk = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastActivity = new ConcurrentHashMap<>();
    private final Map<UUID, Vector3d> lastPositions = new ConcurrentHashMap<>();
    private ScheduledFuture<?> task;

    private final Map<UUID,Long> idleStart = new ConcurrentHashMap<>();
    private final Set<UUID> warned = ConcurrentHashMap.newKeySet();
    private VanishManager vanish;
    public void vanish(VanishManager manager) { vanish=manager; }
    private NicknameManager names;
    public void names(NicknameManager names) { this.names=names; }
    private StorageManager storage;
    public void bind(StorageManager storage) { this.storage=storage; }

    private void finishIdle(UUID id) {
        warned.remove(id);
        Long start=idleStart.remove(id);
        if (start!=null && storage!=null) {
            var data=storage.getPlayerData(id);
            data.addIdle(System.currentTimeMillis()-start);
            storage.savePlayerDataAsync(id,data);
        }
    }

    public long activeSeconds(UUID id,long total) {
        if (!config.excludeIdleRewards() || storage==null) return total;
        long now=System.currentTimeMillis();
        long idle=storage.getPlayerData(id).idleMillis()+Math.max(0,now-idleStart.getOrDefault(id,now));
        return Math.max(0,total-idle/1000L);
    }

    public AfkManager(@Nonnull ConfigManager config) {
        this.config = config;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "HyEssentialsX-AFK");
            t.setDaemon(true);
            return t;
        });
    }

    public synchronized void start() {
        if (scheduler.isShutdown() || scheduler.isTerminated()) {
            return;
        }
        if (!config.isAfkEnabled()) {
            cancelTaskLocked();
            return;
        }
        ScheduledFuture<?> existing = task;
        if (existing != null && !existing.isCancelled() && !existing.isDone()) {
            return;
        }
        task = scheduler.scheduleAtFixedRate(this::tick, 5L, 5L, TimeUnit.SECONDS);
    }

    public synchronized void reload() {
        cancelTaskLocked();
        start();
    }

    public synchronized void shutdown() {
        cancelTaskLocked();
        scheduler.shutdownNow();
    }

    public void handleConnect(@Nonnull PlayerRef player) {
        UUID uuid = player.getUuid();
        lastActivity.put(uuid, System.currentTimeMillis());
        Vector3d pos = safePosition(player);
        if (pos != null) lastPositions.put(uuid, pos);
        finishIdle(uuid);
        afkStatus.remove(uuid);
        manualAfk.remove(uuid);
    }

    public void handleDisconnect(@Nonnull PlayerRef player) {
        UUID uuid = player.getUuid();
        lastActivity.remove(uuid);
        lastPositions.remove(uuid);
        finishIdle(uuid);
        afkStatus.remove(uuid);
        manualAfk.remove(uuid);
    }

    public void handleActivity(@Nonnull PlayerRef player) {
        UUID uuid = player.getUuid();
        lastActivity.put(uuid, System.currentTimeMillis());
        if (isAfk(uuid)) {
            clearAfk(player, config.isAfkAnnounceOnReturn());
        }
    }

    public boolean isAfk(@Nonnull UUID uuid) {
        return afkStatus.getOrDefault(uuid, false);
    }

    public void toggleAfk(@Nonnull PlayerRef player) {
        if (!config.isAfkEnabled()) return;
        UUID uuid = player.getUuid();
        if (isAfk(uuid)) {
            clearAfk(player, true);
        } else {
            setAfk(player, true, true);
        }
    }

    private void tick() {
        if (!config.isAfkEnabled()) return;
        long now = System.currentTimeMillis();
        int timeoutMs = Math.max(0, config.getAfkTimeoutSeconds()) * 1000;

        for (PlayerRef player : Universe.get().getPlayers()) {
            if (player == null) continue;
            var worldId = player.getWorldUuid();
            if (worldId == null) continue;
            var world = Universe.get().getWorld(worldId);
            if (world == null) continue;
            world.execute(() -> handlePlayerTick(player, now, timeoutMs));
        }
    }

    private void handlePlayerTick(@Nonnull PlayerRef player, long now, int timeoutMs) {
        UUID uuid = player.getUuid();
        Vector3d pos = safePosition(player);
        if (pos != null) {
            Vector3d last = lastPositions.get(uuid);
            if (last == null || moved(last, pos)) {
                lastPositions.put(uuid, pos);
                lastActivity.put(uuid, now);
                if (isAfk(uuid)) {
                    clearAfk(player, config.isAfkAnnounceOnReturn());
                }
                return;
            }
        }

        if (isAfk(uuid) && config.afkKickSeconds()>0 &&
            !xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(player,"hyessentialsx.afk.kick.bypass")) {
            long left=Math.max(30,config.afkKickSeconds())-(now-idleStart.getOrDefault(uuid,now))/1000;
            if (left<=0) player.getPacketHandler().disconnect(Messages.m(Messages.tr(player,"idle.kicked",Map.of())));
            else if (left<=30 && warned.add(uuid)) Messages.sendPrefixedKey(player,"idle.warn",Map.of("seconds",String.valueOf(left)));
        }
        if (timeoutMs > 0 && !isAfk(uuid)) {
            long lastSeen = lastActivity.getOrDefault(uuid, now);
            if (now - lastSeen >= timeoutMs) {
                setAfk(player, false, config.isAfkAnnounceOnAuto());
            }
        }
    }

    private void setAfk(@Nonnull PlayerRef player, boolean manual, boolean announce) {
        UUID uuid = player.getUuid();
        idleStart.putIfAbsent(uuid,System.currentTimeMillis());
        afkStatus.put(uuid, true);
        if (names!=null) names.applyDisplayName(player);
        manualAfk.put(uuid, manual);
        lastActivity.put(uuid, System.currentTimeMillis());
        if (announce && (vanish==null || !vanish.isEnabled(uuid)) && (manual ? config.isAfkAnnounceOnManual() : config.isAfkAnnounceOnAuto())) {
            broadcast(config.getAfkMessage().replace("{player}", player.getUsername()));
        }
    }

    private void clearAfk(@Nonnull PlayerRef player, boolean announce) {
        UUID uuid = player.getUuid();
        finishIdle(uuid);
        afkStatus.remove(uuid);
        manualAfk.remove(uuid);
        lastActivity.put(uuid, System.currentTimeMillis());
        if (names!=null) names.applyDisplayName(player);
        if (announce && (vanish==null || !vanish.isEnabled(uuid))) {
            broadcast(config.getAfkBackMessage().replace("{player}", player.getUsername()));
        }
    }

    private void broadcast(@Nonnull String message) {
        for (PlayerRef target : Universe.get().getPlayers()) {
            Messages.send(target, message);
        }
    }

    private Vector3d safePosition(@Nonnull PlayerRef player) {
        try {
            Transform transform = player.getTransform();
            if (transform == null) return null;
            Vector3d pos = transform.getPosition();
            if (pos == null) return null;
            return new Vector3d(pos.x(), pos.y(), pos.z());
        } catch (Throwable t) {
            Log.warn("AFK position check failed: " + t.getMessage());
            return null;
        }
    }

    private boolean moved(@Nonnull Vector3d last, @Nonnull Vector3d current) {
        double dx = current.x() - last.x();
        double dy = current.y() - last.y();
        double dz = current.z() - last.z();
        return (dx * dx + dy * dy + dz * dz) > MOVE_EPSILON_SQ;
    }

    private void cancelTaskLocked() {
        ScheduledFuture<?> existing = task;
        task = null;
        if (existing != null) {
            existing.cancel(false);
        }
    }
}

