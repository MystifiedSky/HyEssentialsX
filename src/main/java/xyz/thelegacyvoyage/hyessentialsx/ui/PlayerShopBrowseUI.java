package xyz.thelegacyvoyage.hyessentialsx.ui;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.inventory.Inventory;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import xyz.thelegacyvoyage.hyessentialsx.managers.EconomyManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.ShopAdminDraftCache;
import xyz.thelegacyvoyage.hyessentialsx.managers.ShopManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.StorageManager;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopItemModel;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopModel;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopTradeModel;
import xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;
import xyz.thelegacyvoyage.hyessentialsx.util.InventoryUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.Log;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;
import xyz.thelegacyvoyage.hyessentialsx.util.ShopContainerUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.ShopTradeQuantityUtil;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@SuppressWarnings("removal")
public final class PlayerShopBrowseUI extends InteractiveCustomUIPage<PlayerShopBrowseUI.UIEventData> {

    private static final String LAYOUT = "hyessentialsx/ShopBrowse.ui";
    private static final String ROW_LAYOUT = "hyessentialsx/ShopBrowseTradeItem.ui";
    private static final String ICON_LAYOUT = "hyessentialsx/ShopTradeItemIcon.ui";
    private static final int TRADES_PER_PAGE = 5;
    private static final String ADMIN_PERMISSION = "hyessentialsx.playershop.admin";

    private final PlayerRef playerRef;
    private final ShopManager shopManager;
    private final EconomyManager economy;
    private final ConfigManager config;
    private final StorageManager storage;
    private final ShopAdminDraftCache draftCache;
    @Nullable
    private final UiBackTarget backTarget;
    private ShopModel shop;
    private final TradeOffers offers=new TradeOffers();
    private int page;
    private String search = "";
    private String filter = "all";

    public PlayerShopBrowseUI(@Nonnull PlayerRef playerRef,
                              @Nonnull ShopManager shopManager,
                              @Nonnull EconomyManager economy,
                              @Nonnull ConfigManager config,
                              @Nonnull ShopModel shop,
                              @Nonnull StorageManager storage,
                              @Nonnull ShopAdminDraftCache draftCache) {
        this(playerRef, shopManager, economy, config, shop, storage, draftCache, null);
    }

    public PlayerShopBrowseUI(@Nonnull PlayerRef playerRef,
                              @Nonnull ShopManager shopManager,
                              @Nonnull EconomyManager economy,
                              @Nonnull ConfigManager config,
                              @Nonnull ShopModel shop,
                              @Nonnull StorageManager storage,
                              @Nonnull ShopAdminDraftCache draftCache,
                              @Nullable UiBackTarget backTarget) {
        super(playerRef, CustomPageLifetime.CanDismiss, UIEventData.CODEC);
        this.playerRef = playerRef;
        this.shopManager = shopManager;
        this.economy = economy;
        this.config = config;
        this.shop = shop;
        this.storage = storage;
        this.draftCache = draftCache;
        this.backTarget = backTarget;
    }

    @Override
    public void build(@Nonnull Ref<EntityStore> ref,
                      @Nonnull UICommandBuilder cmd,
                      @Nonnull UIEventBuilder evt,
                      @Nonnull Store<EntityStore> store) {
        cmd.append(LAYOUT);
        rebuild(ref, store, cmd, evt);
    }

    @Override
    public void handleDataEvent(@Nonnull Ref<EntityStore> ref,
                                @Nonnull Store<EntityStore> store,
                                @Nonnull UIEventData data) {
        if (data.action == null) return;
        switch (data.action) {
            case "prev" -> {
                if (page > 0) {
                    page--;
                    refresh(ref, store);
                }
            }
            case "next" -> {
                int totalPages = getTotalPages(filteredTradeViews().size());
                if (page < totalPages - 1) {
                    page++;
                    refresh(ref, store);
                }
            }
            case "search" -> {
                search = safe(data.search);
                page = 0;
                refresh(ref, store);
            }
            case "clear-search" -> {
                search = "";
                page = 0;
                refresh(ref, store);
            }
            case "filter" -> {
                filter = switch (safe(data.filter).toLowerCase(Locale.ROOT)) {
                    case "buy" -> "buy";
                    case "sell" -> "sell";
                    default -> "all";
                };
                page = 0;
                refresh(ref, store);
            }
            case "buy" -> {
                if (data.tradeIndex != null) {
                    if (!ref.isValid() || ref.getStore()!=store || playerRef.getReference()!=ref) return;
                    int idx=offers.consume(shop,data.tradeIndex);
                    if (idx<0) { refresh(ref,store); return; }
                    if (idx >= 0) {
                        int quantity = parseQuantity(data.quantity);
                        if (quantity < 0) {
                            refresh(ref,store);
                            sendInvalidQuantity();
                            return;
                        }
                        executeTrade(ref,store,idx,quantity,data.tradeIndex);
                        refresh(ref, store);
                    }
                }
            }
            case "edit" -> openEditor(ref, store);
            case "back" -> openBack(ref, store);
            default -> {
            }
        }
    }

    private void refresh(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store) {
        UICommandBuilder cmd = new UICommandBuilder();
        UIEventBuilder evt = new UIEventBuilder();
        rebuild(ref, store, cmd, evt);
        sendUpdate(cmd, evt, false);
    }

    private void rebuild(@Nonnull Ref<EntityStore> ref,
                         @Nonnull Store<EntityStore> store,
                         @Nonnull UICommandBuilder cmd,
                         @Nonnull UIEventBuilder evt) {
        reloadShop();
        offers.reset();
        cmd.set("#ShopTitle.Text", shop.getDisplayName());
        cmd.set("#WalletBalance.Text", economy.isEnabled() ? economy.formatAmount(economy.getBalance(playerRef.getUuid())) : "Disabled");
        cmd.set("#ShopSearchInput.Value", search);
        cmd.set("#FilterAllButton.Disabled", filter.equals("all"));
        cmd.set("#FilterBuyButton.Disabled", filter.equals("buy"));
        cmd.set("#FilterSellButton.Disabled", filter.equals("sell"));
        cmd.set("#BackToParentButton.Visible", backTarget != null);
        cmd.set("#LinkedWarpLabel.Visible", !shop.getPlayerWarpName().isBlank());
        cmd.set("#LinkedWarpLabel.Text", shop.getPlayerWarpName().isBlank()
                ? ""
                : "Destination: /pwarp " + shop.getPlayerWarpName());
        updateFundsLabel(cmd);
        buildTradeList(ref, store, cmd, evt);

        evt.addEventBinding(CustomUIEventBindingType.ValueChanged, "#ShopSearchInput",
                EventData.of("Action", "search").append("@Search", "#ShopSearchInput.Value"), false);
        evt.addEventBinding(CustomUIEventBindingType.Activating, "#ClearShopSearchButton",
                EventData.of("Action", "clear-search"), false);
        evt.addEventBinding(CustomUIEventBindingType.Activating, "#FilterAllButton",
                EventData.of("Action", "filter").append("Filter", "all"), false);
        evt.addEventBinding(CustomUIEventBindingType.Activating, "#FilterBuyButton",
                EventData.of("Action", "filter").append("Filter", "buy"), false);
        evt.addEventBinding(CustomUIEventBindingType.Activating, "#FilterSellButton",
                EventData.of("Action", "filter").append("Filter", "sell"), false);
        evt.addEventBinding(CustomUIEventBindingType.Activating, "#PrevPage",
                EventData.of("Action", "prev"), false);
        evt.addEventBinding(CustomUIEventBindingType.Activating, "#NextPage",
                EventData.of("Action", "next"), false);
        evt.addEventBinding(CustomUIEventBindingType.Activating, "#EditShopButton",
                EventData.of("Action", "edit"), false);
        evt.addEventBinding(CustomUIEventBindingType.Activating, "#BackToParentButton",
                EventData.of("Action", "back"), false);

        cmd.set("#EditShopButton.Visible", canEdit(store, ref));
    }

    private void openEditor(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store) {
        if (!canEdit(store, ref)) {
            Messages.sendPrefixedKey(playerRef, "shop.use.no_permission", java.util.Map.of());
            return;
        }
        ShopAdminDraftCache.Draft draft = new ShopAdminDraftCache.Draft();
        draft.shopName = shop.getName();
        draft.tab = "TRADES";
        draftCache.save(playerRef.getUuid(), draft);
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) {
            Messages.sendPrefixedKey(playerRef, "shop.admin.ui_failed", java.util.Map.of());
            return;
        }
        ShopAdminUI ui = new ShopAdminUI(playerRef, shopManager, economy, shop, draftCache, storage, config);
        ui.open(player, ref, store);
    }

    private boolean canEdit(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref) {
        if (hasPermission(store, ref, ADMIN_PERMISSION)) {
            return true;
        }
        if (isOwner()) {
            return true;
        }
        String uuid = playerRef.getUuid().toString();
        String username = playerRef.getUsername();
        for (String editor : shop.getEditors()) {
            if (editor == null) continue;
            if (editor.equalsIgnoreCase(uuid)) return true;
            if (username != null && editor.equalsIgnoreCase(username)) return true;
        }
        return false;
    }

    private boolean isOwner() {
        String owner = shop.getOwnerUuid();
        return !owner.isBlank() && owner.equalsIgnoreCase(playerRef.getUuid().toString());
    }

    private boolean hasPermission(@Nonnull Store<EntityStore> store,
                                  @Nonnull Ref<EntityStore> ref,
                                  @Nonnull String permission) {
        Boolean componentHas = null;
        try {
            Player player = store.getComponent(ref, Player.getComponentType());
            if (player != null) {
                componentHas = CommandPermissionUtil.hasPermission(player, permission);
            }
        } catch (Exception ignored) {
        }
        boolean moduleHas = CommandPermissionUtil.hasPermission(playerRef, permission);
        if (!CommandPermissionUtil.isPermissionsSystemEnabled()) {
            return moduleHas;
        }
        if (com.hypixel.hytale.server.core.permissions.PermissionsModule.get().getFirstPermissionProvider() == null) {
            return componentHas != null ? componentHas : moduleHas;
        }
        if (componentHas == null) {
            return moduleHas;
        }
        return moduleHas || componentHas;
    }

    private void buildTradeList(@Nonnull Ref<EntityStore> ref,
                                @Nonnull Store<EntityStore> store,
                                @Nonnull UICommandBuilder cmd,
                                @Nonnull UIEventBuilder evt) {
        List<TradeView> trades = filteredTradeViews();
        int totalPages = getTotalPages(trades.size());
        if (page >= totalPages) page = totalPages - 1;
        int start = page * TRADES_PER_PAGE;
        int end = Math.min(trades.size(), start + TRADES_PER_PAGE);

        cmd.clear("#TradeCards");
        cmd.set("#NoTradesLabel.Visible", trades.isEmpty());
        cmd.set("#PageInfo.Text", "Page " + (page + 1) + "/" + totalPages);
        cmd.set("#PrevPage.Disabled", page <= 0);
        cmd.set("#NextPage.Disabled", page >= totalPages - 1);

        Player player = store.getComponent(ref, Player.getComponentType());
        Inventory inventory = player != null ? player.getInventory() : null;
        List<ItemContainer> containers = resolveContainers(store);
        boolean hasStorage = !containers.isEmpty();

        for (int idx = start; idx < end; idx++) {
            TradeView view = trades.get(idx);
            ShopTradeModel trade = view.trade();
            String cardSelector = "#TradeCards[" + (idx - start) + "]";
            cmd.append("#TradeCards", ROW_LAYOUT);

            buildCostSection(cmd, cardSelector, trade, inventory, 1);
            buildRewardSection(cmd, cardSelector, trade, containers, 1);

            boolean needsRewardItems = requiresRewardItems(trade);
            boolean needsCostStorage = requiresCostStorage(trade);
            boolean rewardStockOk = !needsRewardItems || (hasStorage && ShopContainerUtil.hasItems(containers, trade.getRewardItems()));
            boolean storageOk = !needsCostStorage || (hasStorage && ShopContainerUtil.canAddItems(containers, trade.getCostItems()));
            boolean ownerFundsOk = !isMoneySell(trade) || hasOwnerFunds(trade.getMoneyCost());

            boolean canTrade = shop.isOpen()
                    && trade.isEnabled()
                    && canAfford(trade, inventory)
                    && rewardStockOk
                    && storageOk
                    && ownerFundsOk;

            String statusText;
            String statusColor;
            if (!shop.isOpen()) {
                statusText = "Closed";
                statusColor = "#888888";
                canTrade = false;
            } else if (trade.isMoneyTrade() && !economy.isEnabled()) {
                statusText = "Economy disabled";
                statusColor = "#888888";
                canTrade = false;
            } else if ((needsRewardItems || needsCostStorage) && !hasStorage) {
                statusText = "No storage";
                statusColor = "#888888";
                canTrade = false;
            } else if (!ownerFundsOk) {
                statusText = "Out of funds";
                statusColor = "#888888";
                canTrade = false;
            } else if (!rewardStockOk) {
                statusText = "Out of stock";
                statusColor = "#888888";
                canTrade = false;
            } else if (!storageOk) {
                statusText = "Storage full";
                statusColor = "#888888";
                canTrade = false;
            } else if (!canAfford(trade, inventory)) {
                statusText = (trade.isMoneyTrade() && !trade.isSellTrade()) ? "Need funds" : "Need items";
                statusColor = "#ffaa66";
            } else {
                statusText = "Ready";
                statusColor = "#66ff66";
            }

            cmd.set(cardSelector + " #StatusLabel.Text", statusText);
            cmd.set(cardSelector + " #StatusLabel.Style.TextColor", statusColor);
            cmd.set(cardSelector + " #TradeButton.Disabled", !canTrade);
            cmd.set(cardSelector + " #TradeOneButton.Disabled", !canTrade);
            cmd.set(cardSelector + " #TradeTenButton.Disabled", !canTrade);
            cmd.set(cardSelector + " #TradeHundredButton.Disabled", !canTrade);

            evt.addEventBinding(
                    CustomUIEventBindingType.Activating,
                    cardSelector + " #TradeButton",
                    new EventData()
                            .append("Action", "buy")
                            .append("Trade", offers.issue(shop,view.index()))
                            .append("Quantity", "1"),
                    false
            );
            bindQuickTrade(evt, cardSelector, view.index(), "TradeOneButton", 1);
            bindQuickTrade(evt, cardSelector, view.index(), "TradeTenButton", 10);
            bindQuickTrade(evt, cardSelector, view.index(), "TradeHundredButton", 100);
        }
    }

    private void openBack(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store) {
        if (backTarget == null) {
            close();
            return;
        }
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) {
            close();
            return;
        }
        backTarget.open(player, ref, store);
    }

    @Nonnull
    private List<TradeView> filteredTradeViews() {
        String needle = search.trim().toLowerCase(Locale.ROOT);
        List<TradeView> out = new ArrayList<>();
        List<ShopTradeModel> trades = shop.getTrades();
        for (int i = 0; i < trades.size(); i++) {
            ShopTradeModel trade = trades.get(i);
            if (!matchesFilter(trade)) continue;
            if (!needle.isBlank() && !tradeSearchText(trade).contains(needle)) continue;
            out.add(new TradeView(i, trade));
        }
        return out;
    }

    private boolean matchesFilter(@Nonnull ShopTradeModel trade) {
        if (filter.equals("buy")) return !trade.isSellTrade();
        if (filter.equals("sell")) return trade.isSellTrade();
        return true;
    }

    @Nonnull
    private String tradeSearchText(@Nonnull ShopTradeModel trade) {
        StringBuilder sb = new StringBuilder();
        appendItems(sb, trade.getCostItems());
        appendItems(sb, trade.getRewardItems());
        sb.append(' ').append(trade.isSellTrade() ? "sell" : "buy");
        sb.append(' ').append(trade.isMoneyTrade() ? "money" : "items");
        return sb.toString().toLowerCase(Locale.ROOT);
    }

    private void appendItems(@Nonnull StringBuilder sb, @Nonnull List<ShopItemModel> items) {
        for (ShopItemModel item : items) {
            if (item != null && item.getItemId() != null) {
                sb.append(' ').append(item.getItemId());
            }
        }
    }

    private void buildCostSection(@Nonnull UICommandBuilder cmd,
                                  @Nonnull String cardSelector,
                                  @Nonnull ShopTradeModel trade,
                                  Inventory inventory,
                                  int quantity) {
        ShopTradeModel scaled = ShopTradeQuantityUtil.scaleTrade(trade, quantity);
        cmd.clear(cardSelector + " #PayItems");
        if (scaled.isMoneyTrade() && !scaled.isSellTrade()) {
            String text = "Price: " + economy.formatAmount(scaled.getMoneyCost());
            cmd.appendInline(cardSelector + " #PayItems",
                    "Label { Anchor: (Height: 24); Style: (FontSize: 14, TextColor: #ffffff); Text: \"" + text + "\"; }");
            return;
        }

        List<ShopItemModel> items = scaled.getCostItems();
        if (items.isEmpty()) {
            cmd.appendInline(cardSelector + " #PayItems",
                    "Label { Anchor: (Height: 24); Style: (FontSize: 14, TextColor: #888888); Text: \"No cost\"; }");
            return;
        }

        String rowSelector = cardSelector + " #PayItems[0]";
        cmd.appendInline(cardSelector + " #PayItems", "Group { LayoutMode: Left; Anchor: (Height: 75); }");

        for (int i = 0; i < items.size(); i++) {
            ShopItemModel item = items.get(i);
            String itemSelector = rowSelector + "[" + i + "]";
            cmd.append(rowSelector, ICON_LAYOUT);
            cmd.set(itemSelector + " #ItemIcon.ItemId", item.getItemId());
            cmd.set(itemSelector + " #Quantity.Text", "x" + item.getQuantity());
            int have = inventory == null ? 0 : InventoryUtil.countItem(inventory, item.getItemId());
            String infoText = "Have: " + have;
            String color = have >= item.getQuantity() ? "#88ff88" : "#ff6666";
            cmd.set(itemSelector + " #InfoLabel.Text", infoText);
            cmd.set(itemSelector + " #InfoLabel.Style.TextColor", color);
        }
    }

    private void buildRewardSection(@Nonnull UICommandBuilder cmd,
                                    @Nonnull String cardSelector,
                                    @Nonnull ShopTradeModel trade,
                                    @Nonnull List<ItemContainer> containers,
                                    int quantity) {
        ShopTradeModel scaled = ShopTradeQuantityUtil.scaleTrade(trade, quantity);
        cmd.clear(cardSelector + " #GetItems");
        if (scaled.isMoneyTrade() && scaled.isSellTrade()) {
            String text = "You receive: " + economy.formatAmount(scaled.getMoneyCost());
            cmd.appendInline(cardSelector + " #GetItems",
                    "Label { Anchor: (Height: 24); Style: (FontSize: 14, TextColor: #ffffff); Text: \"" + text + "\"; }");
            return;
        }
        List<ShopItemModel> rewards = scaled.getRewardItems();
        if (rewards.isEmpty()) {
            cmd.appendInline(cardSelector + " #GetItems",
                    "Label { Anchor: (Height: 24); Style: (FontSize: 14, TextColor: #888888); Text: \"No rewards\"; }");
            return;
        }
        String rowSelector = cardSelector + " #GetItems[0]";
        cmd.appendInline(cardSelector + " #GetItems", "Group { LayoutMode: Left; Anchor: (Height: 75); }");
        for (int i = 0; i < rewards.size(); i++) {
            ShopItemModel item = rewards.get(i);
            String itemSelector = rowSelector + "[" + i + "]";
            cmd.append(rowSelector, ICON_LAYOUT);
            cmd.set(itemSelector + " #ItemIcon.ItemId", item.getItemId());
            cmd.set(itemSelector + " #Quantity.Text", "x" + item.getQuantity());
            int stock = ShopContainerUtil.countItem(containers, item.getItemId());
            cmd.set(itemSelector + " #InfoLabel.Text", "Stock: " + stock);
            cmd.set(itemSelector + " #InfoLabel.Style.TextColor", "#66ffff");
        }
    }

    private boolean canAfford(@Nonnull ShopTradeModel trade, Inventory inventory) {
        if (!trade.isEnabled()) return false;
        if (trade.isMoneyTrade() && !trade.isSellTrade()) {
            if (!economy.isEnabled()) return false;
            return economy.getBalance(playerRef.getUuid()) >= trade.getMoneyCost();
        }
        if (inventory == null) return false;
        return InventoryUtil.hasItems(inventory, trade.getCostItems());
    }

    private void bindQuickTrade(@Nonnull UIEventBuilder evt,
                                @Nonnull String cardSelector,
                                int tradeIndex,
                                @Nonnull String buttonId,
                                int quantity) {
        evt.addEventBinding(
                CustomUIEventBindingType.Activating,
                cardSelector + " #" + buttonId,
                new EventData()
                        .append("Action", "buy")
                        .append("Trade", offers.issue(shop,tradeIndex))
                        .append("Quantity", String.valueOf(Math.min(quantity, getMaxTradeQuantity()))),
                false
        );
    }

    private void executeTrade(@Nonnull Ref<EntityStore> ref,
                              @Nonnull Store<EntityStore> store,
                              int tradeIndex,
                              int quantity,String operation) {
        String use=shop.getUsePermission();
        if (!shop.isPlayerShop() || !config.isPlayerShopsEnabled() || shopManager.getShop(shop.getName())!=shop ||
                !use.isBlank() && !CommandPermissionUtil.hasPermission(playerRef,use) &&
                !(use.equals(ShopManager.DEFAULT_PLAYER_USE_PERMISSION) && CommandPermissionUtil.hasPermission(playerRef,"hyessentialsx.playershop"))) {
            Messages.sendPrefixedKey(playerRef,"shop.trade.closed",java.util.Map.of());
            return;
        }
        if (tradeIndex < 0 || tradeIndex >= shop.getTrades().size()) return;
        ShopTradeModel trade = ShopTradeQuantityUtil.scaleTrade(shop.getTrades().get(tradeIndex), quantity);
        debugLog(() -> "Trade start player=" + String.valueOf(playerRef.getUsername())
                + " uuid=" + playerRef.getUuid()
                + " shop=" + shop.getName()
                + " tradeIndex=" + tradeIndex
                + " quantity=" + quantity
                + " tradeId=" + trade.getId());
        debugLog(() -> "Trade details moneyTrade=" + trade.isMoneyTrade()
                + " sellTrade=" + trade.isSellTrade()
                + " moneyCost=" + trade.getMoneyCost()
                + " costItems=" + formatItems(trade.getCostItems())
                + " rewardItems=" + formatItems(trade.getRewardItems()));
        if (!shop.isOpen()) {
            debugLog("Trade blocked: shop closed.");
            Messages.sendPrefixedKey(playerRef, "shop.trade.closed", java.util.Map.of());
            return;
        }
        if (!trade.isEnabled()) {
            debugLog("Trade blocked: trade disabled.");
            Messages.sendPrefixedKey(playerRef, "shop.trade.disabled", java.util.Map.of());
            return;
        }

        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) {
            debugLog("Trade failed: missing player component.");
            Messages.sendPrefixedKey(playerRef, "shop.trade.inventory_failed", java.util.Map.of());
            return;
        }
        Inventory inventory = player.getInventory();
        if (inventory == null) {
            debugLog("Trade failed: missing inventory.");
            Messages.sendPrefixedKey(playerRef, "shop.trade.inventory_failed", java.util.Map.of());
            return;
        }

        World world = resolveWorld(store);
        if (world == null) {
            debugLog("Trade failed: missing world.");
            Messages.sendPrefixedKey(playerRef, "shop.trade.world_failed", java.util.Map.of());
            return;
        }
        List<ItemContainer> containers = ShopContainerUtil.resolveContainers(
                world,
                shop,
                config.getPlayerShopChestLinkRadius()
        );
        boolean needsStorage = requiresRewardItems(trade) || requiresCostStorage(trade);
        debugLog(() -> "Storage resolved world=" + world.getName()
                + " containers=" + containers.size()
                + " needsStorage=" + needsStorage
                + " storageRewards=" + containerCountSummary(containers, trade.getRewardItems())
                + " storageCosts=" + containerCountSummary(containers, trade.getCostItems()));
        if (needsStorage && containers.isEmpty()) {
            debugLog("Trade blocked: no storage linked.");
            Messages.sendPrefixedKey(playerRef, "shop.trade.no_storage", java.util.Map.of());
            return;
        }

        if (!storage.isShopStorageAvailable()) {
            Messages.sendPrefixedKey(playerRef, "shop.trade.closed", java.util.Map.of());
            return;
        }
        UUID owner = resolveOwnerUuid();
        if (trade.isMoneyTrade() && (!economy.isEnabled() || owner == null
                || !economy.isAvailable(owner) || !economy.isAvailable(playerRef.getUuid()))) {
            Messages.sendPrefixedKey(playerRef, "shop.trade.payment_failed", java.util.Map.of());
            return;
        }
        boolean sold = trade.isMoneyTrade() && trade.isSellTrade();
        if (trade.isMoneyTrade()) {
            UUID payer = sold ? owner : playerRef.getUuid();
            UUID recipient = sold ? playerRef.getUuid() : owner;
            if (economy.getBalance(payer) < trade.getMoneyCost()) {
                Messages.sendPrefixedKey(playerRef, sold ? "shop.trade.out_of_funds" : "shop.trade.insufficient_funds",
                        java.util.Map.of());
                return;
            }
            if (payer.equals(recipient) || !economy.canCredit(recipient, trade.getMoneyCost())) {
                Messages.sendPrefixedKey(playerRef, "shop.trade.payment_failed", java.util.Map.of());
                return;
            }
        }
        if ((!trade.isMoneyTrade() || sold) && !InventoryUtil.hasItems(inventory, trade.getCostItems())) {
            Messages.sendPrefixedKey(playerRef, "shop.trade.missing_items", java.util.Map.of());
            return;
        }
        if (!sold && !ShopContainerUtil.hasItems(containers, trade.getRewardItems())) {
            Messages.sendPrefixedKey(playerRef, "shop.trade.out_of_stock", java.util.Map.of());
            return;
        }
        boolean success = xyz.thelegacyvoyage.hyessentialsx.util.InventoryTransaction.exchange(
                InventoryUtil.getCombinedInventory(inventory), ShopContainerUtil.combine(containers),
                trade.isMoneyTrade() && !sold ? List.of() : trade.getCostItems(),
                sold ? List.of() : trade.getRewardItems(),
                () -> !trade.isMoneyTrade() || (sold
                        ? economy.linkedTrade(owner,playerRef.getUuid(),trade.getMoneyCost(),operation)
                        : economy.linkedTrade(playerRef.getUuid(),owner,trade.getMoneyCost(),operation)));
        if (!success) {
            Messages.sendPrefixedKey(playerRef, "shop.trade.inventory_full_canceled", java.util.Map.of());
            return;
        }
        Messages.sendPrefixed(playerRef, formatTradeMessage(trade));
        shopManager.stockAlert(shop,containers,false);
    }

    private void debugLog(@Nonnull String message) {
        if (!config.isDebugMode()) return;
        Log.info("[PlayerShopTrade] " + message);
    }

    private void debugLog(@Nonnull java.util.function.Supplier<String> supplier) {
        if (!config.isDebugMode()) return;
        Log.info("[PlayerShopTrade] " + supplier.get());
    }

    @Nonnull
    private String inventoryCountSummary(@Nonnull Inventory inventory, @Nonnull List<ShopItemModel> items) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (ShopItemModel item : items) {
            if (item == null) continue;
            String id = item.getItemId();
            if (id == null || id.isBlank()) continue;
            if (!counts.containsKey(id)) {
                counts.put(id, InventoryUtil.countItem(inventory, id));
            }
        }
        return formatCountSummary(counts);
    }

    @Nonnull
    private String containerCountSummary(@Nonnull List<ItemContainer> containers, @Nonnull List<ShopItemModel> items) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (ShopItemModel item : items) {
            if (item == null) continue;
            String id = item.getItemId();
            if (id == null || id.isBlank()) continue;
            if (!counts.containsKey(id)) {
                counts.put(id, ShopContainerUtil.countItem(containers, id));
            }
        }
        return formatCountSummary(counts);
    }

    @Nonnull
    private String formatCountSummary(@Nonnull Map<String, Integer> counts) {
        if (counts.isEmpty()) return "none";
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (out.length() > 0) out.append(", ");
            out.append(entry.getKey()).append("=").append(entry.getValue());
        }
        return out.toString();
    }

    @Nonnull
    private String stackSummary(@Nonnull List<com.hypixel.hytale.server.core.inventory.ItemStack> stacks) {
        if (stacks.isEmpty()) return "none";
        StringBuilder out = new StringBuilder();
        for (com.hypixel.hytale.server.core.inventory.ItemStack stack : stacks) {
            if (stack == null || stack.isEmpty()) continue;
            if (out.length() > 0) out.append(", ");
            String id = stack.getItemId();
            if (id == null || id.isBlank()) {
                id = "unknown";
            }
            out.append(id).append("=").append(stack.getQuantity());
        }
        return out.length() == 0 ? "none" : out.toString();
    }

    private boolean hasOwnerFunds(long amount) {
        UUID owner = resolveOwnerUuid();
        if (owner == null) return false;
        return economy.getBalance(owner) >= amount;
    }

    @Nullable
    private UUID resolveOwnerUuid() {
        String raw = shop.getOwnerUuid();
        if (raw.isBlank()) return null;
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private int parseQuantity(String raw) {
        return ShopTradeQuantityUtil.parseQuantity(raw, getMaxTradeQuantity());
    }

    private int getMaxTradeQuantity() {
        return ShopTradeQuantityUtil.normalizeMaxQuantity(config.getPlayerShopMaxTradeQuantity());
    }

    private void sendInvalidQuantity() {
        Messages.sendPrefixedKey(playerRef, "shop.trade.invalid_quantity",
                java.util.Map.of("max", String.valueOf(getMaxTradeQuantity())));
    }

    private String formatTradeMessage(@Nonnull ShopTradeModel trade) {
        String paid;
        String received;
        if (trade.isMoneyTrade()) {
            if (trade.isSellTrade()) {
                paid = formatItems(trade.getCostItems());
                received = economy.formatAmount(trade.getMoneyCost());
            } else {
                paid = economy.formatAmount(trade.getMoneyCost());
                received = formatItems(trade.getRewardItems());
            }
        } else {
            paid = formatItems(trade.getCostItems());
            received = formatItems(trade.getRewardItems());
        }
        if (paid.isBlank()) paid = "nothing";
        if (received.isBlank()) received = "nothing";
        return Messages.tr(playerRef, "shop.trade.completed",
                java.util.Map.of("paid", paid, "received", received));
    }

    private String formatItems(@Nonnull List<ShopItemModel> items) {
        if (items.isEmpty()) return "";
        List<String> parts = new ArrayList<>();
        for (ShopItemModel item : items) {
            if (item == null) continue;
            String id = item.getItemId();
            int qty = item.getQuantity();
            if (id == null || id.isBlank() || qty <= 0) continue;
            parts.add("x" + qty + " " + id);
        }
        return String.join(", ", parts);
    }

    private int getTotalPages(int trades) {
        return Math.max(1, (int) Math.ceil(trades / (double) TRADES_PER_PAGE));
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private void updateFundsLabel(@Nonnull UICommandBuilder cmd) {
        if (!economy.isEnabled()) {
            cmd.set("#ShopFunds.Visible", false);
            return;
        }
        UUID owner = resolveOwnerUuid();
        long funds = owner != null ? economy.getBalance(owner) : 0L;
        String text = "Funds: " + economy.formatAmount(funds);
        cmd.set("#ShopFunds.Text", text);
        cmd.set("#ShopFunds.Visible", true);
    }

    private boolean requiresRewardItems(@Nonnull ShopTradeModel trade) {
        return !(trade.isMoneyTrade() && trade.isSellTrade());
    }

    private boolean requiresCostStorage(@Nonnull ShopTradeModel trade) {
        if (trade.getCostItems().isEmpty()) return false;
        return trade.isSellTrade() || !trade.isMoneyTrade();
    }

    private boolean isMoneySell(@Nonnull ShopTradeModel trade) {
        return trade.isMoneyTrade() && trade.isSellTrade();
    }

    @Nonnull
    private List<ItemContainer> resolveContainers(@Nonnull Store<EntityStore> store) {
        World world = resolveWorld(store);
        if (world == null) return List.of();
        return ShopContainerUtil.resolveContainers(world, shop, config.getPlayerShopChestLinkRadius());
    }

    @Nullable
    private World resolveWorld(@Nonnull Store<EntityStore> store) {
        Object external = store.getExternalData();
        if (external instanceof EntityStore entityStore) {
            return entityStore.getWorld();
        }
        return null;
    }

    private void reloadShop() {
        ShopModel latest = shopManager.getShop(shop.getName());
        if (latest != null) {
            shop = latest;
        }
    }

    public void open(@Nonnull Player player, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store) {
        player.getPageManager().openCustomPage(ref, store, this);
    }

    public static class UIEventData {
        public static final BuilderCodec<UIEventData> CODEC = BuilderCodec.builder(UIEventData.class, UIEventData::new)
                .append(new KeyedCodec<>("Action", Codec.STRING), (e, v) -> e.action = v, e -> e.action).add()
                .append(new KeyedCodec<>("Trade", Codec.STRING), (e, v) -> e.tradeIndex = v, e -> e.tradeIndex).add()
                .append(new KeyedCodec<>("Quantity", Codec.STRING), (e, v) -> e.quantity = v, e -> e.quantity).add()
                .append(new KeyedCodec<>("@Search", Codec.STRING), (e, v) -> e.search = v, e -> e.search).add()
                .append(new KeyedCodec<>("Filter", Codec.STRING), (e, v) -> e.filter = v, e -> e.filter).add()
                .build();

        private String action;
        private String tradeIndex;
        private String quantity;
        private String search;
        private String filter;
    }

    private record TradeView(int index, ShopTradeModel trade) {
    }
}

