package me.stolyy.heroes.ability.kit.greenhood;

import me.stolyy.heroes.ability.Armable;
import me.stolyy.heroes.hero.Hero;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.util.Vector;

interface ArmedShot extends Armable {
    boolean fireFromBow(Hero hero, GreenHoodBow bow, AbstractArrow arrow, Vector aim, Vector carried,
                        double charge, int overchargeTicks, double force);
}
