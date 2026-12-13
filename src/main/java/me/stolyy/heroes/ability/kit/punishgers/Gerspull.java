package me.stolyy.heroes.ability.kit.punishgers;

import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;

/**
 * Punishgers' grapple passive ({@code type: gerspull}, {@code activation: SNEAK}): fires a standard
 * tick-stepped {@link Projectile} (configured with half gravity and a flight trail) that anchors to
 * solid blocks or players (ignoring {@link Material#BARRIER} outer map walls), then applies a soft
 * additive continuous pull halfway toward the anchor with a small hop and preserved exit momentum.
 */
public class Gerspull extends Projectile {
    private final double pullFraction;
    private final double pullAccel;
    private final double pullMaxSpeed;
    private final double arrivalThreshold;
    private final int maxPullTicks;
    private final double exitYBoost;
    private final double exitMomentumKeep;

    private final SoundEffect anchorSound;
    private final VisualEffect lineVisual;
    private final double ropeModelLength;
    private final boolean ropeCenterOrigin;
    private final double ropeAnchorY;

    // Active flight tracking
    private boolean shotResolved = true;
    private @Nullable BlockFace lastWallFace;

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
        this.pullFraction = Configs.requireDouble(this.config, "pull_fraction");
        this.pullAccel = Configs.requireDouble(this.config, "pull_accel");
        this.pullMaxSpeed = Configs.requireDouble(this.config, "pull_max_speed");
        this.arrivalThreshold = Configs.requireDouble(this.config, "arrival_threshold");
        this.maxPullTicks = Configs.requireInt(this.config, "max_pull_ticks");
        this.exitYBoost = Configs.requireDouble(this.config, "exit_y_boost");
        this.exitMomentumKeep = Configs.requireDouble(this.config, "exit_momentum_keep");

        this.anchorSound = SoundEffect.optional(this.config, "visuals.anchor_sound");

        ConfigurationSection lineConfig = Configs.requireSection(this.config, "visuals.line_visual");
        this.lineVisual = new VisualEffect(lineConfig);
        this.ropeModelLength = Configs.requireDouble(lineConfig, "model_length");
        this.ropeCenterOrigin = "CENTER".equalsIgnoreCase(Configs.requireString(lineConfig, "model_origin"));
        this.ropeAnchorY = Configs.requireDouble(lineConfig, "anchor_y");
    }

    @Override
    protected boolean canUse(Hero hero) {
        return activeProjectiles.isEmpty() && !pulling;
    }

    @Override
    public boolean isDeployed(Hero hero) {
        return !activeProjectiles.isEmpty() || pulling;
    }

    @Override
    protected ProjectileInstance createInstance(Hero hero, Location start, ShotParams shot) {
        shotResolved = false;
        lastWallFace = null;
        return new GerspullInstance(hero, start, shot);
    }

    @Override
    public void onHit(Hero attacker, LivingEntity victim, Location hitLoc) {
        if (shotResolved) return;
        shotResolved = true;
        Location anchor = victim.getLocation().add(0, 1.0, 0);
        if (GameManager.isOutsideInnerBounds(attacker, anchor)) {
            resolveMissCooldown();
            return;
        }
        beginPull(attacker, anchor);
        resolveCooldown(attacker);
    }

    @Override
    public void onHitWall(Hero hero, Location wallLoc) {
        if (shotResolved) return;
        shotResolved = true;
        if (isBarrierHit(wallLoc, lastWallFace, currentDirection)
                || GameManager.isOutsideInnerBounds(hero, wallLoc)) {
            resolveMissCooldown();
            return;
        }
        beginPull(hero, wallLoc.clone());
        resolveCooldown(hero);
    }

    @Override
    public void onExpire(Hero hero, Location location) {
        if (shotResolved) return;
        shotResolved = true;
        resolveMissCooldown();
    }

    @Override
    protected void onInstanceEnded(Hero hero, ProjectileInstance instance) {
        if (!shotResolved) {
            shotResolved = true;
            resolveMissCooldown();
        }
    }

    @Override
    protected void onProjectileTick(Hero hero) {
        if (pulling) {
            tickPull(hero);
        }
    }

    private static boolean isBarrierHit(Location wallLoc, @Nullable BlockFace face, @Nullable Vector dir) {
        if (face != null) {
            Location intoBlock = wallLoc.clone().subtract(
                    face.getModX() * 0.25, face.getModY() * 0.25, face.getModZ() * 0.25);
            if (intoBlock.getBlock().getType() == Material.BARRIER) return true;
        }
        if (dir != null && dir.lengthSquared() > 1e-6) {
            Location ahead = wallLoc.clone().add(dir.clone().normalize().multiply(0.25));
            if (ahead.getBlock().getType() == Material.BARRIER) return true;
        }
        return wallLoc.getBlock().getType() == Material.BARRIER;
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

    private void clearProjectiles() {
        shotResolved = true;
        for (ProjectileInstance p : new ArrayList<>(activeProjectiles)) {
            p.cleanup();
        }
        activeProjectiles.clear();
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
        clearProjectiles();
        endPull(hero, false);
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        clearProjectiles();
        endPull(hero, false);
        super.onOwnerLost(hero);
    }

    private final class GerspullInstance extends ProjectileInstance {
        GerspullInstance(Hero hero, Location start, ShotParams shot) {
            super(hero, start, shot);
        }

        @Override
        protected boolean onBounce(@Nullable BlockFace face, Location wallLoc) {
            lastWallFace = face;
            return false;
        }
    }
}
