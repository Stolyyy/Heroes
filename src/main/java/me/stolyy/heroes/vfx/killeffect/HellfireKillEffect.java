package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.Heroes;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;

/**
 * Hellfire (Skullfire): the body goes up in soul fire, slumped over, its armor charring black as it burns. Then it
 * collapses into ash, leaving a smoking skull on the ground.
 */
final class HellfireKillEffect implements KillEffects.KillEffect {
    private static final Material[] FIRE = {Material.SOUL_FIRE};
    private static final float[][] LAYOUT = {
            {0.00f, 0.45f, 0.00f, 0.95f},
            {0.25f, 0.30f, 0.20f, 0.70f},
            {-0.25f, 0.30f, -0.20f, 0.70f},
            {0.00f, 1.20f, 0.00f, 0.85f},
            {0.20f, 1.55f, -0.10f, 0.55f},
    };
    private static final int BURN_TICKS = 34, MAX_FALL_TICKS = 60, SKULL_TICKS = 50;

    @Override
    public String id() {
        return "hellfire";
    }

    @Override
    public String displayName() {
        return "Hellfire";
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        World world = at.getWorld();
        ArmorStand body = KillFx.body(victim, at, KillFx::slump);
        boolean startedOnGround = KillFx.onSolid(at);
        if (!startedOnGround) {
            Vector v = velocity.clone();
            if (v.length() > 1.0) v.normalize().multiply(1.0);
            body.setVelocity(v);
        }
        List<BlockDisplay> fire = KillFx.encase(body, LAYOUT, FIRE, 5, 0);
        Location mid = KillFx.chest(body);
        KillFx.sound(mid, Sound.ENTITY_BLAZE_SHOOT, 1.4f, 0.6f);
        KillFx.sound(mid, Sound.ITEM_FIRECHARGE_USE, 1.2f, 0.7f);
        KillFx.sound(mid, Sound.PARTICLE_SOUL_ESCAPE, 2.0f, 0.8f);

        new BukkitRunnable() {
            int age, settled = -1;

            @Override
            public void run() {
                age++;
                if (!body.isValid()) {
                    fire.forEach(Entity::remove);
                    cancel();
                    return;
                }
                Location m = KillFx.chest(body);
                world.spawnParticle(Particle.SOUL_FIRE_FLAME, m, 4, 0.3, 0.6, 0.3, 0.03);
                if (age % 2 == 0) world.spawnParticle(Particle.LARGE_SMOKE, m.clone().add(0, 0.8, 0), 1, 0.2, 0.1, 0.2, 0.02);
                if (age % 5 == 0) world.spawnParticle(Particle.SOUL, m, 1, 0.3, 0.5, 0.3, 0.02);
                if (age % 8 == 0) KillFx.sound(m, Sound.BLOCK_FIRE_AMBIENT, 1.2f, 0.8f);
                if (age % 6 == 0) char_(body);
                if (settled < 0) {
                    if (body.isOnGround() || startedOnGround || age >= MAX_FALL_TICKS) settled = age;
                    return;
                }
                if (age - settled >= BURN_TICKS) {
                    collapse(body);
                    body.remove();
                    fire.forEach(Entity::remove);
                    cancel();
                }
            }
        }.runTaskTimer(Heroes.getInstance(), 1L, 1L);
    }

    /** Darkens any dyed armor a step: it chars as it burns. */
    private static void char_(ArmorStand body) {
        EntityEquipment eq = body.getEquipment();
        if (eq == null) return;
        eq.setChestplate(darker(eq.getChestplate()));
        eq.setLeggings(darker(eq.getLeggings()));
        eq.setBoots(darker(eq.getBoots()));
    }

    private static ItemStack darker(ItemStack item) {
        if (item == null || !(item.getItemMeta() instanceof LeatherArmorMeta meta)) return item;
        Color c = meta.getColor();
        meta.setColor(Color.fromRGB((int) (c.getRed() * 0.78), (int) (c.getGreen() * 0.78), (int) (c.getBlue() * 0.78)));
        ItemStack out = item.clone();
        out.setItemMeta(meta);
        return out;
    }

    /** It falls to ash; a skull is left on the ground, smoking. */
    private static void collapse(ArmorStand body) {
        World world = body.getWorld();
        Location feet = body.getLocation();
        Location mid = KillFx.chest(body);
        world.spawnParticle(Particle.BLOCK, mid, 140, 0.4, 0.8, 0.4, 0.1, Material.GRAY_CONCRETE_POWDER.createBlockData());
        world.spawnParticle(Particle.BLOCK, mid, 80, 0.4, 0.8, 0.4, 0.1, Material.BLACK_CONCRETE_POWDER.createBlockData());
        world.spawnParticle(Particle.SOUL_FIRE_FLAME, mid, 50, 0.4, 0.8, 0.4, 0.12);
        world.spawnParticle(Particle.SOUL, mid, 12, 0.4, 0.6, 0.4, 0.05);
        world.spawnParticle(Particle.LARGE_SMOKE, mid, 30, 0.4, 0.8, 0.4, 0.04);
        KillFx.sound(mid, Sound.BLOCK_SAND_BREAK, 1.6f, 0.6f);
        KillFx.sound(mid, Sound.BLOCK_FIRE_EXTINGUISH, 1.2f, 0.7f);
        KillFx.sound(mid, Sound.ENTITY_WITHER_SKELETON_DEATH, 0.8f, 1.3f);
        KillFx.chunks(mid, 4, new Material[]{Material.BLACK_CONCRETE_POWDER, Material.GRAY_CONCRETE_POWDER, Material.SOUL_SOIL}, 0.18, 0.3, 0.3);

        Location skullAt = feet.clone().add(0, 0.22, 0);
        skullAt.setPitch(0);
        ItemDisplay skull = world.spawn(skullAt, ItemDisplay.class, d -> {
            KillFx.tag(d);
            d.setItemStack(new ItemStack(Material.SKELETON_SKULL));
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf().rotateX((float) Math.toRadians(-12)),
                    new Vector3f(0.7f, 0.7f, 0.7f), new Quaternionf()));
        });
        new BukkitRunnable() {
            int age;

            @Override
            public void run() {
                age++;
                if (!skull.isValid()) {
                    cancel();
                    return;
                }
                Location top = skull.getLocation().add(0, 0.3, 0);
                if (age % 2 == 0) world.spawnParticle(Particle.SMOKE, top, 2, 0.08, 0.02, 0.08, 0.02);
                if (age % 4 == 0) world.spawnParticle(Particle.SOUL_FIRE_FLAME, top, 1, 0.1, 0.02, 0.1, 0.01);
                if (age == SKULL_TICKS) { // crumbles too
                    skull.setInterpolationDelay(0);
                    skull.setInterpolationDuration(8);
                    skull.setTransformation(new Transformation(new Vector3f(0, -0.2f, 0), new Quaternionf(),
                            new Vector3f(0.01f, 0.01f, 0.01f), new Quaternionf()));
                    world.spawnParticle(Particle.BLOCK, top, 20, 0.15, 0.1, 0.15, 0, Material.BONE_BLOCK.createBlockData());
                    KillFx.sound(top, Sound.ENTITY_SKELETON_HURT, 0.6f, 1.6f);
                }
                if (age >= SKULL_TICKS + 9) {
                    skull.remove();
                    cancel();
                }
            }
        }.runTaskTimer(Heroes.getInstance(), 1L, 1L);
    }
}
