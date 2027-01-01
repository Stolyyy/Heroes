package me.stolyy.heroes.vfx.effect;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.util.Configs;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

/**
 * An impact crater drawn with block displays copied from the surface that was hit, all at once rather than as a
 * travelling ring: the blocks in a band at the crater's edge heave out of the surface and tilt outward into
 * a rim, hold, then settle back, and chips of the blocks inside are flung out of the middle. Works on floors,
 * walls and ceilings. Three opt-in blocks add to it: {@code cracks} (block-breaking cracks, strongest in the
 * middle), {@code dust} (crumbs of the struck block) and {@code ring} (a ring that spreads across the surface).
 * Never edits a block, so it is safe in practice arenas and needs no restore.
 */
public final class CraterEffect {
    private static final Vector3f BLOCK_CENTRE = new Vector3f(0.5f, 0.5f, 0.5f);
    private static final List<BlockFace> SIDES = List.of(BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH,
            BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST);
    private static final double VIEW_DISTANCE = 64.0;
    private static final float CRACK_MAX = 0.95f;
    private static final float CRACK_MIN = 0.25f;
    /** Keeps particles clear of the surface they are drawn on. */
    private static final double SURFACE_GAP = 0.15;
    /** Clients tell cracks apart by id. Real entities use positive ones, so these can never replace a real crack. */
    private static int nextCrackId = -1;

    private record Dust(int count, double speed) {}
    private record Ring(int ticks, double radius, VisualEffect visual) {}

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
    private final int crackTicks;
    private final @Nullable Dust dust;
    private final @Nullable Ring ring;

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
        this.crackTicks = config.contains("cracks") ? Configs.requireInt(config, "cracks.ticks") : 0;
        this.dust = config.contains("dust")
                ? new Dust(Configs.requireInt(config, "dust.count"), Configs.requireDouble(config, "dust.speed")) : null;
        this.ring = config.contains("ring")
                ? new Ring(Configs.requireInt(config, "ring.ticks"), Configs.requireDouble(config, "ring.radius"),
                        new VisualEffect(Configs.requireSection(config, "ring.visual"))) : null;
        if (crackTicks < 0 || (dust != null && dust.count() < 1)
                || (ring != null && (ring.ticks() < 1 || ring.radius() <= 0))) {
            throw new IllegalStateException("CraterEffect at '" + config.getCurrentPath()
                    + "' needs cracks.ticks >= 0, dust.count >= 1, ring.ticks >= 1 and ring.radius > 0");
        }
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
        play(feet, feet.clone().subtract(0, 0.5, 0).getBlock(), BlockFace.UP, radius, inBounds);
    }

    /** Draws a crater of {@code radius} around {@code impact}, a point on the {@code face} side of {@code struck}. */
    public void play(Location impact, Block struck, BlockFace face, double radius, Predicate<Location> inBounds) {
        Vector normal = face.getDirection();
        BlockFace across = face.getModX() != 0 ? BlockFace.UP : BlockFace.EAST;
        BlockFace along = face.getModZ() != 0 ? BlockFace.UP : BlockFace.SOUTH;
        double rimInner = Math.max(0, radius - rimWidth);
        int reach = (int) Math.ceil(radius) + 1;
        List<Block> bowl = new ArrayList<>();
        Map<Block, Float> cracks = new HashMap<>();

        for (int a = -reach; a <= reach; a++) {
            for (int b = -reach; b <= reach; b++) {
                Block column = struck.getRelative(across, a).getRelative(along, b);
                Vector outward = acrossSurface(centreOf(column).subtract(impact.toVector()), normal);
                double dist = outward.length();
                if (dist > radius) continue;
                Block block = exposedBlock(column, face);
                if (block == null || !inBounds.test(centreOf(block).toLocation(block.getWorld()))) continue;
                cracks.put(block, (float) (CRACK_MAX - (CRACK_MAX - CRACK_MIN) * dist / radius));
                if (dist >= rimInner) {
                    heave(block, face, dist > 1.0E-3 ? outward.multiply(1 / dist) : null);
                } else {
                    bowl.add(block);
                }
            }
        }
        if (!bowl.isEmpty()) flingDebris(impact, bowl, face);
        if (crackTicks > 0) showCracks(impact, cracks);
        if (dust != null) throwDust(impact, struck, normal, radius);
        if (ring != null) new SpreadingRing(ring, impact, normal, inBounds).runTaskTimer(Heroes.getInstance(), 0L, 1L);
    }

    private static Vector centreOf(Block block) {
        return new Vector(block.getX() + 0.5, block.getY() + 0.5, block.getZ() + 0.5);
    }

    /** {@code offset} without its part along {@code normal}. */
    private static Vector acrossSurface(Vector offset, Vector normal) {
        return offset.subtract(normal.clone().multiply(offset.dot(normal)));
    }

    /** The block showing its {@code face} side within a block or two of {@code column}, or null when there is none. */
    private static @Nullable Block exposedBlock(Block column, BlockFace face) {
        for (int step = 1; step >= -2; step--) {
            Block block = column.getRelative(face, step);
            Material type = block.getType();
            if (!type.isSolid() || type == Material.BARRIER) continue;
            return block.getRelative(face).getType().isSolid() ? null : block;
        }
        return null;
    }

    private void heave(Block block, BlockFace face, @Nullable Vector outward) {
        Vector3f normal = face.getDirection().toVector3f();
        // Displays sit in the air block in front of the block they copy, so they are lit like its visible side.
        Vector3f inPlace = new Vector3f(normal).negate();
        Quaternionf tilt = new Quaternionf();
        if (outward != null) {
            // Turning about (normal x outward) by a positive angle tips the block's visible side outward.
            Vector3f axis = new Vector3f(normal).cross(outward.toVector3f());
            tilt.rotationAxis(rimTiltRad, axis);
        }
        Vector3f heavedTranslation = new Vector3f(BLOCK_CENTRE)
                .sub(tilt.transform(new Vector3f(BLOCK_CENTRE)))
                .add(new Vector3f(normal).mul(rimLift))
                .add(inPlace);

        BlockDisplay display = BlockDisplayBuilder.create(block.getRelative(face).getLocation())
                .block(block.getBlockData())
                .translation(inPlace.x, inPlace.y, inPlace.z)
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
                    new Vector3f(inPlace), new Quaternionf(), t.getScale(), t.getRightRotation()));
        }, 1L + riseTicks + holdTicks);
    }

    private void flingDebris(Location impact, List<Block> bowl, BlockFace face) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        Vector normal = face.getDirection();
        for (int i = 0; i < debrisCount; i++) {
            Block source = bowl.get(random.nextInt(bowl.size()));
            Location from = centreOf(source).add(normal.clone().multiply(0.5)).toLocation(source.getWorld());
            Vector outward = acrossSurface(from.toVector().subtract(impact.toVector()), normal);
            while (outward.lengthSquared() < 1.0E-6) {
                outward = acrossSurface(Vector.getRandom().subtract(new Vector(0.5, 0.5, 0.5)), normal);
            }
            Vector velocity = outward.normalize().multiply(debrisSpeed * random.nextDouble(0.6, 1.0))
                    .add(normal.clone().multiply(debrisUpSpeed * random.nextDouble(0.7, 1.0)));
            new DebrisChip(from, source, normal, velocity).runTaskTimer(Heroes.getInstance(), 1L, 1L);
        }
    }

    /** Sends block-breaking cracks to everyone near, and takes them off the same players' screens afterwards. */
    private void showCracks(Location impact, Map<Block, Float> cracks) {
        Collection<Player> viewers = impact.getNearbyPlayers(VIEW_DISTANCE);
        Map<Location, Integer> shown = new HashMap<>();
        cracks.forEach((block, progress) -> {
            int id = nextCrackId--;
            shown.put(block.getLocation(), id);
            for (Player viewer : viewers) viewer.sendBlockDamage(block.getLocation(), progress, id);
        });
        Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> {
            for (Player viewer : viewers) {
                if (!viewer.isOnline()) continue;
                shown.forEach((at, id) -> viewer.sendBlockDamage(at, 0f, id));
            }
        }, crackTicks);
    }

    private void throwDust(Location impact, Block struck, Vector normal, double radius) {
        double spread = radius * 0.4;
        ParticleBuilder.of(Particle.BLOCK)
                .block(struck.getBlockData())
                .count(dust.count())
                .extra(dust.speed())
                .offset(normal.getX() != 0 ? 0.1 : spread, normal.getY() != 0 ? 0.1 : spread,
                        normal.getZ() != 0 ? 0.1 : spread)
                .spawn(impact.clone().add(normal.clone().multiply(SURFACE_GAP)));
    }

    /** The ring's visual, played each tick a step wider; stops at full size or at the edge of the practice arena. */
    private static final class SpreadingRing extends BukkitRunnable {
        private final Ring ring;
        private final Location centre;
        private final Vector normal;
        private final Predicate<Location> inBounds;
        private int ticks = 0;

        SpreadingRing(Ring ring, Location impact, Vector normal, Predicate<Location> inBounds) {
            this.ring = ring;
            this.centre = impact.clone().add(normal.clone().multiply(SURFACE_GAP));
            this.normal = normal;
            this.inBounds = inBounds;
        }

        @Override
        public void run() {
            double radius = ring.radius() * ++ticks / ring.ticks();
            if (!fits(radius)) {
                cancel();
                return;
            }
            ring.visual().play(centre, normal, radius);
            if (ticks >= ring.ticks()) cancel();
        }

        private boolean fits(double radius) {
            for (BlockFace side : SIDES) {
                Vector offset = acrossSurface(side.getDirection(), normal).multiply(radius);
                if (!inBounds.test(centre.clone().add(offset))) return false;
            }
            return true;
        }
    }

    /** One chip in flight; stops when it runs out of time or enters a solid block. */
    private final class DebrisChip extends BukkitRunnable {
        private final BlockDisplay display;
        private final Vector velocity;
        private int ticksLeft = debrisTicks;

        DebrisChip(Location from, Block source, Vector normal, Vector velocity) {
            float half = debrisScale / 2f;
            Vector3f resting = normal.toVector3f().mul(half).sub(half, half, half);
            this.display = BlockDisplayBuilder.create(from)
                    .block(source.getBlockData())
                    .scale(debrisScale)
                    .translation(resting.x, resting.y, resting.z)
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
