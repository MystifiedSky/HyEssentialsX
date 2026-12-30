package xyz.thelegacyvoyage.hyessentialsx.util;

import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.SimpleItemContainer;
import org.bson.BsonDocument;
import org.junit.jupiter.api.Test;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopItemModel;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class InventoryTransactionTest {
    // Avoid looking up an item in the live asset registry during unit tests.
    private static final class FixtureStack extends ItemStack {
        FixtureStack(int count) {
            itemId = "test_item";
            quantity = count;
            durability = 12;
            maxDurability = 40;
            metadata = BsonDocument.parse("{name:'kept'}");
        }

        @Override public ItemStack withQuantity(int count) {
            return count == 0 ? null : new FixtureStack(count);
        }

        @Override public com.hypixel.hytale.server.core.asset.type.item.config.Item getItem() {
            return new com.hypixel.hytale.server.core.asset.type.item.config.Item("test_item");
        }
    }

    @Test void duplicateRequirementsDoNotConsumeInsufficientStock() {
        var chest = new SimpleItemContainer((short) 1);
        chest.setItemStackForSlot((short) 0, new FixtureStack(7));
        var costs = List.of(new ShopItemModel("test_item", 5), new ShopItemModel("test_item", 5));
        assertFalse(InventoryTransaction.remove(chest, costs));
        assertEquals(7, chest.getItemStack((short) 0).getQuantity());
    }
    @Test void duplicateRequirementsConsumeTotalOnce() {
        for (int quantity : new int[] {10, 11}) {
            var chest = new SimpleItemContainer((short) 1);
            chest.setItemStackForSlot((short) 0, new FixtureStack(quantity));
            assertTrue(InventoryTransaction.remove(chest,
                    List.of(new ShopItemModel("test_item", 5), new ShopItemModel("test_item", 5))));
            var remaining = chest.getItemStack((short) 0);
            assertEquals(quantity - 10, remaining == null || remaining.isEmpty() ? 0 : remaining.getQuantity());
        }
    }
    @Test void rejectedCommitRestoresExactSlotState() {
        var chest = new SimpleItemContainer((short) 1);
        var original = new FixtureStack(7);
        chest.setItemStackForSlot((short) 0, original);
        assertFalse(InventoryTransaction.run(List.of(chest), () -> {
            assertTrue(InventoryTransaction.remove(chest, List.of(new ShopItemModel("test_item", 4))));
            return false;
        }));
        var restored = chest.getItemStack((short) 0);
        assertEquals(7, restored.getQuantity());
        assertEquals(original.getDurability(), restored.getDurability());
        assertEquals(original.getMaxDurability(), restored.getMaxDurability());
        assertEquals(original.getMetadata(), restored.getMetadata());
    }
    @Test void fullInventoryRejectsExchangeBeforeCharging() {
        var chest = new SimpleItemContainer((short) 1);
        var player = new SimpleItemContainer((short) 1);
        var original = new FixtureStack(1);
        chest.setItemStackForSlot((short) 0, original);
        player.setItemStackForSlot((short) 0, new FixtureStack(1));
        assertFalse(InventoryTransaction.exchange(player, chest, List.of(),
                List.of(new ShopItemModel("test_item", 1)), () -> fail("charged a blocked delivery")));
        assertEquals(1, player.getItemStack((short) 0).getQuantity());
        assertEquals(original.getMetadata(), chest.getItemStack((short) 0).getMetadata());
    }

    @Test void overflowingRequirementsAreRejectedBeforeMutation() {
        var chest = new SimpleItemContainer((short) 1);
        chest.setItemStackForSlot((short) 0, new FixtureStack(7));
        assertFalse(InventoryTransaction.remove(chest, List.of(new ShopItemModel("test_item", Integer.MAX_VALUE), new ShopItemModel("test_item", 1))));
        assertEquals(7, chest.getItemStack((short) 0).getQuantity());
    }
}
