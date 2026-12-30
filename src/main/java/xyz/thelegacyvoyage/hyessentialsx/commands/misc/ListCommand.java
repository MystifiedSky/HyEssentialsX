package xyz.thelegacyvoyage.hyessentialsx.commands.misc;

import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.CommandBase;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import xyz.thelegacyvoyage.hyessentialsx.managers.CommandCooldownManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.NicknameManager;
import xyz.thelegacyvoyage.hyessentialsx.util.CommandSenderUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.CooldownKeys;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;

import xyz.thelegacyvoyage.hyessentialsx.managers.VanishManager;
import xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil;
import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

public final class ListCommand extends CommandBase {

    private static final String PERMISSION_NODE = "hyessentialsx.list";
    private static final String BYPASS_PERMISSION = "hyessentialsx.list.bypass";

    private final CommandCooldownManager cooldowns;
    private final VanishManager vanish;
    private final xyz.thelegacyvoyage.hyessentialsx.managers.AfkManager afk;
    private final NicknameManager nicknames;

    public ListCommand(@Nonnull CommandCooldownManager cooldowns,
                       @Nonnull NicknameManager nicknames, @Nonnull VanishManager vanish, xyz.thelegacyvoyage.hyessentialsx.managers.AfkManager afk) {
        super("list", "Shows all online players");
        this.cooldowns = cooldowns;
        this.vanish = vanish;
        this.afk = afk;
        this.nicknames = nicknames;
        this.setPermissionGroups();
        xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.apply(this, PERMISSION_NODE);
        this.addAliases(new String[]{"online", "playerlist", "plist", "who"});
    }

    {
        requireNoPermission();
    }

    @Override
    protected void executeSync(@Nonnull CommandContext context) {
        if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
            Messages.noPerm(context, "/list");
            return;
        }
        PlayerRef actor = CommandSenderUtil.resolvePlayer(context);
        if (actor != null) {
            if (!cooldowns.canUse(context, actor, CooldownKeys.LIST, "/list", BYPASS_PERMISSION)) {
                return;
            }
            if (!cooldowns.apply(actor, CooldownKeys.LIST)) {
                return;
            }
        }

        List<String> names = new ArrayList<>();
        boolean seeHidden = CommandPermissionUtil.hasPermission(context.sender(), "hyessentialsx.vanish.others");
        for (PlayerRef ref : Universe.get().getPlayers()) {
            if (!vanish.visibleInList(actor == null ? null : actor.getUuid(), ref.getUuid(), seeHidden)) continue;
            names.add(nicknames.displayName(ref)+(afk.isAfk(ref.getUuid())?" [AFK]":""));
        }

        Messages.send(context, Messages.tr(actor, "list.format", java.util.Map.of(
                "count", String.valueOf(names.size()),
                "players", String.join(", ", names)
        )));
    }
}




