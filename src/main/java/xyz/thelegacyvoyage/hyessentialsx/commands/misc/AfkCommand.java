package xyz.thelegacyvoyage.hyessentialsx.commands.misc;

import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import xyz.thelegacyvoyage.hyessentialsx.managers.AfkManager;
import xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.CommandCooldownManager;
import xyz.thelegacyvoyage.hyessentialsx.util.CooldownKeys;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;

import javax.annotation.Nonnull;

public final class AfkCommand extends AbstractPlayerCommand {

    private static final String PERMISSION_NODE = "hyessentialsx.afk";
    private static final String BYPASS_PERMISSION = "hyessentialsx.afk.bypass";

    private final AfkManager afk;
    private final ConfigManager config;
    private final CommandCooldownManager cooldowns;

    public AfkCommand(@Nonnull AfkManager afk, @Nonnull ConfigManager config, @Nonnull CommandCooldownManager cooldowns) {
        super("afk", "Toggle AFK status");
        this.afk = afk;
        this.config = config;
        this.cooldowns = cooldowns;
        this.setPermissionGroups();
        setAllowsExtraArguments(true);
        CommandPermissionUtil.apply(this, PERMISSION_NODE);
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
            Messages.noPerm(context, "/afk");
            return;
        }
        if (!config.isAfkEnabled()) {
            Messages.errKey(context, "afk.disabled", java.util.Map.of());
            return;
        }
        if (!cooldowns.canUse(context, playerRef, CooldownKeys.AFK, "/afk", BYPASS_PERMISSION)) {
            return;
        }

        String[] tokens=context.getInputString().strip().split("\\s+");
        if (tokens.length>1) {
            if (!CommandPermissionUtil.hasPermission(context.sender(),"hyessentialsx.afk.other")) {
                Messages.noPerm(context,"/afk <player>"); return;
            }
            var other=com.hypixel.hytale.server.core.universe.Universe.get().getPlayers().stream()
                .filter(p -> p.getUsername().equalsIgnoreCase(tokens[1])).findFirst().orElse(null);
            if (other==null) { Messages.errKey(context,"player.not_found",java.util.Map.of()); return; }
            afk.toggleAfk(other);
        } else afk.toggleAfk(playerRef);
        cooldowns.apply(playerRef, CooldownKeys.AFK);
    }
}

