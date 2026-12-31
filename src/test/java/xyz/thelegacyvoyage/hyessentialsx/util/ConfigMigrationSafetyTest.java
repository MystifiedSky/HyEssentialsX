package xyz.thelegacyvoyage.hyessentialsx.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.lang.reflect.*;
import static org.junit.jupiter.api.Assertions.*;

class ConfigMigrationSafetyTest {
    @TempDir Path folder;

    @Test void fractionalSpawnAnglesVerifyAcrossRestarts() throws Exception {
        Path main = folder.resolve("config.json");
        Files.writeString(main, """
                {"spawn":{"set":true,"world":"default","yaw":-1.8936707,"pitch":0.1234567}}
                """);
        Method write = ConfigManager.class.getDeclaredMethod("writeSplitConfigs");
        write.setAccessible(true);
        for (int i = 0; i < 2; i++) {
            ConfigManager config = new ConfigManager(folder);
            write.invoke(config);
            var spawn = com.google.gson.JsonParser.parseString(Files.readString(main))
                    .getAsJsonObject().getAsJsonObject("spawn");
            assertEquals(-1.8936707f, spawn.get("yaw").getAsFloat());
            assertEquals(0.1234567f, spawn.get("pitch").getAsFloat());
        }
    }

    @Test void legacyRewardsAndRankupSurviveMigrationAndRestart() throws Exception {
        Files.writeString(folder.resolve("config.json"), """
                {"rankup":{"confirmTimeoutSeconds":87},
                 "playtime":{"rewards":{"checkIntervalSeconds":91}}}
                """);
        ConfigManager config = new ConfigManager(folder);
        assertEquals(87, config.getRankupConfirmTimeoutSeconds());
        assertEquals(91, config.getPlaytimeRewardsCheckIntervalSeconds());
        ConfigManager restarted = new ConfigManager(folder);
        assertEquals(87, restarted.getRankupConfirmTimeoutSeconds());
        assertEquals(91, restarted.getPlaytimeRewardsCheckIntervalSeconds());
    }

    @Test void splitFieldsWinWhileMissingFieldsUseLegacyValues() throws Exception {
        Files.writeString(folder.resolve("config.json"), """
                {"rankup":{"confirmTimeoutSeconds":87},
                 "playtime":{"rewards":{"checkIntervalSeconds":91}}}
                """);
        Files.writeString(folder.resolve("rewardsConfig.json"), """
                {"rankup":{"confirmTimeoutSeconds":56},"playtime":{"rewards":{"autoClaim":false}}}
                """);
        ConfigManager config = new ConfigManager(folder);
        assertEquals(56, config.getRankupConfirmTimeoutSeconds());
        assertEquals(91, config.getPlaytimeRewardsCheckIntervalSeconds());
    }

    @Test void destinationFailureDoesNotStripOriginalMainFile() throws Exception {
        ConfigManager config = new ConfigManager(folder);
        Path main = folder.resolve("config.json");
        String original = Files.readString(main);
        Path destination = folder.resolve("economyConfig.json");
        Files.delete(destination);
        Files.createDirectory(destination);
        Files.writeString(destination.resolve("blocker"), "keep");
        Method write = ConfigManager.class.getDeclaredMethod("writeSplitConfigs");
        write.setAccessible(true);
        assertThrows(InvocationTargetException.class, () -> write.invoke(config));
        assertEquals(original, Files.readString(main));
    }
}
