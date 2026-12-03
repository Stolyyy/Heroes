package me.stolyy.heroes.vfx.killeffect;

import io.papermc.paper.datacomponent.DataComponentTypes;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import net.kyori.adventure.key.Key;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Kon (Pokita / Chainsaw Man): the Fox Devil's head bursts up out of the ground in front of them at an angle - neck
 * still buried - rears, and SNAPS down on them. One bite: they're gone, and the guts blow back out. Then it sinks
 * back into the ground.
 *
 * <p>The head is the user's Blockbench conversion of the Chainsaw Man add-on's model (Hero4Pack
 * {@code items/killeffect_kon.json} -> {@code models/killeffect/kon.json}). The model is tiny in its own space
 * (about 3.5 x 3 x 4 pixels), so the display scales it way up. Its nose points to -Z, and its neck - the group
 * origin {@link #NECK} - is the point that stays buried.
 */
final class KonKillEffect extends AbstractKillEffect {
    private static final Key MODEL = Key.key("minecraft", "killeffect_kon");
    /** The neck (the model's group origin), in model pixels. Everything turns around this. */
    private static final Vector3f NECK = new Vector3f(8f, 0f, 10f);
    private static final float SCALE = 22f;          // about 5 blocks wide, nose ~4 blocks from the neck
    private static final double REAR_DIST = 4.0, SNAP_DIST = 3.0, NECK_DEPTH = -0.6;
    // degrees, nose up from level (the snap is flatter now the head sits higher, so the jaws still land on the chest)
    private static final double REAR_PITCH = 62, SNAP_PITCH = 26;
    private static final int RISE = 6, HOLD = 6, SNAP = 3, LINGER = 5, SINK = 8;
    private static final Material[] GORE = {Material.NETHER_WART_BLOCK, Material.REDSTONE_BLOCK, Material.RED_CONCRETE, Material.PINK_TERRACOTTA};
    private static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.7f);

    KonKillEffect() {
        super("kon", "Kon");
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
        KillFx.afterLanding(body, at, velocity, 60, this::summon);
    }

    private void summon(ArmorStand body) {
        World w = body.getWorld();
        Location feet = body.getLocation();
        Vector fwd = feet.getDirection().setY(0);
        if (fwd.lengthSquared() < 1.0E-6) fwd = new Vector(0, 0, 1);
        fwd.normalize();
        Vector f = fwd;
        // Item displays draw their model turned 180 degrees about Y, so the model's nose (-Z) ends up on +Z:
        // point +Z back toward them.
        Quaternionf facing = AbstractDisplayBuilder.calculateRotation(f.clone().multiply(-1));
        Location look = feet.clone();
        look.setDirection(f);
        body.teleport(look); // they face it
        Location hole = feet.clone().add(f.clone().multiply(REAR_DIST));
        BlockData ground = KillFx.groundBlockData(hole.clone().subtract(0, 0.5, 0));

        ItemStack model = new ItemStack(Material.STICK);
        model.setData(DataComponentTypes.ITEM_MODEL, MODEL);
        Location spawnAt = neckAt(feet, f, REAR_DIST, NECK_DEPTH - 6);
        ItemDisplay head = w.spawn(spawnAt, ItemDisplay.class, d -> {
            KillFx.tag(d);
            d.setItemStack(model);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setTeleportDuration(1);
            // Its spot (the neck) is underground, where it's pitch black - light it as if it's out in the open.
            d.setBrightness(new Display.Brightness(13, 15));
            d.setTransformation(pose(facing, REAR_PITCH));
        });
        List<ItemStack> gear = new ArrayList<>();
        KillFx.sound(hole, Sound.ENTITY_FOX_SCREECH, 2.0f, 0.5f);
        KillFx.sound(hole, Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR, 1.2f, 0.6f);

        Runnable cleanup = () -> {
            if (head.isValid()) head.remove();
            if (body.isValid()) body.remove();
        };
        KillFx.loop(w, age -> {
            if (!head.isValid()) {
                if (body.isValid()) body.remove();
                return false;
            }
            double dist = REAR_DIST, depth = NECK_DEPTH, pitch = REAR_PITCH;
            int snapStart = RISE + HOLD, snapEnd = snapStart + SNAP, sinkStart = snapEnd + LINGER;
            if (age <= RISE) { // bursts up out of the ground, already reared
                double t = age / (double) RISE;
                depth = NECK_DEPTH - 6 * Math.pow(1 - t, 2);
                w.spawnParticle(Particle.BLOCK, hole, 40, 1.3, 0.2, 1.3, 0.15, ground);
                if (age == RISE) w.spawnParticle(Particle.CLOUD, hole, 20, 1.2, 0.2, 1.2, 0.05);
            } else if (age <= snapStart) { // a beat, looming
                pitch = REAR_PITCH + Math.sin((age - RISE) * 0.9) * 2;
                if (age == RISE + 2) KillFx.sound(hole, Sound.ENTITY_FOX_AGGRO, 2.0f, 0.5f);
            } else if (age <= snapEnd) { // SNAP
                double t = (age - snapStart) / (double) SNAP;
                dist = REAR_DIST + (SNAP_DIST - REAR_DIST) * t;
                pitch = REAR_PITCH + (SNAP_PITCH - REAR_PITCH) * t;
                if (age == snapEnd && body.isValid()) eat(body, gear);
            } else if (age <= sinkStart) { // holds the bite; they come back out as guts
                dist = SNAP_DIST;
                pitch = SNAP_PITCH + (age - snapEnd) * 2;
                if (age == snapEnd + 1) burst(mouth(feet, f), gear);
            } else if (age <= sinkStart + SINK) { // back into the ground
                double t = (age - sinkStart) / (double) SINK;
                dist = SNAP_DIST;
                pitch = SNAP_PITCH + LINGER * 2 + (REAR_PITCH - SNAP_PITCH) * t;
                depth = NECK_DEPTH - 7 * t * t;
                if (age % 2 == 0) w.spawnParticle(Particle.BLOCK, feet.clone().add(f.clone().multiply(dist)), 25, 1.2, 0.2, 1.2, 0.1, ground);
            } else {
                cleanup.run();
                return false;
            }
            head.teleport(neckAt(feet, f, dist, depth));
            head.setInterpolationDelay(0);
            head.setInterpolationDuration(1);
            head.setTransformation(pose(facing, pitch));
            return true;
        }, cleanup);
    }

    /** Where the neck is: {@code dist} in front of them, {@code depth} below their feet (buried). */
    private static Location neckAt(Location feet, Vector f, double dist, double depth) {
        return AbstractDisplayBuilder.canonical(feet.clone().add(f.clone().multiply(dist)).add(0, depth, 0));
    }

    /** The model turned to face them, nose raised {@code pitchDeg}, scaled up, with its neck on the display's spot. */
    private static Transformation pose(Quaternionf facing, double pitchDeg) {
        // The nose is on +Z after the display's flip, so raising it is a negative turn about X.
        Quaternionf turn = new Quaternionf(facing).rotateX((float) Math.toRadians(-pitchDeg));
        // An item display draws model pixel (8, 8, 8) on its spot, 16 pixels to a block, flipped 180 about Y
        // (x and z mirror around the centre).
        Vector3f fromCentre = new Vector3f(NECK).sub(8, 8, 8);
        Vector3f neckFromCentre = new Vector3f(-fromCentre.x, fromCentre.y, -fromCentre.z).div(16f).mul(SCALE);
        Vector3f translation = new Quaternionf(turn).transform(neckFromCentre).negate();
        return new Transformation(translation, turn, new Vector3f(SCALE), new Quaternionf());
    }

    /** About where its jaws close: around their chest. */
    private static Location mouth(Location feet, Vector f) {
        return feet.clone().add(f.clone().multiply(0.4)).add(0, 1.4, 0);
    }

    private static void eat(ArmorStand body, List<ItemStack> gear) {
        World w = body.getWorld();
        Location c = KillFx.chest(body);
        EntityEquipment eq = body.getEquipment();
        if (eq != null) {
            gear.add(eq.getHelmet());
            gear.add(eq.getChestplate());
            gear.add(eq.getLeggings());
            gear.add(eq.getBoots());
        }
        body.remove();
        w.spawnParticle(Particle.DUST, c, 50, 0.5, 0.6, 0.5, 0, BLOOD);
        KillFx.sound(c, Sound.ENTITY_FOX_BITE, 2.0f, 0.5f);
        KillFx.sound(c, Sound.ENTITY_EVOKER_FANGS_ATTACK, 1.8f, 0.6f);
        KillFx.sound(c, Sound.ENTITY_RAVAGER_ATTACK, 1.6f, 0.8f);
    }

    /** Straight back out of its mouth - in pieces. */
    private static void burst(Location mouth, List<ItemStack> gear) {
        World w = mouth.getWorld();
        w.spawnParticle(Particle.DUST, mouth, 160, 1.0, 0.8, 1.0, 0, BLOOD);
        w.spawnParticle(Particle.BLOCK, mouth, 140, 0.8, 0.6, 0.8, 0.3, Material.REDSTONE_BLOCK.createBlockData());
        w.spawnParticle(Particle.BLOCK, mouth, 70, 0.8, 0.6, 0.8, 0.3, Material.NETHER_WART_BLOCK.createBlockData());
        KillFx.sound(mouth, Sound.ENTITY_GENERIC_EXPLODE, 1.4f, 1.2f);
        KillFx.sound(mouth, Sound.ENTITY_SLIME_SQUISH, 1.8f, 0.5f);
        KillFx.sound(mouth, Sound.ENTITY_SLIME_SQUISH, 1.6f, 0.8f);
        KillFx.chunks(mouth, 9, GORE, 0.22, 0.45, 0.75);
        List<ItemStack> bits = KillFx.stacks(Material.ROTTEN_FLESH, Material.BONE, Material.BEEF, Material.PORKCHOP,
                Material.BONE, Material.ROTTEN_FLESH, Material.MUTTON, Material.BONE);
        bits.addAll(gear);
        KillFx.items(mouth, bits, 0.75, 45L, Material.REDSTONE_BLOCK.createBlockData());
    }
}
