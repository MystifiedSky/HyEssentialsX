package xyz.thelegacyvoyage.hyessentialsx.listeners;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.event.EventRegistry;
import com.hypixel.hytale.event.EventPriority;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.protocol.MouseButtonState;
import com.hypixel.hytale.protocol.MouseButtonType;
import com.hypixel.hytale.server.core.entity.Entity;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.event.events.player.PlayerMouseButtonEvent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import xyz.thelegacyvoyage.hyessentialsx.managers.EconomyManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.ShopAdminDraftCache;
import xyz.thelegacyvoyage.hyessentialsx.managers.ShopManager;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopNpcModel;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopModel;
import xyz.thelegacyvoyage.hyessentialsx.ui.ShopBrowseUI;
import xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.Log;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;
import xyz.thelegacyvoyage.hyessentialsx.util.ShopNpcEntityUtil;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

public final class ShopNpcListener {

    private final ShopManager shopManager;
    private final EconomyManager economy;
    private final ShopAdminDraftCache draftCache;
    private static final double INTERACTION_DISTANCE_SQ = 9.0D;
    private static final boolean DEBUG = false;

    public ShopNpcListener(@Nonnull ShopManager shopManager,
                           @Nonnull EconomyManager economy,
                           @Nonnull ShopAdminDraftCache draftCache) {
        this.shopManager = shopManager;
        this.economy = economy;
        this.draftCache = draftCache;
    }

    public void register(@Nonnull EventRegistry events) {
        events.registerGlobal(EventPriority.FIRST, PlayerMouseButtonEvent.class, this::acceptMouse);
        if (DEBUG) {
            Log.info("[ShopNPC] Listener registered");
        }
    }

    private void acceptMouse(@Nonnull PlayerMouseButtonEvent event) {
        if (DEBUG) {
            String targetInfo = "none";
            Ref<EntityStore> targetEntity = event.getTargetEntityRef();
            if (targetEntity != null && targetEntity.isValid()) {
                targetInfo = "ref";
            }
            String playerName = "";
            try {
                Ref<EntityStore> ref = event.getPlayerRef();
                if (ref != null) {
                    PlayerRef pr = ref.getStore().getComponent(ref, PlayerRef.getComponentType());
                    playerName = pr != null ? pr.getUsername() : "";
                }
            } catch (Exception ignored) {
            }
            Log.info("[ShopNPC] Mouse action=" + event.getMouseButton() + " player=" + playerName + " target=" + targetInfo);
        }
        if (event.getMouseButton() == null) return;
        if (event.getMouseButton().mouseButtonType != MouseButtonType.Right) return;
        if (event.getMouseButton().state != MouseButtonState.Pressed) return;

        Player player = event.getPlayer();
        Ref<EntityStore> playerRef = event.getPlayerRef();
        if (player == null || playerRef == null) {
            return;
        }
        if (DEBUG) {
            String targetInfo = "none";
            Ref<EntityStore> targetEntity = event.getTargetEntityRef();
            if (targetEntity != null && targetEntity.isValid()) {
                targetInfo = "ref";
            }
            String playerName = "";
            try {
                PlayerRef ref = playerRef.getStore().getComponent(playerRef, PlayerRef.getComponentType());
                playerName = ref != null ? ref.getUsername() : "";
            } catch (Exception ignored) {
            }
            Log.info("[ShopNPC] MouseRight player=" + playerName + " target=" + targetInfo);
        }
        Store<EntityStore> store = playerRef.getStore();
        PlayerRef playerRefComponent = store.getComponent(playerRef, PlayerRef.getComponentType());
        if (playerRefComponent == null) {
            return;
        }
        ShopModel shop = resolveShopFromTarget(event.getTargetEntityRef(), playerRefComponent, player);
        if (shop == null) {
            if (DEBUG) {
                Log.info("[ShopNPC] MouseRight no shop resolved.");
            }
            return;
        }
        if (DEBUG) {
            Log.info("[ShopNPC] MouseRight resolved shop=" + shop.getName());
        }
        if (openShop(player, playerRef, store, playerRefComponent, shop)) {
            event.setCancelled(true);
        }
    }

    private boolean openShop(@Nonnull Player player,
                             @Nonnull Ref<EntityStore> playerRef,
                             @Nonnull Store<EntityStore> store,
                             @Nonnull PlayerRef playerRefComponent,
                             @Nonnull ShopModel shop) {
        String perm = shop.getUsePermission();
        if (!perm.isBlank() && !hasPermission(player, playerRefComponent, perm)) {
            Messages.sendPrefixedKey(playerRefComponent, "shop.use.no_permission", java.util.Map.of());
            return true;
        }

        ShopBrowseUI ui = new ShopBrowseUI(playerRefComponent, shopManager, economy, shop, draftCache);
        com.hypixel.hytale.server.core.universe.world.World world = player.getWorld();
        if (world != null) {
            world.execute(() -> ui.open(player, playerRef, store));
        } else {
            ui.open(player, playerRef, store);
        }
        return true;
    }

    @Nullable
    private ShopModel resolveShopFromTarget(@Nullable Ref<EntityStore> target,
                                            @Nonnull PlayerRef playerRefComponent,
                                            @Nonnull Player player) {
        ShopModel direct = resolveClickedShop(target);
        return direct != null ? direct : resolveNearbyShop(playerRefComponent, player);
    }

    @Nullable
    private ShopModel resolveClickedShop(@Nullable Ref<EntityStore> target) {
        if (target == null || !target.isValid()) return null;
        Store<EntityStore> store = target.getStore();
        NPCComponent npc = store.getComponent(target, NPCComponent.getComponentType());
        if (npc == null) return null;
        java.util.UUID id = ShopNpcEntityUtil.getNpcUuid(store, target);
        if (id == null) return null;
        ShopModel direct = shopManager.findShopByNpcId(id.toString());
        if (direct != null) return direct;
        ShopNpcModel byPos = resolveNpcByPosition(store, target, npc);
        return byPos == null ? null : shopManager.getShop(byPos.getShopName());
    }

    @Nullable
    private ShopModel resolveNearbyShop(@Nonnull PlayerRef playerRefComponent, @Nonnull Player player) {
        if (player.getWorld() == null) return null;
        if (playerRefComponent.getTransform() == null
                || playerRefComponent.getTransform().getPosition() == null) {
            return null;
        }
        String worldName = player.getWorld().getName();
        var pos = playerRefComponent.getTransform().getPosition();
        List<ShopNpcModel> npcs = shopManager.listAllNpcs();
        ShopNpcModel best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (ShopNpcModel npc : npcs) {
            if (worldName != null && !worldName.equalsIgnoreCase(npc.getWorldId())) {
                continue;
            }
            var p = npc.getPosition();
            double dx = pos.x() - (p.x() + 0.5D);
            double dy = pos.y() - p.y();
            double dz = pos.z() - (p.z() + 0.5D);
            double distSq = (dx * dx) + (dy * dy) + (dz * dz);
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                best = npc;
            }
        }
        if (best == null || bestDistSq > INTERACTION_DISTANCE_SQ) {
            return null;
        }
        return shopManager.getShop(best.getShopName());
    }

    @Nullable
    private ShopNpcModel resolveNpcByPosition(@Nonnull Store<EntityStore> store,
                                              @Nonnull Ref<EntityStore> ref,
                                              @Nonnull NPCComponent component) {
        org.joml.Vector3d pos = component.getLeashPoint();
        if (pos == null) {
            TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
            pos = transform == null ? null : transform.getPosition();
        }
        if (pos == null) {
            return null;
        }
        String worldName = store.getExternalData().getWorld().getName();
        ShopNpcModel best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (ShopNpcModel npc : shopManager.listAllNpcs()) {
            if (!worldName.isBlank() && !npc.getWorldId().equalsIgnoreCase(worldName)) {
                continue;
            }
            org.joml.Vector3i p = npc.getPosition();
            double dx = pos.x() - (p.x() + 0.5D);
            double dy = pos.y() - p.y();
            double dz = pos.z() - (p.z() + 0.5D);
            double distSq = (dx * dx) + (dy * dy) + (dz * dz);
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                best = npc;
            }
        }
        return bestDistSq <= 2.25D ? best : null;
    }

    private boolean hasPermission(@Nonnull Player player,
                                  @Nonnull PlayerRef playerRef,
                                  @Nonnull String permission) {
        return CommandPermissionUtil.hasPermission(player, permission)
                || CommandPermissionUtil.hasPermission(playerRef, permission);
    }
}

