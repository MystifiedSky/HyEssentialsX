package xyz.thelegacyvoyage.hyessentialsx.migration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class KitImportTest {
    @TempDir Path dir;
    @Test void coreRecognizesItemArraysAndReportsReplacement() throws Exception {
        Files.writeString(dir.resolve("kits.toml"),"""
            [kits.travel]
            cooldown = 400
            type = "replace"
            [[kits.travel.items]]
            item-id = "Torch"
            quantity = 12
            section = "hotbar"
            slot = 3
            """);
        var notices=new ArrayList<String>();
        var kits=KitImport.read(dir,MigrationManager.ModType.ESSENTIALS_CORE,notices);
        assertEquals(1,kits.size());
        assertEquals(400,kits.getFirst().getCooldownSeconds());
        var item=kits.getFirst().getItems().getFirst();
        assertEquals(12,item.getQuantity());
        assertEquals("hotbar",item.getSection());
        assertEquals(3,item.getSlot());
        assertFalse(notices.isEmpty());
    }

    @Test void rejectsMalformedTomlBeforeApplying() throws Exception {
        Files.writeString(dir.resolve("kits.toml"),"[kits.bad");
        assertThrows(java.io.IOException.class,()->KitImport.read(dir,MigrationManager.ModType.ESSENTIALS_CORE,new ArrayList<>()));
    }

    @Test void skipsWholeMalformedKitAndPreservesOneTime() throws Exception {
        Files.writeString(dir.resolve("kits.json"),"""
            [{"id":"mine","oneTime":true,"items":[{"itemId":"Pickaxe"}]},
            {"id":"bad","items":[{"itemId":"Torch"},{"quantity":-1}]}]
            """);
        var notes=new ArrayList<String>();
        var kits=KitImport.read(dir,MigrationManager.ModType.ELITE_ESSENTIALS,notes);
        assertEquals(1,kits.size());
        assertEquals(1,kits.getFirst().getMaxUses());
        assertEquals(1,notes.size());
    }

    @org.junit.jupiter.api.Test void optionalExtrasPreserveLocalCooldownsAndExcludeIpByDefault() {
        var owner=java.util.UUID.randomUUID();
        var blocked=java.util.UUID.randomUUID();
        var data=new xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel();
        var extras=new ModMigration.Extras();
        extras.ignored=com.google.gson.JsonParser.parseString("['"+blocked+"','invalid']");
        extras.kits=com.google.gson.JsonParser.parseString("{starter:1500000000,VIP:1500000000}");
        extras.ipHistory=com.google.gson.JsonParser.parseString("{'127.0.0.1':"+System.currentTimeMillis()+"}");
        data.getKitCooldowns().put("vip",1600000000000L);
        extras.apply(owner,data,0);
        org.junit.jupiter.api.Assertions.assertTrue(data.getIpHistory().isEmpty());
        extras.apply(owner,data,7);
        org.junit.jupiter.api.Assertions.assertEquals(1,data.getIpHistory().size());
        org.junit.jupiter.api.Assertions.assertEquals(1,data.getIgnoredPlayerIds().size());
        org.junit.jupiter.api.Assertions.assertTrue(data.isIgnoring(blocked));
        org.junit.jupiter.api.Assertions.assertEquals(1600000000000L,data.getKitCooldowns().get("vip"));
        org.junit.jupiter.api.Assertions.assertEquals(1500000000000L,data.getKitCooldowns().get("starter"));
    }

    @Test void malformedEntriesDoNotDiscardValidNeighbors() throws Exception {
        Files.writeString(dir.resolve("kits.json"),"""
            [null,3,{"id":"bad","maxUses":-2,"items":[{"itemId":"Torch"}]},
             {"id":"good","items":[{"itemId":"Torch"}]}]
            """);
        var notes = new ArrayList<String>();
        var kits = KitImport.read(dir,MigrationManager.ModType.ESSENTIALS_PLUS,notes);
        assertEquals(1,kits.size());
        assertEquals("good",kits.getFirst().getName());
        assertEquals(3,notes.size());
    }
}
