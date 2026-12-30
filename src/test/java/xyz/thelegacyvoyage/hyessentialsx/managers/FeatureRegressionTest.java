package xyz.thelegacyvoyage.hyessentialsx.managers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.joml.Vector3d;
import xyz.thelegacyvoyage.hyessentialsx.models.*;
import xyz.thelegacyvoyage.hyessentialsx.storage.JsonStorageBackend;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;

import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class FeatureRegressionTest {
    @TempDir Path dir;
    private final UUID a=UUID.randomUUID(), b=UUID.randomUUID();
    @Test void historySurvivesRestartAndConsumesOnlySelected() {
        var storage=new StorageManager(new JsonStorageBackend(dir));
        try {
            var manager=new BackManager(storage);
            manager.recordDeath(a,"lost",1,2,3,0,0);
            for(int i=0;i<25;i++) manager.recordLocation("home",a,"hub",i,0,0,0,0);
        } finally { storage.shutdown(); }
        storage=new StorageManager(new JsonStorageBackend(dir));
        try {
            var manager=new BackManager(storage);
            assertEquals(20,manager.history(a).size());
            assertEquals("lost",manager.select(a,"death").getWorldName());
            var second=manager.select(a,"2");
            manager.recordLocation("warp",a,"new",1,2,3,0,0);
            manager.consume(a,second);
            assertEquals("new",manager.select(a,"1").getWorldName());
            assertEquals(19,manager.history(a).size());
            assertNotNull(manager.select(a,"death"));
        } finally { storage.shutdown(); }
    }

    @Test void legacyHistoryIsPreserved() {
        var d=new PlayerDataModel();
        d.setBack(new BackPointModel("legacy",1,2,3,0,0,0));
        assertEquals("teleport",d.getBackHistory().getFirst().getCause());
    }

    @Test void ignoresExpireAndCannotBeBypassedByPendingRequests() {
        var d=new PlayerDataModel();
        d.ignoreUntil(a,1);
        assertFalse(d.isIgnoring(a));
        var tp=new TPManager();
        tp.setIgnoreCheck((target,from)->d.isIgnoring(from));
        assertTrue(tp.addTpaRequest(a,b));
        var code=tp.requests(b).getFirst().id();
        assertEquals(code,tp.outgoing(a).getFirst().id());
        assertEquals(a,tp.byCode(b,code).requester());
        d.addIgnoredPlayer(a);
        assertTrue(tp.outgoing(a).isEmpty());
        assertFalse(tp.hasTpaRequest(a,b));
        assertNull(tp.byCode(b,code));
        assertNull(tp.getLatestTpaRequester(b));
        assertFalse(tp.addTpaHereRequest(a,b));
        assertEquals(List.of(a),d.activeIgnores());
    }

    @Test void transactionReceiptsShareIdAndSurviveReload() {
        var storage=new StorageManager(new JsonStorageBackend(dir));
        try {
            var eco=new EconomyManager(storage,new ConfigManager(dir));
            eco.setBalance(a,100);
            eco.setBalance(b,0);
            assertFalse(eco.transfer(a,b,100,1));
            assertTrue(storage.getPlayerData(a).receipts().isEmpty());
            assertTrue(eco.transfer(a,b,50,1));
            storage.reloadCaches();
            var sent=storage.getPlayerData(a).receipts().getFirst();
            var received=storage.getPlayerData(b).receipts().getFirst();
            assertEquals(sent.id(),received.id());
            assertEquals(1,sent.fee());
            assertEquals(0,received.fee());
            assertEquals(49,eco.getBalance(a));
            assertEquals(50,eco.getBalance(b));
        } finally { storage.shutdown(); }
    }

    @Test void borderGeometryAndReload() throws Exception {
        var c=new ConfigManager(dir);
        var border=new WorldBorderManager(c);
        border.shape(true,100,200,10);
        var p=new Vector3d(109,50,209);
        assertTrue(border.isOutside(p));
        assertFalse(border.isOutside(border.clampInside(p)));
        assertEquals(50,border.clampInside(p).y());
        var reloaded=new ConfigManager(dir);
        assertTrue(reloaded.roundBorder());
        border.shape(false,100,200,10);
        assertFalse(border.isOutside(p));
        assertDoesNotThrow(c::previewReload);
    }

    @Test void malformedReloadIsReadOnly() throws Exception {
        var c=new ConfigManager(dir);
        Path path=dir.resolve("chatConfig.json");
        Files.writeString(path,"{");
        assertThrows(Exception.class,c::previewReload);
        assertEquals("{",Files.readString(path));
    }

    private static class PlainStack extends com.hypixel.hytale.server.core.inventory.ItemStack {
        PlainStack(int count) { itemId="test_item"; quantity=count; }
        @Override public PlainStack withQuantity(int count) { return count==0?null:new PlainStack(count); }
        @Override public com.hypixel.hytale.server.core.asset.type.item.config.Item getItem() {
            return new com.hypixel.hytale.server.core.asset.type.item.config.Item("test_item");
        }
    }

    @Test void partialOrderSurvivesRestartAndRefundsOnlyUnfilledUnits() {
        var storage=new StorageManager(new JsonStorageBackend(dir));
        try {
            var eco=new EconomyManager(storage,new ConfigManager(dir));
            eco.setBalance(a,100);
            eco.setBalance(b,0);
            var book=new OrderBook(storage,eco);
            assertFalse(book.create(a,"test_item",10,Long.MAX_VALUE));
            assertFalse(book.create(a,"test_item",10,11));
            assertTrue(book.create(a,"test_item",10,5));
            var id=book.list(a).getFirst().id();
            assertEquals(50,eco.getBalance(a));
            var bag=new com.hypixel.hytale.server.core.inventory.container.SimpleItemContainer((short)1);
            bag.setItemStackForSlot((short)0,new PlainStack(6));
            assertFalse(book.fill(a,a,id,3,bag,(short)0));
            assertFalse(book.fill(a,b,id,7,bag,(short)0));
            assertTrue(book.fill(a,b,id,4,bag,(short)0));
            assertEquals(2,bag.getItemStack((short)0).getQuantity());
            storage.reloadCaches();
            assertEquals(20,eco.getBalance(b));
            assertFalse(book.cancel(b,id));
            assertTrue(book.cancel(a,id));
            assertFalse(book.cancel(a,id));
            storage.reloadCaches();
            assertEquals(80,eco.getBalance(a));
            assertEquals(4,book.list(a).getFirst().ready());
            assertEquals(0,book.list(a).getFirst().open());
        } finally { storage.shutdown(); }
    }

    @Test void restoreRejectsExtraItemsAndChangedMetadata() {
        var original=new KitItemModel((short)1,"A",2,0,0,null);
        assertTrue(KitManager.onlyIssued(List.of(original),List.of(original)));
        assertTrue(KitManager.onlyIssued(List.of(original),List.of()));
        assertFalse(KitManager.onlyIssued(List.of(original),List.of(original,original)));
        assertFalse(KitManager.onlyIssued(List.of(original),List.of(new KitItemModel((short)1,"A",1,0,0,"{}"))));
    }

    @Test void restartReleasesUnpaidAuctionAndPreservesPaidItemOnce() {
        var config=new ConfigManager(dir);
        String id=UUID.randomUUID().toString();
        var storage=new StorageManager(new JsonStorageBackend(dir));
        try {
            var money=new EconomyManager(storage,config);
            money.setBalance(a,100);
            money.setBalance(b,0);
            var data=storage.getAuctionHouseData();
            data.getListings().add(new AuctionListingModel(id,b.toString(),"seller","test_item",1,0,0,null,
                    50,0,System.currentTimeMillis(),System.currentTimeMillis()+300000));
            assertTrue(storage.commitAuctions(data));
            var manager=new AuctionHouseManager(storage,config);
            assertTrue(manager.reserve(manager.getListing(id),a,"buyer",System.currentTimeMillis()));
        } finally { storage.shutdown(); }
        storage=new StorageManager(new JsonStorageBackend(dir));
        try {
            var money=new EconomyManager(storage,config);
            var manager=new AuctionHouseManager(storage,config);
            var item=manager.getListing(id);
            assertEquals("active",item.getStatus());
            assertEquals(100,money.getBalance(a));
            assertTrue(manager.reserve(item,a,"buyer",System.currentTimeMillis()));
            assertTrue(money.transfer(a,b,50,0,item));
            assertFalse(money.transfer(a,b,50,0,item));
        } finally { storage.shutdown(); }
        storage=new StorageManager(new JsonStorageBackend(dir));
        try {
            var money=new EconomyManager(storage,config);
            var manager=new AuctionHouseManager(storage,config);
            var item=manager.getListing(id);
            assertEquals("sold",item.getStatus());
            assertFalse(manager.purchase(item,a,"buyer",money,System.currentTimeMillis()));
            assertFalse(manager.cancel(id,b));
            assertEquals(1,storage.getPlayerData(a).purchases().size());
            assertEquals(id,storage.getPlayerData(a).receipts().getFirst().id());
            assertEquals(50,money.getBalance(a));
            assertEquals(50,money.getBalance(b));
        } finally { storage.shutdown(); }
    }

    @Test void quotesAndGradientRespectBoundaries() {
        assertEquals(-1,PerkManager.proportional(100,80,80));
        assertEquals(25,PerkManager.proportional(100,60,80));
        assertEquals(1,PerkManager.proportional(1,79,80));
        assertEquals(-1,PerkManager.proportional(100,Double.NaN,80));
        assertEquals("&#000000a&#ffffffz",CommunityManager.gradient("az",0,0xffffff));
        assertEquals("&#000000"+Character.toString(0x1f304),CommunityManager.gradient(Character.toString(0x1f304),0,0xffffff));
    }

    @Test void kitReservationCannotBeReplacedAndCountsOnceAcrossReload() {
        var storage=new StorageManager(new JsonStorageBackend(dir));
        try {
            var kits=new KitManager(storage);
            kits.setKit(new KitModel("starter",60,1,List.of(new KitItemModel((short)0,"test_item",2,0,0,null))));
            var kit=kits.getKit("starter");
            assertTrue(kits.queue(a,kit,false));
            assertFalse(kits.queue(a,kit,false));
            storage.reloadCaches();
            var parcel=storage.getPlayerData(a).pendingKit();
            assertEquals("starter",parcel.name());
            assertEquals(2,parcel.items().getFirst().getQuantity());
            assertEquals(1,kits.getUsedCount(a,kit));
            assertFalse(kits.hasRemainingUses(a,kit));
            assertTrue(kits.getRemainingCooldownSeconds(a,kit)>0);
        } finally { storage.shutdown(); }
    }

    @Test void yamlAndLanguageFailuresCannotPassReloadPreview() throws Exception {
        var config=new ConfigManager(dir);
        Files.writeString(dir.resolve("commands.yml"),"commands: [");
        assertThrows(Exception.class,config::previewReload);
        Files.writeString(dir.resolve("commands.yml"),"commands: {}");
        Files.createDirectories(dir.resolve("lang"));
        Files.writeString(dir.resolve("lang/en-us.json"),"{");
        assertThrows(Exception.class,config::previewReload);
        assertEquals("{",Files.readString(dir.resolve("lang/en-us.json")));
    }

    @Test void customKitRulesApplyAfterReloadAndIgnoreMalformedDurations() throws Exception {
        new ConfigManager(dir);
        var path=dir.resolve("config.json");
        var root=com.google.gson.JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        root.add("kitPolicies",com.google.gson.JsonParser.parseString(
            "{starter:{cooldownByPermission:{vip:10,bad:-1,invalid:1.5},claimCommands:['say Welcome']}}"));
        Files.writeString(path,root.toString());
        var storage=new StorageManager(new JsonStorageBackend(dir));
        try {
            var kits=new KitManager(storage,new ConfigManager(dir));
            var kit=new KitModel("Starter",50,List.of());
            assertEquals(Map.of("vip",10),kits.cooldownRules(kit));
            assertEquals(List.of("say Welcome"),kits.actions(kit));
        } finally { storage.shutdown(); }
    }

    @Test void linkedTradeReceiptRejectsReplayAcrossRestart() {
        var storage=new StorageManager(new JsonStorageBackend(dir));
        String operation=UUID.randomUUID().toString();
        try {
            var money=new EconomyManager(storage,new ConfigManager(dir));
            money.setBalance(a,100);
            money.setBalance(b,0);
            assertTrue(money.linkedTrade(a,b,30,operation));
        } finally { storage.shutdown(); }
        storage=new StorageManager(new JsonStorageBackend(dir));
        try {
            var money=new EconomyManager(storage,new ConfigManager(dir));
            assertFalse(money.linkedTrade(a,b,30,operation));
            assertEquals(70,money.getBalance(a));
            assertEquals(30,money.getBalance(b));
            assertEquals(operation,storage.getPlayerData(b).receipts().getFirst().id());
        } finally { storage.shutdown(); }
    }

    @Test void rejectedAuctionCheckpointDoesNotConsumeReturnedListing() throws Exception {
        var storage=new StorageManager(new JsonStorageBackend(dir));
        try {
            var data=storage.getAuctionHouseData();
            String id=UUID.randomUUID().toString();
            var listing=new AuctionListingModel(id,a.toString(),"seller","wood",1,0,0,null,4,0,1,2);
            listing.setStatus("cancelled");
            data.getListings().add(listing);
            assertTrue(storage.commitAuctions(data));
            var manager=new AuctionHouseManager(storage,new ConfigManager(dir));
            var path=dir.resolve("auctionhouse.json");
            var backup=dir.resolve("before.json");
            Files.move(path,backup);
            Files.createDirectory(path);
            Files.writeString(path.resolve("blocked"),"fixture");
            assertFalse(manager.markClaimed(id,a));
            assertFalse(storage.isAuctionStorageAvailable());
            assertEquals("cancelled",manager.getListing(id).getStatus());
            Files.move(path,dir.resolve("blocker"));
            Files.move(backup,path);
            storage.reloadCaches();
            manager.load();
            assertTrue(manager.markClaimed(id,a));
            assertFalse(manager.markClaimed(id,a));
            storage.reloadCaches();
            manager.load();
            assertEquals("claimed",manager.getListing(id).getStatus());
        } finally { storage.shutdown(); }
    }

    @Test void legacyConfigFailureCannotMoveOrReplaceInput() throws Exception {
        var config = new ConfigManager(dir);
        Path path = dir.resolve("rankupConfig.json");
        Files.writeString(path, "{");
        assertThrows(Exception.class, config::previewReload);
        assertThrows(IllegalStateException.class, config::reload);
        assertEquals("{", Files.readString(path));
        assertFalse(Files.exists(dir.resolve("rankupConfig.json.bak")));
    }

    @Test void invalidFeatureSettingsNeverReplaceLiveSettings() throws Exception {
        var config = new ConfigManager(dir);
        Path path = dir.resolve("config.json");
        String original = Files.readString(path);
        for (String invalid : List.of("{spawnProtection:{minY:10,maxY:2}}",
                "{rtp:{ranges:[{minRadius:20,radius:10}]}}", "{migrationIpDays:2.5}",
                "{perks:{speed:'NaN'}}", "{greetings:[{event:'join'}]}")) {
            var candidate = com.google.gson.JsonParser.parseString(original).getAsJsonObject();
            com.google.gson.JsonParser.parseString(invalid).getAsJsonObject().entrySet()
                    .forEach(entry -> candidate.add(entry.getKey(),entry.getValue()));
            Files.writeString(path,candidate.toString());
            assertThrows(Exception.class, config::previewReload);
            assertThrows(IllegalStateException.class, config::reload);
            assertEquals(candidate.toString(),Files.readString(path));
            assertTrue(config.protectionHeight(5));
        }
    }

    @Test void borderClampsNearIntegerLimits() {
        var border = new WorldBorderManager(new ConfigManager(dir));
        border.shape(false,Integer.MAX_VALUE,Integer.MIN_VALUE,100);
        var center = new Vector3d(Integer.MAX_VALUE,42,Integer.MIN_VALUE);
        assertEquals(center, border.clampInside(center));
    }

    @Test void malformedSpendingLimitsDoNotCrashPurchases() {
        assertEquals(0,PerkManager.readLimit("corrupt"));
        assertEquals(-1,PerkManager.readLimit("-1"));
        assertEquals(100,PerkManager.readLimit("100"));
    }

    @Test void failedPlayerSaveSurvivesDisconnectAndRetriesOnReload() throws Exception {
        var storage = new StorageManager(new JsonStorageBackend(dir));
        try {
            var account = storage.getPlayerData(a);
            account.setBalance(123);
            Path blocked = dir.resolve("players").resolve(a+".json");
            Files.createDirectory(blocked);
            Files.writeString(blocked.resolve("fixture"),"blocked");
            storage.unloadPlayer(a);
            assertFalse(storage.isPlayerDataAvailable(a));
            assertThrows(IllegalStateException.class, storage::requireMigrationStorage);
            storage.reloadCaches();
            assertSame(account,storage.getPlayerData(a));
            Files.move(blocked,dir.resolve("moved"));
            storage.reloadCaches();
            assertTrue(storage.isPlayerDataAvailable(a));
            assertNotSame(account,storage.getPlayerData(a));
            assertEquals(123,storage.getPlayerData(a).getBalance());
            assertDoesNotThrow(storage::requireMigrationStorage);
        } finally { storage.shutdown(); }
    }
}
