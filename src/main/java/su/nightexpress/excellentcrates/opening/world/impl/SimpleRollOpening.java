package su.nightexpress.excellentcrates.opening.world.impl;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import java.util.concurrent.atomic.AtomicReference;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.api.crate.Reward;
import su.nightexpress.excellentcrates.crate.cost.Cost;
import su.nightexpress.excellentcrates.crate.impl.CrateSource;
import su.nightexpress.excellentcrates.opening.OpeningUtils;
import su.nightexpress.excellentcrates.opening.world.WorldOpening;
import su.nightexpress.excellentcrates.util.pos.WorldPos;
import su.nightexpress.nightcore.util.EntityUtil;
import su.nightexpress.nightcore.util.LocationUtil;
import su.nightexpress.nightcore.util.sound.VanillaSound;

public class SimpleRollOpening extends WorldOpening {

    private final int    spinsRequired;
    private final long   spinInterval;
    private final Reward reward;

    private long spinCount;
    private long finishDelay;

    private final AtomicReference<Item> rewardDisplay = new AtomicReference<>();
    private volatile boolean visualsClosed;
    private Location displayLocation;

    public SimpleRollOpening(@NotNull CratesPlugin plugin,
                             @NotNull Player player,
                             @NotNull CrateSource source,
                             @Nullable Cost cost,
                             int spinsRequired,
                             long spinInterval,
                             long finishDelay) {
        super(plugin, player, source, cost);
        this.spinsRequired = spinsRequired;
        this.spinInterval = spinInterval;
        this.finishDelay = finishDelay;

        this.reward = source.getCrate().rollReward(player);
    }

    private void onFirstTick() {
        WorldPos blockPos = this.source.getBlockPos();

        Location center;
        Location blockLocation = blockPos == null ? null : blockPos.toLocation();
        if (blockLocation == null) {
            Location playerLoc = this.player.getEyeLocation().clone();
            Vector direction = playerLoc.getDirection();

            for (int i = 0; i < 3; i++) {
                playerLoc.add(direction);
            }

            center = LocationUtil.setCenter3D(playerLoc);
        }
        else {
            double offset = Math.max(0, this.crate.getHologramYOffset());
            double blockHeight = Bukkit.isOwnedByCurrentRegion(blockLocation) ? blockLocation.getBlock().getBoundingBox().getHeight() : 1D;
            double height = blockHeight + offset;

            center = LocationUtil.setCenter2D(blockLocation).add(0, height, 0);

            this.hideHologram(blockPos);
        }

        this.displayLocation = center;
    }

    @Override
    public long getInterval() {
        return 1L;
    }

    @Override
    public void instaRoll() {
        this.setRefundable(false);
        this.spinCount = this.spinsRequired - 1;
        this.finishDelay = 0L;

        this.spin();

        // Display roll visuals only when instal roll was called in the middle of the opening process to "finish" the visual part.
        if (this.tickCount > 0) {
            this.displayReward();
        }

        this.stop();
    }

    @Override
    protected void onStart() {

    }

    @Override
    protected void onTick() {
        if (this.isSpinsCompleted()) {
            if (this.finishDelay > 0) {
                this.finishDelay--;
            }
            return;
        }

        if (this.tickCount == 0) {
            this.onFirstTick();
            this.setRefundable(false);
        }

        if (this.tickCount % this.spinInterval == 0) {
            this.spin();
            this.displayReward();
        }
    }

    @Override
    protected void onComplete() {

    }

    @Override
    protected void onStop() {
        this.addReward(this.reward);

        this.visualsClosed = true;
        Item display = this.rewardDisplay.getAndSet(null);
        if (display != null) this.plugin.runOwned(display, display::remove);

        WorldPos blockPos = this.source.getBlockPos();
        if (blockPos != null) {
            this.showHologram(blockPos);
        }

        super.onStop();
    }

    @Override
    public boolean isCompleted() {
        return this.isSpinsCompleted() && this.finishDelay <= 0;
    }

    private void spin() {
        this.spinCount++;
    }

    private boolean isSpinsCompleted() {
        return this.spinCount >= this.spinsRequired;
    }

    private void displayReward() {
        if (this.displayLocation == null) return;
        // Roll and resolve player-specific content on the player's owner, then send only visual data.
        boolean finalFrame = this.isSpinsCompleted();
        Reward frame = finalFrame ? this.reward : this.crate.rollReward(this.player);
        ItemStack stack = frame.getPreviewItem().clone();
        String name = frame.getName();
        Location location = this.displayLocation.clone();
        this.plugin.runOwned(location, () -> this.renderFrame(location, stack, name, finalFrame));
    }

    private void renderFrame(Location location, ItemStack stack, String name, boolean finalFrame) {
        if (this.visualsClosed || !location.isChunkLoaded()) return;
        Item display = this.rewardDisplay.get();
        if (display == null) {
            display = location.getWorld().spawn(location, Item.class, item -> {
                item.setItemStack(stack);
                item.setVelocity(new Vector());
                item.setPersistent(false);
                item.setCustomNameVisible(true);
                item.setGravity(false);
                item.setPickupDelay(Integer.MAX_VALUE);
                item.setUnlimitedLifetime(true);
                item.setInvulnerable(true);
                EntityUtil.setCustomName(item, name);
            });
            this.rewardDisplay.set(display);
            // Completion may have raced the regional spawn while its owner was teleporting.
            if (this.visualsClosed) {
                this.rewardDisplay.compareAndSet(display, null);
                display.remove();
                return;
            }
        }
        else {
            Item existing = display;
            this.plugin.runOwned(existing, () -> {
                if (this.visualsClosed || !existing.isValid()) return;
                existing.setItemStack(stack);
                EntityUtil.setCustomName(existing, name);
            });
        }
        VanillaSound.of(Sound.UI_BUTTON_CLICK, 0.5f).play(location);
        VanillaSound.of(Sound.BLOCK_NOTE_BLOCK_BELL, 0.5f).play(location);
        if (finalFrame) {
            VanillaSound.of(Sound.ENTITY_GENERIC_EXPLODE, 0.7f).play(location);
            OpeningUtils.createFirework(location);
        }
    }
}
