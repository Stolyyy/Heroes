package me.stolyy.heroes.vfx.killeffect;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Soul Burst (Bug): the body seizes up and cracks like a shell - black void goo bleeds out of the cracks and pools
 * under it - then it bursts, and a white soul orb floats up out of the puddle and fades.
 */
final class SoulBurstKillEffect extends AbstractKillEffect {
    private static final int SEIZE = 24, BURST = SEIZE, RISE = 40;
    private static final Particle.DustOptions VOID = new Particle.DustOptions(Color.fromRGB(8, 6, 12), 1.6f);
    private static final Particle.DustOptions VOID_SMALL = new Particle.DustOptions(Color.fromRGB(14, 10, 20), 1.0f);
    private static final Particle.DustOptions SOUL = new Particle.DustOptions(Color.fromRGB(245, 245, 255), 1.4f);

    SoulBurstKillEffect() {
        super("soulburst", "Soul Burst");
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
        KillFx.afterLanding(body, at, velocity, 60, this::burst);
    }

    private void burst(ArmorStand body) {
        World w = body.getWorld();
        Location feet = body.getLocation();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double[] pool = {0.2};
        Runnable cleanup = () -> {
            if (body.isValid()) body.remove();
        };
        KillFx.loop(w, age -> {
            if (age < SEIZE && body.isValid()) {
                // Seizing: twitching, arms out, shaking harder; cracks leak goo.
                double k = age / (double) SEIZE;
                body.setGravity(false);
                Location b = feet.clone().add(r.nextGaussian() * 0.04 * k, 0, r.nextGaussian() * 0.04 * k);
                b.setYaw(feet.getYaw());
                body.teleport(b);
                body.setHeadPose(new EulerAngle(Math.toRadians(-30 * k + r.nextGaussian() * 8), Math.toRadians(r.nextGaussian() * 10), 0));
                body.setRightArmPose(new EulerAngle(Math.toRadians(-20 - 40 * k), 0, Math.toRadians(40 * k)));
                body.setLeftArmPose(new EulerAngle(Math.toRadians(-20 - 40 * k), 0, Math.toRadians(-40 * k)));
                Location chest = KillFx.chest(body);
                int leaks = 1 + (int) (k * 5);
                w.spawnParticle(Particle.DUST, chest, leaks, 0.22, 0.45, 0.22, 0, VOID);
                w.spawnParticle(Particle.FALLING_DUST, chest, leaks, 0.2, 0.4, 0.2, 0, Material.BLACK_CONCRETE.createBlockData());
                if (age % 6 == 0) {
                    KillFx.sound(chest, Sound.BLOCK_DEEPSLATE_TILES_BREAK, 1.0f, 0.6f + (float) k * 0.6f);
                    w.spawnParticle(Particle.BLOCK, chest, 6, 0.2, 0.4, 0.2, Material.BONE_BLOCK.createBlockData()); // shell flakes
                }
                if (age % 4 == 0) KillFx.sound(chest, Sound.BLOCK_HONEY_BLOCK_SLIDE, 0.6f, 0.5f);
                pool[0] = 0.2 + 1.0 * k;
            }
            if (age == BURST) {
                Location chest = body.isValid() ? KillFx.chest(body) : feet.clone().add(0, 1, 0);
                // The shell bursts: flakes and a splash of void.
                w.spawnParticle(Particle.BLOCK, chest, 40, 0.3, 0.5, 0.3, Material.BONE_BLOCK.createBlockData());
                w.spawnParticle(Particle.DUST, chest, 50, 0.5, 0.6, 0.5, 0, VOID);
                w.spawnParticle(Particle.SQUID_INK, chest, 25, 0.3, 0.4, 0.3, 0.12);
                KillFx.sound(chest, Sound.ENTITY_TURTLE_EGG_CRACK, 1.4f, 0.6f);
                KillFx.sound(chest, Sound.ENTITY_SLIME_SQUISH, 1.2f, 0.5f);
                KillFx.sound(chest, Sound.BLOCK_SCULK_SHRIEKER_SHRIEK, 0.5f, 1.6f);
                if (body.isValid()) body.remove();
                pool[0] = 1.5;
            }
            // The puddle of void goo, swelling while it bleeds, then drying up.
            if (age % 2 == 0) {
                double rad = age <= BURST ? pool[0] : pool[0] * Math.max(0, 1 - (age - BURST) / (double) (RISE + 10));
                int pts = (int) (rad * rad * 14);
                for (int i = 0; i < pts; i++) {
                    double a = r.nextDouble(Math.PI * 2), d = Math.sqrt(r.nextDouble()) * rad;
                    w.spawnParticle(Particle.DUST, feet.clone().add(Math.cos(a) * d, 0.05, Math.sin(a) * d), 1, 0, 0, 0, 0,
                            d > rad * 0.75 ? VOID_SMALL : VOID);
                }
            }
            if (age > BURST && age <= BURST + RISE) {
                // The soul: a white orb rising out of the goo, glowing, fading near the top.
                int t = age - BURST;
                double f = t / (double) RISE;
                Location orb = feet.clone().add(Math.sin(t * 0.25) * 0.15, 0.6 + 3.2 * (1 - Math.pow(1 - f, 2)), Math.cos(t * 0.25) * 0.15);
                double size = 0.28 * (1 - f * 0.6);
                int n = f < 0.8 ? 14 : 6;
                for (int i = 0; i < n; i++) {
                    Vector p = new Vector(r.nextGaussian(), r.nextGaussian(), r.nextGaussian());
                    if (p.lengthSquared() < 1.0E-6) p = new Vector(0, 1, 0);
                    p.normalize().multiply(size * Math.cbrt(r.nextDouble()));
                    w.spawnParticle(Particle.DUST, orb.clone().add(p), 1, 0, 0, 0, 0, SOUL);
                }
                w.spawnParticle(Particle.END_ROD, orb, 1, 0.1, 0.1, 0.1, 0.01);
                if (t % 3 == 0) w.spawnParticle(Particle.DUST, orb.clone().subtract(0, 0.35, 0), 1, 0.05, 0.05, 0.05, 0, VOID_SMALL); // goo dripping off it
                if (t == 1) KillFx.sound(orb, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.2f, 1.4f);
                if (t == RISE) {
                    w.spawnParticle(Particle.END_ROD, orb, 20, 0.2, 0.2, 0.2, 0.08);
                    w.spawnParticle(Particle.FLASH, orb, 1, 0, 0, 0, 0, Color.WHITE);
                    KillFx.sound(orb, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.4f, 1.8f);
                }
            }
            return age < BURST + RISE + 10;
        }, cleanup);
    }
}
