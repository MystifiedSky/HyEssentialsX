package xyz.thelegacyvoyage.hyessentialsx.commands.inventory;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.protocol.packets.interface_.Page;
import com.hypixel.hytale.server.core.entity.entities.player.windows.ContainerWindow;
import com.hypixel.hytale.server.core.entity.entities.player.windows.Window;
import com.hypixel.hytale.server.core.inventory.container.SimpleItemContainer;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;

import javax.annotation.Nonnull;
import java.util.concurrent.atomic.AtomicBoolean;

public final class TrashCommand extends AbstractPlayerCommand {

    private static final String PERMISSION_NODE = "hyessentialsx.trash";

    private record Batch(long expires,java.util.List<com.hypixel.hytale.server.core.inventory.ItemStack> items) {}
    private final java.util.Map<java.util.UUID,Batch> discarded=new java.util.concurrent.ConcurrentHashMap<>();

    public TrashCommand() {
        super("trash", "Open a disposable container");
        this.setPermissionGroups();
        setAllowsExtraArguments(true);
        xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.apply(this, PERMISSION_NODE);
        this.addAliases(new String[]{"disposal"});
    }

    {
        requireNoPermission();
    }

    @Override
    protected void execute(@Nonnull CommandContext context,
                           @Nonnull Store<EntityStore> store,
                           @Nonnull Ref<EntityStore> ref,
                           @Nonnull PlayerRef playerRef,
                           @Nonnull World world) {
        if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
            Messages.noPerm(context, "/trash");
            return;
        }

        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) {
            Messages.errKey(context, "trash.open_failed", java.util.Map.of());
            return;
        }

        discarded.values().removeIf(b->b.expires()<=System.currentTimeMillis());
        if (context.getInputString().strip().matches("(?i)\\S+\\s+undo")) {
            var batch=discarded.remove(playerRef.getUuid());
            if (batch==null) { Messages.errKey(context,"trash.none",java.util.Map.of()); return; }
            if (!xyz.thelegacyvoyage.hyessentialsx.util.InventoryUtil.addItemStacksAtomically(player.getInventory(),batch.items())) {
                discarded.putIfAbsent(playerRef.getUuid(),batch);
                Messages.errKey(context,"kit.inventory_full",java.util.Map.of()); return;
            }
            Messages.okKey(context,"trash.restored",java.util.Map.of()); return;
        }
        Messages.sendKey(context,"trash.hint",java.util.Map.of());
        SimpleItemContainer container = new SimpleItemContainer((short) 9);
        AtomicBoolean clearing = new AtomicBoolean(false);
        container.registerChangeEvent(event -> {
            if (clearing.get()) return;
            clearing.set(true);
            try {
                var batch=new java.util.ArrayList<com.hypixel.hytale.server.core.inventory.ItemStack>();
                for (short slot = 0; slot < container.getCapacity(); slot++) {
                    if (!com.hypixel.hytale.server.core.inventory.ItemStack.isEmpty(container.getItemStack(slot))) {
                        var item=container.getItemStack(slot);
                        var removed=container.removeItemStackFromSlot(slot);
                        if (removed!=null && removed.succeeded()) batch.add(item);
                    }
                }
                if (!batch.isEmpty()) discarded.put(playerRef.getUuid(),new Batch(System.currentTimeMillis()+30000,java.util.List.copyOf(batch)));
            } finally {
                clearing.set(false);
            }
        });

        ContainerWindow window = new ContainerWindow(container);
        window.registerCloseEvent(closeEvent -> container.clear());

        boolean opened = player.getPageManager().setPageWithWindows(ref, store, Page.Bench, true, new Window[]{window});
        if (!opened) {
            Messages.errKey(context, "trash.open_failed", java.util.Map.of());
        }
    }
}

