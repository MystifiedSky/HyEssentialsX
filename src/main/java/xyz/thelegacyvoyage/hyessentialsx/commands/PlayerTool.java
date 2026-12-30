package xyz.thelegacyvoyage.hyessentialsx.commands;

import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.CommandBase;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import xyz.thelegacyvoyage.hyessentialsx.util.*;
import java.util.*;

public final class PlayerTool extends CommandBase {
    @FunctionalInterface
    public interface Action { void run(CommandContext ctx, PlayerRef player, List<String> args); }
    private final Action action;
    private final String permission;

    public PlayerTool(String name, String description, String node, Action action) {
        super(name, description);
        this.action = action;
        this.permission = "hyessentialsx." + node;
        setPermissionGroups();
        requireNoPermission();
        CommandPermissionUtil.apply(this,permission);
        setAllowsExtraArguments(true);
    }

    @Override protected void executeSync(CommandContext ctx) {
        if (!CommandPermissionUtil.hasPermission(ctx.sender(),permission)) {
            Messages.noPerm(ctx,"/"+getName());
            return;
        }
        var player = CommandSenderUtil.resolvePlayer(ctx);
        if (player == null) { Messages.errKey(ctx,"error.player_only", Map.of()); return; }
        var input = List.of(ctx.getInputString().strip().split("\\s+"));
        action.run(ctx, player, input.subList(1,input.size()));
    }
}
