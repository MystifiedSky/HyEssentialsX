package xyz.thelegacyvoyage.hyessentialsx.managers;

import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.permissions.PermissionsModule;
import xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel;
import xyz.thelegacyvoyage.hyessentialsx.models.RankupTier;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class RankupManager {

    private final ConfigManager config;
    private final EconomyManager economy;
    private final StorageManager storage;
    private final PlaytimeManager playtime;

    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> autoTask;
    private final Map<UUID, PendingRankup> pendingConfirm = new ConcurrentHashMap<>();

    public RankupManager(@Nonnull ConfigManager config,
                         @Nonnull EconomyManager economy,
                         @Nonnull StorageManager storage,
                         @Nonnull PlaytimeManager playtime) {
        this.config = config;
        this.economy = economy;
        this.storage = storage;
        this.playtime = playtime;
    }

    public boolean isEnabled() {
        return config.isRankupEnabled();
    }

    public void start() {
        if (scheduler != null) return;
        if (!config.isRankupAutoEnabled()) return;
        int interval = Math.max(10, config.getRankupAutoCheckSeconds());
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "HyEssentialsX-Rankup");
            t.setDaemon(true);
            return t;
        });
        autoTask = scheduler.scheduleAtFixedRate(this::checkAutoRankups, interval, interval, TimeUnit.SECONDS);
    }

    public void shutdown() {
        if (autoTask != null) {
            autoTask.cancel(false);
            autoTask = null;
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    private void checkAutoRankups() {
        if (!isEnabled()) return;
        Universe universe = Universe.get();
        if (universe == null) return;
        for (World world : universe.getWorlds().values()) {
            if (world == null) continue;
            world.execute(() -> checkWorldAutoRankups(world));
        }
    }

    private void checkWorldAutoRankups(@Nonnull World world) {
        Collection<PlayerRef> players = world.getPlayerRefs();
        if (players.isEmpty()) return;
        for (PlayerRef playerRef : players) {
            if (playerRef == null) continue;
            attemptAutoRankup(playerRef);
        }
    }

    private void attemptAutoRankup(@Nonnull PlayerRef playerRef) {
        RankupTier next = getNextTier(playerRef.getUuid());
        if (next == null) return;
        Eligibility eligibility = checkEligibility(playerRef, next);
        if (!eligibility.playtimeMet) return;
        if (config.isRankupCurrencyEnabled() && eligibility.cost > 0L) {
            if (!config.isRankupAutoUseCurrency()) return;
            if (!eligibility.currencyMet) return;
        }
        performRankup(playerRef, next, config.isRankupAutoUseCurrency());
    }

    @Nullable
    public RankupTier getNextTier(@Nonnull UUID uuid) {
        List<RankupTier> tiers = config.getRankupTiers();
        if (tiers.isEmpty()) return null;
        int currentIndex = getCurrentTierIndex(uuid, tiers);
        int nextIndex = currentIndex + 1;
        if (nextIndex < 0 || nextIndex >= tiers.size()) return null;
        return tiers.get(nextIndex);
    }

    public Eligibility checkEligibility(@Nonnull PlayerRef playerRef, @Nonnull RankupTier tier) {
        long playtimeSeconds = playtime.getPlaytimeSeconds(playerRef.getUuid());
        boolean playtimeMet = !config.isRankupPlaytimeEnabled() || tier.getPlaytimeSeconds() <= 0L
                || playtimeSeconds >= tier.getPlaytimeSeconds();
        long cost = config.isRankupCurrencyEnabled() ? tier.getCost() : 0L;
        boolean currencyMet = !config.isRankupCurrencyEnabled() || cost <= 0L
                || economy.getBalance(playerRef.getUuid()) >= cost;
        return new Eligibility(playtimeMet, currencyMet, playtimeSeconds, cost);
    }

    public boolean performRankup(@Nonnull PlayerRef playerRef, @Nonnull RankupTier tier, boolean useCurrency) {
        if (!isEnabled()) return false;
        Eligibility eligibility = checkEligibility(playerRef, tier);
        if (!eligibility.playtimeMet) return false;
        long charge = config.isRankupCurrencyEnabled() ? eligibility.cost : 0L;
        if (charge > 0 && (!useCurrency || !eligibility.currencyMet)) return false;
        UUID id = playerRef.getUuid();
        RankupTier expected = getNextTier(id);
        if (expected == null || !expected.getRank().equalsIgnoreCase(tier.getRank())) return false;
        List<String> commands = tier.getCommands().stream().filter(c -> c != null && !c.isBlank())
                .map(c -> c.replace("{player}", playerRef.getUsername()).replace("{rank}", tier.getRank())).toList();
        var delivery = RewardDelivery.run(storage, id, "rank:" + tier.getRank(), commands, charge,
                data -> data.setRankupTier(tier.getRank()), RewardDelivery::dispatch);
        if (delivery == null) return false;
        delivery.whenComplete((ignored, error) -> {
            if (error == null) Messages.sendPrefixedKey(playerRef, "rankup.success", Map.of("rank", tier.getRank()));
            else Messages.sendPrefixedKey(playerRef, "rewards.delivery_failed", Map.of());
        });
        return true;
    }

    public void setPendingConfirm(@Nonnull UUID uuid, @Nonnull RankupTier tier) {
        long expiresAt = System.currentTimeMillis() + Math.max(5, config.getRankupConfirmTimeoutSeconds()) * 1000L;
        pendingConfirm.put(uuid, new PendingRankup(tier.getRank(), expiresAt));
    }

    @Nullable
    public RankupTier getPendingTier(@Nonnull UUID uuid) {
        PendingRankup pending = pendingConfirm.get(uuid);
        if (pending == null) return null;
        if (System.currentTimeMillis() > pending.expiresAt) {
            pendingConfirm.remove(uuid);
            return null;
        }
        for (RankupTier tier : config.getRankupTiers()) {
            if (tier.getRank().equalsIgnoreCase(pending.rank)) return tier;
        }
        return null;
    }

    public void clearPending(@Nonnull UUID uuid) {
        pendingConfirm.remove(uuid);
    }

    private int getCurrentTierIndex(@Nonnull UUID uuid, @Nonnull List<RankupTier> tiers) {
        Set<String> groups = PermissionsModule.get().getGroupsForUser(uuid);
        if (groups != null && !groups.isEmpty()) {
            int best = -1;
            for (String g : groups) {
                int idx = indexForGroup(g, tiers);
                if (idx > best) best = idx;
            }
            if (best >= 0) return best;
        }

        PlayerDataModel data = storage.getPlayerData(uuid);
        String stored = data.getRankupTier();
        if (stored != null && !stored.isBlank()) {
            int idx = indexForGroup(stored, tiers);
            if (idx >= 0) return idx;
        }
        return -1;
    }

    private int indexForGroup(@Nonnull String group, @Nonnull List<RankupTier> tiers) {
        String key = group.trim().toLowerCase();
        for (int i = 0; i < tiers.size(); i++) {
            RankupTier tier = tiers.get(i);
            if (tier.getRank().equalsIgnoreCase(key)) return i;
        }
        return -1;
    }

    public static final class Eligibility {
        public final boolean playtimeMet;
        public final boolean currencyMet;
        public final long playtimeSeconds;
        public final long cost;

        public Eligibility(boolean playtimeMet, boolean currencyMet, long playtimeSeconds, long cost) {
            this.playtimeMet = playtimeMet;
            this.currencyMet = currencyMet;
            this.playtimeSeconds = playtimeSeconds;
            this.cost = cost;
        }
    }

    private static final class PendingRankup {
        private final String rank;
        private final long expiresAt;

        private PendingRankup(@Nonnull String rank, long expiresAt) {
            this.rank = rank;
            this.expiresAt = expiresAt;
        }
    }
}

