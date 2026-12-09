package me.stolyy.heroes.vfx.effect;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.util.Configs;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

/**
 * An impact crater drawn with block displays copied from the floor, all at once rather than as a
 * travelling ring: the floor blocks in a band at the crater's edge heave up and tilt outward into
 * a rim, hold, then settle back, and chips of the floor inside are flung up and out of the middle.
 * Never edits a block, so it is safe in practice arenas and needs no restore.
 */
public final class CraterEffect {
    private static final Vector3f BLOCK_CENTRE = new Vector3f(0.5f, 0.5f, 0.5f);
    /** Displays sit in the air block above the floor block they copy, so they are lit like the floor's top face. */
    private static final Vector3f AT_FLOOR = new Vector3f(0, -1, 0);

    private final double rimWidth;
    private final float rimLift;
    private final float rimTiltRad;
    private final int riseTicks;
    private final int holdTicks;
    private final int settleTicks;
    private final int debrisCount;
    private final double debrisSpeed;
    private final double debrisUpSpeed;
    private final double debrisGravity;
    private final float debrisScale;
    private final int debrisTicks;

    /** Reads an optional crater section at {@code path}; returns {@code null} when it is absent. */
    public static @Nullable CraterEffect optional(ConfigurationSection parent, String path) {
        if (!parent.contains(path)) return null;
        return new CraterEffect(Configs.requireSection(parent, path));
    }

    public CraterEffect(ConfigurationSection config) {
        this.rimWidth = Configs.requireDouble(config, "rim_width");
        this.rimLift = (float) Configs.requireDouble(config, "rim_lift");
        this.rimTiltRad = (float) Math.toRadians(Configs.requireDouble(config, "rim_tilt_deg"));
        this.riseTicks = Configs.requireInt(config, "rise_ticks");
        this.holdTicks = Configs.requireInt(config, "hold_ticks");
        this.settleTicks = Configs.requireInt(config, "settle_ticks");
        this.debrisCount = Configs.requireInt(config, "debris_count");
        this.debrisSpeed = Configs.requireDouble(config, "debris_speed");
        this.debrisUpSpeed = Configs.requireDouble(config, "debris_up_speed");
        this.debrisGravity = Configs.requireDouble(config, "debris_gravity");
        this.debrisScale = (float) Configs.requireDouble(config, "debris_scale");
        this.debrisTicks = Configs.requireInt(config, "debris_ticks");
        if (rimWidth <= 0 || riseTicks < 1 || holdTicks < 0 || settleTicks < 1 || debrisCount < 0
                || debrisScale <= 0 || debrisTicks < 1) {
            throw new IllegalStateException("CraterEffect at '" + config.getCurrentPath()
                    + "' needs rim_width > 0, rise_ticks >= 1, hold_ticks >= 0, settle_ticks >= 1,"
                    + " debris_count >= 0, debris_scale > 0 and debris_ticks >= 1");
        }
    }

    /**
     * Draws a crater of {@code radius} on the floor under {@code feet}. Only floor blocks whose
     * centre passes {@code inBounds} are used (practice arenas pass their box).
     */
    public void play(Location feet, double radius, Predicate<Location> inBounds) {
        World world = feet.getWorld();
        int baseY = (int) Math.floor(feet.getY() - 0.5);
        double rimInner = Math.max(0, radius - rimWidth);
        List<Block> bowl = new ArrayList<>();

        int minX = (int) Math.floor(feet.getX() - radius);
        int maxX = (int) Math.floor(feet.getX() + radius);
        int minZ = (int) Math.floor(feet.getZ() - radius);
        int maxZ = (int) Math.floor(feet.getZ() + radius);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                double dx = x + 0.5 - feet.getX();
                double dz = z + 0.5 - feet.getZ();
                double dist = Math.sqrt(dx * dx + dz * dz);
                if (dist > radius) continue;
                Block floor = floorBlock(world, x, baseY, z);
                if (floor == null || !inBounds.test(floor.getLocation().add(0.5, 0.5, 0.5))) continue;
                if (dist >= rimInner) {
                    heave(floor, dist > 1.0E-3 ? new Vector3f((float) (dx / dist), 0, (float) (dz / dist)) : null);
                } else {
                    bowl.add(floor);
                }
            }
        }
        if (!bowl.isEmpty()) flingDebris(feet, bowl);
    }

    /** The exposed floor block of column (x, z) within a block of {@code baseY}, or null when there is none. */
    private static @Nullable Block floorBlock(World world, int x, int baseY, int z) {
        for (int y = baseY + 1; y >= baseY - 2; y--) {
            Block block = world.getBlockAt(x, y, z);
            Material type = block.getType();
            if (!type.isSolid() || type == Material.BARRIER) continue;
            if (block.getRelative(0, 1, 0).getType().isSolid()) return null;
            return block;
        }
        return null;
    }

    private void heave(Block floor, @Nullable Vector3f outward) {
        Quaternionf tilt = outward == null
                ? new Quaternionf()
                // Turning about (up x outward) by a positive angle tips the block's top face outward.
                : new Quaternionf().rotationAxis(rimTiltRad, outward.z, 0, -outward.x);
        Vector3f heavedTranslation = new Vector3f(BLOCK_CENTRE)
                .sub(tilt.transform(new Vector3f(BLOCK_CENTRE)))
                .add(0, rimLift, 0)
                .add(AT_FLOOR);

        BlockDisplay display = BlockDisplayBuilder.create(floor.getLocation().add(0, 1, 0))
                .block(floor.getBlockData())
                .translation(AT_FLOOR.x, AT_FLOOR.y, AT_FLOOR.z)
                .lifetime(2L + riseTicks + holdTicks + settleTicks)
                .spawn();

        Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> {
            if (!display.isValid()) return;
            AbstractDisplayBuilder.transformOver(display, riseTicks, t -> new Transformation(
                    heavedTranslation, tilt, t.getScale(), t.getRightRotation()));
        }, 1L);
        Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> {
            if (!display.isValid()) return;
            AbstractDisplayBuilder.transformOver(display, settleTicks, t -> new Transformation(
                    new Vector3f(AT_FLOOR), new Quaternionf(), t.getScale(), t.getRightRotation()));
        }, 1L + riseTicks + holdTicks);
    }

    private void flingDebris(Location feet, List<Block> bowl) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < debrisCount; i++) {
            Block source = bowl.get(random.nextInt(bowl.size()));
            Location from = source.getLocation().add(0.5, 1.0, 0.5);
            Vector outward = from.toVector().subtract(feet.toVector()).setY(0);
            if (outward.lengthSquared() < 1.0E-6) {
                double angle = random.nextDouble(Math.PI * 2);
                outward = new Vector(Math.cos(angle), 0, Math.sin(angle));
            }
            Vector velocity = outward.normalize().multiply(debrisSpeed * random.nextDouble(0.6, 1.0))
                    .setY(debrisUpSpeed * random.nextDouble(0.7, 1.0));
            new DebrisChip(from, source, velocity).runTaskTimer(Heroes.getInstance(), 1L, 1L);
        }
    }

    /** One floor chip in flight; stops when it runs out of time or enters a solid block. */
    private final class DebrisChip extends BukkitRunnable {
        private final BlockDisplay display;
        private final Vector velocity;
        private int ticksLeft = debrisTicks;

        DebrisChip(Location from, Block source, Vector velocity) {
            float half = debrisScale / 2f;
            this.display = BlockDisplayBuilder.create(from)
                    .block(source.getBlockData())
                    .scale(debrisScale)
                    .translation(-half, 0, -half)
                    .teleportDuration(1)
                    .lifetime(debrisTicks + 2L)
                    .spawn();
            this.velocity = velocity;
        }

        @Override
        public void run() {
            if (ticksLeft-- <= 0 || !display.isValid()) {
                display.remove();
                cancel();
                return;
            }
            Location next = display.getLocation().add(velocity);
            if (next.getBlock().getType().isSolid()) {
                display.remove();
                cancel();
                return;
            }
            velocity.setY(velocity.getY() - debrisGravity);
            display.teleport(AbstractDisplayBuilder.canonical(next));
        }
    }
}
