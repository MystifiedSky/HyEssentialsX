package xyz.thelegacyvoyage.hyessentialsx.managers;

import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import xyz.thelegacyvoyage.hyessentialsx.models.AuctionHouseDataModel;
import xyz.thelegacyvoyage.hyessentialsx.models.AuctionListingModel;
import xyz.thelegacyvoyage.hyessentialsx.models.AuctionNpcModel;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopModel;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopNpcModel;
import xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public final class AuctionHouseManager {

    public static final String LISTING_LIMIT_PERMISSION_PREFIX = "hyessentialsx.auctionhouse.listings.";
    public static final String DURATION_PERMISSION_PREFIX = "hyessentialsx.auctionhouse.duration.";
    public static final String AUCTION_SHOP_NAME = "__auctionhouse";
    private static final int MAX_LISTING_PERMISSION_SCAN = 1000;
    private static final int MAX_DURATION_PERMISSION_HOURS_SCAN = 24 * 365;

    private final StorageManager storage;
    private final ConfigManager config;
    private AuctionHouseDataModel data = new AuctionHouseDataModel();

    public AuctionHouseManager(@Nonnull StorageManager storage, @Nonnull ConfigManager config) {
        this.storage = storage;
        this.config = config;
        load();
    }

    public synchronized void load() {
        data = storage.getAuctionHouseData();
        for (var listing:data.getListings()) {
            if (!storage.isAuctionStorageAvailable()) return;
            if (listing==null || !"settling".equals(listing.getStatus())) continue;
            try {
                UUID buyer=UUID.fromString(listing.getBuyerUuid());
                var account=storage.getPlayerData(buyer);
                if (storage.isPlayerDataAvailable(buyer)) finish(listing,account.purchases().containsKey(listing.getId()));
            } catch (IllegalArgumentException malformed) {
                xyz.thelegacyvoyage.hyessentialsx.util.Log.warn("Invalid buyer on pending listing "+listing.getId());
            }
        }
        if (storage.isAuctionStorageAvailable()) expireListings(System.currentTimeMillis());
    }

    public synchronized void save() {
        storage.saveAuctionHouseData(data);
    }

    public boolean isEnabled() {
        return config.isAuctionHouseEnabled() && storage.isAuctionStorageAvailable();
    }

    @Nonnull
    public synchronized List<AuctionListingModel> listActive() {
        long now = System.currentTimeMillis();
        expireListings(now);
        List<AuctionListingModel> out = new ArrayList<>();
        for (AuctionListingModel listing : data.getListings()) {
            if (listing != null && listing.isActive(now)) {
                out.add(listing);
            }
        }
        out.sort(Comparator.comparingLong(AuctionListingModel::getCreatedAt).reversed());
        return out;
    }

    @Nonnull
    public synchronized List<AuctionListingModel> listOwn(@Nonnull UUID sellerUuid) {
        long now = System.currentTimeMillis();
        expireListings(now);
        String uuid = sellerUuid.toString();
        List<AuctionListingModel> out = new ArrayList<>();
        for (AuctionListingModel listing : data.getListings()) {
            if (listing == null) continue;
            if (uuid.equalsIgnoreCase(listing.getSellerUuid())) {
                out.add(listing);
            }
        }
        out.sort(Comparator.comparingLong(AuctionListingModel::getCreatedAt).reversed());
        return out;
    }

    public synchronized int countActiveListings(@Nonnull UUID sellerUuid) {
        String uuid = sellerUuid.toString();
        int count = 0;
        long now = System.currentTimeMillis();
        expireListings(now);
        for (AuctionListingModel listing : data.getListings()) {
            if (listing != null && listing.isActive(now) && uuid.equalsIgnoreCase(listing.getSellerUuid())) {
                count++;
            }
        }
        return count;
    }

    @Nullable
    public synchronized AuctionListingModel getListing(@Nonnull String id) {
        for (AuctionListingModel listing : data.getListings()) {
            if (listing != null && listing.getId().equalsIgnoreCase(id)) {
                return listing;
            }
        }
        return null;
    }

    @Nonnull
    private final java.util.Map<UUID,Long> alerts=new java.util.concurrent.ConcurrentHashMap<>();
    public synchronized java.util.List<AuctionListingModel> recentSales(String query) {
        return data.getListings().stream().filter(l -> l!=null && "sold".equals(l.getStatus()) &&
                l.getItemId().toLowerCase(java.util.Locale.ROOT).contains(query.toLowerCase(java.util.Locale.ROOT)))
            .sorted(java.util.Comparator.comparingLong(AuctionListingModel::getSoldAt).reversed()).limit(10).toList();
    }

    public void watch(PlayerRef p,String item,long price) {
        var d=storage.getPlayerData(p.getUuid());
        d.preferenceSet("auctionWatch",item);
        d.preferenceSet("auctionLimit",String.valueOf(price));
        storage.savePlayerDataAsync(p.getUuid(),d);
    }
    private void alert(AuctionListingModel listing) {
        var universe=com.hypixel.hytale.server.core.universe.Universe.get();
        if (universe==null) return;
        for(var p:universe.getPlayers()) {
            if (listing.getSellerUuid().equals(p.getUuid().toString())) continue;
            var d=storage.getPlayerData(p.getUuid());
            String term=d.preference("auctionWatch","");
            if (term.isBlank() || !listing.getItemId().toLowerCase(java.util.Locale.ROOT).contains(term.toLowerCase(java.util.Locale.ROOT))) continue;
            long price;
            try { price=Long.parseLong(d.preference("auctionLimit","0")); } catch (NumberFormatException e) { continue; }
            if (listing.getPrice()>price || System.currentTimeMillis()-alerts.getOrDefault(p.getUuid(),0L)<30000L) continue;
            if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(p,"hyessentialsx.auctionhouse.use")) continue;
            alerts.put(p.getUuid(),System.currentTimeMillis());
            xyz.thelegacyvoyage.hyessentialsx.util.Messages.sendPrefixedKey(p,"auction.watch_hit",java.util.Map.of("item",listing.getItemId()));
        }
    }

    public synchronized CreateResult createListing(@Nonnull PlayerRef seller,
                                                   @Nonnull ItemStack stack,
                                                   long price,
                                                   long durationSeconds,
                                                   long listingCost) {
        if (!isEnabled() || config.maintenanceActive()) return CreateResult.disabled();
        if (stack.isEmpty() || stack.getItemId() == null || stack.getItemId().isBlank() || stack.getQuantity() <= 0) {
            return CreateResult.noItem();
        }
        if (price <= 0L) return CreateResult.invalidPrice();
        long now = System.currentTimeMillis();
        long clampedDuration = Math.max(1L, durationSeconds);
        AuctionListingModel listing = new AuctionListingModel(
                UUID.randomUUID().toString(),
                seller.getUuid().toString(),
                seller.getUsername() == null ? "" : seller.getUsername(),
                stack.getItemId(),
                stack.getQuantity(),
                stack.getDurability(),
                stack.getMaxDurability(),
                stack.getMetadata() == null ? null : stack.getMetadata().toJson(),
                price,
                listingCost,
                now,
                now + clampedDuration * 1000L
        );
        data.getListings().add(listing);
        if (!storage.commitAuctions(data)) {
            data.getListings().remove(listing);
            return CreateResult.disabled();
        }
        try { alert(listing); } catch (RuntimeException ignored) { /* Listing already saved. */ }
        return CreateResult.created(listing);
    }

    // Checkpoint the reservation first. The account commit includes the item and both balances.
    // Only a durable sold state can release the item from the buyer's inbox.
    synchronized boolean reserve(AuctionListingModel listing,UUID buyer,String name,long now) {
        if (!isEnabled() || getListing(listing.getId())!=listing || !listing.isActive(now)) return false;
        listing.setStatus("settling");
        listing.setBuyerUuid(buyer.toString());
        listing.setBuyerName(name==null?"":name);
        listing.setSoldAt(now);
        if (storage.commitAuctions(data)) return true;
        clearReservation(listing);
        return false;
    }

    private static void clearReservation(AuctionListingModel listing) {
        listing.setStatus("active");
        listing.setBuyerUuid("");
        listing.setBuyerName("");
        listing.setSoldAt(0);
    }

    private void finish(AuctionListingModel listing,boolean paid) {
        if (paid) listing.setStatus("sold");
        else clearReservation(listing);
        if (!storage.commitAuctions(data)) data=storage.getAuctionHouseData();
    }

    public synchronized boolean purchase(AuctionListingModel listing,UUID id,String name,EconomyManager economy,long now) {
        var seller=UUID.fromString(listing.getSellerUuid());
        if (seller.equals(id) || !reserve(listing,id,name,now)) return false;
        boolean paid=economy.transfer(id,seller,listing.getPrice(),0,listing);
        finish(listing,paid);
        if (paid) economy.flow(id,"TRANSFER_AUCTION",listing.getPrice());
        return paid;
    }

    public synchronized boolean collect(UUID buyer,String id,
             com.hypixel.hytale.server.core.inventory.container.ItemContainer bag) {
        var listing=getListing(id);
        if (listing==null || !"sold".equals(listing.getStatus()) || !buyer.toString().equals(listing.getBuyerUuid()) || bag==null) return false;
        var account=storage.getPlayerData(buyer);
        synchronized(account) {
            var parcel=account.purchases().get(id);
            if (parcel==null) return false;
            var stack=xyz.thelegacyvoyage.hyessentialsx.ui.AuctionHouseUI.toItemStack(parcel);
            if (stack==null) return false;
            return xyz.thelegacyvoyage.hyessentialsx.util.InventoryTransaction.run(List.of(bag),()->{
                if (!xyz.thelegacyvoyage.hyessentialsx.util.InventoryTransaction.insert(bag,List.of(stack))) return false;
                synchronized (storage) {
                    account.purchases().remove(id);
                    if (storage.commitPlayers(java.util.Map.of(buyer,account))) return true;
                    account.purchases().put(id,parcel);
                    return false;
                }
            });
        }
    }

    public synchronized boolean cancel(@Nonnull String id, @Nonnull UUID sellerUuid) {
        AuctionListingModel listing = getListing(id);
        long now = System.currentTimeMillis();
        if (listing == null || !listing.isActive(now)) return false;
        if (!sellerUuid.toString().equalsIgnoreCase(listing.getSellerUuid())) return false;
        listing.setStatus("cancelled");
        if (!storage.commitAuctions(data)) {
            listing.setStatus("active");
            return false;
        }
        return true;
    }

    public synchronized boolean markClaimed(@Nonnull String id, @Nonnull UUID sellerUuid) {
        AuctionListingModel listing = getListing(id);
        if (listing == null) return false;
        if (!sellerUuid.toString().equalsIgnoreCase(listing.getSellerUuid())) return false;
        String status = listing.getStatus();
        if (!"expired".equals(status) && !"cancelled".equals(status)) return false;
        listing.setStatus("claimed");
        if (!storage.commitAuctions(data)) {
            listing.setStatus(status);
            return false;
        }
        return true;
    }

    public int resolveMaxListings(@Nonnull Object sender) {
        if (CommandPermissionUtil.hasPermission(sender, LISTING_LIMIT_PERMISSION_PREFIX + "*")
                || CommandPermissionUtil.hasPermission(sender, LISTING_LIMIT_PERMISSION_PREFIX + "unlimited")) {
            return -1;
        }
        int max = config.getAuctionHouseMaxListingsPerPlayer();
        for (int i = 1; i <= MAX_LISTING_PERMISSION_SCAN; i++) {
            if (CommandPermissionUtil.hasPermission(sender, LISTING_LIMIT_PERMISSION_PREFIX + i)) {
                max = i;
            }
        }
        return max;
    }

    public long resolveMaxDurationSeconds(@Nonnull Object sender) {
        if (CommandPermissionUtil.hasPermission(sender, DURATION_PERMISSION_PREFIX + "*")
                || CommandPermissionUtil.hasPermission(sender, DURATION_PERMISSION_PREFIX + "unlimited")) {
            return 315360000L;
        }
        long maxSeconds = config.getAuctionHouseMaxListingSeconds();
        for (int hours = 1; hours <= MAX_DURATION_PERMISSION_HOURS_SCAN; hours++) {
            if (CommandPermissionUtil.hasPermission(sender, DURATION_PERMISSION_PREFIX + hours)) {
                maxSeconds = Math.max(maxSeconds, hours * 3600L);
            }
        }
        return Math.max(1L, maxSeconds);
    }

    @Nonnull
    public synchronized List<ShopNpcModel> getNpcs() {
        List<ShopNpcModel> out = new ArrayList<>();
        for (AuctionNpcModel npc : data.getNpcs()) {
            if (npc != null) {
                out.add(toShopNpcModel(npc));
            }
        }
        return out;
    }

    public synchronized void saveNpcs(@Nonnull List<ShopNpcModel> npcs) {
        data.setNpcs(toAuctionNpcModels(npcs));
        save();
    }

    @Nonnull
    public synchronized ShopModel toNpcShopModel() {
        ShopModel shop = new ShopModel(AUCTION_SHOP_NAME);
        shop.setDisplayName("Auction House");
        shop.setUsePermission("hyessentialsx.auctionhouse.use");
        shop.setNpcRole(config.getAuctionHouseNpcRole());
        shop.setNpcs(getNpcs());
        return shop;
    }

    @Nullable
    public synchronized ShopNpcModel findNpcById(@Nonnull String npcId) {
        for (ShopNpcModel npc : getNpcs()) {
            if (npc != null && npc.getNpcId().equalsIgnoreCase(npcId)) {
                return npc;
            }
        }
        return null;
    }

    public synchronized void updateNpcsFromShop(@Nonnull ShopModel shop) {
        data.setNpcs(toAuctionNpcModels(shop.getNpcs()));
        save();
    }

    @Nonnull
    private List<AuctionNpcModel> toAuctionNpcModels(@Nonnull List<ShopNpcModel> npcs) {
        List<AuctionNpcModel> out = new ArrayList<>();
        for (ShopNpcModel npc : npcs) {
            if (npc == null) continue;
            npc.setShopName(AUCTION_SHOP_NAME);
            out.add(new AuctionNpcModel(npc));
        }
        return out;
    }

    @Nonnull
    private ShopNpcModel toShopNpcModel(@Nonnull AuctionNpcModel npc) {
        ShopNpcModel model = new ShopNpcModel();
        model.setNpcId(npc.getNpcId());
        model.setPosX(npc.getPosX());
        model.setPosY(npc.getPosY());
        model.setPosZ(npc.getPosZ());
        model.setWorldId(npc.getWorldId());
        model.setShopName(AUCTION_SHOP_NAME);
        model.setSpawnerUuid(npc.getSpawnerUuid());
        model.setSpawnerName(npc.getSpawnerName());
        model.setRoleName(npc.getRoleName());
        model.setSpawnedTime(npc.getSpawnedTime());
        return model;
    }

    private boolean expireListings(long now) {
        boolean changed = false;
        for (AuctionListingModel listing : data.getListings()) {
            if (listing != null && listing.isExpired(now)) {
                listing.setStatus("expired");
                changed = true;
            }
        }
        if (changed && storage.isAuctionStorageAvailable()) {
            save();
        }
        return changed;
    }

    public record CreateResult(@Nonnull String status, @Nullable AuctionListingModel listing) {
        public static CreateResult created(@Nonnull AuctionListingModel listing) {
            return new CreateResult("created", listing);
        }

        public static CreateResult disabled() {
            return new CreateResult("disabled", null);
        }

        public static CreateResult noItem() {
            return new CreateResult("no_item", null);
        }

        public static CreateResult invalidPrice() {
            return new CreateResult("invalid_price", null);
        }
    }
}
