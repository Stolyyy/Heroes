package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.physics.WallDetection;
import org.bukkit.World;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * One tick of motorcycle movement for a box of {@code halfWidth} x {@code height} standing on
 * {@code pos} (bottom centre): drive {@code speed} along {@code heading}, fall under gravity, hop up
 * one-block curbs, and stop at walls. Shared by the ridden bike and the Kamikaze bike.
 */
final class BikePhysics {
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
            // A curb or a stair: hop up onto it if there's room.
            BoundingBox up = box.clone().shift(0, 1.05, 0);
            if (!WallDetection.overlapsCollision(world, up)) {
                Vector upHorizontal = WallDetection.clampToWalls(world, up, want);
                if (upHorizontal.length() > horizontal.length() + 0.05) {
                    horizontal = upHorizontal;
                    lift = 1.05;
                    box = up;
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
}
