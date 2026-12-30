package xyz.thelegacyvoyage.hyessentialsx.managers;

import xyz.thelegacyvoyage.hyessentialsx.models.KitModel;
import xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel;
import xyz.thelegacyvoyage.hyessentialsx.managers.StorageManager;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import xyz.thelegacyvoyage.hyessentialsx.util.InventoryUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.InventoryTransaction;
import xyz.thelegacyvoyage.hyessentialsx.models.KitItemModel;
import java.util.Map;
import java.util.UUID;

public final class KitManager {

    private final StorageManager storage;

    private final xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager config;
    public KitManager(@Nonnull StorageManager storage) { this(storage,null); }

    public KitManager(StorageManager storage,xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager config) {
        this.storage=storage;
        this.config=config;
    }

    Map<String,Integer> cooldownRules(KitModel kit) {
        if (config==null) return kit.cooldownByPermission();
        var values=config.kitPolicy(kit.getName()).get("cooldownByPermission");
        if (values==null || !values.isJsonObject()) return kit.cooldownByPermission();
        var out=new java.util.HashMap<String,Integer>();
        for (var e:values.getAsJsonObject().entrySet()) {
            if (e.getKey().isBlank() || !e.getValue().isJsonPrimitive()) continue;
            try {
                int seconds=e.getValue().getAsBigDecimal().intValueExact();
                if (seconds>=0) out.put(e.getKey(),seconds);
            } catch (ArithmeticException | NumberFormatException invalid) { /* ignore invalid overrides */ }
        }
        return out;
    }

    List<String> actions(KitModel kit) {
        if (config==null) return kit.claimCommands();
        var values=config.kitPolicy(kit.getName()).get("claimCommands");
        if (values==null || !values.isJsonArray()) return kit.claimCommands();
        List<String> commands=new ArrayList<>();
        for (var value:values.getAsJsonArray()) {
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() && !value.getAsString().isBlank())
                commands.add(value.getAsString().strip());
        }
        return commands;
    }

    public void setKit(@Nonnull KitModel kit) {
        storage.setKit(kit.getName(), kit);
    }

    @Nullable
    public KitModel getKit(@Nonnull String name) {
        return storage.getKit(name);
    }

    public boolean deleteKit(@Nonnull String name) {
        return storage.deleteKit(name);
    }

    @Nonnull
    public List<String> listKits() {
        List<String> names = new ArrayList<>();
        for (KitModel kit : listKitModels()) {
            if (kit == null || kit.getName() == null) continue;
            names.add(kit.getName());
        }
        return names;
    }

    @Nonnull
    public List<KitModel> listKitModels() {
        Map<String, KitModel> kits = storage.getKits();
        List<KitModel> out = new ArrayList<>(kits.values());
        out.sort(Comparator
                .comparingInt(KitModel::getSortOrder)
                .thenComparing(k -> k.getName().toLowerCase()));
        return out;
    }

    public int nextSortOrder() {
        int max = 0;
        for (KitModel kit : storage.getKits().values()) {
            if (kit == null) continue;
            max = Math.max(max, kit.getSortOrder());
        }
        return max + 1;
    }

    public boolean reorderKit(@Nonnull String name, int oneBasedPosition) {
        if (name.isBlank()) return false;
        List<KitModel> kits = listKitModels();
        if (kits.isEmpty()) return false;

        KitModel target = null;
        for (KitModel kit : kits) {
            if (kit == null) continue;
            if (kit.getName().equalsIgnoreCase(name.trim())) {
                target = kit;
                break;
            }
        }
        if (target == null) return false;

        kits.remove(target);
        int index = Math.max(0, Math.min(kits.size(), oneBasedPosition - 1));
        kits.add(index, target);

        for (int i = 0; i < kits.size(); i++) {
            KitModel kit = kits.get(i);
            if (kit == null) continue;
            KitModel updated = new KitModel(
                    kit.getName(),
                    kit.getCooldownSeconds(),
                    kit.getMaxUses(),
                    i + 1,
                    kit.getItems()
            );
            setKit(updated.copyPolicy(kit));
        }
        return true;
    }

    public long getRemainingCooldownSeconds(@Nonnull UUID playerId, @Nonnull KitModel kit) {
        var rules=cooldownRules(kit);
        if (kit.getCooldownSeconds() <= 0 && rules.isEmpty()) return 0L;
        PlayerDataModel data = storage.getPlayerData(playerId);
        Long lastUsed = data.getKitCooldowns().get(kit.getName().toLowerCase());
        if (lastUsed == null) return 0L;
        long now = System.currentTimeMillis();
        long elapsed = (now - lastUsed) / 1000L;
        int seconds=kit.getCooldownSeconds();
        if (!rules.isEmpty()) {
            boolean matched=false;
            var p=com.hypixel.hytale.server.core.universe.Universe.get().getPlayer(playerId);
            if (p!=null) for(var rule:rules.entrySet()) {
                if (!rule.getKey().isBlank() && rule.getValue()!=null && rule.getValue()>=0 &&
                    xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(p,rule.getKey()))
                    {
                        seconds=matched?Math.min(seconds,rule.getValue()):rule.getValue();
                        matched=true;
                    }
            }
        }
        long remaining = seconds - elapsed;
        return Math.max(0L, remaining);
    }

    public int getRemainingUses(@Nonnull UUID playerId, @Nonnull KitModel kit) {
        int maxUses = kit.getMaxUses();
        if (maxUses <= 0) return Integer.MAX_VALUE;
        int used = getUsedCount(playerId, kit);
        return Math.max(0, maxUses - used);
    }

    public boolean hasRemainingUses(@Nonnull UUID playerId, @Nonnull KitModel kit) {
        return storage.isPlayerDataAvailable(playerId) && getRemainingUses(playerId, kit) > 0;
    }

    public int getUsedCount(@Nonnull UUID playerId, @Nonnull KitModel kit) {
        PlayerDataModel data = storage.getPlayerData(playerId);
        Integer used = data.getKitUseCounts().get(kit.getName().toLowerCase());
        return used == null ? 0 : Math.max(0, used);
    }

    public boolean canDeliver(UUID id,KitModel kit) {
        var data=storage.getPlayerData(id);
        return storage.isPlayerDataAvailable(id) && data.loadout()==null && getKit(kit.getName())==kit &&
                !kit.getItems().isEmpty() && kit.getItems().stream().allMatch(i -> i!=null &&
                i.getItemId()!=null && !i.getItemId().isBlank() && i.getQuantity()>0);
    }

    public boolean queue(UUID id,KitModel kit,boolean starter) {
        var data=storage.getPlayerData(id);
        synchronized(data) {
            if (data.pendingKit()!=null || !canDeliver(id,kit)) return false;
            data.pendingKit(new PlayerDataModel.Parcel(kit.getName(),List.copyOf(kit.getItems())));
            if (starter) data.setStarterKitClaimed(true);
            if (!starter) markUsed(id,kit);
            else storage.savePlayerDataAsync(id,data);
            return true;
        }
    }

    public boolean recover(UUID id,com.hypixel.hytale.server.core.entity.entities.Player player) {
        var data=storage.getPlayerData(id);
        synchronized(data) {
            var parcel=data.pendingKit();
            if (parcel==null || data.loadout()!=null || !storage.isPlayerDataAvailable(id)) return false;
            var inventory=InventoryUtil.inventoryOf(player);
            var slots=InventoryUtil.getCombinedInventory(inventory);
            if (slots==null) return false;
            return InventoryTransaction.run(List.of(slots),()->{
                if (!InventoryUtil.applyKit(inventory,parcel.items()).isEmpty()) return false;
                synchronized (storage) {
                    data.pendingKit(null);
                    try {
                        if (storage.commitPlayers(Map.of(id,data))) return true;
                    } catch (RuntimeException failed) { data.pendingKit(parcel); throw failed; }
                    data.pendingKit(parcel);
                    return false;
                }
            });
        }
    }

    public boolean swap(UUID id,com.hypixel.hytale.server.core.entity.entities.Player player,KitModel kit) {
        var data=storage.getPlayerData(id);
        synchronized(data) {
            var previous=data.loadout();
            boolean restore=kit==null;
            if (restore!=(previous!=null) || !storage.isPlayerDataAvailable(id)) return false;
            var inventory=InventoryUtil.inventoryOf(player);
            var before=InventoryUtil.snapshot(inventory);
            if (restore && !onlyIssued(previous.issued(),before)) return false;
            return InventoryUtil.swapLoadout(inventory,restore?previous.original():kit.getItems(),restore,()->{
                synchronized (storage) {
                    data.loadout(restore?null:new PlayerDataModel.Loadout(before,InventoryUtil.snapshot(inventory)));
                    boolean saved=false;
                    try { return saved=storage.commitPlayers(Map.of(id,data)); }
                    finally { if (!saved) data.loadout(previous); }
                }
            });
        }
    }

    static boolean onlyIssued(List<KitItemModel> issued,List<KitItemModel> current) {
        record Key(String id,String meta,double max) {}
        var counts=new java.util.HashMap<Key,Long>();
        for (var item:issued) counts.merge(new Key(item.getItemId(),item.getMetadataJson(),item.getMaxDurability()),(long)item.getQuantity(),Long::sum);
        for (var item:current)
            if (counts.merge(new Key(item.getItemId(),item.getMetadataJson(),item.getMaxDurability()),-(long)item.getQuantity(),Long::sum)<0) return false;
        return true;
    }

    public void markUsed(@Nonnull UUID playerId, @Nonnull KitModel kit) {
        PlayerDataModel data = storage.getPlayerData(playerId);
        String key = kit.getName().toLowerCase();
        if (kit.getCooldownSeconds() > 0 || !cooldownRules(kit).isEmpty()) {
            data.getKitCooldowns().put(key, System.currentTimeMillis());
        }
        int next = Math.max(0, data.getKitUseCounts().getOrDefault(key, 0)) + 1;
        data.getKitUseCounts().put(key, next);
        storage.savePlayerDataAsync(playerId, data);
        if (!actions(kit).isEmpty()) {
            var p=com.hypixel.hytale.server.core.universe.Universe.get().getPlayer(playerId);
            if (p==null) return;
            var actions=actions(kit).stream().filter(s -> s!=null && !s.isBlank())
                .map(s -> s.replace("{player}",p.getUsername()).replace("{uuid}",playerId.toString())).toList();
            var task=RewardDelivery.run(storage,playerId,"kit:"+key,actions,0,ignored->{},RewardDelivery::dispatch);
            if (task!=null) task.exceptionally(ex->{
                xyz.thelegacyvoyage.hyessentialsx.util.Log.warn("Kit actions failed for "+playerId+" "+key);
                return null;
            });
        }
    }
}

