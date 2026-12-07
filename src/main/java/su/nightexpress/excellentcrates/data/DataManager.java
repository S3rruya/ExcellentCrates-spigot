package su.nightexpress.excellentcrates.data;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.api.crate.Reward;
import su.nightexpress.excellentcrates.config.Config;
import su.nightexpress.excellentcrates.crate.impl.Crate;
import su.nightexpress.excellentcrates.data.crate.GlobalCrateData;
import su.nightexpress.excellentcrates.crate.reward.RewardKey;
import su.nightexpress.excellentcrates.data.reward.RewardData;
import su.nightexpress.nightcore.manager.AbstractManager;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class DataManager extends AbstractManager<CratesPlugin> {

    private volatile Map<String, GlobalCrateData> crateDataMap;
    private volatile Map<RewardKey, RewardData> rewardLimitMap;

    private volatile boolean dataLoaded;
    private final Object storage = new Object();
    private long claimVersion;
    private long crateVersion;
    private final AtomicBoolean newRowsQueued = new AtomicBoolean();
    private volatile boolean closed;

    public void recordLimitChange() {
        // Called under the same short monitor as reward claims and publication of DB snapshots.
        this.claimVersion++;
    }

    public DataManager(@NotNull CratesPlugin plugin) {
        super(plugin);
        this.crateDataMap = new ConcurrentHashMap<>();
        this.rewardLimitMap = new ConcurrentHashMap<>();
    }

    @Override
    protected void onLoad() {
        this.plugin.runTaskAsync(this::loadData);

        this.addAsyncTask(this::saveCrateDatas, Config.DATA_CRATE_DATA_SAVE_INTERVAL.get());
        this.addAsyncTask(this::saveRewardLimits, Config.DATA_REWARD_LIMITS_SAVE_INTERVAL.get());
    }

    @Override
    protected void onShutdown() {
        this.closed = true;
        this.saveData();
        this.crateDataMap.clear();
        this.rewardLimitMap.clear();
        this.dataLoaded = false;
    }

    public void saveData() {
        this.saveCrateDatas();
        this.saveRewardLimits();
    }

    public void saveCrateDatas() {
        synchronized (this.storage) {
            this.flush(this.crateDataMap.values(), this.plugin.getDataHandler()::writeCrateRows);
        }
    }

    public void saveRewardLimits() {
        synchronized (this.storage) {
            this.flush(this.rewardLimitMap.values(), this.plugin.getDataHandler()::writeLimitRows);
        }
    }

    @FunctionalInterface
    private interface RowWriter<T> {
        void write(Collection<T> rows) throws SQLException;
    }

    private <T extends StoredRow> void flush(Collection<T> rows, RowWriter<T> writer) {
        Map<T, Long> versions = new HashMap<>();
        for (T row : rows) {
            if (row.needsWrite()) versions.put(row, row.revision());
        }
        if (versions.isEmpty()) return;
        try {
            writer.write(versions.keySet());
            versions.forEach(StoredRow::committed);
        }
        catch (SQLException ex) {
            this.plugin.getLogger().log(java.util.logging.Level.WARNING, "Could not save crate state. The batch remains pending.", ex);
        }
    }

    private void scheduleNewRows() {
        if (this.newRowsQueued.compareAndSet(false, true)) {
            this.plugin.runTaskAsync(() -> {
                this.newRowsQueued.set(false);
                if (!this.closed) this.saveData();
            });
        }
    }

    public void loadData() {
        try {
            this.loadCrateDatas();
            this.loadRewardLimits();
            this.dataLoaded = !this.closed;
        }
        catch (IllegalStateException failure) {
            if (this.closed) return;
            this.plugin.getLogger().log(java.util.logging.Level.WARNING, "Crate state is unavailable; retrying in five seconds.", failure);
            this.plugin.getServer().getAsyncScheduler().runDelayed(this.plugin, task -> {
                if (!this.closed) this.loadData();
            }, 5, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    public void loadCrateDatas() {
        synchronized (this.storage) {
            long version;
            synchronized (this) { version = this.crateVersion; }
            Map<String, GlobalCrateData> rows = new ConcurrentHashMap<>();
            for (GlobalCrateData row : this.plugin.getDataHandler().loadCrateDatas()) rows.put(row.getCrateId(), row);
            this.crateDataMap.forEach((key, row) -> {
                if (row.isDirty()) rows.put(key, row);
            });
            synchronized (this) {
                if (this.crateVersion == version) this.crateDataMap = rows;
            }
        }
    }

    public void loadRewardLimits() {
        synchronized (this.storage) {
            long version;
            synchronized (this) { version = this.claimVersion; }
            Map<RewardKey, RewardData> rows = new ConcurrentHashMap<>();
            this.plugin.getDataHandler().loadRewardLimits().forEach(limit -> rows.put(getRewardKey(limit), limit));
            this.rewardLimitMap.forEach((key, row) -> {
                if (row.isSaveRequired()) rows.put(key, row);
            });
            synchronized (this) {
                // Publish in constant time. A concurrent win leaves the current view intact until the next sync.
                if (this.claimVersion == version) this.rewardLimitMap = rows;
            }
        }
    }

    public synchronized void recordOpener(@NotNull Crate crate, @NotNull Player player) {
        GlobalCrateData row = this.getCrateDataOrCreate(crate);
        row.setLatestOpener(player);
        row.setDirty(true);
        this.crateVersion++;
    }

    public synchronized void recordReward(@NotNull Reward reward) {
        GlobalCrateData row = this.getCrateDataOrCreate(reward.getCrate());
        row.setLatestReward(reward);
        row.setDirty(true);
        this.crateVersion++;
    }

    public void handleSynchronization() {
        if (!this.isDataLoaded()) return;

        if (Config.isCrateDataSynchronized()) {
            this.loadCrateDatas();
        }
        if (Config.isRewardLimitsSynchronized()) {
            this.loadRewardLimits();
        }
    }

    public void handleCrateRemoval(@NotNull Crate crate) {
        if (Config.isCrateDataSynchronized()) {
            this.deleteCrateData(crate);
        }
        if (Config.isRewardLimitsSynchronized()) {
            this.deleteRewardLimits(crate);
        }
    }

    public void handleRewardRemoval(@NotNull Reward reward) {
        if (Config.isRewardLimitsSynchronized()) {
            this.deleteRewardLimits(reward);
        }
    }



    public boolean isDataLoaded() {
        return this.dataLoaded;
    }

    @NotNull
    public Set<GlobalCrateData> getCrateDatas() {
        return new HashSet<>(this.crateDataMap.values());
    }

    @Nullable
    public GlobalCrateData getCrateData(@NotNull String crateId) {
        return this.crateDataMap.get(crateId.toLowerCase());
    }

    @NotNull
    public synchronized GlobalCrateData getCrateDataOrCreate(@NotNull Crate crate) {
        GlobalCrateData data = this.getCrateData(crate.getId());
        if (data != null) return data;

        GlobalCrateData fresh = GlobalCrateData.create(crate);
        fresh.markNew();
        GlobalCrateData existing = this.crateDataMap.putIfAbsent(fresh.getCrateId(), fresh);
        if (existing != null) return existing;
        this.crateVersion++;
        this.scheduleNewRows();
        return fresh;
    }

    public synchronized void deleteCrateData(@NotNull Crate crate) {
        this.crateVersion++;
        this.plugin.runTaskAsync(() -> this.plugin.getDataHandler().deleteCrateData(crate));
        this.crateDataMap.remove(crate.getId());
    }



    @NotNull
    public synchronized RewardData getRewardLimitOrCreate(@NotNull Reward reward, @Nullable Player player) {
        RewardData limit = this.getRewardLimit(reward, player);
        if (limit != null) return limit;

        RewardData fresh = RewardData.create(reward, player);
        fresh.markNew();
        RewardData existing = this.rewardLimitMap.putIfAbsent(getRewardKey(fresh), fresh);
        if (existing != null) return existing;

        this.claimVersion++;
        this.scheduleNewRows();
        return fresh;
    }

    @Nullable
    public RewardData getRewardLimit(@NotNull Reward reward, @Nullable Player player) {
        RewardKey key = getRewardKey(reward, player);
        return this.rewardLimitMap.get(key);
    }

    @NotNull
    public Set<RewardData> getRewardLimits() {
        return new HashSet<>(this.rewardLimitMap.values());
    }

    public synchronized void deleteRewardLimit(@NotNull RewardData limit) {
        this.claimVersion++;
        this.plugin.runTaskAsync(() -> this.plugin.getDataHandler().deleteRewardLimit(limit));
        this.rewardLimitMap.remove(getRewardKey(limit));
    }

    public synchronized void deleteRewardLimits(@NotNull Crate crate) {
        this.claimVersion++;
        String crateId = crate.getId();

        this.plugin.runTaskAsync(() -> this.plugin.getDataHandler().deleteRewardLimits(crate));
        this.rewardLimitMap.keySet().removeIf(key -> key.crateId().equalsIgnoreCase(crateId));
    }

    public synchronized void deleteRewardLimits(@NotNull Reward reward) {
        this.claimVersion++;
        String crateId = reward.getCrate().getId();
        String rewardId = reward.getId();

        this.plugin.runTaskAsync(() -> this.plugin.getDataHandler().deleteRewardLimits(reward));
        this.rewardLimitMap.keySet().removeIf(key -> key.crateId().equalsIgnoreCase(crateId) && key.rewardId().equalsIgnoreCase(rewardId));
    }

    public synchronized void deleteRewardLimits(@NotNull UUID playerId) {
        this.claimVersion++;
        String holder = playerId.toString();

        this.plugin.runTaskAsync(() -> this.plugin.getDataHandler().deleteRewardLimits(playerId));
        this.rewardLimitMap.keySet().removeIf(key -> key.holder().equalsIgnoreCase(holder));
    }



    @NotNull
    public static String getHolder(@NotNull Reward reward, @Nullable Player player) {
        return player == null ? reward.getCrate().getId() : player.getUniqueId().toString();
    }

    @NotNull
    public static RewardKey getRewardKey(@NotNull Reward reward, @Nullable Player player) {
        Crate crate = reward.getCrate();
        String holder = getHolder(reward, player);

        return new RewardKey(holder, crate.getId(), reward.getId());
    }

    @NotNull
    public static RewardKey getRewardKey(@NotNull RewardData limit) {
        return new RewardKey(limit.getHolder(), limit.getCrateId(), limit.getRewardId());
    }
}
