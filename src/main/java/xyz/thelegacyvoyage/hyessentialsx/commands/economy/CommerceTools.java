package xyz.thelegacyvoyage.hyessentialsx.commands.economy;

import com.hypixel.hytale.server.core.command.system.*;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import xyz.thelegacyvoyage.hyessentialsx.commands.PlayerTool;
import xyz.thelegacyvoyage.hyessentialsx.managers.*;
import xyz.thelegacyvoyage.hyessentialsx.util.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public final class CommerceTools {
    private final StorageManager storage;
    private final EconomyManager economy;
    private final CommandCooldownManager cooldowns;
    private final EconomyAuditManager audit;
    private final PayCommand pay;
    private final MuteManager mute;
    private record Request(UUID from,UUID payer,long amount,long fee,long expires) {}
    private final Map<String,Request> pending=new ConcurrentHashMap<>();

    public CommerceTools(StorageManager storage,EconomyManager economy,CommandCooldownManager cooldowns,
            EconomyAuditManager audit,MuteManager mute) {
        this.storage=storage; this.economy=economy; this.cooldowns=cooldowns;
        this.audit=audit; this.mute=mute; this.pay=new PayCommand(economy,cooldowns,audit);
    }

    public void register(Consumer<AbstractCommand> reg) {
        reg.accept(pay);
        reg.accept(new PlayerTool("payrequest","Request or approve payment","pay",this::request));
        reg.accept(new PlayerTool("receipts","View personal transactions","pay",this::receipts));
        reg.accept(new PlayerTool("market","Report recent economic activity","market.report",(ctx,p,args)->{
            Map<String,java.math.BigInteger> totals=new TreeMap<>();
            for (var e:audit.recent(1000)) totals.merge(e.getAction(),java.math.BigInteger.valueOf(e.getAmount()),java.math.BigInteger::add);
            Messages.sendKey(ctx,"market.header",Map.of());
            totals.forEach((name,value)-> Messages.sendKey(ctx,"community.setting",Map.of("key",name,"value",
                new java.math.BigDecimal(value,economy.getDecimalPlaces()).toPlainString())));
        }));
    }

    private void receipts(CommandContext ctx,PlayerRef p,List<String> args) {
        var list=storage.getPlayerData(p.getUuid()).receipts().stream()
            .filter(r -> args.isEmpty() || r.id().startsWith(args.getFirst())).limit(10).toList();
        if (list.isEmpty()) Messages.sendKey(ctx,"receipts.empty",Map.of());
        for(var item:list) {
            String party=item.party();
            try {
                var name=storage.getPlayerData(UUID.fromString(party)).getLastKnownName();
                if (name!=null && !name.isBlank()) party=name;
            } catch (IllegalArgumentException ignored) {}
            Messages.sendKey(ctx,"receipts.line",Map.of("id",item.id().substring(0,Math.min(item.id().length(),12)),"date",java.time.Instant.ofEpochMilli(item.timestamp()).toString(),
                "action",item.action(),"party",party,"amount",economy.formatAmount(item.amount()),"fee",economy.formatAmount(item.fee())));
        }
    }

    private void request(CommandContext ctx,PlayerRef p,List<String> args) {
        if (!economy.isEnabled() || args.size()<2) { Messages.errKey(ctx,"payrequest.usage",Map.of()); return; }
        long now=System.currentTimeMillis();
        pending.values().removeIf(r->r.expires<=now);
        String action=args.getFirst();
        if (action.equalsIgnoreCase("confirm") || action.equalsIgnoreCase("deny")) {
            String token=args.get(1);
            var req=pending.get(token);
            if (req==null || !req.payer.equals(p.getUuid()) || !pending.remove(token,req)) {
                Messages.errKey(ctx,"payrequest.expired",Map.of()); return;
            }
            if (action.equalsIgnoreCase("deny")) { Messages.sendKey(ctx,"payrequest.closed",Map.of()); return; }
            var to=Universe.get().getPlayer(req.from);
            var world=Universe.get().getWorld(p.getWorldUuid());
            if (to==null || world==null || fee(p)!=req.fee || mute.isMuted(req.from) || storage.getPlayerData(p.getUuid()).isIgnoring(req.from)) {
                Messages.errKey(ctx,"payrequest.expired",Map.of()); return;
            }
            if (cooldowns.canUse(ctx,p,CooldownKeys.PAY,"/pay","hyessentialsx.pay.bypass",world))
                pay.pay(ctx,p,to,economy.formatAmountRaw(req.amount));
            return;
        }
        var target=Universe.get().getPlayers().stream().filter(t->t.getUsername().equalsIgnoreCase(action)).findFirst().orElse(null);
        long amount=economy.parseAmount(args.get(1));
        if (target==null || amount<=0 || p.getUuid().equals(target.getUuid()) || mute.isMuted(p.getUuid())
                || storage.getPlayerData(target.getUuid()).isIgnoring(p.getUuid())
                || storage.getPlayerData(target.getUuid()).preference("pm","on").equals("off")) {
            Messages.errKey(ctx,"payrequest.usage",Map.of()); return;
        }
        String token=UUID.randomUUID().toString().substring(0,12);
        long price=fee(target);
        synchronized(pending) {
            if (pending.values().stream().anyMatch(r -> r.from.equals(p.getUuid()))) {
                Messages.errKey(ctx,"community.wait",Map.of()); return;
            }
            pending.put(token,new Request(p.getUuid(),target.getUuid(),amount,price,now+60000));
        }
        Messages.sendPrefixedKey(target,"payrequest.ask",Map.of("name",p.getUsername(),"amount",economy.formatAmount(amount),
                "fee",economy.formatAmount(price),"id",token));
        if (args.size()>2) target.sendMessage(com.hypixel.hytale.server.core.Message.raw("  "+String.join(" ",args.subList(2,args.size())).substring(0,Math.min(100,String.join(" ",args.subList(2,args.size())).length()))));
        Messages.okKey(ctx,"payrequest.sent",Map.of());
    }

    private long fee(PlayerRef p) {
        return cooldowns.getEffectivePrice(p,p,CooldownKeys.PAY,"hyessentialsx.pay.bypass");
    }
}
