package me.stolyy.heroes.physics;

import org.bukkit.World;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The way a standing player fits from one place to another, planned before he moves: it slides along floors,
 * ceilings and (optionally) walls, climbs low ledges and ducks under lintels instead of running into them. Made of body centers.
 * Planning it up front lets a fast dash send exact per-tick steps without waiting for the client to report back.
 */
public final class BodyPath {
    public static final double WIDTH = 0.6;
    public static final double HEIGHT = 1.8;

    private static final double STEP = 0.25;
    private static final double LEDGE_STEP = 0.25;
    private static final double MAX_LEDGE = 1.25;
    private static final double SKIN = 0.01;
    private static final double MIN_PROGRESS = 1.0E-3;
    // Steps without getting closer before giving up: climbing a ledge moves away from a low target for a moment.
    private static final int MAX_STALLED_STEPS = 8;

    private final List<Vector> points = new ArrayList<>();
    private final List<Double> distances = new ArrayList<>();

    private BodyPath(Vector start) {
        points.add(start.clone());
        distances.add(0.0);
    }

    /** As close to {@code target} (a body center) as he fits, at most {@code maxLength} blocks of travel. */
    public static BodyPath toward(World world, Vector start, Vector target, double maxLength) {
        BodyPath path = new BodyPath(start);
        double best = start.distance(target);
        int bestSize = 1;
        for (int stalled = 0; best > SKIN && path.length() < maxLength && stalled < MAX_STALLED_STEPS; ) {
            Vector left = target.clone().subtract(path.end());
            double move = Math.min(Math.min(STEP, left.length()), maxLength - path.length());
            Vector next = advance(world, path.end(), left.normalize().multiply(move), true);
            if (next == null) break;
            path.add(next);
            double distance = next.distance(target);
            if (distance < best - MIN_PROGRESS) {
                best = distance;
                bestSize = path.points.size();
                stalled = 0;
            } else {
                stalled++;
            }
        }
        path.trimTo(bestSize);
        return path;
    }

    /** Up to {@code length} blocks along {@code direction} (unit length), following the floor, ending at the first wall. */
    public static BodyPath along(World world, Vector start, Vector direction, double length) {
        BodyPath path = new BodyPath(start);
        for (double left = length; left > SKIN; left -= STEP) {
            Vector next = advance(world, path.end(), direction.clone().multiply(Math.min(STEP, left)), false);
            if (next == null) break;
            path.add(next);
        }
        return path;
    }

    private static @Nullable Vector advance(World world, Vector from, Vector step, boolean slideAlongWalls) {
        Vector straight = from.clone().add(step);
        if (fits(world, straight)) return straight;

        Vector flat = step.clone().setY(0);
        if (flat.lengthSquared() > MIN_PROGRESS * MIN_PROGRESS) {
            Vector level = from.clone().add(flat);
            if (fits(world, level)) return level;
            Vector over = shifted(world, from, flat, LEDGE_STEP);
            if (over == null) over = shifted(world, from, flat, -LEDGE_STEP);
            if (over != null) return over;
        }
        if (!slideAlongWalls) return null;

        double x = step.getX(), y = step.getY(), z = step.getZ();
        Vector slid = null;
        double longest = MIN_PROGRESS * MIN_PROGRESS;
        for (Vector part : List.of(new Vector(x, y, 0), new Vector(0, y, z),
                new Vector(x, 0, 0), new Vector(0, 0, z), new Vector(0, y, 0))) {
            if (part.lengthSquared() <= longest) continue;
            Vector candidate = from.clone().add(part);
            if (!fits(world, candidate)) continue;
            slid = candidate;
            longest = part.lengthSquared();
        }
        return slid;
    }

    /** {@code from} moved by {@code flat} after rising (or, for a negative {@code step}, sinking) just enough to clear a block. */
    private static @Nullable Vector shifted(World world, Vector from, Vector flat, double step) {
        for (int i = 1; i * Math.abs(step) <= MAX_LEDGE; i++) {
            Vector moved = from.clone().add(new Vector(0, i * step, 0));
            if (!fits(world, moved)) return null;
            moved.add(flat);
            if (fits(world, moved)) return moved;
        }
        return null;
    }

    private static boolean fits(World world, Vector center) {
        double half = WIDTH / 2 - SKIN;
        double tall = HEIGHT / 2 - SKIN;
        return !WallDetection.overlapsCollision(world, new BoundingBox(
                center.getX() - half, center.getY() - tall, center.getZ() - half,
                center.getX() + half, center.getY() + tall, center.getZ() + half));
    }

    private void add(Vector next) {
        distances.add(length() + next.distance(end()));
        points.add(next);
    }

    private void trimTo(int size) {
        points.subList(size, points.size()).clear();
        distances.subList(size, distances.size()).clear();
    }

    public double length() {
        return distances.getLast();
    }

    public Vector end() {
        return points.getLast();
    }

    /** The body center {@code distance} blocks along the path; past the end, its end. */
    public Vector at(double distance) {
        for (int i = 1; i < points.size(); i++) {
            double to = distances.get(i);
            if (distance > to) continue;
            double from = distances.get(i - 1);
            double share = to - from < 1.0E-9 ? 1.0 : Math.max(0.0, (distance - from) / (to - from));
            Vector start = points.get(i - 1);
            return start.clone().add(points.get(i).clone().subtract(start).multiply(share));
        }
        return end().clone();
    }
}
