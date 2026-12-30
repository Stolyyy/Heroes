package me.stolyy.heroes.ability.kit.greenhood;

import me.stolyy.heroes.ability.Armable;
import me.stolyy.heroes.hero.Hero;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.util.Vector;

interface ArmedShot extends Armable {
    boolean fireFromBow(Hero hero, GreenHoodBow bow, AbstractArrow arrow, Vector aim,
                        double charge, int overchargeTicks, double force);

    /** Ticks past full draw that still strengthen this shot; 0 when overcharging does nothing for it. */
    default int maxOverchargeTicks() {
        return 0;
    }
}
