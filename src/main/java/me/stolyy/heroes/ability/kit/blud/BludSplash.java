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
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Blud's decelerating spinning disc ({@code type: bludsplash}).
 * Travels straight while decelerating to a halt (or stopping early on walls), spins in place
 * through a fixed linger window, deals interval-gated additive contact hits during both travel
 * and linger (shared per-victim interval across all active discs, per-victim per-disc hit cap),
 * and detonates an {@link Aoe} explosion through a child ability with its own {@code ult_charge_ms}.
 */
public class BludSplash extends Projectile {
    private static final double WALL_BACKOFF = 0.25;

    private final double deceleration;
    private final int lingerTicks;
    private final long contactHitIntervalMs;
    private final int maxContactHits;
    private final int maxActive;
    private final ExplosionChild explosion;

    // Shared across all active discs owned by this Blud so overlapping discs cannot multiply DPS.
    private final Map<UUID, Long> sharedContactHistory = new HashMap<>();

    public BludSplash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.deceleration = Configs.requireDouble(this.config, "deceleration");
        if (this.deceleration <= 0) {
            throw new IllegalStateException("BludSplash deceleration must be > 0, got " + deceleration);
        }
        this.lingerTicks = Configs.requireInt(this.config, "linger_ticks");
        this.contactHitIntervalMs = Configs.requireInt(this.config, "contact_hit_interval_ticks") * Heroes.MS_PER_TICK;
        this.maxContactHits = Configs.requireInt(this.config, "max_contact_hits");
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
        sharedContactHistory.clear();
        explosion.onOwnerLost(hero);
    }

    private class DiscInstance extends ProjectileInstance {
        private final Vector initialHeading;
        private final Map<UUID, Integer> discContactCounts = new HashMap<>();
        private boolean lingering = false;
        private int lingerRemaining = lingerTicks;

        DiscInstance(Hero hero, Location start, ShotParams shot) {
            super(hero, start, shot);
            this.initialHeading = velocity.lengthSquared() > 1e-12
                    ? velocity.clone().normalize()
                    : start.getDirection().clone().normalize();
        }

        @Override
        protected int maxLifetimeTicks() {
            int travelMax = (int) Math.ceil(shot.speed() / deceleration) + 20;
            return travelMax + lingerTicks + 40;
        }

        @Override
        public boolean tick() {
            if (expired) return true;
            if (overLifetime()) return true;

            Location prevLoc = currentLoc.clone();

            if (!lingering) {
                double curSpeed = velocity.length();
                if (curSpeed <= 1e-6) {
                    enterLinger();
                } else {
                    Vector step = velocity.clone();
                    double stepLen = step.length();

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
                        currentLoc.add(step);
                        distanceTraveled += stepLen;
                        double nextSpeed = Math.max(0.0, curSpeed - deceleration);
                        if (nextSpeed <= 1e-6 || distanceTraveled >= flightRange()) {
                            velocity.zero();
                            enterLinger();
                        } else {
                            velocity.copy(initialHeading).multiply(nextSpeed);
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

        private void enterLinger() {
            if (lingering) return;
            lingering = true;
            lingerRemaining = lingerTicks;
        }

        private void sweepTravelContacts(Location prevLoc, double sweepLen) {
            LivingEntity self = hero.getController().getEntity();
            Hitbox.cylinder(prevLoc, initialHeading, Math.max(0.1, radius), sweepLen)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .pierce(true)
                    .onHit((victim, loc) -> tryContactHit(victim, true))
                    .check();
        }

        private void sweepLingerContacts() {
            LivingEntity self = hero.getController().getEntity();
            Hitbox.sphere(currentLoc, Math.max(0.1, radius))
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .onHit(victim -> tryContactHit(victim, false))
                    .check();
        }

        private void tryContactHit(LivingEntity victim, boolean travelling) {
            UUID vid = victim.getUniqueId();
            int hits = discContactCounts.getOrDefault(vid, 0);
            if (hits >= maxContactHits) return;

            long now = System.currentTimeMillis();
            Long lastHit = sharedContactHistory.get(vid);
            if (lastHit != null && now - lastHit < contactHitIntervalMs) return;

            sharedContactHistory.put(vid, now);
            discContactCounts.put(vid, hits + 1);

            Vector kbDir;
            if (travelling) {
                kbDir = initialHeading.clone();
            } else {
                kbDir = victim.getBoundingBox().getCenter().subtract(currentLoc.toVector());
                if (kbDir.lengthSquared() < 1e-6) {
                    kbDir = initialHeading.clone();
                } else {
                    kbDir.normalize();
                }
            }

            hitSound.play(victim.getEyeLocation(), hero.getController());
            hitVisual.play(victim.getEyeLocation());
            hit(hero, victim)
                    .damage(damage)
                    .knockback(knockback)
                    .direction(kbDir)
                    .accumulate()
                    .execute();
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

    /** Child ability representing the disc's final explosion so it carries its own {@code ult_charge_ms}. */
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
