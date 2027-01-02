package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Sato's slow ({@code type: satobrake}, {@code activation: SWAP}): each press slows the orb he steers, or puts
 * it back to full speed, and adds the lifespan of one press. The slow stays with that orb, so a new or merged
 * orb starts at full speed.
 */
public class SatoBrake extends BaseAbility {
    public SatoBrake(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    @Override
    protected boolean canUse(Hero hero) {
        return hero.requireAbility(Combinatorics.class).steeredOrb() != null;
    }

    @Override
    public void perform(Hero hero) {
        SatoOrbAbility.OrbInstance orb = hero.requireAbility(Combinatorics.class).steeredOrb();
        orb.toggleSlowed();
        orb.addInputLifespan();
    }
}
