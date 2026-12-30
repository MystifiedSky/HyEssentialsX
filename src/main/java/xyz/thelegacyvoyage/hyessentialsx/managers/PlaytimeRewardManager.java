package xyz.thelegacyvoyage.hyessentialsx.managers;

import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel;
import xyz.thelegacyvoyage.hyessentialsx.models.PlaytimeRewardModel;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;
import xyz.thelegacyvoyage.hyessentialsx.util.Log;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;
import xyz.thelegacyvoyage.hyessentialsx.util.PlaceholderApiUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.TimeUtil;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class PlaytimeRewardManager {

    private final ConfigManager config;
    private final PlaytimeManager playtime;
    private final StorageManager storage;

    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> task;

    public PlaytimeRewardManager(@Nonnull ConfigManager config,
                                 @Nonnull PlaytimeManager playtime,
                                 @Nonnull StorageManager storage) {
        this.config = config;
        this.playtime = playtime;
        this.storage = storage;
    }

    public void start() {
        shutdown();
        if (!config.isPlaytimeRewardsEnabled() || !config.isPlaytimeRewardsAutoClaim()) {
            return;
        }
        int interval = Math.max(5, config.getPlaytimeRewardsCheckIntervalSeconds());
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "HyEssentialsX-PlaytimeRewards");
            thread.setDaemon(true);
            return thread;
        });
        task = scheduler.scheduleAtFixedRate(this::tick, interval, interval, TimeUnit.SECONDS);
    }

    public void shutdown() {
        if (task != null) {
            task.cancel(false);
            task = null;
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    public void processPlayer(@Nonnull PlayerRef playerRef) {
        if (!config.isPlaytimeRewardsEnabled()) {
            return;
        }
        List<PlaytimeRewardModel> rewards = config.getPlaytimeRewards();
        if (rewards.isEmpty()) {
            return;
        }

        UUID playerId = playerRef.getUuid();
        PlayerDataModel data = storage.getPlayerData(playerId);
        long playtimeSeconds = playtime.rewardSeconds(playerId);
        if (!storage.isPlayerDataAvailable(playerId)) return;

        for (PlaytimeRewardModel reward : rewards) {
            if (!reward.isAutoClaim()) {
                continue;
            }
            String rewardId = reward.getId().trim();
            if (rewardId.isBlank()) {
                continue;
            }
            if (reward.getRequiredSeconds() > playtimeSeconds) {
                continue;
            }
            long period = reward.getRepeatSeconds()==0 ? 0 :
                (playtimeSeconds-reward.getRequiredSeconds())/reward.getRepeatSeconds();
            if (data.hasClaimedPlaytimeReward(rewardId) && period<=data.lastPeriod(rewardId)) continue;
            grantReward(playerRef, reward, playtimeSeconds, period);
        }
    }

    private void tick() {
        try {
            Universe universe = Universe.get();
            if (universe == null) {
                return;
            }
            for (World world : universe.getWorlds().values()) {
                if (world == null) continue;
                world.execute(() -> {
                    for (PlayerRef playerRef : world.getPlayerRefs()) {
                        if (playerRef != null) {
                            processPlayer(playerRef);
                        }
                    }
                });
            }
        } catch (Exception e) {
            Log.warn("Playtime reward tick failed: " + e.getMessage());
        }
    }

    private void grantReward(PlayerRef player, PlaytimeRewardModel reward, long seconds, long period) {
        String id = reward.getId().trim();
        List<String> commands = reward.getCommands().stream().filter(c -> c != null && !c.isBlank())
                .map(c -> applyPlaceholders(c, player, reward, seconds).strip()).toList();
        String broadcast = reward.getBroadcastMessage();
        if (commands.isEmpty() && broadcast.isBlank()) return;
        String message = broadcast.isBlank() ? "" : applyPlaceholders(broadcast, player, reward, seconds);
        var delivery = RewardDelivery.run(storage, player.getUuid(), "playtime:" + id, commands, 0,
                data -> { data.addClaimedPlaytimeReward(id); data.recordPeriod(id,period); }, RewardDelivery::dispatch);
        if (delivery == null) return;
        delivery.whenComplete((ignored, error) -> {
            if (error != null) Messages.sendPrefixedKey(player, "rewards.delivery_failed", java.util.Map.of());
            else if (!message.isBlank()) Universe.get().sendMessage(Messages.m(message));
        });
    }

    @Nonnull
    private String applyPlaceholders(@Nonnull String input,
                                     @Nonnull PlayerRef playerRef,
                                     @Nonnull PlaytimeRewardModel reward,
                                     long playtimeSeconds) {
        String playerName = playerRef.getUsername();
        String rewardId = reward.getId();
        String required = TimeUtil.formatDurationSeconds(reward.getRequiredSeconds());
        String played = TimeUtil.formatDurationSeconds(playtimeSeconds);
        String cost = String.valueOf(reward.getRequiredCost());
        String rank = reward.getRank();
        String resolved = input
                .replace("%player%", playerName)
                .replace("{player}", playerName)
                .replace("%reward%", rewardId)
                .replace("{reward}", rewardId)
                .replace("%required%", required)
                .replace("{required}", required)
                .replace("%time%", played)
                .replace("{time}", played)
                .replace("%cost%", cost)
                .replace("{cost}", cost)
                .replace("%rank%", rank)
                .replace("{rank}", rank);
        return PlaceholderApiUtil.applyString(playerRef, resolved);
    }
}
