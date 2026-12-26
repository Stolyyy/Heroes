package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Sato's swap passive ({@code type: satodownshift}, {@code activation: SWAP}): puts the orb he steers
 * one {@link SatoGear} lower.
 */
public class SatoDownshift extends BaseAbility {

    public SatoDownshift(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    @Override
    protected boolean canUse(Hero hero) {
        return hero.requireAbility(Combinatorics.class).steeredOrb() != null;
    }

    @Override
    public void perform(Hero hero) {
        hero.requireAbility(Combinatorics.class).slowSteeredOrb();
    }
}
