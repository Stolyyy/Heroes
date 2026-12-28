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

    /** What activating this ability does to the crossbow, from its {@code arm_mode}. */
    ArmMode armMode();

    /**
     * How many Quiver arrows this shot spends when it fires, given {@code availableArrows} at that moment.
     * Return {@code 0} for free shots (Thundershot) or {@code -1} if there are too few to load or fire it.
     */
    int arrowsToCommit(int availableArrows);

    /** Number of shots/rockets fired for {@code committedArrows} spent. */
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


    /** Executes the shot: when the player fires the crossbow it is loaded in, or on activation for {@link ArmMode#INSTANT_FIRE}. */
    void fireLoaded(Hero hero, CrossboneCrossbow weapon, int shotCount, Vector aim);
}
