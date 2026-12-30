package xyz.thelegacyvoyage.hyessentialsx.managers;

import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.entity.entities.player.movement.MovementManager;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.asset.DefaultEntityStatTypes;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import xyz.thelegacyvoyage.hyessentialsx.util.*;
import xyz.thelegacyvoyage.hyessentialsx.commands.PlayerTool;
import xyz.thelegacyvoyage.hyessentialsx.ui.PerksUI;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class PerkManager {
    private final StorageManager storage;
    private final EconomyManager economy;
    private final ConfigManager config;
    private final FlyManager fly;
    private final FreezeManager freeze;
    private final CombatLogManager combat;
    private final Map<UUID,Integer> seconds=new ConcurrentHashMap<>();
    private final Map<UUID,Long> speed=new ConcurrentHashMap<>();
    private final Set<UUID> moon=ConcurrentHashMap.newKeySet();
    private final Map<UUID,UUID> worlds=new ConcurrentHashMap<>();
    private final Set<UUID> flying=ConcurrentHashMap.newKeySet();
    public static final Map<String,String> COLORS=Map.of("aqua","&b","gold","&6","green","&a","pink","&d","reset","","sunset","sunset","ocean","ocean");

    public PerkManager(StorageManager storage,EconomyManager economy,ConfigManager config,FlyManager fly,FreezeManager freeze,CombatLogManager combat) {
        this.storage=storage; this.economy=economy; this.config=config; this.fly=fly; this.freeze=freeze; this.combat=combat;
    }

    public PlayerTool command(String name) {
        return new PlayerTool(name,"View movement and service options",name.equals("moonwalk")?name:"perks",(ctx,p,args)-> {
            var world=Universe.get().getWorld(p.getWorldUuid());
            if (world==null) return;
            world.execute(()->{
                var ref=p.getReference();
                if (ref==null || !ref.isValid() || ref.getStore()!=world.getEntityStore().getStore()) return;
                var player=ref.getStore().getComponent(ref,Player.getComponentType());
                if (player==null) return;
                if (name.equals("perks") && args.size()==2 && args.getFirst().equals("limit")) {
                    long cap=args.getLast().equals("off")?-1:economy.parseAmount(args.getLast());
                    if (cap<0 && !args.getLast().equals("off")) { Messages.errKey(ctx,"perks.changed",Map.of()); return; }
                    var d=storage.getPlayerData(p.getUuid());
                    d.preferenceSet("perkLimit",Long.toString(cap));
                    storage.savePlayerDataAsync(p.getUuid(),d);
                    Messages.sendKey(ctx,"community.setting",Map.of("key","Perks","value",summary(p)));
                } else if (name.equals("moonwalk")) {
                    if (!moon.remove(p.getUuid())) moon.add(p.getUuid());
                    movement(p);
                    Messages.sendKey(ctx,"community.setting",Map.of("key","Moonwalk","value",""+moon.contains(p.getUuid())));
                } else if (!args.isEmpty() && args.getFirst().equals("stop")) {
                    stop(p);
                    Messages.okKey(ctx,"perks.stopped",Map.of());
                } else player.getPageManager().openCustomPage(ref,ref.getStore(),new PerksUI(p,this));
            });
        });
    }

    public static long proportional(long price,double current,double max) {
        if (price<0 || max<=0 || current>=max || !Double.isFinite(max) || !Double.isFinite(current)) return -1;
        return Math.min(price,(long)Math.ceil(price*((max-Math.max(0,current))/max)));
    }

    public long quote(PlayerRef p,String action) {
        var ref=p.getReference();
        if (ref==null || !ref.isValid()) return -1;
        if ("stop".equals(action)) return 0;
        if (COLORS.containsKey(action)) return action.equals("reset")?0:config.perkPrice("color");
        long full=config.perkPrice(action);
        if (full<0) return -1;
        if (action.equals("heal")) {
            var stats=ref.getStore().getComponent(ref,EntityStatMap.getComponentType());
            var hp=stats==null?null:stats.get(DefaultEntityStatTypes.getHealth());
            return hp==null || hp.get()<=0?-1:proportional(full,hp.get(),hp.getMax());
        }
        if (action.equals("repair")) {
            var entity=ref.getStore().getComponent(ref,InventoryComponent.Hotbar.getComponentType());
            var held=entity==null?null:entity.getActiveItem();
            return held==null?-1:proportional(full,held.getDurability(),held.getMaxDurability());
        }
        if (action.equals("flight") && !fly.isEnabled(p.getUuid()) && !flying.contains(p.getUuid()))
            return bank(p.getUuid())>0?0:full;
        if (action.equals("speed") && !speed.containsKey(p.getUuid())) return full;
        return -1;
    }

    private int bank(UUID id) {
        try { return Math.clamp(Integer.parseInt(storage.getPlayerData(id).preference("flightBank","0")),0,60); }
        catch (NumberFormatException invalid) { return 0; }
    }

    private void bank(UUID id,int left) {
        var account=storage.getPlayerData(id);
        account.preferenceSet("flightBank",""+Math.max(0,left));
        storage.savePlayerDataAsync(id,account);
    }

    public String label(PlayerRef p,String action,long cost) {
        if ("stop".equals(action)) return "Stop movement perks";
        String units=switch(action) {
            case "flight" -> bank(p.getUuid())>0?" (resume "+bank(p.getUuid())+"s)":" (60 airborne seconds)";
            case "speed" -> " (60 seconds)";
            default -> "";
        };
        return action+units+"   |   "+economy.formatAmount(cost);
    }

    private static String today() {
        return java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString();
    }
    static long readLimit(String value) {
        try { return Math.max(-1,Long.parseLong(value)); }
        catch (NumberFormatException malformed) { return 0; }
    }

    private long spent(xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel d) {
        return today().equals(d.preference("perkDay","")) ? Math.max(0,readLimit(d.preference("perkSpent","0"))) : 0;
    }
    public String summary(PlayerRef p) {
        var id=p.getUuid();
        var d=storage.getPlayerData(id);
        long cap=readLimit(d.preference("perkLimit","-1"));
        return "Flight "+seconds.getOrDefault(id,0)+"s | Speed "+Math.max(0,(speed.getOrDefault(id,0L)-System.currentTimeMillis())/1000)+
            "s | Today "+economy.formatAmount(spent(d))+(cap<0?"":"/"+economy.formatAmount(cap));
    }

    public void purchase(PlayerRef p,String action,long expected) {
        var id=p.getUuid();
        if (!economy.isEnabled() || !CommandPermissionUtil.hasPermission(p,"hyessentialsx.perks") ||
                freeze.isFrozenOrStored(id) || combat.isInCombat(id) || expected<0 || quote(p,action)!=expected ||
                !storage.isPlayerDataAvailable(id)) {
            Messages.sendPrefixedKey(p,"perks.changed",Map.of()); return;
        }
        var ref=p.getReference();
        var account=storage.getPlayerData(id);
        long cap=readLimit(account.preference("perkLimit","-1"));
        long used=spent(account);
        if (expected>0 && (expected>Long.MAX_VALUE-used || cap>=0 && expected>cap-used)) {
            Messages.sendPrefixedKey(p,"perks.limit",Map.of()); return;
        }
        if (expected>0 && !economy.withdraw(id,expected)) {
            Messages.sendPrefixedKey(p,"economy.insufficient_funds",Map.of()); return;
        }
        boolean ok=false;
        try {
            switch(action) {
                case "heal" -> {
                    var stats=ref.getStore().getComponent(ref,EntityStatMap.getComponentType());
                    stats.maximizeStatValue(DefaultEntityStatTypes.getHealth());
                    ok=true;
                }
                case "repair" -> ok=InventoryUtil.repairInHand(ref.getStore().getComponent(ref,InventoryComponent.Hotbar.getComponentType()))==1;
                case "flight" -> {
                    if (fly.applyState(p,true)) {
                        fly.setEnabled(id,true);
                        int saved=bank(id);
                        seconds.put(id,saved>0?saved:60);
                        worlds.put(id,p.getWorldUuid());
                        flying.add(id);
                        if (saved>0) bank(id,0);
                        ok=true;
                        if (speed.containsKey(id) || moon.contains(id)) movement(p);
                    }
                }
                case "speed" -> {
                    speed.put(id,System.currentTimeMillis()+60000);
                    ok=movement(p);
                    if (!ok) speed.remove(id);
                }
                default -> {
                    var data=storage.getPlayerData(id);
                    data.preferenceSet("chatColor",COLORS.get(action));
                    storage.savePlayerDataAsync(id,data);
                    ok=true;
                }
            }
        } finally {
            if (!ok && expected>0 && !economy.tryDeposit(id,expected))
                Log.warn("Perk refund required for "+id+" amount "+expected);
        }
        if (ok && expected>0) {
            economy.flow(id,"REMOVE_PERK",expected);
            account.preferenceSet("perkDay",today());
            account.preferenceSet("perkSpent",Long.toString(expected+used));
            storage.savePlayerDataAsync(id,account);
        }
        Messages.sendPrefixedKey(p,ok?"perks.bought":"perks.changed",Map.of("name",action));
    }

    private boolean movement(PlayerRef p) {
        var ref=p.getReference();
        if (ref==null || !ref.isValid()) return false;
        var m=ref.getStore().getComponent(ref,MovementManager.getComponentType());
        if (m==null || m.getSettings()==null || m.getDefaultSettings()==null) return false;
        var current=m.getSettings();
        var base=m.getDefaultSettings();
        current.baseSpeed=base.baseSpeed*(speed.containsKey(p.getUuid())?1.25f:1f);
        current.jumpForce=base.jumpForce*(moon.contains(p.getUuid())?1.4f:1f);
        m.update(p.getPacketHandler());
        return true;
    }

    public void stop(PlayerRef p) {
        var id=p.getUuid();
        if (flying.remove(id)) {
            bank(id,seconds.getOrDefault(id,0));
            seconds.remove(id);
            worlds.remove(id);
            fly.setEnabled(id,false);
            fly.applyState(p,false);
        }
        if (speed.remove(id)!=null | moon.remove(id)) movement(p);
    }

    public void shutdown() {
        // World callbacks may run after storage shuts down. Save airborne credit first.
        for (var id : flying) bank(id,seconds.getOrDefault(id,0));
        var ids=new HashSet<>(speed.keySet());
        ids.addAll(flying); ids.addAll(moon);
        for (var id:ids) {
            var p=Universe.get().getPlayer(id);
            if (p==null || p.getWorldUuid()==null) continue;
            var world=Universe.get().getWorld(p.getWorldUuid());
            if (world!=null) world.execute(()->stop(p));
        }
    }

    public void forget(UUID id) {
        cancelFlight(id); speed.remove(id); moon.remove(id);
    }
    public void cancelFlight(UUID id) {
        if (flying.remove(id)) bank(id,seconds.getOrDefault(id,0));
        seconds.remove(id);
        worlds.remove(id);
    }

    public void tick() {
        var active=new HashSet<>(speed.keySet());
        active.addAll(flying);
        active.addAll(moon);
        for (var id:active) {
            var p=Universe.get().getPlayer(id);
            if (p==null) { forget(id); continue; }
            var w=p.getWorldUuid()==null?null:Universe.get().getWorld(p.getWorldUuid());
            if (w==null) continue;
            w.execute(()->{
                var ref=p.getReference();
                if (ref==null || !ref.isValid() || ref.getStore()!=w.getEntityStore().getStore()) return;
                boolean allowed = config.isEconomyEnabled() && CommandPermissionUtil.hasPermission(p,"hyessentialsx.perks");
                boolean changed = moon.contains(id) && !CommandPermissionUtil.hasPermission(p,"hyessentialsx.moonwalk") && moon.remove(id);
                if (!allowed || config.perkPrice("speed")<0 || speed.getOrDefault(id,Long.MAX_VALUE)<=System.currentTimeMillis()) {
                    changed |= speed.remove(id)!=null;
                }
                if (changed) movement(p);
                if (!flying.contains(id)) return;
                if (!allowed || !Objects.equals(p.getWorldUuid(),worlds.get(id)) || config.perkPrice("flight")<0) {
                    cancelFlight(id);
                    fly.setEnabled(id,false);
                    fly.applyState(p,false);
                    if (speed.containsKey(id) || moon.contains(id)) movement(p);
                    return;
                }
                var state=ref.getStore().getComponent(ref,MovementStatesComponent.getComponentType());
                if (state==null || state.getMovementStates()==null || !state.getMovementStates().flying) return;
                int remaining=seconds.merge(id,-1,Integer::sum);
                if (remaining==10) Messages.sendPrefixedKey(p,"fly.expiring",Map.of("time","10s"));
                if (remaining<=0) {
                    flying.remove(id); seconds.remove(id); worlds.remove(id);
                    fly.setEnabled(id,false);
                    fly.applyState(p,false);
                    if (speed.containsKey(id) || moon.contains(id)) movement(p);
                    Messages.sendPrefixedKey(p,"fly.expired",Map.of());
                }
            });
        }
    }
}
