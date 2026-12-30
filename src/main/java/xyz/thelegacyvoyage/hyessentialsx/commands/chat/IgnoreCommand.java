package xyz.thelegacyvoyage.hyessentialsx.commands.chat;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import xyz.thelegacyvoyage.hyessentialsx.managers.CommandCooldownManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.IgnoreManager;
import xyz.thelegacyvoyage.hyessentialsx.util.CooldownKeys;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;

import javax.annotation.Nonnull;
import java.util.Map;

public final class IgnoreCommand extends AbstractPlayerCommand {

    private static final String PERMISSION_NODE = "hyessentialsx.ignore";
    private static final String BYPASS_PERMISSION = "hyessentialsx.ignore.bypass";

    private final IgnoreManager ignoreManager;
    private final CommandCooldownManager cooldowns;
    private final RequiredArg<java.util.List<String>> targetArg;

    public IgnoreCommand(@Nonnull IgnoreManager ignoreManager,
                         @Nonnull CommandCooldownManager cooldowns) {
        super("ignore", "Toggle ignoring private messages from a player");
        this.ignoreManager = ignoreManager;
        this.cooldowns = cooldowns;
        this.setPermissionGroups();
        xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.apply(this, PERMISSION_NODE);
        this.targetArg = withListRequiredArg("player", "Name, UUID or list", ArgTypes.STRING);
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
            Messages.noPerm(context, "/ignore");
            return;
        }
        if (!cooldowns.canUse(context, playerRef, CooldownKeys.IGNORE, "/ignore", BYPASS_PERMISSION, world)) {
            return;
        }

        var args = context.get(targetArg);
        if (args.isEmpty()) return;
        String name = args.getFirst();
        long minutes = 0;
        if (name.equalsIgnoreCase("list")) {
            var owner = playerRef.getUuid();
            if (args.size() > 1) {
                if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), "hyessentialsx.ignore.inspect")) {
                    Messages.noPerm(context,"/ignore list <player>"); return;
                }
                owner = ignoreManager.resolve(args.get(1));
            }
            if (owner == null) Messages.errKey(context,"player.not_found",Map.of());
            else Messages.sendKey(context,"ignore.list",Map.of("players",ignoreManager.list(owner)));
            return;
        }
        if (name.equalsIgnoreCase("clear")) {
            if (args.size()!=2 || !"confirm".equalsIgnoreCase(args.get(1))) {
                Messages.warnKey(context,"ignore.confirm",Map.of()); return;
            }
            ignoreManager.clear(playerRef.getUuid());
            Messages.okKey(context,"ignore.list",Map.of("players","-")); return;
        }
        if (args.size()>1) {
            try { minutes = Long.parseLong(args.get(1)); } catch (NumberFormatException ignored) {}
            if (minutes<1 || minutes>525600 || args.size()!=2) {
                Messages.errKey(context,"ignore.duration",Map.of()); return;
            }
        }
        var target = ignoreManager.resolve(name);
        if (target == null) {
            Messages.errKey(context, "player.not_found", Map.of());
            return;
        }
        if (playerRef.getUuid().equals(target)) {
            Messages.errKey(context, "ignore.self", Map.of());
            return;
        }
        if (!cooldowns.apply(playerRef, CooldownKeys.IGNORE)) {
            return;
        }

        boolean ignoring = true;
        if (minutes > 0) ignoreManager.timed(playerRef.getUuid(),target,minutes);
        else ignoring = ignoreManager.toggleIgnore(playerRef.getUuid(), target);
        if (ignoring) {
            Messages.okKey(context, "ignore.enabled", Map.of("player", name));
        } else {
            Messages.okKey(context, "ignore.disabled", Map.of("player", name));
        }
    }
}
