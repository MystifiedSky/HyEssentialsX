package xyz.thelegacyvoyage.hyessentialsx.util;

import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopItemModel;
import java.util.*;
import java.util.function.BooleanSupplier;

/** In-memory inventory transaction. Call on the owning world thread. */
public final class InventoryTransaction {
    private InventoryTransaction() {}
    public static Map<String, Integer> requirements(List<ShopItemModel> items) {
        Map<String, Integer> total = new LinkedHashMap<>();
        for (ShopItemModel item : items) {
            if (item != null && !item.getItemId().isBlank() && item.getQuantity() > 0)
                total.merge(item.getItemId(), item.getQuantity(), Math::addExact);
        }
        return total;
    }
    public static boolean has(ItemContainer container, List<ShopItemModel> items) {
        if (container == null) return items.isEmpty();
        try {
            for (var entry : requirements(items).entrySet()) {
                long count = 0;
                for (short slot = 0; slot < container.getCapacity(); slot++) {
                    ItemStack stack = container.getItemStack(slot);
                    if (stack != null && !stack.isEmpty() && entry.getKey().equals(stack.getItemId())) count += stack.getQuantity();
                }
                if (count < entry.getValue()) return false;
            }
            return true;
        } catch (ArithmeticException invalid) { return false; }
    }
    private static ItemStack portion(ItemStack stack, int quantity) {
        ItemStack part = stack.withQuantity(quantity);
        if (part != stack) part.setOverrideDroppedItemAnimation(stack.getOverrideDroppedItemAnimation());
        return part;
    }
    private static List<ItemStack> take(ItemContainer container, List<ShopItemModel> items) {
        List<ItemStack> removed = new ArrayList<>();
        for (var entry : requirements(items).entrySet()) {
            int remaining = entry.getValue();
            for (short slot = 0; slot < container.getCapacity() && remaining > 0; slot++) {
                ItemStack stack = container.getItemStack(slot);
                if (stack == null || stack.isEmpty() || !entry.getKey().equals(stack.getItemId())) continue;
                int count = Math.min(remaining, stack.getQuantity());
                removed.add(portion(stack, count));
                var tx = container.setItemStackForSlot(slot, count == stack.getQuantity() ? null : portion(stack, stack.getQuantity() - count));
                if (tx == null || !tx.succeeded()) throw new IllegalStateException("Inventory removal rejected");
                remaining -= count;
            }
            if (remaining != 0) throw new IllegalStateException("Inventory changed during removal");
        }
        return removed;
    }
    private static List<ItemStack> snapshot(ItemContainer container) {
        List<ItemStack> copy = new ArrayList<>();
        for (short slot = 0; slot < container.getCapacity(); slot++) copy.add(container.getItemStack(slot));
        return copy;
    }
    private static void restore(ItemContainer container, List<ItemStack> copy) {
        for (short slot = 0; slot < copy.size(); slot++) {
            if (container.getItemStack(slot) == copy.get(slot)) continue;
            var tx = container.setItemStackForSlot(slot, copy.get(slot));
            if (tx == null || !tx.succeeded()) throw new IllegalStateException("Inventory rollback rejected");
        }
    }
    public static boolean insert(ItemContainer container, List<ItemStack> stacks) {
        if (stacks.isEmpty()) return true;
        if (container == null || !container.canAddItemStacks(stacks)) return false;
        var tx = container.addItemStacks(stacks);
        return tx != null && tx.succeeded();
    }
    /** Restores exact original slots if mutation or its final commit fails. */
    public static boolean run(List<ItemContainer> containers, BooleanSupplier mutation) {
        // Distinct containers can compare equal when their slot contents match.
        Set<ItemContainer> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<ItemContainer> unique = new ArrayList<>();
        for (ItemContainer container : containers) {
            if (container == null) return false;
            if (seen.add(container)) unique.add(container);
        }
        List<List<ItemStack>> before = new ArrayList<>();
        for (ItemContainer container : unique) before.add(snapshot(container));
        boolean success = false;
        try { success = mutation.getAsBoolean(); return success; }
        catch (RuntimeException rejected) {
            Log.error("Inventory transaction rejected, restoring original slots", rejected);
            return false;
        }
        finally {
            if (!success) {
                RuntimeException failure = null;
                for (int i = 0; i < unique.size(); i++) {
                    try {
                        restore(unique.get(i), before.get(i));
                    } catch (RuntimeException rejected) {
                        if (failure == null) failure = rejected;
                        else failure.addSuppressed(rejected);
                    }
                }
                if (failure != null) throw failure;
            }
        }
    }
    public static boolean remove(ItemContainer container, List<ShopItemModel> items) {
        if (items.isEmpty()) return true;
        if (!has(container, items)) return false;
        return run(List.of(container), () -> { take(container, items); return true; });
    }
    public static boolean exchange(ItemContainer player, ItemContainer chest,
                                   List<ShopItemModel> costs, List<ShopItemModel> rewards, BooleanSupplier commit) {
        if (!has(player, costs) || !has(chest, rewards)) return false;
        return run(Arrays.asList(player, chest), () -> {
            List<ItemStack> payment = take(player, costs);
            List<ItemStack> goods = take(chest, rewards);
            return insert(chest, payment) && insert(player, goods) && commit.getAsBoolean();
        });
    }
}
