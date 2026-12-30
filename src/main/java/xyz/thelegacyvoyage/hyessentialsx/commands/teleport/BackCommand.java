package xyz.thelegacyvoyage.hyessentialsx.commands.teleport;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.CommandBase;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import xyz.thelegacyvoyage.hyessentialsx.managers.BackManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.TPManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.CommandCooldownManager;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;
import xyz.thelegacyvoyage.hyessentialsx.util.CommandSenderUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.CooldownKeys;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;
import xyz.thelegacyvoyage.hyessentialsx.util.TeleportationUtil;

import javax.annotation.Nonnull;
import com.hypixel.hytale.server.core.NameMatching;
import java.util.UUID;
import java.util.Map;

public final class BackCommand extends CommandBase {

    private static final String PERMISSION_NODE = "hyessentialsx.back";
    private static final String BYPASS_PERMISSION = "hyessentialsx.back.bypass";
    private static final String OTHERS_PERMISSION = "hyessentialsx.back.other";

    private final BackManager backManager;
    private final TPManager tpManager;
    private final CommandCooldownManager cooldowns;
    private final ConfigManager config;

    public BackCommand(@Nonnull BackManager backManager,
                       @Nonnull TPManager tpManager,
                       @Nonnull ConfigManager config,
                       @Nonnull CommandCooldownManager cooldowns) {
        super("back", "Return to your last teleport or death location");
        this.backManager = backManager;
        this.tpManager = tpManager;
        this.config = config;
        this.cooldowns = cooldowns;
        this.setPermissionGroups();
        xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.apply(this, PERMISSION_NODE);
        this.addUsageVariant(new BackOtherCommand());
    }

    {
        requireNoPermission();
    }

    @Override
    protected void executeSync(@Nonnull CommandContext context) {
        if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
            Messages.noPerm(context, "/back");
            return;
        }
        PlayerRef senderPlayer = CommandSenderUtil.resolvePlayer(context);
        if (senderPlayer == null) {
            Messages.errKey(context, "player.not_found", Map.of());
            return;
        }
        teleportBack(context, senderPlayer, "1");
    }

    private void teleportBack(@Nonnull CommandContext context, @Nonnull PlayerRef target, String selector) {
        var back = backManager.select(target.getUuid(), selector);
        if (back == null) {
            Messages.errKey(context, "back.none", Map.of());
            return;
        }

        World targetWorld = Universe.get().getWorld(target.getWorldUuid());
        if (targetWorld == null) {
            Messages.errKey(context, "error.world_not_loaded", Map.of());
            return;
        }
        if (!cooldowns.canUse(context, target, CooldownKeys.BACK, "/back", BYPASS_PERMISSION, targetWorld)) {
            return;
        }
        Store<EntityStore> targetStore = targetWorld.getEntityStore().getStore();
        Ref<EntityStore> targetRef = targetWorld.getEntityStore().getRefFromUUID(target.getUuid());
        if (targetRef == null) {
            Messages.errKey(context, "player.not_found", Map.of());
            return;
        }

        int warmupSeconds = cooldowns.getEffectiveWarmupSeconds(context.sender(), target, CooldownKeys.BACK, BYPASS_PERMISSION);
        if (warmupSeconds > 0) {
            if (tpManager.hasPending(target.getUuid())) {
                Messages.errKey(context, "teleport.pending", Map.of());
                return;
            }
            com.hypixel.hytale.math.vector.Transform transform = target.getTransform();
            if (transform == null || transform.getPosition() == null) {
                Messages.errKey(context, "teleport.position_unavailable", Map.of());
                return;
            }
            final PlayerRef finalTarget = target;
            final UUID finalTargetId = target.getUuid();
            tpManager.queue(
                    finalTargetId,
                    new org.joml.Vector3d(transform.getPosition()),
                    warmupSeconds,
                    cooldowns.shouldCancelWarmupOnMove(CooldownKeys.BACK),
                    buffer -> {
                        if (!cooldowns.travel(finalTarget, CooldownKeys.BACK, () -> TeleportationUtil.teleportToLocation(
                                buffer,
                                targetRef,
                                back.getWorldName(),
                                back.getX(), back.getY(), back.getZ(),
                                back.getYaw(), back.getPitch()
                        ))) return;
                        backManager.consume(finalTargetId, back);
                        Messages.sendPrefixedKey(finalTarget, "teleport.success.back", Map.of());
                    }
            );
            Messages.sendPrefixedKey(target, "teleport.warmup", Map.of("seconds", String.valueOf(warmupSeconds)));
            return;
        }

        tpManager.cancel(target.getUuid(), null);
        if (!cooldowns.travel(target, CooldownKeys.BACK, () -> TeleportationUtil.teleportToLocation(
                targetStore,
                targetRef,
                back.getWorldName(),
                back.getX(), back.getY(), back.getZ(),
                back.getYaw(), back.getPitch()
        ))) return;

        backManager.consume(target.getUuid(), back);
        Messages.okKey(context, "teleport.success.back", Map.of());
    }

    private final class BackOtherCommand extends CommandBase {
        private final RequiredArg<String> targetArg;

        private BackOtherCommand() {
            super("Return another player to their last teleport or death location");
            this.targetArg = withRequiredArg("entry", "list, number, cause or player", ArgTypes.STRING);
        }

        {
            requireNoPermission();
        }

        @Override
        protected void executeSync(@Nonnull CommandContext context) {
            if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
                Messages.noPerm(context, "/back");
                return;
            }
            String key = context.get(targetArg).toLowerCase(java.util.Locale.ROOT);
            if (key.matches("[0-9]+|death|home|warp|rtp|spawn|teleport|tpa|list")) {
                PlayerRef self = CommandSenderUtil.resolvePlayer(context);
                if (self == null) { Messages.errKey(context,"error.player_only",Map.of()); return; }
                if (!key.equals("list")) { teleportBack(context,self,key); return; }
                var points = backManager.history(self.getUuid());
                if (points.isEmpty()) Messages.errKey(context,"back.none",Map.of());
                int index=0;
                for (var p : points) Messages.sendKey(context,"back.entry",Map.of(
                    "index", String.valueOf(++index), "cause", p.getCause(), "world", p.getWorldName(),
                    "age", String.valueOf(Math.max(0,(System.currentTimeMillis()-p.getRecordedAt())/1000))));
                return;
            }
            if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), OTHERS_PERMISSION)) {
                Messages.noPerm(context, "/back <player>");
                return;
            }
            PlayerRef target = Universe.get().getPlayerByUsername(key, NameMatching.EXACT_IGNORE_CASE);
            if (target == null) {
                Messages.errKey(context, "player.not_found", Map.of());
                return;
            }
            teleportBack(context, target, "1");
        }
    }
}




