package xyz.thelegacyvoyage.hyessentialsx.util;

import com.hypixel.hytale.server.core.inventory.Inventory;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.CombinedItemContainer;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import org.bson.BsonDocument;
import xyz.thelegacyvoyage.hyessentialsx.models.KitItemModel;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopItemModel;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

@SuppressWarnings("removal")
public final class InventoryUtil {

    private InventoryUtil() {}

    @Nonnull
    public static List<KitItemModel> snapshot(@Nonnull Inventory inventory) {
        List<KitItemModel> out = new ArrayList<>();
        ItemContainer container = getCombinedInventory(inventory);
        if (container == null) return out;

        short cap = container.getCapacity();
        for (short i = 0; i < cap; i++) {
            ItemStack stack = container.getItemStack(i);
            if (stack == null || stack.isEmpty()) continue;
            String meta = stack.getMetadata() != null ? stack.getMetadata().toJson() : null;
            out.add(new KitItemModel(
                    i,
                    stack.getItemId(),
                    stack.getQuantity(),
                    stack.getDurability(),
                    stack.getMaxDurability(),
                    meta
            ));
        }
        return out;
    }

    @Nonnull
    public static List<ItemStack> applyKit(@Nonnull Inventory inventory, @Nonnull List<KitItemModel> items) {
        List<ItemStack> stacks = new ArrayList<>();
        for (KitItemModel item : items) {
            ItemStack stack = toItemStack(item);
            if (stack != null) stacks.add(stack);
        }
        ItemContainer container = getCombinedInventory(inventory);
        if (container == null) return stacks;
        boolean applied = InventoryTransaction.run(List.of(container), () -> {
            int index = 0;
            for (KitItemModel item : items) {
                if (item.getItemId() == null || item.getItemId().isBlank()) continue;
                ItemStack stack=stacks.get(index++);
                ItemContainer preferred = switch (item.getSection()) {
                    case "armor" -> inventory.getArmor();
                    case "hotbar" -> inventory.getHotbar();
                    case "utility" -> inventory.getUtility();
                    case "storage" -> inventory.getStorage();
                    case "tools" -> inventory.getTools();
                    default -> container;
                };
                if (preferred!=null && preferred!=container && item.getSlot()>=0 && item.getSlot()<preferred.getCapacity()
                        && preferred.getItemStack(item.getSlot())==null) {
                    if (!tryAddToPreferredOrContainer(preferred,item.getSlot(),stack)) return false;
                } else if (!tryAddToPreferredOrContainer(container,preferred==container?item.getSlot():-1,stack)) return false;
            }
            return true;
        });
        return applied ? List.of() : stacks;
    }

    public static Inventory inventoryOf(com.hypixel.hytale.server.core.entity.entities.Player player) {
        return player.getInventory();
    }

    public static boolean swapLoadout(Inventory inventory, List<KitItemModel> items, boolean exact,
                                       java.util.function.BooleanSupplier commit) {
        var slots=getCombinedInventory(inventory);
        if (slots==null) return false;
        return InventoryTransaction.run(List.of(slots),()->{
            for (short i=0;i<slots.getCapacity();i++) {
                if (slots.getItemStack(i)==null) continue;
                var removed=slots.setItemStackForSlot(i,null);
                if (removed==null || !removed.succeeded()) return false;
            }
            if (exact) {
                for (var model:items) {
                    if (model.getSlot()<0 || model.getSlot()>=slots.getCapacity()) return false;
                    if (model.getMetadataJson()!=null) BsonDocument.parse(model.getMetadataJson());
                    var inserted=slots.setItemStackForSlot(model.getSlot(),toItemStack(model));
                    if (inserted==null || !inserted.succeeded()) return false;
                }
            } else if (!applyKit(inventory,items).isEmpty()) return false;
            return commit.getAsBoolean();
        });
    }

    public static boolean addItemStacksAtomically(Inventory inventory, List<ItemStack> stacks) {
        ItemContainer container = getCombinedInventory(inventory);
        return container != null && InventoryTransaction.run(List.of(container), () -> InventoryTransaction.insert(container, stacks));
    }

    public static List<ItemStack> shopStacks(List<ShopItemModel> items) {
        List<ItemStack> stacks = new ArrayList<>();
        for (var entry : InventoryTransaction.requirements(items).entrySet()) stacks.add(new ItemStack(entry.getKey(), entry.getValue()));
        return stacks;
    }


    public static void clear(@Nonnull Inventory inventory) {
        inventory.clear();
    }

    public static int repairAll(@Nonnull Inventory inventory) {
        ItemContainer container = getCombinedInventory(inventory);
        if (container == null) return 0;

        int repaired = 0;
        short cap = container.getCapacity();
        for (short i = 0; i < cap; i++) {
            ItemStack stack = container.getItemStack(i);
            if (stack == null || stack.isEmpty()) continue;
            if (stack.getMaxDurability() <= 0) continue;
            if (stack.getDurability() >= stack.getMaxDurability()) continue;

            ItemStack fixed = new ItemStack(
                    stack.getItemId(),
                    stack.getQuantity(),
                    stack.getMaxDurability(),
                    stack.getMaxDurability(),
                    stack.getMetadata()
            );
            container.setItemStackForSlot(i, fixed);
            repaired++;
        }
        return repaired;
    }

    public static int repairInHand(@Nonnull Inventory inventory) {
        return repairSlot(inventory.getHotbar(),inventory.getActiveHotbarSlot(),inventory.getItemInHand());
    }

    public static int repairInHand(com.hypixel.hytale.server.core.inventory.InventoryComponent.Hotbar bar) {
        return bar==null?0:repairSlot(bar.getInventory(),bar.getActiveSlot(),bar.getActiveItem());
    }

    private static int repairSlot(ItemContainer hotbar, short slot, ItemStack held) {
        if (held == null || held.isEmpty()) return 0;
        if (held.getMaxDurability() <= 0) return 0;
        if (held.getDurability() >= held.getMaxDurability()) return 0;

        if (hotbar == null) return 0;

        ItemStack fixed = new ItemStack(
                held.getItemId(),
                held.getQuantity(),
                held.getMaxDurability(),
                held.getMaxDurability(),
                held.getMetadata()
        );
        var repaired=hotbar.setItemStackForSlot(slot, fixed);
        return repaired!=null && repaired.succeeded()?1:0;
    }

    private static ItemStack toItemStack(@Nonnull KitItemModel model) {
        if (model.getItemId() == null || model.getItemId().isBlank()) return null;
        BsonDocument meta = null;
        if (model.getMetadataJson() != null && !model.getMetadataJson().isBlank()) {
            try {
                meta = BsonDocument.parse(model.getMetadataJson());
            } catch (Exception ignored) {
            }
        }
        if (meta==null && model.getMaxDurability()==0 && model.getDurability()==0)
            return new ItemStack(model.getItemId(),model.getQuantity());
        return new ItemStack(
                model.getItemId(),
                model.getQuantity(),
                model.getDurability(),
                model.getMaxDurability(),
                meta
        );
    }

    private static boolean tryAddToContainer(@Nonnull ItemContainer container, @Nonnull ItemStack stack) {
        return addStackWithOverflow(container, stack) == null;
    }

    @Nullable
    private static ItemStack addStackWithOverflow(@Nonnull ItemContainer container, @Nonnull ItemStack stack) {
        int remaining = Math.max(0, stack.getQuantity());
        if (remaining <= 0) return null;

        short cap = container.getCapacity();
        for (short i = 0; i < cap; i++) {
            ItemStack existing = container.getItemStack(i);
            if (existing == null || existing.isEmpty()) continue;
            if (!canMerge(existing, stack)) continue;
            int maxStack = getMaxStack(existing);
            int available = maxStack - Math.max(0, existing.getQuantity());
            if (available <= 0) continue;
            int add = Math.min(remaining, available);
            ItemStack merged = cloneWithQuantity(existing, existing.getQuantity() + add);
            if (trySetSlot(container, i, merged)) {
                remaining -= add;
                if (remaining <= 0) {
                    return null;
                }
            }
        }

        for (short i = 0; i < cap; i++) {
            ItemStack existing = container.getItemStack(i);
            if (existing == null || existing.isEmpty()) {
                int add = Math.min(remaining, getMaxStack(stack));
                ItemStack placed = cloneWithQuantity(stack, add);
                if (trySetSlot(container, i, placed)) {
                    remaining -= add;
                    if (remaining <= 0) {
                        return null;
                    }
                }
            }
        }
        return cloneWithQuantity(stack, remaining);
    }

    private static boolean tryAddToPreferredOrContainer(@Nonnull ItemContainer container, int preferredSlot, @Nonnull ItemStack stack) {
        ItemStack remaining = stack;
        if (preferredSlot >= 0 && preferredSlot < container.getCapacity()) {
            short slot = (short) preferredSlot;
            ItemStack existing = container.getItemStack(slot);
            if (existing == null || existing.isEmpty()) {
                int add = Math.min(stack.getQuantity(), getMaxStack(stack));
                ItemStack placed = cloneWithQuantity(stack, add);
                if (trySetSlot(container, slot, placed)) {
                    if (stack.getQuantity() <= add) {
                        return true;
                    }
                    remaining = cloneWithQuantity(stack, stack.getQuantity() - add);
                }
            }
            if (existing != null && !existing.isEmpty() && canMerge(existing, remaining)) {
                int add = Math.min(remaining.getQuantity(), getMaxStack(existing) - existing.getQuantity());
                if (add <= 0) return tryAddToContainer(container, remaining);
                ItemStack merged = cloneWithQuantity(existing, existing.getQuantity() + add);
                if (trySetSlot(container, slot, merged)) {
                    if (remaining.getQuantity() <= add) {
                        return true;
                    }
                    remaining = cloneWithQuantity(remaining, remaining.getQuantity() - add);
                }
            }
        }
        return tryAddToContainer(container, remaining);
    }

    private static boolean canMerge(@Nonnull ItemStack left, @Nonnull ItemStack right) {
        if (left == null || right == null) return false;
        if (left.isEmpty() || right.isEmpty()) return false;
        if (!left.getItemId().equals(right.getItemId())) return false;
        // Durable items (tools/armor/weapons) should never stack.
        if (left.getMaxDurability() > 0 || right.getMaxDurability() > 0) return false;
        if (left.getDurability() != right.getDurability()) return false;
        BsonDocument leftMeta = left.getMetadata();
        BsonDocument rightMeta = right.getMetadata();
        if (leftMeta == null && rightMeta == null) return true;
        if (leftMeta == null || rightMeta == null) return false;
        return leftMeta.equals(rightMeta);
    }

    public static int countItem(@Nonnull Inventory inventory, @Nonnull String itemId) {
        if (itemId.isBlank()) return 0;
        ItemContainer container = getCombinedInventory(inventory);
        if (container == null) return 0;
        int total = 0;
        short cap = container.getCapacity();
        for (short i = 0; i < cap; i++) {
            ItemStack stack = container.getItemStack(i);
            if (stack == null || stack.isEmpty()) continue;
            if (itemId.equals(stack.getItemId())) {
                total += Math.max(0, stack.getQuantity());
            }
        }
        return total;
    }

    public static boolean hasItems(@Nonnull Inventory inventory, @Nonnull List<ShopItemModel> items) {
        return InventoryTransaction.has(getCombinedInventory(inventory), items);
    }

    public static boolean removeItems(@Nonnull Inventory inventory, @Nonnull List<ShopItemModel> items) {
        return InventoryTransaction.remove(getCombinedInventory(inventory), items);
    }

    public static boolean addItems(@Nonnull Inventory inventory, @Nonnull List<ShopItemModel> items) {
        return addItemsWithOverflow(inventory, items).isEmpty();
    }

    @Nonnull
    public static List<ItemStack> addItemStacksWithOverflow(@Nonnull Inventory inventory, @Nonnull List<ItemStack> stacks) {
        List<ItemStack> overflow = new ArrayList<>();
        if (stacks.isEmpty()) return overflow;
        ItemContainer container = getCombinedInventory(inventory);
        if (container == null) {
            for (ItemStack stack : stacks) {
                if (stack != null && !stack.isEmpty()) {
                    overflow.addAll(splitIntoMaxStacks(stack));
                }
            }
            return overflow;
        }
        for (ItemStack stack : stacks) {
            if (stack == null || stack.isEmpty()) continue;
            ItemStack remainder = addStackWithOverflow(container, stack);
            if (remainder != null && !remainder.isEmpty()) {
                overflow.addAll(splitIntoMaxStacks(remainder));
            }
        }
        return overflow;
    }

    public static boolean clearActiveHand(@Nonnull Inventory inventory) {
        ItemContainer hotbar = inventory.getHotbar();
        if (hotbar == null) return false;
        var tx = hotbar.setItemStackForSlot(inventory.getActiveHotbarSlot(), null);
        return tx != null && tx.succeeded();
    }

    @Nonnull
    public static List<ItemStack> addItemsWithOverflow(@Nonnull Inventory inventory, @Nonnull List<ShopItemModel> items) {
        List<ItemStack> overflow = new ArrayList<>();
        if (items.isEmpty()) return overflow;
        ItemContainer container = getCombinedInventory(inventory);
        if (container == null) {
            for (ShopItemModel item : items) {
                if (item == null) continue;
                String itemId = item.getItemId();
                int qty = item.getQuantity();
                if (itemId.isBlank() || qty <= 0) continue;
                overflow.add(new ItemStack(itemId, qty, 0, 0, null));
            }
            return overflow;
        }
        for (ShopItemModel item : items) {
            if (item == null) continue;
            String itemId = item.getItemId();
            int qty = item.getQuantity();
            if (itemId.isBlank() || qty <= 0) continue;
            ItemStack stack = new ItemStack(itemId, qty, 0, 0, null);
            ItemStack remainder = addStackWithOverflow(container, stack);
            if (remainder != null && !remainder.isEmpty()) {
                overflow.addAll(splitIntoMaxStacks(remainder));
            }
        }
        return overflow;
    }

    @Nullable
    public static ItemContainer getCombinedInventory(@Nonnull Inventory inventory) {
        List<ItemContainer> containers = new ArrayList<>(6);
        addContainer(containers, inventory.getArmor());
        addContainer(containers, inventory.getHotbar());
        addContainer(containers, inventory.getUtility());
        addContainer(containers, inventory.getStorage());
        addContainer(containers, inventory.getTools());
        addContainer(containers, inventory.getBackpack());
        if (containers.isEmpty()) return null;
        if (containers.size() == 1) return containers.get(0);
        return new CombinedItemContainer(containers.toArray(new ItemContainer[0]));
    }

    private static void addContainer(@Nonnull List<ItemContainer> containers, @Nullable ItemContainer container) {
        if (container != null) {
            containers.add(container);
        }
    }

    private static ItemStack cloneWithQuantity(@Nonnull ItemStack stack, int quantity) {
        try {
            java.lang.reflect.Method method = stack.getClass().getMethod("withQuantity", int.class);
            Object result = method.invoke(stack, quantity);
            if (result instanceof ItemStack itemStack) {
                return itemStack;
            }
        } catch (Exception ignored) {
        }
        return new ItemStack(
                stack.getItemId(),
                quantity,
                stack.getDurability(),
                stack.getMaxDurability(),
                stack.getMetadata()
        );
    }

    private static int getMaxStack(@Nonnull ItemStack stack) {
        if (stack.getMaxDurability() > 0) {
            return 1;
        }
        try {
            var item = stack.getItem();
            if (item != null && item.getMaxStack() > 0) {
                return item.getMaxStack();
            }
        } catch (Exception ignored) {
        }
        return Math.max(1, stack.getQuantity());
    }

    @Nonnull
    private static List<ItemStack> splitIntoMaxStacks(@Nonnull ItemStack stack) {
        List<ItemStack> out = new ArrayList<>();
        int remaining = Math.max(0, stack.getQuantity());
        int maxStack = getMaxStack(stack);
        while (remaining > 0) {
            int amount = Math.min(remaining, maxStack);
            out.add(cloneWithQuantity(stack, amount));
            remaining -= amount;
        }
        return out;
    }

    private static void setSlotEmpty(@Nonnull ItemContainer container, short slot) {
        try {
            container.setItemStackForSlot(slot, null);
        } catch (Exception ignored) {
            ItemStack empty = new ItemStack("", 0, 0, 0, null);
            container.setItemStackForSlot(slot, empty);
        }
    }

    private static boolean trySetSlot(@Nonnull ItemContainer container, short slot, @Nonnull ItemStack stack) {
        try {
            container.setItemStackForSlot(slot, stack);
            ItemStack after = container.getItemStack(slot);
            if (after == null || after.isEmpty()) return false;
            if (!after.getItemId().equals(stack.getItemId())) return false;
            if (after.getQuantity() != stack.getQuantity()) return false;
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }
}

