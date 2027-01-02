package me.stolyy.heroes.ability.kit.charkole;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.Cone;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.VectorUtil;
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
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Charkole's secondary ({@code type: flamethrower}): committed narrow frustum stream built on
 * {@link Cone} with per-victim hit interval, optional additive knockback, optional knockback growth
 * with missing health, movement slowdown while active, and immediate cancellation when any other
 * ability but his primary is cast (jabs do not cancel). The drawn stream fills the hitbox's shape but starts lower on
 * the body; the hitbox stays on the crosshair line. Everyone inside the stream, the caster included,
 * is sent fewer flames and none in front of their eyes.
 */
public class Flamethrower extends Cone {
    /**
     * The client slows a flame by 4% a tick, and most burn out after about 17 ticks, so one ends up
     * this many times its launch speed away.
     */
    private static final double FLIGHT_PER_SPEED = 12.5;
    /** The longest-lived flames (44 ticks) get this much further than the usual one. */
    private static final double LONGEST_FLIGHT = 1.7;

    private final double slowMultiplier;
    private final boolean additiveKnockback;
    private final boolean knockbackHealthScaling;
    private final double turnSmoothness;
    private final double originDrop;
    private final int flamesPerDraw;
    private final double flameTravel;
    private final double insideShare;
    private final double clearViewRadius;
    private final double clearViewAngle;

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
        this.flamesPerDraw = Configs.requireInt(this.config, "visuals.flames_per_draw");
        this.flameTravel = Configs.requireDouble(this.config, "visuals.flame_travel");
        this.insideShare = Configs.requireDouble(this.config, "visuals.inside_share");
        this.clearViewRadius = Configs.requireDouble(this.config, "visuals.clear_view_radius");
        this.clearViewAngle = Math.toRadians(Configs.requireDouble(this.config, "visuals.clear_view_angle_deg"));
        if (flamesPerDraw <= 0 || flameTravel < 0 || insideShare < 0 || insideShare > 1) {
            throw new IllegalArgumentException("Flamethrower needs visuals.flames_per_draw > 0, visuals.flame_travel >= 0 "
                    + "and visuals.inside_share in [0, 1], got " + flamesPerDraw + ", " + flameTravel + ", " + insideShare);
        }
        if (coneVisual.hasItemDisplay()) {
            throw new IllegalArgumentException("Flamethrower cone_visual is shown per viewer, so it can only use particles");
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
        if (isLingering() && source != this && source.getType() != AbilityType.PRIMARY) {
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
     * Fills the shape of the hitbox with flames that fly outwards and burn out at its far end. The
     * mouth sits {@code visuals.origin_drop} blocks below the eyes and the stream rises to the point
     * the hitbox ends at. What each player is sent depends on where they stand, see {@link Watcher}.
     */
    @Override
    protected void displayVisuals(Hero hero, Location start, Vector direction) {
        double hitRange = visualRange(hero, start, direction);
        if (hitRange <= 0) return;

        Location mouth = start.clone().subtract(0, originDrop, 0);
        Location end = start.clone().add(direction.clone().multiply(hitRange));
        Vector axis = end.toVector().subtract(mouth.toVector());
        double endRadius = radiusAt(hitRange);
        List<Watcher> watchers = watchers(hero, start, direction, hitRange);
        PracticeArena arena = PracticeManager.practiceArenaOf(hero);
        String skinId = hero.getSkin().getId();

        // A stream cut short by a wall gets fewer flames, so it isn't denser than a full one.
        int flames = (int) Math.ceil(flamesPerDraw * hitRange / range);
        for (int i = 0; i < flames; i++) {
            double from = randomFlameStart(endRadius);
            double to = Math.min(1.0, from + flameTravel / axis.length());
            Vector across = VectorUtil.randomInDisc(axis);
            Location at = mouth.clone().add(pointInStream(axis, across, from, endRadius));
            if (arena != null && !arena.contains(at)) continue;

            Vector travel = pointInStream(axis, across, to, endRadius)
                    .subtract(pointInStream(axis, across, from, endRadius));
            Vector flownFrom = at.toVector();
            Vector flownTo = flownFrom.clone().add(travel.clone().multiply(LONGEST_FLIGHT));
            boolean shownInside = i < flames * insideShare;
            List<Player> viewers = watchers.stream()
                    .filter(w -> shownInside || !w.inside())
                    .filter(w -> w.keepsClear(flownFrom, flownTo, clearViewRadius, clearViewAngle))
                    .map(Watcher::player)
                    .toList();
            coneVisual.play(PlayContext.directional(at, travel.multiply(1.0 / FLIGHT_PER_SPEED), skinId)
                    .seenBy(viewers));
        }
        if (arena == null || arena.contains(end)) {
            ringVisual.play(end, axis, endRadius, skinId);
        }
    }

    private double radiusAt(double distance) {
        return minRadius + (distance / range) * (radius - minRadius);
    }

    /** How far along the stream a flame appears, 0 to 1. More of them appear where the stream is wider. */
    private double randomFlameStart(double endRadius) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double widening = (endRadius - minRadius) / (endRadius + minRadius);
        double u = random.nextDouble();
        return random.nextDouble() < widening ? Math.sqrt(u) : u;
    }

    private Vector pointInStream(Vector axis, Vector across, double along, double endRadius) {
        double streamRadius = minRadius + along * (endRadius - minRadius);
        return axis.clone().multiply(along).add(across.clone().multiply(streamRadius));
    }

    private List<Watcher> watchers(Hero hero, Location start, Vector direction, double hitRange) {
        UUID casterId = hero.getController().getUniqueId();
        Vector source = start.toVector();
        return start.getWorld().getPlayers().stream().map(player -> {
            Location eye = player.getEyeLocation();
            if (player.getUniqueId().equals(casterId)) {
                return new Watcher(player, eye.toVector(), eye.getDirection());
            }
            Vector toEye = eye.toVector().subtract(source);
            double along = toEye.dot(direction);
            double offAxis = toEye.distance(direction.clone().multiply(along));
            boolean inside = along > 0 && along < hitRange + clearViewRadius
                    && offAxis < radiusAt(along) + clearViewRadius;
            return new Watcher(player, eye.toVector(), inside ? toEye.multiply(-1) : null);
        }).toList();
    }

    /**
     * One player who can see the stream. {@code clearLine} is set for those inside it, who look along
     * its length and would otherwise see a wall of fire: the caster's aim, or for anyone else the
     * line to the caster's eyes.
     */
    private record Watcher(Player player, Vector eye, @Nullable Vector clearLine) {
        boolean inside() { return clearLine != null; }

        /** Whether a flame flying between the two points stays off this player's eyes and clear line. */
        boolean keepsClear(Vector from, Vector to, double eyeDistance, double lineAngle) {
            if (VectorUtil.distanceToSegment(eye, from, to) <= eyeDistance) return false;
            return clearLine == null
                    || from.clone().subtract(eye).angle(clearLine) >= lineAngle
                    && to.clone().subtract(eye).angle(clearLine) >= lineAngle;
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
