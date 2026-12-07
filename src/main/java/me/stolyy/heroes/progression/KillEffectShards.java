package me.stolyy.heroes.progression;

import me.stolyy.heroes.progression.SkinShards.Failure;
import me.stolyy.heroes.vfx.killeffect.KillEffects;
import me.stolyy.heroes.vfx.killeffect.KillEffects.KillEffect;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Single source of truth for Kill Effect Shards ({@link KillEffectShardKind}): the pool, forging them from Broken
 * Shards, combining them, and opening them for a kill effect the player has not unlocked. A won effect is owned for
 * good ({@link PlayerStats#ownsKillEffect}), which {@link KillEffects#isUnlocked} honours. They never drop from games.
 */
public final class KillEffectShards {
    /** Broken Shards that forge one Kill Effect Shard. */
    public static final int BROKEN_COST = 10;
    /** Kill Effect Shards that combine into one Hero Kill Effect Shard. */
    public static final int HERO_COST = 2;
    /** Kill Effect Shards that combine into one Chosen Kill Effect Shard. */
    public static final int CHOSEN_COST = 3;

    public record ConsumeResult(@Nullable KillEffect won, Failure failure) {}

    private KillEffectShards() {}

    /**
     * The pool rule: whether a Kill Effect Shard can give {@code effect}. Hero effects and plain general effects are
     * in. Effects behind a milestone, a Smash level, a skin or an every-hero level stay earned, and effects that are
     * ops only (an admin-only or unloaded hero's, or not decided yet) stay out.
     */
    public static boolean inPool(KillEffect effect) {
        return !KillEffects.isAdminOnly(effect) && !KillEffects.hasSpecialUnlock(effect);
    }

    /**
     * Pool effects {@code player} has not earned, in menu registration order. An op has every effect to use but
     * has earned only what a player would have, so their shards work like anyone's.
     */
    public static List<KillEffect> eligible(Player player) {
        List<KillEffect> out = new ArrayList<>();
        for (KillEffect effect : KillEffects.all()) {
            if (inPool(effect) && !KillEffects.hasEarned(player, effect)) out.add(effect);
        }
        return out;
    }

    /** The hero effects of {@link #eligible}, grouped by hero id in id order; only heroes with at least one. */
    public static Map<String, List<KillEffect>> eligibleByHero(Player player) {
        Map<String, List<KillEffect>> byHero = new TreeMap<>();
        for (KillEffect effect : eligible(player)) {
            String hero = KillEffects.heroOf(effect);
            if (hero != null) byHero.computeIfAbsent(hero, k -> new ArrayList<>()).add(effect);
        }
        return byHero;
    }

    /** Kill Effect Shards one {@code to} shard costs. Only Hero and Chosen shards are made by combining. */
    public static int combineCost(KillEffectShardKind to) {
        return switch (to) {
            case HERO -> HERO_COST;
            case CHOSEN -> CHOSEN_COST;
            case RANDOM -> throw new IllegalArgumentException("Kill Effect Shards are forged from Broken Shards, not combined");
        };
    }

    /** Forges {@link #BROKEN_COST} Broken Shards into one Kill Effect Shard, and saves. */
    public static boolean forgeBroken(Player player) {
        PlayerStats stats = PlayerStatsManager.getStats(player);
        if (!stats.forgeKillEffectShard(BROKEN_COST)) return false;
        PlayerStatsManager.saveStats(stats);
        return true;
    }

    /** Combines {@link #combineCost} Kill Effect Shards into one {@code to} shard, and saves. */
    public static boolean combine(Player player, KillEffectShardKind to) {
        PlayerStats stats = PlayerStatsManager.getStats(player);
        if (!stats.exchangeKillEffectShards(KillEffectShardKind.RANDOM, combineCost(to), to)) return false;
        PlayerStatsManager.saveStats(stats);
        return true;
    }

    /** Opens a Kill Effect Shard for a random effect from {@link #eligible}. */
    public static ConsumeResult consumeRandom(Player player) {
        return consume(player, KillEffectShardKind.RANDOM, eligible(player));
    }

    /** Opens a Hero Kill Effect Shard for a random effect of {@code heroId} from {@link #eligible}. */
    public static ConsumeResult consumeHero(Player player, String heroId) {
        List<KillEffect> heroPool = eligible(player).stream()
                .filter(effect -> heroId.equalsIgnoreCase(KillEffects.heroOf(effect)))
                .toList();
        return consume(player, KillEffectShardKind.HERO, heroPool);
    }

    /** Opens a Chosen Kill Effect Shard for {@code effectId}, if it is in {@link #eligible}. */
    public static ConsumeResult consumeChosen(Player player, String effectId) {
        List<KillEffect> match = eligible(player).stream()
                .filter(effect -> effect.id().equalsIgnoreCase(effectId))
                .toList();
        return consume(player, KillEffectShardKind.CHOSEN, match);
    }

    // The shard is spent in the same step as the grant (PlayerStats#redeemKillEffectShard), so a refusal keeps it.
    private static ConsumeResult consume(Player player, KillEffectShardKind kind, List<KillEffect> pool) {
        PlayerStats stats = PlayerStatsManager.getStats(player);
        if (stats.getKillEffectShards(kind) <= 0) return new ConsumeResult(null, Failure.NO_SHARDS);
        if (pool.isEmpty()) return new ConsumeResult(null, Failure.EMPTY_POOL);
        KillEffect won = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
        if (!stats.redeemKillEffectShard(kind, won.id())) return new ConsumeResult(null, Failure.EMPTY_POOL);
        PlayerStatsManager.saveStats(stats);
        return new ConsumeResult(won, Failure.NONE);
    }
}
