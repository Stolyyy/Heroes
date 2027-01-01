package me.stolyy.heroes.ability.kit.redpool;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.game.Game;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.GameState;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.game.map.GameMap;
import me.stolyy.heroes.hero.Hero;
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
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Temporary terrain crater carved by {@link NotDeadYet} in cloned match worlds: jagged hole,
 * scorched rim, flying debris, burn particles, and bottom-up regeneration after {@code regen_delay}.
 *
 * <p>In persistent practice arenas ({@link PracticeManager#practiceArenaOf(Hero)}), performs zero
 * block edits and emits visual debris and burn particles only so the lobby world is never mutated.
 * Overlapping craters share a global original-block table so the true pre-crater {@link BlockState}
 * (type, block data and tile data such as head textures, sign text, banner patterns and container
 * contents) is preserved, and {@link #restoreAll()} restores all tracked blocks on plugin shutdown.
 */
public final class Crater {
    private static final Material[] SCORCH = {
            Material.BLACKSTONE, Material.BLACKSTONE, Material.BASALT, Material.COAL_BLOCK,
            Material.MAGMA_BLOCK, Material.CRACKED_POLISHED_BLACKSTONE_BRICKS
    };

    private static final Map<BlockKey, TrackedBlock> ACTIVE_ORIGINALS = new HashMap<>();
    private static final Set<BukkitTask> ACTIVE_TASKS = new HashSet<>();
    private static final Set<BlockDisplay> ACTIVE_DEBRIS = new HashSet<>();

    private final double radius;
    private final double roughness;
    private final double rimWidth;
    private final double scorchChance;
    private final double spawnProtection;
    private final int maxBlocks;
    private final int debrisCount;
    private final int burnTicks;
    private final int regenDelayTicks;
    private final int regenTicks;

    public Crater(ConfigurationSection c) {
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

    /** Restores every modified crater block in still-loaded worlds and cancels all crater tasks. */
    public static void restoreAll() {
        for (BukkitTask task : new ArrayList<>(ACTIVE_TASKS)) {
            task.cancel();
        }
        ACTIVE_TASKS.clear();

        for (BlockDisplay display : new ArrayList<>(ACTIVE_DEBRIS)) {
            if (display.isValid()) display.remove();
        }
        ACTIVE_DEBRIS.clear();

        for (Map.Entry<BlockKey, TrackedBlock> entry : ACTIVE_ORIGINALS.entrySet()) {
            BlockKey key = entry.getKey();
            if (Bukkit.getWorld(key.worldId()) != null) {
                entry.getValue().original.update(true, false);
            }
        }
        ACTIVE_ORIGINALS.clear();
    }

    void carve(Hero hero, LivingEntity self, Location centerLoc) {
        World world = centerLoc.getWorld();
        if (world == null) return;

        PracticeArena practiceArena = PracticeManager.practiceArenaOf(hero);
        if (practiceArena != null) {
            carveVisualOnly(world, practiceArena, centerLoc.toVector());
            return;
        }

        Game game = GameManager.getEntityGame(self);
        if (game == null || game.gameState() != GameState.IN_PROGRESS) {
            return;
        }

        GameMap map = game.settings().map();
        BoundingBox bounds = map.boundaries();
        List<Location> spawns = map.spawnLocations();

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        long seed = rng.nextLong();
        UUID worldId = world.getUID();
        Vector center = centerLoc.toVector();
        int reach = (int) Math.ceil(radius + roughness + rimWidth);

        List<BlockKey> claimed = new ArrayList<>();
        List<Debris> debris = new ArrayList<>();
        List<Location> rim = new ArrayList<>();
        int changed = 0;

        int cx = center.getBlockX();
        int cy = center.getBlockY();
        int cz = center.getBlockZ();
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
                    if (nearSpawn(mid, spawns)) continue;

                    double dist = mid.toVector().distance(center);
                    double edge = radius + roughness * noise(block.getX(), block.getY(), block.getZ(), seed);
                    if (dist <= edge) {
                        BlockKey key = new BlockKey(worldId, block.getX(), block.getY(), block.getZ());
                        TrackedBlock tracked = claimBlock(key, block);
                        claimed.add(key);
                        debris.add(new Debris(tracked.original.getBlockData(), mid));
                        block.setType(Material.AIR, false);
                        changed++;
                    } else if (dist <= edge + rimWidth && type.isSolid() && rng.nextDouble() < scorchChance) {
                        BlockKey key = new BlockKey(worldId, block.getX(), block.getY(), block.getZ());
                        claimBlock(key, block);
                        claimed.add(key);
                        block.setType(SCORCH[rng.nextInt(SCORCH.length)], false);
                        rim.add(mid);
                        changed++;
                    }
                }
            }
        }

        Collections.shuffle(debris);
        launchDebris(worldId, center, debris.subList(0, Math.min(debrisCount, debris.size())), null);
        burn(worldId, center, rim, null);
        regenerate(worldId, center, claimed);
    }

    /**
     * Scorch-only blast (used by Tinmanator's Kebabercycle): replaces full solid blocks in range
     * with the {@link #SCORCH} palette without carving any blocks to air, then restores them after
     * {@code regen_delay}. Practice arenas perform zero block edits (visual debris & flames only).
     */
    public void scorchFullBlocks(Hero hero, LivingEntity self, Location centerLoc) {
        World world = centerLoc.getWorld();
        if (world == null) return;

        PracticeArena practiceArena = PracticeManager.practiceArenaOf(hero);
        if (practiceArena != null) {
            carveVisualOnly(world, practiceArena, centerLoc.toVector());
            return;
        }

        Game game = GameManager.getEntityGame(self);
        if (game == null || game.gameState() != GameState.IN_PROGRESS) {
            return;
        }

        GameMap map = game.settings().map();
        BoundingBox bounds = map.boundaries();
        List<Location> spawns = map.spawnLocations();

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        long seed = rng.nextLong();
        UUID worldId = world.getUID();
        Vector center = centerLoc.toVector();
        int reach = (int) Math.ceil(radius + roughness + rimWidth);

        List<BlockKey> claimed = new ArrayList<>();
        List<Debris> debris = new ArrayList<>();
        List<Location> rim = new ArrayList<>();
        int changed = 0;

        int cx = center.getBlockX();
        int cy = center.getBlockY();
        int cz = center.getBlockZ();
        outer:
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dy = -reach; dy <= reach; dy++) {
                for (int dz = -reach; dz <= reach; dz++) {
                    if (changed >= maxBlocks) break outer;
                    Block block = world.getBlockAt(cx + dx, cy + dy, cz + dz);
                    Material type = block.getType();
                    if (type.isAir() || unbreakable(type) || !type.isSolid() || !type.isOccluding() || block.isPassable()) {
                        continue;
                    }
                    Location mid = block.getLocation().add(0.5, 0.5, 0.5);
                    if (bounds != null && !bounds.contains(mid.toVector())) continue;
                    if (nearSpawn(mid, spawns)) continue;

                    double dist = mid.toVector().distance(center);
                    double edge = radius + roughness * noise(block.getX(), block.getY(), block.getZ(), seed);
                    if (dist <= edge || (dist <= edge + rimWidth && rng.nextDouble() < scorchChance)) {
                        BlockKey key = new BlockKey(worldId, block.getX(), block.getY(), block.getZ());
                        TrackedBlock tracked = claimBlock(key, block);
                        claimed.add(key);
                        if (dist <= edge) {
                            debris.add(new Debris(tracked.original.getBlockData(), mid));
                        }
                        block.setType(SCORCH[rng.nextInt(SCORCH.length)], false);
                        rim.add(mid);
                        changed++;
                    }
                }
            }
        }

        Collections.shuffle(debris);
        launchDebris(worldId, center, debris.subList(0, Math.min(debrisCount, debris.size())), null);
        burn(worldId, center, rim, null);
        regenerate(worldId, center, claimed);
    }

    /** Practice-arena mode: zero block mutations, only flying debris displays and scorched rim VFX. */
    private void carveVisualOnly(World world, PracticeArena arena, Vector center) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        long seed = rng.nextLong();
        int reach = (int) Math.ceil(radius + roughness + rimWidth);
        List<Debris> debris = new ArrayList<>();
        List<Location> rim = new ArrayList<>();

        int cx = center.getBlockX();
        int cy = center.getBlockY();
        int cz = center.getBlockZ();
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dy = -reach; dy <= reach; dy++) {
                for (int dz = -reach; dz <= reach; dz++) {
                    Block block = world.getBlockAt(cx + dx, cy + dy, cz + dz);
                    Material type = block.getType();
                    if (type.isAir() || unbreakable(type) || !type.isSolid()) continue;
                    Location mid = block.getLocation().add(0.5, 0.5, 0.5);
                    if (!arena.contains(mid)) continue;

                    double dist = mid.toVector().distance(center);
                    double edge = radius + roughness * noise(block.getX(), block.getY(), block.getZ(), seed);
                    if (dist <= edge) {
                        debris.add(new Debris(block.getBlockData().clone(), mid));
                    } else if (dist <= edge + rimWidth && rng.nextDouble() < scorchChance) {
                        rim.add(mid);
                    }
                }
            }
        }

        Collections.shuffle(debris);
        launchDebris(world.getUID(), center, debris.subList(0, Math.min(debrisCount, debris.size())), arena);
        burn(world.getUID(), center, rim, arena);
    }

    /** True while {@code block} is part of a crater or scorch, so what it is now is only there for the look. */
    public static boolean isCraterBlock(Block block) {
        return ACTIVE_ORIGINALS.containsKey(
                new BlockKey(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ()));
    }

    private static TrackedBlock claimBlock(BlockKey key, Block block) {
        TrackedBlock tracked = ACTIVE_ORIGINALS.computeIfAbsent(key, k -> new TrackedBlock(block.getState()));
        tracked.activeClaims++;
        return tracked;
    }

    private static boolean unbreakable(Material type) {
        return type == Material.BEDROCK
                || type == Material.STRUCTURE_VOID
                || type == Material.COMMAND_BLOCK
                || type == Material.CHAIN_COMMAND_BLOCK
                || type == Material.REPEATING_COMMAND_BLOCK
                || type == Material.END_PORTAL_FRAME
                || type == Material.END_PORTAL
                || type == Material.BARRIER
                || type == Material.LIGHT;
    }

    private boolean nearSpawn(Location mid, List<Location> spawns) {
        for (Location s : spawns) {
            if (s.getWorld() != null && s.getWorld().equals(mid.getWorld()) && s.distance(mid) <= spawnProtection) {
                return true;
            }
        }
        return false;
    }

    private void regenerate(UUID worldId, Vector center, List<BlockKey> claimed) {
        if (claimed.isEmpty()) return;
        claimed.sort(Comparator.<BlockKey>comparingInt(BlockKey::y)
                .thenComparingDouble(k -> {
                    double dx = (k.x() + 0.5) - center.getX();
                    double dy = (k.y() + 0.5) - center.getY();
                    double dz = (k.z() + 0.5) - center.getZ();
                    return -(dx * dx + dy * dy + dz * dz);
                }));
        Deque<BlockKey> queue = new ArrayDeque<>(claimed);
        int perTick = Math.max(1, (int) Math.ceil(claimed.size() / (double) Math.max(1, regenTicks)));

        BukkitTask task = new BukkitRunnable() {
            int waited;

            @Override
            public void run() {
                World world = Bukkit.getWorld(worldId);
                if (world == null) {
                    releaseUnloadedWorld(queue);
                    cancel();
                    return;
                }
                int placed = 0;
                int tries = queue.size();
                while (placed < perTick && tries-- > 0 && !queue.isEmpty()) {
                    BlockKey key = queue.poll();
                    TrackedBlock tracked = ACTIVE_ORIGINALS.get(key);
                    if (tracked == null) continue;

                    // Another newer overlapping crater still owns this block — defer restoration to it.
                    if (tracked.activeClaims > 1) {
                        tracked.activeClaims--;
                        continue;
                    }

                    Block block = world.getBlockAt(key.x(), key.y(), key.z());
                    if (block.getType().isAir() && isOccupied(world, block)) {
                        queue.addLast(key);
                        continue;
                    }

                    ACTIVE_ORIGINALS.remove(key);
                    tracked.original.update(true, false);
                    placed++;

                    BlockData data = tracked.original.getBlockData();
                    Location at = block.getLocation().add(0.5, 0.5, 0.5);
                    world.spawnParticle(Particle.BLOCK, at, 4, 0.25, 0.25, 0.25, data);
                    if (placed == 1 && waited % 4 == 0) {
                        world.playSound(at, data.getSoundGroup().getPlaceSound(), 0.5f, 0.9f);
                    }
                }
                waited++;
                if (queue.isEmpty()) {
                    cancel();
                }
            }
        }.runTaskTimer(Heroes.getInstance(), Math.max(1, regenDelayTicks), 1L);
        ACTIVE_TASKS.add(task);
        pruneTasks();
    }

    private static void pruneTasks() {
        ACTIVE_TASKS.removeIf(BukkitTask::isCancelled);
    }

    private static void releaseUnloadedWorld(Deque<BlockKey> queue) {
        while (!queue.isEmpty()) {
            BlockKey key = queue.poll();
            TrackedBlock tracked = ACTIVE_ORIGINALS.get(key);
            if (tracked != null) {
                tracked.activeClaims--;
                if (tracked.activeClaims <= 0) {
                    ACTIVE_ORIGINALS.remove(key);
                }
            }
        }
    }

    private static boolean isOccupied(World world, Block block) {
        for (Entity entity : world.getNearbyEntities(BoundingBox.of(block))) {
            if (entity instanceof LivingEntity) {
                return true;
            }
        }
        return false;
    }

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

    private record BlockKey(UUID worldId, int x, int y, int z) {}

    private static final class TrackedBlock {
        final BlockState original;
        int activeClaims;

        TrackedBlock(BlockState original) {
            this.original = original;
        }
    }

    private record Debris(BlockData data, Location at) {}

    private static void launchDebris(UUID worldId, Vector center, List<Debris> pieces,
                                     @Nullable PracticeArena arena) {
        if (pieces.isEmpty()) return;
        World initialWorld = Bukkit.getWorld(worldId);
        if (initialWorld == null) return;

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        List<BlockDisplay> displays = new ArrayList<>();
        List<Vector> velocities = new ArrayList<>();
        List<Vector> spins = new ArrayList<>();
        for (Debris piece : pieces) {
            float scale = (float) (0.45 + rng.nextDouble() * 0.4);
            BlockDisplay display = BlockDisplayBuilder.create(piece.at())
                    .block(piece.data())
                    .scale(scale)
                    .translation(-scale / 2, -scale / 2, -scale / 2)
                    .teleportDuration(1)
                    .interpolationDuration(1)
                    .spawn();
            displays.add(display);
            ACTIVE_DEBRIS.add(display);

            Vector out = piece.at().toVector().subtract(center).setY(0);
            if (out.lengthSquared() < 1.0E-6) {
                out = new Vector(rng.nextDouble() - 0.5, 0, rng.nextDouble() - 0.5);
            }
            out.normalize().multiply(0.3 + rng.nextDouble() * 0.5);
            velocities.add(out.setY(0.45 + rng.nextDouble() * 0.55));
            spins.add(new Vector(rng.nextDouble() - 0.5, rng.nextDouble() - 0.5, rng.nextDouble() - 0.5).multiply(0.6));
        }

        BukkitTask task = new BukkitRunnable() {
            int age;

            @Override
            public void run() {
                World world = Bukkit.getWorld(worldId);
                if (world == null || ++age >= 36) {
                    cleanupDisplays(displays);
                    cancel();
                    return;
                }
                boolean anyAlive = false;
                for (int i = 0; i < displays.size(); i++) {
                    BlockDisplay d = displays.get(i);
                    if (!d.isValid()) continue;
                    Vector v = velocities.get(i);
                    v.setY(v.getY() - 0.06);
                    Location next = d.getLocation().add(v);
                    if (arena != null && !arena.contains(next)) {
                        d.remove();
                        ACTIVE_DEBRIS.remove(d);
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
                    if (age % 4 == 0) {
                        world.spawnParticle(Particle.SMOKE, next, 1, 0.05, 0.05, 0.05, 0.01);
                    }
                }
                if (!anyAlive) {
                    cleanupDisplays(displays);
                    cancel();
                }
            }
        }.runTaskTimer(Heroes.getInstance(), 1L, 1L);
        ACTIVE_TASKS.add(task);
        pruneTasks();
    }

    private static void cleanupDisplays(List<BlockDisplay> displays) {
        for (BlockDisplay d : displays) {
            if (d.isValid()) d.remove();
            ACTIVE_DEBRIS.remove(d);
        }
    }

    private void burn(UUID worldId, Vector center, List<Location> rim, @Nullable PracticeArena arena) {
        if (burnTicks <= 0) return;
        double spread = Math.max(0.8, radius * 0.2);
        int flames = (int) Math.max(4, Math.round(radius * 1.2));
        BukkitTask task = new BukkitRunnable() {
            int age;

            @Override
            public void run() {
                World world = Bukkit.getWorld(worldId);
                if (world == null) {
                    cancel();
                    return;
                }
                age += 2;
                Location c = center.toLocation(world).add(0, 0.5, 0);
                if (arena == null || arena.contains(c)) {
                    world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, c, 3, spread, 0.2, spread, 0.04);
                }
                if (!rim.isEmpty()) {
                    ThreadLocalRandom rng = ThreadLocalRandom.current();
                    for (int i = 0; i < flames; i++) {
                        Location p = rim.get(rng.nextInt(rim.size())).clone().add(0, 0.6, 0);
                        if (arena != null && !arena.contains(p)) continue;
                        world.spawnParticle(Particle.FLAME, p, 2, 0.25, 0.1, 0.25, 0.01);
                        if (rng.nextInt(4) == 0) {
                            world.spawnParticle(Particle.LARGE_SMOKE, p, 1, 0.2, 0.1, 0.2, 0.02);
                        }
                    }
                }
                if (age >= burnTicks) {
                    cancel();
                }
            }
        }.runTaskTimer(Heroes.getInstance(), 2L, 2L);
        ACTIVE_TASKS.add(task);
        pruneTasks();
    }
}
