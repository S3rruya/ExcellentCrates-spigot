package su.nightexpress.excellentcrates.user;

import org.jetbrains.annotations.NotNull;
import org.bukkit.entity.Player;
import java.util.function.Consumer;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.data.DataHandler;
import su.nightexpress.nightcore.db.AbstractUserManager;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class UserManager extends AbstractUserManager<CratesPlugin, CrateUser> {

    public UserManager(@NotNull CratesPlugin plugin, @NotNull DataHandler dataHandler) {
        super(plugin, dataHandler);
    }

    @Override
    public void manageUser(@NotNull String name, @NotNull Consumer<CrateUser> action) {
        super.manageUser(name, user -> {
            Player player = user == null ? null : user.getPlayer();
            if (player == null) {
                action.accept(user);
                return;
            }
            if (org.bukkit.Bukkit.isOwnedByCurrentRegion(player)) {
                action.accept(user);
                return;
            }
            Runnable retired = () -> {
                if (this.plugin.isEnabled()) this.plugin.getServer().getAsyncScheduler().runDelayed(this.plugin,
                    task -> this.plugin.getUserManager().manageUser(name, action), 100, java.util.concurrent.TimeUnit.MILLISECONDS);
            };
            if (!player.getScheduler().execute(this.plugin, () -> action.accept(this.getLoaded(player.getUniqueId())), retired, 1L)) retired.run();
        });
    }

    @Override
    public void saveLoaded() {
        // nightcore's base shutdown writes identity columns only. Flush pending crate balances first.
        List<CrateUser> dirty = new ArrayList<>();
        List<CrateUser> clean = new ArrayList<>();
        for (CrateUser user : this.getLoaded()) {
            if (user.isAutoSavePlanned()) dirty.add(user);
            else clean.add(user);
        }
        if (!dirty.isEmpty()) this.plugin.getDataHandler().saveUsersFully(dirty);
        if (!clean.isEmpty()) this.plugin.getDataHandler().saveUsersCommons(clean);
    }

    @Override
    public void save(@NotNull CrateUser user) {
        user.markChanged();
        super.save(user);
    }

    @Override
    @NotNull
    public CrateUser create(@NotNull UUID uuid, @NotNull String name) {
        return new CrateUser(uuid, name);
    }
}
