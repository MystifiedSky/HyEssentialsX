package xyz.thelegacyvoyage.hyessentialsx.managers;

import org.joml.Vector3d;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class WorldBorderManager {

    private static final long WARNING_COOLDOWN_MS = 3000L;
    private static final long EXPANSION_CHECK_COOLDOWN_MS = 1000L;

    private final ConfigManager config;
    private final Map<UUID, Long> lastWarningMs = new ConcurrentHashMap<>();
    private long lastExpansionCheckMs = 0L;

    public WorldBorderManager(@Nonnull ConfigManager config) {
        this.config = config;
    }

    public boolean round() { return config.roundBorder(); }
    public void shape(boolean round,int x,int z,int r) { config.setBorderShape(round,x,z,r); }
    public boolean isEnabled() {
        return config.isWorldBorderEnabled();
    }

    public void setEnabled(boolean enabled) {
        config.setWorldBorderEnabled(enabled);
    }

    public int radius() {
        return config.getWorldBorderRadius();
    }

    public int centerX() {
        return config.getWorldBorderCenterX();
    }

    public int centerZ() {
        return config.getWorldBorderCenterZ();
    }

    public void setRadius(int radius) {
        config.setWorldBorderRadius(radius);
    }

    public void setCenter(int x, int z) {
        config.setWorldBorderCenter(x, z);
    }

    public boolean isOutside(@Nonnull Vector3d position) {
        int radius = radius();
        if (config.roundBorder()) return Math.hypot(position.x()-centerX(),position.z()-centerZ())>radius;
        return Math.abs(position.x() - centerX()) > radius
                || Math.abs(position.z() - centerZ()) > radius;
    }

    @Nonnull
    public Vector3d clampInside(@Nonnull Vector3d position) {
        int radius = radius();
        int padding = Math.min(config.getWorldBorderTeleportPadding(), Math.max(0, radius - 1));
        if (config.roundBorder()) {
            double x=position.x()-centerX(),z=position.z()-centerZ();
            double scale=(radius-padding)/Math.max(radius-padding,Math.hypot(x,z));
            return new Vector3d(centerX()+x*scale,position.y(),centerZ()+z*scale);
        }
        double minX = (double) centerX() - radius + padding;
        double maxX = (double) centerX() + radius - padding;
        double minZ = (double) centerZ() - radius + padding;
        double maxZ = (double) centerZ() + radius - padding;
        return new Vector3d(
                clamp(position.x(), minX, maxX),
                position.y(),
                clamp(position.z(), minZ, maxZ)
        );
    }

    public boolean shouldWarn(@Nonnull UUID playerId) {
        long now = System.currentTimeMillis();
        Long previous = lastWarningMs.get(playerId);
        if (previous != null && now - previous < WARNING_COOLDOWN_MS) {
            return false;
        }
        lastWarningMs.put(playerId, now);
        return true;
    }

    public void clearWarningState() {
        lastWarningMs.clear();
    }

    public synchronized void tickExpansion() {
        if (!config.isWorldBorderExpansionEnabled()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastExpansionCheckMs < EXPANSION_CHECK_COOLDOWN_MS) {
            return;
        }
        lastExpansionCheckMs = now;

        long intervalMs = config.getWorldBorderExpansionIntervalSeconds() * 1000L;
        long lastRunAtMs = config.getWorldBorderExpansionLastRunAtMs();
        if (lastRunAtMs <= 0L) {
            config.setWorldBorderExpansionState(radius(), now);
            return;
        }
        if (now - lastRunAtMs < intervalMs) {
            return;
        }

        int radius = radius();
        int amount = config.getWorldBorderExpansionAmount();
        int maxRadius = config.getWorldBorderExpansionMaxRadius();
        long nextRunAtMs = lastRunAtMs;
        boolean changed = false;
        while (now - nextRunAtMs >= intervalMs) {
            if (maxRadius > 0 && radius >= maxRadius) {
                break;
            }
            long expanded = (long) radius + amount;
            radius = maxRadius > 0 ? (int) Math.min(maxRadius, expanded) : (int) Math.min(Integer.MAX_VALUE, expanded);
            nextRunAtMs += intervalMs;
            changed = true;
            if (radius >= Integer.MAX_VALUE) {
                break;
            }
        }
        if (changed) {
            config.setWorldBorderExpansionState(radius, nextRunAtMs);
        }
    }

    private static double clamp(double value, double min, double max) {
        if (value < min) return min;
        if (value > max) return max;
        return value;
    }
}
