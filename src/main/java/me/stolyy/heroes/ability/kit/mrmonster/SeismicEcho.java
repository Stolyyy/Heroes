package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.BlockDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Mr. Monster's passive ({@code type: seismicecho}): whenever Rampage or Faultline impacts the
 * ground, a glowing seismic fissure zone lingers at that spot — showing cracked radial fissures
 * and a converging pulse ring that intensifies as the fuse counts down — before erupting in an
 * upward aftershock with flying earth chunks.
 */
public class SeismicEcho extends BaseAbility {
    private static final Material[] CHUNK_MATERIALS = {
            Material.COARSE_DIRT, Material.COBBLESTONE, Material.TUFF, Material.DEEPSLATE
    };
    private static final BlockData DIRT_CRUMBLE = Material.COARSE_DIRT.createBlockData();
    private static final int FISSURE_RAYS = 5;
    private static final int CHUNK_COUNT = 8;

    private final int delayTicks;
    private final double kbAngleDeg;
    private final boolean piercesWalls;
    private final int maxFractures;
    private final int fractureIntervalTicks;

    private final VisualEffect fractureVisual;
    private final SoundEffect eruptSound;
    private final VisualEffect eruptVisual;
    private final SoundEffect hitSound;
    private final VisualEffect hitVisual;

    private final List<Fracture> fractures = new ArrayList<>();
    private final List<BlockDisplay> activeChunks = new ArrayList<>();
    private final List<BukkitTask> chunkTasks = new ArrayList<>();

    public SeismicEcho(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.delayTicks = Configs.requireInt(this.config, "delay_ticks");
        this.kbAngleDeg = Configs.requireDouble(this.config, "kb_angle_deg");
        this.piercesWalls = Configs.requireBoolean(this.config, "pierces_walls");
        this.maxFractures = Configs.requireInt(this.config, "max_fractures");
        this.fractureIntervalTicks = Configs.requireInt(this.config, "visuals.fracture_interval_ticks");
        if (delayTicks <= 0 || maxFractures <= 0 || fractureIntervalTicks <= 0) {
            throw new IllegalStateException("SeismicEcho requires positive delay_ticks, max_fractures, and fracture_interval_ticks");
        }
        this.fractureVisual = VisualEffect.optional(this.config, "visuals.fracture_visual");
        this.eruptSound = SoundEffect.optional(this.config, "visuals.erupt_sound");
        this.eruptVisual = VisualEffect.optional(this.config, "visuals.erupt_visual");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        this.hitVisual = VisualEffect.optional(this.config, "visuals.hit_visual");
    }

    @Override
    public boolean isIndependent() {
        return !fractures.isEmpty();
    }

    /** Plants a delayed ground fracture at {@code location}. */
    public void plantFracture(Hero hero, Location location) {
        if (location == null || location.getWorld() == null) return;
        if (!PracticeManager.isWithinPracticeBounds(hero, location)) return;
        if (fractures.size() >= maxFractures) {
            fractures.remove(0);
        }
        Fracture f = new Fracture(hero, location.clone(), delayTicks);
        fractures.add(f);
        f.renderTelegraph(0.0);
    }

    @Override
    protected void onTick(Hero hero) {
        if (fractures.isEmpty()) return;
        for (Fracture f : new ArrayList<>(fractures)) {
            if (f.tick()) {
                fractures.remove(f);
            }
        }
    }

    @Override
    public void perform(Hero hero) {}

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        fractures.clear();
        clearChunks();
    }

    private void clearChunks() {
        for (BukkitTask task : new ArrayList<>(chunkTasks)) {
            task.cancel();
        }
        chunkTasks.clear();
        for (BlockDisplay d : new ArrayList<>(activeChunks)) {
            if (d.isValid()) d.remove();
        }
        activeChunks.clear();
    }

    private void launchEarthChunks(Location center, double visRadius, @Nullable PracticeArena arena) {
        World world = center.getWorld();
        if (world == null) return;
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        List<BlockDisplay> displays = new ArrayList<>(CHUNK_COUNT);
        List<Vector> velocities = new ArrayList<>(CHUNK_COUNT);
        List<Vector> spins = new ArrayList<>(CHUNK_COUNT);

        for (int i = 0; i < CHUNK_COUNT; i++) {
            double angle = (2.0 * Math.PI * i / CHUNK_COUNT) + rng.nextDouble(-0.25, 0.25);
            double r = rng.nextDouble(0.25, Math.max(0.35, visRadius * 0.75));
            Location at = center.clone().add(Math.cos(angle) * r, 0.15, Math.sin(angle) * r);
            if (arena != null && !arena.contains(at)) continue;

            float scale = (float) rng.nextDouble(0.35, 0.62);
            Material mat = CHUNK_MATERIALS[rng.nextInt(CHUNK_MATERIALS.length)];
            BlockDisplay display = BlockDisplayBuilder.create(at)
                    .block(mat.createBlockData())
                    .scale(scale)
                    .translation(-scale / 2f, -scale / 2f, -scale / 2f)
                    .teleportDuration(1)
                    .interpolationDuration(1)
                    .spawn();
            displays.add(display);
            activeChunks.add(display);

            double outSpeed = rng.nextDouble(0.08, 0.22);
            velocities.add(new Vector(Math.cos(angle) * outSpeed, rng.nextDouble(0.42, 0.68), Math.sin(angle) * outSpeed));
            spins.add(new Vector(rng.nextDouble(-0.4, 0.4), rng.nextDouble(-0.4, 0.4), rng.nextDouble(-0.4, 0.4)));
        }
        if (displays.isEmpty()) return;

        BukkitTask task = new BukkitRunnable() {
            int age;

            @Override
            public void run() {
                if (++age >= 18) {
                    cleanup(displays);
                    cancel();
                    return;
                }
                boolean anyAlive = false;
                for (int i = 0; i < displays.size(); i++) {
                    BlockDisplay d = displays.get(i);
                    if (!d.isValid()) continue;
                    Vector v = velocities.get(i);
                    v.setY(v.getY() - 0.065);
                    Location next = d.getLocation().add(v);
                    if (arena != null && !arena.contains(next)) {
                        d.remove();
                        activeChunks.remove(d);
                        continue;
                    }
                    anyAlive = true;
                    d.teleport(next);
                    Vector sp = spins.get(i);
                    Transformation t = d.getTransformation();
                    Quaternionf rot = new Quaternionf(t.getLeftRotation())
                            .rotateXYZ((float) sp.getX(), (float) sp.getY(), (float) sp.getZ());
                    d.setInterpolationDelay(0);
                    d.setTransformation(new Transformation(t.getTranslation(), rot, t.getScale(), t.getRightRotation()));
                }
                if (!anyAlive) {
                    cleanup(displays);
                    cancel();
                }
            }

            private void cleanup(List<BlockDisplay> list) {
                for (BlockDisplay d : list) {
                    if (d.isValid()) d.remove();
                    activeChunks.remove(d);
                }
                chunkTasks.removeIf(BukkitTask::isCancelled);
            }
        }.runTaskTimer(Heroes.getInstance(), 1L, 1L);
        chunkTasks.add(task);
    }

    private final class Fracture {
        private final Hero hero;
        private final Location center;
        private final double baseAngle;
        private int ticksLeft;
        private int visualTick;

        Fracture(Hero hero, Location center, int delay) {
            this.hero = hero;
            this.center = center;
            this.baseAngle = ThreadLocalRandom.current().nextDouble(0, Math.PI * 2.0);
            this.ticksLeft = delay;
        }

        boolean tick() {
            ticksLeft--;
            if (ticksLeft > 0) {
                if (++visualTick >= fractureIntervalTicks) {
                    visualTick = 0;
                    double progress = 1.0 - (ticksLeft / (double) delayTicks);
                    renderTelegraph(progress);
                }
                return false;
            }
            erupt();
            return true;
        }

        /**
         * Renders the ground fracture telegraph: cracked outer ring, 5 radial glowing fissure rays
         * shifting from amber to molten red-orange, and a converging inner pulse ring so players
         * can read the exact eruption timing.
         */
        void renderTelegraph(double progress) {
            World world = center.getWorld();
            if (world == null) return;
            PracticeArena arena = PracticeManager.practiceArenaOf(hero);
            if (arena != null && !arena.contains(center)) return;
            double visRadius = arena != null ? Math.min(radius, arena.maxRadiusInsideXZ(center)) : radius;

            fractureVisual.play(center, new Vector(0, 1, 0), visRadius, hero.getSkin().getId());

            int r = (int) Math.round(225 + 30 * progress);
            int g = (int) Math.round(145 - 105 * progress);
            int b = (int) Math.round(35 - 25 * progress);
            Particle.DustOptions glow = new Particle.DustOptions(Color.fromRGB(r, g, b), (float) (0.9 + 0.6 * progress));

            // Radial fissure cracks running from center to rim
            for (int ray = 0; ray < FISSURE_RAYS; ray++) {
                double angle = baseAngle + (2.0 * Math.PI * ray / FISSURE_RAYS);
                double cos = Math.cos(angle);
                double sin = Math.sin(angle);
                for (int step = 1; step <= 4; step++) {
                    double d = visRadius * (step / 4.0);
                    Location pt = center.clone().add(cos * d, 0.08, sin * d);
                    if (arena != null && !arena.contains(pt)) continue;
                    world.spawnParticle(Particle.DUST, pt, 1, 0.06, 0.02, 0.06, 0, glow);
                    if (step % 2 == 0) {
                        world.spawnParticle(Particle.BLOCK_CRUMBLE, pt, 1, 0.08, 0.02, 0.08, 0, DIRT_CRUMBLE);
                    }
                }
            }

            // Converging inner warning ring (shrinks smoothly into the center as eruption nears)
            double innerR = Math.max(0.25, visRadius * (1.0 - progress));
            int ringPts = Math.max(10, (int) Math.round(innerR * 6));
            for (int i = 0; i < ringPts; i++) {
                double a = 2.0 * Math.PI * i / ringPts;
                Location pt = center.clone().add(Math.cos(a) * innerR, 0.12, Math.sin(a) * innerR);
                if (arena != null && !arena.contains(pt)) continue;
                world.spawnParticle(Particle.DUST, pt, 1, 0.02, 0.02, 0.02, 0, glow);
            }

            // Rising embers in the final third of the fuse
            if (progress >= 0.65) {
                world.spawnParticle(Particle.FLAME, center.clone().add(0, 0.15, 0), 3,
                        visRadius * 0.35, 0.05, visRadius * 0.35, 0.03);
            }
        }

        private void erupt() {
            PracticeArena arena = PracticeManager.practiceArenaOf(hero);
            if (arena != null && !arena.contains(center)) return;

            World world = center.getWorld();
            double visRadius = arena != null ? Math.min(radius, arena.maxRadiusInsideXZ(center)) : radius;

            eruptSound.play(center, hero.getController());
            eruptVisual.play(center, new Vector(0, 1, 0), visRadius, hero.getSkin().getId());

            if (world != null) {
                Location burst = center.clone().add(0, 0.3, 0);
                world.spawnParticle(Particle.EXPLOSION, burst, 2, visRadius * 0.25, 0.2, visRadius * 0.25, 0);
                world.spawnParticle(Particle.FLAME, burst, 26, visRadius * 0.4, 0.15, visRadius * 0.4, 0.14);
                world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, burst, 10, visRadius * 0.3, 0.2, visRadius * 0.3, 0.06);
                world.spawnParticle(Particle.BLOCK, burst, 32, visRadius * 0.45, 0.25, visRadius * 0.45, 0.15, DIRT_CRUMBLE);
                launchEarthChunks(center, visRadius, arena);
            }

            LivingEntity self = hero.getController() != null ? hero.getController().getEntity() : null;
            if (self == null) return;

            Hitbox.sphere(center, radius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(victim -> arena == null || arena.contains(victim.getLocation()))
                    .checkWalls(!piercesWalls)
                    .onHit(victim -> {
                        hitSound.play(victim.getEyeLocation(), hero.getController());
                        hitVisual.play(victim.getEyeLocation(), new Vector(0, 1, 0), hero.getSkin().getId());
                        Vector out = victim.getLocation().toVector().subtract(center.toVector()).setY(0);
                        if (out.lengthSquared() < 1e-6) {
                            out = new Vector(0, 1, 0);
                        } else {
                            out.normalize();
                        }
                        hit(hero, victim)
                                .damage(calcDamage(hero, victim))
                                .knockback(calcKnockback(hero, victim))
                                .direction(out)
                                .pitch(kbAngleDeg)
                                .execute();
                    })
                    .check();
        }
    }
}
