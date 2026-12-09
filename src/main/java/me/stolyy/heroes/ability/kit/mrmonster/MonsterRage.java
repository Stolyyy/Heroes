package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Mr. Monster's rage passive ({@code type: monsterrage}): taking damage builds rage that scales
 * outgoing damage and knockback, cools down naturally across death/respawn, and emits a
 * configurable high-rage visual tell ({@code ANGRY_VILLAGER} particles).
 */
public class MonsterRage extends BaseAbility {
    private final double energyPerHit;
    private final double energyPerDamage;
    private final double maxDamageDealtMultiplier;
    private final double maxKnockbackDealtMultiplier;

    private final double rageTellThreshold;
    private final int rageTellIntervalTicks;
    private final double rageTellRadius;
    private final VisualEffect rageTellVisual;

    private int tellTickCounter = 0;

    public MonsterRage(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.energyPerHit = Configs.requireDouble(this.config, "energy_per_hit");
        this.energyPerDamage = Configs.requireDouble(this.config, "energy_per_damage");
        this.maxDamageDealtMultiplier = Configs.requireDouble(this.config, "max_damage_dealt_multiplier");
        this.maxKnockbackDealtMultiplier = Configs.requireDouble(this.config, "max_knockback_dealt_multiplier");
        this.rageTellThreshold = Configs.requireDouble(this.config, "rage_tell_threshold");
        this.rageTellIntervalTicks = Configs.requireInt(this.config, "visuals.rage_tell_interval_ticks");
        this.rageTellRadius = Configs.requireDouble(this.config, "visuals.rage_tell_radius");
        this.rageTellVisual = VisualEffect.optional(this.config, "visuals.rage_tell_visual");
    }

    @Override
    public void onDamageTaken(Hero hero, Entity source, double amount) {
        hero.getEnergy().changeEnergy((float) (energyPerHit + amount * energyPerDamage));
    }

    @Override
    public void perform(Hero hero) {
    }

    @Override
    protected void onTick(Hero hero) {
        int max = hero.getEnergy().getMaxEnergy();
        double fraction = max > 0 ? hero.getEnergy().getCurrentEnergy() / (double) max : 0.0;
        hero.getAttributes().addDamageDealtMultiplier(this, 1.0 + fraction * (maxDamageDealtMultiplier - 1.0));
        hero.getAttributes().addKnockbackDealtMultiplier(this, 1.0 + fraction * (maxKnockbackDealtMultiplier - 1.0));

        if (!hero.isRespawning() && !hero.isEliminated()
                && fraction >= rageTellThreshold
                && rageTellIntervalTicks > 0) {
            if (++tellTickCounter >= rageTellIntervalTicks) {
                tellTickCounter = 0;
                Location center = hero.getController().getCenter();
                ThreadLocalRandom rng = ThreadLocalRandom.current();
                double angle = rng.nextDouble() * Math.PI * 2.0;
                double r = rageTellRadius * (0.4 + 0.6 * rng.nextDouble());
                double yOff = rng.nextDouble() * 0.9;
                rageTellVisual.play(center.clone().add(Math.cos(angle) * r, yOff, Math.sin(angle) * r),
                        hero.getSkin().getId());
            }
        } else {
            tellTickCounter = 0;
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        tellTickCounter = 0;
        hero.getAttributes().removeDamageDealtModifier(this);
        hero.getAttributes().removeKnockbackDealtModifier(this);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        tellTickCounter = 0;
        hero.getAttributes().removeDamageDealtModifier(this);
        hero.getAttributes().removeKnockbackDealtModifier(this);
    }
}
