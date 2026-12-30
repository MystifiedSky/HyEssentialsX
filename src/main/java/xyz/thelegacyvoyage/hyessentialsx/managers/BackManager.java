package xyz.thelegacyvoyage.hyessentialsx.managers;

import xyz.thelegacyvoyage.hyessentialsx.models.BackPointModel;
import xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.*;

public final class BackManager {
    private final StorageManager storage;
    public BackManager(StorageManager storage) { this.storage = storage; }

    /** Snapshot the origin now and publish it only after the move was accepted. */
    public Runnable capture(String cause, com.hypixel.hytale.server.core.universe.PlayerRef player, String world) {
        var transform = player.getTransform();
        if (world == null || transform == null || transform.getPosition() == null) return () -> {};
        var pos = new org.joml.Vector3d(transform.getPosition());
        var rotation = transform.getRotation();
        float yaw = rotation == null ? 0 : rotation.y();
        float pitch = rotation == null ? 0 : rotation.x();
        UUID id = player.getUuid();
        return () -> recordLocation(cause, id, world, pos.x(), pos.y(), pos.z(), yaw, pitch);
    }

    public synchronized void recordLocation(String cause, UUID id, String world, double x, double y, double z, float yaw, float pitch) {
        if (!isFiniteLocation(x,y,z,yaw,pitch)) return;
        var point = new BackPointModel(world,x,y,z,yaw,pitch,System.currentTimeMillis());
        point.setCause(cause);
        var data = storage.getPlayerData(id);
        data.setBackHistory(push(data.getBackHistory(), point));
        storage.savePlayerDataAsync(id, data);
    }

    static List<BackPointModel> push(List<BackPointModel> previous, BackPointModel point) {
        var items = new ArrayList<>(previous);
        items.addFirst(point);
        while (items.size() > 20) {
            int last = items.size()-1;
            if ("death".equals(items.get(last).getCause()) &&
                    items.subList(0,last).stream().noneMatch(p -> "death".equals(p.getCause()))) last--;
            items.remove(last);
        }
        return items;
    }

    public void recordDeath(UUID id, String world, double x,double y,double z,float yaw,float pitch) {
        recordLocation("death",id,world,x,y,z,yaw,pitch);
    }

    public List<BackPointModel> history(UUID id) { return storage.getPlayerData(id).getBackHistory(); }

    @Nullable
    public BackPointModel select(UUID id, String selector) {
        var entries = history(id);
        for (int i=0; i<entries.size(); i++) {
            var entry = entries.get(i);
            if (selector.equals(String.valueOf(i+1)) || selector.equalsIgnoreCase(entry.getCause())) return entry;
        }
        return null;
    }

    public synchronized void consume(UUID id, BackPointModel point) {
        var data = storage.getPlayerData(id);
        var entries = new ArrayList<>(data.getBackHistory());
        if (!entries.remove(point)) return;
        data.setBackHistory(entries);
        storage.savePlayerDataAsync(id, data);
    }

    public void clear(UUID id) {
        var data = storage.getPlayerData(id);
        data.setBackHistory(List.of());
        storage.savePlayerDataAsync(id, data);
    }

    public void onPlayerQuit(UUID id) { /* StorageManager owns the cache. */ }

    private static boolean isFiniteLocation(double x, double y, double z, float yaw, float pitch) {
        return Double.isFinite(x)
                && Double.isFinite(y)
                && Double.isFinite(z)
                && Float.isFinite(yaw)
                && Float.isFinite(pitch);
    }

}
