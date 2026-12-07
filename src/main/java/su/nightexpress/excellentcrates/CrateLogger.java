package su.nightexpress.excellentcrates;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import su.nightexpress.excellentcrates.api.crate.Reward;
import su.nightexpress.excellentcrates.config.Config;
import su.nightexpress.excellentcrates.crate.impl.Crate;
import su.nightexpress.nightcore.util.text.NightMessage;

import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

public class CrateLogger {

    private final CratesPlugin plugin;
    private final DateTimeFormatter formatter;
    private final ArrayBlockingQueue<String> pending = new ArrayBlockingQueue<>(8192);
    private final ScheduledTask writer;
    private final Path path;

    public CrateLogger(@NotNull CratesPlugin plugin) {
        this.plugin = plugin;
        this.formatter = DateTimeFormatter.ofPattern(Config.LOGS_DATE_FORMAT.get());
        this.path = plugin.getDataFolder().toPath().resolve(Config.FILE_LOGS);
        this.writer = plugin.getServer().getAsyncScheduler().runAtFixedRate(plugin, task -> this.flush(), 1, 1, TimeUnit.SECONDS);
    }

    public void logReward(@NotNull Player player, @NotNull Reward reward) {
        Crate crate = reward.getCrate();

        String text = player.getName() + " won " + reward.getName() +
            " (ID: " + reward.getId() + ", Weight: " + reward.getWeight() + ")" +
            " from " + crate.getName() + " (ID: " + crate.getId() + ")";

        this.log(text);
    }

    private void log(@NotNull String text) {
        if (!Config.LOGS_TO_CONSOLE.get() && !Config.LOGS_TO_FILE.get()) return;

        text = NightMessage.stripTags(text);

        if (Config.LOGS_TO_CONSOLE.get()) {
            this.plugin.info(text);
        }
        if (Config.LOGS_TO_FILE.get()) {
            String line = "[" + LocalDateTime.now().format(this.formatter) + "] " + text;
            if (!this.pending.offer(line)) this.plugin.warn(line);
        }
    }

    private synchronized void flush() {
        if (this.pending.isEmpty()) return;
        try (BufferedWriter out = Files.newBufferedWriter(this.path, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            for (int i = this.pending.size(); i > 0; --i) {
                String line = this.pending.peek();
                if (line == null) break;
                out.write(line);
                out.newLine();
                this.pending.remove();
            }
        }
        catch (IOException exception) {
            this.plugin.getLogger().log(java.util.logging.Level.WARNING, "Could not write crate reward log", exception);
        }
    }

    public void close() {
        this.writer.cancel();
        this.flush();
    }
}
