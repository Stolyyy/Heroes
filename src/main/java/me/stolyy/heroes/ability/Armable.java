package me.stolyy.heroes.ability;

import me.stolyy.heroes.hero.Hero;

/**
 * Shared contract for abilities that arm a weapon's next shot (e.g. Green Hood's bow arrows,
 * Crossbone's crossbow bolts), with priority-aware mutual disarming.
 */
public interface Armable extends Ability {
    boolean isArmed();

    void disarm();

    /** Higher-priority armed shots (e.g. smash NetArrow) are never disarmed by others and fire first. */
    default boolean hasPriority() {
        return false;
    }

    static void disarmOthers(Hero hero, Armable arming) {
        for (Ability ability : hero.getAbilities()) {
            if (ability instanceof Armable other && other != arming && !other.hasPriority()) {
                other.disarm();
            }
        }
    }
}
