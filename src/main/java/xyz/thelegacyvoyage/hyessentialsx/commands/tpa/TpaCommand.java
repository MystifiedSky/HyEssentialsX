package xyz.thelegacyvoyage.hyessentialsx.commands.tpa;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import xyz.thelegacyvoyage.hyessentialsx.managers.TPManager;
import xyz.thelegacyvoyage.hyessentialsx.ui.TpaUI;
import xyz.thelegacyvoyage.hyessentialsx.managers.CommandCooldownManager;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;
import xyz.thelegacyvoyage.hyessentialsx.util.CooldownKeys;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;

import javax.annotation.Nonnull;

public final class TpaCommand extends AbstractPlayerCommand {

    private static final String PERMISSION_NODE = "hyessentialsx.tpa";
    private static final String BYPASS_PERMISSION = "hyessentialsx.tpa.bypass";

    private final TPManager tpManager;
    private final ConfigManager config;
    private final CommandCooldownManager cooldowns;

    public TpaCommand(@Nonnull TPManager tpManager,
                      @Nonnull ConfigManager config,
                      @Nonnull CommandCooldownManager cooldowns) {
        super("tpa", "Request to teleport to another player");
        this.tpManager = tpManager;
        this.config = config;
        this.cooldowns = cooldowns;
        this.setPermissionGroups();
        this.addUsageVariant(new RequestSubCommand());
        this.addSubCommand(new GuiSubCommand());
        this.addSubCommand(new com.hypixel.hytale.server.core.command.system.basecommands.CommandBase("pending", "List requests") {
            { requireNoPermission(); }
            protected void executeSync(CommandContext ctx) {
                var player = xyz.thelegacyvoyage.hyessentialsx.util.CommandSenderUtil.resolvePlayer(ctx);
                if (player == null || !xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(ctx.sender(), PERMISSION_NODE)) {
                    Messages.noPerm(ctx,"/tpa pending"); return;
                }
                var requests = tpManager.requests(player.getUuid());
                var sent=tpManager.outgoing(player.getUuid());
                for (var r:sent) {
                    var to=com.hypixel.hytale.server.core.universe.Universe.get().getPlayer(r.sender());
                    if (to!=null) Messages.sendKey(ctx,"tpa.sent.entry",java.util.Map.of(
                        "player",to.getUsername(),"type",r.type().name(),"age",""+r.age(),"remaining",r.remaining()<0?"-":""+r.remaining()));
                }
                if (sent.isEmpty() && requests.isEmpty()) Messages.sendKey(ctx,"tpa.accept.none",java.util.Map.of());
                for (var r : requests) {
                    var from = com.hypixel.hytale.server.core.universe.Universe.get().getPlayer(r.sender());
                    if (from != null) Messages.sendKey(ctx,"tpa.pending.entry",java.util.Map.of(
                        "player",from.getUsername(),"id",r.id(),"type",r.type().name(),
                        "age",String.valueOf(r.age()),"remaining",r.remaining()<0?"-":String.valueOf(r.remaining())));
                }
            }
        });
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
            Messages.noPerm(context, "/tpa");
            return;
        }
        if (!config.isTpaEnabled()) {
            Messages.errKey(context, "tpa.disabled", java.util.Map.of());
            return;
        }

        openTpaGui(context, store, ref, playerRef);
    }

    private void sendTpaRequest(@Nonnull CommandContext context,
                                @Nonnull PlayerRef playerRef,
                                @Nonnull PlayerRef target,
                                @Nonnull World world) {
        if (!cooldowns.canUse(context, playerRef, CooldownKeys.TPA, "/tpa", BYPASS_PERMISSION, world)) {
            return;
        }

        if (target.getUuid().equals(playerRef.getUuid())) {
            Messages.errKey(context, "tpa.self", java.util.Map.of());
            return;
        }

        if (tpManager.unavailable(target.getUuid(),playerRef.getUuid())) {
            Messages.warnKey(context, "player.not_found", java.util.Map.of("player", target.getUsername()));
            return;
        }

        boolean created = tpManager.addTpaRequest(playerRef.getUuid(), target.getUuid());
        if (!created) {
            Messages.warnKey(context, "tpa.request.pending", java.util.Map.of("player", target.getUsername()));
            return;
        }

        Messages.okKey(context, "tpa.request.sent", java.util.Map.of("player", target.getUsername()));
        Messages.sendKey(target, "tpa.request.received", java.util.Map.of("player", playerRef.getUsername()));
        cooldowns.apply(playerRef, CooldownKeys.TPA);
    }

    private void openTpaGui(@Nonnull CommandContext context,
                            @Nonnull Store<EntityStore> store,
                            @Nonnull Ref<EntityStore> ref,
                            @Nonnull PlayerRef playerRef) {
        if (config.isTpaGuiEnabled()) {
            Player player = store.getComponent(ref, Player.getComponentType());
            if (player == null) {
                Messages.errKey(context, "tpa.ui_failed", java.util.Map.of());
                return;
            }
            TpaUI page = new TpaUI(playerRef, tpManager, cooldowns, config, null);
            page.open(player, ref, store);
            return;
        }
        Messages.errKey(context, "tpa.usage", java.util.Map.of());
    }

    private final class RequestSubCommand extends AbstractPlayerCommand {
        private final RequiredArg<PlayerRef> targetArg;

        private RequestSubCommand() {
            super("Request to teleport to another player");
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
                Messages.noPerm(context, "/tpa");
                return;
            }
            if (!config.isTpaEnabled()) {
                Messages.errKey(context, "tpa.disabled", java.util.Map.of());
                return;
            }
            PlayerRef target = context.get(targetArg);
            if (target == null) {
                Messages.errKey(context, "player.not_found", java.util.Map.of());
                return;
            }
            sendTpaRequest(context, playerRef, target, world);
        }
    }

    private final class GuiSubCommand extends AbstractPlayerCommand {
        private GuiSubCommand() {
            super("gui", "Open the TPA request menu");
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
                Messages.noPerm(context, "/tpa gui");
                return;
            }
            if (!config.isTpaEnabled()) {
                Messages.errKey(context, "tpa.disabled", java.util.Map.of());
                return;
            }
            openTpaGui(context, store, ref, playerRef);
        }
    }
}




