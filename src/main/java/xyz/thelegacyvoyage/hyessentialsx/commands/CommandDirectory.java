package xyz.thelegacyvoyage.hyessentialsx.commands;

import com.hypixel.hytale.server.core.command.system.*;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import xyz.thelegacyvoyage.hyessentialsx.managers.*;
import xyz.thelegacyvoyage.hyessentialsx.util.*;
import java.util.*;
import java.util.function.Consumer;

public final class CommandDirectory {
    private record Entry(String canonical,String name, String permission, String aliases, String description) {}
    private final Map<String,Entry> entries=new java.util.concurrent.ConcurrentSkipListMap<>();
    private final ConfigManager config;
    private final StorageManager storage;
    private final CommandCooldownManager cooldowns;
    private final EconomyManager economy;
    private final KitManager kits;
    private final CombatLogManager combat;
    private final List<String> collisions=new ArrayList<>();

    public CommandDirectory(ConfigManager config,StorageManager storage,CommandCooldownManager cooldowns,
                            EconomyManager economy,KitManager kits,CombatLogManager combat) {
        this.config=config; this.storage=storage; this.cooldowns=cooldowns; this.economy=economy;
        this.kits=kits; this.combat=combat;
    }

    public String registerName(AbstractCommand cmd) {
        String requested=config.registrationName(cmd.getName());
        if ("disabled".equals(requested)) { collisions.add(cmd.getName()+" disabled"); return null; }
        if (!occupied(requested)) return requested;
        var conflict=CommandManager.get().resolveCommand(requested);
        String owner=conflict==null || conflict.getOwner()==null?"unknown":conflict.getOwner().getName();
        String alternate="hex"+requested;
        if (occupied(alternate)) {
            collisions.add(requested+" skipped (both names in use)");
            return null;
        }
        collisions.add(requested+" ("+owner+") -> "+alternate);
        return alternate;
    }
    public boolean occupied(String name) {
        return entries.containsKey(name) || CommandManager.get().resolveCommand(name)!=null;
    }

    public void record(AbstractCommand cmd,String actual,java.util.List<String> aliases) {
        String name=cmd.getName();

        String permission=CommandPermissionUtil.declared(cmd,"hyessentialsx."+name);
        entries.put(actual,new Entry(name,actual,permission,String.join(", ",aliases),cmd.getDescription()));
    }

    public String registered(String canonical) {
        return entries.values().stream().filter(e->e.canonical.equals(canonical)).map(Entry::name).findFirst().orElse(null);
    }

    private Entry lookup(String key) {
        var byName=entries.get(key);
        if (byName!=null) return byName;
        return entries.values().stream().filter(e -> e.canonical.equals(key) ||
            Arrays.asList(e.aliases.split(", ")).contains(key)).findFirst().orElse(null);
    }

    private boolean visible(Entry entry, Object sender) {
        return (entry.canonical.equals("hyessentialsx") || CommandPermissionUtil.hasPermission(sender,entry.permission))
                && (!config.getCommandRuleKeys().contains(entry.canonical) || config.getCommandRule(entry.canonical).isEnabled());
    }

    private String description(CommandContext ctx,Entry e) {
        String key="help.description."+e.canonical;
        String value=Messages.tr(CommandSenderUtil.resolvePlayer(ctx),key,Map.of());
        return value==null || value.equals(key)?Objects.toString(e.description,""):value;
    }

    public void help(CommandContext ctx) {
        var tokens=ctx.getInputString().trim().split("\\s+",3);
        String search=tokens.length<3?"":tokens[2].toLowerCase(Locale.ROOT);
        int page=search.matches("[0-9]{1,5}")?Math.max(1,Integer.parseInt(search)):1;
        String query=search.matches("[0-9]{1,5}")?"":search;
        var found=entries.values().stream().filter(e->visible(e,ctx.sender()))
            .filter(e->(e.canonical+" "+e.name+" "+e.aliases+" "+description(ctx,e)).toLowerCase(Locale.ROOT).contains(query)).toList();
        page=Math.min(page,Math.max(1,(found.size()+9)/10));
        Messages.sendKey(ctx,"directory.header",Map.of("count",""+found.size(),"page",""+page,"pages",""+Math.max(1,(found.size()+9)/10)));
        found.stream().skip(10L*(page-1)).limit(10).forEach(e ->
            Messages.sendKey(ctx,"directory.row",Map.of("name",e.name,"aliases",e.aliases.isBlank()?"":"("+e.aliases+")",
                "description",description(ctx,e))));
    }

    public void register(Consumer<AbstractCommand> reg) {
        reg.accept(new PlayerTool("buildlock","Pause building in this world","buildlock",(ctx,p,args)->{
            var world=Universe.get().getWorld(p.getWorldUuid());
            if (world==null || args.size()!=1 || !args.getFirst().matches("[0-9]{1,5}")) {
                Messages.errKey(ctx,"buildlock.usage",Map.of()); return;
            }
            config.lockBuild(world.getName(),Integer.parseInt(args.getFirst()));
            Messages.sendKey(ctx,"community.setting",Map.of("key",world.getName(),"value",args.getFirst()+" min"));
        }));
        reg.accept(new PlayerTool("welcome","Get started","welcome",(ctx,p,args)-> {
            Messages.sendKey(ctx,"directory.welcome",Map.of());
            for(String key:List.of("rules","sethome","kit","shop","helpop","travel","prefs")) {
                var e=lookup(key);
                if (e!=null && visible(e,ctx.sender())) Messages.sendKey(ctx,"directory.row",Map.of(
                    "name",e.name,"aliases","","description",description(ctx,e)));
            }
        }));
        reg.accept(new PlayerTool("cooldowns","Check command prices and wait times","cooldowns",(ctx,p,args)->{
            for(var key:config.getCommandRuleKeys()) {
                Entry entry=lookup(key);
                if (entry==null || !visible(entry,ctx.sender())) continue;
                if (args.isEmpty() && cooldowns.remainingSeconds(p,key)==0) continue;
                if (!args.isEmpty() && !args.getFirst().equals("all") && !args.getFirst().equalsIgnoreCase(key)) continue;
                showRule(ctx,p,key);
            }
            if (config.isKitsEnabled() && CommandPermissionUtil.hasPermission(ctx.sender(),"hyessentialsx.kit"))
                for (var kit:kits.listKitModels()) {
                    if (config.isKitsRequirePermission() && !CommandPermissionUtil.hasPermission(ctx.sender(),"hyessentialsx.kit."+kit.getName().toLowerCase(Locale.ROOT))) continue;
                    long left=kits.getRemainingCooldownSeconds(p.getUuid(),kit);
                    if (left>0) Messages.sendKey(ctx,"directory.kit",Map.of("name",kit.getName(),"seconds",""+left));
                }
            Messages.sendKey(ctx,"directory.hint",Map.of());
        }));
        reg.accept(new PlayerTool("joindate","Show first join date","joindate",(ctx,p,args)->{
            UUID id=args.isEmpty()?p.getUuid():storage.resolvePlayerIdByName(args.getFirst());
            long first=id==null?0:storage.getPlayerData(id).getFirstJoinAt();
            if (first<=0) Messages.errKey(ctx,"player.not_found",Map.of());
            else Messages.sendKey(ctx,"community.setting",Map.of("key",args.isEmpty()?p.getUsername():args.getFirst(),
                "value",java.time.Instant.ofEpochMilli(first).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()));
        }));
        if (config.isWarpsEnabled()) reg.accept(new PlayerTool("warpinfo","Show warp details","warpinfo",(ctx,p,args)->{
            var warp=args.isEmpty()?null:storage.getWarp(args.getFirst());
            if (warp==null || !canWarp(p,warp.getName())) { Messages.errKey(ctx,"warp.not_found",Map.of("warp","-")); return; }
            if (args.size()>1 && CommandPermissionUtil.hasPermission(ctx.sender(),"hyessentialsx.setwarp")) {
                warp.describe(String.join(" ",args.subList(1,args.size())));
                storage.setWarp(warp.getName(),warp);
            }
            String coords=CommandPermissionUtil.hasPermission(ctx.sender(),"hyessentialsx.warpinfo.coordinates")?
                " "+(int)warp.x()+" "+(int)warp.y()+" "+(int)warp.z():"";
            Messages.sendKey(ctx,"directory.warp",Map.of("name",warp.getName(),"world",warp.getWorldName()+coords,
                "creator",warp.creator(),"date",warp.createdAt()==0?"-":java.time.Instant.ofEpochMilli(warp.createdAt()).toString(),
                "description",warp.description()));
        }));
        reg.accept(new PlayerTool("travel","List travel destinations","travel",(ctx,p,args)-> {
            var data=storage.getPlayerData(p.getUuid());
            var options=new TreeMap<String,String>();
            if (config.isHomesEnabled() && CommandPermissionUtil.hasPermission(ctx.sender(),"hyessentialsx.home")) {
                data.getHomes().forEach((name,home)->options.put("home/"+name,home.getWorldName()));
                list(ctx,"/home",options.entrySet().stream().map(e->e.getKey().substring(5)+" ("+e.getValue()+")").toList());
            }
            if (config.isWarpsEnabled() && registered("warp")!=null) storage.getWarps().forEach((name,warp)->{
                if (canWarp(p,name)) options.put("warp/"+name,warp.getWorldName());
            });
            if (args.size()==3 && args.getFirst().equals("favorite")) {
                String choice=args.get(1)+"/"+args.getLast();
                if (options.containsKey(choice)) {
                    String key="favorite."+choice;
                    data.preferenceSet(key,"on".equals(data.preference(key,"off"))?"off":"on");
                    storage.savePlayerDataAsync(p.getUuid(),data);
                }
            }
            list(ctx,"Favorites",options.entrySet().stream().filter(e->data.preference("favorite."+e.getKey(),"off").equals("on"))
                .map(e->e.getKey()+" ("+e.getValue()+")").toList());
            if (config.isWarpsEnabled() && registered("warp")!=null)
                list(ctx,"/"+registered("warp"),options.entrySet().stream().filter(e->e.getKey().startsWith("warp/"))
                    .map(e->e.getKey().substring(5)+" ("+e.getValue()+")").toList());
            if (CommandPermissionUtil.hasPermission(ctx.sender(),"hyessentialsx.back"))
                list(ctx,"/back",data.getBackHistory().stream().limit(5).map(b->b.getCause()+" ("+b.getWorldName()+")").toList());
            for (String k:List.of("home","warp","back","spawn","rtp")) if (lookup(k)!=null && visible(lookup(k),ctx.sender())) showRule(ctx,p,k);
        }));
    }

    private void list(CommandContext ctx,String key,Collection<String> items) {
        Messages.sendKey(ctx,"community.setting",Map.of("key",key,"value",items.isEmpty()?"-":String.join(", ",items)));
    }

    private boolean canWarp(PlayerRef p,String name) {
        return CommandPermissionUtil.hasPermission(p,"hyessentialsx.warp") ||
            CommandPermissionUtil.hasPermission(p,"hyessentialsx.warp."+name.toLowerCase(Locale.ROOT));
    }

    private void showRule(CommandContext ctx,PlayerRef p,String key) {
        String bypass="hyessentialsx."+key+".bypass";
        long price=cooldowns.getEffectivePrice(p,p,key,bypass);
        Messages.sendKey(ctx,"directory.rule",Map.of("key",lookup(key)==null?key:lookup(key).name,"price",economy.formatAmount(price),
            "wait",""+cooldowns.remainingSeconds(p,key),"warmup",""+cooldowns.getEffectiveWarmupSeconds(p,p,key,bypass)));
    }

    public void admin(CommandContext ctx,String mode) {
        if (!CommandPermissionUtil.hasPermission(ctx.sender(),"hyessentialsx."+mode)) { Messages.noPerm(ctx,"/hex "+mode); return; }
        String[] words=ctx.getInputString().strip().split("\\s+");
        if (mode.equals("policy")) {
            String key=words.length>2?words[2].toLowerCase(Locale.ROOT):"";
            for (var e:entries.values()) {
                if (!key.isEmpty() && !e.name.equals(key) && !e.canonical.equals(key)) continue;
                boolean supported=config.getCommandRuleKeys().contains(e.canonical);
                var r=supported?config.getCommandRule(e.canonical):null;
                list(ctx,e.canonical+" -> /"+e.name,List.of(e.permission,r==null?"command-specific limits":
                    "enabled="+r.isEnabled()+" fee="+economy.formatAmount(r.getPrice())+" cooldown="+r.getCooldownSeconds()+"s warmup="+r.getWarmupSeconds()+"s"));
            }
            list(ctx,"Skipped or renamed",collisions);
        } else if (mode.equals("groups") && words.length==3) {
            var id=storage.resolvePlayerIdByName(words[2]);
            if (id==null) { Messages.errKey(ctx,"player.not_found",Map.of()); return; }
            var lp=new TreeSet<>(LuckPermsUtil.getGroupsFallback(id));
            var hp=new TreeSet<>(HyperPermsUtil.getGroupsFallback(id));
            var shared=new TreeSet<>(lp);
            shared.retainAll(hp);
            lp.removeAll(shared);
            hp.removeAll(shared);
            list(ctx,"Both providers",shared);
            list(ctx,"LuckPerms only",lp);
            list(ctx,"HyperPerms only",hp);
        } else if (mode.equals("doctor")) {
            list(ctx,"Conflicts",collisions);
            list(ctx,"Missing warp worlds",storage.getWarps().values().stream()
                .filter(w -> Universe.get().getWorld(w.getWorldName())==null).map(w->w.getName()).toList());
            list(ctx,"VaultUnlocked providers",VaultUnlockedIntegration.providers());
            list(ctx,"Missing NPC links or worlds",storage.getShops().values().stream()
                .filter(shop->shop.getNpcs().stream().anyMatch(n->n.getNpcId()==null || n.getNpcId().isBlank() ||
                    n.getWorldId()!=null && !n.getWorldId().isBlank() && Universe.get().getWorld(n.getWorldId())==null))
                .map(shop->shop.getName()).toList());
            list(ctx,"Storage",List.of("shops="+storage.isShopStorageAvailable(),"auctions="+storage.isAuctionStorageAvailable()));
        } else if (mode.equals("modules")) {
            Map<String,java.util.function.Consumer<Boolean>> controls=Map.ofEntries(
                Map.entry("homes",config::setHomesEnabled),Map.entry("rtp",config::setRtpEnabled),
                Map.entry("playerwarps",config::setPlayerWarpsEnabled),Map.entry("scoreboard",config::setScoreboardEnabled),
                Map.entry("chat",config::setChatEnabled),Map.entry("broadcast",config::setBroadcastEnabled),
                Map.entry("adminchat",config::setAdminChatEnabled),Map.entry("announcements",config::setAnnouncementsEnabled),
                Map.entry("rewards",config::setPlaytimeRewardsEnabled),Map.entry("rankup",config::setRankupEnabled),
                Map.entry("playershops",config::setPlayerShopsEnabled),Map.entry("auctionhouse",config::setAuctionHouseEnabled));
            if (words.length==4 && controls.containsKey(words[3]) && Set.of("enable","disable").contains(words[2])) {
                if (!CommandPermissionUtil.hasPermission(ctx.sender(),"hyessentialsx.modules.edit")) {
                    Messages.noPerm(ctx,"/hex modules edit"); return;
                }
                boolean enable=words[2].equals("enable");
                if (enable && !economy.isEnabled() && Set.of("auctionhouse","playershops").contains(words[3])) {
                    Messages.errKey(ctx,"economy.disabled",Map.of()); return;
                }
                controls.get(words[3]).accept(enable);
                Messages.sendKey(ctx,"modules.saved",Map.of()); return;
            }
            list(ctx,"Modules",controls.keySet().stream().sorted().map(k->k+"="+switch(k) {
                case "homes" -> config.isHomesEnabled();
                case "rtp" -> config.isRtpEnabled();
                case "playerwarps" -> config.isPlayerWarpsEnabled();
                case "scoreboard" -> config.isScoreboardEnabled();
                case "chat" -> config.isChatEnabled();
                case "broadcast" -> config.isBroadcastEnabled();
                case "adminchat" -> config.isAdminChatEnabled();
                case "announcements" -> config.isAnnouncementsEnabled();
                case "rewards" -> config.isPlaytimeRewardsEnabled();
                case "rankup" -> config.isRankupEnabled();
                case "playershops" -> config.isPlayerShopsEnabled();
                default -> config.isAuctionHouseEnabled();
            }).toList());
            list(ctx,"Restart required",List.of("holograms="+config.isHologramsEnabled()));
        } else if (mode.equals("routes") && words.length>=4 && words[2].equals("test")) {
            var p=Universe.get().getPlayers().stream().filter(t->t.getUsername().equalsIgnoreCase(words[3])).findFirst().orElse(null);
            var world=p==null?null:Universe.get().getWorld(p.getWorldUuid());
            if (world==null) { Messages.errKey(ctx,"player.not_found",Map.of()); return; }
            String reason=words.length==5?words[4]:"command";
            var manager=xyz.thelegacyvoyage.hyessentialsx.HyEssentialsXPlugin.getInstance().getSpawnManager();
            list(ctx,reason,config.getSpawnRouteOrder(reason));
            world.execute(()->manager.getRoutedSpawnAsync(world,p,reason).thenAccept(s->{
                if (s==null) Messages.errKey(ctx,"spawn.not_set",Map.of());
                else Messages.sendKey(ctx,"community.setting",Map.of("key",s.getWorldName(),"value",s.x()+" "+s.y()+" "+s.z()));
            }));
        } else if (mode.equals("explain") && words.length==4) {
            var target=Universe.get().getPlayers().stream().filter(p->p.getUsername().equalsIgnoreCase(words[2])).findFirst().orElse(null);
            var entry=lookup(words[3].replace("/","").toLowerCase(Locale.ROOT));
            if (target==null || entry==null) { Messages.errKey(ctx,"directory.explain",Map.of()); return; }
            list(ctx,entry.permission,List.of("granted="+CommandPermissionUtil.hasPermission(target,entry.permission),
                "combat="+combat.isInCombat(target.getUuid())));
            if (config.getCommandRuleKeys().contains(entry.canonical)) {
                var rule=config.getCommandRule(entry.canonical);
                String k=entry.canonical;
                String bypass="hyessentialsx."+k+".bypass";
                var world=Universe.get().getWorld(target.getWorldUuid());
                list(ctx,"Rule",List.of("enabled="+rule.isEnabled(),"world="+(world==null?"-":world.getName()),
                    "free="+CommandBypassUtil.hasPriceBypass(target,k,bypass),
                    "skipCooldown="+CommandBypassUtil.hasCooldownBypass(target,k,bypass),
                    "skipWarmup="+CommandBypassUtil.hasWarmupBypass(target,k,bypass)));
                list(ctx,"Blocked worlds",rule.getBlacklistedWorlds());
                showRule(ctx,target,entry.canonical);
            }
        } else Messages.errKey(ctx,"directory.explain",Map.of());
    }
}
