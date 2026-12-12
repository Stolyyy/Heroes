package me.stolyy.heroes.ability.kit.flush2;

import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.ColorParser;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ModelRef;
import me.stolyy.heroes.vfx.effect.ParticleBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Flush 2's Lightning Blitz (PRIMARY). Fires a lightning bolt that flies {@code bolt_range} blocks
 * (or until it hits a wall), piercing and damaging every enemy it passes ({@code bolt_damage});
 * walls stop it, so it never hits through them. After {@code dash_delay}:
 * <ul>
 *   <li><b>Normal cast</b>: Flush dashes to where the bolt stopped (at most
 *       {@code max_dash_distance}), hitting everyone he runs through.</li>
 *   <li><b>Bolt-only throw</b> ({@link LightningThrow2}, Q by default): no dash; the bolt flies
 *       {@code throw_extra_range} further.</li>
 * </ul>
 */
public class LightningBlitz2 extends Dash {
    private enum Mode { NORMAL, BOLT_ONLY }

    private static final ParticleBuilder CORNER_SPARK = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(1).offset(0.03, 0.03, 0.03).extra(0.01);

    private final double boltSpeed;
    private final double boltRange;
    private final double throwExtraRange;
    private final double boltDamage;
    private final double boltKnockback;
    private final double boltRadius;
    private final int dashDelayTicks;
    private final double maxDashDistance;
    private final float boltScale;
    private final ModelRef boltModel;
    private final SoundEffect fireSound;
    private final SoundEffect boltHitSound;
    private final ParticleBuilder boltDust;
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

    public LightningBlitz2(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.boltSpeed = Configs.requireDouble(this.config, "bolt_speed");
        this.boltRange = Configs.requireDouble(this.config, "bolt_range");
        this.throwExtraRange = Configs.requireDouble(this.config, "throw_extra_range");
        this.boltDamage = Configs.requireDouble(this.config, "bolt_damage");
        this.boltKnockback = Configs.requireDouble(this.config, "bolt_knockback");
        this.boltRadius = Configs.requireDouble(this.config, "bolt_radius");
        this.dashDelayTicks = (int) Math.round(Configs.requireDouble(this.config, "dash_delay") * 20);
        this.maxDashDistance = Configs.requireDouble(this.config, "max_dash_distance");
        this.boltScale = (float) Configs.requireDouble(this.config, "bolt_scale");
        this.boltModel = ModelRef.parse(Configs.requireSection(this.config, "visuals.bolt_model"));
        this.fireSound = SoundEffect.optional(this.config, "visuals.fire_sound");
        this.boltHitSound = SoundEffect.optional(this.config, "visuals.bolt_hit_sound");
        Color dustColor = ColorParser.parse(Configs.requireString(this.config, "particle_color"));
        float dustSize = (float) Configs.requireDouble(this.config, "particle_size");
        this.boltDust = ParticleBuilder.of(Particle.DUST).color(dustColor, dustSize).count(1);
        this.zigzagStep = Configs.requireDouble(this.config, "zigzag_step");
        this.zigzagAmplitude = Configs.requireDouble(this.config, "zigzag_amplitude");
        if (zigzagStep <= 0) throw new IllegalArgumentException("Lightning Blitz zigzag_step must be > 0");
        this.castSpeed = speed;
    }

    private boolean busy() {
        return bolt != null || delayLeft >= 0;
    }

    @Override
    protected boolean canUse(Hero hero) {
        return super.canUse(hero) && !busy();
    }

    /** Normal cast: throws the bolt and dashes to where it stops. */
    @Override
    public void perform(Hero hero) {
        mode = Mode.NORMAL;
        fireBolt(hero, boltRange);
    }

    /** True when a dashless Q throw could start right now (off cooldown and nothing in flight). */
    boolean readyForBoltThrow(Hero hero) {
        return canUse(hero) && !isWindingUp()
                && cooldown.isReady((int) hero.getEnergy().getCurrentEnergy());
    }

    /** Dashless throw (from {@link LightningThrow2}, Q): uses this ability's cooldown and throws further. */
    void castBoltThrow(Hero hero) {
        mode = Mode.BOLT_ONLY;
        cooldown.start(activeDurationFor(hero));
        fireBolt(hero, boltRange + throwExtraRange);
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
        return currentDash != null;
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
            startDash(hero);
            mode = Mode.NORMAL;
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
