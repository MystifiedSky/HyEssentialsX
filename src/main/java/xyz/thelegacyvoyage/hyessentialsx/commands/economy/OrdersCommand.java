package xyz.thelegacyvoyage.hyessentialsx.commands.economy;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import xyz.thelegacyvoyage.hyessentialsx.managers.*;
import xyz.thelegacyvoyage.hyessentialsx.util.*;
import java.util.*;

public final class OrdersCommand extends AbstractPlayerCommand {
    private final OrderBook orders;
    private final EconomyManager money;
    private final StorageManager storage;
    public OrdersCommand(StorageManager storage,EconomyManager money) {
        super("orders","Create, fill or claim buy orders");
        this.storage=storage;
        this.money=money;
        orders=new OrderBook(storage,money);
        requireNoPermission();
        setAllowsExtraArguments(true);
        CommandPermissionUtil.apply(this,"hyessentialsx.orders");
    }
    protected void execute(CommandContext ctx,Store<EntityStore> store,Ref<EntityStore> ref,PlayerRef p,World world) {
        if (!CommandPermissionUtil.hasPermission(ctx.sender(),"hyessentialsx.orders") || !money.isEnabled()) {
            Messages.noPerm(ctx,"/orders"); return;
        }
        var id=p.getUuid();
        orders.list(p.getUuid()); // Settle any expired escrow before checking available funds.
        var args=ctx.getInputString().strip().split("\\s+");
        var hotbar=store.getComponent(ref,InventoryComponent.Hotbar.getComponentType());
        var storageSlots=store.getComponent(ref,InventoryComponent.Storage.getComponentType());
        if (hotbar==null || storageSlots==null) return;
        try {
            if (args.length==1 || args[1].equals("list")) {
                UUID owner=args.length>2?storage.resolvePlayerIdByName(args[2]):id;
                if (owner==null) { Messages.errKey(ctx,"player.not_found",Map.of()); return; }
                for(var order:orders.list(owner)) {
                    if (order.open()==0 && !id.equals(owner)) continue;
                    Messages.sendKey(ctx,"orders.row",Map.of("id",order.id(),"item",order.item(),"open",""+order.open(),
                        "ready",id.equals(owner)?""+order.ready():"-","price",money.formatAmount(order.price())));
                }
                Messages.sendKey(ctx,"orders.usage",Map.of()); return;
            }
            boolean ok=switch(args[1]) {
                case "create" -> args.length==5 && args[4].equals("confirm") && OrderBook.plain(hotbar.getActiveItem()) &&
                    orders.create(id,hotbar.getActiveItem().getItemId(),Integer.parseInt(args[2]),money.parseAmount(args[3]));
                case "fill" -> {
                    UUID owner=args.length==5?storage.resolvePlayerIdByName(args[2]):null;
                    yield owner!=null && orders.fill(owner,id,args[3],Integer.parseInt(args[4]),hotbar.getInventory(),hotbar.getActiveSlot());
                }
                case "cancel" -> args.length==3 && orders.cancel(id,args[2]);
                case "claim" -> args.length==3 && orders.claim(id,args[2],storageSlots.getInventory());
                default -> false;
            };
            Messages.sendKey(ctx,ok?"orders.done":"orders.failed",Map.of());
        } catch (NumberFormatException ex) { Messages.errKey(ctx,"orders.usage",Map.of()); }
    }
}
