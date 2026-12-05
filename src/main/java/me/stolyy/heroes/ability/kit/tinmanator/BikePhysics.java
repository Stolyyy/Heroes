package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.physics.WallDetection;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * One tick of motorcycle movement for a box of {@code halfWidth} x {@code height} standing on
 * {@code pos} (bottom centre): drive {@code speed} along {@code heading}, fall under gravity,
 * step up slabs/stairs/one-block curbs to their actual collision top, and stop at walls.
 * Shared by the ridden bike and the Kamikaze bike.
 */
final class BikePhysics {
    private static final double MAX_STEP_HEIGHT = 1.05;
    private static final double STEP_CLEARANCE = 0.05;
    private static final double EPSILON = 1.0E-4;

    private BikePhysics() {}

    /** Where it ended up, its new vertical speed, and whether it drove into a wall / is on the ground. */
    record Step(Vector pos, double vy, boolean blocked, boolean grounded) {}

    static Step step(World world, Vector pos, Vector heading, double speed, double vy, double gravity,
                     double halfWidth, double height) {
        BoundingBox box = new BoundingBox(pos.getX() - halfWidth, pos.getY(), pos.getZ() - halfWidth,
                pos.getX() + halfWidth, pos.getY() + height, pos.getZ() + halfWidth);
        boolean grounded = WallDetection.overlapsCollision(world, box.clone().shift(0, -0.08, 0));
        if (grounded) vy = Math.max(vy, 0);
        else vy = Math.max(vy - gravity, -3.0);

        Vector want = heading.clone().setY(0);
        if (want.lengthSquared() > 1.0E-6) want.normalize().multiply(speed);
        Vector horizontal = WallDetection.clampToWalls(world, box, want);
        double lift = 0;
        if (horizontal.length() < want.length() - 1.0E-3 && grounded) {
            double stepLift = computeStepLift(world, box, want, horizontal);
            if (stepLift > 0) {
                BoundingBox up = box.clone().shift(0, stepLift, 0);
                if (!WallDetection.overlapsCollision(world, up)) {
                    Vector upHorizontal = WallDetection.clampToWalls(world, up, want);
                    if (upHorizontal.length() > horizontal.length() + 0.05) {
                        horizontal = upHorizontal;
                        lift = stepLift;
                        box = up;
                    }
                }
            }
        }
        boolean blocked = horizontal.length() < want.length() * 0.5;
        box.shift(horizontal);
        Vector vertical = WallDetection.clampToWalls(world, box, new Vector(0, vy, 0));
        if (Math.abs(vertical.getY() - vy) > 1.0E-4) vy = 0; // landed, or hit a ceiling
        Vector next = pos.clone().add(horizontal).add(new Vector(0, lift + vertical.getY(), 0));
        return new Step(next, vy, blocked, grounded);
    }

    /**
     * Measures the top of the collision geometry blocking {@code box} along {@code want}, returning
     * the exact lift needed (e.g. ~0.55 for a half-slab, ~1.05 for a full block) or 0 if no
     * steppable curb/slab sits in front of the bike.
     */
    private static double computeStepLift(World world, BoundingBox box, Vector want, Vector horizontal) {
        double wantLen = want.length();
        double rem = wantLen - horizontal.length();
        if (wantLen < 1.0E-6 || rem <= 0) return 0;

        Vector probeMove = want.clone().multiply((horizontal.length() + Math.min(rem, 0.25)) / wantLen);
        BoundingBox probe = box.clone().shift(probeMove);
        double baseY = box.getMinY();
        double maxTop = baseY;

        int minX = (int) Math.floor(probe.getMinX());
        int maxX = (int) Math.floor(probe.getMaxX() - EPSILON);
        int minY = (int) Math.floor(baseY);
        int maxY = (int) Math.floor(baseY + MAX_STEP_HEIGHT);
        int minZ = (int) Math.floor(probe.getMinZ());
        int maxZ = (int) Math.floor(probe.getMaxZ() - EPSILON);

        for (int bx = minX; bx <= maxX; bx++) {
            for (int by = minY; by <= maxY; by++) {
                for (int bz = minZ; bz <= maxZ; bz++) {
                    Block block = world.getBlockAt(bx, by, bz);
                    if (block.isPassable()) continue;
                    for (BoundingBox part : block.getCollisionShape().getBoundingBoxes()) {
                        part.shift(bx, by, bz);
                        if (part.getMaxX() <= probe.getMinX() || part.getMinX() >= probe.getMaxX()) continue;
                        if (part.getMaxZ() <= probe.getMinZ() || part.getMinZ() >= probe.getMaxZ()) continue;
                        if (part.getMaxY() <= baseY + EPSILON || part.getMinY() >= probe.getMaxY()) continue;
                        if (part.getMaxY() - baseY <= MAX_STEP_HEIGHT) {
                            maxTop = Math.max(maxTop, part.getMaxY());
                        }
                    }
                }
            }
        }
        return maxTop > baseY ? Math.min(MAX_STEP_HEIGHT, (maxTop - baseY) + STEP_CLEARANCE) : 0;
    }
}
