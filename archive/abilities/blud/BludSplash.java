package me.stolyy.heroes.ability.kit.blud;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.Aoe;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/**
 * Blud's decelerating spinning disc ({@code type: bludsplash}).
 * Flies straight at full speed for {@code decel_start_distance} blocks, then slows evenly so it comes
 * to rest exactly at {@code range} (or stops early on a wall) and spins in place. It detonates an
 * {@link Aoe} explosion the moment it touches an enemy, in flight or at rest, or when the linger
 * window runs out untouched.
 *
 * <p>The touch itself is an ordinary projectile hit through the template's normal hit path
 * ({@code kb_type}, {@code status:}, hit sound), on the nearest enemy in the disc's path. The hit
 * location it reports is the disc's centre at the moment of contact, so {@code kb_type: HIT_LOCATION}
 * knocks the victim away from the disc's centre. The explosion goes off at that same point as a
 * separate hit, and lands on the victim the disc struck as well as anyone else in its radius.
 */
public class BludSplash extends Projectile {
    private static final double WALL_BACKOFF = 0.25;

    private final double decelStartDistance;
    private final int lingerTicks;
    private final int maxActive;
    private final ExplosionChild explosion;

    public BludSplash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.decelStartDistance = Configs.requireDouble(this.config, "decel_start_distance");
        if (this.decelStartDistance < 0) {
            throw new IllegalStateException("BludSplash decel_start_distance must be >= 0, got " + decelStartDistance);
        }
        if (this.speed <= 0) {
            throw new IllegalStateException("BludSplash speed must be > 0, got " + speed);
        }
        this.lingerTicks = Configs.requireInt(this.config, "linger_ticks");
        this.maxActive = Configs.requireInt(this.config, "max_active");
        this.explosion = new ExplosionChild(Configs.requireSection(this.config, "explosion"), skin, getType(), getName());
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (maxActive > 0 && activeProjectiles.size() >= maxActive) {
            return false;
        }
        return super.canUse(hero);
    }

    @Override
    protected ProjectileInstance createInstance(Hero hero, Location start, ShotParams shot) {
        return new DiscInstance(hero, start, shot);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        explosion.onOwnerLost(hero);
    }

    private class DiscInstance extends ProjectileInstance {
        private final Vector initialHeading;
        private int flightTicks = 0;
        private boolean lingering = false;
        private int lingerRemaining = lingerTicks;
        /** The disc's centre when it first touched an enemy; set by the contact hit, read right after the sweep. */
        private Location contactPoint;

        DiscInstance(Hero hero, Location start, ShotParams shot) {
            super(hero, start, shot);
            this.initialHeading = velocity.lengthSquared() > 1e-12
                    ? velocity.clone().normalize()
                    : start.getDirection().clone().normalize();
        }

        @Override
        protected int maxLifetimeTicks() {
            // Full speed over the cruise distance, then twice as long per block while slowing.
            double cruise = Math.min(decelStartDistance, flightRange());
            int travelMax = (int) Math.ceil((2.0 * flightRange() - cruise) / shot.speed()) + 20;
            return travelMax + lingerTicks + 40;
        }

        /**
         * Distance flown after {@code ticks} ticks of flight: full speed up to
         * {@code decel_start_distance}, then a constant slowdown sized so the disc reaches zero speed
         * exactly at its range. The slowdown is derived from the launch speed and the distance left,
         * so no speed / range / deceleration combination can stop the disc short or overshoot.
         */
        private double distanceAfter(int ticks) {
            double total = flightRange();
            double launchSpeed = shot.speed();
            double cruise = Math.min(decelStartDistance, total);
            double cruiseTicks = cruise / launchSpeed;
            if (ticks <= cruiseTicks) return launchSpeed * ticks;

            double slowDistance = total - cruise;
            if (slowDistance <= 0) return total;
            // Constant deceleration from launchSpeed to 0 over slowDistance takes 2 * distance / speed ticks.
            double slowTicks = 2.0 * slowDistance / launchSpeed;
            double t = Math.min(ticks - cruiseTicks, slowTicks);
            double slowPerTick = launchSpeed / slowTicks;
            return cruise + launchSpeed * t - 0.5 * slowPerTick * t * t;
        }

        @Override
        public boolean tick() {
            if (expired) return true;
            if (overLifetime()) return true;

            Location prevLoc = currentLoc.clone();

            if (!lingering) {
                flightTicks++;
                double stepLen = Math.min(distanceAfter(flightTicks), flightRange()) - distanceTraveled;
                if (stepLen <= 1e-6) {
                    velocity.zero();
                    enterLinger();
                } else {
                    // Check wall collision along this tick's step.
                    Location wallStop = null;
                    if (!piercesWalls) {
                        RayTraceResult wall = WallDetection.rayTraceBlock(prevLoc, initialHeading, stepLen);
                        if (wall != null && wall.getHitBlock() != null) {
                            wallStop = wall.getHitPosition().toLocation(prevLoc.getWorld());
                        }
                    }

                    double sweepLen = wallStop != null ? prevLoc.distance(wallStop) : stepLen;
                    if (sweepLen > 1e-6) {
                        sweepTravelContacts(prevLoc, sweepLen);
                        if (burstOnContact()) return true;
                    }

                    if (wallStop != null) {
                        Location backed = wallStop.clone().subtract(initialHeading.clone().multiply(WALL_BACKOFF));
                        currentLoc.setX(backed.getX());
                        currentLoc.setY(backed.getY());
                        currentLoc.setZ(backed.getZ());
                        wallSound.play(wallStop, hero.getController());
                        wallVisual.play(wallStop);
                        velocity.zero();
                        enterLinger();
                    } else {
                        velocity.copy(initialHeading).multiply(stepLen);
                        currentLoc.add(velocity);
                        distanceTraveled += stepLen;
                        if (flightRange() - distanceTraveled <= 1e-6) {
                            velocity.zero();
                            enterLinger();
                        }
                    }
                }
            }

            if (!PracticeManager.isWithinPracticeBounds(hero, currentLoc)) {
                cleanup();
                return true;
            }

            if (lingering) {
                sweepLingerContacts();
                if (burstOnContact()) return true;
                lingerRemaining--;
                if (lingerRemaining <= 0) {
                    explosion.detonate(hero, currentLoc);
                    finishWithHeading();
                    return true;
                }
            }

            displaySpinningVisuals();
            return false;
        }

        /**
         * Ends the disc where it touched an enemy, straight after that contact hit. Also true when the
         * contact hit itself ended the match, which tears the disc down before this is reached.
         */
        private boolean burstOnContact() {
            if (expired) return true;
            if (contactPoint == null) return false;
            currentLoc.setX(contactPoint.getX());
            currentLoc.setY(contactPoint.getY());
            currentLoc.setZ(contactPoint.getZ());
            explosion.detonate(hero, currentLoc);
            finishWithHeading();
            return true;
        }

        private void enterLinger() {
            if (lingering) return;
            lingering = true;
            lingerRemaining = lingerTicks;
        }

        private void sweepTravelContacts(Location prevLoc, double sweepLen) {
            LivingEntity self = hero.getController().getEntity();
            Hitbox.cylinder(prevLoc, initialHeading, discRadius(), sweepLen)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .pierce(false)
                    .attackDamage(contactDamage())
                    .shareHitHistory(hitbox.hitHistory())
                    .onHit((victim, loc) -> contactHit(victim, contactCenter(victim, prevLoc, loc)))
                    .check();
        }

        private void sweepLingerContacts() {
            LivingEntity self = hero.getController().getEntity();
            Hitbox.sphere(currentLoc, discRadius())
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .attackDamage(contactDamage())
                    .shareHitHistory(hitbox.hitHistory())
                    .onHit(victim -> contactHit(victim, currentLoc))
                    .check();
        }

        private double discRadius() {
            return Math.max(0.1, radius);
        }

        private double contactDamage() {
            return shot.damage() != null ? shot.damage() : damage;
        }

        /**
         * The disc's centre at the moment it touched {@code victim} during a travel step.
         * The cylinder reports where its axis enters the victim's box grown by the disc radius, which
         * is that centre. A victim the disc already overlaps when the step starts (thrown from point
         * blank) has no entry point on the path, so the centre is where the step began.
         */
        private Location contactCenter(LivingEntity victim, Location stepStart, Location reported) {
            BoundingBox grown = victim.getBoundingBox().clone().expand(discRadius());
            return grown.contains(stepStart.toVector()) ? stepStart.clone() : reported.clone();
        }

        /** One ordinary projectile hit; the first one of a disc also marks where it bursts. */
        private void contactHit(LivingEntity victim, Location discCenter) {
            if (contactPoint == null) contactPoint = discCenter.clone();
            Location from = discCenter.clone();
            // HIT_LOCATION knockback points from the hit location to the victim's centre. If the two
            // coincide there is no direction, so step the location back along the flight path.
            if (victim.getBoundingBox().getCenter().distanceSquared(from.toVector()) < 1e-6) {
                from.subtract(initialHeading.clone().multiply(0.1));
            }
            currentDirection = initialHeading.clone();
            lastHitDistance = distanceTraveled;
            withActiveShot(shot, hitbox.hitHistory(), () -> BludSplash.this.onHit(hero, victim, from));
        }

        private void displaySpinningVisuals() {
            if (displayEntity == null) {
                displayEntity = projVisual.spawnDisplay(currentLoc, hero.getSkin().getId());
                if (displayEntity != null) {
                    if (spinDegPerTick != 0) {
                        spinRadians = (float) Math.toRadians(spinDegPerTick);
                        AbstractDisplayBuilder.orient(displayEntity, initialHeading, projVisual.modelBackOffset(), spinRadians);
                    } else {
                        AbstractDisplayBuilder.orient(displayEntity, initialHeading, projVisual.modelBackOffset());
                    }
                }
            } else {
                if (spinDegPerTick != 0) {
                    spinRadians += (float) Math.toRadians(spinDegPerTick);
                    AbstractDisplayBuilder.follow(displayEntity, currentLoc, initialHeading, projVisual.modelBackOffset(), spinRadians);
                } else {
                    AbstractDisplayBuilder.follow(displayEntity, currentLoc, initialHeading, projVisual.modelBackOffset());
                }
            }

            if (displayEntity == null) {
                projVisual.play(currentLoc, initialHeading, hero.getSkin().getId());
            }

            if (trailSpacing > 0 && ++trailTickCounter >= trailSpacing) {
                trailTickCounter = 0;
                trailVisual.play(currentLoc, initialHeading, hero.getSkin().getId());
            }
        }

        private void finishWithHeading() {
            if (displayEntity != null && !displayEntity.isDead()) {
                if (spinDegPerTick != 0) {
                    spinRadians += (float) Math.toRadians(spinDegPerTick);
                    AbstractDisplayBuilder.follow(displayEntity, currentLoc, initialHeading, projVisual.modelBackOffset(), spinRadians);
                } else {
                    AbstractDisplayBuilder.follow(displayEntity, currentLoc, initialHeading, projVisual.modelBackOffset());
                }
                ItemDisplay lastFrame = displayEntity;
                displayEntity = null;
                Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), lastFrame::remove, 2L);
            }
            cleanup();
        }
    }

    /** Child ability for the disc's final explosion: its own damage, knockback and {@code kb_type}, separate from the contact hit. */
    private static class ExplosionChild extends BaseAbility {
        private final Aoe aoe;

        ExplosionChild(ConfigurationSection config, HeroSkin skin, AbilityType slotType, String parentName) {
            super(config, skin, slotType);
            inheritNameIfDefault(parentName);
            this.aoe = new Aoe(this.config, this);
        }

        void detonate(Hero hero, Location loc) {
            aoe.detonate(loc, null, hero, null, damage, knockback);
        }

        @Override
        public void perform(Hero hero) {}
    }
}
