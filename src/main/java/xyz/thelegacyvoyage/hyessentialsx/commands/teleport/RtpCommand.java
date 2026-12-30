package xyz.thelegacyvoyage.hyessentialsx.commands.teleport;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Transform;
import org.joml.Vector3d;
import com.hypixel.hytale.protocol.BlockMaterial;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.CommandBase;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.collision.WorldUtil;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import xyz.thelegacyvoyage.hyessentialsx.managers.BackManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.TPManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.CommandCooldownManager;
import xyz.thelegacyvoyage.hyessentialsx.util.WorldBlockUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;
import xyz.thelegacyvoyage.hyessentialsx.util.CooldownKeys;
import xyz.thelegacyvoyage.hyessentialsx.util.CommandSenderUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;
import xyz.thelegacyvoyage.hyessentialsx.util.TeleportationUtil;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;

public final class RtpCommand extends CommandBase {

    private static final String PERMISSION_NODE = "hyessentialsx.rtp";
    private static final String BYPASS_PERMISSION = "hyessentialsx.rtp.bypass";
    private static final String OTHER_PERMISSION = "hyessentialsx.rtp.other";
    private static final int MAX_ATTEMPTS = 20;
    private static final int MIN_WORLD_Y = 0;
    private static final int MAX_WORLD_Y = 319;

    private final ConfigManager config;
    private final CommandCooldownManager cooldowns;
    private final TPManager tpManager;
    private final BackManager backManager;
    private final Random random = new Random();

    public RtpCommand(@Nonnull ConfigManager config,
                      @Nonnull CommandCooldownManager cooldowns,
                      @Nonnull TPManager tpManager,
                      @Nonnull BackManager backManager) {
        super("rtp", "Random teleport");
        this.config = config;
        this.cooldowns = cooldowns;
        this.tpManager = tpManager;
        this.backManager = backManager;
        this.setPermissionGroups();
        xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.apply(this, PERMISSION_NODE);
        this.addSubCommand(new Range());
        this.addUsageVariant(new RtpOtherCommand());
        this.addUsageVariant(new RtpOtherWorldCommand());
        this.addAliases(new String[]{"randomtp", "wild"});
    }

    {
        requireNoPermission();
    }

    @Override
    protected void executeSync(@Nonnull CommandContext context) {
        if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
            Messages.noPerm(context, "/rtp");
            return;
        }
        if (!config.isRtpEnabled()) {
            Messages.errKey(context, "rtp.disabled", Map.of());
            return;
        }
        PlayerRef senderPlayer = CommandSenderUtil.resolvePlayer(context);
        if (senderPlayer == null) {
            Messages.errKey(context, "rtp.usage", Map.of());
            return;
        }
        startRtp(context, senderPlayer, senderPlayer, null);
    }

    private final class Range extends CommandBase {
        Range() {
            super("range","Use a custom travel radius");
            requireNoPermission();
            withRequiredArg("min","Minimum distance",ArgTypes.INTEGER);
            withRequiredArg("max","Maximum distance",ArgTypes.INTEGER);
        }
        protected void executeSync(CommandContext ctx) {
            var p=CommandSenderUtil.resolvePlayer(ctx);
            if (p==null || !config.isRtpEnabled() ||
                !xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(ctx.sender(),PERMISSION_NODE)) {
                Messages.noPerm(ctx,"/rtp range"); return;
            }
            startRtp(ctx,p,p,null);
        }
    }

    private void startRtp(@Nonnull CommandContext context,
                          @Nullable PlayerRef senderPlayer,
                          @Nonnull PlayerRef target,
                          @Nullable String requestedWorld) {
        boolean isOther = senderPlayer == null || !target.getUuid().equals(senderPlayer.getUuid());
        if (isOther && !xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), OTHER_PERMISSION)) {
            Messages.noPerm(context, "/rtp <player>");
            return;
        }
        if (tpManager.hasPending(target.getUuid())) {
            Messages.errKey(context, "teleport.pending", Map.of());
            return;
        }

        World senderWorld = null;
        if (senderPlayer != null && senderPlayer.getWorldUuid() != null) {
            senderWorld = Universe.get().getWorld(senderPlayer.getWorldUuid());
        }
        World chosenWorld = resolveTargetWorld(target, senderWorld);
        if (chosenWorld == null) {
            Messages.errKey(context, "error.world_not_loaded", Map.of());
            return;
        }
        if (requestedWorld != null && !requestedWorld.isBlank()) {
            World specified = Universe.get().getWorld(requestedWorld);
            if (specified == null) {
                Messages.errKey(context, "error.world_not_loaded_named", Map.of("world", requestedWorld));
                return;
            }
            chosenWorld = specified;
        }
        String overrideWorldName = config.getRtpWorldOverride(chosenWorld.getName());
        if (overrideWorldName != null && !overrideWorldName.equalsIgnoreCase(chosenWorld.getName())) {
            World overrideWorld = Universe.get().getWorld(overrideWorldName);
            if (overrideWorld != null) {
                chosenWorld = overrideWorld;
            } else {
                Messages.warnKey(context, "rtp.override_world_missing", Map.of("world", overrideWorldName));
            }
        }
        final World targetWorld = chosenWorld;

        if (!isOther) {
            if (!cooldowns.canUse(context, senderPlayer, CooldownKeys.RTP, "/rtp", BYPASS_PERMISSION, targetWorld)) {
                return;
            }
        } else {
            if (!cooldowns.canUse(target, CooldownKeys.RTP, "/rtp", BYPASS_PERMISSION, targetWorld)) {
                Messages.errKey(context, "error.target_cooldown", Map.of());
                return;
            }
        }

        Transform transform = target.getTransform();
        if (transform == null) {
            Messages.errKey(context, "teleport.position_unavailable", Map.of());
            return;
        }

        Vector3d pos = transform.getPosition();
        if (pos == null) {
            Messages.errKey(context, "teleport.position_unavailable", Map.of());
            return;
        }
        var bounds=config.rtpRange(targetWorld.getName(),node ->
            xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(target,node));
        int minDist=bounds[0], maxDist=bounds[1];
        if (context.getInputString().strip().split("\\s+").length==4 && context.getInputString().strip().matches("(?i)\\S+\\s+range\\s+.*")) {
            var tokens=context.getInputString().strip().split("\\s+");
            if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(),"hyessentialsx.rtp.range")) {
                Messages.noPerm(context,"/rtp range"); return;
            }
            minDist=Math.clamp(Integer.parseInt(tokens[2]),bounds[0],bounds[1]);
            maxDist=Math.clamp(Integer.parseInt(tokens[3]),minDist,bounds[1]);
        }
        if (minDist > maxDist) {
            minDist = maxDist;
        }
        Vector3d searchOrigin = new org.joml.Vector3d(pos);
        int warmupSeconds = cooldowns.getEffectiveWarmupSeconds(context.sender(), target, CooldownKeys.RTP, BYPASS_PERMISSION);
        final int finalWarmupSeconds = warmupSeconds;
        PlayerRef finalTarget = target;
        boolean finalIsOther = isOther;
        int finalMinDist = minDist;
        int finalMaxDist = maxDist;
        runOnWorldThread(targetWorld, () -> findRandomSafeLocationAsync(
                targetWorld,
                searchOrigin,
                finalMinDist,
                finalMaxDist,
                MAX_ATTEMPTS,
                0,
                destination -> onSafeDestinationFound(
                        context,
                        finalTarget,
                        targetWorld,
                        destination,
                        finalWarmupSeconds,
                        finalIsOther
                )
        ));
    }

    private void onSafeDestinationFound(@Nonnull CommandContext context,
                                        @Nonnull PlayerRef target,
                                        @Nonnull World targetWorld,
                                        @Nullable Vector3d destination,
                                        int warmupSeconds,
                                        boolean isOther) {
        if (destination == null) {
            Messages.errKey(context, "rtp.no_safe_location", Map.of());
            return;
        }

        if (warmupSeconds > 0) {
            Transform transformNow = target.getTransform();
            if (transformNow == null || transformNow.getPosition() == null) {
                Messages.errKey(context, "teleport.position_unavailable", Map.of());
                return;
            }
            Ref<EntityStore> warmupRef = target.getReference();
            if (warmupRef == null || !warmupRef.isValid()) {
                Messages.errKey(context, "player.not_found", Map.of());
                return;
            }
            var origin = target.getWorldUuid()==null ? null : Universe.get().getWorld(target.getWorldUuid());
            if (origin == null) return;
            com.hypixel.hytale.math.vector.Rotation3f rot = transformNow.getRotation();
            float startYaw = (rot != null) ? rot.y() : 0f;
            float startPitch = (rot != null) ? rot.x() : 0f;
            Vector3d startPos = new org.joml.Vector3d(transformNow.getPosition());
            double targetX = destination.x();
            double targetY = destination.y();
            double targetZ = destination.z();
            tpManager.queue(
                    target.getUuid(),
                    startPos,
                    warmupSeconds,
                    cooldowns.shouldCancelWarmupOnMove(CooldownKeys.RTP),
                    buffer -> {
                        if (!config.isRtpEnabled() || !warmupRef.isValid() || target.getReference()!=warmupRef) return;
                        if (!cooldowns.travel(target, CooldownKeys.RTP, targetWorld, () -> TeleportationUtil.teleportToLocation(
                                buffer,
                                warmupRef,
                                targetWorld.getName(),
                                targetX, targetY, targetZ,
                                0f, 0f
                        ))) return;
                        backManager.recordLocation("rtp",
                                target.getUuid(),
                                origin.getName(),
                                startPos.x(), startPos.y(), startPos.z(),
                                startYaw, startPitch
                        );
                        Messages.sendPrefixedKey(target, "teleport.success.rtp", Map.of());
                    }
            );
            Messages.sendPrefixedKey(target, "teleport.warmup", Map.of("seconds", String.valueOf(warmupSeconds)));
            if (isOther) {
                Messages.okKey(context, "rtp.other.warmup", Map.of("player", target.getUsername()));
            }
            return;
        }

        Ref<EntityStore> targetRef = target.getReference();
        if (targetRef == null || !targetRef.isValid()) {
            Messages.errKey(context, "player.not_found", Map.of());
            return;
        }
        Store<EntityStore> targetStore = targetRef.getStore();
        if (targetStore == null || targetStore.getExternalData() == null || targetStore.getExternalData().getWorld() == null) {
            Messages.errKey(context, "error.world_not_loaded", Map.of());
            return;
        }

        double targetX = destination.x();
        double targetY = destination.y();
        double targetZ = destination.z();
        targetStore.getExternalData().getWorld().execute(() -> {
            if (!targetRef.isValid() || target.getReference()!=targetRef || !config.isRtpEnabled()) return;
            Runnable recordOrigin = backManager.capture("rtp", target, targetStore.getExternalData().getWorld().getName());

            if (!cooldowns.travel(target, CooldownKeys.RTP, targetWorld, () -> TeleportationUtil.teleportToLocation(
                    targetStore,
                    targetRef,
                    targetWorld.getName(),
                    targetX, targetY, targetZ,
                    0f, 0f
            ))) return;

            recordOrigin.run();
            Messages.sendPrefixedKey(target, "teleport.success.rtp", Map.of());
            if (isOther) {
                Messages.okKey(context, "rtp.other.success", Map.of("player", target.getUsername()));
            }
        });
    }

    private final class RtpOtherCommand extends CommandBase {
        private final RequiredArg<PlayerRef> targetArg;

        private RtpOtherCommand() {
            super("Random teleport another player");
            this.targetArg = withRequiredArg("player", "Target player", ArgTypes.PLAYER_REF);
        }

        {
            requireNoPermission();
        }

        @Override
        protected void executeSync(@Nonnull CommandContext context) {
            if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
                Messages.noPerm(context, "/rtp");
                return;
            }
            if (!config.isRtpEnabled()) {
                Messages.errKey(context, "rtp.disabled", Map.of());
                return;
            }
            PlayerRef target = context.get(targetArg);
            if (target == null) {
                Messages.errKey(context, "player.not_found", Map.of());
                return;
            }
            startRtp(context, CommandSenderUtil.resolvePlayer(context), target, null);
        }
    }

    private final class RtpOtherWorldCommand extends CommandBase {
        private final RequiredArg<PlayerRef> targetArg;
        private final RequiredArg<String> worldArg;

        private RtpOtherWorldCommand() {
            super("Random teleport another player in a target world");
            this.targetArg = withRequiredArg("player", "Target player", ArgTypes.PLAYER_REF);
            this.worldArg = withRequiredArg("world", "Target world", ArgTypes.STRING);
        }

        {
            requireNoPermission();
        }

        @Override
        protected void executeSync(@Nonnull CommandContext context) {
            if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
                Messages.noPerm(context, "/rtp");
                return;
            }
            if (!config.isRtpEnabled()) {
                Messages.errKey(context, "rtp.disabled", Map.of());
                return;
            }
            PlayerRef target = context.get(targetArg);
            if (target == null) {
                Messages.errKey(context, "player.not_found", Map.of());
                return;
            }
            startRtp(context, CommandSenderUtil.resolvePlayer(context), target, context.get(worldArg));
        }
    }

    @Nullable
    private World resolveTargetWorld(@Nonnull PlayerRef target, @Nullable World fallback) {
        try {
            Ref<EntityStore> targetRef = target.getReference();
            Store<EntityStore> targetStore = targetRef.getStore();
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

    private void findRandomSafeLocationAsync(@Nonnull World world,
                                             @Nonnull Vector3d center,
                                             int minRadius,
                                             int maxRadius,
                                             int maxChecks,
                                             int currentAttempt,
                                             @Nonnull Consumer<Vector3d> callback) {
        if (currentAttempt >= maxChecks) {
            callback.accept(null);
            return;
        }
        double angle = random.nextDouble() * Math.PI * 2.0;
        double distance = minRadius + random.nextDouble() * (maxRadius - minRadius);
        int randomX = (int) (center.x() + distance * Math.cos(angle));
        int randomZ = (int) (center.z() + distance * Math.sin(angle));
        if (config.isWorldBorderEnabled() && new xyz.thelegacyvoyage.hyessentialsx.managers.WorldBorderManager(config)
                .isOutside(new Vector3d(randomX,0,randomZ))) {
            findRandomSafeLocationAsync(world,center,minRadius,maxRadius,maxChecks,currentAttempt+1,callback);
            return;
        }
        // A loaded column no longer means its vertical sections are resident in 0.7.
        var loads = new java.util.ArrayList<java.util.concurrent.CompletableFuture<?>>();
        for (int y = MIN_WORLD_Y; y <= MAX_WORLD_Y + 2; y += 32) {
            loads.add(world.getChunkStore().getChunkSectionReferenceAtBlockAsync(randomX, y, randomZ));
        }
        java.util.concurrent.CompletableFuture.allOf(loads.toArray(java.util.concurrent.CompletableFuture[]::new))
                .whenComplete((ignored, error) -> runOnWorldThread(world, () -> {
                    Vector3d safePosition = error == null ? findHighestSolidBlock(world, randomX, randomZ) : null;
                    if (safePosition != null) {
                        callback.accept(safePosition);
                    } else {
                        findRandomSafeLocationAsync(world, center, minRadius, maxRadius, maxChecks, currentAttempt + 1, callback);
                    }
                }));
    }

    @Nullable
    private Vector3d findHighestSolidBlock(@Nonnull World world, int x, int z) {
        for (int y = MAX_WORLD_Y; y >= MIN_WORLD_Y; y--) {
            if (hasFluid(world, x, y, z)) {
                return null;
            }
            if (isSolidBlock(world, x, y, z)
                    && WorldBlockUtil.isClearBlock(world, x, y + 1, z)
                    && WorldBlockUtil.isClearBlock(world, x, y + 2, z)
                    && isSafeGround(world, x, y, z)) {
                return new Vector3d(x + 0.5, y + 1.0, z + 0.5);
            }
        }
        return null;
    }

    private boolean isSolidBlock(@Nonnull World world, int x, int y, int z) {
        if (!isValidY(y)) {
            return false;
        }
        BlockType type = getBlockType(world, x, y, z);
        return type != null && type.getMaterial() == BlockMaterial.Solid;
    }

    private boolean isSafeGround(@Nonnull World world, int x, int y, int z) {
        return isSolidBlock(world, x, y, z);
    }

    private boolean hasFluid(@Nonnull World world, int x, int y, int z) {
        if (!isValidY(y)) {
            return false;
        }
        int fluidId = getBlockFluidId(world, x, y, z);
        return fluidId != 0;
    }

    private int getBlockFluidId(@Nonnull World world, int x, int y, int z) {
        if (!isValidY(y)) {
            return 0;
        }
        return WorldUtil.getFluidIdAtPosition(world.getChunkStore(), x, y, z);
    }

    @Nullable
    private BlockType getBlockType(@Nonnull World world, int x, int y, int z) {
        return isValidY(y) ? WorldBlockUtil.getBlockType(world, x, y, z) : null;
    }

    private boolean isValidY(int y) {
        return y >= MIN_WORLD_Y && y <= MAX_WORLD_Y;
    }

    private void runOnWorldThread(@Nonnull World world, @Nonnull Runnable task) {
        if (world.isInThread()) {
            task.run();
            return;
        }
        try {
            world.execute(task);
        } catch (IllegalThreadStateException ignored) {
        }
    }
}




