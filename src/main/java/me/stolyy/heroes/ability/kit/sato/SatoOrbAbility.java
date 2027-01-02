package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.ColorParser;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.format.TextColor;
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
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Shared base for Sato's guided orbs (Bloo, Radd, Blurple). What the orbs have in common comes from
 * {@code shared.orbs} in the hero file; an {@link OrbScale} multiplies it for Blurple.
 *
 * <p>An orb lives until its lifespan runs out instead of expiring by distance. While steered it
 * advances along the caster's look line (or along its launch heading with perpendicular-plane
 * steering when {@code perpendicular_guiding} is true) at the speed of its {@link SatoGear},
 * times the slow if {@link SatoBrake} put it on, and back toward him while he sneaks; otherwise it keeps its last velocity.
 * During {@link FourEyes} it seeks instead. It stalls on walls
 * (peeling off when steered away) unless it pierces them, and its {@link ItemDisplay} model is scaled
 * to its radius.
 */
public abstract class SatoOrbAbility extends Projectile {
    private static final double WALL_BACKOFF = 0.2;
    private static final double MS_PER_TICK = Heroes.MS_PER_TICK;

    /** Multipliers on the shared speed, radius and lifespan, and whether pressing its controls makes the orb last longer. */
    record OrbScale(double speed, double radius, double lifespan, boolean extendable) {
        static final OrbScale NONE = new OrbScale(1.0, 1.0, 1.0, true);

        OrbScale {
            if (!(speed > 0) || !(radius > 0) || !(lifespan > 0)) {
                throw new IllegalStateException("Sato orb speed, radius and lifespan multipliers must be > 0, got "
                        + speed + ", " + radius + ", " + lifespan);
            }
        }
    }

    protected final double lateralSpeed;
    protected final int maxHits;
    protected final boolean hitsPierceWalls;
    protected final double modelScalePerRadius;
    protected final boolean perpendicularGuiding;

    private final Map<SatoGear, Double> gearMults = new EnumMap<>(SatoGear.class);
    private final SatoGear startGear;
    private final double slowSpeedMult;
    private final double reverseSpeedMult;
    private final double reverseStop;
    private final double lifespanTicks;
    private final double lifespanCapTicks;
    private final double inputLifespanTicks;
    private final SoundEffect gearUpSound;
    private final SoundEffect retakeSound;
    private final SoundEffect topGearSound;
    private final SoundEffect slowSound;
    private final SoundEffect unslowSound;
    private final TextColor barColor;

    protected SatoOrbAbility(ConfigurationSection config, HeroSkin skin) {
        this(config, skin, null, OrbScale.NONE);
    }

    protected SatoOrbAbility(ConfigurationSection config, HeroSkin skin, @Nullable AbilityType explicitType, OrbScale scale) {
        super(config, skin, explicitType);
        this.speed = positive("speed") * scale.speed();
        this.lateralSpeed = positive("lateral_speed") * scale.speed();
        setBaseRadius(positive("radius") * scale.radius());
        this.maxHits = Configs.requireInt(this.config, "max_hits");
        this.hitsPierceWalls = Configs.requireBoolean(this.config, "hits_pierce_walls");
        this.modelScalePerRadius = Configs.requireDouble(this.config, "model_scale_per_radius");
        this.perpendicularGuiding = Configs.requireBoolean(this.config, "perpendicular_guiding");

        for (SatoGear gear : SatoGear.values()) {
            gearMults.put(gear, positive("gears." + gear.configKey()));
        }
        this.startGear = SatoGear.valueOf(Configs.requireString(this.config, "start_gear").toUpperCase());
        this.slowSpeedMult = positive("slow_speed_mult");
        this.reverseSpeedMult = positive("reverse_speed_mult");
        this.reverseStop = Configs.requireDouble(this.config, "reverse_stop_distance");

        this.lifespanTicks = positive("lifespan_ms") / MS_PER_TICK * scale.lifespan();
        double cap = positive("lifespan_cap_ms") / MS_PER_TICK * scale.lifespan();
        if (cap < lifespanTicks) {
            throw new IllegalStateException(getName() + " lifespan_cap_ms must be at least lifespan_ms");
        }
        this.lifespanCapTicks = scale.extendable() ? cap : lifespanTicks;
        this.inputLifespanTicks = Configs.requireDouble(this.config, "input_lifespan_ms") / MS_PER_TICK;

        this.gearUpSound = SoundEffect.optional(this.config, "visuals.gear_up_sound");
        this.retakeSound = SoundEffect.optional(this.config, "visuals.retake_sound");
        this.topGearSound = SoundEffect.optional(this.config, "visuals.top_gear_sound");
        this.slowSound = SoundEffect.optional(this.config, "visuals.slow_sound");
        this.unslowSound = SoundEffect.optional(this.config, "visuals.unslow_sound");
        this.barColor = TextColor.color(ColorParser.parse(Configs.requireString(this.config, "visuals.bar_color")).asRGB());
    }

    private double positive(String key) {
        double value = Configs.requireDouble(this.config, key);
        if (!Double.isFinite(value) || value <= 0) {
            throw new IllegalStateException(getName() + " " + key + " must be > 0, got " + value);
        }
        return value;
    }

    /** All live orbs owned by this ability, oldest first. */
    List<OrbInstance> activeOrbs() {
        List<OrbInstance> out = new ArrayList<>();
        for (ProjectileInstance p : activeProjectiles) {
            if (p instanceof OrbInstance orb && !orb.expired()) out.add(orb);
        }
        return out;
    }

    /** The newest live orb owned by this ability, or {@code null}. */
    @Nullable OrbInstance activeOrb() {
        List<OrbInstance> orbs = activeOrbs();
        return orbs.isEmpty() ? null : orbs.getLast();
    }

    TextColor barColor() { return barColor; }

    static Combinatorics combinatorics(Hero hero) {
        return hero.requireAbility(Combinatorics.class);
    }

    static FourEyes fourEyes(Hero hero) {
        return hero.requireAbility(FourEyes.class);
    }

    /** Called when an orb's time runs out, or it leaves the practice arena; not for a merge or a lost owner. */
    protected abstract void onOrbExpired(Hero hero, OrbInstance orb);

    /** Per-tick hook on a live orb after movement and before hit resolution (used by Bloo's pull). */
    protected void onOrbPostMove(Hero hero, OrbInstance orb) {}

    /** Applies a single hit to {@code victim}; returns {@code true} if the target accepted the hit. */
    protected boolean applyOrbHit(Hero hero, LivingEntity victim, OrbInstance orb) {
        boolean accepted = hit(hero, victim)
                .damage(calcDamage(hero, victim))
                .knockback(calcKnockback(hero, victim))
                .direction(awayFromSato(hero, victim, orb))
                .execute();
        if (!accepted) return false;
        hitSound.play(victim.getEyeLocation(), hero.getController());
        hitVisual.play(victim.getEyeLocation());
        applyHitStatus(hero, victim);
        return true;
    }

    /**
     * Points away from the orb's center toward the victim, projected onto the plane through the orb
     * perpendicular to {@code caster -> orb} whenever the raw vector would push back toward Sato.
     * Falls back to the orb's heading when Sato is dead or respawning.
     */
    private static Vector awayFromSato(Hero hero, LivingEntity victim, OrbInstance orb) {
        Vector orbCenter = orb.getLocation().toVector();
        Vector forward = orb.lastHeading();
        if (!hero.isRespawning() && !hero.isEliminated()) {
            Vector fromCaster = orbCenter.clone().subtract(hero.getController().getCenter().toVector());
            if (fromCaster.lengthSquared() > 1e-6) forward = fromCaster.normalize();
        }

        Vector away = victim.getBoundingBox().getCenter().subtract(orbCenter);
        if (away.lengthSquared() < 1e-6) return forward;
        away.normalize();

        double dot = away.dot(forward);
        if (dot < 0) {
            // Strip any component pointing back toward the caster; at worst parallel to the plane.
            away.subtract(forward.clone().multiply(dot));
            if (away.lengthSquared() < 1e-6) return forward;
            away.normalize();
        }
        return away;
    }

    @Override
    protected ProjectileInstance createInstance(Hero hero, Location start, ShotParams shot) {
        OrbInstance orb = new OrbInstance(hero, start, getDirection(start), shot);
        combinatorics(hero).steer(orb);
        return orb;
    }

    @Override
    protected void onInstanceEnded(Hero hero, ProjectileInstance instance) {
        OrbInstance orb = (OrbInstance) instance;
        if (orb.ownerLost) return;
        combinatorics(hero).onOrbEnded(orb);
        if (!orb.merged) onOrbExpired(hero, orb);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        for (OrbInstance orb : activeOrbs()) {
            orb.ownerLost = true;
        }
        super.onOwnerLost(hero);
    }

    public class OrbInstance extends ProjectileInstance {
        private final double effectiveRadius = radius;
        private final Vector initialHeading;
        private final Vector lastHeading;
        private final Map<UUID, Integer> victimHitCounts = new HashMap<>();
        private final Map<UUID, Long> victimLastHitMs = new HashMap<>();

        private SatoGear gear = startGear;
        private double endsAtTick = lifespanTicks;
        private boolean guided = true;
        private boolean slowed = false;
        private boolean stalled = false;
        private boolean merged = false;
        private boolean ownerLost = false;

        OrbInstance(Hero hero, Location start, Vector direction, ShotParams shot) {
            super(hero, start, direction, shot);
            Vector norm = direction.lengthSquared() > 1e-12
                    ? direction.clone().normalize()
                    : new Vector(0, 0, 1);
            this.initialHeading = norm.clone();
            this.lastHeading = norm;
            this.velocity.multiply(speedMult());
        }

        public boolean isGuided() { return guided; }
        /** Hanging still with nobody steering it. */
        public boolean isParked() { return stalled && !guided; }
        public int ticksAlive() { return ticksAlive; }
        public Vector lastHeading() { return lastHeading.clone(); }
        SatoGear gear() { return gear; }
        SatoOrbAbility ability() { return SatoOrbAbility.this; }

        private double speedMult() { return gearMults.get(gear) * (slowed ? slowSpeedMult : 1.0); }

        double ticksLeft() { return Math.max(0, endsAtTick - ticksAlive); }
        /** Time left as a fraction of the longest an orb can live. */
        double lifeFraction() { return ticksLeft() / lifespanCapTicks; }

        /** Adds lifespan, never past the cap counted from the moment the orb was fired. Does nothing to an orb that can't be extended. */
        void addLifespan(double ticks) {
            endsAtTick = Math.min(lifespanCapTicks, endsAtTick + ticks);
        }

        /** The lifespan one press of any of its controls adds. */
        void addInputLifespan() {
            addLifespan(inputLifespanTicks);
        }

        void setGuided(boolean guided) { this.guided = guided; }

        void playRetakeSound() {
            retakeSound.play(currentLoc, hero.getController());
        }

        /** One gear up; in the top gear it only says so. */
        void gearUp() {
            SatoGear next = gear.next();
            if (next == gear) {
                topGearSound.play(currentLoc, hero.getController());
                return;
            }
            gear = next;
            gearUpSound.play(currentLoc, hero.getController());
        }

        /** Slows the orb, or puts it back to full speed. It stays that way when he stops steering it. */
        void toggleSlowed() {
            slowed = !slowed;
            (slowed ? slowSound : unslowSound).play(currentLoc, hero.getController());
        }

        /** Stops guiding and scales remaining velocity by {@code speedMult} (0 parks the orb in place). */
        void releaseGuiding(double speedMult) {
            this.guided = false;
            if (speedMult <= 1e-6) {
                this.velocity.zero();
                this.stalled = true;
            } else {
                this.velocity.multiply(speedMult);
                this.stalled = false;
            }
        }

        /** Takes the orb out of the world for a merge, without its colour's cooldown starting. */
        void consumeForMerge() {
            merged = true;
            cleanup();
            activeProjectiles.remove(this);
        }

        private boolean isOwnerAliveForGuiding() {
            if (hero.isRespawning() || hero.isEliminated()) return false;
            Controller c = hero.getController();
            return c != null && c.getEntity() != null && c.getEntity().isValid() && !c.getEntity().isDead();
        }

        @Override
        public boolean tick() {
            if (expired) return true;
            if (++ticksAlive > endsAtTick) {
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
            if (isOwnerAliveForGuiding()) {
                Vector seek = fourEyes(hero).seekStep(hero, currentLoc, lastHeading(), shot.speed() * speedMult());
                if (seek != null) return seek;
            }
            if (!guided || !isOwnerAliveForGuiding()) {
                return stalled ? new Vector() : velocity.clone();
            }

            Location eye = hero.getController().getEyeLocation();
            Vector look = eye.getDirection().normalize();
            Vector rel = currentLoc.toVector().subtract(eye.toVector());

            double mult = speedMult();
            double fwd = shot.speed() * mult;
            double lat = lateralSpeed * mult;

            if (perpendicularGuiding) {
                Vector axis = initialHeading;
                Vector step = axis.clone().multiply(fwd);
                Vector perp = computePerpendicularSteer(eye, look, rel, axis, lat);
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

            Vector step = look.clone().multiply(hero.getController().isSneaking() ? reverseStep(proj, fwd) : fwd);
            if (latDist > 1e-6) {
                step.add(toLine.multiply(Math.min(latDist, lat) / latDist));
            }
            return step;
        }

        /** While he sneaks the orb comes back along his aim and waits {@code reverse_stop_distance} in front of him. */
        private double reverseStep(double ahead, double forwardSpeed) {
            double toStop = reverseStop - ahead;
            return toStop > 0 ? Math.min(forwardSpeed, toStop) : Math.max(-forwardSpeed * reverseSpeedMult, toStop);
        }

        /**
         * Intersects the crosshair ray with the plane through {@code currentLoc} perpendicular to
         * {@code axis}. Falls back to projecting the look direction onto that plane when looking
         * nearly perpendicular or away from {@code axis}.
         */
        private Vector computePerpendicularSteer(Location eye, Vector look, Vector rel, Vector axis, double lat) {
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
            return lookOnPlane.lengthSquared() > 1e-6 ? lookOnPlane.normalize().multiply(lat) : new Vector();
        }

        private void stepMovement(Vector desiredStep) {
            double stepLen = desiredStep.length();
            if (stepLen <= 1e-6) {
                velocity.zero();
                return;
            }

            Vector dir = desiredStep.clone().multiply(1.0 / stepLen);
            if (piercesWalls) {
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
                        AbstractDisplayBuilder.spin(displayEntity, spinRadians);
                    }
                }
            } else {
                // Spherical orb: move smoothly without whipping its orientation to jittery lateral
                // steering vectors; apply smooth spin when configured via spin_deg_per_tick.
                displayEntity.teleport(AbstractDisplayBuilder.canonical(currentLoc));
                if (spinDegPerTick != 0) {
                    spinRadians += (float) Math.toRadians(spinDegPerTick);
                    AbstractDisplayBuilder.spin(displayEntity, spinRadians);
                }
            }

            if (displayEntity == null) {
                // Particle fallback when no ITEM_DISPLAY model is configured.
                projVisual.play(currentLoc, lastHeading, effectiveRadius, hero.getSkin().getId());
            }

            if (trailSpacing > 0 && ++trailTickCounter >= trailSpacing) {
                trailTickCounter = 0;
                trailVisual.play(currentLoc, lastHeading, effectiveRadius, hero.getSkin().getId());
            }
        }

        private void finishOrb() {
            if (displayEntity != null && !displayEntity.isDead()) {
                displayEntity.teleport(AbstractDisplayBuilder.canonical(currentLoc));
                ItemDisplay lastFrame = displayEntity;
                displayEntity = null;
                Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), lastFrame::remove, 2L);
            }
            cleanup();
        }
    }
}
