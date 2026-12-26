package me.stolyy.heroes.ability.kit.charkole;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.template.Cone;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.PlayContext;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.UUID;

/**
 * Charkole's secondary ({@code type: flamethrower}): committed narrow frustum stream built on
 * {@link Cone} with per-victim hit interval, optional additive knockback, optional knockback growth
 * with missing health, movement slowdown while active, and immediate cancellation when any other
 * ability is cast (jabs do not cancel). The stream is drawn from low on the body; the hitbox stays
 * on the crosshair line. The caster sees his own, thinner stream.
 */
public class Flamethrower extends Cone {
    private final double slowMultiplier;
    private final boolean additiveKnockback;
    private final boolean knockbackHealthScaling;
    private final double turnSmoothness;
    private final double originDrop;
    private final VisualEffect casterConeVisual;
    private final double clearViewRadius;

    public Flamethrower(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.slowMultiplier = Configs.requireDouble(this.config, "slow_multiplier");
        this.additiveKnockback = Configs.requireBoolean(this.config, "additive_knockback");
        this.knockbackHealthScaling = Configs.requireBoolean(this.config, "knockback_health_scaling");
        this.turnSmoothness = Configs.requireDouble(this.config, "turn_smoothness");
        if (!Double.isFinite(turnSmoothness) || turnSmoothness < 0.0 || turnSmoothness >= 1.0) {
            throw new IllegalArgumentException("Flamethrower turn_smoothness must be in [0, 1), got " + turnSmoothness);
        }
        this.originDrop = Configs.requireDouble(this.config, "visuals.origin_drop");
        if (!Double.isFinite(originDrop) || originDrop < 0) {
            throw new IllegalArgumentException("Flamethrower visuals.origin_drop must be >= 0, got " + originDrop);
        }
        this.casterConeVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.caster_cone_visual"));
        this.clearViewRadius = Configs.requireDouble(this.config, "visuals.clear_view_radius");
        if (coneVisual.hasItemDisplay() || casterConeVisual.hasItemDisplay()) {
            throw new IllegalArgumentException("Flamethrower cone_visual and caster_cone_visual are shown per viewer, "
                    + "so they can only use particles");
        }
    }

    @Override
    protected Vector resolveLingerDirection(Hero hero, Vector currentDirection, Vector aimDirection) {
        if (turnSmoothness <= 0.0 || currentDirection == null || currentDirection.lengthSquared() < 1e-9) {
            return aimDirection;
        }
        Vector from = currentDirection.clone().normalize();
        Vector to = aimDirection.clone().normalize();
        double dot = Math.clamp(from.dot(to), -1.0, 1.0);
        double angle = Math.acos(dot);
        if (angle < 1e-4) {
            return to;
        }
        double alpha = 1.0 - turnSmoothness;
        double sinTotal = Math.sin(angle);
        if (sinTotal < 1e-4) {
            // Nearly opposite directions: fall back to a perpendicular axis nudge toward target.
            Vector blended = from.multiply(1.0 - alpha).add(to.multiply(alpha));
            return blended.lengthSquared() > 1e-6 ? blended.normalize() : to;
        }
        double w1 = Math.sin((1.0 - alpha) * angle) / sinTotal;
        double w2 = Math.sin(alpha * angle) / sinTotal;
        return from.multiply(w1).add(to.multiply(w2)).normalize();
    }

    /**
     * Half a tick short of the interval. The interval is measured in milliseconds, so at the exact
     * value a tick that runs a moment early misses its hit and the stream loses one or two hits.
     */
    @Override
    protected long rehitDelayMs() {
        return hitIntervalMs - Heroes.MS_PER_TICK / 2;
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
     * where the hits land. The hitbox itself stays on the crosshair line. The caster gets
     * {@code caster_cone_visual}; everyone else gets {@code cone_visual}, minus the part within
     * {@code clear_view_radius} of their own eyes, so whoever is being hit can still see.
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

        String skinId = hero.getSkin().getId();
        UUID casterId = hero.getController().getUniqueId();
        List<Player> inWorld = start.getWorld().getPlayers();
        List<Player> caster = inWorld.stream().filter(p -> p.getUniqueId().equals(casterId)).toList();
        List<Player> others = inWorld.stream().filter(p -> !p.getUniqueId().equals(casterId)).toList();
        double clearViewSquared = clearViewRadius * clearViewRadius;

        PracticeArena arena = PracticeManager.practiceArenaOf(hero);
        for (double d = spacing; d <= drawnLength; d += spacing) {
            double r = minRadius + (d / drawnLength) * (endRadius - minRadius);
            Location loc = origin.clone().add(drawnDirection.clone().multiply(d));
            if (arena == null || arena.contains(loc)) {
                PlayContext point = PlayContext.sized(loc, drawnDirection, r, skinId);
                casterConeVisual.play(point.seenBy(caster));
                coneVisual.play(point.seenBy(others.stream()
                        .filter(p -> p.getEyeLocation().distanceSquared(loc) > clearViewSquared)
                        .toList()));
            }
        }
        if (arena == null || arena.contains(end)) {
            ringVisual.play(end, drawnDirection, endRadius, skinId);
        }
    }

    @Override
    protected void applyInteraction(Hero hero, LivingEntity victim, Vector direction) {
        double dmg = calcDamage(hero, victim);
        double kb = calcKnockback(hero, victim);
        boolean accepted = hit(hero, victim)
                .damage(dmg)
                .knockback(kb)
                .direction(direction)
                .accumulate(additiveKnockback)
                .useHealthScaling(knockbackHealthScaling)
                .execute();
        if (accepted) {
            applyHitStatus(hero, victim);
        }
    }
}
