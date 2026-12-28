package me.stolyy.heroes.game;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * In-memory scoreboard of each player's last finished game, for the clickable full-stats line under the
 * end-of-game recap ({@code /gamestats}). Only players who were still in the game when it ended get an
 * entry; a newer game replaces it, and it is dropped {@link #RETENTION_MS} after that game ended.
 * Nothing is persisted: the match log is the permanent record.
 */
public final class LastGameStats {

    /** How long a finished game stays viewable. */
    public static final long RETENTION_MS = TimeUnit.MINUTES.toMillis(30);

    /** One participant's line: what {@link GamePlayer} tracked for them. */
    public record Row(UUID uuid, String name, TeamColor team, String hero, boolean bot, boolean leftEarly,
                      int kills, int deaths, double damageDealt, double damageTaken,
                      double voidDamageDealt, double voidDamageTaken, Map<String, Double> damageByAbility) {}

    public record Snapshot(long endedAt, String mode, String map, long durationMs,
                           @Nullable TeamColor winner, List<Row> rows) {}

    private static final Map<UUID, Snapshot> lastByPlayer = new HashMap<>();

    private LastGameStats() {}

    /** Snapshots {@code game} at its end for every human participant who finished it. */
    static void record(Game game, @Nullable Team winner) {
        long now = System.currentTimeMillis();
        prune(now);

        List<Row> rows = new ArrayList<>();
        List<UUID> finishers = new ArrayList<>();
        for (Map.Entry<UUID, GamePlayer> entry : game.getGamePlayers().entrySet()) {
            GamePlayer gamePlayer = entry.getValue();
            TeamColor team = game.originalColor(entry.getKey());
            if (team == null || team == TeamColor.SPECTATOR) continue;
            rows.add(new Row(entry.getKey(), game.participantName(gamePlayer), team, gamePlayer.currentHeroName(),
                    gamePlayer.isBot(), gamePlayer.leftEarly(), gamePlayer.kills(), gamePlayer.deaths(),
                    gamePlayer.damageDealt(), gamePlayer.damageTaken(), gamePlayer.voidDamageDealt(),
                    gamePlayer.voidDamageTaken(), Map.copyOf(gamePlayer.damageByAbility())));
            if (!gamePlayer.isBot() && !gamePlayer.leftGame()) finishers.add(entry.getKey());
        }
        rows.sort(Comparator.comparing(Row::team).thenComparing(Comparator.comparingInt(Row::kills).reversed()));

        Snapshot snapshot = new Snapshot(now, game.gameMode().displayName(), game.settings().map().name(),
                game.durationMs(), winner == null ? null : winner.color(), List.copyOf(rows));
        for (UUID uuid : finishers) {
            lastByPlayer.put(uuid, snapshot);
        }
    }

    /** The last game {@code player} finished within the retention window, or null when there is none. */
    public static @Nullable Snapshot lastFor(UUID player) {
        prune(System.currentTimeMillis());
        return lastByPlayer.get(player);
    }

    private static void prune(long now) {
        lastByPlayer.values().removeIf(snapshot -> now - snapshot.endedAt() > RETENTION_MS);
    }
}
