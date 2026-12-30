package xyz.thelegacyvoyage.hyessentialsx.managers;

import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel;
import xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel.Order;
import xyz.thelegacyvoyage.hyessentialsx.util.InventoryTransaction;

import java.util.*;

/** Funds are held in the buyer's order. A completed fill credits the seller and records collectible units together. */
public final class OrderBook {
    private final StorageManager storage;
    private final EconomyManager money;

    public OrderBook(StorageManager storage,EconomyManager money) {
        this.storage=storage;
        this.money=money;
    }

    public List<Order> list(UUID owner) {
        var data=storage.getPlayerData(owner);
        synchronized(data) {
            for (var o:data.orders()) if (o.open()>0 && o.expires()<=System.currentTimeMillis()) cancel(owner,o.id());
            return data.orders();
        }
    }

    public boolean create(UUID owner,String item,int quantity,long price) {
        if (item==null || item.isBlank() || quantity<1 || quantity>10000 || price<=0 || price>Long.MAX_VALUE/quantity) return false;
        var data=storage.getPlayerData(owner);
        synchronized(data) {
            if (data.orders().size()>=20 || !money.isAvailable(owner)) return false;
            long balance=money.getBalance(owner);
            if (balance<price*quantity) return false;
            var order=new Order(UUID.randomUUID().toString(),item,quantity,0,price,money.getDecimalPlaces(),System.currentTimeMillis()+86400000L);
            return replace(owner,data,null,order,balance-price*quantity);
        }
    }

    public boolean cancel(UUID owner,String id) {
        var data=storage.getPlayerData(owner);
        synchronized(data) {
            var o=find(data,id);
            if (o==null || o.open()==0 || o.scale()!=money.getDecimalPlaces()) return false;
            long amount=Math.multiplyExact(o.open(),o.price());
            if (!money.canCredit(owner,amount)) return false;
            var next=new Order(id,o.item(),0,o.ready(),o.price(),o.scale(),o.expires());
            return replace(owner,data,o,next,money.getBalance(owner)+amount);
        }
    }

    private Order find(PlayerDataModel d,String id) {
        return d.orders().stream().filter(o->o.id().equals(id)).findFirst().orElse(null);
    }

    private boolean replace(UUID owner,PlayerDataModel data,Order before,Order next,long amount) {
        var old=data.orders();
        var updated=new ArrayList<>(old);
        if (before!=null && !updated.remove(before)) return false;
        if (next.open()>0 || next.ready()>0) updated.add(next);
        synchronized (storage) {
            long balance=data.getBalance();
            data.orders(updated);
            data.setBalance(amount);
            if (storage.commitPlayers(Map.of(owner,data))) return true;
            data.orders(old);
            data.setBalance(balance);
            return false;
        }
    }

    public boolean claim(UUID owner,String id,ItemContainer bag) {
        var data=storage.getPlayerData(owner);
        synchronized(data) {
            var o=find(data,id);
            if (!storage.isPlayerDataAvailable(owner) || bag==null || o==null || o.ready()<=0) return false;
            var asset = new ItemStack(o.item(),1).getItem();
            if (asset == null || asset.getMaxStack() < 1) return false;
            int count=Math.min(Math.min(64,asset.getMaxStack()),o.ready());
            var next=new Order(id,o.item(),o.open(),o.ready()-count,o.price(),o.scale(),o.expires());
            return InventoryTransaction.run(List.of(bag),()->InventoryTransaction.insert(bag,List.of(new ItemStack(o.item(),count)))
                    && replace(owner,data,o,next,data.getBalance()));
        }
    }

    public boolean fill(UUID buyer,UUID seller,String id,int qty,ItemContainer hand,short slot) {
        if (buyer.equals(seller) || qty<=0 || hand==null || slot<0 || slot>=hand.getCapacity()) return false;
        var a=storage.getPlayerData(buyer);
        var b=storage.getPlayerData(seller);
        boolean first=buyer.compareTo(seller)<0;
        synchronized(first?a:b) {
            synchronized(first?b:a) {
                synchronized (storage) {
                    var order=find(a,id);
                    if (order==null || order.expires()<=System.currentTimeMillis() || qty>order.open()
                            || order.scale()!=money.getDecimalPlaces()) return false;
                    var stack=hand.getItemStack(slot);
                    if (!plain(stack) || !stack.getItemId().equals(order.item()) || stack.getQuantity()<qty) return false;
                    long value=Math.multiplyExact(qty,order.price());
                    if (!money.canCredit(seller,value) || !money.isAvailable(buyer)) return false;
                    return InventoryTransaction.run(List.of(hand),()->{
                        var tx=hand.setItemStackForSlot(slot,stack.getQuantity()==qty?null:stack.withQuantity(stack.getQuantity()-qty));
                        if (tx==null || !tx.succeeded()) return false;
                        var old=a.orders();
                        var changed=new ArrayList<>(old);
                        changed.remove(order);
                        changed.add(new Order(id,order.item(),order.open()-qty,order.ready()+qty,order.price(),order.scale(),order.expires()));
                        long balance=b.getBalance();
                        var previous=b.receipts();
                        a.orders(changed);
                        b.setBalance(balance+value);
                        b.receipt(new PlayerDataModel.Receipt(UUID.randomUUID().toString(),System.currentTimeMillis(),"order",buyer.toString(),value,0));
                        if (storage.commitPlayers(Map.of(buyer,a,seller,b))) return true;
                        a.orders(old);
                        b.setBalance(balance);
                        b.restoreReceipts(previous);
                        return false;
                    });
                }
            }
        }
    }

    public static boolean plain(ItemStack item) {
        return item!=null && !item.isEmpty() && item.getMaxDurability()<=0 && item.getMetadata()==null;
    }
}
