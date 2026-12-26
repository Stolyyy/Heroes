package me.stolyy.heroes.ability.kit.sato;

import java.util.Locale;

/** The five speeds of an orb, slowest first. Their multipliers are {@code gears.<name>} in the shared orb block. */
enum SatoGear {
    SLOWEST, SLOW, NORMAL, FAST, FASTEST;

    /** The gear {@code steps} away, stopping at either end. */
    SatoGear shifted(int steps) {
        SatoGear[] all = values();
        return all[Math.max(0, Math.min(all.length - 1, ordinal() + steps))];
    }

    String configKey() {
        return name().toLowerCase(Locale.ROOT);
    }
}
