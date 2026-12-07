package su.nightexpress.excellentcrates.hologram;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.config.Config;
import su.nightexpress.excellentcrates.crate.impl.Crate;
import su.nightexpress.excellentcrates.hologram.entity.FakeDisplay;
import su.nightexpress.excellentcrates.hologram.entity.FakeEntity;
import su.nightexpress.excellentcrates.hologram.entity.FakeEntityGroup;
import su.nightexpress.excellentcrates.hologram.handler.HologramPacketsHandler;
import su.nightexpress.excellentcrates.hologram.handler.HologramProtocolHandler;
import su.nightexpress.excellentcrates.hologram.listener.HologramListener;
import su.nightexpress.excellentcrates.hooks.HookId;
import su.nightexpress.excellentcrates.util.pos.WorldPos;
import su.nightexpress.nightcore.manager.AbstractManager;
import su.nightexpress.nightcore.util.LocationUtil;
import su.nightexpress.nightcore.util.Plugins;
import su.nightexpress.nightcore.util.placeholder.Replacer;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class HologramManager extends AbstractManager<CratesPlugin> {

    private final Map<String, FakeDisplay> displayMap;

    private volatile HologramHandler handler;

    public HologramManager(@NotNull CratesPlugin plugin) {
        super(plugin);
        this.displayMap = new ConcurrentHashMap<>();
    }

    @Override
    protected void onLoad() {
        if (this.detectHandler()) {
            this.addListener(new HologramListener(this.plugin, this));

            this.addTask(this::tickHolograms, Config.CRATE_HOLOGRAM_UPDATE_INTERVAL.get());
        }
    }

    @Override
    protected void onShutdown() {
        if (!org.bukkit.Bukkit.isStopping()) this.displayMap.values().forEach(this::discard);
        this.displayMap.clear();

        this.handler = null;
    }

    private boolean detectHandler() {
        if (Plugins.isInstalled(HookId.PACKET_EVENTS)) {
            this.handler = new HologramPacketsHandler();
        }
        else if (Plugins.isInstalled(HookId.PROTOCOL_LIB)) {
            this.handler = new HologramProtocolHandler();
        }
        else {
            this.plugin.warn("*".repeat(25));
            this.plugin.warn("You have no packet library plugins installed for the Holograms feature to work.");
            this.plugin.warn("Please install one of the following plugins to enable crate holograms: " + HookId.PACKET_EVENTS + " or " + HookId.PROTOCOL_LIB);
            this.plugin.warn("*".repeat(25));
        }

        return this.hasHandler();
    }

    private void tickHolograms() {
        this.plugin.getCrateManager().getCrates().forEach(crate -> {
            if (!crate.isHologramEnabled()) return;

            this.render(crate);
        });
    }

    public boolean hasHandler() {
        return this.handler != null;
    }

    @Nullable
    private FakeDisplay getDisplay(@NotNull Crate crate) {
        return this.displayMap.get(crate.getId());
    }

    public void disableBlockHologram(@NotNull Crate crate, @NotNull WorldPos blockPos) {
        this.toggleBlockHologram(crate, blockPos, false);
    }

    public void enableBlockHologram(@NotNull Crate crate, @NotNull WorldPos blockPos) {
        this.toggleBlockHologram(crate, blockPos, true);
    }

    private void toggleBlockHologram(@NotNull Crate crate, @NotNull WorldPos blockPos, boolean enabled) {
        FakeDisplay display = this.getDisplay(crate);
        if (display == null) return;

        FakeEntityGroup group = display.getGroup(blockPos);
        if (group == null) return;

        group.setDisabled(!enabled);

        if (group.isDisabled()) {
            this.discard(group);
        }
        else {
            this.render(crate);
        }
    }



    public void removeForViewer(@NotNull Player player) {
        this.displayMap.values().forEach(display -> this.removeForViewer(player, display));
    }

    public void removeForViewer(@NotNull Player player, @NotNull FakeDisplay display) {
        display.getGroups().forEach(group -> this.removeForViewer(player, group));
    }

    public void removeForViewer(@NotNull Player player, @NotNull FakeEntityGroup group) {
        if (!group.getViewerIds().remove(player.getUniqueId())) return;
        HologramHandler packets = this.handler;
        if (packets != null) packets.sendDestroyEntityPacket(player, group.getEntityIDs());
    }



    public void discard(@NotNull Crate crate) {
        FakeDisplay display = this.displayMap.remove(crate.getId());
        if (display == null) return;

        this.discard(display);
    }

    public void discard(@NotNull FakeDisplay display) {
        display.getGroups().forEach(this::discard);
    }

    public void discard(@NotNull FakeEntityGroup group) {
        HologramHandler packets = this.handler;
        if (packets == null || group.getViewerIds().isEmpty()) return;
        Set<Integer> ids = group.getEntityIDs();
        for (UUID id : Set.copyOf(group.getViewerIds())) {
            if (!group.getViewerIds().remove(id)) continue;
            Player viewer = this.plugin.getServer().getPlayer(id);
            if (viewer != null && this.plugin.isEnabled()) {
                this.plugin.runOwned(viewer, () -> packets.sendDestroyEntityPacket(viewer, ids));
            }
        }
    }



    public void render(@NotNull Crate crate) {
        this.createIfAbsent(crate);

        FakeDisplay display = this.getDisplay(crate);
        if (display == null) return;

        List<String> text = Replacer.create().replace(crate.replacePlaceholders()).apply(crate.getHologramText().reversed());
        if (text.isEmpty()) return;

        double heightOffset = crate.getHologramYOffset() + 0.2;
        double lineGap = Config.CRATE_HOLOGRAM_LINE_GAP.get();
        double distance = Config.CRATE_EFFECTS_VISIBILITY_DISTANCE.get();

        for (FakeEntityGroup group : display.getGroups()) {
            if (group.isDisabled()) continue;

            WorldPos blockPosition = group.getBlockPosition();
            Location location = blockPosition.toLocation();

            if (location == null || !blockPosition.isChunkLoaded()) {
                this.discard(group);
                continue;
            }

            this.plugin.runOwned(location, () -> this.renderGroup(crate, display, group, location, text, heightOffset, lineGap, distance));
        }
    }

    private void renderGroup(@NotNull Crate crate, @NotNull FakeDisplay display, @NotNull FakeEntityGroup group, @NotNull Location location, @NotNull List<String> text,
                             double heightOffset, double lineGap, double distance) {
        if (this.getDisplay(crate) != display || group.isDisabled() || !this.hasHandler() || !location.isChunkLoaded()) return;

        if (group.getEntities().isEmpty()) {
            double height = location.getBlock().getBoundingBox().getHeight() / 2D + heightOffset;
            Location origin = LocationUtil.setCenter3D(location.clone());

            for (int index = 0; index < text.size(); index++) {
                group.addEntity(FakeEntity.create(origin.clone().add(0, height + lineGap * index, 0)));
            }
        }

        Set<Player> tracking = new HashSet<>(location.getWorld().getPlayersSeeingChunk(location.getBlockX() >> 4, location.getBlockZ() >> 4));
        for (UUID id : group.getViewerIds()) {
            Player viewer = this.plugin.getServer().getPlayer(id);
            if (viewer == null) group.removeViewer(id);
            else if (!tracking.contains(viewer)) this.plugin.runOwned(viewer, () -> this.removeForViewer(viewer, group));
        }
        for (Player viewer : tracking) {
            this.plugin.runOwned(viewer, () -> {
                HologramHandler packets = this.handler;
                if (packets == null || this.getDisplay(crate) != display || group.isDisabled()) return;
                if (viewer.getWorld() != location.getWorld() || viewer.getLocation().distanceSquared(location) > distance * distance) {
                    this.removeForViewer(viewer, group);
                    return;
                }
                boolean spawn = !group.isViewer(viewer);
                List<String> lines = Replacer.create().replacePlaceholderAPI(viewer).apply(text);
                List<FakeEntity> entities = group.getEntities();
                for (int i = 0; i < entities.size(); i++) {
                    packets.sendHologramPackets(viewer, entities.get(i), spawn, i < lines.size() ? lines.get(i) : "");
                }
                group.addViewer(viewer);
            });
        }
    }

    private void createIfAbsent(@NotNull Crate crate) {
        if (!this.hasHandler()) return;
        if (crate.getHologramText().isEmpty()) return;

        this.displayMap.computeIfAbsent(crate.getId(), crateId -> {
            FakeDisplay display = new FakeDisplay();
            crate.getBlockPositions().forEach(display::getGroupOrCreate);
            return display;
        });
    }
}
