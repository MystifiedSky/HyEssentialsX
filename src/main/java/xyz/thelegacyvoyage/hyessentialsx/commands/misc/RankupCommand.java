package xyz.thelegacyvoyage.hyessentialsx.commands.misc;

import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import xyz.thelegacyvoyage.hyessentialsx.managers.EconomyManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.PlaytimeManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.PlaytimeRewardManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.RankupManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.StorageManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.CommandCooldownManager;
import xyz.thelegacyvoyage.hyessentialsx.models.RankupTier;
import xyz.thelegacyvoyage.hyessentialsx.ui.PlaytimeAdminUI;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;
import xyz.thelegacyvoyage.hyessentialsx.util.CooldownKeys;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;
import xyz.thelegacyvoyage.hyessentialsx.util.TimeUtil;

import javax.annotation.Nonnull;
import java.util.Locale;
import java.util.Map;

public final class RankupCommand extends AbstractPlayerCommand {

    private static final String PERMISSION_NODE = "hyessentialsx.rankup";
    private static final String ADMIN_PERMISSION = "hyessentialsx.playtime.admin";
    private static final String BYPASS_PERMISSION = "hyessentialsx.rankup.bypass";
    private final RankupManager rankups;
    private final EconomyManager economy;
    private final PlaytimeManager playtime;
    private final PlaytimeRewardManager rewards;
    private final StorageManager storage;
    private final ConfigManager config;
    private final CommandCooldownManager cooldowns;

    public RankupCommand(@Nonnull RankupManager rankups,
                         @Nonnull EconomyManager economy,
                         @Nonnull PlaytimeManager playtime,
                         @Nonnull PlaytimeRewardManager rewards,
                         @Nonnull StorageManager storage,
                         @Nonnull ConfigManager config,
                         @Nonnull CommandCooldownManager cooldowns) {
        super("rankup", "Ranks up to the next rank");
        this.addAliases(new String[]{"rewards"});
        this.rankups = rankups;
        this.economy = economy;
        this.playtime = playtime;
        this.rewards = rewards;
        this.storage = storage;
        this.config = config;
        this.cooldowns = cooldowns;
        this.setPermissionGroups();
        this.addSubCommand(new ConfirmCommand());
        addSubCommand(new xyz.thelegacyvoyage.hyessentialsx.commands.PlayerTool("why","Check rank requirements","rankup",(ctx,p,args) -> {
            if (!rankups.isEnabled()) { Messages.warnKey(ctx,"rankup.disabled",Map.of()); return; }
            var next=rankups.getNextTier(p.getUuid());
            if (next==null) { Messages.warnKey(ctx,"rankup.maxed",Map.of()); return; }
            var e=rankups.checkEligibility(p,next);
            long fee=cooldowns.getEffectivePrice(ctx.sender(),p,CooldownKeys.RANKUP,BYPASS_PERMISSION);
            Messages.sendKey(ctx,"rankup.why",Map.of("rank",next.getRank(),"cost",economy.formatAmount(e.cost),
                "fee",economy.formatAmount(fee),"balance",economy.formatAmount(economy.getBalance(p.getUuid())),
                "time",formatHours(e.playtimeMet?0:Math.max(0,next.getPlaytimeSeconds()-e.playtimeSeconds))));
            String benefit=config.rankBenefit(next.getRank());
            if (!benefit.isBlank()) Messages.sendKey(ctx,"community.setting",Map.of("key",next.getRank(),"value",benefit));
        }));
        this.addSubCommand(new AdminCommand());
        xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.apply(this, PERMISSION_NODE);
    }

    {
        requireNoPermission();
    }

    @Override
    protected void execute(
            @Nonnull CommandContext context,
            @Nonnull Store<EntityStore> store,
            @Nonnull Ref<EntityStore> ref,
            @Nonnull PlayerRef player,
            @Nonnull World world
    ) {
        if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
            Messages.noPerm(context, "/rankup");
            return;
        }
        if (!rankups.isEnabled()) {
            Messages.warnKey(context, "rankup.disabled", Map.of());
            return;
        }
        if (!cooldowns.canUse(context, player, CooldownKeys.RANKUP, "/rankup", BYPASS_PERMISSION, world)) {
            return;
        }

        RankupTier next = rankups.getNextTier(player.getUuid());
        if (next == null) {
            Messages.warnKey(context, "rankup.maxed", Map.of());
            return;
        }

        RankupManager.Eligibility eligibility = rankups.checkEligibility(player, next);
        boolean missingPlaytime = !eligibility.playtimeMet;
        long commandPrice = cooldowns.getEffectivePrice(context.sender(), player, CooldownKeys.RANKUP, BYPASS_PERMISSION);
        long balance = economy.getBalance(player.getUuid());
        boolean missingMoney = eligibility.cost > 0L
                && (balance < eligibility.cost || balance - eligibility.cost < commandPrice);
        if (missingPlaytime) {
            Messages.warnKey(context, "rankup.playtime_needed", Map.of(
                    "required", formatHours(next.getPlaytimeSeconds()),
                    "current", formatHours(eligibility.playtimeSeconds)
            ));
        }
        if (missingMoney) {
            Messages.warnKey(context, "rankup.money_needed", Map.of(
                    "cost", economy.formatAmount(eligibility.cost),
                    "balance", economy.formatAmount(balance)
            ));
        }
        if (missingPlaytime || missingMoney) {
            return;
        }
        if (!cooldowns.apply(player, CooldownKeys.RANKUP)) {
            return;
        }

        if (eligibility.cost > 0L) {
            rankups.setPendingConfirm(player.getUuid(), next);
            Messages.sendPrefixedKey(player, "rankup.confirm", Map.of(
                    "rank", next.getRank(),
                    "cost", economy.formatAmount(next.getCost())
            ));
        } else {
            rankups.performRankup(player, next, false);
        }
    }

    private void confirmRankup(@Nonnull CommandContext context, @Nonnull PlayerRef player) {
        if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
            Messages.noPerm(context, "/rankup");
            return;
        }
        if (!rankups.isEnabled()) {
            Messages.warnKey(context, "rankup.disabled", Map.of());
            return;
        }
            RankupTier pending = rankups.getPendingTier(player.getUuid());
            if (pending == null) {
                Messages.warnKey(context, "rankup.confirm.expired", Map.of());
                return;
            }
            if (!rankups.performRankup(player, pending, true)) {
                Messages.warnKey(context, "rankup.not_ready", Map.of());
            }
            rankups.clearPending(player.getUuid());
    }

    private void openAdminPanel(@Nonnull CommandContext context,
                                @Nonnull PlayerRef playerRef,
                                @Nonnull Store<EntityStore> store,
                                @Nonnull Ref<EntityStore> ref) {
        if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), ADMIN_PERMISSION)) {
            Messages.noPerm(context, "/rankup admin");
            return;
        }

        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) {
            Messages.errKey(context, "error.player_only", Map.of());
            return;
        }
        PlaytimeAdminUI ui = new PlaytimeAdminUI(playerRef, playtime, rewards, rankups, storage, config);
        ui.open(player, ref, store);
    }

    @Nonnull
    private static String formatHours(long seconds) {
        double hours = Math.max(0.0, seconds / 3600.0);
        if (hours < 1.0) {
            return String.format(Locale.US, "%.2f", hours);
        }
        if (hours < 10.0) {
            return String.format(Locale.US, "%.1f", hours);
        }
        return String.format(Locale.US, "%.0f", hours);
    }

    private final class ConfirmCommand extends AbstractPlayerCommand {
        private ConfirmCommand() {
            super("confirm", "Confirm rankup");
            this.setPermissionGroups();
        }

        {
            requireNoPermission();
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef player, @Nonnull World world) {
            confirmRankup(context, player);
        }
    }

    private final class AdminCommand extends AbstractPlayerCommand {
        private AdminCommand() {
            super("admin", "Open playtime admin panel");
            this.setPermissionGroups();
        }

        {
            requireNoPermission();
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef player, @Nonnull World world) {
            openAdminPanel(context, player, store, ref);
        }
    }
}

