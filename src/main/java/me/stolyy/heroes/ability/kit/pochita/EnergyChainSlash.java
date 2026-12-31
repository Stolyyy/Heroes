package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.Energy;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;

/**
 * Pokita1's sneak ({@code type: energychainslash}): a {@link ChainSlash} that spends all of his energy. Radius, damage
 * and knockback go from their normal values with none to the ones in {@code full_energy:} with a full bar. Every point of
 * damage he deals with anything else gives {@code energy_per_damage}.
 */
public class EnergyChainSlash extends ChainSlash {
    private final double energyPerDamage;
    private final double fullRadius;
    private final double fullDamage;
    private final double fullKnockback;

    private boolean slashing;

    public EnergyChainSlash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.energyPerDamage = Configs.requireDouble(this.config, "energy_per_damage");
        ConfigurationSection full = Configs.requireSection(this.config, "full_energy");
        this.fullRadius = Configs.requireDouble(full, "radius");
        this.fullDamage = Configs.requireDouble(full, "damage");
        this.fullKnockback = Configs.requireDouble(full, "knockback");
    }

    @Override
    public void perform(Hero hero) {
        Energy energy = hero.getEnergy();
        double charge = Math.min(1.0, energy.getCurrentEnergy() / energy.getMaxEnergy());
        energy.setEnergy(0);
        double reach = between(radius, fullRadius, charge);
        slashing = true;
        try {
            slash(hero, reach, between(damage, fullDamage, charge), between(knockback, fullKnockback, charge), reach);
        } finally {
            slashing = false;
        }
    }

    private static double between(double empty, double full, double charge) {
        return empty + (full - empty) * charge;
    }

    @Override
    public void onDamageDealt(Hero hero, LivingEntity victim, double amount) {
        if (slashing || hero.isRespawning()) return;
        hero.getEnergy().changeEnergy((float) (amount * energyPerDamage * Hero.resourceGainFrom(victim)));
    }
}
