package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.Energy;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;

/**
 * Fuels {@link MonsterLaunch} ({@code type: monsterenergy}): every point of damage he deals gives
 * {@code energy_per_damage}, and energy below {@code refill_cap} refills by itself so he can still recover when he is
 * losing. Each life starts with the hero's {@code energy.starting_energy}.
 *
 * <p>Archived: Mr. Monster's Launch went back to a plain cooldown. To bring this back it needs its registry entry
 * ({@code monsterenergy}) and a hook called for every hit that deals damage ({@code onDamageDealt}), fired by
 * {@code Interactions} on the attacker and passed on by {@code CompositeAbility}.
 */
public class MonsterEnergy extends BaseAbility {
    private final double energyPerDamage;
    private final double refillPerTick;
    private final double refillCap;

    public MonsterEnergy(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.energyPerDamage = Configs.requireDouble(this.config, "energy_per_damage");
        this.refillPerTick = Configs.requireDouble(this.config, "refill_per_tick");
        this.refillCap = Configs.requireDouble(this.config, "refill_cap");
    }

    @Override
    public void perform(Hero hero) {}

    @Override
    public void onDamageDealt(Hero hero, LivingEntity victim, double amount) {
        // An aftershock can still land while he waits to respawn; the next life starts from its own amount.
        if (hero.isRespawning()) return;
        hero.getEnergy().changeEnergy((float) (amount * energyPerDamage * Hero.resourceGainFrom(victim)));
    }

    @Override
    protected void onTick(Hero hero) {
        if (hero.isRespawning()) return;
        Energy energy = hero.getEnergy();
        double missing = refillCap - energy.getCurrentEnergy();
        if (missing > 0) energy.changeEnergy((float) Math.min(refillPerTick, missing));
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        hero.getEnergy().setEnergy(hero.getBaseStats().energy().startingEnergy());
    }
}
