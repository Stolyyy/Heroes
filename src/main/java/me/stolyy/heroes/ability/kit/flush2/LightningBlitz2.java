package me.stolyy.heroes.ability.kit.flush2;

import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.ColorParser;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ModelRef;
import me.stolyy.heroes.vfx.effect.ParticleBuilder;
import me.stolyy.heroes.vfx.effect.RideDisplay;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Lightning Blitz (PRIMARY). Fires a lightning bolt that flies {@code bolt_range} blocks (or until
 * it hits a wall), piercing and damaging every enemy it passes ({@code bolt_damage}); walls stop
 * it, so it never hits through them. Then, after {@code dash_delay}, one of:
 * <ul>
 *   <li><b>Normal cast</b>: Flush dashes to where the bolt stopped (at most
 *       {@code max_dash_distance}), hitting everyone he runs through.</li>
 *   <li><b>Sneak + cast</b>: no dash; the bolt flies {@code sneak_extra_range} further.</li>
 *   <li><b>Phase cast</b> ({@link LightningPhase2}, Q by default): the dash ignores where the bolt
 *       stopped and goes the full distance along the aim, phasing through thin walls (never
 *       barriers or the map's outer wall). If that lands inside a wall it carries on up to
 *       {@code max_phase_extension} to come out the far side, else stops at the last clear spot
 *       short of it.</li>
 * </ul>
 */
public class LightningBlitz2 extends Dash {
    private enum Mode { NORMAL, BOLT_ONLY, PHASE }

    private static final double PHASE_PROBE_STEP = 0.25;
    // Vanilla seats a player's feet this far (times their SCALE) below the point a vehicle carries
    // them at; the phase ride is raised by it so Flush's feet stay on the planned path.
    private static final double PLAYER_SEAT_DROP = 0.6;
    private static final ParticleBuilder CORNER_SPARK = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(1).offset(0.03, 0.03, 0.03).extra(0.01);
    private static final ParticleBuilder PHASE_SPARK = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(1).offset(0.1, 0.3, 0.1).extra(0.02);

    private final double boltSpeed;
    private final double boltRange;
    private final double sneakExtraRange;
    private final double boltDamage;
    private final double boltKnockback;
    private final double boltRadius;
    private final int dashDelayTicks;
    private final double maxDashDistance;
    private final double maxPhaseExtension;
    private final float boltScale;
    private final ModelRef boltModel;
    private final SoundEffect fireSound;
    private final SoundEffect boltHitSound;
    private final SoundEffect phaseSound;
    private final ParticleBuilder boltDust;
    private final ParticleBuilder phaseDust;
    private final double zigzagStep;
    private final double zigzagAmplitude;

    private Mode mode = Mode.NORMAL;
    private Bolt bolt;
    private final List<Bolt> echoBolts = new ArrayList<>();
    private boolean echoHitting;
    private Vector boltDir;
    private int delayLeft = -1;
    private Location dashTarget;
    private double castSpeed;
    private PhaseDash phase;
    private int phaseRideTicks;

    public LightningBlitz2(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.boltSpeed = Configs.requireDouble(this.config, "bolt_speed");
        this.boltRange = Configs.requireDouble(this.config, "bolt_range");
        this.sneakExtraRange = Configs.requireDouble(this.config, "sneak_extra_range");
        this.boltDamage = Configs.requireDouble(this.config, "bolt_damage");
        this.boltKnockback = Configs.requireDouble(this.config, "bolt_knockback");
        this.boltRadius = Configs.requireDouble(this.config, "bolt_radius");
        this.dashDelayTicks = (int) Math.round(Configs.requireDouble(this.config, "dash_delay") * 20);
        this.maxDashDistance = Configs.requireDouble(this.config, "max_dash_distance");
        this.maxPhaseExtension = Configs.requireDouble(this.config, "max_phase_extension");
        this.boltScale = (float) Configs.requireDouble(this.config, "bolt_scale");
        this.boltModel = ModelRef.parse(Configs.requireSection(this.config, "visuals.bolt_model"));
        this.fireSound = SoundEffect.optional(this.config, "visuals.fire_sound");
        this.boltHitSound = SoundEffect.optional(this.config, "visuals.bolt_hit_sound");
        this.phaseSound = SoundEffect.optional(this.config, "visuals.phase_sound");
        Color dustColor = ColorParser.parse(Configs.requireString(this.config, "particle_color"));
        float dustSize = (float) Configs.requireDouble(this.config, "particle_size");
        this.boltDust = ParticleBuilder.of(Particle.DUST).color(dustColor, dustSize).count(1);
        this.phaseDust = ParticleBuilder.of(Particle.DUST).color(dustColor, dustSize).count(2).offset(0.15, 0.4, 0.15);
        this.zigzagStep = Configs.requireDouble(this.config, "zigzag_step");
        this.zigzagAmplitude = Configs.requireDouble(this.config, "zigzag_amplitude");
        if (zigzagStep <= 0) throw new IllegalArgumentException("Lightning Blitz zigzag_step must be > 0");
        this.castSpeed = speed;
    }

    private boolean busy() {
        return bolt != null || delayLeft >= 0 || phase != null;
    }

    @Override
    protected boolean canUse(Hero hero) {
        return super.canUse(hero) && !busy();
    }

    /** Normal cast; sneaking makes it a longer, dash-less throw. */
    @Override
    public void perform(Hero hero) {
        Controller controller = hero.getController();
        mode = controller.isSneaking() ? Mode.BOLT_ONLY : Mode.NORMAL;
        fireBolt(hero, mode == Mode.BOLT_ONLY ? boltRange + sneakExtraRange : boltRange);
    }

    /** True when a phase cast could start right now (off cooldown and nothing in flight). */
    boolean readyForPhase(Hero hero) {
        return canUse(hero) && !isWindingUp()
                && cooldown.isReady((int) hero.getEnergy().getCurrentEnergy());
    }

    /**
     * Phase cast (from {@link LightningPhase2}): uses this ability's cooldown like a normal cast. The
     * dash that follows carries Flush on a ride smoothed over {@code rideInterpolationTicks}.
     */
    void castPhase(Hero hero, int rideInterpolationTicks) {
        Controller controller = hero.getController();
        mode = Mode.PHASE;
        phaseRideTicks = rideInterpolationTicks;
        cooldown.start(activeDurationFor(hero));
        fireBolt(hero, boltRange);
        phaseSound.play(controller.getLocation(), controller);
    }

    private void fireBolt(Hero hero, double range) {
        Controller controller = hero.getController();
        Location eye = controller.getEyeLocation();
        boltDir = eye.getDirection().normalize();
        Location from = eye.clone().add(boltDir.clone().multiply(0.5));
        double clamped = PracticeManager.clampPracticeRange(hero, from, boltDir, range);
        bolt = new Bolt(hero, from, boltDir, clamped, 1.0);
        fireSound.play(eye, controller);
    }

    boolean isDashing() {
        return currentDash != null || phase != null;
    }

    /** Fires an echo bolt from {@code from} along {@code dir} at {@code damageMult}, without dashing. */
    void fireEchoBolt(Hero hero, Location from, Vector dir, double range, double damageMult) {
        if (dir.lengthSquared() < 1.0E-9) return;
        Vector normalized = dir.clone().normalize();
        double clamped = PracticeManager.clampPracticeRange(hero, from, normalized, range);
        if (clamped <= 0) return;
        echoBolts.add(new Bolt(hero, from, normalized, clamped, damageMult));
        fireSound.play(from);
    }

    /** True while an echo bolt is landing its hits (so Speed Force isn't spent by them). */
    boolean isEchoHitting() {
        return echoHitting;
    }

    @Override
    protected void onDashTick(Hero hero) {
        if (!echoBolts.isEmpty()) {
            echoHitting = true;
            try {
                for (Bolt b : new ArrayList<>(echoBolts)) {
                    if (!echoBolts.contains(b)) continue;
                    if (b.tick(hero)) {
                        b.remove();
                        echoBolts.remove(b);
                    }
                }
            } finally {
                echoHitting = false;
            }
        }
        if (bolt != null) {
            Bolt active = bolt;
            if (active.tick(hero)) {
                Location stop = active.stopLocation();
                active.remove();
                if (bolt == active) {
                    bolt = null;
                    dashTarget = stop;
                    if (mode == Mode.BOLT_ONLY) mode = Mode.NORMAL;
                    else delayLeft = dashDelayTicks;
                }
            }
            return;
        }
        if (delayLeft >= 0) {
            if (delayLeft > 0) {
                delayLeft--;
                return;
            }
            delayLeft = -1;
            if (mode == Mode.PHASE) startPhaseDash(hero);
            else startDash(hero);
            mode = Mode.NORMAL;
            return;
        }
        if (phase != null) {
            PhaseDash activePhase = phase;
            if (activePhase.tick(hero) && phase == activePhase) {
                phase = null;
            }
        }
    }

    private void startDash(Hero hero) {
        Controller controller = hero.getController();
        Location center = controller.getCenter();
        if (!dashTarget.getWorld().equals(center.getWorld())) return;
        Vector to = dashTarget.toVector().subtract(center.toVector());
        double dist = Math.min(to.length(), maxDashDistance);
        if (dist < 0.5) return;
        int castTicks = Math.max(1, (int) Math.ceil(dist / speed));
        castSpeed = dist / castTicks;
        activationSound.play(controller.getLocation(), controller);
        currentDash = new BlitzDashInstance(hero, to.normalize(), castTicks);
    }

    private void startPhaseDash(Hero hero) {
        Controller controller = hero.getController();
        LivingEntity self = controller.getEntity();
        Location start = controller.getLocation();
        Vector from = start.toVector();
        // Horizontal only: phasing is for walls, and a downward aim must never tunnel through the floor.
        Vector flat = boltDir.clone().setY(0);
        if (flat.lengthSquared() < 1.0E-6) {
            double yaw = Math.toRadians(start.getYaw());
            flat = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        }
        Vector flatDir = flat.normalize();
        double desiredDist = Math.min(boltRange, maxDashDistance);
        Vector to = phaseDestination(hero, start.getWorld(), from, flatDir, desiredDist, self.getWidth(), self.getHeight());
        double dist = to.distance(from);
        if (dist < 0.5) return;
        int steps = Math.max(1, (int) Math.ceil(dist / speed));
        double phaseSpeed = dist / steps;
        activationSound.play(start, controller);
        phase = new PhaseDash(hero, start.getWorld(), from, to, steps, phaseSpeed, phaseRideTicks);
    }

    /**
     * Resolves where a phase dash lands: the full distance if standing-clear, else the first clear
     * spot up to {@code max_phase_extension} further, else the last clear spot short of it. Never
     * crosses {@link Material#BARRIER} blocks or the map's outer wall (outside the inner bounds).
     * Not contained to the practice arena: movement may leave it.
     */
    private Vector phaseDestination(Hero hero, World world, Vector start, Vector dir,
                                    double distance, double width, double height) {
        double maxAllowed = distance + maxPhaseExtension;

        // Stop strictly before any BARRIER block or the map's outer wall along the full path.
        double barrierFree = 0.0;
        for (double d = PHASE_PROBE_STEP; d <= maxAllowed + 1.0E-6; d += PHASE_PROBE_STEP) {
            double clamped = Math.min(d, maxAllowed);
            Vector probe = start.clone().add(dir.clone().multiply(clamped));
            if (GameManager.isOutsideInnerBounds(hero, probe.toLocation(world))
                    || containsBarrier(world, probe, width, height)) {
                break;
            }
            barrierFree = clamped;
            if (clamped >= maxAllowed) break;
        }
        maxAllowed = barrierFree;

        double targetDist = Math.min(distance, maxAllowed);
        Vector target = start.clone().add(dir.clone().multiply(targetDist));
        if (isClearPhaseSpot(hero, world, target, width, height)) return target;

        for (double d = targetDist + PHASE_PROBE_STEP; d <= maxAllowed + 1.0E-6; d += PHASE_PROBE_STEP) {
            double clamped = Math.min(d, maxAllowed);
            Vector p = start.clone().add(dir.clone().multiply(clamped));
            if (isClearPhaseSpot(hero, world, p, width, height)) return p;
            if (clamped >= maxAllowed) break;
        }
        for (double d = targetDist - PHASE_PROBE_STEP; d > 0; d -= PHASE_PROBE_STEP) {
            Vector p = start.clone().add(dir.clone().multiply(d));
            if (isClearPhaseSpot(hero, world, p, width, height)) return p;
        }
        return start.clone();
    }

    private static boolean isClearPhaseSpot(Hero hero, World world, Vector feet, double width, double height) {
        Location loc = feet.toLocation(world);
        return !GameManager.isOutsideInnerBounds(hero, loc)
                && !containsBarrier(world, feet, width, height)
                && WallDetection.isStandingClear(world, loc, width, height);
    }

    private static boolean containsBarrier(World world, Vector feet, double width, double height) {
        double halfW = Math.max(0.05, width * 0.5 - 0.02);
        int minX = (int) Math.floor(feet.getX() - halfW);
        int maxX = (int) Math.floor(feet.getX() + halfW);
        int minY = (int) Math.floor(feet.getY() + 0.02);
        int maxY = (int) Math.floor(feet.getY() + Math.max(0.04, height - 0.02));
        int minZ = (int) Math.floor(feet.getZ() - halfW);
        int maxZ = (int) Math.floor(feet.getZ() + halfW);
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (world.getBlockAt(x, y, z).getType() == Material.BARRIER) return true;
                }
            }
        }
        return false;
    }

    @Override
    protected double dashSpeed() {
        return castSpeed;
    }

    private void clearState(Hero hero) {
        if (bolt != null) {
            bolt.remove();
            bolt = null;
        }
        for (Bolt b : new ArrayList<>(echoBolts)) b.remove();
        echoBolts.clear();
        delayLeft = -1;
        dashTarget = null;
        if (phase != null) {
            phase.abort(hero);
            phase = null;
        }
        mode = Mode.NORMAL;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        clearState(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        clearState(hero);
    }

    // ------------------------------------------------------------------------------------------

    /** Per-cast duration dash instance so {@link Dash#ticks} stays immutable for {@code DashSafety}. */
    private final class BlitzDashInstance extends DashInstance {
        private final int durationTicks;
        private boolean grace;
        private int graceLeft;

        BlitzDashInstance(Hero hero, Vector direction, int durationTicks) {
            super(hero, direction);
            this.durationTicks = durationTicks;
        }

        @Override
        public boolean tick() {
            Location center = hero.getController().getCenter();
            if (center == null) {
                cleanup();
                return true;
            }
            if (grace) {
                checkCollisions(center);
                if (exitVelocityFactor > 0) updateVisuals(center);
                if (--graceLeft <= 0) {
                    cleanup();
                    return true;
                }
                return false;
            }
            if (elapsed >= durationTicks) {
                hero.getController().setVelocity(velocity.clone().multiply(exitVelocityFactor));
                if (hitboxGraceTicks > 0) {
                    checkCollisions(center);
                    grace = true;
                    graceLeft = hitboxGraceTicks;
                    return false;
                }
                cleanup();
                return true;
            }
            hero.getController().setVelocity(velocity);
            checkCollisions(center);
            updateVisuals(center);
            elapsed++;
            return false;
        }
    }

    /**
     * Dash that phases through thin walls: carries Flush along its path on an invisible ride (one
     * step per tick, smoothed by clients), hitting everyone it crosses. Riding rather than a teleport
     * per step keeps the motion continuous and never touches the camera's rotation.
     */
    private final class PhaseDash {
        private final World world;
        private final Vector from;
        private final Vector to;
        private final Vector dir;
        private final int steps;
        private final double exitSpeed;
        private final Set<UUID> hit = new HashSet<>();
        private final double seatLift;
        private final RideDisplay ride;
        private int step;
        private int catchUpLeft;

        PhaseDash(Hero hero, World world, Vector from, Vector to, int steps, double exitSpeed, int rideTicks) {
            this.world = world;
            this.from = from;
            this.to = to;
            this.dir = to.clone().subtract(from).normalize();
            this.steps = steps;
            this.exitSpeed = exitSpeed;
            LivingEntity self = hero.getController().getEntity();
            this.seatLift = PLAYER_SEAT_DROP * Objects.requireNonNull(self.getAttribute(Attribute.SCALE)).getValue();
            ItemDisplay carrier = ItemDisplayBuilder.create(seat(from)).item(ItemStack.empty()).spawn();
            this.ride = RideDisplay.mount(hero, carrier, rideTicks);
            this.catchUpLeft = rideTicks;
        }

        /** Returns true when finished. */
        boolean tick(Hero hero) {
            Controller controller = hero.getController();
            LivingEntity self = controller.getEntity();
            if (!world.equals(self.getWorld())) {
                abort(hero);
                return true;
            }
            if (!ride.isValid() || !ride.carries(self)) {
                // Thrown off early (in a match GameListener refuses the dismount, practice does not):
                // cover the rest of the path at once so the cast still lands clear of any wall.
                while (step < steps) strike(hero, controller, self);
                land(hero, controller);
                return true;
            }
            if (step < steps) {
                ride.moveTo(seat(strike(hero, controller, self)));
            } else {
                catchUpLeft--;
            }
            // Ride on at the end until clients' smoothing reaches it, so getting off does not jump the view.
            if (step < steps || catchUpLeft > 0) return false;
            land(hero, controller);
            return true;
        }

        void abort(Hero hero) {
            ride.dismountAndRemove(hero);
        }

        private Location seat(Vector feet) {
            return feet.toLocation(world).add(0, seatLift, 0);
        }

        private void land(Hero hero, Controller controller) {
            ride.dismountAndRemove(hero);
            Location look = controller.getLocation();
            controller.teleport(new Location(world, to.getX(), to.getY(), to.getZ(), look.getYaw(), look.getPitch()));
            WallDetection.unstick(controller);
            controller.setVelocity(dir.clone().multiply(exitSpeed * exitVelocityFactor));
            controller.setFallDistance(0f);
        }

        /** Advances one step, hitting everyone on that stretch of the path; returns the new feet position. */
        private Vector strike(Hero hero, Controller controller, LivingEntity self) {
            Vector prev = from.clone().add(to.clone().subtract(from).multiply(step / (double) steps));
            step++;
            Vector at = from.clone().add(to.clone().subtract(from).multiply(step / (double) steps));

            Location segStart = prev.toLocation(world).add(0, 0.9, 0);
            double segLen = at.distance(prev);
            for (LivingEntity victim : Hitbox.box(segStart, dir, radius * 2, radius * 2 + 0.9, segLen + radius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .get()) {
                if (!hit.add(victim.getUniqueId())) continue;
                hitSound.play(victim.getEyeLocation(), controller);
                applyInteraction(hero, victim, dir);
            }
            int points = Math.max(1, (int) Math.ceil(segLen / 0.3));
            for (int i = 0; i <= points; i++) {
                Location p = prev.clone().add(at.clone().subtract(prev).multiply(i / (double) points))
                        .toLocation(world).add(0, 1.0, 0);
                phaseDust.spawn(p);
                if (i % 3 == 0) PHASE_SPARK.spawn(p);
            }
            return at;
        }
    }

    private final class Bolt {
        private final World world;
        private final Vector dir;
        private final double range;
        private final double damageMult;
        private Vector pos;
        private double travelled;
        private final ItemDisplay display;
        private final Set<UUID> hit = new HashSet<>();
        // Zig-zag trail: the previous corner, so each tick's jagged path continues from the last.
        private final Vector sideAxis;
        private final Vector upAxis;
        private Vector lastCorner;
        private double sinceCorner;
        private int zig = 1;

        Bolt(Hero hero, Location start, Vector dir, double range, double damageMult) {
            this.world = start.getWorld();
            this.dir = dir.clone();
            this.range = range;
            this.damageMult = damageMult;
            this.pos = start.toVector();
            Vector side = dir.clone().crossProduct(new Vector(0, 1, 0));
            if (side.lengthSquared() < 1.0E-6) side = new Vector(1, 0, 0);
            this.sideAxis = side.normalize();
            this.upAxis = sideAxis.clone().crossProduct(dir).normalize();
            this.lastCorner = pos.clone();
            this.display = ItemDisplayBuilder.create(start)
                    .modelData(boltModel, hero.getSkin().getId())
                    .scale(boltScale)
                    .oriented(dir, 0)
                    .smooth(1, 1)
                    .spawn();
        }

        private Location loc() { return pos.toLocation(world); }

        /** Returns true once the bolt has stopped (range reached, wall, or practice boundary). */
        boolean tick(Hero hero) {
            Controller controller = hero.getController();
            LivingEntity self = controller.getEntity();
            if (!PracticeManager.isWithinPracticeBounds(hero, loc())) return true;

            double step = Math.min(boltSpeed, Math.max(0.0, range - travelled));
            RayTraceResult wall = step > 1.0E-6
                    ? world.rayTraceBlocks(loc(), dir, step, FluidCollisionMode.NEVER, true)
                    : null;
            double move = wall != null ? Math.max(0.0, wall.getHitPosition().distance(pos) - 0.6) : step;

            for (LivingEntity victim : Hitbox.box(loc(), dir, boltRadius * 2, boltRadius * 2, move + boltRadius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .checkWalls(true)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .attackDamage(boltDamage * damageMult)
                    .get()) {
                if (!hit.add(victim.getUniqueId())) continue;
                hit(hero, victim).damage(boltDamage * damageMult).knockback(boltKnockback).direction(dir).execute();
                boltHitSound.play(victim.getEyeLocation(), controller);
            }

            drawZigzag(move);
            pos.add(dir.clone().multiply(move));
            travelled += move;
            if (display.isValid()) AbstractDisplayBuilder.follow(display, loc(), dir, 0);
            return wall != null || travelled >= range - 1.0E-6
                    || !PracticeManager.isWithinPracticeBounds(hero, loc());
        }

        /**
         * Lays the trail for this tick's {@code move} blocks as a jagged line: a corner every
         * {@code zigzag_step} blocks, pushed sideways (alternating) by up to
         * {@code zigzag_amplitude}, joined by straight runs of coloured dust.
         */
        private void drawZigzag(double move) {
            ThreadLocalRandom rng = ThreadLocalRandom.current();
            double covered = 0;
            while (covered < move) {
                double step = Math.min(zigzagStep - sinceCorner, move - covered);
                covered += step;
                sinceCorner += step;
                boolean corner = sinceCorner >= zigzagStep - 1.0E-6;
                Vector onAxis = pos.clone().add(dir.clone().multiply(covered));
                Vector next = onAxis;
                if (corner) {
                    sinceCorner = 0;
                    zig = -zig;
                    double sideOff = zig * zigzagAmplitude * (0.5 + rng.nextDouble() * 0.5);
                    double upOff = (rng.nextDouble() * 2 - 1) * zigzagAmplitude * 0.6;
                    next = onAxis.clone().add(sideAxis.clone().multiply(sideOff)).add(upAxis.clone().multiply(upOff));
                }
                if (corner || covered >= move) {
                    drawLine(lastCorner, next);
                    lastCorner = next;
                    if (corner) CORNER_SPARK.spawn(next.toLocation(world));
                }
            }
        }

        private void drawLine(Vector from, Vector to) {
            Vector delta = to.clone().subtract(from);
            double len = delta.length();
            int points = Math.max(1, (int) Math.ceil(len / 0.12));
            for (int i = 1; i <= points; i++) {
                Vector p = from.clone().add(delta.clone().multiply(i / (double) points));
                boltDust.spawn(p.toLocation(world));
            }
        }

        Location stopLocation() { return loc(); }

        void remove() {
            if (display.isValid()) display.remove();
        }
    }
}
