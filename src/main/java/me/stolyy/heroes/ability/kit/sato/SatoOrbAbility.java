package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Shared projectile base for Sato's guided orbs (Bloo, Radd, Blurple).
 *
 * <p>Orbs live for a fixed {@code lifetime_ticks} instead of expiring by distance, advance along the
 * caster's look line (or along their initial launch heading with perpendicular-plane steering when
 * {@code perpendicular_guiding} is true), stall on walls (peeling off when steered away) unless
 * wall-piercing is active at spawn, and dynamically scale their {@link ItemDisplay} model to match
 * their snapshot radius.
 */
public abstract class SatoOrbAbility extends Projectile {
    private static final double WALL_BACKOFF = 0.2;

    protected final double lateralSpeed;
    protected final int lifetimeTicks;
    protected final int maxHits;
    protected final boolean hitsPierceWalls;
    protected final double modelScalePerRadius;
    protected final boolean perpendicularGuiding;

    protected SatoOrbAbility(ConfigurationSection config, HeroSkin skin) {
        this(config, skin, null);
    }

    protected SatoOrbAbility(ConfigurationSection config, HeroSkin skin, @Nullable AbilityType explicitType) {
        super(config, skin, explicitType);
        this.lateralSpeed = Configs.requireDouble(this.config, "lateral_speed");
        this.lifetimeTicks = Configs.requireInt(this.config, "lifetime_ticks");
        this.maxHits = Configs.requireInt(this.config, "max_hits");
        this.hitsPierceWalls = Configs.requireBoolean(this.config, "hits_pierce_walls");
        this.modelScalePerRadius = Configs.requireDouble(this.config, "model_scale_per_radius");
        this.perpendicularGuiding = Configs.requireBoolean(this.config, "perpendicular_guiding");
        if (this.lifetimeTicks <= 0) {
            throw new IllegalStateException("SatoOrbAbility lifetime_ticks must be > 0, got " + lifetimeTicks);
        }
        if (this.lateralSpeed < 0) {
            throw new IllegalStateException("SatoOrbAbility lateral_speed must be >= 0, got " + lateralSpeed);
        }
    }

    /** Returns all currently active orb instances owned by this ability. */
    List<OrbInstance> activeOrbs() {
        List<OrbInstance> out = new ArrayList<>();
        for (ProjectileInstance p : activeProjectiles) {
            if (p instanceof OrbInstance orb && !orb.expired()) {
                out.add(orb);
            }
        }
        return out;
    }

    /** Returns the currently active orb instance owned by this ability, or {@code null}. */
    @Nullable OrbInstance activeOrb() {
        for (int i = activeProjectiles.size() - 1; i >= 0; i--) {
            ProjectileInstance p = activeProjectiles.get(i);
            if (p instanceof OrbInstance orb && !orb.expired()) {
                return orb;
            }
        }
        return null;
    }

    /** Returns the currently guided orb owned by this ability, or {@code null}. */
    @Nullable OrbInstance guidedOrb() {
        for (int i = activeProjectiles.size() - 1; i >= 0; i--) {
            ProjectileInstance p = activeProjectiles.get(i);
            if (p instanceof OrbInstance orb && !orb.expired() && orb.isGuided()) {
                return orb;
            }
        }
        return null;
    }

    /** Resolves this ability's deferred cooldown if one is waiting (used on natural expiry or Blurple expiry). */
    void resolveOrbCooldown(Hero hero) {
        resolveCooldown(hero);
    }

    /** Removes an active orb cleanly for a Combinatorics merge without triggering its cooldown yet. */
    void consumeForMerge(OrbInstance orb) {
        orb.markMerged();
        orb.cleanup();
        activeProjectiles.remove(orb);
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (deferCooldown && isDeployed(hero)) return false;
        return super.canUse(hero);
    }

    /** When using deferred cooldowns, blocks recasting while an orb of his own or Blurple is in flight. */
    @Override
    public boolean isDeployed(Hero hero) {
        if (!deferCooldown) return false;
        if (activeOrb() != null) return true;
        return hero.findAbility(Combinatorics.class)
                .map(Combinatorics::isBlurpleActive)
                .orElse(false);
    }

    /** Snapshots whether an orb spawned right now is empowered by Four Eyes. */
    protected boolean snapshotEmpowered(Hero hero) {
        return hero.findAbility(FourEyes.class).map(FourEyes::isActive).orElse(false);
    }

    /** Snapshots effective radius at orb spawn. */
    protected double snapshotRadius(Hero hero, boolean empowered) {
        if (!empowered) return radius;
        return hero.findAbility(FourEyes.class).map(FourEyes::getOrbRadius).orElse(radius);
    }

    /** Snapshots whether the orb ignores walls completely at spawn. */
    protected boolean snapshotPiercesWalls(Hero hero, boolean empowered) {
        if (!empowered) return piercesWalls;
        return hero.findAbility(FourEyes.class).map(FourEyes::orbsPierceWalls).orElse(piercesWalls);
    }

    /** Multiplier applied to both forward and lateral movement this tick (Bloo right-click speedup). */
    protected double speedMultiplierFor(Hero hero, OrbInstance orb) {
        return 1.0;
    }

    /** Hook fired right after an orb spawns so the kit coordinator can transfer guiding. */
    protected void onOrbSpawned(Hero hero, OrbInstance orb) {
        hero.findAbility(Combinatorics.class).ifPresent(c -> c.onOrbGuided(orb));
    }

    /** Hook fired when an orb terminates (natural expiry, practice bounds, merge, or owner lost). */
    protected void onOrbEnded(Hero hero, OrbInstance orb) {
        hero.findAbility(Combinatorics.class).ifPresent(c -> c.onOrbEnded(orb));
    }

    /** Per-tick hook on a live orb after movement and before hit resolution (used by Bloo's pull). */
    protected void onOrbPostMove(Hero hero, OrbInstance orb) {}

    /** Applies a single hit to {@code victim}; returns {@code true} if the target accepted the hit. */
    protected abstract boolean applyOrbHit(Hero hero, LivingEntity victim, OrbInstance orb);

    @Override
    protected ProjectileInstance createInstance(Hero hero, Location start, ShotParams shot) {
        boolean empowered = snapshotEmpowered(hero);
        double effectiveRadius = snapshotRadius(hero, empowered);
        boolean effectivePiercesWalls = snapshotPiercesWalls(hero, empowered);
        OrbInstance orb = new OrbInstance(hero, start, getDirection(start), shot,
                empowered, effectiveRadius, effectivePiercesWalls);
        onOrbSpawned(hero, orb);
        return orb;
    }

    @Override
    protected void onInstanceEnded(Hero hero, ProjectileInstance instance) {
        if (instance instanceof OrbInstance orb) {
            onOrbEnded(hero, orb);
            if (!orb.isMerged() && !orb.isOwnerLost()) {
                resolveOrbCooldown(hero);
            }
        }
    }

    @Override
    public void onOwnerLost(Hero hero) {
        for (ProjectileInstance p : activeProjectiles) {
            if (p instanceof OrbInstance orb) {
                orb.markOwnerLost();
            }
        }
        super.onOwnerLost(hero);
    }

    public class OrbInstance extends ProjectileInstance {
        private final boolean empowered;
        private final double effectiveRadius;
        private final boolean effectivePiercesWalls;
        private final Vector initialHeading;
        private final Vector lastHeading;
        private final Map<UUID, Integer> victimHitCounts = new HashMap<>();
        private final Map<UUID, Long> victimLastHitMs = new HashMap<>();

        private boolean guided = true;
        private boolean stalled = false;
        private boolean merged = false;
        private boolean ownerLost = false;

        OrbInstance(Hero hero, Location start, Vector direction, ShotParams shot,
                    boolean empowered, double effectiveRadius, boolean effectivePiercesWalls) {
            super(hero, start, direction, shot);
            this.empowered = empowered;
            this.effectiveRadius = effectiveRadius;
            this.effectivePiercesWalls = effectivePiercesWalls;
            Vector norm = direction.lengthSquared() > 1e-12
                    ? direction.clone().normalize()
                    : new Vector(0, 0, 1);
            this.initialHeading = norm.clone();
            this.lastHeading = norm;
        }

        public boolean isEmpowered() { return empowered; }
        public double effectiveRadius() { return effectiveRadius; }
        public boolean effectivePiercesWalls() { return effectivePiercesWalls; }
        public boolean isGuided() { return guided; }
        public void setGuided(boolean guided) { this.guided = guided; }
        public boolean isStalled() { return stalled; }
        public boolean isMerged() { return merged; }
        public boolean isOwnerLost() { return ownerLost; }
        public int ticksAlive() { return ticksAlive; }
        public Vector lastHeading() { return lastHeading.clone(); }

        /** Stops guiding and scales remaining velocity by {@code speedMult} (0 parks the orb in place). */
        public void releaseGuiding(double speedMult) {
            this.guided = false;
            if (speedMult <= 1e-6) {
                this.velocity.zero();
                this.stalled = true;
            } else {
                this.velocity.multiply(speedMult);
                this.stalled = false;
            }
        }

        void markMerged() { this.merged = true; }
        void markOwnerLost() { this.ownerLost = true; }

        @Override
        protected int maxLifetimeTicks() {
            return lifetimeTicks;
        }

        private boolean isOwnerAliveForGuiding() {
            if (hero.isRespawning() || hero.isEliminated()) return false;
            Controller c = hero.getController();
            return c != null && c.getEntity() != null && c.getEntity().isValid() && !c.getEntity().isDead();
        }

        @Override
        public boolean tick() {
            if (expired) return true;
            if (++ticksAlive > maxLifetimeTicks()) {
                finishOrb();
                return true;
            }
            if (!PracticeManager.isWithinPracticeBounds(hero, currentLoc)) {
                cleanup();
                return true;
            }

            Vector desiredStep = computeDesiredStep();
            stepMovement(desiredStep);

            if (!PracticeManager.isWithinPracticeBounds(hero, currentLoc)) {
                cleanup();
                return true;
            }

            onOrbPostMove(hero, this);
            if (expired) return true;

            sweepSphereHits();
            if (expired) return true;

            displayOrbVisuals();
            return false;
        }

        private Vector computeDesiredStep() {
            if (!guided || !isOwnerAliveForGuiding()) {
                return stalled ? new Vector() : velocity.clone();
            }

            Location eye = hero.getController().getEyeLocation();
            Vector look = eye.getDirection().normalize();
            Vector rel = currentLoc.toVector().subtract(eye.toVector());

            double mult = speedMultiplierFor(hero, this);
            double fwd = shot.speed() * mult;
            double lat = lateralSpeed * mult;

            if (perpendicularGuiding) {
                Vector axis = initialHeading;
                Vector step = axis.clone().multiply(fwd);
                Vector perp = computePerpendicularSteer(eye, look, rel, axis);
                double perpLen = perp.length();
                if (perpLen > 1e-6) {
                    step.add(perp.multiply(Math.min(perpLen, lat) / perpLen));
                }
                return step;
            }

            // Whole look line through eye: negative projections converge naturally when Sato turns around.
            double proj = rel.dot(look);
            Vector toLine = look.clone().multiply(proj).subtract(rel);
            double latDist = toLine.length();

            Vector step = look.clone().multiply(fwd);
            if (latDist > 1e-6) {
                step.add(toLine.multiply(Math.min(latDist, lat) / latDist));
            }
            return step;
        }

        /**
         * Intersects the crosshair ray with the plane through {@code currentLoc} perpendicular to
         * {@code axis}. Falls back to projecting the look direction onto that plane when looking
         * nearly perpendicular or away from {@code axis}.
         */
        private Vector computePerpendicularSteer(Location eye, Vector look, Vector rel, Vector axis) {
            double denom = look.dot(axis);
            double along = rel.dot(axis);
            if (denom > 0.15 && along > 0) {
                double t = along / denom;
                Vector targetOnPlane = eye.toVector().add(look.clone().multiply(t));
                Vector delta = targetOnPlane.subtract(currentLoc.toVector());
                // Remove any floating-point component along axis so velocity along axis stays exact.
                delta.subtract(axis.clone().multiply(delta.dot(axis)));
                return delta;
            }
            Vector lookOnPlane = look.clone().subtract(axis.clone().multiply(denom));
            return lookOnPlane.lengthSquared() > 1e-6 ? lookOnPlane.normalize().multiply(lateralSpeed) : new Vector();
        }

        private void stepMovement(Vector desiredStep) {
            double stepLen = desiredStep.length();
            if (stepLen <= 1e-6) {
                velocity.zero();
                return;
            }

            Vector dir = desiredStep.clone().multiply(1.0 / stepLen);
            if (effectivePiercesWalls) {
                currentLoc.add(desiredStep);
                velocity.copy(desiredStep);
                lastHeading.copy(dir);
                stalled = false;
                return;
            }

            RayTraceResult wall = WallDetection.rayTraceBlock(currentLoc, dir, stepLen);
            if (wall == null || wall.getHitBlock() == null) {
                currentLoc.add(desiredStep);
                velocity.copy(desiredStep);
                lastHeading.copy(dir);
                stalled = false;
                return;
            }

            boolean wasStalled = stalled;
            Location hitPos = wall.getHitPosition().toLocation(currentLoc.getWorld());
            double distToHit = currentLoc.distance(hitPos);
            if (distToHit > WALL_BACKOFF) {
                currentLoc.add(dir.clone().multiply(distToHit - WALL_BACKOFF));
            }

            BlockFace face = wall.getHitBlockFace();
            if (guided && isOwnerAliveForGuiding() && face != null) {
                // Project desired step onto the wall plane so looking sideways/away peels the orb free.
                Vector normal = face.getDirection();
                double into = desiredStep.dot(normal);
                Vector slide = into < 0
                        ? desiredStep.clone().subtract(normal.clone().multiply(into))
                        : desiredStep.clone();
                double slideLen = slide.length();
                if (slideLen > 1e-4) {
                    Vector slideDir = slide.clone().multiply(1.0 / slideLen);
                    RayTraceResult slideWall = WallDetection.rayTraceBlock(currentLoc, slideDir, slideLen);
                    if (slideWall == null || slideWall.getHitBlock() == null) {
                        currentLoc.add(slide);
                        velocity.copy(slide);
                        lastHeading.copy(slideDir);
                        stalled = false;
                        return;
                    }
                    Location cornerHit = slideWall.getHitPosition().toLocation(currentLoc.getWorld());
                    double cornerDist = currentLoc.distance(cornerHit);
                    if (cornerDist > WALL_BACKOFF) {
                        currentLoc.add(slideDir.clone().multiply(cornerDist - WALL_BACKOFF));
                    }
                }
            }

            velocity.zero();
            stalled = true;
            if (!wasStalled) {
                wallSound.play(hitPos, hero.getController());
                wallVisual.play(hitPos);
            }
        }

        private void sweepSphereHits() {
            LivingEntity self = hero.getController().getEntity();
            if (self == null) return;
            Hitbox.sphere(currentLoc, effectiveRadius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .checkWalls(!hitsPierceWalls)
                    .onHit(this::tryHitVictim)
                    .check();
        }

        private void tryHitVictim(LivingEntity victim) {
            if (expired) return;
            UUID vid = victim.getUniqueId();
            int count = victimHitCounts.getOrDefault(vid, 0);
            if (maxHits > 0 && count >= maxHits) return;

            long now = System.currentTimeMillis();
            Long lastMs = victimLastHitMs.get(vid);
            if (hitIntervalMs > 0 && lastMs != null && now - lastMs < hitIntervalMs) return;

            if (applyOrbHit(hero, victim, this)) {
                victimHitCounts.put(vid, count + 1);
                victimLastHitMs.put(vid, now);
            }
        }

        private void displayOrbVisuals() {
            if (displayEntity == null) {
                displayEntity = projVisual.spawnDisplay(currentLoc, hero.getSkin().getId());
                if (displayEntity != null) {
                    float s = (float) (effectiveRadius * modelScalePerRadius);
                    AbstractDisplayBuilder.edit(displayEntity, t -> new Transformation(
                            t.getTranslation(), t.getLeftRotation(), new Vector3f(s, s, s), t.getRightRotation()));
                    if (spinDegPerTick != 0) {
                        spinRadians = (float) Math.toRadians(spinDegPerTick);
                        AbstractDisplayBuilder.orient(displayEntity, lastHeading, projVisual.modelBackOffset(), spinRadians);
                    } else {
                        AbstractDisplayBuilder.orient(displayEntity, lastHeading, projVisual.modelBackOffset());
                    }
                }
            } else {
                if (spinDegPerTick != 0) {
                    spinRadians += (float) Math.toRadians(spinDegPerTick);
                    AbstractDisplayBuilder.follow(displayEntity, currentLoc, lastHeading, projVisual.modelBackOffset(), spinRadians);
                } else {
                    AbstractDisplayBuilder.follow(displayEntity, currentLoc, lastHeading, projVisual.modelBackOffset());
                }
            }

            // Particle fallback when no ITEM_DISPLAY model is configured yet — scales with effectiveRadius.
            if (displayEntity == null) {
                projVisual.play(currentLoc, lastHeading, effectiveRadius, hero.getSkin().getId());
            }

            if (trailSpacing > 0 && ++trailTickCounter >= trailSpacing) {
                trailTickCounter = 0;
                trailVisual.play(currentLoc, lastHeading, effectiveRadius, hero.getSkin().getId());
            }
        }

        private void finishOrb() {
            if (displayEntity != null && !displayEntity.isDead()) {
                AbstractDisplayBuilder.follow(displayEntity, currentLoc, lastHeading, projVisual.modelBackOffset(), spinRadians);
                ItemDisplay lastFrame = displayEntity;
                displayEntity = null;
                Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), lastFrame::remove, 2L);
            }
            cleanup();
        }
    }
}
