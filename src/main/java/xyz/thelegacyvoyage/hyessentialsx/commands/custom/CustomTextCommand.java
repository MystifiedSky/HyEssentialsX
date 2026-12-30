package xyz.thelegacyvoyage.hyessentialsx.commands.custom;

import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.CommandBase;
import xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil;
import xyz.thelegacyvoyage.hyessentialsx.managers.CustomCommandManager;
import xyz.thelegacyvoyage.hyessentialsx.util.CommandSenderUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;
import xyz.thelegacyvoyage.hyessentialsx.util.PlaceholderApiUtil;

import javax.annotation.Nonnull;
import java.util.Map;

public final class CustomTextCommand extends CommandBase {

    private final CustomCommandManager manager;
    private final ConfigManager config;
    private final String permission;
    private final String commandName;
    private static final java.util.Set<java.util.UUID> RUNNING=java.util.concurrent.ConcurrentHashMap.newKeySet();

    public CustomTextCommand(@Nonnull CustomCommandManager manager,
                             @Nonnull ConfigManager config,
                             @Nonnull String name,
                             @Nonnull String permission,
                             @Nonnull java.util.List<String> aliases) {
        super(name, "Custom command");
        this.manager = manager;
        this.config = config;
        this.commandName = name.toLowerCase();
        this.permission = permission;
        this.setPermissionGroups();
        CommandPermissionUtil.apply(this, permission);
        if (!aliases.isEmpty()) {
            this.addAliases(aliases.toArray(new String[0]));
        }
    }

    {
        requireNoPermission();
    }

    @Override
    protected void executeSync(@Nonnull CommandContext context) {
        if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), permission)) {
            Messages.noPerm(context, "/" + this.getName());
            return;
        }
        var definition = manager.getCommandOrNull(commandName);
        if (definition == null) {
            Messages.errKey(context, "custom.unavailable", Map.of());
            return;
        }
        var player = CommandSenderUtil.resolvePlayer(context);
        if (!definition.actions().isEmpty()) {
            if (player==null || !RUNNING.add(player.getUuid())) { Messages.errKey(context,"custom.unavailable",Map.of()); return; }
            var api=com.hypixel.hytale.server.core.command.system.CommandManager.get();
            var sender=context.sender();
            var future=java.util.concurrent.CompletableFuture.<Void>completedFuture(null);
            for (String step:definition.actions()) {
                String line=step.replaceFirst("^/","").replace("{player}",player.getUsername());
                future=future.thenCompose(unused->{
                    var name=line.split("\\s+",2)[0];
                    var command=api.resolveCommand(name);
                    if (!name.matches("[a-zA-Z0-9_-]+") || command==null || !command.hasPermission(sender)
                            || manager.getCommandOrNull(command.getName())!=null || line.contains("\n") || line.contains("\r") || line.contains(";"))
                        return java.util.concurrent.CompletableFuture.failedFuture(new IllegalArgumentException());
                    return api.handleCommand(sender,line);
                });
            }
            future.whenComplete((result,error)->{
                RUNNING.remove(player.getUuid());
                if (error!=null) Messages.errKey(context,"custom.unavailable",Map.of());
            });
        }
        if (definition.getMessage().isBlank()) return;
        if (player == null) {
            Messages.send(context, definition.getMessage());
            return;
        }
        context.sendMessage(PlaceholderApiUtil.apply(player, definition.getMessage()));
    }
}

