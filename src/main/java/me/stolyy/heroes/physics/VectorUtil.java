package me.stolyy.heroes.physics;

import org.bukkit.util.Vector;
import java.util.concurrent.ThreadLocalRandom;

public class VectorUtil {
    /**
     * Randomly deviates a direction vector by up to maxAngleDegrees.
     * Uniform random distribution within a cone.
     */
    public static Vector randomSpread(Vector direction, double maxAngleDegrees) {
        if (maxAngleDegrees <= 0) return direction;

        double angle = ThreadLocalRandom.current().nextDouble() * Math.toRadians(maxAngleDegrees);
        double rotation = ThreadLocalRandom.current().nextDouble() * 2 * Math.PI;

        Vector perpendicular;
        if (Math.abs(direction.getY()) > 0.99) {
            perpendicular = direction.clone().crossProduct(new Vector(1, 0, 0)).normalize();
        } else {
            perpendicular = direction.clone().crossProduct(new Vector(0, 1, 0)).normalize();
        }

        return direction.clone()
            .rotateAroundAxis(perpendicular, angle)
            .rotateAroundAxis(direction, rotation);
    }

    /** A random point on the disc of radius 1 that faces along {@code normal}, spread evenly over its area. */
    public static Vector randomInDisc(Vector normal) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        Vector facing = normal.clone().normalize();
        Vector reference = Math.abs(facing.getY()) > 0.99 ? new Vector(1, 0, 0) : new Vector(0, 1, 0);
        return facing.clone().crossProduct(reference).normalize()
                .rotateAroundAxis(facing, random.nextDouble() * 2 * Math.PI)
                .multiply(Math.sqrt(random.nextDouble()));
    }

    public static double distanceToSegment(Vector point, Vector from, Vector to) {
        Vector segment = to.clone().subtract(from);
        double lengthSquared = segment.lengthSquared();
        if (lengthSquared < 1.0E-9) return point.distance(from);
        double t = Math.clamp(point.clone().subtract(from).dot(segment) / lengthSquared, 0.0, 1.0);
        return point.distance(from.clone().add(segment.multiply(t)));
    }
}
