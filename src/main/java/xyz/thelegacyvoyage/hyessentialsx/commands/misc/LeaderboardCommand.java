package xyz.thelegacyvoyage.hyessentialsx.commands.misc;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.CommandBase;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import xyz.thelegacyvoyage.hyessentialsx.managers.CommandCooldownManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.LeaderboardDefinition;
import xyz.thelegacyvoyage.hyessentialsx.managers.StatsManager;
import xyz.thelegacyvoyage.hyessentialsx.ui.LeaderboardUI;
import xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.CommandSenderUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.CooldownKeys;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;

public final class LeaderboardCommand extends CommandBase {

    private static final String PERMISSION_NODE = "hyessentialsx.leaderboard";
    private static final String BYPASS_PERMISSION = "hyessentialsx.leaderboard.bypass";
    private static final int MAX_LIMIT = 25;

    private final StatsManager stats;
    private final CommandCooldownManager cooldowns;

    public LeaderboardCommand(@Nonnull StatsManager stats,
                              @Nonnull CommandCooldownManager cooldowns) {
        super("leaderboard", "Shows stat leaderboards");
        this.stats = stats;
        this.cooldowns = cooldowns;
        this.setPermissionGroups();
        CommandPermissionUtil.apply(this, PERMISSION_NODE);
        this.addAliases(new String[]{"leaderboards", "lb"});
        this.addSubCommand(new CommandBase("season","Preview or archive a leaderboard") {
            { setAllowsExtraArguments(true); requireNoPermission(); }
            protected void executeSync(CommandContext ctx) {
                if (!CommandPermissionUtil.hasPermission(ctx.sender(),"hyessentialsx.season")) { Messages.noPerm(ctx,"/leaderboard season"); return; }
                var words=ctx.getInputString().strip().split("\\s+");
                var selected=words.length>=4?LeaderboardDefinition.resolve(words[3]):null;
                if (selected==null || !words[2].matches("[a-zA-Z0-9_-]{1,40}")) {
                    Messages.errKey(ctx,"season.usage",Map.of()); return;
                }
                var ranking=stats.topPlayers(selected.category(),selected.stat(),100,LeaderboardUI.EXEMPT_PERMISSION);
                int rank=0,index=0;
                long last=-1;
                for (var e:ranking) {
                    index++;
                    if (last!=e.value()) rank=index;
                    last=e.value();
                    if (rank<=10) Messages.send(ctx,rank+". "+e.playerName()+" "+e.value());
                }
                if (words.length==5 && words[4].equals("archive")) {
                    try {
                        var target=xyz.thelegacyvoyage.hyessentialsx.HyEssentialsXPlugin.getInstance().archiveFolder();
                        java.nio.file.Files.createDirectories(target);
                        java.nio.file.Files.writeString(target.resolve(words[2]+"-"+selected.stat()+".json"),
                            new com.google.gson.Gson().toJson(ranking),java.nio.file.StandardOpenOption.CREATE_NEW);
                        Messages.okKey(ctx,"season.saved",Map.of());
                    } catch (java.io.IOException ex) { Messages.errKey(ctx,"season.failed",Map.of()); }
                }
            }
        });
        this.addUsageVariant(new LeaderboardStatCommand());
        this.addUsageVariant(new LeaderboardStatLimitCommand());
    }

    {
        requireNoPermission();
    }

    @Override
    protected void executeSync(@Nonnull CommandContext context) {
        if (!CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
            Messages.noPerm(context, "/leaderboard");
            return;
        }
        if (!stats.isEnabled()) {
            Messages.errKey(context, "stats.disabled", Map.of());
            return;
        }

        showLeaderboard(context, null, null);
    }

    private void showLeaderboard(@Nonnull CommandContext context, String statInput, Integer requestedLimit) {
        if (statInput != null && statInput.matches("\\d+")) {
            requestedLimit = parsePositive(statInput);
            statInput = null;
        }

        LeaderboardDefinition selection = LeaderboardDefinition.resolve(statInput);
        if (selection == null) {
            Messages.errKey(context, "leaderboard.invalid_stat", Map.of());
            return;
        }

        PlayerRef playerRef = CommandSenderUtil.resolvePlayer(context);
        if (playerRef != null) {
            if (!cooldowns.canUse(context, playerRef, CooldownKeys.LEADERBOARD, "/leaderboard", BYPASS_PERMISSION)) {
                return;
            }
            if (!cooldowns.apply(playerRef, CooldownKeys.LEADERBOARD)) {
                return;
            }
        }
        if (playerRef != null && openUi(playerRef, selection)) {
            return;
        }

        int limit = 10;
        if (requestedLimit != null && requestedLimit > 0) {
            limit = Math.min(MAX_LIMIT, requestedLimit);
        }

        List<StatsManager.LeaderboardEntry> entries = stats.topPlayers(
                selection.category(),
                selection.stat(),
                limit,
                LeaderboardUI.EXEMPT_PERMISSION
        );
        if (entries.isEmpty()) {
            Messages.warnKey(context, "leaderboard.empty", Map.of("stat", selection.display()));
            return;
        }

        Messages.sendKey(context, "leaderboard.header", Map.of("stat", selection.display()));
        for (int i = 0; i < entries.size(); i++) {
            StatsManager.LeaderboardEntry entry = entries.get(i);
            Messages.sendKey(context, "leaderboard.line", Map.of(
                    "index", String.valueOf(i + 1),
                    "player", entry.playerName(),
                    "value", formatValue(selection, entry.value())
            ));
        }
    }

    private final class LeaderboardStatCommand extends CommandBase {
        private final RequiredArg<String> statArg;

        private LeaderboardStatCommand() {
            super("Shows a stat leaderboard");
            this.statArg = withRequiredArg("stat", "Stat to rank", ArgTypes.STRING);
            this.statArg.suggest(LeaderboardCommand.this::suggestStats);
        }

        {
            requireNoPermission();
        }

        @Override
        protected void executeSync(@Nonnull CommandContext context) {
            if (!CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
                Messages.noPerm(context, "/leaderboard");
                return;
            }
            if (!stats.isEnabled()) {
                Messages.errKey(context, "stats.disabled", Map.of());
                return;
            }
            showLeaderboard(context, context.get(statArg), null);
        }
    }

    private final class LeaderboardStatLimitCommand extends CommandBase {
        private final RequiredArg<String> statArg;
        private final RequiredArg<Integer> limitArg;

        private LeaderboardStatLimitCommand() {
            super("Shows a stat leaderboard with a custom limit");
            this.statArg = withRequiredArg("stat", "Stat to rank", ArgTypes.STRING);
            this.limitArg = withRequiredArg("limit", "Number of players to show", ArgTypes.INTEGER);
            this.statArg.suggest(LeaderboardCommand.this::suggestStats);
        }

        {
            requireNoPermission();
        }

        @Override
        protected void executeSync(@Nonnull CommandContext context) {
            if (!CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
                Messages.noPerm(context, "/leaderboard");
                return;
            }
            if (!stats.isEnabled()) {
                Messages.errKey(context, "stats.disabled", Map.of());
                return;
            }
            showLeaderboard(context, context.get(statArg), context.get(limitArg));
        }
    }

    @Nonnull
    private String formatValue(@Nonnull LeaderboardDefinition selection, long value) {
        if (selection.distance()) {
            return stats.formatDistance(value);
        }
        return stats.formatNumber(value);
    }

    private boolean openUi(@Nonnull PlayerRef viewer, @Nonnull LeaderboardDefinition selection) {
        Ref<EntityStore> ref = viewer.getReference();
        if (ref == null || !ref.isValid()) {
            return false;
        }
        if (viewer.getWorldUuid() == null) {
            return false;
        }
        World world = Universe.get().getWorld(viewer.getWorldUuid());
        if (world == null) {
            return false;
        }
        world.execute(() -> {
            if (!ref.isValid()) {
                return;
            }
            Store<EntityStore> store = ref.getStore();
            if (store == null) {
                return;
            }
            Player player = store.getComponent(ref, Player.getComponentType());
            if (player == null) {
                return;
            }
            new LeaderboardUI(viewer, stats, selection).open(player, ref, store);
        });
        return true;
    }

    private Integer parsePositive(@Nonnull String input) {
        try {
            int value = Integer.parseInt(input);
            return value > 0 ? value : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private void suggestStats(com.hypixel.hytale.server.core.command.system.CommandSender sender,
                              String input,
                              int offset,
                              com.hypixel.hytale.server.core.command.system.suggestion.SuggestionResult result) {
        String normalized = input == null ? "" : input.trim().toLowerCase(java.util.Locale.ROOT);
        for (String stat : List.of(
                "player_kills", "mob_kills", "deaths", "damage_dealt", "damage_taken",
                "distance_traveled", "messages_sent", "times_connected", "drops",
                "mined:<id>", "placed:<id>", "crafted:<id>", "dropped:<id>",
                "picked_up:<id>", "killed:<id>", "killed_by:<id>"
        )) {
            if (normalized.isEmpty() || stat.startsWith(normalized)) {
                result.suggest(stat);
            }
        }
    }
}
