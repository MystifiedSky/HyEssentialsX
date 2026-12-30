package xyz.thelegacyvoyage.hyessentialsx.migration;

import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import xyz.thelegacyvoyage.hyessentialsx.models.HomeModel;
import xyz.thelegacyvoyage.hyessentialsx.models.SpawnModel;
import xyz.thelegacyvoyage.hyessentialsx.models.WarpModel;
import xyz.thelegacyvoyage.hyessentialsx.util.Log;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public abstract class ModMigration {

    protected final Path sourceDir;
    protected final String modName;

    protected ModMigration(@Nonnull Path sourceDir, @Nonnull String modName) {
        this.sourceDir = Objects.requireNonNull(sourceDir, "sourceDir");
        this.modName = Objects.requireNonNull(modName, "modName");
    }

    @Nonnull
    public final Path getSourceDir() {
        return sourceDir;
    }

    @Nonnull
    public final String getModName() {
        return modName;
    }

    @Nonnull
    public abstract List<WarpModel> migrateWarps() throws Exception;

    @Nonnull
    public abstract List<HomeEntry> migrateHomes() throws Exception;

    @Nonnull
    public List<SpawnModel> migrateSpawns() throws Exception {
        return Collections.emptyList();
    }


    @Nonnull
    public List<UserEntry> migrateUsers() throws Exception {
        return Collections.emptyList();
    }

    @Nonnull
    protected String resolveWorldName(@Nullable String worldName, @Nullable String worldUuid) {
        String direct = normalize(worldName);
        if (direct != null) {
            return direct;
        }
        UUID uuid = parseUuid(worldUuid);
        if (uuid != null) {
            String resolved = resolveWorldNameByUuid(uuid);
            if (resolved != null) {
                return resolved;
            }
        }
        return defaultWorldName();
    }

    @Nullable
    protected String normalize(@Nullable String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isBlank() ? null : trimmed;
    }

    @Nullable
    protected UUID parseUuid(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    @Nullable
    protected String resolveWorldNameByUuid(@Nonnull UUID uuid) {
        try {
            Map<String, World> worlds = Universe.get().getWorlds();
            if (worlds == null || worlds.isEmpty()) {
                return null;
            }
            for (World world : worlds.values()) {
                if (world == null || world.getWorldConfig() == null) {
                    continue;
                }
                UUID worldId = world.getWorldConfig().getUuid();
                if (uuid.equals(worldId)) {
                    return world.getName();
                }
            }
        } catch (Exception e) {
            Log.warn("[HyEssentialsX] World lookup failed: " + e.getMessage());
        }
        return null;
    }

    @Nonnull
    protected String defaultWorldName() {
        try {
            Map<String, World> worlds = Universe.get().getWorlds();
            if (worlds != null && !worlds.isEmpty()) {
                for (World world : worlds.values()) {
                    if (world != null && world.getName() != null && !world.getName().isBlank()) {
                        return world.getName();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "default";
    }

    public static final class HomeEntry {
        private final UUID playerId;
        private final HomeModel home;

        public HomeEntry(@Nonnull UUID playerId, @Nonnull HomeModel home) {
            this.playerId = Objects.requireNonNull(playerId, "playerId");
            this.home = Objects.requireNonNull(home, "home");
        }

        @Nonnull
        public UUID getPlayerId() {
            return playerId;
        }

        @Nonnull
        public HomeModel getHome() {
            return home;
        }
    }

    static class Extras {
        @com.google.gson.annotations.SerializedName(value="ignoredPlayers",alternate={"ignoredPlayerIds","ignores","ignored"})
        com.google.gson.JsonElement ignored;
        @com.google.gson.annotations.SerializedName(value="kitCooldowns",alternate={"lastKitUse","kitLastUsed"})
        com.google.gson.JsonElement kits;
        com.google.gson.JsonElement ipHistory;

        private static long epoch(com.google.gson.JsonElement value) {
            try {
                long time=value.getAsLong();
                return time<1_000_000_000L?0:time<10_000_000_000L?time*1000:time;
            } catch (RuntimeException invalid) { return 0; }
        }

        int apply(UUID owner,xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel data,int days) {
            int skipped=0;
            long now=System.currentTimeMillis();
            if (ignored!=null && ignored.isJsonArray()) {
                for (var value:ignored.getAsJsonArray()) {
                    try {
                        UUID id=UUID.fromString(value.getAsString());
                        if (!id.equals(owner)) data.addIgnoredPlayer(id);
                    } catch (RuntimeException invalid) { skipped++; }
                }
            } else if (ignored!=null) skipped++;
            if (kits!=null && kits.isJsonObject()) {
                for (var pair:kits.getAsJsonObject().entrySet()) {
                    long date=epoch(pair.getValue());
                    String key=pair.getKey().strip().toLowerCase(java.util.Locale.ROOT);
                    if (date==0 || date>now || key.isEmpty()) { skipped++; continue; }
                    data.getKitCooldowns().merge(key,date,Math::max);
                }
            } else if (kits!=null) skipped++;
            if (days>0 && ipHistory!=null && ipHistory.isJsonObject()) {
                for (var pair:ipHistory.getAsJsonObject().entrySet()) {
                    long date=epoch(pair.getValue());
                    if (date>now || date<now-days*86400000L || !pair.getKey().matches("[0-9A-Fa-f:.]{2,45}")) { skipped++; continue; }
                    String ip=xyz.thelegacyvoyage.hyessentialsx.util.IpUtil.normalizeIp(pair.getKey());
                    var history=data.getIpHistory();
                    if (ip==null || history.size()>=20) { skipped++; continue; }
                    if (history.stream().noneMatch(h -> ip.equals(h.getIp())))
                        history.add(new xyz.thelegacyvoyage.hyessentialsx.models.IpHistoryModel(ip,date));
                }
            } else if (ipHistory!=null) skipped++;
            return skipped;
        }
    }

    public static final class UserEntry {
        Extras extras;
        UserEntry extras(Extras extras) { this.extras=extras; return this; }
        private final UUID playerId;
        private final String name;
        private final Long balance;
        private final Long lastSeenAt;
        private final Long lastJoinAt;
        private final Long playtimeSeconds;

        public UserEntry(@Nonnull UUID playerId,
                         @Nullable String name,
                         @Nullable Long balance,
                         @Nullable Long lastSeenAt,
                         @Nullable Long lastJoinAt,
                         @Nullable Long playtimeSeconds) {
            this.playerId = Objects.requireNonNull(playerId, "playerId");
            this.name = name;
            this.balance = balance;
            this.lastSeenAt = lastSeenAt;
            this.lastJoinAt = lastJoinAt;
            this.playtimeSeconds = playtimeSeconds;
        }

        @Nonnull
        public UUID getPlayerId() {
            return playerId;
        }

        @Nullable
        public String getName() {
            return name;
        }

        @Nullable
        public Long getBalance() {
            return balance;
        }

        @Nullable
        public Long getLastSeenAt() {
            return lastSeenAt;
        }

        @Nullable
        public Long getLastJoinAt() {
            return lastJoinAt;
        }

        @Nullable
        public Long getPlaytimeSeconds() {
            return playtimeSeconds;
        }
    }

    public static final class MigrationResult {
        private final String modName;
        private boolean success;
        private int warpsCount;
        private int homesCount;
        private int spawnsCount;
        private int kitsCount;
        private int usersCount;
        private String errorMessage;
        private final List<String> notices = new ArrayList<>();

        public MigrationResult(@Nonnull String modName) {
            this.modName = modName;
        }

        @Nonnull
        public String getSummary() {
            if (!success) {
                return "[" + modName + " Migration] Failed: " + (errorMessage == null ? "Unknown error" : errorMessage);
            }
            return String.format("[%s Migration] Success - Warps: %d, Homes: %d, Spawns: %d, Kits: %d, Users: %d",
                    modName, warpsCount, homesCount, spawnsCount, kitsCount, usersCount);
        }

        @Nonnull
        public String getModName() {
            return modName;
        }

        public boolean isSuccess() {
            return success;
        }

        public void setSuccess(boolean success) {
            this.success = success;
        }

        public int getWarpsCount() {
            return warpsCount;
        }

        public void setWarpsCount(int warpsCount) {
            this.warpsCount = warpsCount;
        }

        public int getHomesCount() {
            return homesCount;
        }

        public void setHomesCount(int homesCount) {
            this.homesCount = homesCount;
        }

        public int getSpawnsCount() {
            return spawnsCount;
        }

        public void setSpawnsCount(int spawnsCount) {
            this.spawnsCount = spawnsCount;
        }

        public int getKitsCount() {
            return kitsCount;
        }

        public void setKitsCount(int kitsCount) {
            this.kitsCount = kitsCount;
        }

        public int getUsersCount() {
            return usersCount;
        }

        public void setUsersCount(int usersCount) {
            this.usersCount = usersCount;
        }

        @Nullable
        public String getErrorMessage() {
            return errorMessage;
        }

        public void setErrorMessage(@Nullable String errorMessage) {
            this.errorMessage = errorMessage;
        }

        public void addNotice(@Nonnull String notice) {
            String trimmed = notice.trim();
            if (!trimmed.isBlank()) {
                notices.add(trimmed);
            }
        }

        @Nonnull
        public List<String> getNotices() {
            return Collections.unmodifiableList(notices);
        }
    }
}
