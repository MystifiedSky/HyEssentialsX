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

public final class UnignoreCommand extends AbstractPlayerCommand {

    private static final String PERMISSION_NODE = "hyessentialsx.ignore";
    private static final String BYPASS_PERMISSION = "hyessentialsx.ignore.bypass";

    private final IgnoreManager ignoreManager;
    private final CommandCooldownManager cooldowns;
    private final RequiredArg<java.util.List<String>> targetArg;

    public UnignoreCommand(@Nonnull IgnoreManager ignoreManager,
                           @Nonnull CommandCooldownManager cooldowns) {
        super("unignore", "Stop ignoring private messages from a player");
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
            Messages.noPerm(context, "/unignore");
            return;
        }
        if (!cooldowns.canUse(context, playerRef, CooldownKeys.IGNORE, "/unignore", BYPASS_PERMISSION, world)) {
            return;
        }

        var args = context.get(targetArg);
        if (args.isEmpty()) return;
        String name = args.getFirst();
        long minutes = 0;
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

        if (ignoreManager.unignore(playerRef.getUuid(), target)) {
            Messages.okKey(context, "ignore.disabled", Map.of("player", name));
        } else {
            Messages.warnKey(context, "ignore.not_ignoring", Map.of("player", name));
        }
    }
}
