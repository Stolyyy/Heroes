package me.stolyy.heroes.vfx.ui.visual;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.GameMode;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.GameConfigManager;
import org.bukkit.Bukkit;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;

/** Keeps one server health message for staff up to date in the {@code discord.health} webhook's channel. */
public final class DiscordHealth {
    private static final double BYTES_PER_GB = 1024.0 * 1024 * 1024;
    /** Paper reports slightly over 20 while it catches up after a slow tick. */
    private static final double MAX_TPS = 20.0;

    private static final LiveDiscordMessage message =
            new LiveDiscordMessage("health-message-id", DiscordHealth::describe);

    private DiscordHealth() {}

    public static void start() {
        String webhook = GameConfigManager.getDiscordHealthWebhook();
        if (!webhook.isEmpty()) message.start(webhook, GameConfigManager.getDiscordHealthUpdateSeconds());
    }

    public static void shutdown() {
        message.shutdown(GameConfigManager.getDiscordStatusOfflineText());
    }

    private static String describe() {
        double[] tps = Bukkit.getTPS();
        Runtime runtime = Runtime.getRuntime();
        String text = GameConfigManager.getMessageString("discord.health.message");
        for (Map.Entry<String, String> value : Map.ofEntries(
                Map.entry("tps-1m", tps(tps[0])),
                Map.entry("tps-5m", tps(tps[1])),
                Map.entry("tps-15m", tps(tps[2])),
                Map.entry("tick-ms", decimal(Bukkit.getAverageTickTime())),
                Map.entry("memory-used", decimal((runtime.totalMemory() - runtime.freeMemory()) / BYTES_PER_GB)),
                Map.entry("memory-max", decimal(runtime.maxMemory() / BYTES_PER_GB)),
                Map.entry("players", String.valueOf(
                        Bukkit.getOnlinePlayers().stream().filter(Interactions::isRealPlayer).count())),
                Map.entry("matches-1v1", matches(GameMode.ONE_V_ONE)),
                Map.entry("matches-2v2", matches(GameMode.TWO_V_TWO)),
                Map.entry("matches-custom", matches(GameMode.CUSTOM)),
                Map.entry("uptime", uptime()),
                Map.entry("version", Heroes.version()),
                Map.entry("updated", "<t:" + System.currentTimeMillis() / 1000 + ":R>")).entrySet()) {
            text = text.replace("{" + value.getKey() + "}", value.getValue());
        }
        return text;
    }

    private static String matches(GameMode mode) {
        return String.valueOf(GameManager.getActiveGames().stream().filter(game -> game.gameMode() == mode).count());
    }

    private static String uptime() {
        Duration up = Duration.ofMillis(ManagementFactory.getRuntimeMXBean().getUptime());
        String hoursAndMinutes = up.toHoursPart() + "h " + up.toMinutesPart() + "m";
        return up.toDays() > 0 ? up.toDays() + "d " + hoursAndMinutes : hoursAndMinutes;
    }

    private static String tps(double value) {
        return decimal(Math.min(MAX_TPS, value));
    }

    private static String decimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
