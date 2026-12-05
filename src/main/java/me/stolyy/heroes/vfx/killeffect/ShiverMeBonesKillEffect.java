package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.vfx.effect.ItemBuilder;
import net.kyori.adventure.key.Key;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Shiver Me Bones (Skullfire, Crossbones skin): Frag Out's throw, but a lit stick of dynamite, fuse spitting sparks.
 * BOOM - they're blown apart into a skeleton: skull, ribcage, arms and legs (Cadaver Curse's bone models) all fly
 * out with their own physics, tumble, bounce, and are left lying there.
 */
final class ShiverMeBonesKillEffect extends FragOutKillEffect {
    private static final int LIFE = 110;
    /** Cadaver Curse's bones were built shrunk by this (see BbAnimation). */
    private static final float K = 0.5f;

    /**
     * Each bone: its model, its joint in the standing skeleton and its middle relative to that joint (pixels,
     * Blockbench space), and how far its body reaches from the middle (blocks, for hitting the floor).
     */
    private record Piece(int model, float ox, float oy, float oz, float cx, float cy, float cz, double half) {}

    private static final Piece[] SKELETON = {
            new Piece(3, 0, 25.0f, 1.3f, 0, 2, -1, 0.25),          // skull
            new Piece(0, -5, 13.2f, 1.5f, 5, 5, -1, 0.3),          // ribcage
            new Piece(1, -5.9f, 21.3f, 0.4f, 0, -2, 0, 0.12),      // left arm
            new Piece(2, -6.0f, 15.8f, 0.2f, 0, -3, 0, 0.12),      // left forearm
            new Piece(4, 4.9f, 21.3f, 0.4f, 0, -2, 0, 0.12),       // right arm
            new Piece(5, 5.0f, 15.8f, 0.2f, 0, -3, 0, 0.12),       // right forearm
            new Piece(6, -2.2f, 11.8f, 0.4f, 0, -3, 0, 0.12),      // left thigh
            new Piece(7, -2.2f, 6.6f, 0.4f, 0, -3, 0, 0.12),       // left shin
            new Piece(8, 2.2f, 11.8f, 0.4f, 0, -3, 0, 0.12),       // right thigh
            new Piece(9, 2.2f, 6.6f, 0.4f, 0, -3, 0, 0.12),        // right shin
    };

    @Override
    public String id() {
        return "shivermebones";
    }

    @Override
    public String displayName() {
        return "Shiver Me Bones";
    }

    @Override
    ItemStack projectile() {
        return ItemBuilder.from(Material.STONE).modelData("skullfire", "grenade", "crossbones").build();
    }

    @Override
    void inFlight(World w, Location l, int age) {
        Location fuse = l.clone().add(0, 0.35, 0);
        w.spawnParticle(Particle.SMALL_FLAME, fuse, 2, 0.03, 0.03, 0.03, 0.01);
        w.spawnParticle(Particle.ELECTRIC_SPARK, fuse, 2, 0.05, 0.05, 0.05, 0.05);
        w.spawnParticle(Particle.SMOKE, l, 1, 0, 0, 0, 0);
        if (age == 0) KillFx.sound(l, Sound.ENTITY_TNT_PRIMED, 1.2f, 1.2f);
    }

    @Override
    void boom(ArmorStand body) {
        World w = body.getWorld();
        Location feet = body.getLocation();
        Location mid = KillFx.chest(body);
        float yaw = feet.getYaw();
        Vector fall = body.getVelocity().clone().multiply(0.5); // a falling body's bones keep some of its fall
        body.remove();
        ModelKillEffects.craterBlast(mid, yaw);
        w.spawnParticle(Particle.EXPLOSION_EMITTER, mid, 1, 0, 0, 0, 0);
        w.spawnParticle(Particle.FLAME, mid, 50, 0.6, 0.6, 0.6, 0.15);
        w.spawnParticle(Particle.LARGE_SMOKE, mid, 40, 0.6, 0.6, 0.6, 0.06);
        w.spawnParticle(Particle.BLOCK, mid, 80, 0.4, 0.7, 0.4, 0.3, Material.BONE_BLOCK.createBlockData());
        w.playSound(mid, "skullfire.explodegrenade", 2.5f, 1.0f);
        KillFx.sound(mid, Sound.ENTITY_GENERIC_EXPLODE, 1.8f, 0.8f);
        KillFx.sound(mid, Sound.BLOCK_BONE_BLOCK_BREAK, 1.8f, 0.7f);
        KillFx.sound(mid, Sound.ENTITY_SKELETON_HURT, 1.4f, 0.6f);
        // a few gold coins out of their pockets
        KillFx.items(mid, KillFx.stacks(Material.GOLD_NUGGET, Material.GOLD_NUGGET, Material.GOLD_NUGGET), 0.35, 60L, null);
        skeleton(w, feet, mid, yaw, fall, true);
    }

    /**
     * Their skeleton, blown out of where they stood away from {@code mid}, every bone with its own physics. Without
     * the skull if {@code skull} is false (something else is doing the head).
     */
    static void skeleton(World w, Location feet, Location mid, float yaw, Vector fall, boolean skull) {
        Matrix4f turn = new Matrix4f().rotateY((float) Math.toRadians(-yaw));
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (Piece p : SKELETON) {
            if (!skull && p.model == 3) continue;
            // Where its middle stood, and blown straight out from the blast (plus a kick up).
            Vector3f at = turn.transformPosition(new Vector3f(p.ox + p.cx, p.oy + p.cy, p.oz + p.cz).div(16f));
            Location start = feet.clone().add(at.x, at.y, at.z);
            Vector out = start.toVector().subtract(mid.toVector());
            if (out.lengthSquared() < 1.0E-4) out = new Vector(r.nextDouble(-1, 1), 0, r.nextDouble(-1, 1));
            out.setY(0);
            if (out.lengthSquared() < 1.0E-4) out = new Vector(r.nextDouble(-1, 1), 0, r.nextDouble(-1, 1));
            Vector vel = out.normalize().multiply(r.nextDouble(0.25, 0.5)).setY(r.nextDouble(0.35, 0.7)).add(fall);
            bone(w, start, p, yaw, vel);
        }
    }

    /**
     * Some of their skeleton standing where they stand (the same Cadaver Curse bones, at rest), as displays the caller
     * removes. {@code models} picks the bones (0 ribcage, 1/2 left arm/forearm, 3 skull, 4/5 right arm/forearm,
     * 6/7 left thigh/shin, 8/9 right thigh/shin). With {@code armsForward} the arms point straight out in front from
     * the shoulder, as an armour stand's arms at pitch -90.
     */
    static java.util.List<Display> standing(Location feet, float yaw, boolean armsForward, int... models) {
        java.util.List<Display> out = new java.util.ArrayList<>();
        Matrix4f turn = new Matrix4f().rotateY((float) Math.toRadians(-yaw));
        Matrix4f fwd = new Matrix4f().rotateX((float) (-Math.PI / 2));
        for (int m : models) {
            Piece p = null;
            for (Piece q : SKELETON) if (q.model == m) p = q;
            if (p == null) continue;
            boolean arm = armsForward && (m == 1 || m == 2 || m == 4 || m == 5);
            Vector3f joint = new Vector3f(p.ox, p.oy, p.oz);
            if (arm && (m == 2 || m == 5)) { // forearm: its elbow swings forward with the upper arm about the shoulder
                Piece up = SKELETON[m == 2 ? 2 : 4];
                Vector3f shoulder = new Vector3f(up.ox, up.oy, up.oz);
                joint = fwd.transformPosition(joint.sub(shoulder, new Vector3f())).add(shoulder);
            }
            Vector3f at = turn.transformPosition(joint.div(16f));
            Location l = feet.clone().add(at.x, at.y, at.z);
            l.setYaw(0);
            l.setPitch(0);
            Matrix4f tf = new Matrix4f(turn);
            if (arm) tf.mul(fwd);
            tf.scale(1f / K).scale(-1, 1, -1);
            ItemStack item = new ItemStack(Material.STICK);
            item.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL, Key.key("minecraft", "killeffect_cadavercurse_" + m));
            out.add(feet.getWorld().spawn(l, ItemDisplay.class, e -> {
                KillFx.tag(e);
                e.setItemStack(item);
                e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                e.setBrightness(new Display.Brightness(15, 15));
                e.setTransformationMatrix(tf);
            }));
        }
        return out;
    }

    /** One bone, with its own physics: gravity, bouncing off floors and walls, tumbling, rolling to a stop. */
    private static void bone(World w, Location from, Piece p, float yaw, Vector vel) {
        ItemStack item = new ItemStack(Material.STICK);
        item.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL, Key.key("minecraft", "killeffect_cadavercurse_" + p.model));
        // The model as it stood (its joint at the display's origin), and its middle relative to that joint.
        Matrix4f stood = new Matrix4f().rotateY((float) Math.toRadians(-yaw)).scale(1f / K).scale(-1, 1, -1);
        Vector3f middle = new Matrix4f().rotateY((float) Math.toRadians(-yaw)).transformPosition(new Vector3f(p.cx, p.cy, p.cz).div(16f));
        Location spot = from.clone();
        spot.setYaw(0);
        spot.setPitch(0);
        Quaternionf rot = new Quaternionf();
        ItemDisplay d = w.spawn(spot, ItemDisplay.class, e -> {
            KillFx.tag(e);
            e.setItemStack(item);
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setTeleportDuration(1);
            e.setTransformationMatrix(pose(rot, middle, stood));
        });
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Vector pos = from.toVector();
        Vector v = vel.clone();
        // a random wobble on top of the tumble, so they don't all spin alike
        Vector3f wobble = new Vector3f((float) r.nextDouble(-1, 1), (float) r.nextDouble(-1, 1), (float) r.nextDouble(-1, 1)).normalize();
        float wobbleSpeed = (float) r.nextDouble(0.15, 0.4);
        final double half = p.half;
        KillFx.loop(age -> {
            if (!d.isValid()) return false;
            if (age > LIFE) {
                w.spawnParticle(Particle.BLOCK, d.getLocation(), 6, 0.1, 0.1, 0.1, 0, Material.BONE_BLOCK.createBlockData());
                d.remove();
                return false;
            }
            v.setY(v.getY() - 0.06);
            Vector next = pos.clone().add(v);
            boolean grounded = false;
            if (v.getY() < 0 && w.getBlockAt(next.getBlockX(), (int) Math.floor(next.getY() - half), next.getBlockZ()).getType().isSolid()) {
                next.setY(Math.floor(next.getY() - half) + 1 + half);
                if (Math.abs(v.getY()) > 0.12) KillFx.sound(next.toLocation(w), Sound.BLOCK_BONE_BLOCK_HIT, 0.9f, 1.3f);
                v.setY(-v.getY() * 0.35);
                v.setX(v.getX() * 0.7);
                v.setZ(v.getZ() * 0.7);
                grounded = true;
            }
            if (w.getBlockAt(next.getBlockX(), next.getBlockY(), pos.getBlockZ()).getType().isSolid()) { // wall (x)
                v.setX(-v.getX() * 0.4);
                next.setX(pos.getX());
            }
            if (w.getBlockAt(pos.getBlockX(), next.getBlockY(), next.getBlockZ()).getType().isSolid()) { // wall (z)
                v.setZ(-v.getZ() * 0.4);
                next.setZ(pos.getZ());
            }
            boolean moved = next.distanceSquared(pos) > 1.0E-6;
            pos.copy(next);
            // Tumble in the air, roll along the ground - both about the axis across its travel.
            Vector flat = v.clone().setY(0);
            double speed = flat.length();
            boolean airborne = !grounded && Math.abs(v.getY()) >= 0.05;
            if (speed > 1.0E-3) {
                Vector axis = new Vector(flat.getZ(), 0, -flat.getX()).normalize();
                float spin = (float) (airborne ? speed * 1.2 + 0.25 : speed / half);
                rot.premul(new Quaternionf().rotateAxis(spin, (float) axis.getX(), 0f, (float) axis.getZ()));
            }
            if (airborne) rot.premul(new Quaternionf().rotateAxis(wobbleSpeed, wobble.x, wobble.y, wobble.z));
            if (!moved && !airborne) return true; // settled: leave it lying there
            Location l = pos.toLocation(w);
            l.setYaw(0);
            l.setPitch(0);
            d.teleport(l);
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(1);
            d.setTransformationMatrix(pose(rot, middle, stood));
            if (age < 20 && age % 2 == 0) w.spawnParticle(Particle.SMOKE, l, 1, 0.05, 0.05, 0.05, 0.01);
            return true;
        });
    }

    /** The bone turned by {@code rot} about its own middle, with the middle at the display's position. */
    private static Matrix4f pose(Quaternionf rot, Vector3f middle, Matrix4f stood) {
        Vector3f back = new Vector3f(middle).negate().rotate(rot);
        return new Matrix4f().translation(back).rotate(rot).mul(stood);
    }
}
