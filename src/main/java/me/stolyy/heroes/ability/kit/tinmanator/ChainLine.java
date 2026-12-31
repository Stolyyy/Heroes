package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.BlockDisplayBuilder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/** A straight chain between two moving points, one chain block display per block of length. */
final class ChainLine {
    private final Material material;
    private final float thickness;
    private final List<BlockDisplay> links = new ArrayList<>();

    ChainLine(Material material, double thickness) {
        this.material = material;
        this.thickness = (float) thickness;
    }

    void stretch(Location from, Location to) {
        Vector span = to.toVector().subtract(from.toVector());
        double length = span.length();
        int count = (int) Math.ceil(length);
        while (links.size() > count) links.removeLast().remove();
        if (count == 0) return;

        Location at = AbstractDisplayBuilder.canonical(from);
        while (links.size() < count) {
            links.add(BlockDisplayBuilder.create(at).block(material).scale(0.01f).smooth(1, 1).spawn());
        }
        Vector3f along = span.toVector3f().normalize();
        Quaternionf turn = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), along);
        float step = (float) (length / count);
        Vector3f size = new Vector3f(thickness, step, thickness);
        // The chain runs up the middle of its block: step back from the line to the block's corner.
        Vector3f corner = turn.transform(new Vector3f(-thickness / 2, 0, -thickness / 2));
        for (int i = 0; i < count; i++) {
            BlockDisplay link = links.get(i);
            link.teleport(at);
            link.setInterpolationDelay(0);
            link.setTransformation(new Transformation(
                    new Vector3f(along).mul(i * step).add(corner), turn, size, new Quaternionf()));
        }
    }

    void remove() {
        links.forEach(BlockDisplay::remove);
        links.clear();
    }
}
