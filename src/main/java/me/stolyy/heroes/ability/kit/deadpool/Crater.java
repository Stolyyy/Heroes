package me.stolyy.heroes.ability.kit.deadpool;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.game.Game;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.GameState;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.game.map.GameMap;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.effect.BlockDisplayBuilder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A crater torn out of the map (the same rules as Predditor's Self-Destruct craters): a jagged hole of
 * {@code radius}, a scorched rim, flying debris and smoke, then after {@code regen_delay} the hole rebuilds
 * itself over {@code regen_time} - bottom up, outside in, never inside someone. Map boundaries, spawn points
 * ({@code spawn_protection}) and unbreakable blocks are left alone; on the practice range it stays inside the
 * arena, and the lobby is never touched.
 */
final class Crater {
    private static final Material[] SCORCH = {
            Material.BLACKSTONE, Material.BLACKSTONE, Material.BASALT, Material.COAL_BLOCK,
            Material.MAGMA_BLOCK, Material.CRACKED_POLISHED_BLACKSTONE_BRICKS};

    private final double radius, roughness, rimWidth, scorchChance, spawnProtection;
    private final int maxBlocks, debrisCount, burnTicks, regenDelayTicks, regenTicks;

    Crater(ConfigurationSection c) {
        this.radius = Configs.requireDouble(c, "radius");
        this.maxBlocks = Configs.requireInt(c, "max_blocks");
        this.debrisCount = Configs.requireInt(c, "debris_count");
        this.roughness = Configs.requireDouble(c, "roughness");
        this.rimWidth = Configs.requireDouble(c, "rim_width");
        this.scorchChance = Configs.requireDouble(c, "scorch_chance");
        this.spawnProtection = Configs.requireDouble(c, "spawn_protection");
        this.burnTicks = (int) Math.round(Configs.requireDouble(c, "burn_time") * 20);
        this.regenDelayTicks = (int) Math.round(Configs.requireDouble(c, "regen_delay") * 20);
        this.regenTicks = (int) Math.round(Configs.requireDouble(c, "regen_time") * 20);
    }

    void carve(LivingEntity self, Location c0) {
        World world = c0.getWorld();
        Game game = GameManager.getEntityGame(self);
        @Nullable BoundingBox bounds = null;
        @Nullable PracticeArena arena = null;
        List<Location> spawns = List.of();
        if (game != null) {
            if (game.gameState() != GameState.IN_PROGRESS) return;
            GameMap map = game.settings().map();
            bounds = map.boundaries();
            spawns = map.spawnLocations();
        } else if (self instanceof Player p && PracticeManager.isPracticing(p)) {
            arena = PracticeManager.arenaOf(p);
        } else {
            return; // the lobby is never blown up
        }

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        long seed = rng.nextLong();
        Vector c = c0.toVector();
        int reach = (int) Math.ceil(radius + roughness + rimWidth);
        List<BlockState> originals = new ArrayList<>();
        List<Debris> debris = new ArrayList<>();
        List<Location> rim = new ArrayList<>();
        int changed = 0;

        int cx = c.getBlockX(), cy = c.getBlockY(), cz = c.getBlockZ();
        outer:
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dy = -reach; dy <= reach; dy++) {
                for (int dz = -reach; dz <= reach; dz++) {
                    if (changed >= maxBlocks) break outer;
                    Block block = world.getBlockAt(cx + dx, cy + dy, cz + dz);
                    Material type = block.getType();
                    if (type.isAir() || unbreakable(type)) continue;
                    Location mid = block.getLocation().add(0.5, 0.5, 0.5);
                    if (bounds != null && !bounds.contains(mid.toVector())) continue;
                    if (arena != null && !arena.contains(mid)) continue;
                    if (nearSpawn(mid, spawns)) continue;

                    double d = mid.toVector().distance(c);
                    double edge = radius + roughness * noise(block.getX(), block.getY(), block.getZ(), seed);
                    if (d <= edge) {
                        originals.add(block.getState());
                        if (!invisible(type)) debris.add(new Debris(block.getBlockData(), mid));
                        block.setType(Material.AIR, false);
                        changed++;
                    } else if (d <= edge + rimWidth && type.isSolid() && !invisible(type) && rng.nextDouble() < scorchChance) {
                        originals.add(block.getState());
                        block.setType(SCORCH[rng.nextInt(SCORCH.length)], false);
                        rim.add(mid);
                        changed++;
                    }
                }
            }
        }

        Collections.shuffle(debris);
        launchDebris(world, c, debris.subList(0, Math.min(debrisCount, debris.size())));
        burn(world, c, rim);
        regenerate(world, c, originals);
    }

    private static boolean unbreakable(Material type) {
        return type == Material.BEDROCK || type == Material.STRUCTURE_VOID || type == Material.COMMAND_BLOCK
                || type == Material.END_PORTAL_FRAME || type == Material.END_PORTAL;
    }

    /** Map barriers and light blocks: blown away with the rest (and rebuilt), but they throw no debris. */
    private static boolean invisible(Material type) {
        return type == Material.BARRIER || type == Material.LIGHT;
    }

    private boolean nearSpawn(Location mid, List<Location> spawns) {
        for (Location s : spawns) {
            if (s.getWorld() != null && s.getWorld().equals(mid.getWorld()) && s.distance(mid) <= spawnProtection) return true;
        }
        return false;
    }

    private void regenerate(World world, Vector center, List<BlockState> originals) {
        if (originals.isEmpty()) return;
        originals.sort(Comparator.<BlockState>comparingInt(BlockState::getY)
                .thenComparing(s -> -s.getLocation().toVector().distanceSquared(center)));
        Deque<BlockState> queue = new ArrayDeque<>(originals);
        int perTick = Math.max(1, (int) Math.ceil(originals.size() / (double) Math.max(1, regenTicks)));
        new BukkitRunnable() {
            int waited;

            @Override
            public void run() {
                if (Bukkit.getWorld(world.getUID()) == null) {
                    cancel(); // the match ended and its world is gone
                    return;
                }
                int placed = 0;
                int tries = queue.size();
                while (placed < perTick && tries-- > 0 && !queue.isEmpty()) {
                    BlockState state = queue.poll();
                    boolean occupied = false;
                    for (Entity e : world.getNearbyEntities(BoundingBox.of(state.getBlock()))) {
                        if (e instanceof LivingEntity) {
                            occupied = true;
                            break;
                        }
                    }
                    if (occupied) {
                        if (waited < 400) queue.addLast(state); // someone's standing there - try again later
                        continue;
                    }
                    state.update(true, false);
                    placed++;
                    if (!invisible(state.getType())) {
                        Location at = state.getLocation().add(0.5, 0.5, 0.5);
                        world.spawnParticle(Particle.BLOCK, at, 4, 0.25, 0.25, 0.25, state.getBlockData());
                        if (placed == 1 && waited % 4 == 0) {
                            world.playSound(at, state.getBlockData().getSoundGroup().getPlaceSound(), 0.5f, 0.9f);
                        }
                    }
                }
                waited++;
                if (queue.isEmpty()) cancel();
            }
        }.runTaskTimer(Heroes.getInstance(), Math.max(1, regenDelayTicks), 1L);
    }

    /** Rough value noise in [-1, 1]: coarse lumps plus fine grain, so the edge is jagged. */
    private static double noise(int x, int y, int z, long seed) {
        return 0.6 * hash(x >> 1, y >> 1, z >> 1, seed) + 0.4 * hash(x, y, z, seed ^ 0x5DEECE66DL);
    }

    private static double hash(int x, int y, int z, long seed) {
        long h = seed ^ (x * 73856093L) ^ (y * 19349663L) ^ (z * 83492791L);
        h = (h ^ (h >>> 33)) * 0xff51afd7ed558ccdL;
        h = (h ^ (h >>> 33)) * 0xc4ceb9fe1a85ec53L;
        h ^= h >>> 33;
        return ((h >>> 11) / (double) (1L << 53)) * 2 - 1;
    }

    private record Debris(BlockData data, Location at) {}

    private static void launchDebris(World world, Vector center, List<Debris> pieces) {
        if (pieces.isEmpty()) return;
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        List<BlockDisplay> displays = new ArrayList<>();
        List<Vector> velocities = new ArrayList<>();
        List<Vector> spins = new ArrayList<>();
        for (Debris p : pieces) {
            float s = (float) (0.45 + rng.nextDouble() * 0.4);
            displays.add(BlockDisplayBuilder.create(p.at())
                    .block(p.data())
                    .scale(s)
                    .translation(-s / 2, -s / 2, -s / 2)
                    .teleportDuration(1)
                    .interpolationDuration(1)
                    .spawn());
            Vector out = p.at().toVector().subtract(center).setY(0);
            if (out.lengthSquared() < 1.0E-6) out = new Vector(rng.nextDouble() - 0.5, 0, rng.nextDouble() - 0.5);
            out.normalize().multiply(0.3 + rng.nextDouble() * 0.5);
            velocities.add(out.setY(0.45 + rng.nextDouble() * 0.55));
            spins.add(new Vector(rng.nextDouble() - 0.5, rng.nextDouble() - 0.5, rng.nextDouble() - 0.5).multiply(0.6));
        }
        new BukkitRunnable() {
            int age;

            @Override
            public void run() {
                age++;
                for (int i = 0; i < displays.size(); i++) {
                    BlockDisplay d = displays.get(i);
                    if (!d.isValid()) continue;
                    Vector v = velocities.get(i);
                    v.setY(v.getY() - 0.06);
                    d.teleport(d.getLocation().add(v));
                    Vector sp = spins.get(i);
                    Transformation t = d.getTransformation();
                    Quaternionf rot = new Quaternionf(t.getLeftRotation()).rotateXYZ((float) sp.getX(), (float) sp.getY(), (float) sp.getZ());
                    d.setInterpolationDelay(0);
                    d.setTransformation(new Transformation(t.getTranslation(), rot, t.getScale(), t.getRightRotation()));
                    if (age % 4 == 0) world.spawnParticle(Particle.SMOKE, d.getLocation(), 1, 0.05, 0.05, 0.05, 0.01);
                }
                if (age >= 36) {
                    for (BlockDisplay d : displays) if (d.isValid()) d.remove();
                    cancel();
                }
            }
        }.runTaskTimer(Heroes.getInstance(), 1L, 1L);
    }

    private void burn(World world, Vector center, List<Location> rim) {
        if (burnTicks <= 0) return;
        Location c = center.toLocation(world);
        double spread = Math.max(0.8, radius * 0.2);
        int flames = (int) Math.max(4, Math.round(radius * 1.2));
        new BukkitRunnable() {
            int age;

            @Override
            public void run() {
                age += 2;
                world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, c.clone().add(0, 0.5, 0), 3, spread, 0.2, spread, 0.04);
                if (!rim.isEmpty()) {
                    ThreadLocalRandom rng = ThreadLocalRandom.current();
                    for (int i = 0; i < flames; i++) {
                        Location p = rim.get(rng.nextInt(rim.size())).clone().add(0, 0.6, 0);
                        world.spawnParticle(Particle.FLAME, p, 2, 0.25, 0.1, 0.25, 0.01);
                        if (rng.nextInt(4) == 0) world.spawnParticle(Particle.LARGE_SMOKE, p, 1, 0.2, 0.1, 0.2, 0.02);
                    }
                }
                if (age >= burnTicks) cancel();
            }
        }.runTaskTimer(Heroes.getInstance(), 2L, 2L);
    }
}
