package xyz.thelegacyvoyage.hyessentialsx.commands.chat;

import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.CommandBase;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;

import javax.annotation.Nonnull;

public final class ClearChatCommand extends CommandBase {

    private static final String PERMISSION_NODE = "hyessentialsx.clearchat.self";

    public ClearChatCommand() {
        super("clearchat", "Clears the chat");
        this.setPermissionGroups();
        setAllowsExtraArguments(true);
        xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.apply(this, PERMISSION_NODE);
        this.addAliases(new String[]{"cc"});
    }

    {
        requireNoPermission();
    }

    @Override
    protected void executeSync(@Nonnull CommandContext context) {
        if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
            Messages.noPerm(context, "/clearchat");
            return;
        }

        String[] parts=context.getInputString().strip().split("\\s+",2);
        String name=parts.length==1?"self":parts[1];
        var actor=xyz.thelegacyvoyage.hyessentialsx.util.CommandSenderUtil.resolvePlayer(context);
        boolean global="all".equalsIgnoreCase(name);
        if (global && !xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(),"hyessentialsx.clearchat.all")) {
            Messages.noPerm(context,"/clearchat all"); return;
        }
        if ("self".equalsIgnoreCase(name)) {
            if (actor==null) { Messages.errKey(context,"error.player_only",java.util.Map.of()); return; }
            name=actor.getUsername();
        }
        if (!global && (actor==null || !actor.getUsername().equalsIgnoreCase(name))
                && !xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(),"hyessentialsx.clearchat.other")) {
            Messages.noPerm(context,"/clearchat <player>"); return;
        }
        for (PlayerRef player : Universe.get().getPlayers()) {
            if (!global && !player.getUsername().equalsIgnoreCase(name)) continue;
            for (int i = 0; i < 100; i++) {
                player.sendMessage(Messages.m(""));
            }
        }
    }
}




