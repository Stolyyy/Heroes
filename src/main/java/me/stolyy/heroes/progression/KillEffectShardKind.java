package me.stolyy.heroes.progression;

import me.stolyy.heroes.util.GameConfigManager;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * The three Kill Effect Shards ({@link KillEffectShards}). Counts persist per player under
 * {@code kill-effect-shards.<key>}; names come from {@code messages.yml} {@code shards.kill-effect-kind.<key>}.
 */
public enum KillEffectShardKind {
    /** Opens for a random kill effect the player has not unlocked. */
    RANDOM,
    /** The player picks a hero and gets a random effect of that hero. */
    HERO,
    /** The player picks the exact effect. */
    CHOSEN;

    /** The stats-file key and the {@code /shards give} token. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** The shard's name as plain text. */
    public String displayName() {
        return GameConfigManager.getMessageString("shards.kill-effect-kind." + key());
    }

    public static @Nullable KillEffectShardKind fromKey(String raw) {
        String key = raw.trim().toLowerCase(Locale.ROOT);
        for (KillEffectShardKind kind : values()) {
            if (kind.key().equals(key)) return kind;
        }
        return null;
    }
}
