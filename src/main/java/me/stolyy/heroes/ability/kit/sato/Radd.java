package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Sato's secondary ({@code type: radd}): a large guided repelling orb that deals heavy damage and
 * launches enemies away from the orb's center, never back toward Sato.
 */
public class Radd extends SatoColourOrb {

    public Radd(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    @Override
    protected boolean firesDuringUltimate() { return false; }

    /** The hotbar key only reports real presses. */
    @Override
    protected boolean isFreshPress(Hero hero) { return true; }
}
