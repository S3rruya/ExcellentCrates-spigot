package su.nightexpress.excellentcrates.opening;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.api.cost.CostEntry;
import su.nightexpress.excellentcrates.api.opening.Opening;
import su.nightexpress.excellentcrates.crate.cost.entry.impl.EcoCostEntry;
import su.nightexpress.excellentcrates.crate.cost.entry.impl.KeyCostEntry;
import su.nightexpress.excellentcrates.data.crate.UserCrateData;
import su.nightexpress.excellentcrates.user.CrateUser;
import su.nightexpress.nightcore.integration.currency.EconomyBridge;
import su.nightexpress.nightcore.util.Players;

import java.util.Base64;

/** Restitution stored with the user when Folia has already halted its region schedulers. */
public record InterruptedOpening(String kind, String id, double amount, int index, String provider) {
    static void defer(CratesPlugin plugin, Opening opening) {
        if (!opening.isRunning()) return;
        CrateUser user = plugin.getUserManager().getOrFetch(opening.getPlayer().getUniqueId());
        UserCrateData data = user.getCrateData(opening.getCrate());
        if (opening.getCost() != null) {
            var cost = opening.getCost();
            var entries = cost.getEntries();
            for (int i = 0; i < entries.size(); i++) {
                CostEntry entry = entries.get(i);
                if (entry instanceof KeyCostEntry key) {
                    user.addKeysOnHold(key.getKeyId(), key.getAmount());
                }
                else if (entry instanceof EcoCostEntry eco) {
                    data.addRefund(new InterruptedOpening("currency", eco.getCurrencyId(), eco.getAmount(), 0, ""));
                }
                else {
                    data.addRefund(new InterruptedOpening("addon", cost.getId(), 0, i, entry.getType().getId()));
                }
            }
        }
        if (opening.getSource().hasItem()) {
            String item = Base64.getEncoder().encodeToString(opening.getCrate().getItemStack().serializeAsBytes());
            data.addRefund(new InterruptedOpening("item", item, 0, 0, ""));
        }
        plugin.getUserManager().save(user);
    }

    public boolean deliver(CratesPlugin plugin, Player player, String crateId) {
        switch (this.kind) {
            case "item" -> Players.addItem(player, ItemStack.deserializeBytes(Base64.getDecoder().decode(this.id)));
            case "currency" -> {
                if (!EconomyBridge.initialized()) return false;
                var currency = EconomyBridge.api().currency(this.id);
                if (currency.isEmpty()) return false;
                currency.get().deposit(player, this.amount);
            }
            case "addon" -> {
                var crate = plugin.getCrateManager().getCrateById(crateId);
                var cost = crate == null ? null : crate.getCost(this.id);
                if (cost == null || this.index < 0 || this.index >= cost.getEntries().size()) return false;
                var entry = cost.getEntries().get(this.index);
                if (!entry.getType().getId().equals(this.provider) || !entry.isValid()) return false;
                entry.refund(player);
            }
            default -> { return false; }
        }
        return true;
    }
}
