package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.BlockDisplayBuilder;
import org.bukkit.Location;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** One chain block shown as a display, running from a point along a direction. */
final class ChainLink {
    // The chain block's links run along +Y; displays are aimed along +Z.
    private static final Quaternionf LINKS_FORWARD = new Quaternionf().rotateX((float) Math.PI / 2);

    private final BlockDisplay display;

    ChainLink(Location from, BlockData block) {
        this.display = BlockDisplayBuilder.create(from).block(block).smooth(1, 1).spawn();
    }

    /** Runs the link from {@code from} along {@code direction} (any length) for {@code length} blocks. */
    void place(Location from, Vector direction, float thickness, float length) {
        Quaternionf aim = AbstractDisplayBuilder.calculateRotation(direction);
        // Centres the block's corner origin on the line.
        Vector3f offset = aim.transform(new Vector3f(-thickness / 2, thickness / 2, 0));
        display.teleport(AbstractDisplayBuilder.canonical(from));
        display.setInterpolationDelay(0);
        display.setTransformation(new Transformation(
                offset, aim, new Vector3f(thickness, thickness, length), LINKS_FORWARD));
    }

    void remove() {
        display.remove();
    }
}
