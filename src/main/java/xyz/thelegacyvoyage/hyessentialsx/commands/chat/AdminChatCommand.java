package xyz.thelegacyvoyage.hyessentialsx.commands.chat;

import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import xyz.thelegacyvoyage.hyessentialsx.managers.AdminChatManager;
import xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class AdminChatCommand extends AbstractPlayerCommand {

    private static final String PERMISSION_NODE = "hyessentialsx.adminchat";

    private final AdminChatManager adminChatManager;
    private final ConfigManager config;
    private final xyz.thelegacyvoyage.hyessentialsx.managers.MuteManager mutes;

    public AdminChatCommand(@Nonnull AdminChatManager adminChatManager, @Nonnull ConfigManager config, xyz.thelegacyvoyage.hyessentialsx.managers.MuteManager mutes) {
        super("adminchat", "Sends admin message");
        this.adminChatManager = adminChatManager;
        this.config = config;
        this.mutes = mutes;
        this.setPermissionGroups();
        xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.apply(this, PERMISSION_NODE);
        this.addAliases(new String[]{"a"});
        this.addUsageVariant(new AdminChatMessageCommand());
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
            Messages.noPerm(context, "/adminchat");
            return;
        }
        if (!config.isAdminChatEnabled()) {
            Messages.errKey(context, "adminchat.disabled", Map.of());
            return;
        }

        boolean enabled = adminChatManager.toggle(playerRef.getUuid());
        Messages.okKey(context, enabled ? "adminchat.enabled" : "adminchat.disabled_toggle", Map.of());
    }

    private void sendAdminMessage(@Nonnull PlayerRef sender, @Nonnull String message) {
        List<PlayerRef> targets = new ArrayList<>();
        for (PlayerRef ref : Universe.get().getPlayers()) {
            if (hasAdminChatPermission(ref)) {
                targets.add(ref);
            }
        }

        for (PlayerRef target : targets) {
            String formatted = Messages.tr(target, "adminchat.format",
                    Map.of("player", sender.getUsername(), "message", message));
            Messages.send(target, formatted);
        }
    }

    private boolean hasAdminChatPermission(@Nonnull PlayerRef ref) {
        return CommandPermissionUtil.hasPermission(ref, PERMISSION_NODE);
    }

    private final class AdminChatMessageCommand extends AbstractPlayerCommand {
        private final RequiredArg<List<String>> msgArg;

        private AdminChatMessageCommand() {
            super("Sends an admin-chat message");
            this.msgArg = withListRequiredArg("message", "Message", ArgTypes.STRING);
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
                Messages.noPerm(context, "/adminchat");
                return;
            }
            if (!config.isAdminChatEnabled()) {
                Messages.errKey(context, "adminchat.disabled", Map.of());
                return;
            }
            if (mutes.isMuted(playerRef.getUuid())) {
                Messages.errKey(context, "mute.blocked", Map.of());
                return;
            }
            List<String> parts = context.get(msgArg);
            String message = parts == null ? "" : String.join(" ", parts);
            if (message.isBlank()) {
                Messages.errKey(context, "adminchat.message_required", Map.of());
                return;
            }
            sendAdminMessage(playerRef, message);
        }
    }
}




