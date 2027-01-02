package me.stolyy.heroes.ability.kit.crossbone;

import me.stolyy.heroes.ability.Armable;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * Crossbone's grapple passive ({@code type: ropedarrow}, {@code activation: DROP}): arms the next
 * crossbow load (1 Quiver arrow + cooldown). Anchors to normal solid blocks and players (ignoring
 * {@link Material#BARRIER} outer map walls), then applies a softer additive continuous pull half
 * the distance toward the anchor, finishing with a small hop and preserved exit momentum.
 */
public class RopedArrow extends BaseAbility implements ArmedCrossbowShot {
    private final double speed;
    private final double maxRange;
    private final double pullFraction;
    private final double pullAccel;
    private final double pullMaxSpeed;
    private final double arrivalThreshold;
    private final int maxPullTicks;
    private final double exitYBoost;
    private final double exitMomentumKeep;

    private final SoundEffect armSound;
    private final SoundEffect fireSound;
    private final SoundEffect anchorSound;
    private final VisualEffect lineVisual;
    private final double ropeModelLength;
    private final boolean ropeCenterOrigin;
    private final double ropeAnchorY;

    private CrossboneCrossbow crossbow;
    private final ArmMode armMode;
    private boolean armed = false;
    private boolean inFlight = false;

    // Active pull state
    private boolean pulling = false;
    private @Nullable Location pullStart;
    private @Nullable Location anchorLocation;
    private @Nullable Vector pullAxis;
    private double targetTravelDistance;
    private int pullTicks = 0;
    private @Nullable ItemDisplay ropeDisplay;
    private float ropeThickness = 1.0f;

    public RopedArrow(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.speed = Configs.requireDouble(this.config, "speed");
        this.armMode = ArmMode.read(this.config);
        this.maxRange = Configs.requireDouble(this.config, "max_range");
        this.pullFraction = Configs.requireDouble(this.config, "pull_fraction");
        this.pullAccel = Configs.requireDouble(this.config, "pull_accel");
        this.pullMaxSpeed = Configs.requireDouble(this.config, "pull_max_speed");
        this.arrivalThreshold = Configs.requireDouble(this.config, "arrival_threshold");
        this.maxPullTicks = Configs.requireInt(this.config, "max_pull_ticks");
        this.exitYBoost = Configs.requireDouble(this.config, "exit_y_boost");
        this.exitMomentumKeep = Configs.requireDouble(this.config, "exit_momentum_keep");

        this.armSound = SoundEffect.optional(this.config, "visuals.arm_sound");
        this.fireSound = SoundEffect.optional(this.config, "visuals.fire_sound");
        this.anchorSound = SoundEffect.optional(this.config, "visuals.anchor_sound");

        ConfigurationSection lineConfig = Configs.requireSection(this.config, "visuals.line_visual");
        this.lineVisual = new VisualEffect(lineConfig);
        this.ropeModelLength = Configs.requireDouble(lineConfig, "model_length");
        this.ropeCenterOrigin = "CENTER".equalsIgnoreCase(Configs.requireString(lineConfig, "model_origin"));
        this.ropeAnchorY = Configs.requireDouble(lineConfig, "anchor_y");
    }

    @Override
    public void initialize(Hero hero) {
        this.crossbow = hero.findAbility(CrossboneCrossbow.class)
                .orElseThrow(() -> new IllegalStateException(
                        "RopedArrow on hero '" + hero.getName() + "' requires a CrossboneCrossbow primary"));
    }

    @Override
    public boolean isArmed() {
        return armed;
    }

    @Override
    public void disarm() {
        armed = false;
        cancelDeferredCooldown();
    }

    @Override
    public ShotKind shotKind() {
        return ShotKind.ROPED_ARROW;
    }

    @Override
    public ArmMode armMode() {
        return armMode;
    }

    @Override
    public int arrowsToCommit(int availableArrows) {
        return availableArrows >= 1 ? 1 : -1;
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (armed || inFlight || pulling) return false;
        if (crossbow.hasPriorityArmed(hero, this)) return false;
        if (crossbow.getQuiver().getArrows() < 1) {
            hero.getController().sendActionBar(GameConfigManager.getMessage("ability.crossbone.no-arrows"));
            return false;
        }
        return true;
    }

    @Override
    public void perform(Hero hero) {
        boolean firesNow = armMode == ArmMode.INSTANT_FIRE;
        if (!firesNow) {
            Armable.disarmOthers(hero, this);
            armSound.play(hero.getController().getLocation(), hero.getController());
            hero.getController().sendActionBar(GameConfigManager.getMessage("ability.crossbone.armed",
                    Map.of("ability", getName())));
        }
        armed = true;
        crossbow.onAbilityArmed(hero, this);
    }

    @Override
    public void fireLoaded(Hero hero, CrossboneCrossbow weapon, int shotCount, Vector aim) {
        armed = false;
        inFlight = true;
        fireSound.play(hero.getController().getLocation(), hero.getController());

        weapon.launchTrackedArrow(hero, aim, speed, new CrossboneCrossbow.ArrowHandler() {
            @Override
            public double maxRange() {
                return maxRange;
            }

            @Override
            public void onEntityHit(Hero h, LivingEntity victim, AbstractArrow arrow) {
                inFlight = false;
                Location anchor = arrow.getLocation().clone();
                arrow.remove();
                if (GameManager.isOutsideInnerBounds(h, anchor)) {
                    resolveMissCooldown();
                    return;
                }
                // X21 + Claude #8: anchor at point of impact (stationary), no damage or knockback.
                beginPull(h, anchor);
                resolveCooldown(h);
            }

            @Override
            public void onGroundHit(Hero h, AbstractArrow arrow, Block hitBlock) {
                inFlight = false;
                Location anchor = arrow.getLocation().clone();
                arrow.remove();
                // Reject outer-wall anchors (position outside map inner box) and inner barrier blocks.
                if (hitBlock.getType() == Material.BARRIER || GameManager.isOutsideInnerBounds(h, anchor)) {
                    resolveMissCooldown();
                    return;
                }
                beginPull(h, anchor);
                resolveCooldown(h);
            }

            @Override
            public void onExpired(Hero h, AbstractArrow arrow) {
                inFlight = false;
                resolveMissCooldown();
            }
        });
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

    @Override
    protected void onTick(Hero hero) {
        if (!pulling) return;

        if (hero.isRespawning() || hero.isEliminated() || hero.getController() == null
                || hero.getController().isSneaking()
                || ++pullTicks > maxPullTicks) {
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

        // Softer additive continuous pull toward the anchor (X27) so gravity/WASD can bend the arc.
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
        if (armed) {
            armed = false;
            cancelDeferredCooldown();
        }
        inFlight = false;
        endPull(hero, false);
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        armed = false;
        inFlight = false;
        endPull(hero, false);
        super.onOwnerLost(hero);
    }
}
