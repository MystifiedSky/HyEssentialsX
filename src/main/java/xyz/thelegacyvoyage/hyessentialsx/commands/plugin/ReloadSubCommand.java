package xyz.thelegacyvoyage.hyessentialsx.commands.plugin;

import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.CommandBase;

import xyz.thelegacyvoyage.hyessentialsx.HyEssentialsXPlugin;

import javax.annotation.Nonnull;

/**
 * /hyessentialsx reload - Reload plugin configuration
 */
public class ReloadSubCommand extends CommandBase {

    private static final String PERMISSION_NODE = "hyessentialsx.reload";

    public ReloadSubCommand() {
        super("reload", "Reload plugin configuration");
        this.setPermissionGroups();
        setAllowsExtraArguments(true);
        xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.apply(this, PERMISSION_NODE);
    }

    {
        requireNoPermission();
    }

    @Override
    protected void executeSync(@Nonnull CommandContext context) {
        if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
            xyz.thelegacyvoyage.hyessentialsx.util.Messages.noPerm(context, "/hyessentialsx reload");
            return;
        }
        HyEssentialsXPlugin plugin = HyEssentialsXPlugin.getInstance();

        if (plugin == null) {
            context.sendMessage(Message.raw("Error: Plugin not loaded"));
            return;
        }

        try {
            var changed=plugin.getConfigManager().previewReload();
            if (context.getInputString().strip().split("\\s+").length>2) {
                context.sendMessage(Message.raw("Preview only. Changed keys: "+changed.size()));
                changed.stream().limit(40).forEach(k->context.sendMessage(Message.raw(k)));
                context.sendMessage(Message.raw("Restart for storage and hologram enablement changes. Added or unknown keys start with +."));
                return;
            }
        } catch (Exception invalid) {
            context.sendMessage(Message.raw("Invalid configuration. Reload cancelled. Check JSON, language files, commands.yml and setting types."));
            return;
        }
        context.sendMessage(Message.raw("Reloading HyEssentialsX..."));

        plugin.reloadPlugin();
        if (plugin.getConfigManager().isHologramRestartPending()) {
            context.sendMessage(Message.raw("Restart the server to apply the change to holograms.enabled."));
        }

        context.sendMessage(Message.raw("HyEssentialsX reloaded successfully!"));
        context.sendMessage(Message.raw("Restart after changing storage type."));
    }
}

