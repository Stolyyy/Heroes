package me.stolyy.heroes.ability.kit.charkole;

import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.template.Cone;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/**
 * Charkole's secondary ({@code type: flamethrower}): committed narrow frustum stream built on
 * {@link Cone} with per-victim hit interval, additive knockback, movement slowdown while active,
 * and immediate cancellation when any other ability is cast (jabs do not cancel).
 */
public class Flamethrower extends Cone {
    private final double slowMultiplier;
    private final boolean additiveKnockback;

    public Flamethrower(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.slowMultiplier = Configs.requireDouble(this.config, "slow_multiplier");
        this.additiveKnockback = Configs.requireBoolean(this.config, "additive_knockback");
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !isLingering() && super.canUse(hero);
    }

    @Override
    protected void onLingerStart(Hero hero) {
        if (hero.getController() != null) {
            hero.getAttributes().addSpeedMultiplier(hero.getController(), this, slowMultiplier);
        }
    }

    @Override
    protected void onLingerEnd(Hero hero) {
        if (hero.getController() != null) {
            hero.getAttributes().removeSpeedModifier(hero.getController(), this);
        }
    }

    @Override
    protected void onConeTick(Hero hero) {
        if (!isLingering()) return;
        if (hero.isRespawning() || hero.isEliminated()
                || hero.status().blocks(StatusEffects.Restriction.ABILITIES)) {
            cancelStream(hero);
        }
    }

    @Override
    public void onAbilityUse(Hero hero, Ability source) {
        if (isLingering() && source != this) {
            cancelStream(hero);
        }
    }

    private void cancelStream(Hero hero) {
        endLinger(hero);
        // Start the cooldown from the moment of cancellation; never refund.
        if (cooldown.isInUse()) {
            cooldown.reset();
        }
    }

    @Override
    protected double visualRange(Hero hero, Location start, Vector direction) {
        double clamped = super.visualRange(hero, start, direction);
        if (piercesWalls || clamped <= 0) return clamped;
        RayTraceResult wall = WallDetection.rayTraceBlock(start, direction, clamped);
        if (wall != null && wall.getHitBlock() != null) {
            return Math.min(clamped, start.toVector().distance(wall.getHitPosition()));
        }
        return clamped;
    }

    @Override
    protected void applyInteraction(Hero hero, LivingEntity victim, Vector direction) {
        double dmg = calcDamage(hero, victim);
        double kb = calcKnockback(hero, victim);
        if (hit(hero, victim).damage(dmg).knockback(kb).direction(direction).accumulate(additiveKnockback).execute()) {
            applyHitStatus(hero, victim);
        }
    }
}
