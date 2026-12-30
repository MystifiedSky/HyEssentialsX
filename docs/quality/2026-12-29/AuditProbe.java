package xyz.thelegacyvoyage.hyessentialsx.managers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import xyz.thelegacyvoyage.hyessentialsx.storage.JsonStorageBackend;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;

// Standalone diagnostic. Creates only disposable local files, no server or database connection.
public final class AuditProbe {
    public static void main(String[] args) throws Exception {
        Class<?> player = Class.forName("com.hypixel.hytale.server.core.entity.entities.Player", false, AuditProbe.class.getClassLoader());
        Class<?> stack = Class.forName("com.hypixel.hytale.server.core.inventory.ItemStack", false, AuditProbe.class.getClassLoader());
        var candidates = java.util.Set.of("dropItemStack","dropItem","dropItemAt","spawnItemStack");
        long matches = java.util.Arrays.stream(player.getMethods()).filter(method ->
                candidates.contains(method.getName()) && method.getParameterCount() == 1
                        && method.getParameterTypes()[0].isAssignableFrom(stack)).count();
        System.out.println("Matching Player drop methods: " + matches);
        Path root = Files.createTempDirectory("hyex-audit-");
        System.out.println("Fixtures: " + root);
        Path warps = root.resolve("warps.json");
        String original = "{\"home\":";
        Files.writeString(warps, original);
        StorageManager storage = new StorageManager(new JsonStorageBackend(root));
        try {
            Path main = root.resolve("config.json");
            Files.writeString(main, """
                    {"rankup":{"confirmTimeoutSeconds":87},
                     "playtime":{"rewards":{"checkIntervalSeconds":91}}}
                    """);
            ConfigManager config = new ConfigManager(root);
            System.out.printf("Rankup timeout and reward interval (expected 87,91): %d,%d%n",
                    config.getRankupConfirmTimeoutSeconds(), config.getPlaytimeRewardsCheckIntervalSeconds());
            System.out.println("Split file created: " + Files.exists(root.resolve("rewardsConfig.json")));
            UUID user = UUID.randomUUID();
            EconomyManager economy = new EconomyManager(storage, config);
            economy.setBalance(user, Long.MAX_VALUE - 5);
            long before = economy.getBalance(user);
            economy.deposit(user, 10);
            System.out.println("Credit applied for deposit of 10: " + (economy.getBalance(user) - before));
            UUID recipient = UUID.randomUUID();
            Path bad = root.resolve("players").resolve(recipient + ".json");
            Files.writeString(bad, "{");
            economy.setBalance(user, 100);
            if (economy.transfer(user, recipient, 30)) throw new AssertionError("Unreadable account accepted a payment");
            if (economy.getBalance(user) != 100) throw new AssertionError("Failed payment charged sender");
            storage.flush();
            System.out.printf("Sender %d, recipient in memory %d, invalid recipient file preserved %s%n",
                    economy.getBalance(user), economy.getBalance(recipient), Files.readString(bad).equals("{"));
            storage.reloadCaches();
            System.out.printf("After reload: sender %d, recipient %d%n", economy.getBalance(user), economy.getBalance(recipient));
            PlaytimeManager time = new PlaytimeManager(storage);
            try {
                time.onJoin(user);
                Thread.sleep(2100);
                time.setPlaytimeSeconds(user, 0);
                System.out.println("Online playtime after reset (expected 0): " + time.getPlaytimeSeconds(user));
                time.onQuit(user);
            } finally {
                time.shutdown();
            }
        } finally {
            storage.shutdown();
        }
        System.out.println("Original malformed warps file preserved: " + original.equals(Files.readString(warps)));
    }
}
