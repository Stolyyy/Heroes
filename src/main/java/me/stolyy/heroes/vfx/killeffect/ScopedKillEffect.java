package me.stolyy.heroes.vfx.killeffect;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Scoped (Railgunner): a scope glints far off and a red laser dot wanders onto their forehead and locks on. Crack -
 * a rail slug takes their head clean off. The head goes spinning away (and bounces), the neck spurts, and the
 * headless body stands there a second before its knees give out.
 */
final class ScopedKillEffect implements KillEffects.KillEffect {
    private static final int AIM = 20, STAND = 18, CRUMPLE = 6, LINGER = 16;
    private static final double HEAD_Y = 1.75;
    private static final Particle.DustOptions LASER = new Particle.DustOptions(Color.fromRGB(255, 30, 30), 0.7f);
    private static final Particle.DustOptions DOT = new Particle.DustOptions(Color.fromRGB(255, 20, 20), 1.1f);
    private static final Particle.DustOptions RAIL = new Particle.DustOptions(Color.fromRGB(90, 230, 255), 1.3f);
    private static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.4f);

    @Override
    public String id() {
        return "scoped";
    }

    @Override
    public String displayName() {
        return "Scoped";
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
        KillFx.afterLanding(body, at, velocity, 60, this::aim);
    }

    private void aim(ArmorStand body) {
        World w = body.getWorld();
        Location feet = body.getLocation();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double a = r.nextDouble(0, Math.PI * 2);
        Location sniper = feet.clone().add(Math.cos(a) * 26, 7, Math.sin(a) * 26);
        Location head = feet.clone().add(0, HEAD_Y, 0);
        Vector shot = head.toVector().subtract(sniper.toVector()).normalize();
        KillFx.sound(head, Sound.BLOCK_BEACON_POWER_SELECT, 0.6f, 2.0f);

        KillFx.loop(age -> {
            if (!body.isValid()) return false;
            if (age <= AIM) {
                // The dot wanders, then settles on the forehead.
                double wander = 0.6 * (1 - age / (double) AIM);
                Location dot = head.clone().add(r.nextGaussian() * wander, r.nextGaussian() * wander * 0.6, r.nextGaussian() * wander)
                        .subtract(shot.clone().multiply(0.3));
                w.spawnParticle(Particle.DUST, dot, 1, 0, 0, 0, 0, DOT);
                if (age % 2 == 0) { // the faint laser line back to the scope
                    Vector seg = dot.toVector().subtract(sniper.toVector());
                    double len = seg.length();
                    seg.normalize();
                    for (double s = 2; s < len; s += 1.2) w.spawnParticle(Particle.DUST, sniper.clone().add(seg.clone().multiply(s)), 1, 0, 0, 0, 0, LASER, true);
                }
                if (age % 5 == 0) w.spawnParticle(Particle.END_ROD, sniper, 4, 0.1, 0.1, 0.1, 0.02, null, true); // the glint
                if (age % 4 == 0) KillFx.sound(head, Sound.BLOCK_NOTE_BLOCK_BIT, 0.6f, 1.0f + age * 0.05f);
                if (age == AIM) fire(body, sniper, head, shot);
                return true;
            }
            int since = age - AIM;
            Location neck = body.getLocation().add(0, 1.45, 0);
            if (since < STAND) { // stands there, headless, spurting
                w.spawnParticle(Particle.DUST, neck, 4, 0.05, 0.05, 0.05, 0, BLOOD);
                w.spawnParticle(Particle.FALLING_DUST, neck.clone().add(0, 0.1, 0), 1, 0.08, 0.05, 0.08, 0, Material.RED_CONCRETE.createBlockData());
                if (since == 6) body.setRightArmPose(new EulerAngle(Math.toRadians(-10), 0, Math.toRadians(12))); // a twitch
                return true;
            }
            if (since < STAND + CRUMPLE) { // knees give out
                double t = (since - STAND + 1) / (double) CRUMPLE;
                body.setRightLegPose(new EulerAngle(Math.toRadians(-80 * t), 0, Math.toRadians(6)));
                body.setLeftLegPose(new EulerAngle(Math.toRadians(-80 * t), 0, Math.toRadians(-6)));
                body.setBodyPose(new EulerAngle(Math.toRadians(25 * t), 0, 0));
                body.setRightArmPose(new EulerAngle(Math.toRadians(-15 * t), 0, Math.toRadians(8)));
                body.setLeftArmPose(new EulerAngle(Math.toRadians(-15 * t), 0, Math.toRadians(-8)));
                Location l = body.getLocation();
                l.setY(feet.getY() - 0.55 * t);
                body.setGravity(false);
                body.teleport(l);
                if (since == STAND) KillFx.sound(l, Sound.ENTITY_ARMOR_STAND_FALL, 1.2f, 0.7f);
                return true;
            }
            if (since < STAND + CRUMPLE + LINGER) return true;
            w.spawnParticle(Particle.CLOUD, KillFx.chest(body), 12, 0.3, 0.4, 0.3, 0.02);
            body.remove();
            return false;
        });
    }

    /** Crack: the slug, the rail trail, and the head off. */
    private void fire(ArmorStand body, Location sniper, Location head, Vector shot) {
        World w = body.getWorld();
        // The rail: from the scope, through the head, and on past it.
        Vector seg = head.toVector().subtract(sniper.toVector());
        double len = seg.length() + 8;
        for (double s = 0; s < len; s += 0.4) w.spawnParticle(Particle.DUST, sniper.clone().add(shot.clone().multiply(s)), 1, 0, 0, 0, 0, RAIL, true);
        w.spawnParticle(Particle.FLASH, head, 1, 0, 0, 0, 0, Color.WHITE);
        w.spawnParticle(Particle.DUST, head, 50, 0.25, 0.25, 0.25, 0, BLOOD);
        w.spawnParticle(Particle.BLOCK, head, 30, 0.2, 0.2, 0.2, 0.2, Material.REDSTONE_BLOCK.createBlockData());
        w.playSound(sniper, "generalcluck.bazookafire", 2.5f, 1.4f);
        w.playSound(head, "generalcluck.bazookafire", 1.5f, 1.4f);
        KillFx.sound(head, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.6f, 2.0f); // the headshot ding
        KillFx.sound(head, Sound.ENTITY_ARROW_HIT_PLAYER, 1.4f, 0.8f);
        KillFx.sound(head, Sound.ENTITY_SLIME_SQUISH, 1.4f, 0.8f);

        EntityEquipment eq = body.getEquipment();
        ItemStack helmet = eq != null ? eq.getHelmet() : null;
        if (eq != null) eq.setHelmet(null);
        KillFx.looseHead(head, helmet, shot.clone().setY(0).normalize().multiply(0.55).setY(0.45), 55);
    }
}
