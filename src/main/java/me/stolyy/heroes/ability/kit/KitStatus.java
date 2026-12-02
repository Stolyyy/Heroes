package me.stolyy.heroes.ability.kit;

import me.stolyy.heroes.hero.mechanics.StatusEffects;
import org.bukkit.configuration.MemoryConfiguration;

/**
 * Status specs for kits that apply a status in code (sleep, pins, self-locks) rather than from a
 * {@code status:} block in their hero yml. Each one is a {@code templates.yml status.presets} preset,
 * optionally with toggles layered on top, resolved through {@link StatusEffects.Spec} exactly like a
 * yml block would be - so the preset's sounds, indicator and defaults all apply.
 *
 * <p>{@code overrides} are key/value pairs, e.g. {@code "block_abilities", true, "block_jab", true}.
 */
public final class KitStatus {
    private KitStatus() {}

    /** A preset that lasts {@code seconds}. */
    public static StatusEffects.Spec timed(String preset, double seconds, Object... overrides) {
        MemoryConfiguration c = section(preset, overrides);
        c.set("status.duration", seconds);
        return StatusEffects.Spec.fromConfig(c, "status");
    }

    /** A preset with no fixed duration - remove it yourself (by source). */
    public static StatusEffects.Spec indefinite(String preset, Object... overrides) {
        return StatusEffects.Spec.fromConfigIndefinite(section(preset, overrides), "status");
    }

    /**
     * A status of our own ({@code id}, no preset) that lasts {@code seconds}: only the toggles in
     * {@code overrides} are on, over {@code status.defaults}. Needs {@code messages.yml status.indicator.<id>}.
     */
    public static StatusEffects.Spec timedCustom(String id, double seconds, Object... overrides) {
        MemoryConfiguration c = section(null, overrides);
        c.set("status.id", id);
        c.set("status.duration", seconds);
        return StatusEffects.Spec.fromConfig(c, "status");
    }

    private static MemoryConfiguration section(String preset, Object... overrides) {
        if (overrides.length % 2 != 0) throw new IllegalArgumentException("overrides must be key/value pairs");
        MemoryConfiguration c = new MemoryConfiguration();
        if (preset != null) c.set("status.preset", preset);
        for (int i = 0; i < overrides.length; i += 2) c.set("status." + overrides[i], overrides[i + 1]);
        return c;
    }
}
