package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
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
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Noob Seeking Missile (Tinman): the body looks up as one of Tinman's missiles screams in from high above, homes
 * in on it, and blows it into guts - gore chunks, bones, and their own armor flying everywhere.
 */
final class MissileKillEffect implements KillEffects.KillEffect {
    private static final Material[] GORE = {Material.NETHER_WART_BLOCK, Material.REDSTONE_BLOCK, Material.RED_CONCRETE, Material.PINK_TERRACOTTA};
    private static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.8f);
    private static final Particle.DustOptions BLOOD_DARK = new Particle.DustOptions(Color.fromRGB(90, 4, 8), 2.2f);
    private static final int FLIGHT_TICKS = 16;

    @Override
    public String id() {
        return "missile";
    }

    @Override
    public String displayName() {
        return "Noob Seeking Missile";
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        World world = at.getWorld();
        ArmorStand body = KillFx.body(victim, at, as -> {
            KillFx.stiff(as);
            as.setHeadPose(new EulerAngle(Math.toRadians(-55), 0, 0)); // looking up at it
            as.setRightArmPose(new EulerAngle(Math.toRadians(-70), 0, Math.toRadians(30))); // pointing
        });
        if (!KillFx.onSolid(at)) {
            Vector v = velocity.clone();
            if (v.length() > 1.0) v.normalize().multiply(1.0);
            body.setVelocity(v);
        }
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double a = r.nextDouble(0, Math.PI * 2);
        Location start = KillFx.chest(body).add(Math.cos(a) * 10, 22, Math.sin(a) * 10);
        ItemStack missile = ItemBuilder.from(Material.STONE).modelData("tinman", "punch", KillFx.ownerSkin("tinman")).build();
        Vector firstDir = KillFx.chest(body).toVector().subtract(start.toVector()).normalize();
        ItemDisplay rocket = world.spawn(start, ItemDisplay.class, d -> {
            KillFx.tag(d);
            d.setItemStack(missile);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.HEAD); // same as Tinman's ult missiles
            d.setTeleportDuration(1);
            d.setInterpolationDuration(1);
        });
        AbstractDisplayBuilder.follow(rocket, start, firstDir, 0);
        KillFx.sound(start, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 2.0f, 0.6f);
        KillFx.sound(KillFx.chest(body), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 2.0f); // lock-on beep

        new BukkitRunnable() {
            int age;
            Vector pos = start.toVector();

            @Override
            public void run() {
                age++;
                if (!body.isValid() || !rocket.isValid()) {
                    rocket.remove();
                    body.remove();
                    cancel();
                    return;
                }
                Vector target = KillFx.chest(body).toVector();
                Vector to = target.clone().subtract(pos);
                int left = Math.max(1, FLIGHT_TICKS - age);
                double dist = to.length();
                if (dist < 0.8 || age >= FLIGHT_TICKS + 10) {
                    explode(body);
                    rocket.remove();
                    body.remove();
                    cancel();
                    return;
                }
                Vector step = to.clone().multiply(1.0 / left);
                if (step.length() < 0.8) step.normalize().multiply(Math.min(0.8, dist));
                pos.add(step);
                Location l = pos.toLocation(world);
                // Nose always on the body.
                Vector facing = target.clone().subtract(pos);
                rocket.setInterpolationDelay(0);
                AbstractDisplayBuilder.follow(rocket, l, facing.lengthSquared() > 1.0E-6 ? facing : step, 0);
                world.spawnParticle(Particle.FLAME, l, 3, 0.05, 0.05, 0.05, 0.02);
                world.spawnParticle(Particle.LARGE_SMOKE, l, 2, 0.08, 0.08, 0.08, 0.01);
                world.spawnParticle(Particle.FIREWORK, l, 1, 0, 0, 0, 0.02);
                if (age % 4 == 0) KillFx.sound(KillFx.chest(body), Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.4f + age * 0.04f);
            }
        }.runTaskTimer(Heroes.getInstance(), 1L, 1L);
    }

    private static void explode(ArmorStand body) {
        World world = body.getWorld();
        Location mid = KillFx.chest(body);
        ModelKillEffects.craterBlast(mid, body.getLocation().getYaw());
        world.spawnParticle(Particle.EXPLOSION_EMITTER, mid, 1, 0, 0, 0, 0);
        world.spawnParticle(Particle.FLAME, mid, 40, 0.5, 0.5, 0.5, 0.15);
        world.spawnParticle(Particle.DUST, mid, 140, 1.0, 1.0, 1.0, 0, BLOOD);
        world.spawnParticle(Particle.DUST, mid, 80, 0.7, 0.8, 0.7, 0, BLOOD_DARK);
        world.spawnParticle(Particle.BLOCK, mid, 160, 0.6, 0.8, 0.6, 0.3, Material.REDSTONE_BLOCK.createBlockData());
        world.spawnParticle(Particle.BLOCK, mid, 80, 0.6, 0.8, 0.6, 0.3, Material.NETHER_WART_BLOCK.createBlockData());
        world.spawnParticle(Particle.LARGE_SMOKE, mid, 30, 0.6, 0.6, 0.6, 0.05);
        world.playSound(mid, "skullfire.explodegrenade", 2.5f, 0.9f);
        KillFx.sound(mid, Sound.ENTITY_GENERIC_EXPLODE, 2.0f, 0.8f);
        KillFx.sound(mid, Sound.ENTITY_SLIME_SQUISH, 1.5f, 0.5f);
        KillFx.sound(mid, Sound.ENTITY_SLIME_SQUISH, 1.2f, 0.8f);
        // Guts.
        KillFx.chunks(mid, 7, GORE, 0.22, 0.45, 0.75);
        List<ItemStack> bits = KillFx.stacks(Material.ROTTEN_FLESH, Material.BONE, Material.BEEF, Material.PORKCHOP,
                Material.BONE, Material.ROTTEN_FLESH, Material.MUTTON, Material.BONE);
        // ...and whatever they were wearing goes flying too.
        EntityEquipment eq = body.getEquipment();
        if (eq != null) {
            bits.add(eq.getHelmet());
            bits.add(eq.getChestplate());
            bits.add(eq.getLeggings());
            bits.add(eq.getBoots());
            bits.add(eq.getItemInMainHand());
        }
        KillFx.items(mid, bits, 0.7, 45L, Material.REDSTONE_BLOCK.createBlockData());
    }
}
