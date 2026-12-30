package xyz.thelegacyvoyage.hyessentialsx.commands.moderation;

import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.CommandBase;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.CommandSenderUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;

public final class KickAllCommand extends CommandBase {

    private static final String PERMISSION_NODE = "hyessentialsx.kickall";
    private final RequiredArg<List<String>> reasonArg;

    public KickAllCommand() {
        super("kickall", "Kick all online players except the executor");
        this.setPermissionGroups();
        CommandPermissionUtil.apply(this, PERMISSION_NODE);
        this.reasonArg = withListRequiredArg("reason", "Kick reason", ArgTypes.STRING);
    }

    {
        requireNoPermission();
    }

    @Override
    protected void executeSync(@Nonnull CommandContext context) {
        if (!CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
            Messages.noPerm(context, "/kickall");
            return;
        }
        PlayerRef actor = CommandSenderUtil.resolvePlayer(context);
        var args=context.get(reasonArg);
        boolean scoped=!args.isEmpty() && args.getFirst().equalsIgnoreCase("world");
        var world=scoped && args.size()>1?Universe.get().getWorld(args.get(1)):null;
        if (scoped && world==null) { Messages.errKey(context,"error.world_not_loaded",Map.of()); return; }
        boolean preview=scoped && (args.size()<4 || !args.get(2).equalsIgnoreCase("confirm"));
        String reason=preview?"":String.join(" ",args.subList(scoped?3:0,args.size())).trim();
        if (reason.isBlank()) {
            reason = "Kicked by staff.";
        }
        int count = 0;
        for (PlayerRef target : Universe.get().getPlayers()) {
            if (target == null) continue;
            if (scoped && (target.getWorldUuid()==null || Universe.get().getWorld(target.getWorldUuid())!=world
                    || CommandPermissionUtil.hasPermission(target,"hyessentialsx.kickall.bypass"))) continue;
            if (actor != null && actor.getUuid().equals(target.getUuid())) continue;
            if (preview) { count++; continue; }
            try {
                target.getPacketHandler().disconnect(Messages.m(reason));
                count++;
            } catch (Exception ignored) {
            }
        }
        Messages.okKey(context, preview?"kickall.preview":"kickall.done", Map.of("count", String.valueOf(count)));
    }
}
