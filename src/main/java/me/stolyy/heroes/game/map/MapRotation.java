package me.stolyy.heroes.game.map;

import me.stolyy.heroes.util.GameConfigManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The one random map picker. Plain uniform picks let the same couple of maps repeat, so a map
 * that was just picked drops to {@code map-rotation.recent-weight} and climbs linearly back to
 * full weight over the next {@code map-rotation.recovery-picks} picks. History is server-wide
 * and in memory only; every pick is recorded, rerolls included.
 */
public final class MapRotation {

    private static final Map<String, Long> lastPickedAt = new HashMap<>();
    private static long picks;

    private MapRotation() {}

    /** Picks one map from {@code candidates}, weighted away from recent picks, and records it. */
    public static GameMap pick(Collection<GameMap> candidates) {
        if (candidates.isEmpty()) {
            throw new IllegalArgumentException("Cannot pick a map from an empty pool");
        }
        double recentWeight = GameConfigManager.getMapRotationRecentWeight();
        int recoveryPicks = GameConfigManager.getMapRotationRecoveryPicks();
        if (recentWeight <= 0 || recentWeight > 1) {
            throw new IllegalStateException("map-rotation.recent-weight must be in (0, 1], was " + recentWeight);
        }
        if (recoveryPicks < 1) {
            throw new IllegalStateException("map-rotation.recovery-picks must be at least 1, was " + recoveryPicks);
        }

        List<GameMap> maps = new ArrayList<>(candidates);
        double[] weights = new double[maps.size()];
        double total = 0;
        for (int i = 0; i < maps.size(); i++) {
            weights[i] = weight(maps.get(i), recentWeight, recoveryPicks);
            total += weights[i];
        }

        double roll = ThreadLocalRandom.current().nextDouble(total);
        GameMap chosen = maps.getLast();
        for (int i = 0; i < maps.size(); i++) {
            roll -= weights[i];
            if (roll < 0) {
                chosen = maps.get(i);
                break;
            }
        }

        picks++;
        lastPickedAt.put(chosen.name(), picks);
        return chosen;
    }

    // picksAgo is 1 for the most recent pick: it gets recentWeight, and full weight is back at recoveryPicks + 1.
    private static double weight(GameMap map, double recentWeight, int recoveryPicks) {
        Long at = lastPickedAt.get(map.name());
        if (at == null) return 1.0;
        long picksAgo = picks - at + 1;
        double recovered = Math.min(1.0, (picksAgo - 1) / (double) recoveryPicks);
        return recentWeight + (1.0 - recentWeight) * recovered;
    }
}
