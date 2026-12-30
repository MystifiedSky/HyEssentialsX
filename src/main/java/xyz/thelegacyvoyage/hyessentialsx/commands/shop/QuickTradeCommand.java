package xyz.thelegacyvoyage.hyessentialsx.commands.shop;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import xyz.thelegacyvoyage.hyessentialsx.managers.*;
import xyz.thelegacyvoyage.hyessentialsx.ui.ShopBrowseUI;
import xyz.thelegacyvoyage.hyessentialsx.util.*;
import java.util.*;

public final class QuickTradeCommand extends AbstractPlayerCommand {
    record Line(int index,String item,int count,int units,long unitPrice) {}
    record Quote(String shop,int scale,List<Line> lines,long expires) {
        boolean matches(String name,int decimals,List<Line> current,long now) {
            return now<expires && name.equals(shop) && scale==decimals && lines.equals(current);
        }
    }
    private final Map<UUID,Quote> offers=new java.util.concurrent.ConcurrentHashMap<>();
    private final ShopManager shops;
    private final EconomyManager money;
    private final ShopAdminDraftCache drafts;
    public QuickTradeCommand(String name,ShopManager shops,EconomyManager money,ShopAdminDraftCache drafts) {
        super(name,"Check or trade at an admin shop");
        this.shops=shops; this.money=money; this.drafts=drafts;
        setAllowsExtraArguments(true);
        requireNoPermission();
        CommandPermissionUtil.apply(this,ShopManager.DEFAULT_USE_PERMISSION);
    }

    @Override protected void execute(CommandContext ctx,Store<EntityStore> store,Ref<EntityStore> ref,PlayerRef p,World world) {
        if (!CommandPermissionUtil.hasPermission(ctx.sender(),ShopManager.DEFAULT_USE_PERMISSION) || !money.isEnabled()) {
            Messages.noPerm(ctx,"/"+getName()); return;
        }
        var hotbar=store.getComponent(ref,InventoryComponent.Hotbar.getComponentType());
        var storageSlots=store.getComponent(ref,InventoryComponent.Storage.getComponentType());
        if (hotbar==null || storageSlots==null) return;
        var hand=hotbar.getActiveItem();
        String[] input=ctx.getInputString().strip().split("\\s+");
        boolean worth=getName().equals("worth"), buy=getName().equals("buy"), all=getName().equals("sellall");
        long now=System.currentTimeMillis();
        offers.values().removeIf(q -> q.expires()<=now);
        Quote previous=offers.remove(p.getUuid());
        int quantity=parseCount(input,buy,all,worth);
        if (quantity<=0 || quantity>shops.getAdminShopMaxTradeQuantity() ||
                (!all && !buy && (hand==null || hand.isEmpty()))) {
            Messages.errKey(ctx,"quicktrade.usage",Map.of()); return;
        }
        boolean confirm=input.length>(buy?3:2) && input[input.length-1].equalsIgnoreCase("confirm");
        int matches=0;
        for (var name:shops.listAdminShops()) {
            if (!worth && !input[1].equalsIgnoreCase(name)) continue;
            var shop=shops.getShop(name);
            if (shop==null || shop.isPlayerShop() || !shop.isOpen()) continue;
            String use=shop.getUsePermission();
            if (!use.isBlank() && !CommandPermissionUtil.hasPermission(ctx.sender(),use)) continue;
            synchronized(shop) {
                var seen=new HashSet<String>();
                var lines=new ArrayList<Line>();
                long remainingFunds=shop.getMoneyStockLimit()>0 ? shop.getMoneyStockCurrent() : Long.MAX_VALUE;
                for (int i=0;i<shop.getTrades().size();i++) {
                    var trade=shop.getTrades().get(i);
                    if (!trade.isEnabled() || !trade.isMoneyTrade() || trade.isSellTrade()==buy || trade.getMoneyCost()<=0) continue;
                    var side=buy?trade.getRewardItems():trade.getCostItems();
                    if (side.size()!=1 || side.getFirst().getQuantity()<=0) continue;
                    String item=side.getFirst().getItemId();
                    if (!all && !item.equalsIgnoreCase(buy?input[2]:hand.getItemId())) continue;
                    if (!seen.add(item)) continue;
                    ItemContainer source=all?storageSlots.getInventory():hotbar.getInventory();
                    int available=buy?Integer.MAX_VALUE:eligible(source,item,all?-1:hotbar.getActiveSlot());
                    int units=side.getFirst().getQuantity();
                    int count=(all || worth)?Math.min(shops.getAdminShopMaxTradeQuantity(),available/units):quantity;
                    if (!buy && remainingFunds/trade.getMoneyCost()<count) {
                        if (!all && !worth) continue;
                        count=(int)(remainingFunds/trade.getMoneyCost());
                    }
                    if (buy && trade.hasStockLimit() && (long)count*units>trade.getStockCurrent()) continue;
                    if (count<=0 || (long)count*units>available || (long)count*units>Integer.MAX_VALUE ||
                            trade.getMoneyCost()>Long.MAX_VALUE/count) continue;
                    if (all) remainingFunds-=count*trade.getMoneyCost();
                    matches++;
                    Messages.sendKey(ctx,"quicktrade.quote",Map.of("shop",name,"item",item,"quantity",""+(count*units),
                        "price",money.formatAmount(count*trade.getMoneyCost())));
                    lines.add(new Line(i,item,count,units,trade.getMoneyCost()));
                }
                if (worth || lines.isEmpty()) continue;
                if (!confirm || previous==null || !previous.matches(name,money.getDecimalPlaces(),lines,now)) {
                    offers.put(p.getUuid(),new Quote(name,money.getDecimalPlaces(),List.copyOf(lines),now+30000));
                    if (confirm) Messages.errKey(ctx,"quicktrade.changed",Map.of());
                    continue;
                }
                ItemContainer selected=all?storageSlots.getInventory():hotbar.getInventory();
                for (var line:lines) {
                    if (!buy && eligible(selected,line.item(),all?-1:hotbar.getActiveSlot())<line.count()*line.units()) break;
                    new ShopBrowseUI(p,shops,money,shop,drafts).commandTrade(ref,store,line.index(),line.count(),buy?null:selected);
                }
            }
        }
        if (matches==0) Messages.errKey(ctx,"quicktrade.none",Map.of());
        else if (!confirm && !worth) Messages.sendKey(ctx,"quicktrade.confirm",Map.of());
    }

    static int parseCount(String[] input,boolean buy,boolean all,boolean worth) {
        if (worth) return input.length==1 || input.length==2 && "hand".equalsIgnoreCase(input[1]) ? 1 : -1;
        int first=buy?3:2;
        if (input.length<first) return -1;
        int end=input.length;
        if (end>first && confirmOnly(input[end-1])) end--;
        if (end==first) return 1;
        if (all || end!=first+1) return -1;
        try { return Integer.parseInt(input[first]); }
        catch (NumberFormatException invalid) { return -1; }
    }

    private static boolean confirmOnly(String arg) { return arg.equalsIgnoreCase("confirm") || arg.equalsIgnoreCase("preview"); }

    private static int eligible(ItemContainer container,String id,int held) {
        if (container==null) return 0;
        int total=0;
        for(short i=0;i<container.getCapacity();i++) {
            var stack=container.getItemStack(i);
            if(stack==null || stack.isEmpty() || !stack.getItemId().equals(id)) continue;
            if ((held>=0 && i!=held) || stack.getMetadata()!=null || stack.getMaxDurability()>0) return 0;
            total=Math.addExact(total,stack.getQuantity());
        }
        return total;
    }
}
