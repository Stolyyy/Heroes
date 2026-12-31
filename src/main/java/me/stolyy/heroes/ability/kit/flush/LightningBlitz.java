package me.stolyy.heroes.ability.kit.flush;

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
 * Flush's Primary ({@code type: lightningblitz}): fires a lightning bolt that flies
 * {@code bolt_range} blocks (or until a wall), piercing and damaging enemies. After
 * {@code dash_delay}:
 * <ul>
 *   <li><b>Normal cast</b>: Flush dashes {@code dash_past_bolt} blocks past where the bolt stopped (up to
 *       {@code max_dash_distance}), or right to it when a wall stopped the bolt.</li>
 *   <li><b>Sneak + cast</b>: no dash; the bolt flies {@code sneak_extra_range} further.</li>
 * </ul>
 * While {@link AfterimageUlt} is active, each cast records an echo that repeats 0.5s later.
 */
public class LightningBlitz extends Dash {
    private enum Mode { NORMAL, BOLT_ONLY }

    private static final ParticleBuilder CORNER_SPARK = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(1).offset(0.03, 0.03, 0.03).extra(0.01);

    private final double boltSpeed;
    private final double boltRange;
    private final double sneakExtraRange;
    private final double boltDamage;
    private final double boltKnockback;
    private final double boltRadius;
    private final int dashDelayTicks;
    private final double maxDashDistance;
    private final double dashPastBolt;
    private final float boltScale;
    private final ModelRef boltModel;
    private final SoundEffect fireSound;
    private final SoundEffect boltHitSound;
    private final ParticleBuilder boltDust;
    private final double zigzagStep;
    private final double zigzagAmplitude;

    private Mode mode = Mode.NORMAL;
    private Bolt bolt;
    private final List<EchoBlitz> echoBlitzes = new ArrayList<>();
    private Vector boltDir;
    private int delayLeft = -1;
    private Location dashTarget;
    private double castSpeed;

    public LightningBlitz(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.boltSpeed = Configs.requireDouble(this.config, "bolt_speed");
        this.boltRange = Configs.requireDouble(this.config, "bolt_range");
        this.sneakExtraRange = Configs.requireDouble(this.config, "sneak_extra_range");
        this.boltDamage = Configs.requireDouble(this.config, "bolt_damage");
        this.boltKnockback = Configs.requireDouble(this.config, "bolt_knockback");
        this.boltRadius = Configs.requireDouble(this.config, "bolt_radius");
        this.dashDelayTicks = (int) Math.round(Configs.requireDouble(this.config, "dash_delay") * 20);
        this.maxDashDistance = Configs.requireDouble(this.config, "max_dash_distance");
        this.dashPastBolt = Configs.requireDouble(this.config, "dash_past_bolt");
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

    /** Normal cast; sneaking throws an extended bolt without dashing. */
    @Override
    public void perform(Hero hero) {
        Controller controller = hero.getController();
        mode = controller.isSneaking() ? Mode.BOLT_ONLY : Mode.NORMAL;
        double range = mode == Mode.BOLT_ONLY ? boltRange + sneakExtraRange : boltRange;
        Location feet = controller.getLocation();
        Location eye = controller.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        fireBolt(hero, eye, dir, range);

        boolean dashAfter = mode == Mode.NORMAL;
        hero.findAbility(AfterimageUlt.class)
                .filter(AfterimageUlt::isActive)
                .ifPresent(ult -> ult.recordBlitz(hero, feet, eye, dir, range, dashAfter));
    }

    private void fireBolt(Hero hero, Location eye, Vector dir, double range) {
        boltDir = dir.clone();
        Location from = eye.clone().add(boltDir.clone().multiply(0.5));
        double clamped = PracticeManager.clampPracticeRange(hero, from, boltDir, range);
        bolt = new Bolt(hero, from, boltDir, clamped, 1.0);
        fireSound.play(eye, hero.getController());
    }

    /** Fires an independent afterimage echo of Lightning Blitz from a recorded location and aim. */
    void fireEcho(Hero hero, Location feet, Location eye, Vector dir, double range,
                  boolean dashAfter, double damageMult) {
        if (dir.lengthSquared() < 1.0E-9 || eye.getWorld() == null) return;
        Vector normalized = dir.clone().normalize();
        Location from = eye.clone().add(normalized.clone().multiply(0.5));
        double clamped = PracticeManager.clampPracticeRange(hero, from, normalized, range);
        if (clamped <= 0) return;
        fireSound.play(eye);
        echoBlitzes.add(new EchoBlitz(hero, feet.clone(), from, normalized, clamped, dashAfter, damageMult));
    }

    @Override
    protected void onDashTick(Hero hero) {
        if (!echoBlitzes.isEmpty()) {
            for (EchoBlitz echo : new ArrayList<>(echoBlitzes)) {
                if (!echoBlitzes.contains(echo)) continue;
                if (echo.tick(hero)) {
                    echo.cleanup();
                    echoBlitzes.remove(echo);
                }
            }
        }
        if (bolt != null) {
            Bolt active = bolt;
            if (active.tick(hero)) {
                Location stop = active.dashTarget();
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

    private void clearState() {
        if (bolt != null) {
            bolt.remove();
            bolt = null;
        }
        for (EchoBlitz e : new ArrayList<>(echoBlitzes)) e.cleanup();
        echoBlitzes.clear();
        delayLeft = -1;
        dashTarget = null;
        mode = Mode.NORMAL;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        clearState();
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        clearState();
        Afterimage.clearFor(hero);
    }

    private final class EchoBlitz {
        private final Location startFeet;
        private final boolean dashAfter;
        private final double damageMult;
        private Bolt echoBolt;
        private int dashDelay = -1;
        private Location stopAt;

        EchoBlitz(Hero hero, Location startFeet, Location from, Vector dir, double range,
                  boolean dashAfter, double damageMult) {
            this.startFeet = startFeet;
            this.dashAfter = dashAfter;
            this.damageMult = damageMult;
            this.echoBolt = new Bolt(hero, from, dir, range, damageMult);
        }

        boolean tick(Hero hero) {
            if (echoBolt != null) {
                if (echoBolt.tick(hero)) {
                    stopAt = echoBolt.dashTarget();
                    echoBolt.remove();
                    echoBolt = null;
                    if (!dashAfter) return true;
                    dashDelay = dashDelayTicks;
                }
                return false;
            }
            if (dashDelay > 0) {
                dashDelay--;
                return false;
            }
            performEchoDash(hero);
            return true;
        }

        private void performEchoDash(Hero hero) {
            if (stopAt == null || hero.getController() == null || hero.getController().getEntity() == null) return;
            if (!startFeet.getWorld().equals(stopAt.getWorld())) return;
            Location startCenter = startFeet.clone().add(0, 0.9, 0);
            Vector to = stopAt.toVector().subtract(startCenter.toVector());
            double dist = Math.min(to.length(), maxDashDistance);
            if (dist < 0.5) return;
            Vector dir = to.normalize();
            activationSound.play(startFeet);

            LivingEntity self = hero.getController().getEntity();
            for (LivingEntity victim : Hitbox.box(startCenter, dir, radius * 2, radius * 2, dist + radius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .get()) {
                hitSound.play(victim.getEyeLocation(), hero.getController());
                hit(hero, victim)
                        .damage(damage * damageMult)
                        .knockback(knockback * damageMult)
                        .direction(dir)
                        .execute();
            }

            int steps = Math.max(2, (int) Math.ceil(dist / 3.0));
            for (int i = 1; i <= steps; i++) {
                Location pose = startFeet.clone().add(dir.clone().multiply(dist * (i / (double) steps)));
                pose.setDirection(dir);
                Afterimage.spawnAt(hero, pose, 6, i % 2 == 0, 6);
            }
        }

        void cleanup() {
            if (echoBolt != null) {
                echoBolt.remove();
                echoBolt = null;
            }
        }
    }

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
        private final Vector sideAxis;
        private final Vector upAxis;
        private Vector lastCorner;
        private double sinceCorner;
        private int zig = 1;
        private boolean blocked;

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
                hit(hero, victim)
                        .damage(boltDamage * damageMult)
                        .knockback(boltKnockback * damageMult)
                        .direction(dir)
                        .execute();
                boltHitSound.play(victim.getEyeLocation(), controller);
            }

            drawZigzag(move);
            pos.add(dir.clone().multiply(move));
            travelled += move;
            if (display.isValid()) AbstractDisplayBuilder.follow(display, loc(), dir, 0);
            blocked = wall != null || !PracticeManager.isWithinPracticeBounds(hero, loc());
            return blocked || travelled >= range - 1.0E-6;
        }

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

        /** Where the dash after this bolt should end: a bit past where the bolt stopped, unless something stopped it. */
        Location dashTarget() {
            return blocked ? loc() : loc().add(dir.clone().multiply(dashPastBolt));
        }

        void remove() {
            if (display.isValid()) display.remove();
        }
    }
}
