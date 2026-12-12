package me.stolyy.heroes.ability.kit.punishgers;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

/**
 * Punishgers' grapple passive ({@code type: gerspull}, {@code activation: SNEAK}): fires a tracked
 * roped arrow directly along his aim. Anchors to normal solid blocks and players (ignoring
 * {@link Material#BARRIER} outer map walls), then applies a soft additive continuous pull halfway
 * toward the anchor, finishing with a small hop and preserved exit momentum.
 */
public class Gerspull extends BaseAbility {
    private final double speed;
    private final double maxRange;
    private final double hitRadius;
    private final double pullFraction;
    private final double pullAccel;
    private final double pullMaxSpeed;
    private final double arrivalThreshold;
    private final int maxPullTicks;
    private final double exitYBoost;
    private final double exitMomentumKeep;

    private final SoundEffect fireSound;
    private final SoundEffect anchorSound;
    private final VisualEffect lineVisual;
    private final double ropeModelLength;
    private final boolean ropeCenterOrigin;
    private final double ropeAnchorY;

    // Flight state
    private @Nullable Arrow arrow;
    private @Nullable Location arrowOrigin;
    private @Nullable Location prevArrowLoc;

    // Active pull state
    private boolean pulling = false;
    private @Nullable Location pullStart;
    private @Nullable Location anchorLocation;
    private @Nullable Vector pullAxis;
    private double targetTravelDistance;
    private int pullTicks = 0;
    private boolean sawSneakRelease = false;
    private @Nullable ItemDisplay ropeDisplay;
    private float ropeThickness = 1.0f;

    public Gerspull(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.speed = Configs.requireDouble(this.config, "speed");
        this.maxRange = Configs.requireDouble(this.config, "max_range");
        this.hitRadius = Configs.requireDouble(this.config, "hit_radius");
        this.pullFraction = Configs.requireDouble(this.config, "pull_fraction");
        this.pullAccel = Configs.requireDouble(this.config, "pull_accel");
        this.pullMaxSpeed = Configs.requireDouble(this.config, "pull_max_speed");
        this.arrivalThreshold = Configs.requireDouble(this.config, "arrival_threshold");
        this.maxPullTicks = Configs.requireInt(this.config, "max_pull_ticks");
        this.exitYBoost = Configs.requireDouble(this.config, "exit_y_boost");
        this.exitMomentumKeep = Configs.requireDouble(this.config, "exit_momentum_keep");

        this.fireSound = SoundEffect.optional(this.config, "visuals.fire_sound");
        this.anchorSound = SoundEffect.optional(this.config, "visuals.anchor_sound");

        ConfigurationSection lineConfig = Configs.requireSection(this.config, "visuals.line_visual");
        this.lineVisual = new VisualEffect(lineConfig);
        this.ropeModelLength = Configs.requireDouble(lineConfig, "model_length");
        this.ropeCenterOrigin = "CENTER".equalsIgnoreCase(Configs.requireString(lineConfig, "model_origin"));
        this.ropeAnchorY = Configs.requireDouble(lineConfig, "anchor_y");
    }

    @Override
    protected boolean canUse(Hero hero) {
        return arrow == null && !pulling;
    }

    @Override
    public void perform(Hero hero) {
        Controller c = hero.getController();
        LivingEntity shooter = c.getEntity();
        Location eye = c.getEyeLocation();
        Vector dir = eye.getDirection().normalize();

        arrow = shooter.getWorld().spawnArrow(eye, dir, (float) speed, 0f);
        arrow.setShooter(shooter);
        arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        arrow.setCritical(false);
        arrowOrigin = eye.clone();
        prevArrowLoc = arrow.getLocation();
        fireSound.play(eye, c);
    }

    @Override
    protected void onTick(Hero hero) {
        if (arrow != null) {
            tickArrow(hero);
        }
        if (pulling) {
            tickPull(hero);
        }
    }

    private void tickArrow(Hero hero) {
        if (hero.isRespawning() || hero.isEliminated() || hero.getController() == null
                || hero.getController().getEntity() == null || !arrow.isValid()) {
            clearArrow();
            resolveMissCooldown();
            return;
        }

        Location current = arrow.getLocation();
        if (!PracticeManager.isWithinPracticeBounds(hero, current)
                || current.distanceSquared(arrowOrigin) > maxRange * maxRange) {
            clearArrow();
            resolveMissCooldown();
            return;
        }

        // Draw tether trail while in flight.
        Location shooterLoc = hero.getController().getLocation();
        if (lineVisual.hasItemDisplay()) {
            // Particle line fallback while arrow flies; full stretched rope appears on anchor.
        } else {
            lineVisual.play(ropeAnchor(shooterLoc), current);
        }

        Vector delta = current.toVector().subtract(prevArrowLoc.toVector());
        double stepLen = delta.length();
        LivingEntity shooter = hero.getController().getEntity();

        if (stepLen > 1e-4) {
            Vector stepDir = delta.clone().multiply(1.0 / stepLen);
            // Check entities along the arrow's step.
            Set<LivingEntity> victims = Hitbox.box(prevArrowLoc, stepDir, hitRadius, hitRadius, stepLen)
                    .exclude(shooter)
                    .excludeTeammates(shooter)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .pierce(false)
                    .get();
            if (!victims.isEmpty()) {
                Location anchor = victims.iterator().next().getLocation().add(0, 1.0, 0);
                clearArrow();
                if (GameManager.isOutsideInnerBounds(hero, anchor)) {
                    resolveMissCooldown();
                    return;
                }
                beginPull(hero, anchor);
                resolveCooldown(hero);
                return;
            }

            // Check block impact along the step.
            RayTraceResult wall = WallDetection.rayTraceBlock(prevArrowLoc, stepDir, stepLen + 0.15);
            if (wall != null && wall.getHitBlock() != null) {
                Location anchor = wall.getHitPosition().toLocation(current.getWorld());
                Material mat = wall.getHitBlock().getType();
                clearArrow();
                if (mat == Material.BARRIER || GameManager.isOutsideInnerBounds(hero, anchor)) {
                    resolveMissCooldown();
                    return;
                }
                beginPull(hero, anchor);
                resolveCooldown(hero);
                return;
            }
        }

        if (arrow.isInBlock()) {
            Location anchor = current.clone();
            Material mat = arrow.getAttachedBlock() != null ? arrow.getAttachedBlock().getType() : Material.AIR;
            clearArrow();
            if (mat == Material.BARRIER || GameManager.isOutsideInnerBounds(hero, anchor)) {
                resolveMissCooldown();
                return;
            }
            beginPull(hero, anchor);
            resolveCooldown(hero);
            return;
        }

        prevArrowLoc = current;
    }

    private void beginPull(Hero hero, Location anchor) {
        if (hero.isRespawning() || hero.isEliminated() || hero.getController() == null) return;
        endPull(hero, false);

        Location current = hero.getController().getLocation().clone();
        Vector delta = anchor.toVector().subtract(current.toVector());
        double dist = delta.length();
        if (dist <= arrivalThreshold) return;

        this.pulling = true;
        this.pullStart = current;
        this.anchorLocation = anchor;
        this.pullAxis = delta.normalize();
        this.targetTravelDistance = dist * pullFraction;
        this.pullTicks = 0;
        this.sawSneakRelease = !hero.getController().isSneaking();

        anchorSound.play(anchor, hero.getController());

        if (lineVisual.hasItemDisplay()) {
            ropeDisplay = lineVisual.spawnDisplay(ropeAnchor(current), hero.getSkin().getId());
            if (ropeDisplay != null) {
                ropeDisplay.setInterpolationDuration(1);
                ropeThickness = ropeDisplay.getTransformation().getScale().y();
                stretchRope(current);
            }
        }
    }

    private void tickPull(Hero hero) {
        if (hero.isRespawning() || hero.isEliminated() || hero.getController() == null
                || ++pullTicks > maxPullTicks) {
            endPull(hero, false);
            return;
        }

        // Since Gerspull is SNEAK-activated, require a release + fresh sneak press to cancel early.
        boolean sneaking = hero.getController().isSneaking();
        if (!sneaking) {
            sawSneakRelease = true;
        } else if (sawSneakRelease) {
            endPull(hero, false);
            return;
        }

        Location current = hero.getController().getLocation();
        Vector fromStart = current.toVector().subtract(pullStart.toVector());
        double progressed = fromStart.dot(pullAxis);
        Location midpoint = pullStart.clone().add(pullAxis.clone().multiply(targetTravelDistance));

        if (progressed >= targetTravelDistance || current.distanceSquared(midpoint) <= arrivalThreshold * arrivalThreshold) {
            endPull(hero, true);
            return;
        }

        Vector toAnchor = anchorLocation.toVector().subtract(current.toVector());
        if (toAnchor.lengthSquared() < 1e-6) {
            endPull(hero, true);
            return;
        }
        Vector vel = hero.getController().getVelocity().add(toAnchor.normalize().multiply(pullAccel));
        if (vel.length() > pullMaxSpeed) {
            vel.normalize().multiply(pullMaxSpeed);
        }
        hero.getController().setVelocity(vel);

        if (ropeDisplay != null) {
            stretchRope(current);
        } else {
            lineVisual.play(ropeAnchor(current), anchorLocation);
        }
    }

    private void endPull(Hero hero, boolean arrived) {
        if (!pulling) return;
        pulling = false;
        removeRope();
        pullStart = null;
        anchorLocation = null;
        pullAxis = null;
        pullTicks = 0;

        if (arrived && hero.getController() != null) {
            Vector vel = hero.getController().getVelocity().multiply(exitMomentumKeep);
            vel.setY(Math.max(vel.getY(), exitYBoost));
            hero.getController().setVelocity(vel);
        }
    }

    private void clearArrow() {
        if (arrow != null && arrow.isValid()) {
            arrow.remove();
        }
        arrow = null;
        arrowOrigin = null;
        prevArrowLoc = null;
    }

    private Location ropeAnchor(Location entityLoc) {
        return entityLoc.clone().add(0, ropeAnchorY, 0);
    }

    private void stretchRope(Location entityLoc) {
        if (ropeDisplay != null && anchorLocation != null) {
            AbstractDisplayBuilder.span(ropeDisplay, ropeAnchor(entityLoc), anchorLocation,
                    ropeModelLength, ropeThickness, ropeCenterOrigin);
        }
    }

    private void removeRope() {
        if (ropeDisplay != null) {
            ropeDisplay.remove();
            ropeDisplay = null;
        }
    }

    @Override
    public void onDeath(Hero hero) {
        clearArrow();
        endPull(hero, false);
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        clearArrow();
        endPull(hero, false);
        super.onOwnerLost(hero);
    }
}
