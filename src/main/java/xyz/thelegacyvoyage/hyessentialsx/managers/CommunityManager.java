package xyz.thelegacyvoyage.hyessentialsx.managers;

import com.hypixel.hytale.server.core.command.system.*;
import com.hypixel.hytale.server.core.universe.*;
import com.hypixel.hytale.server.core.event.events.player.PlayerChatEvent;
import xyz.thelegacyvoyage.hyessentialsx.commands.PlayerTool;
import xyz.thelegacyvoyage.hyessentialsx.util.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public final class CommunityManager {
    private final StorageManager storage;
    private final MuteManager mutes;
    private final VanishManager vanish;
    private final AfkManager afk;
    private final ConfigManager config;
    private final Set<UUID> monitors = ConcurrentHashMap.newKeySet();
    private final Map<UUID,Long> lastHelp = new ConcurrentHashMap<>();

    public CommunityManager(StorageManager storage, MuteManager mutes, VanishManager vanish, AfkManager afk, ConfigManager config) {
        this.storage=storage;
        this.mutes=mutes;
        this.vanish=vanish;
        this.afk=afk;
        this.config=config;
    }

    private boolean allowed(PlayerRef player, String node) {
        return CommandPermissionUtil.hasPermission(player,"hyessentialsx."+node);
    }

    private boolean channelAccess(PlayerRef p, String key) {
        return key.equals("global") || (allowed(p,"channel") && (key.equals("local") || allowed(p,"channel."+key)));
    }

    private String channel(PlayerRef p) {
        return storage.getPlayerData(p.getUuid()).preference("channel","global");
    }

    private boolean receives(PlayerRef from, PlayerRef to, String key) {
        var data=storage.getPlayerData(to.getUuid());
        if (data.isIgnoring(from.getUuid())) return false;
        if (from.getUuid().equals(to.getUuid())) return true;
        if (vanish.isEnabled(from.getUuid()) && !allowed(to,"vanish.others")) return false;
        if (data.preference("mute."+key,"off").equals("on")) return false;
        if (key.equals("global")) return true;
        if (monitors.contains(to.getUuid()) && allowed(to,"spy.channels")) return true;
        if (!key.equals("local")) return key.equals(channel(to)) && channelAccess(to,key);
        return from.getWorldUuid()!=null && from.getWorldUuid().equals(to.getWorldUuid())
            && from.getTransform()!=null && to.getTransform()!=null
            && from.getTransform().getPosition()!=null && to.getTransform().getPosition()!=null
                && from.getTransform().getPosition().distanceSquared(to.getTransform().getPosition()) <= 64*64;
    }

    private final Map<UUID,String> worlds=new ConcurrentHashMap<>();
    public void depart(UUID id) { worlds.remove(id); monitors.remove(id); }
    public void greet(PlayerRef p,String event,String world,boolean first) {
        if (event.equals("world") && world.equals(worlds.put(p.getUuid(),world))) return;
        for (var raw:config.greetings()) {
            if (!raw.isJsonObject()) continue;
            var rule=raw.getAsJsonObject();
            try {
                if (!event.equalsIgnoreCase(rule.get("event").getAsString())) continue;
                if (rule.has("world") && !world.equalsIgnoreCase(rule.get("world").getAsString())) continue;
                if (rule.has("first") && first!=rule.get("first").getAsBoolean()) continue;
                if (rule.has("permission") && !CommandPermissionUtil.hasPermission(p,rule.get("permission").getAsString())) continue;
                if (rule.has("group") && !rule.get("group").getAsString().equalsIgnoreCase(PermissionProviderUtil.getPrimaryGroup(p.getUuid()))) continue;
                var message=PlaceholderApiUtil.apply(p,rule.get("message").getAsString()
                    .replace("{player}",p.getUsername()).replace("{world}",world));
                if (rule.has("broadcast") && rule.get("broadcast").getAsBoolean()) {
                    if (!vanish.isEnabled(p.getUuid())) Universe.get().sendMessage(message);
                } else p.sendMessage(message);
            } catch (RuntimeException invalid) { Log.warn("Invalid greeting rule for "+event); }
        }
    }

    public String decorate(PlayerRef p,String text) {
        String effect=color(p);
        return switch(effect) {
            case "sunset" -> gradient(text,0xffba46,0xf15a98);
            case "ocean" -> gradient(text,0x60f6f5,0x8293ff);
            default -> effect+text;
        };
    }

    static String gradient(String text,int first,int last) {
        if (text.codePointCount(0,text.length())>160) return text;
        int[] points=text.codePoints().toArray();
        var out=new StringBuilder();
        int steps=Math.max(1,points.length-1);
        for (int i=0;i<points.length;i++) {
            int rgb=0;
            for (int shift:new int[]{16,8,0}) {
                int a=(first>>shift)&255, b=(last>>shift)&255;
                rgb|=(a+(b-a)*i/steps)<<shift;
            }
            out.append("&#").append(Integer.toHexString(0x1000000|rgb),1,7).appendCodePoint(points[i]);
        }
        return out.toString();
    }

    public String color(PlayerRef p) {
        if (config.perkPrice("color")<0) return "";
        return storage.getPlayerData(p.getUuid()).preference("chatColor","");
    }

    public void filter(PlayerChatEvent event) {
        var sender = event.getSender();
        String key = channel(sender);
        if (!channelAccess(sender,key)) {
            event.setCancelled(true);
            var account = storage.getPlayerData(sender.getUuid());
            account.preferenceSet("channel","global");
            storage.savePlayerDataAsync(sender.getUuid(),account);
            Messages.sendPrefixedKey(sender,"channel.denied",Map.of());
            Messages.sendPrefixedKey(sender,"community.setting",Map.of("key","channel","value","global"));
            return;
        }
        var targets = new ArrayList<>(event.getTargets());
        targets.removeIf(p -> !receives(sender,p,key));
        event.setTargets(targets);
        if (!key.equals("global")) {
            event.setContent("["+key+"] "+event.getContent());
            if (targets.stream().noneMatch(p -> !p.getUuid().equals(sender.getUuid()) && !vanish.isEnabled(p.getUuid())
                    && !monitors.contains(p.getUuid()))) Messages.sendPrefixedKey(sender,"channel.empty",Map.of());
        }
    }

    public void register(Consumer<AbstractCommand> reg, SocialSpyManager social, CommandSpyManager commands) {
        reg.accept(new PlayerTool("appeal","Submit a case appeal","appeal",(ctx,p,args)->{
            var d=storage.getPlayerData(p.getUuid());
            if (args.size()<2 || !canSpeak(ctx,p,args) || d.getStaffCases().stream().noneMatch(c->c.getId().equalsIgnoreCase(args.getFirst()))) {
                Messages.errKey(ctx,"case.empty",Map.of()); return;
            }
            String id=args.getFirst().toUpperCase(Locale.ROOT);
            if (d.getStaffNotes().stream().anyMatch(n->n.getNote().startsWith("["+id+"] Appeal "))) {
                Messages.errKey(ctx,"community.wait",Map.of()); return;
            }
            storage.addStaffNote(p.getUuid(),new xyz.thelegacyvoyage.hyessentialsx.models.StaffNoteModel(
                UUID.randomUUID().toString(),p.getUsername(),"["+id+"] Appeal "+String.join(" ",args.subList(1,args.size())),System.currentTimeMillis()));
            for (var target:Universe.get().getPlayers()) if (allowed(target,"case.notes") && allowed(target,"case"))
                Messages.sendPrefixedKey(target,"community.setting",Map.of("key","Appeal","value","/case "+p.getUsername()+" "+id));
            Messages.sendKey(ctx,"community.sent",Map.of());
        }));
        reg.accept(new PlayerTool("case","Review a player case","case",(ctx,p,args)->{
            UUID owner=args.isEmpty()?null:storage.resolvePlayerIdByName(args.getFirst());
            if (owner==null) { Messages.errKey(ctx,"player.not_found",Map.of()); return; }
            var data=storage.getPlayerData(owner);
            var cases=data.getStaffCases().stream().filter(c -> args.size()==1 || args.get(1).equalsIgnoreCase(c.getId()))
                .sorted(java.util.Comparator.comparingLong(xyz.thelegacyvoyage.hyessentialsx.models.StaffCaseModel::getCreatedAt).reversed()).limit(12).toList();
            if (cases.isEmpty()) { Messages.errKey(ctx,"case.empty",Map.of()); return; }
            if (args.size()>3 && args.get(2).equalsIgnoreCase("note")) {
                if (!allowed(p,"case.notes")) { Messages.noPerm(ctx,"/case note"); return; }
                storage.addStaffNote(owner,new xyz.thelegacyvoyage.hyessentialsx.models.StaffNoteModel(
                    UUID.randomUUID().toString(),p.getUsername(),"["+cases.getFirst().getId()+"] "+String.join(" ",args.subList(3,args.size())),System.currentTimeMillis()));
            }
            for (var c:cases) {
                p.sendMessage(com.hypixel.hytale.server.core.Message.raw("#"+c.getId()+" "+c.getType()+" | "+c.getActor()+" | "+c.getDetail()));
                if (allowed(p,"case.notes")) for (var n:data.getStaffNotes())
                    if (n.getNote().startsWith("["+c.getId()+"] ")) p.sendMessage(com.hypixel.hytale.server.core.Message.raw(n.getActor()+" "+n.getNote()));
            }
        }));
        reg.accept(new PlayerTool("staff","Show available staff","staff",(ctx,p,args) -> {
            var names = new ArrayList<String>();
            for (var member : Universe.get().getPlayers()) {
                if (allowed(member,"adminchat") && !vanish.isEnabled(member.getUuid()))
                    names.add(member.getUsername()+(afk.isAfk(member.getUuid())?" [AFK]":""));
            }
            Messages.sendKey(ctx,"community.staff",Map.of("players",names.isEmpty()?"-":String.join(", ",names)));
        }));
        reg.accept(new PlayerTool("helpop","Contact staff","helpop",this::help));
        reg.accept(new PlayerTool("prefs","Set player preferences","prefs",(ctx,p,args) -> {
            var d=storage.getPlayerData(p.getUuid());
            var keys=List.of("mail","tpa","pm","announcements","stock","effects","sounds","tips","pmSound");
            if (args.isEmpty()) {
                var w=Universe.get().getWorld(p.getWorldUuid());
                if (w==null) return;
                w.execute(()->{
                    var ref=p.getReference();
                    if (ref==null || !ref.isValid() || ref.getStore()!=w.getEntityStore().getStore()) return;
                    var player=ref.getStore().getComponent(ref,com.hypixel.hytale.server.core.entity.entities.Player.getComponentType());
                    if (player==null) return;
                    var options=new LinkedHashMap<String,String>();
                    for (var key:keys) options.put(key,key+"   |   "+d.preference(key,key.equals("pmSound")?"off":"on"));
                    if (allowed(p,"ecogui")) options.put("hud","Balance   |   "+!d.isEconomyHudHidden());
                    if (allowed(p,"scoreboard.hide") && allowed(p,"scoreboard.show")) options.put("board","Scoreboard   |   "+!d.isScoreboardHidden());
                    player.getPageManager().openCustomPage(ref,ref.getStore(),new xyz.thelegacyvoyage.hyessentialsx.ui.SettingsUI(p,options,key->{
                        if (!allowed(p,"prefs")) return;
                        var current=storage.getPlayerData(p.getUuid());
                        if (key.equals("board") && allowed(p,"scoreboard.hide") && allowed(p,"scoreboard.show")) current.setScoreboardHidden(!current.isScoreboardHidden());
                        else if (key.equals("hud") && allowed(p,"ecogui")) current.setEconomyHudHidden(!current.isEconomyHudHidden());
                        else if (keys.contains(key)) current.preferenceSet(key,"on".equals(current.preference(key,key.equals("pmSound")?"off":"on"))?"off":"on");
                        else return;
                        storage.savePlayerDataAsync(p.getUuid(),current);
                        Messages.sendPrefixedKey(p,"community.setting",Map.of("key",key,"value",key.equals("board")?""+!current.isScoreboardHidden():
                            key.equals("hud")?""+!current.isEconomyHudHidden():current.preference(key,key.equals("pmSound")?"off":"on")));
                    }));
                });
                return;
            }
            if (args.size()==2 && keys.contains(args.getFirst()) && Set.of("on","off").contains(args.getLast())) {
                d.preferenceSet(args.getFirst(),args.getLast());
                storage.savePlayerDataAsync(p.getUuid(),d);
            }
            for (String key:keys) Messages.sendKey(ctx,"community.setting",Map.of("key",key,"value",d.preference(key,key.equals("pmSound")?"off":"on")));
        }));
        if (config.isChatEnabled()) {
            reg.accept(new PlayerTool("channel","Join or mute a channel","channel",this::select));
            reg.accept(new PlayerTool("me","Send an action","me",(ctx,p,args) -> {
                var key=channel(p);
                if (!canSpeak(ctx,p,args) || !channelAccess(p,key)) return;
                for(var target:Universe.get().getPlayers()) {
                    if (receives(p,target,key) && !vanish.isEnabled(p.getUuid()))
                        target.sendMessage(com.hypixel.hytale.server.core.Message.raw("["+key+"] * "+p.getUsername()+" "+String.join(" ",args)));
                }
            }));
        }
        reg.accept(new PlayerTool("spy","Toggle a spy mode","spy",(ctx,p,args) -> {
            var id=p.getUuid();
            String mode=args.isEmpty()?"":args.getFirst();
            boolean enabled;
            if ("channels".equals(mode) && allowed(p,"spy.channels")) enabled=monitors.add(id) || !monitors.remove(id);
            else if ("dm".equals(mode) && social.canUse(p)) enabled=social.toggle(id);
            else if ("commands".equals(mode) && allowed(p,"commandspy") && config.isCommandSpyEnabled()) enabled=commands.toggle(id);
            else { Messages.noPerm(ctx,"/spy dm|commands|channels"); return; }
            Log.info("Spy mode "+mode+" enabled="+enabled+" player="+p.getUuid());
            Messages.sendKey(ctx,"community.setting",Map.of("key",mode,"value",String.valueOf(enabled)));
        }));
    }

    private boolean canSpeak(CommandContext ctx,PlayerRef p,List<String> args) {
        if (mutes.isMuted(p.getUuid())) { Messages.errKey(ctx,"mute.blocked",Map.of()); return false; }
        if (args.isEmpty() || String.join(" ",args).length()>300) {
            Messages.errKey(ctx,"community.length",Map.of()); return false;
        }
        return true;
    }

    private void help(CommandContext ctx,PlayerRef p,List<String> args) {
        if (!canSpeak(ctx,p,args)) return;
        long now=System.currentTimeMillis();
        synchronized(lastHelp) {
            lastHelp.values().removeIf(t -> now-t>=60000);
            if (lastHelp.putIfAbsent(p.getUuid(),now)!=null) { Messages.errKey(ctx,"community.wait",Map.of()); return; }
        }
        boolean available=false;
        for(var target:Universe.get().getPlayers()) {
            if (!allowed(target,"adminchat") || storage.getPlayerData(target.getUuid()).isIgnoring(p.getUuid())) continue;
            target.sendMessage(com.hypixel.hytale.server.core.Message.raw("[Help] "+p.getUsername()+": "+String.join(" ",args)));
            if (!vanish.isEnabled(target.getUuid()) && !afk.isAfk(target.getUuid())) available=true;
        }
        if (available) {
            var ticket=storage.addStaffCase(p.getUuid(),"HELP",p.getUsername(),String.join(" ",args));
            Messages.sendKey(ctx,"community.setting",Map.of("key","Help","value",ticket.getId()));
        }
        Messages.sendKey(ctx,available?"community.sent":"community.away",Map.of());
    }

    private void select(CommandContext ctx,PlayerRef p,List<String> args) {
        String key=args.isEmpty()?channel(p):args.getLast().toLowerCase(Locale.ROOT);
        if (key.equals("leave")) key="global";
        if (!key.matches("[a-z0-9_]{1,24}") || !channelAccess(p,key)) { Messages.errKey(ctx,"channel.denied",Map.of()); return; }
        var d=storage.getPlayerData(p.getUuid());
        boolean mute=args.size()==2 && args.getFirst().equals("mute");
        String name=mute?"mute."+key:"channel";
        String value=mute?("on".equals(d.preference(name,"off"))?"off":"on"):key;
        d.preferenceSet(name,value);
        storage.savePlayerDataAsync(p.getUuid(),d);
        Messages.sendKey(ctx,"community.setting",Map.of("key",name,"value",value));
    }
}
