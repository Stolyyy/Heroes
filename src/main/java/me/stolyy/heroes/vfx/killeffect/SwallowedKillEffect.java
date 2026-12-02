package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.Heroes;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Swallowed (Voidcrawler): a hole of pure void tears open under the body. It reaches up for help, spinning slowly,
 * as it sinks into the dark - then the hole snaps shut.
 */
final class SwallowedKillEffect implements KillEffects.KillEffect {
    private static final int OPEN_TICKS = 8, SINK_TICKS = 34, CLOSE_TICKS = 6, MAX_FALL_TICKS = 60;
    private static final double SINK_PER_TICK = 0.075;

    @Override
    public String id() {
        return "swallowed";
    }

    @Override
    public String displayName() {
        return "Swallowed";
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        World world = at.getWorld();
        ArmorStand body = KillFx.body(victim, at, KillFx::reach);
        boolean startedOnGround = KillFx.onSolid(at);
        if (!startedOnGround) {
            Vector v = velocity.clone();
            if (v.length() > 1.0) v.normalize().multiply(1.0);
            body.setVelocity(v);
        }

        new BukkitRunnable() {
            int age, settled = -1, sunk;
            BlockDisplay rim, hole;

            @Override
            public void run() {
                age++;
                if (!body.isValid()) {
                    close();
                    cancel();
                    return;
                }
                if (settled < 0) { // a falling body lands first
                    if (body.isOnGround() || startedOnGround || age >= MAX_FALL_TICKS) {
                        settled = age;
                        open(body.getLocation());
                    }
                    return;
                }
                Location feet = body.getLocation();
                Location mid = feet.clone().add(0, 0.3, 0);
                world.spawnParticle(Particle.REVERSE_PORTAL, mid, 6, 0.7, 0.1, 0.7, 0.03);
                world.spawnParticle(Particle.PORTAL, KillFx.chest(body), 8, 0.4, 0.6, 0.4, 0.6);
                if (age % 3 == 0) world.spawnParticle(Particle.WITCH, mid, 2, 0.5, 0.05, 0.5, 0.01);
                if (age - settled < OPEN_TICKS) return;
                // Sink, spinning slowly.
                sunk++;
                Location next = feet.clone().subtract(0, SINK_PER_TICK, 0);
                next.setYaw(feet.getYaw() + 9);
                body.teleport(next);
                if (sunk % 8 == 0) KillFx.sound(mid, Sound.BLOCK_PORTAL_AMBIENT, 0.6f, 0.6f + sunk * 0.02f);
                if (sunk >= SINK_TICKS) {
                    body.remove();
                    KillFx.sound(mid, Sound.ENTITY_ENDERMAN_TELEPORT, 1.4f, 0.5f);
                    KillFx.sound(mid, Sound.BLOCK_END_PORTAL_FRAME_FILL, 1.2f, 0.6f);
                    world.spawnParticle(Particle.REVERSE_PORTAL, mid, 60, 0.6, 0.6, 0.6, 0.15);
                    close();
                    cancel();
                }
            }

            private void open(Location feet) {
                body.setGravity(false);
                Location spot = feet.clone();
                spot.setYaw(0);
                spot.setPitch(0);
                rim = disc(spot.clone().add(0, 0.01, 0), Material.CRYING_OBSIDIAN, 3.0f);
                hole = disc(spot.clone().add(0, 0.02, 0), Material.BLACK_CONCRETE, 2.3f);
                KillFx.sound(feet, Sound.BLOCK_END_PORTAL_SPAWN, 0.7f, 1.6f);
                KillFx.sound(feet, Sound.ENTITY_ENDERMAN_SCREAM, 0.6f, 0.5f);
            }

            /** A flat disc on the ground that tears open from nothing. */
            private BlockDisplay disc(Location at, Material m, float size) {
                BlockDisplay d = world.spawn(at, BlockDisplay.class, bd -> {
                    KillFx.tag(bd);
                    bd.setBlock(m.createBlockData());
                    bd.setBrightness(new Display.Brightness(4, 4));
                    bd.setTransformation(flat(0.02f));
                });
                org.bukkit.Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> {
                    if (!d.isValid()) return;
                    d.setInterpolationDelay(0);
                    d.setInterpolationDuration(OPEN_TICKS);
                    d.setTransformation(flat(size));
                }, 1L);
                return d;
            }

            private void close() {
                for (BlockDisplay d : new BlockDisplay[]{rim, hole}) {
                    if (d == null || !d.isValid()) continue;
                    d.setInterpolationDelay(0);
                    d.setInterpolationDuration(CLOSE_TICKS);
                    d.setTransformation(flat(0.02f));
                    org.bukkit.Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), d::remove, CLOSE_TICKS + 1L);
                }
            }
        }.runTaskTimer(Heroes.getInstance(), 1L, 1L);
    }

    /** A paper-thin square of {@code size}, centred on the display's spot, turned 45 degrees so it reads rounder. */
    private static Transformation flat(float size) {
        Quaternionf rot = new Quaternionf().rotateY((float) Math.toRadians(45));
        Vector3f half = rot.transform(new Vector3f(size / 2f, 0, size / 2f));
        return new Transformation(new Vector3f(-half.x, 0, -half.z), rot, new Vector3f(size, 0.01f, size), new Quaternionf());
    }
}
