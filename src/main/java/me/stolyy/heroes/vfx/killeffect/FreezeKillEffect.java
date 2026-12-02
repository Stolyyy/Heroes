package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.Heroes;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.List;

/**
 * Freeze (Cryomancer): the body is encased in ice that grows around it. It has gravity - kill someone in the air
 * and the frozen body falls - and it shatters a second after it's on the ground (straight away when a falling one
 * hits the ground).
 */
final class FreezeKillEffect implements KillEffects.KillEffect {
    private static final Material[] ICE = {Material.ICE, Material.PACKED_ICE, Material.ICE, Material.BLUE_ICE};
    /** Ice around the body: x, y, z from the feet, and size. */
    private static final float[][] LAYOUT = {
            {0.00f, 0.25f, 0.00f, 0.80f},
            {0.15f, 0.70f, -0.10f, 0.75f},
            {-0.15f, 0.75f, 0.12f, 0.70f},
            {0.00f, 1.15f, 0.00f, 0.80f},
            {0.25f, 1.25f, 0.20f, 0.55f},
            {-0.25f, 1.30f, -0.20f, 0.55f},
            {0.00f, 1.65f, 0.00f, 0.70f},
            {0.30f, 0.35f, -0.25f, 0.50f},
            {-0.30f, 0.40f, 0.25f, 0.50f},
    };
    private static final int GROW_TICKS = 8;
    private static final int HOLD_TICKS = 20;      // on the ground this long, then it shatters
    private static final int MIN_FALL_TICKS = 6;   // a falling body can't shatter before the ice is mostly grown
    private static final int MAX_TICKS = 20 * 6;

    @Override
    public String id() {
        return "freeze";
    }

    @Override
    public String displayName() {
        return "Freeze";
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        World world = at.getWorld();
        ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
        boolean startedOnGround = KillFx.onSolid(at);
        Vector v = velocity.clone();
        if (v.length() > 1.2) v.normalize().multiply(1.2);
        if (!startedOnGround) body.setVelocity(v);
        List<BlockDisplay> ice = KillFx.encase(body, LAYOUT, ICE, GROW_TICKS, 25);

        Location mid = KillFx.chest(body);
        KillFx.sound(mid, Sound.BLOCK_POWDER_SNOW_PLACE, 1.2f, 0.8f);
        KillFx.sound(mid, Sound.ENTITY_PLAYER_HURT_FREEZE, 1.0f, 0.9f);
        KillFx.sound(mid, Sound.BLOCK_GLASS_PLACE, 1.0f, 1.4f);
        world.spawnParticle(Particle.SNOWFLAKE, mid, 30, 0.4, 0.8, 0.4, 0.05);

        new BukkitRunnable() {
            int age, groundedFor;

            @Override
            public void run() {
                age++;
                if (!body.isValid()) {
                    ice.forEach(Entity::remove);
                    cancel();
                    return;
                }
                if (age % 3 == 0) world.spawnParticle(Particle.SNOWFLAKE, KillFx.chest(body), 2, 0.35, 0.6, 0.35, 0.01);
                boolean onGround = body.isOnGround();
                groundedFor = onGround ? groundedFor + 1 : 0;
                boolean landedFromFall = !startedOnGround && onGround && age >= MIN_FALL_TICKS;
                boolean held = onGround && groundedFor >= HOLD_TICKS;
                boolean lost = body.getLocation().getY() < world.getMinHeight();
                if (landedFromFall || held || age >= MAX_TICKS || lost) {
                    if (!lost) shatter(body.getLocation(), landedFromFall);
                    body.remove();
                    ice.forEach(Entity::remove);
                    cancel();
                }
            }
        }.runTaskTimer(Heroes.getInstance(), 1L, 1L);
    }

    /** The ice bursts: real chunks flying out, ice dust everywhere, the crack. */
    private static void shatter(Location feet, boolean hard) {
        World world = feet.getWorld();
        Location mid = feet.clone().add(0, 0.9, 0);
        world.spawnParticle(Particle.BLOCK, mid, 300, 0.7, 1.0, 0.7, 0.25, Material.ICE.createBlockData());
        world.spawnParticle(Particle.BLOCK, mid, 150, 0.7, 1.0, 0.7, 0.25, Material.PACKED_ICE.createBlockData());
        world.spawnParticle(Particle.BLOCK, mid, 80, 0.6, 0.9, 0.6, 0.25, Material.BLUE_ICE.createBlockData());
        world.spawnParticle(Particle.SNOWFLAKE, mid, 90, 0.9, 1.0, 0.9, 0.25);
        world.spawnParticle(Particle.CLOUD, feet.clone().add(0, 0.2, 0), 25, 0.8, 0.1, 0.8, 0.08);
        world.spawnParticle(Particle.ITEM_SNOWBALL, mid, 40, 0.6, 0.8, 0.6, 0.3);
        KillFx.sound(mid, Sound.BLOCK_GLASS_BREAK, 2.0f, 0.6f);
        KillFx.sound(mid, Sound.BLOCK_GLASS_BREAK, 1.6f, 1.0f);
        KillFx.sound(mid, Sound.BLOCK_GLASS_BREAK, 1.2f, 1.4f);
        KillFx.sound(mid, Sound.BLOCK_AMETHYST_BLOCK_BREAK, 1.4f, 1.5f);
        KillFx.sound(mid, Sound.ENTITY_PLAYER_HURT_FREEZE, 1.2f, 0.6f);
        KillFx.sound(mid, Sound.ENTITY_GENERIC_EXPLODE, 0.5f, 1.8f);
        double power = hard ? 0.6 : 0.45;
        KillFx.chunks(mid, 5, ICE, 0.35, 0.6, power);
        KillFx.items(mid, KillFx.stacks(Material.ICE, Material.PACKED_ICE, Material.BLUE_ICE, Material.ICE,
                Material.PACKED_ICE, Material.ICE, Material.BLUE_ICE, Material.ICE, Material.PACKED_ICE, Material.ICE,
                Material.ICE, Material.BLUE_ICE), power, 30L, Material.ICE.createBlockData());
    }
}
