package laboratory;

import org.bukkit.Bukkit;
import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import su.nightexpress.excellentcrates.CratesAPI;
import su.nightexpress.excellentcrates.api.event.CrateObtainRewardEvent;
import su.nightexpress.excellentcrates.crate.impl.Crate;
import su.nightexpress.excellentcrates.crate.reward.impl.ItemReward;
import su.nightexpress.excellentcrates.util.ItemHelper;

import java.util.List;

/** Test instrumentation only, loaded by the isolated loopback test server. */
public final class CrateLabProbe extends JavaPlugin implements Listener {
    @Override
    public void onEnable() {
        if (!"127.0.0.1".equals(getServer().getIp())) throw new IllegalStateException("Loopback laboratory required");
        getServer().getPluginManager().registerEvents(this, this);
    }

    @EventHandler
    public void onReward(CrateObtainRewardEvent event) {
        getLogger().info("AWARD " + event.getPlayer().getName() + " " + event.getCrate().getId()
            + " owned=" + Bukkit.isOwnedByCurrentRegion(event.getPlayer()));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length < 2) return false;
        if (args[0].equals("mark")) {
            getLogger().info("MARK " + args[1] + " global=" + Bukkit.isGlobalTickThread());
            return true;
        }
        if (args[0].equals("seed")) {
            Crate crate = CratesAPI.getCrateManager().getCrateById("items");
            ItemReward reward = (ItemReward) crate.getReward("award");
            var diamond = ItemHelper.vanilla(new ItemStack(Material.DIAMOND));
            reward.setItems(List.of(diamond));
            reward.setPreview(diamond);
            crate.markDirty();
            getLogger().info("SEEDED");
            return true;
        }
        Player player = Bukkit.getPlayerExact(args[1]);
        if (player == null) return false;
        if (args[0].equals("papi")) {
            Bukkit.getAsyncScheduler().runNow(this, task -> {
                String value = PlaceholderAPI.setPlaceholders(player, "%excellentcrates_keys_items%");
                getLogger().info("ASYNC_PLACEHOLDER " + args[1] + " [" + value + "]");
            });
            return true;
        }
        if (args[0].equals("flush")) {
            var plugin = CratesAPI.getPlugin();
            var user = plugin.getUserManager().getLoaded(player.getUniqueId());
            Bukkit.getAsyncScheduler().runNow(this, task -> {
                long start = System.nanoTime();
                getLogger().info("SQL_BEGIN");
                plugin.getDataHandler().saveUsersFully(List.of(user));
                getLogger().info("SQL_END " + ((System.nanoTime() - start) / 1_000_000L));
            });
            return true;
        }
        player.getScheduler().run(this, task -> {
            switch (args[0]) {
                case "state" -> {
                    var plugin = CratesAPI.getPlugin();
                    var user = plugin.getUserManager().getOrFetch(player);
                    int physical = plugin.getKeyManager().getKeysAmount(player, plugin.getKeyManager().getKeyById("physical"));
                    int diamonds = 0;
                    int boxes = 0;
                    for (ItemStack stack : player.getInventory().getContents()) {
                        if (stack != null && plugin.getCrateManager().getCrateByItem(stack) == plugin.getCrateManager().getCrateById("currency")) boxes += stack.getAmount();
                        if (stack != null && stack.getType() == Material.DIAMOND) diamonds += stack.getAmount();
                    }
                    getLogger().info("STATE " + player.getName() + " " + args[2] + " v=" + user.countKeys("virtual")
                        + " p=" + physical + " diamonds=" + diamonds + " opens=" + user.getCrateData(args[2]).getOpenings()
                        + " busy=" + plugin.getOpeningManager().isOpening(player) + " world=" + player.getWorld().getName()
                        + " x=" + player.getLocation().getBlockX() + " owned=" + Bukkit.isOwnedByCurrentRegion(player) + " xp=" + player.getLevel() + " boxes=" + boxes);
                }
                case "hand" -> {
                    var item = player.getInventory().getItemInMainHand();
                    var crate = CratesAPI.getCrateManager().getCrateByItem(item);
                    getLogger().info("HAND " + player.getName() + " " + item.getType() + " " + (crate == null ? "none" : crate.getId()));
                }
                case "surface" -> {
                    var block = player.getLocation().getBlock().getRelative(0, 0, 2);
                    block.setType(Material.STONE);
                    getLogger().info("SURFACE " + player.getName() + " " + block.getX() + " " + block.getY() + " " + block.getZ());
                }
                case "xp" -> player.setLevel(10);
                case "block" -> {
                    var block = player.getLocation().getBlock().getRelative(0, 0, 2);
                    block.setType(Material.BARREL);
                    Crate crate = CratesAPI.getCrateManager().getCrateById(args[2]);
                    crate.addBlockPosition(block.getLocation());
                    crate.recreateHologram();
                    crate.markDirty();
                    getLogger().info("BLOCK " + player.getName() + " " + block.getX() + " " + block.getY() + " " + block.getZ());
                }
                case "move" -> {
                    World world = Bukkit.getWorld(args[2]);
                    Location target = new Location(world, Integer.parseInt(args[3]) + .5, Integer.parseInt(args[4]), .5);
                    player.teleportAsync(target).whenComplete((ok, ex) -> getLogger().info("MOVED " + args[1] + " " + ok));
                }
                default -> throw new IllegalArgumentException(args[0]);
            }
        }, null);
        return true;
    }
}
