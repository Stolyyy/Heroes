package me.stolyy.heroes.ability.kit.charkole;

import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.template.Cone;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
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
 * {@link Cone} with per-victim hit interval, optional additive knockback, movement slowdown while
 * active, and immediate cancellation when any other ability is cast (jabs do not cancel). The
 * stream is drawn from low on the body; the hitbox stays on the crosshair line.
 */
public class Flamethrower extends Cone {
    private final double slowMultiplier;
    private final boolean additiveKnockback;
    private final double originDrop;

    public Flamethrower(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.slowMultiplier = Configs.requireDouble(this.config, "slow_multiplier");
        this.additiveKnockback = Configs.requireBoolean(this.config, "additive_knockback");
        this.originDrop = Configs.requireDouble(this.config, "visuals.origin_drop");
        if (!Double.isFinite(originDrop) || originDrop < 0) {
            throw new IllegalArgumentException("Flamethrower visuals.origin_drop must be >= 0, got " + originDrop);
        }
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

    /**
     * Draws the stream from {@code visuals.origin_drop} blocks below the eyes to the point the
     * hitbox's centre line ends at, so the flames leave from low on the body and still arrive
     * where the hits land. The hitbox itself stays on the crosshair line.
     */
    @Override
    protected void displayVisuals(Hero hero, Location start, Vector direction) {
        double hitRange = visualRange(hero, start, direction);
        if (hitRange <= 0) return;

        Location end = start.clone().add(direction.clone().multiply(hitRange));
        Location origin = start.clone().subtract(0, originDrop, 0);
        Vector drawn = end.toVector().subtract(origin.toVector());
        double drawnLength = drawn.length();
        Vector drawnDirection = drawn.normalize();
        double endRadius = minRadius + (hitRange / range) * (radius - minRadius);

        PracticeArena arena = PracticeManager.practiceArenaOf(hero);
        for (double d = spacing; d <= drawnLength; d += spacing) {
            double r = minRadius + (d / drawnLength) * (endRadius - minRadius);
            Location loc = origin.clone().add(drawnDirection.clone().multiply(d));
            if (arena == null || arena.contains(loc)) {
                coneVisual.play(loc, drawnDirection, r, hero.getSkin().getId());
            }
        }
        if (arena == null || arena.contains(end)) {
            ringVisual.play(end, drawnDirection, endRadius, hero.getSkin().getId());
        }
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
