package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Sentry (Punishgers): a minigun turret drops in beside them and opens fire. Every shot jolts the body, and the
 * stream juggles it up into the air for a couple of seconds, twitching with each hit. Then the barrels spin down,
 * smoking, and the body drops.
 *
 * <p>All block displays: a plate-and-post stand, the gun body, and a six-barrel cluster that spins about its own axis.
 */
final class TurretKillEffect extends AbstractKillEffect {
    private static final int DEPLOY = 10, SPIN_UP = 8, FIRE = 50, LINGER = 28;
    private static final float BARREL_LENGTH = 1.15f;                         // blocks
    private static final float BARREL_START = 0.12f;                          // in front of the receiver
    private static final double PIVOT_HEIGHT = 1.25;
    private static final Particle.DustOptions TRACER = new Particle.DustOptions(Color.fromRGB(255, 220, 120), 0.6f);
    private static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.2f);

    TurretKillEffect() {
        super("sentry", "Sentry");
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
        open(body); // no waiting for them to land: an airborne kill gets held up there and shot from below
    }

    /** The gun's body, in its own frame: +Z is where the barrel points, the pivot at the origin. */
    private static KillFx.Rig gunBody() {
        return new KillFx.Rig()
                .part(Material.POLISHED_BLACKSTONE, -0.22f, -0.2f, -0.7f, 0.44f, 0.4f, 0.82f)        // receiver
                .part(Material.BLACK_CONCRETE, -0.05f, 0.2f, -0.55f, 0.1f, 0.14f, 0.55f)            // top handle
                .part(Material.GREEN_TERRACOTTA, 0.22f, -0.34f, -0.55f, 0.36f, 0.36f, 0.48f)        // ammo box
                .part(Material.GOLD_BLOCK, 0.18f, -0.06f, -0.28f, 0.1f, 0.06f, 0.24f)               // belt feeding in
                .part(Material.BLACK_CONCRETE, -0.2f, -0.16f, -0.86f, 0.08f, 0.3f, 0.12f)           // rear grip
                .part(Material.BLACK_CONCRETE, 0.12f, -0.16f, -0.86f, 0.08f, 0.3f, 0.12f)           // rear grip
                .part(Material.IRON_BLOCK, -0.18f, -0.18f, 0.08f, 0.36f, 0.36f, 0.1f);              // barrel collar
    }

    /**
     * The spinning barrel cluster, in its own frame: the spin axis is the Z axis through the origin, so turning the
     * whole rig about Z rolls it in place. Six barrels in a ring, a spindle, and three clamp plates.
     */
    private static KillFx.Rig barrels() {
        KillFx.Rig rig = new KillFx.Rig();
        float z0 = BARREL_START, r = 0.11f, w = 0.07f;
        for (int i = 0; i < 6; i++) {
            double a = i * Math.PI / 3;
            rig.part(Material.GRAY_CONCRETE, (float) (Math.cos(a) * r) - w / 2, (float) (Math.sin(a) * r) - w / 2, z0, w, w, BARREL_LENGTH);
        }
        rig.part(Material.BLACK_CONCRETE, -0.04f, -0.04f, z0, 0.08f, 0.08f, BARREL_LENGTH - 0.05f); // spindle
        for (float at : new float[]{0.12f, BARREL_LENGTH * 0.55f, BARREL_LENGTH - 0.1f}) {
            rig.part(Material.POLISHED_BLACKSTONE, -0.17f, -0.17f, z0 + at, 0.34f, 0.34f, 0.07f); // clamps
        }
        return rig;
    }

    private static Quaternionf spun(Quaternionf aim, double spin) {
        return new Quaternionf(aim).rotateZ((float) spin);
    }

    private void open(ArmorStand body) {
        World w = body.getWorld();
        Location held = body.getLocation();
        Location feet = ground(held); // the spot under them
        body.setGravity(false); // hang where they died until the turret starts carrying them
        body.setVelocity(new Vector());
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double a = r.nextDouble(0, Math.PI * 2);
        Vector out = new Vector(Math.cos(a), 0, Math.sin(a));
        Location side = feet.clone().add(out.clone().multiply(4.5));
        Location base = ground(side.clone().add(0, Math.max(1, held.getY() - feet.getY()), 0)); // the turret's spot, on the ground
        Location pivot = base.clone().add(0, PIVOT_HEIGHT, 0);
        float postTop = (float) PIVOT_HEIGHT - 0.2f; // the receiver's underside
        KillFx.Rig tripod = new KillFx.Rig() // a heavy plate and one post, straight up into the gun
                .part(Material.BLACK_CONCRETE, -0.4f, 0, -0.4f, 0.8f, 0.14f, 0.8f)
                .part(Material.GRAY_CONCRETE, -0.11f, 0.14f, -0.11f, 0.22f, postTop - 0.14f, 0.22f);
        KillFx.Rig gun = gunBody();
        Vector startDir = out.clone().multiply(-1);
        Quaternionf startAim = AbstractDisplayBuilder.calculateRotation(startDir);
        tripod.spawn(base.clone().add(0, 8, 0), new Quaternionf());
        gun.spawn(pivot.clone().add(0, 8, 0), startAim);
        KillFx.Rig barrel = barrels().spawn(pivot.clone().add(0, 8, 0), startAim);
        KillFx.sound(base, Sound.ITEM_ARMOR_EQUIP_NETHERITE, 1.4f, 0.6f);
        double[] y = {held.getY() - feet.getY()}, push = {0}, spin = {0}, spinSpeed = {0};
        Runnable cleanup = () -> {
            tripod.remove();
            gun.remove();
            barrel.remove();
            if (body.isValid()) body.remove();
        };
        KillFx.loop(w, age -> {
            if (!barrel.alive()) {
                cleanup.run();
                return false;
            }
            if (age <= DEPLOY) { // it drops in and plants itself
                double t = age / (double) DEPLOY;
                double drop = 8 * (1 - t) * (1 - t);
                tripod.place(base.clone().add(0, drop, 0), new Quaternionf(), 1f);
                gun.place(pivot.clone().add(0, drop, 0), startAim, 1f);
                barrel.place(pivot.clone().add(0, drop, 0), startAim, 1f);
                if (age == DEPLOY) {
                    w.spawnParticle(Particle.BLOCK, base, 20, 0.5, 0.1, 0.5, 0.1, KillFx.groundBlockData(base.clone().subtract(0, 0.5, 0)));
                    KillFx.sound(base, Sound.BLOCK_ANVIL_PLACE, 1.2f, 1.2f);
                    KillFx.sound(base, Sound.BLOCK_PISTON_EXTEND, 1.2f, 0.8f);
                }
                return true;
            }
            int t = age - DEPLOY;
            Location chest = body.isValid() ? KillFx.chest(body) : feet.clone().add(0, 1.1, 0);
            Vector dir = chest.toVector().subtract(pivot.toVector()).normalize();
            Quaternionf aim = AbstractDisplayBuilder.calculateRotation(dir);
            // The barrels: spin up, hold at full speed while firing, wind down after.
            // (under 60 degrees a tick, or the six barrels strobe backwards like a wagon wheel)
            if (t <= SPIN_UP) spinSpeed[0] = 0.5 * t / SPIN_UP;
            else if (t > SPIN_UP + FIRE) spinSpeed[0] = Math.max(0, spinSpeed[0] - 0.03);
            spin[0] += spinSpeed[0];
            if (t == 1) KillFx.sound(pivot, Sound.BLOCK_PISTON_CONTRACT, 1.0f, 1.6f); // the whir starting
            gun.place(pivot, aim, 1f); // tracks them as they rise
            barrel.place(pivot, spun(aim, spin[0]), 1f);
            int f = t - SPIN_UP;
            if (f >= 0 && f <= FIRE) {
                if (f % 2 == 0) shoot(w, pivot, dir, chest, r, f);
                if (body.isValid()) { // carried: every shot bumps them higher, a little sag between - all the way up
                    y[0] = Math.max(0, y[0] + (f % 2 == 0 ? 0.24 : -0.05));
                    push[0] = Math.min(2.5, push[0] + 0.035);
                    Location b = feet.clone().add(out.clone().multiply(-push[0])).add(0, y[0], 0);
                    b.setYaw(feet.getYaw() + (float) r.nextGaussian() * 6);
                    body.setGravity(false);
                    body.teleport(b);
                    if (f % 2 == 0) twitch(body, r);
                }
                if (f == FIRE) { // spin down
                    KillFx.sound(pivot, Sound.BLOCK_PISTON_CONTRACT, 1.2f, 0.6f);
                    KillFx.sound(pivot, Sound.BLOCK_FIRE_EXTINGUISH, 1.0f, 1.2f);
                    if (body.isValid()) body.setGravity(true); // and down they go
                }
                return true;
            }
            if (f > FIRE) {
                if ((f - FIRE) % 3 == 0) w.spawnParticle(Particle.SMOKE, muzzle(pivot, dir), 2, 0.05, 0.05, 0.05, 0.02);
                // they drop - and vanish in a puff the moment they hit the ground
                if (body.isValid() && f - FIRE > 2 && (body.isOnGround() || f - FIRE > 40)) {
                    KillFx.sound(body.getLocation(), Sound.ENTITY_ARMOR_STAND_FALL, 1.4f, 0.6f);
                    w.spawnParticle(Particle.CLOUD, KillFx.chest(body), 14, 0.3, 0.4, 0.3, 0.03);
                    body.remove();
                }
                if (f >= FIRE + LINGER && !body.isValid()) {
                    tripod.shrinkAway(6);
                    gun.shrinkAway(6);
                    barrel.shrinkAway(6);
                    return false;
                }
            }
            return true;
        }, cleanup);
    }

    /** The first solid ground under {@code from} (within 40 blocks), or {@code from} itself if there is none. */
    private static Location ground(Location from) {
        RayTraceResult hit = from.getWorld().rayTraceBlocks(from.clone().add(0, 0.1, 0), new Vector(0, -1, 0), 40,
                FluidCollisionMode.NEVER, true);
        if (hit == null) return from.clone();
        Location g = from.clone();
        g.setY(hit.getHitPosition().getY());
        return g;
    }

    private static Location muzzle(Location pivot, Vector dir) {
        return pivot.clone().add(dir.clone().multiply(BARREL_START + BARREL_LENGTH + 0.05));
    }

    /** One burst: muzzle flash, a tracer to them, the hit, and a casing kicked out. */
    private static void shoot(World w, Location pivot, Vector dir, Location chest, ThreadLocalRandom r, int t) {
        Location muzzle = muzzle(pivot, dir);
        w.spawnParticle(Particle.FLAME, muzzle, 2, 0.05, 0.05, 0.05, 0.02);
        w.spawnParticle(Particle.SMOKE, muzzle, 1, 0.05, 0.05, 0.05, 0.01);
        if (t % 4 == 0) w.spawnParticle(Particle.FLASH, muzzle, 1, 0, 0, 0, 0, Color.fromRGB(255, 220, 150));
        Location hit = chest.clone().add(r.nextGaussian() * 0.2, r.nextGaussian() * 0.35, r.nextGaussian() * 0.2);
        Vector seg = hit.toVector().subtract(muzzle.toVector());
        double len = seg.length();
        seg.normalize();
        for (double s = 0; s < len; s += 0.5) w.spawnParticle(Particle.DUST, muzzle.clone().add(seg.clone().multiply(s)), 1, 0, 0, 0, 0, TRACER);
        w.spawnParticle(Particle.DUST, hit, 4, 0.05, 0.05, 0.05, 0, BLOOD);
        w.spawnParticle(Particle.CRIT, hit, 2, 0.05, 0.05, 0.05, 0.1);
        w.playSound(muzzle, "punishgers.carbineshot", 1.2f, (float) r.nextDouble(0.9, 1.1));
        if (t % 3 == 0) KillFx.sound(hit, Sound.ENTITY_ARROW_HIT_PLAYER, 0.8f, (float) r.nextDouble(0.8, 1.3));
        if (t % 6 == 0) KillFx.items(pivot, List.of(new ItemStack(Material.GOLD_NUGGET)), 0.08, 30L, null); // a spent casing
    }

    /** A jolt with every hit. */
    private static void twitch(ArmorStand body, ThreadLocalRandom r) {
        body.setHeadPose(new EulerAngle(Math.toRadians(r.nextDouble(-40, 30)), Math.toRadians(r.nextDouble(-30, 30)), 0));
        body.setBodyPose(new EulerAngle(Math.toRadians(r.nextDouble(-15, 15)), 0, Math.toRadians(r.nextDouble(-10, 10))));
        body.setRightArmPose(new EulerAngle(Math.toRadians(r.nextDouble(-160, 20)), 0, Math.toRadians(r.nextDouble(0, 60))));
        body.setLeftArmPose(new EulerAngle(Math.toRadians(r.nextDouble(-160, 20)), 0, Math.toRadians(-r.nextDouble(0, 60))));
        body.setRightLegPose(new EulerAngle(Math.toRadians(r.nextDouble(-50, 40)), 0, Math.toRadians(r.nextDouble(0, 20))));
        body.setLeftLegPose(new EulerAngle(Math.toRadians(r.nextDouble(-50, 40)), 0, Math.toRadians(-r.nextDouble(0, 20))));
    }
}
