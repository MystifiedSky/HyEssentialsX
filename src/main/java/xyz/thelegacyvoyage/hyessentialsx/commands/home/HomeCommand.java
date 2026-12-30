package xyz.thelegacyvoyage.hyessentialsx.commands.home;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.NameMatching;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import xyz.thelegacyvoyage.hyessentialsx.managers.HomeManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.BackManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.TPManager;
import xyz.thelegacyvoyage.hyessentialsx.models.HomeModel;
import xyz.thelegacyvoyage.hyessentialsx.managers.CommandCooldownManager;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;
import xyz.thelegacyvoyage.hyessentialsx.util.CooldownKeys;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;
import xyz.thelegacyvoyage.hyessentialsx.util.TeleportationUtil;
import xyz.thelegacyvoyage.hyessentialsx.ui.HomesUI;
import xyz.thelegacyvoyage.hyessentialsx.managers.StorageManager;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class HomeCommand extends AbstractPlayerCommand {

    private static final String PERMISSION_NODE = "hyessentialsx.home";
    private static final String BYPASS_PERMISSION = "hyessentialsx.home.bypass";
    private static final String OTHER_PERMISSION = "hyessentialsx.home.other";

    private final HomeManager homeManager;
    private final TPManager tpManager;
    private final ConfigManager config;
    private final CommandCooldownManager cooldowns;
    private final BackManager backManager;
    private final StorageManager storage;

    public HomeCommand(@Nonnull HomeManager homeManager,
                       @Nonnull TPManager tpManager,
                       @Nonnull ConfigManager config,
                       @Nonnull CommandCooldownManager cooldowns,
                       @Nonnull BackManager backManager,
                       @Nonnull StorageManager storage) {
        super("home", "Teleports to a home");
        this.homeManager = homeManager;
        this.tpManager = tpManager;
        this.config = config;
        this.cooldowns = cooldowns;
        this.backManager = backManager;
        this.storage = storage;
        this.setPermissionGroups();
        this.addUsageVariant(new NamedHomeCommand());
        this.addSubCommand(new PlayerHomesCommand());
        for (String action : List.of("rename","default","invite","revoke","visit")) addSubCommand(new ManageHome(action));
        xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.apply(this, PERMISSION_NODE);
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
            Messages.noPerm(context, "/home");
            return;
        }
        if (!config.isHomesEnabled()) {
            Messages.errKey(context, "home.disabled", Map.of());
            return;
        }
        String favorite=storage.getPlayerData(playerRef.getUuid()).preference("defaultHome","");
        if (!favorite.isEmpty() && homeManager.hasHome(playerRef.getUuid(),favorite)) {
            handleNamedHome(context,store,ref,playerRef,world,favorite);
            return;
        }
        List<String> homes = homeManager.listHomes(playerRef.getUuid());
        if (homes.isEmpty()) {
            Messages.errKey(context, "home.none", Map.of());
            return;
        }
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) {
            Messages.errKey(context, "home.ui_failed", Map.of());
            return;
        }
        HomesUI page = new HomesUI(playerRef, homeManager, tpManager, config, cooldowns, backManager);
        page.open(player, ref, store);
    }

    private void handleNamedHome(
            @Nonnull CommandContext context,
            @Nonnull Store<EntityStore> store,
            @Nonnull Ref<EntityStore> ref,
            @Nonnull PlayerRef playerRef,
            @Nonnull World world,
            @Nonnull String name
    ) {
        if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
            Messages.noPerm(context, "/home");
            return;
        }
        if (!config.isHomesEnabled()) {
            Messages.errKey(context, "home.disabled", Map.of());
            return;
        }
        if (name.isBlank()) {
            Messages.errKey(context, "home.name_required", Map.of());
            return;
        }
        if (!cooldowns.canUse(context, playerRef, CooldownKeys.HOME, "/home", BYPASS_PERMISSION, world)) {
            return;
        }

        HomeModel home = homeManager.getHome(playerRef.getUuid(), name.trim());
        if (home == null) {
            Messages.errKey(context, "home.not_found", Map.of());
            return;
        }

        final String homeName = name.trim();
        int warmupSeconds = cooldowns.getEffectiveWarmupSeconds(context.sender(), playerRef, CooldownKeys.HOME, BYPASS_PERMISSION);
        if (warmupSeconds > 0) {
            if (tpManager.hasPending(playerRef.getUuid())) {
                Messages.errKey(context, "teleport.pending", Map.of());
                return;
            }
            com.hypixel.hytale.math.vector.Transform transform = playerRef.getTransform();
            if (transform == null || transform.getPosition() == null) {
                Messages.errKey(context, "teleport.position_unavailable", Map.of());
                return;
            }
            com.hypixel.hytale.math.vector.Rotation3f rot = transform.getRotation();
            float startYaw = (rot != null) ? rot.y() : 0f;
            float startPitch = (rot != null) ? rot.x() : 0f;
            org.joml.Vector3d startPos = new org.joml.Vector3d(transform.getPosition());
            tpManager.queue(
                    playerRef.getUuid(),
                    startPos,
                    warmupSeconds,
                    cooldowns.shouldCancelWarmupOnMove(CooldownKeys.HOME),
                    buffer -> {
                        if (!cooldowns.travel(playerRef, CooldownKeys.HOME, () -> TeleportationUtil.teleportToLocation(
                                buffer,
                                ref,
                                home.getWorldId(),
                                home.getWorldName(),
                                home.x(), home.y(), home.z(),
                                home.yaw(), home.pitch()
                        ))) return;
                        backManager.recordLocation("home",
                                playerRef.getUuid(),
                                world.getName(),
                                startPos.x(), startPos.y(), startPos.z(),
                                startYaw, startPitch
                        );
                        Messages.sendPrefixedKey(playerRef, "teleport.success.home", Map.of("home", homeName));
                    }
            );
            Messages.sendPrefixedKey(playerRef, "teleport.warmup", Map.of("seconds", String.valueOf(warmupSeconds)));
            return;
        }

        Runnable recordOrigin = backManager.capture("home", playerRef, world.getName());

        tpManager.cancel(playerRef.getUuid(), null);
        if (!cooldowns.travel(playerRef, CooldownKeys.HOME, () -> TeleportationUtil.teleportToLocation(
                store,
                ref,
                home.getWorldId(),
                home.getWorldName(),
                home.x(), home.y(), home.z(),
                home.yaw(), home.pitch()
        ))) return;

        recordOrigin.run();
        Messages.okKey(context, "teleport.success.home", Map.of("home", homeName));
    }

    private final class NamedHomeCommand extends AbstractPlayerCommand {

        private final RequiredArg<String> homeNameArg;

        private NamedHomeCommand() {
            super("Teleports to a named home");
            this.setPermissionGroups();
            this.homeNameArg = withRequiredArg("home", "Home name", ArgTypes.STRING);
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
            String homeName = context.get(homeNameArg);
            handleNamedHome(context, store, ref, playerRef, world, homeName == null ? "" : homeName);
        }
    }

    private void handlePlayerHomes(@Nonnull CommandContext context,
                                   @Nonnull Store<EntityStore> store,
                                   @Nonnull Ref<EntityStore> ref,
                                   @Nonnull PlayerRef playerRef,
                                   @Nonnull World world,
                                   @Nonnull String targetName,
                                   @Nullable String requestedHomeName) {
        if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), OTHER_PERMISSION)) {
            Messages.noPerm(context, "/home player");
            return;
        }
        if (targetName == null || targetName.isBlank()) {
            Messages.errKey(context, "player.not_found", Map.of());
            return;
        }

        PlayerRef online = Universe.get().getPlayerByUsername(targetName, NameMatching.EXACT_IGNORE_CASE);
        UUID targetId = online != null ? online.getUuid() : storage.resolvePlayerIdByName(targetName);
        if (targetId == null) {
            Messages.errKey(context, "player.not_found", Map.of());
            return;
        }

        String displayName = resolveDisplayName(online, targetId, targetName);
        if (requestedHomeName == null || requestedHomeName.isBlank()) {
            List<String> homes = homeManager.listHomes(targetId);
            if (homes.isEmpty()) {
                Messages.errKey(context, "home.other.none", Map.of("player", displayName));
                return;
            }
            Collections.sort(homes, String.CASE_INSENSITIVE_ORDER);
            Messages.okKey(context, "home.other.list", Map.of(
                    "player", displayName,
                    "homes", String.join(", ", homes)
            ));
            return;
        }

        String homeName = requestedHomeName.trim();
        if (homeName.isEmpty()) {
            Messages.errKey(context, "home.name_required", Map.of());
            return;
        }

        if (!cooldowns.canUse(context, playerRef, CooldownKeys.HOME, "/home", BYPASS_PERMISSION, world)) {
            return;
        }

        HomeModel home = homeManager.getHome(targetId, homeName);
        if (home == null) {
            Messages.errKey(context, "home.not_found", Map.of());
            return;
        }

        teleportToHome(context, store, ref, playerRef, world, homeName, home);
    }

    private void teleportToHome(@Nonnull CommandContext context,
                                @Nonnull Store<EntityStore> store,
                                @Nonnull Ref<EntityStore> ref,
                                @Nonnull PlayerRef playerRef,
                                @Nonnull World world,
                                @Nonnull String homeName,
                                @Nonnull HomeModel home) {
        int warmupSeconds = cooldowns.getEffectiveWarmupSeconds(context.sender(), playerRef, CooldownKeys.HOME, BYPASS_PERMISSION);
        if (warmupSeconds > 0) {
            if (tpManager.hasPending(playerRef.getUuid())) {
                Messages.errKey(context, "teleport.pending", Map.of());
                return;
            }
            com.hypixel.hytale.math.vector.Transform transform = playerRef.getTransform();
            if (transform == null || transform.getPosition() == null) {
                Messages.errKey(context, "teleport.position_unavailable", Map.of());
                return;
            }
            com.hypixel.hytale.math.vector.Rotation3f rot = transform.getRotation();
            float startYaw = (rot != null) ? rot.y() : 0f;
            float startPitch = (rot != null) ? rot.x() : 0f;
            org.joml.Vector3d startPos = new org.joml.Vector3d(transform.getPosition());
            tpManager.queue(
                    playerRef.getUuid(),
                    startPos,
                    warmupSeconds,
                    cooldowns.shouldCancelWarmupOnMove(CooldownKeys.HOME),
                    buffer -> {
                        if (!cooldowns.travel(playerRef, CooldownKeys.HOME, () -> TeleportationUtil.teleportToLocation(
                                buffer,
                                ref,
                                home.getWorldId(),
                                home.getWorldName(),
                                home.x(), home.y(), home.z(),
                                home.yaw(), home.pitch()
                        ))) return;
                        backManager.recordLocation("home",
                                playerRef.getUuid(),
                                world.getName(),
                                startPos.x(), startPos.y(), startPos.z(),
                                startYaw, startPitch
                        );
                        Messages.sendPrefixedKey(playerRef, "teleport.success.home", Map.of("home", homeName));
                    }
            );
            Messages.sendPrefixedKey(playerRef, "teleport.warmup", Map.of("seconds", String.valueOf(warmupSeconds)));
            return;
        }

        Runnable recordOrigin = backManager.capture("home", playerRef, world.getName());

        if (!cooldowns.travel(playerRef, CooldownKeys.HOME, () -> TeleportationUtil.teleportToLocation(
                store,
                ref,
                home.getWorldId(),
                home.getWorldName(),
                home.x(), home.y(), home.z(),
                home.yaw(), home.pitch()
        ))) return;

        recordOrigin.run();
        Messages.okKey(context, "teleport.success.home", Map.of("home", homeName));
    }

    @Nonnull
    private String resolveDisplayName(@Nullable PlayerRef online, @Nonnull UUID uuid, @Nonnull String fallback) {
        if (online != null) return online.getUsername();
        String name = storage.getPlayerData(uuid).getLastKnownName();
        if (name != null && !name.isBlank()) return name;
        return fallback;
    }

    private record Invitation(java.util.UUID owner, java.util.UUID guest, HomeModel home, long expiry) {}
    private final java.util.Map<String,Invitation> invites=new java.util.concurrent.ConcurrentHashMap<>();

    private final class ManageHome extends AbstractPlayerCommand {
        private final String action;
        private final RequiredArg<List<String>> params;
        ManageHome(String action) {
            super(action,"Manage homes and temporary invitations");
            this.action=action;
            params=withListRequiredArg("name","Name and options",ArgTypes.STRING);
            requireNoPermission();
        }
        protected void execute(CommandContext ctx,Store<EntityStore> store,Ref<EntityStore> ref,PlayerRef player,World world) {
            if (!config.isHomesEnabled() || !xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(ctx.sender(),PERMISSION_NODE)) {
                Messages.noPerm(ctx,"/home"); return;
            }
            var id=player.getUuid();
            var args=ctx.get(params);
            if (args.isEmpty()) return;
            String name=args.getFirst();
            var data=storage.getPlayerData(id);
            var home=homeManager.getHome(id,name);
            invites.values().removeIf(i -> i.expiry()<=System.currentTimeMillis());
            if (action.equals("visit")) {
                var pass=invites.get(name);
                if (pass==null || !pass.guest().equals(id) || data.isIgnoring(pass.owner()) || storage.getPlayerData(pass.owner()).isIgnoring(id) ||
                        homeManager.getHome(pass.owner(),pass.home().getName())!=pass.home()) {
                    Messages.errKey(ctx,"home.not_found",Map.of()); return;
                }
                if (!cooldowns.canUse(ctx,player,CooldownKeys.HOME,"/home",BYPASS_PERMISSION,world)) return;
                teleportToHome(ctx,store,ref,player,world,pass.home().getName(),pass.home());
                return;
            }
            if (action.equals("revoke")) {
                invites.values().removeIf(i -> i.owner().equals(id) && i.home().getName().equalsIgnoreCase(name));
            } else if (action.equals("default") && name.equalsIgnoreCase("off")) {
                data.preferenceSet("defaultHome","");
            } else if (home==null) {
                Messages.errKey(ctx,"home.not_found",Map.of()); return;
            } else if (action.equals("default")) {
                data.preferenceSet("defaultHome",name);
            } else if (action.equals("rename") && args.size()==2 && args.getLast().matches("[A-Za-z0-9_-]{1,32}")) {
                String to=args.getLast();
                synchronized(data) {
                    if (homeManager.hasHome(id,to)) { Messages.errKey(ctx,"home.duplicate_name",Map.of()); return; }
                    data.getHomes().remove(name.toLowerCase());
                    data.getHomes().put(to.toLowerCase(),new HomeModel(to,home.getWorldId(),home.getWorldName(),home.x(),home.y(),home.z(),home.yaw(),home.pitch()));
                    if (data.preference("defaultHome","").equalsIgnoreCase(name)) data.preferenceSet("defaultHome",to);
                }
            } else if (action.equals("invite") && args.size()==2) {
                var guest=storage.resolvePlayerIdByName(args.getLast());
                var recipient=guest==null?null:com.hypixel.hytale.server.core.universe.Universe.get().getPlayer(guest);
                if (recipient==null || xyz.thelegacyvoyage.hyessentialsx.HyEssentialsXPlugin.getInstance().getConfigManager().maintenanceActive() || storage.getPlayerData(guest).isIgnoring(id) ||
                        storage.getPlayerData(guest).preference("tpa","on").equals("off")) {
                    Messages.errKey(ctx,"player.not_found",Map.of()); return;
                }
                if (invites.values().stream().anyMatch(i -> i.owner().equals(id) && i.guest().equals(guest))) {
                    Messages.warnKey(ctx,"home.pending_invite",Map.of()); return;
                }
                String token=java.util.UUID.randomUUID().toString().substring(0,12);
                invites.put(token,new Invitation(id,guest,home,System.currentTimeMillis()+900000L));
                Messages.sendPrefixedKey(recipient,"home.invited",Map.of("player",player.getUsername(),"code",token));
            } else { Messages.errKey(ctx,"home.manage_usage",Map.of()); return; }
            storage.savePlayerDataAsync(id,data);
            Messages.okKey(ctx,"home.changed",Map.of("name",name));
        }
    }

    private final class PlayerHomesCommand extends AbstractPlayerCommand {

        private final RequiredArg<String> playerArg;

        private PlayerHomesCommand() {
            super("player", "View or use another player's homes");
            this.setPermissionGroups();
            this.playerArg = withRequiredArg("player", "Player name", ArgTypes.STRING);
            this.addUsageVariant(new PlayerHomeTeleportCommand());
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
            handlePlayerHomes(context, store, ref, playerRef, world, context.get(playerArg), null);
        }

        private final class PlayerHomeTeleportCommand extends AbstractPlayerCommand {
            private final RequiredArg<String> playerArg;
            private final RequiredArg<List<String>> otherHomeArg;

            private PlayerHomeTeleportCommand() {
                super("Use another player's named home");
                this.setPermissionGroups();
                this.playerArg = withRequiredArg("player", "Player name", ArgTypes.STRING);
                this.otherHomeArg = withListRequiredArg("home", "Home name", ArgTypes.STRING);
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
                List<String> parts = context.get(otherHomeArg);
                handlePlayerHomes(context, store, ref, playerRef, world, context.get(playerArg),
                        parts == null ? null : String.join(" ", parts));
            }
        }
    }
}




