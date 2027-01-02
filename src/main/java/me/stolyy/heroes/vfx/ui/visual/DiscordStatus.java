package me.stolyy.heroes.vfx.ui.visual;

import me.stolyy.heroes.game.Game;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.GameMode;
import me.stolyy.heroes.game.GameState;
import me.stolyy.heroes.game.queue.QueueManager;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.DiscordWebhook;
import me.stolyy.heroes.util.GameConfigManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Maintains a single live Discord status message edited in place via webhook, and posts
 * hero-mastery announcements when configured.
 */
public final class DiscordStatus {
    private static final LiveDiscordMessage message = new LiveDiscordMessage(
            "status-message-id", () -> formatStatus(captureSnapshot()));

    private DiscordStatus() {}

    /** Point-in-time player and mode counts captured on the main thread. */
    public record Snapshot(
            List<String> onlinePlayers,
            int oneVOneQueued,
            int oneVOneInGame,
            int twoVTwoQueued,
            int twoVTwoInGame,
            int customInGame
    ) {}

    public static void start() {
        String webhook = GameConfigManager.getDiscordStatusWebhook();
        if (!webhook.isEmpty()) message.start(webhook, GameConfigManager.getDiscordStatusUpdateSeconds());
    }

    public static void shutdown() {
        message.shutdown(GameConfigManager.getDiscordStatusOfflineText());
    }

    /** Captures live real-player online, queue, and match counts on the main thread. */
    public static Snapshot captureSnapshot() {
        List<String> online = Bukkit.getOnlinePlayers().stream()
                .filter(Interactions::isRealPlayer)
                .map(Player::getName)
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();

        int oneVOneQueued = QueueManager.queueSize(GameMode.ONE_V_ONE);
        int twoVTwoQueued = QueueManager.queueSize(GameMode.TWO_V_TWO);
        int oneVOneInGame = 0;
        int twoVTwoInGame = 0;
        for (Game game : GameManager.getActiveGames()) {
            if (game.gameMode() == GameMode.ONE_V_ONE) {
                oneVOneInGame += countRealPlayers(game, false);
            } else if (game.gameMode() == GameMode.TWO_V_TWO) {
                twoVTwoInGame += countRealPlayers(game, false);
            }
        }

        int customInGame = 0;
        for (Game game : GameManager.getLiveGames()) {
            if (game.gameMode() == GameMode.CUSTOM && game.gameState() != GameState.ENDED) {
                customInGame += countRealPlayers(game, true);
            }
        }

        return new Snapshot(online, oneVOneQueued, oneVOneInGame, twoVTwoQueued, twoVTwoInGame, customInGame);
    }

    /** Renders {@code snapshot} into Discord message markdown using {@code messages.yml} templates. */
    public static String formatStatus(Snapshot snapshot) {
        String header = GameConfigManager.getMessageString("discord.status.header")
                .replace("{online}", String.valueOf(snapshot.onlinePlayers().size()));
        String line1v1 = GameConfigManager.getMessageString("discord.status.queue-line")
                .replace("{mode}", "1v1")
                .replace("{queued}", String.valueOf(snapshot.oneVOneQueued()))
                .replace("{ingame}", String.valueOf(snapshot.oneVOneInGame()));
        String line2v2 = GameConfigManager.getMessageString("discord.status.queue-line")
                .replace("{mode}", "2v2")
                .replace("{queued}", String.valueOf(snapshot.twoVTwoQueued()))
                .replace("{ingame}", String.valueOf(snapshot.twoVTwoInGame()));
        String lineCustom = GameConfigManager.getMessageString("discord.status.custom-line")
                .replace("{ingame}", String.valueOf(snapshot.customInGame()));

        StringBuilder sb = new StringBuilder();
        sb.append(header);
        if (!snapshot.onlinePlayers().isEmpty()) {
            String escapedNames = snapshot.onlinePlayers().stream()
                    .map(DiscordWebhook::escapeMarkdown)
                    .collect(Collectors.joining(", "));
            String listLine = GameConfigManager.getMessageString("discord.status.player-list")
                    .replace("{players}", escapedNames);
            sb.append('\n').append(listLine);
        }
        sb.append("\n\n").append(line1v1)
                .append('\n').append(line2v2)
                .append('\n').append(lineCustom);
        return sb.toString();
    }

    /** Posts a hero-mastery announcement to {@code discord.mastery-webhook} if configured. */
    public static void postMastery(String playerName, String heroDisplay, int level) {
        String webhook = GameConfigManager.getDiscordMasteryWebhook();
        if (webhook.isEmpty()) return;
        String text = GameConfigManager.getMessageString("discord.mastery")
                .replace("{player}", DiscordWebhook.escapeMarkdown(playerName))
                .replace("{hero}", DiscordWebhook.escapeMarkdown(heroDisplay))
                .replace("{level}", String.valueOf(level));
        DiscordWebhook.post(webhook, DiscordWebhook.contentPayload(text));
    }

    private static int countRealPlayers(Game game, boolean includeSpectators) {
        int count = 0;
        for (Player p : game.onlinePlayers(includeSpectators)) {
            if (Interactions.isRealPlayer(p)) count++;
        }
        return count;
    }
}
