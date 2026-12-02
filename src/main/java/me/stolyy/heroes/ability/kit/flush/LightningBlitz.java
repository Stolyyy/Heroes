package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ModelRef;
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

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Lightning Blitz (PRIMARY). Fires a lightning bolt that flies {@code bolt_range} blocks (or until
 * it hits a wall), piercing and damaging every enemy it passes ({@code bolt_damage}); walls stop
 * it, so it never hits through them. Then, after {@code dash_delay}, one of:
 * <ul>
 *   <li><b>Normal cast</b>: The Flush dashes to where the bolt stopped (at most
 *       {@code max_dash_distance}), hitting everyone he runs through.</li>
 *   <li><b>Sneak + cast</b>: no dash; the bolt flies {@code sneak_extra_range} further.</li>
 *   <li><b>Phase cast</b> ({@link LightningPhase}, Q by default): the dash ignores where the bolt
 *       stopped and goes the full distance along the aim, phasing through walls. If that lands
 *       inside a wall it carries on up to {@code max_phase_extension} to come out the far side,
 *       else stops at the last open spot short of it.</li>
 * </ul>
 */
public class LightningBlitz extends Dash {
    private enum Mode { NORMAL, BOLT_ONLY, PHASE }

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
    private final Particle.DustOptions boltDust;
    private final double zigzagStep;
    private final double zigzagAmplitude;

    private Mode mode = Mode.NORMAL;
    private Bolt bolt;
    private final java.util.List<Bolt> echoBolts = new java.util.ArrayList<>(); // the Speed Remnant's
    private boolean echoHitting;
    private Vector boltDir;
    private int delayLeft = -1;
    private Location dashTarget;
    private double castSpeed;
    private PhaseDash phase;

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
        this.maxPhaseExtension = Configs.requireDouble(this.config, "max_phase_extension");
        this.boltScale = (float) Configs.requireDouble(this.config, "bolt_scale");
        this.boltModel = ModelRef.parse(Configs.requireSection(this.config, "visuals.bolt_model"));
        this.fireSound = SoundEffect.optional(this.config, "visuals.fire_sound");
        this.boltHitSound = SoundEffect.optional(this.config, "visuals.bolt_hit_sound");
        this.phaseSound = SoundEffect.optional(this.config, "visuals.phase_sound");
        this.boltDust = new Particle.DustOptions(
                parseColor(Configs.requireString(this.config, "particle_color")),
                (float) Configs.requireDouble(this.config, "particle_size"));
        this.zigzagStep = Configs.requireDouble(this.config, "zigzag_step");
        this.zigzagAmplitude = Configs.requireDouble(this.config, "zigzag_amplitude");
        if (zigzagStep <= 0) throw new IllegalArgumentException("Lightning Blitz zigzag_step must be > 0");
        this.castSpeed = speed;
    }

    private static Color parseColor(String rgb) {
        String[] parts = rgb.split(",");
        if (parts.length != 3) throw new IllegalArgumentException("Expected R,G,B but got '" + rgb + "'");
        return Color.fromRGB(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()),
                Integer.parseInt(parts[2].trim()));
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

    /** Phase cast (from {@link LightningPhase}): uses this ability's cooldown like a normal cast. */
    void castPhase(Hero hero) {
        mode = Mode.PHASE;
        cooldown.start(activeDurationFor(hero));
        fireBolt(hero, boltRange);
        phaseSound.play(hero.getController().getLocation(), hero.getController());
    }

    private void fireBolt(Hero hero, double range) {
        Controller controller = hero.getController();
        Location eye = controller.getEyeLocation();
        boltDir = eye.getDirection().normalize();
        Location from = eye.clone().add(boltDir.clone().multiply(0.5));
        bolt = new Bolt(hero, from, boltDir, range, 1.0);
        fireSound.play(eye, controller);
        hero.findAbility(SpeedRemnant.class).ifPresent(r -> r.recordBolt(from, boltDir, range)); // his remnant will too
    }

    /** Mid-dash (normal or phase) - the Speed Remnant sweeps the same path when it gets there. */
    boolean isDashing() {
        return currentDash != null || phase != null;
    }

    /** An extra bolt from somewhere else (the Speed Remnant): flies and hits like his, at {@code damageMult}, no dash. */
    void fireEchoBolt(Hero hero, Location from, Vector dir, double range, double damageMult) {
        echoBolts.add(new Bolt(hero, from, dir.clone().normalize(), range, damageMult));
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
                echoBolts.removeIf(b -> {
                    if (!b.tick(hero)) return false;
                    b.remove();
                    return true;
                });
            } finally {
                echoHitting = false;
            }
        }
        if (bolt != null) {
            if (bolt.tick(hero)) {
                dashTarget = bolt.stopLocation();
                bolt.remove();
                bolt = null;
                if (mode == Mode.BOLT_ONLY) mode = Mode.NORMAL; // thrown, no dash
                else delayLeft = dashDelayTicks;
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
        if (phase != null && phase.tick(hero)) phase = null;
    }

    private void startDash(Hero hero) {
        Controller controller = hero.getController();
        if (!dashTarget.getWorld().equals(controller.getLocation().getWorld())) return;
        Vector to = dashTarget.toVector().subtract(controller.getCenter().toVector());
        double dist = Math.min(to.length(), maxDashDistance); // toward the bolt, never further than the cap
        if (dist < 0.5) return;
        ticks = Math.max(1, (int) Math.ceil(dist / speed));
        castSpeed = dist / ticks;
        activationSound.play(controller.getLocation(), controller);
        currentDash = new DashInstance(hero, to.normalize());
    }

    private void startPhaseDash(Hero hero) {
        Controller controller = hero.getController();
        Location start = controller.getLocation();
        Vector from = start.toVector();
        // Horizontal only: phasing is for walls, and a downward aim must never tunnel through the floor.
        Vector flat = boltDir.clone().setY(0);
        if (flat.lengthSquared() < 1.0E-6) {
            double yaw = Math.toRadians(start.getYaw());
            flat = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        }
        Vector to = phaseDestination(start.getWorld(), from, flat.normalize(), Math.min(boltRange, maxDashDistance));
        double dist = to.distance(from);
        if (dist < 0.5) return;
        int steps = Math.max(1, (int) Math.ceil(dist / speed));
        activationSound.play(start, controller);
        phase = new PhaseDash(start.getWorld(), from, to, steps);
    }

    /** Where a phase dash ends: the full distance if open, else just past the wall, else the last open spot before it. */
    private Vector phaseDestination(World world, Vector start, Vector dir, double distance) {
        Vector target = start.clone().add(dir.clone().multiply(distance));
        if (isOpen(world, target)) return target;
        for (double d = distance; d <= distance + maxPhaseExtension; d += 0.25) {
            Vector p = start.clone().add(dir.clone().multiply(d));
            if (isOpen(world, p)) return p;
        }
        for (double d = distance; d > 0; d -= 0.25) {
            Vector p = start.clone().add(dir.clone().multiply(d));
            if (isOpen(world, p)) return p;
        }
        return start.clone();
    }

    /** Room for a player's feet and head. */
    private static boolean isOpen(World world, Vector feet) {
        int x = feet.getBlockX();
        int y = (int) Math.floor(feet.getY());
        int z = feet.getBlockZ();
        return world.getBlockAt(x, y, z).isPassable() && world.getBlockAt(x, y + 1, z).isPassable();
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
        for (Bolt b : echoBolts) b.remove();
        echoBolts.clear();
        delayLeft = -1;
        phase = null;
        mode = Mode.NORMAL;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        clearState();
    }

    @Override
    public void onOwnerLost(Hero hero) {
        clearState();
    }

    // ------------------------------------------------------------------------------------------

    /** Dash that ignores walls: teleports along its path, hitting everyone it passes through. */
    private final class PhaseDash {
        private final World world;
        private final Vector from;
        private final Vector to;
        private final Vector dir;
        private final int steps;
        private final Set<UUID> hit = new HashSet<>();
        private int step;

        PhaseDash(World world, Vector from, Vector to, int steps) {
            this.world = world;
            this.from = from;
            this.to = to;
            this.dir = to.clone().subtract(from).normalize();
            this.steps = steps;
        }

        /** Returns true when finished. */
        boolean tick(Hero hero) {
            Controller controller = hero.getController();
            if (!controller.getLocation().getWorld().equals(world)) return true;
            Location look = controller.getLocation();
            Vector prev = from.clone().add(to.clone().subtract(from).multiply(step / (double) steps));
            step++;
            Vector at = from.clone().add(to.clone().subtract(from).multiply(step / (double) steps));
            controller.teleport(new Location(world, at.getX(), at.getY(), at.getZ(), look.getYaw(), look.getPitch()));

            LivingEntity self = controller.getEntity();
            Location segStart = prev.toLocation(world).add(0, 0.9, 0);
            double segLen = at.distance(prev);
            for (LivingEntity victim : Hitbox.box(segStart, dir, radius * 2, radius * 2 + 0.9, segLen + radius)
                    .exclude(self).excludeTeammates(self).get()) {
                if (!hit.add(victim.getUniqueId())) continue;
                hitSound.play(victim.getEyeLocation(), controller);
                applyInteraction(hero, victim, dir);
            }
            int points = Math.max(1, (int) Math.ceil(segLen / 0.3));
            for (int i = 0; i <= points; i++) {
                Location p = prev.clone().add(at.clone().subtract(prev).multiply(i / (double) points))
                        .toLocation(world).add(0, 1.0, 0);
                world.spawnParticle(Particle.DUST, p, 2, 0.15, 0.4, 0.15, 0, boltDust);
                if (i % 3 == 0) world.spawnParticle(Particle.ELECTRIC_SPARK, p, 1, 0.1, 0.3, 0.1, 0.02);
            }

            if (step >= steps) {
                controller.setVelocity(dir.clone().multiply(castSpeed * exitVelocityFactor));
                controller.setFallDistance(0f);
                return true;
            }
            return false;
        }
    }

    private final class Bolt {
        private final World world;
        private final Vector dir;
        private final double range, damageMult;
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

        /** Returns true once the bolt has stopped (range reached or a wall). */
        boolean tick(Hero hero) {
            double step = Math.min(boltSpeed, range - travelled);
            RayTraceResult wall = world.rayTraceBlocks(loc(), dir, step, FluidCollisionMode.NEVER, true);
            double move = wall != null ? Math.max(0.0, wall.getHitPosition().distance(pos) - 0.6) : step;

            LivingEntity self = hero.getController().getEntity();
            for (LivingEntity victim : Hitbox.box(loc(), dir, boltRadius * 2, boltRadius * 2, move + boltRadius)
                    .exclude(self).excludeTeammates(self).checkWalls(true).get()) {
                if (!hit.add(victim.getUniqueId())) continue;
                hit(hero, victim).damage(boltDamage * damageMult).knockback(boltKnockback).direction(dir).execute();
                boltHitSound.play(victim.getEyeLocation(), hero.getController());
            }

            drawZigzag(move);
            pos.add(dir.clone().multiply(move));
            travelled += move;
            if (display.isValid()) AbstractDisplayBuilder.follow(display, loc(), dir, 0);
            return wall != null || travelled >= range - 1.0E-6;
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
                    if (corner) {
                        world.spawnParticle(Particle.ELECTRIC_SPARK, next.toLocation(world), 1, 0.03, 0.03, 0.03, 0.01);
                    }
                }
            }
        }

        private void drawLine(Vector from, Vector to) {
            Vector delta = to.clone().subtract(from);
            double len = delta.length();
            int points = Math.max(1, (int) Math.ceil(len / 0.12));
            for (int i = 1; i <= points; i++) {
                Vector p = from.clone().add(delta.clone().multiply(i / (double) points));
                world.spawnParticle(Particle.DUST, p.toLocation(world), 1, 0, 0, 0, 0, boltDust);
            }
        }

        Location stopLocation() { return loc(); }

        void remove() {
            if (display.isValid()) display.remove();
        }
    }
}
