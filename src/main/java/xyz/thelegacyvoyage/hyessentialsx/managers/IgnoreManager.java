package xyz.thelegacyvoyage.hyessentialsx.managers;

import xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel;

import javax.annotation.Nonnull;
import java.util.UUID;

public final class IgnoreManager {

    private final StorageManager storage;

    public IgnoreManager(@Nonnull StorageManager storage) {
        this.storage = storage;
    }

    public boolean isIgnoring(@Nonnull UUID owner, @Nonnull UUID target) {
        PlayerDataModel data = storage.getPlayerData(owner);
        return data.isIgnoring(target);
    }

    public void notifyMessage(com.hypixel.hytale.server.core.universe.PlayerRef player) {
        if (!"on".equals(storage.getPlayerData(player.getUuid()).preference("pmSound","off"))) return;
        int sound=com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent.getAssetMap()
            .getIndexOrDefault("SFX_Sleep_Notification",-1);
        if (sound>=0) player.getPacketHandler().writeNoCache(new com.hypixel.hytale.protocol.packets.world.PlaySoundEvent2D(
            sound,com.hypixel.hytale.protocol.SoundCategory.UI,0.35f,1f));
    }

    public boolean privateBlocked(UUID owner,UUID sender) {
        return isIgnoring(owner,sender) || storage.getPlayerData(owner).preference("pm","on").equals("off");
    }

    public UUID resolve(String name) {
        try { return UUID.fromString(name); }
        catch (IllegalArgumentException ex) { return storage.resolvePlayerIdByName(name); }
    }

    public String list(UUID owner) {
        var names = new java.util.ArrayList<String>();
        for (var id : storage.getPlayerData(owner).activeIgnores()) {
            String name = storage.getPlayerData(id).getLastKnownName();
            names.add(name == null || name.isBlank() ? id.toString() : name);
        }
        return names.isEmpty() ? "-" : String.join(", ", names);
    }

    public void clear(UUID owner) {
        var data = storage.getPlayerData(owner);
        for (var id : data.activeIgnores()) data.removeIgnoredPlayer(id);
        storage.savePlayerDataAsync(owner, data);
    }

    public void timed(UUID owner, UUID target, long minutes) {
        var data = storage.getPlayerData(owner);
        data.ignoreUntil(target, System.currentTimeMillis() + minutes * 60000L);
        storage.savePlayerDataAsync(owner, data);
    }

    public boolean toggleIgnore(@Nonnull UUID owner, @Nonnull UUID target) {
        PlayerDataModel data = storage.getPlayerData(owner);
        boolean nowIgnoring;
        if (data.isIgnoring(target)) {
            data.removeIgnoredPlayer(target);
            nowIgnoring = false;
        } else {
            data.addIgnoredPlayer(target);
            nowIgnoring = true;
        }
        storage.savePlayerDataAsync(owner, data);
        return nowIgnoring;
    }

    public boolean unignore(@Nonnull UUID owner, @Nonnull UUID target) {
        PlayerDataModel data = storage.getPlayerData(owner);
        boolean changed = data.removeIgnoredPlayer(target);
        if (changed) {
            storage.savePlayerDataAsync(owner, data);
        }
        return changed;
    }
}
