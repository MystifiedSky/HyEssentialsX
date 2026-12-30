package xyz.thelegacyvoyage.hyessentialsx.commands.teleport;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.math.vector.Transform;
import org.joml.Vector3d;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.heightmap.HeightmapColumn;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import xyz.thelegacyvoyage.hyessentialsx.managers.BackManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.CommandCooldownManager;
import xyz.thelegacyvoyage.hyessentialsx.util.CooldownKeys;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;
import xyz.thelegacyvoyage.hyessentialsx.util.TeleportationUtil;

import javax.annotation.Nonnull;
import java.util.Map;

public final class TopCommand extends AbstractPlayerCommand {

    private static final String PERMISSION_NODE = "hyessentialsx.top";
    private static final String OTHER_PERMISSION = "hyessentialsx.top.other";
    private static final String BYPASS_PERMISSION = "hyessentialsx.top.bypass";

    private final BackManager backManager;
    private final CommandCooldownManager cooldowns;

    public TopCommand(@Nonnull BackManager backManager,
                      @Nonnull CommandCooldownManager cooldowns) {
        super("top", "Teleports to highest block");
        this.backManager = backManager;
        this.cooldowns = cooldowns;
        this.setPermissionGroups();
        xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.apply(this, PERMISSION_NODE);
        this.addUsageVariant(new TopOtherCommand());
    }

    {
        requireNoPermission();
    }

    @Override
    protected void execute(
            @Nonnull CommandContext context,
            @Nonnull Store<EntityStore> store,
            @Nonnull Ref<EntityStore> ref,
            @Nonnull PlayerRef playerRef,
            @Nonnull World world
    ) {
        if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
            Messages.noPerm(context, "/top");
            return;
        }
        if (!cooldowns.canUse(context, playerRef, CooldownKeys.TOP, "/top", BYPASS_PERMISSION, world)) {
            return;
        }

        teleportTop(context, world, playerRef, playerRef);
    }

    private void teleportTop(@Nonnull CommandContext context,
                             @Nonnull World world,
                             @Nonnull PlayerRef playerRef,
                             @Nonnull PlayerRef target) {
        boolean isSelf = playerRef.getUuid().equals(target.getUuid());
        if (!isSelf && !xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), OTHER_PERMISSION)) {
            Messages.noPerm(context, "/top " + target.getUsername());
            return;
        }

        World targetWorld = resolveTargetWorld(target, world);
        if (targetWorld == null) {
            Messages.errKey(context, "error.world_not_loaded", Map.of());
            return;
        }

        Transform transform = target.getTransform();
        if (transform == null) {
            Messages.errKey(context, "error.target_position_unavailable", Map.of());
            return;
        }

        Vector3d pos = transform.getPosition();
        int blockX = (int) Math.floor(pos.x());
        int blockZ = (int) Math.floor(pos.z());
        long chunkIndex = ChunkUtil.indexChunkFromBlock(blockX, blockZ);
        HeightmapColumn heightmap = targetWorld.getChunkStore().getChunkComponent(
                chunkIndex, HeightmapColumn.getComponentType());
        if (heightmap == null) {
            Messages.errKey(context, "error.chunk_not_loaded", Map.of());
            return;
        }

        int localX = ChunkUtil.localCoordinate(blockX);
        int localZ = ChunkUtil.localCoordinate(blockZ);
        int height = heightmap.getHeight(localX, localZ);
        if (height == HeightmapColumn.NO_HEIGHT) {
            Messages.errKey(context, "top.no_surface", Map.of());
            return;
        }
        double targetY = height + 1.0;

        if (transform.getPosition() != null) {
            com.hypixel.hytale.math.vector.Rotation3f rot = transform.getRotation();
            float startYaw = (rot != null) ? rot.y() : 0f;
            float startPitch = (rot != null) ? rot.x() : 0f;
            backManager.recordLocation("teleport",
                    target.getUuid(),
                    targetWorld.getName(),
                    transform.getPosition().x(),
                    transform.getPosition().y(),
                    transform.getPosition().z(),
                    startYaw, startPitch
            );
        }

        Ref<EntityStore> targetRef = target.getReference();
        Store<EntityStore> targetStore = targetRef != null ? targetRef.getStore() : null;
        if (targetRef == null || targetStore == null) {
            Messages.errKey(context, "error.target_access", Map.of());
            return;
        }
        if (!cooldowns.apply(playerRef, CooldownKeys.TOP)) {
            return;
        }

        String err = TeleportationUtil.teleportToLocation(
                targetStore,
                targetRef,
                targetWorld.getName(),
                pos.x(), targetY, pos.z(),
                0f, 0f
        );
        if (err != null) {
            Messages.err(context, err);
            return;
        }

        if (isSelf) {
            Messages.okKey(context, "top.self", Map.of());
        } else {
            Messages.okKey(context, "top.other", Map.of("player", target.getUsername()));
            Messages.sendPrefixedKey(target, "top.by", Map.of("player", playerRef.getUsername()));
        }
    }

    private World resolveTargetWorld(@Nonnull PlayerRef target, @Nonnull World fallback) {
        try {
            Ref<EntityStore> targetRef = target.getReference();
            Store<EntityStore> targetStore = targetRef != null ? targetRef.getStore() : null;
            if (targetStore != null && targetStore.getExternalData().getWorld() != null) {
                return targetStore.getExternalData().getWorld();
            }
        } catch (Exception ignored) {
        }
        if (target.getWorldUuid() != null) {
            World byUuid = Universe.get().getWorld(target.getWorldUuid());
            if (byUuid != null) return byUuid;
        }
        return fallback;
    }

    private final class TopOtherCommand extends AbstractPlayerCommand {
        private final RequiredArg<PlayerRef> targetArg;

        private TopOtherCommand() {
            super("Teleport another player to the highest block");
            this.targetArg = withRequiredArg("player", "Target player", ArgTypes.PLAYER_REF);
        }

        {
            requireNoPermission();
        }

        @Override
        protected void execute(@Nonnull CommandContext context,
                               @Nonnull Store<EntityStore> store,
                               @Nonnull Ref<EntityStore> ref,
                               @Nonnull PlayerRef playerRef,
                               @Nonnull World world) {
            if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
                Messages.noPerm(context, "/top");
                return;
            }
            PlayerRef target = context.get(targetArg);
            if (target == null) {
                Messages.errKey(context, "player.not_found", Map.of());
                return;
            }
            if (!cooldowns.canUse(context, playerRef, CooldownKeys.TOP, "/top", BYPASS_PERMISSION, world)) {
                return;
            }
            teleportTop(context, world, playerRef, target);
        }
    }
}




