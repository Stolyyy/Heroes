package me.stolyy.heroes.ability.kit.crossbone;

import me.stolyy.heroes.util.Configs;
import org.bukkit.configuration.ConfigurationSection;

import java.util.Arrays;
import java.util.Locale;

/** What activating an {@link ArmedCrossbowShot} does to the crossbow: its {@code arm_mode} key. */
public enum ArmMode {
    /** A loaded shot stays loaded; this one is used at the next load. */
    LOAD_NEXT,
    /** A loaded shot becomes this one; an empty crossbow uses it at the next load. */
    OVERRIDE,
    /** As {@link #OVERRIDE}, and an empty crossbow is loaded with it at once. */
    INSTANT_LOAD,
    /** Fires on activation and leaves whatever is loaded alone. */
    INSTANT_FIRE;

    public static ArmMode read(ConfigurationSection config) {
        String raw = Configs.requireString(config, "arm_mode");
        try {
            return valueOf(raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Unknown arm_mode '" + raw + "' at '" + config.getCurrentPath()
                    + "' (expected one of " + Arrays.toString(values()) + ")");
        }
    }
}
