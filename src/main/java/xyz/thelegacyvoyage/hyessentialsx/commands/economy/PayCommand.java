package xyz.thelegacyvoyage.hyessentialsx.commands.economy;

import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.entity.entities.Player;
import xyz.thelegacyvoyage.hyessentialsx.managers.EconomyManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.EconomyAuditManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.CommandCooldownManager;
import xyz.thelegacyvoyage.hyessentialsx.ui.PayUI;
import xyz.thelegacyvoyage.hyessentialsx.util.CooldownKeys;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;

public final class PayCommand extends AbstractPlayerCommand {

    private static final String PERMISSION_NODE = "hyessentialsx.pay";
    private static final String BYPASS_PERMISSION = "hyessentialsx.pay.bypass";

    private final EconomyManager economy;
    private final CommandCooldownManager cooldowns;
    @Nullable
    private final EconomyAuditManager audit;

    public PayCommand(@Nonnull EconomyManager economy,
                      @Nonnull CommandCooldownManager cooldowns) {
        this(economy, cooldowns, null);
    }

    public PayCommand(@Nonnull EconomyManager economy,
                      @Nonnull CommandCooldownManager cooldowns,
                      @Nullable EconomyAuditManager audit) {
        super("pay", "Pays another player");
        this.economy = economy;
        this.cooldowns = cooldowns;
        this.audit = audit;
        this.setPermissionGroups();
        xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.apply(this, PERMISSION_NODE);
        this.addUsageVariant(new PayPlayerCommand());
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
            Messages.noPerm(context, "/pay");
            return;
        }
        if (!economy.isEnabled()) {
            Messages.errKey(context, "economy.disabled", Map.of());
            return;
        }
        if (!cooldowns.canUse(context, playerRef, CooldownKeys.PAY, "/pay", BYPASS_PERMISSION, world)) {
            return;
        }

        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null || audit == null) {
            Messages.errKey(context, "economy.pay.usage", Map.of());
            return;
        }
        PayUI ui = new PayUI(playerRef, economy, audit, cooldowns);
        ui.open(player, ref, store);
    }

    public void pay(@Nonnull CommandContext context,
                     @Nonnull PlayerRef playerRef,
                     @Nullable PlayerRef target,
                     @Nonnull String amountRaw) {
        long amount = economy.parseAmount(amountRaw);
        if (amount <= 0L) {
            Messages.errKey(context, "economy.invalid_amount", Map.of());
            return;
        }

        if (target == null) {
            Messages.errKey(context, "player.not_found", Map.of());
            return;
        }

        if (playerRef.getUuid().equals(target.getUuid())) {
            Messages.errKey(context, "economy.pay.self", Map.of());
            return;
        }

        long balance = economy.getBalance(playerRef.getUuid());
        long commandPrice = cooldowns.getEffectivePrice(context.sender(), playerRef, CooldownKeys.PAY, BYPASS_PERMISSION);
        if (balance < amount || balance - amount < commandPrice) {
            Messages.errKey(context, "economy.insufficient_funds", Map.of());
            return;
        }

        if (!economy.transfer(playerRef.getUuid(), target.getUuid(), amount, commandPrice)) {
            Messages.errKey(context, "economy.transaction_failed", Map.of());
            return;
        }
        economy.flow(playerRef.getUuid(),"REMOVE_PAYMENT_FEE",commandPrice);
        cooldowns.recordUse(playerRef, CooldownKeys.PAY);
        if (commandPrice > 0) Messages.okKey(context, "command.price.charged",
                Map.of("command", "/pay", "price", economy.formatAmount(commandPrice)));

        String formatted = economy.formatAmount(amount);
        Messages.okKey(context, "economy.pay.sent", Map.of(
                "player", target.getUsername(),
                "amount", formatted
        ));
        Messages.sendPrefixedKey(target, "economy.pay.received", Map.of(
                "player", playerRef.getUsername(),
                "amount", formatted
        ));
        if (audit != null) {
            audit.log(
                    "PAY",
                    playerRef.getUsername(),
                    target.getUsername(),
                    amount,
                    economy.getBalance(playerRef.getUuid()),
                    "command"
            );
        }
    }

    private final class PayPlayerCommand extends AbstractPlayerCommand {
        private final RequiredArg<PlayerRef> targetArg;
        private final RequiredArg<String> amountArg;

        private PayPlayerCommand() {
            super("Pays another player");
            this.targetArg = withRequiredArg("player", "Player to pay", ArgTypes.PLAYER_REF);
            this.amountArg = withRequiredArg("amount", "Amount to pay", ArgTypes.STRING);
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
                Messages.noPerm(context, "/pay");
                return;
            }
            if (!economy.isEnabled()) {
                Messages.errKey(context, "economy.disabled", Map.of());
                return;
            }
            if (!cooldowns.canUse(context, playerRef, CooldownKeys.PAY, "/pay", BYPASS_PERMISSION, world)) {
                return;
            }
            pay(context, playerRef, context.get(targetArg), context.get(amountArg));
        }
    }

}

