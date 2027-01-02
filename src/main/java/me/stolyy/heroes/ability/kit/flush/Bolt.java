package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.BlockDisplayBuilder;
import org.bukkit.Location;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** A jagged bolt of lightning between two points, made of glowing bars. {@link #crackle} gives it a new shape. */
final class Bolt {
    private static final double BAR_LENGTH = 1.5;
    private static final double JAG = 0.4;
    private static final int FULL_LIGHT = 15;

    private final Location from;
    private final Location to;
    private final List<BlockDisplay> bars = new ArrayList<>();

    Bolt(Location from, Location to, BlockData block, float thickness) {
        this.from = from.clone();
        this.to = to.clone();
        int count = Math.max(1, (int) Math.round(from.distance(to) / BAR_LENGTH));
        for (int i = 0; i < count; i++) {
            bars.add(BlockDisplayBuilder.create(from).block(block).brightness(FULL_LIGHT, FULL_LIGHT).spawn());
        }
        crackle(thickness);
    }

    /** Both ends stay where they are; every joint in between jumps somewhere new. */
    void crackle(float thickness) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        Vector along = to.toVector().subtract(from.toVector());
        Location start = from;
        for (int i = 0; i < bars.size(); i++) {
            Location end = from.clone().add(along.clone().multiply((i + 1.0) / bars.size()));
            if (i < bars.size() - 1) {
                end.add(random.nextDouble(-JAG, JAG), random.nextDouble(-JAG, JAG), random.nextDouble(-JAG, JAG));
            }
            place(bars.get(i), start, end, thickness);
            start = end;
        }
    }

    private static void place(BlockDisplay bar, Location from, Location to, float thickness) {
        Vector span = to.toVector().subtract(from.toVector());
        Quaternionf aim = AbstractDisplayBuilder.calculateRotation(span);
        // Centres the block's corner origin on the line.
        Vector3f offset = aim.transform(new Vector3f(-thickness / 2, -thickness / 2, 0));
        bar.teleport(AbstractDisplayBuilder.canonical(from));
        bar.setTransformation(new Transformation(
                offset, aim, new Vector3f(thickness, thickness, (float) span.length()), new Quaternionf()));
    }

    void remove() {
        for (BlockDisplay bar : bars) bar.remove();
        bars.clear();
    }
}
