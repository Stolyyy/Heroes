package me.stolyy.heroes.ability.kit.sato;

import java.util.Locale;

/** The three speeds of an orb, slowest first. Their multipliers are {@code gears.<name>} in the shared orb block. */
enum SatoGear {
    NORMAL, FAST, FASTEST;

    /** The next gear up, or this one at the top. */
    SatoGear next() {
        SatoGear[] all = values();
        return all[Math.min(all.length - 1, ordinal() + 1)];
    }

    String configKey() {
        return name().toLowerCase(Locale.ROOT);
    }
}
