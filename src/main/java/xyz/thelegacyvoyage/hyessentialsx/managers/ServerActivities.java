package xyz.thelegacyvoyage.hyessentialsx.managers;

import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.command.system.*;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.component.*;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.protocol.BlockMaterial;
import xyz.thelegacyvoyage.hyessentialsx.util.*;
import xyz.thelegacyvoyage.hyessentialsx.models.hologram.Vec3d;
import xyz.thelegacyvoyage.hyessentialsx.managers.hologram.HologramService;
import xyz.thelegacyvoyage.hyessentialsx.models.BackPointModel;
import org.joml.Vector3d;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public final class ServerActivities {
    private record Gathering(String name,World world,Vector3d point,long start,UUID sign) {}
    private volatile boolean paused;
    private volatile OrderBook book;
    private long lastOrderReview;
    public void orders(OrderBook orders) { this.book=orders; }
    private volatile Gathering current;
    private final Map<UUID,BackPointModel> returns=new ConcurrentHashMap<>();
    private final Map<UUID,Long> rescueTime=new ConcurrentHashMap<>();
    private final HologramService holograms;
    private final ConfigManager config;
    private final CombatLogManager combat;
    private final BackManager back;
    private final WorldBorderManager border;
    private final FreezeManager freeze;
    private final VanishManager vanish;
    private volatile long lastSecond;

    public ServerActivities(ConfigManager config,HologramService holograms,CombatLogManager combat,BackManager back,
                            WorldBorderManager border,FreezeManager freeze,VanishManager vanish) {
        this.vanish=vanish;
        this.config=config; this.holograms=holograms; this.combat=combat; this.back=back; this.border=border; this.freeze=freeze;
    }

    public void register(Consumer<AbstractCommand> reg) {
        for(String name:List.of("unstuck","event","maintenance","tppos","tpto","tpall")) reg.accept(new Action(name));
    }

    public String score(UUID id) {
        var g=current;
        if (g==null || !returns.containsKey(id)) return "";
        long seconds=Math.max(0,(g.start-System.currentTimeMillis())/1000);
        return g.name+" | "+returns.size()+" players | "+(seconds>0?seconds+"s":"Live");
    }

    public void tick() {
        if (book!=null && config.isEconomyEnabled() && System.currentTimeMillis()-lastOrderReview>=60000) {
            lastOrderReview=System.currentTimeMillis();
            for (var player:Universe.get().getPlayers()) book.list(player.getUuid());
        }
        if (paused && !config.maintenanceActive()) {
            paused=false;
            Universe.get().sendMessage(Messages.m("&aMaintenance ended."));
        }
        var g=current;
        if (g==null || g.sign==null) return;
        long remaining=Math.max(0,(g.start-System.currentTimeMillis())/1000);
        if (lastSecond==remaining) return;
        lastSecond=remaining;
        g.world.execute(()->{
            if (current!=g || holograms.getHologramManager()==null) return;
            var manager=holograms.getHologramManager();
            var sign=manager.getHologram(g.sign);
            if (sign!=null) {
                sign.setLines(List.of(g.name,remaining>0?"Starts in "+remaining+"s":"Live","/event join"));
                manager.updateHologram(sign);
            }
        });
    }

    public synchronized void end() {
        var old=current;
        current=null;
        if (old!=null && old.sign!=null && holograms.getHologramManager()!=null)
            old.world.execute(()->holograms.getHologramManager().deleteHologram(old.sign));
        for (var id:returns.keySet()) {
            var player=Universe.get().getPlayer(id);
            var w=player==null || player.getWorldUuid()==null?null:Universe.get().getWorld(player.getWorldUuid());
            var expected=returns.get(id);
            if (w!=null && expected!=null) w.execute(()->{
                if (returns.get(id)==expected) leave(player,w);
            });
        }
    }

    private void leave(PlayerRef p,World w) {
        var ref=p.getReference();
        var point=returns.get(p.getUuid());
        if (point==null || ref==null || !ref.isValid() || ref.getStore()!=w.getEntityStore().getStore() || combat.isInCombat(p.getUuid()) || freeze.isFrozen(p.getUuid())) return;
        if (TeleportationUtil.teleportToLocation(ref.getStore(),ref,point.getWorldName(),point.getX(),point.getY(),point.getZ(),point.getYaw(),point.getPitch())==null)
            returns.remove(p.getUuid(),point);
    }

    private boolean validDestination(Vector3d position) {
        return position!=null && position.isFinite() && position.y>=0 && position.y<=319
                && Math.abs(position.x)<=30000000 && Math.abs(position.z)<=30000000
                && (!border.isEnabled() || !border.isOutside(position));
    }

    private boolean safe(World w,int x,int y,int z) {
        if (y<1 || y>318) return false;
        var ground=WorldBlockUtil.getBlockType(w,x,y-1,z);
        return ground!=null && ground.getMaterial()==BlockMaterial.Solid && WorldBlockUtil.isClearBlock(w,x,y,z)
                && WorldBlockUtil.isClearBlock(w,x,y+1,z) && (!border.isEnabled() || !border.isOutside(new Vector3d(x+.5,y,z+.5)));
    }

    private final class Action extends AbstractPlayerCommand {
        Action(String key) {
            super(key,"Server activities and travel");
            requireNoPermission();
            setAllowsExtraArguments(true);
            CommandPermissionUtil.apply(this,"hyessentialsx."+key);
        }
        protected void execute(CommandContext ctx,Store<EntityStore> store,Ref<EntityStore> ref,PlayerRef p,World world) {
            String key=getName();
            if (!CommandPermissionUtil.hasPermission(ctx.sender(),"hyessentialsx."+key)) { Messages.noPerm(ctx,"/"+key); return; }
            String[] args=ctx.getInputString().strip().split("\\s+");
            String action=args.length>1?args[1].toLowerCase(Locale.ROOT):"";
            var id=p.getUuid();
            var pos=new Vector3d(p.getTransform().getPosition());
            if (key.equals("maintenance")) {
                if (action.equals("cancel")) config.maintenance(0);
                else if (action.matches("[0-9]{1,4}")) config.maintenance(Integer.parseInt(action));
                else { Messages.errKey(ctx,"activity.usage",Map.of()); return; }
                paused=config.maintenanceActive();
                Universe.get().sendMessage(Messages.m(config.maintenanceActive()?"&eMaintenance for "+action+" min. New auctions and travel requests paused.":"&aMaintenance ended."));
                return;
            }
            if (key.equals("event") && (action.equals("start") || action.equals("cancel"))) {
                if (!CommandPermissionUtil.hasPermission(ctx.sender(),"hyessentialsx.event.admin")) { Messages.noPerm(ctx,"/event start"); return; }
                if (action.equals("cancel")) { end(); return; }
                if (!validDestination(pos) || args.length!=4 || !args[2].matches("[a-zA-Z0-9_-]{1,30}") || !args[3].matches("[0-9]{1,5}")) {
                    Messages.errKey(ctx,"activity.usage",Map.of()); return;
                }
                synchronized(ServerActivities.this) {
                    if (current!=null) { Messages.errKey(ctx,"activity.busy",Map.of()); return; }
                    UUID sign=null;
                    if (config.isHologramsEnabled() && holograms.getHologramManager()!=null) {
                        var h=holograms.getHologramManager().createHologram("event_"+UUID.randomUUID().toString().substring(0,8),
                            new Vec3d(pos.x,pos.y+2.5,pos.z),p.getWorldUuid(),id);
                        if (h!=null) sign=h.getId();
                    }
                    lastSecond=-1;
                    current=new Gathering(args[2],world,pos,System.currentTimeMillis()+1000L*Integer.parseInt(args[3]),sign);
                }
                Universe.get().sendMessage(Messages.m("&b"+args[2]+" &f/event join"));
                return;
            }
            if (combat.isInCombat(id) || freeze.isFrozen(id)) { Messages.errKey(ctx,"activity.busy",Map.of()); return; }
            if (key.equals("event") && action.equals("leave")) { leave(p,world); return; }
            Vector3d destination=null;
            World target=world;
            if (key.equals("event") && action.equals("join")) {
                synchronized (ServerActivities.this) {
                    var g=current;
                    if (g==null || returns.containsKey(id) || !validDestination(g.point)) {
                        Messages.errKey(ctx,"activity.busy",Map.of()); return;
                    }
                    var error=TeleportationUtil.teleportToLocation(store,ref,g.world.getName(),g.point.x,g.point.y,g.point.z,0,0);
                    if (error!=null) { Messages.err(ctx,error); return; }
                    returns.put(id,new BackPointModel(world.getName(),pos.x,pos.y,pos.z,0,0,System.currentTimeMillis()));
                    back.recordLocation("teleport",id,world.getName(),pos.x,pos.y,pos.z,0,0);
                }
                return;
            } else if (key.equals("unstuck")) {
                long now=System.currentTimeMillis();
                if (now-rescueTime.getOrDefault(id,0L)<60000) { Messages.errKey(ctx,"community.wait",Map.of()); return; }
                String spawn=xyz.thelegacyvoyage.hyessentialsx.HyEssentialsXPlugin.getInstance().directory().registered("spawn");
                if (action.equals("spawn") && spawn!=null) {
                    com.hypixel.hytale.server.core.command.system.CommandManager.get().handleCommand(ctx.sender(),spawn);
                    return;
                }
                int x=(int)Math.floor(pos.x),y=(int)Math.floor(pos.y),z=(int)Math.floor(pos.z);
                if (!WorldBlockUtil.isClearBlock(world,x,y,z) || !WorldBlockUtil.isClearBlock(world,x,y+1,z)) {
                    rescue: for (int radius=0;radius<=2;radius++) {
                        for (int dx=-radius;dx<=radius;dx++) for (int dz=-radius;dz<=radius;dz++) {
                            if (Math.max(Math.abs(dx),Math.abs(dz))!=radius ||
                                    !xyz.thelegacyvoyage.hyessentialsx.util.SimpleClaimsUtil.canPlaceShop(id,world.getName(),x+dx,z+dz)) continue;
                            for (int dy=0;dy<=4;dy++) if (safe(world,x+dx,y+dy,z+dz)) {
                                destination=new Vector3d(x+dx+.5,y+dy,z+dz+.5);
                                break rescue;
                            }
                        }
                    }
                }
                if (destination==null) {
                    Messages.errKey(ctx,"unstuck.spawn",Map.of());
                    if (spawn!=null) Messages.sendKey(ctx,"community.setting",Map.of("key","/"+args[0].replace("/","")+" spawn","value","/"+spawn));
                    return;
                }
                rescueTime.put(id,now);
            } else if (key.equals("tppos") && args.length==4) {
                try { destination=new Vector3d(Double.parseDouble(args[1]),Double.parseDouble(args[2]),Double.parseDouble(args[3])); }
                catch (NumberFormatException ignored) {}
            } else if (key.equals("tpto") && args.length==2) {
                var other=Universe.get().getPlayers().stream().filter(q -> q.getUsername().equalsIgnoreCase(action)).findFirst().orElse(null);
                if (other!=null && other.getWorldUuid()!=null && other.getTransform()!=null
                        && other.getTransform().getPosition()!=null && vanish.visibleInList(id,other.getUuid(),
                        CommandPermissionUtil.hasPermission(p,"hyessentialsx.vanish.others"))) {
                    destination=new Vector3d(other.getTransform().getPosition());
                    target=Universe.get().getWorld(other.getWorldUuid());
                }
            } else if (key.equals("tpall")) {
                if (args.length!=2 || !action.equals("confirm") || !validDestination(pos)) { Messages.errKey(ctx,"activity.usage",Map.of()); return; }
                for (var other:Universe.get().getPlayers()) {
                    if (id.equals(other.getUuid()) || other.getWorldUuid()==null || CommandPermissionUtil.hasPermission(other,"hyessentialsx.tpall.bypass")) continue;
                    var from=Universe.get().getWorld(other.getWorldUuid());
                    if (from!=null) from.execute(()->{
                        var r=other.getReference();
                        if (r==null || !r.isValid() || r.getStore()!=from.getEntityStore().getStore()) return;
                        if (combat.isInCombat(other.getUuid()) || freeze.isFrozenOrStored(other.getUuid())
                                || vanish.isEnabled(other.getUuid()) || !validDestination(pos)) return;
                        var recordOrigin=back.capture("teleport",other,from.getName());
                        if (TeleportationUtil.teleportToLocation(r.getStore(),r,world.getName(),pos.x,pos.y,pos.z,0,0)==null)
                            recordOrigin.run();
                    });
                }
                return;
            }
            if (target==null || !validDestination(destination)) {
                Messages.errKey(ctx,"activity.usage",Map.of()); return;
            }
            var error=TeleportationUtil.teleportToLocation(store,ref,target.getName(),destination.x,destination.y,destination.z,0,0);
            if (error!=null) { Messages.err(ctx,error); return; }
            back.recordLocation("teleport",id,world.getName(),pos.x,pos.y,pos.z,0,0);
        }
    }
}
