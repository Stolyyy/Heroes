package me.stolyy.heroes.ability.kit.crossbone;

import me.stolyy.heroes.ability.Armable;
import me.stolyy.heroes.hero.Hero;
import org.bukkit.util.Vector;

/**
 * Seam between Crossbone's weapon layer ({@link CrossboneCrossbow}) and its armed abilities
 * ({@link FireworkShot}, {@link Thundershot}, {@link RopedArrow}).
 */
public interface ArmedCrossbowShot extends Armable {
    ShotKind shotKind();

    /**
     * How many Quiver arrows to commit on load given {@code availableArrows}.
     * Return {@code 0} for free shots (Thundershot) or {@code -1} if insufficient arrows to load.
     */
    int arrowsToCommit(int availableArrows);

    /** Number of shots/rockets carried by a load that committed {@code committedArrows}. */
    default int shotCountForLoad(int committedArrows) {
        return Math.max(1, committedArrows);
    }

    /** True to load a {@code FIREWORK_ROCKET} visual into {@code CrossbowMeta}; false for an arrow. */
    default boolean usesFireworkVisual() {
        return false;
    }

    /**
     * Quick Charge enchantment level while this ability is armed. Armed shots draw as fast as the
     * crossbow's own {@code quick_charge_level} unless they carry a level of their own (Thundershot).
     */
    default int quickChargeLevel(int crossbowLevel) {
        return crossbowLevel;
    }

    /** Called when a crossbow load commits this armed shot. */
    default void onLoaded(Hero hero, int committedArrows) {}

    /** Executes the loaded shot when the player fires the crossbow. */
    void fireLoaded(Hero hero, CrossboneCrossbow weapon, int shotCount, Vector aim);
}
