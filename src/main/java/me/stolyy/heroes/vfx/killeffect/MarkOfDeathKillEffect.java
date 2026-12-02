package me.stolyy.heroes.vfx.killeffect;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;

/**
 * Mark of Death (Voidcrawler): the Khan's RPG Klasses Rogue "Mark of Death", played without ModelEngine
 * ({@link BbAnimation}). Same order as the rogue skill: the mark lands on them, something vanishes in smoke nearby,
 * the indicator locks on - then the mark detonates and they burst in a bloody explosion.
 */
final class MarkOfDeathKillEffect implements KillEffects.KillEffect {
    private static final int VANISH = 9, LOCK = 11, DETONATE = 26, END = DETONATE + 26;
    private static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(110, 10, 20), 1.8f);
    private static final Particle.DustOptions DARK = new Particle.DustOptions(Color.fromRGB(52, 20, 28), 1.2f);

    @Override
    public String id() {
        return "markofdeath";
    }

    @Override
    public String displayName() {
        return "Mark of Death";
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
        KillFx.afterLanding(body, at, velocity, 60, this::mark);
    }

    private void mark(ArmorStand body) {
        World w = body.getWorld();
        Location feet = body.getLocation();
        float yaw = feet.getYaw();
        Vector back = feet.getDirection().setY(0);
        if (back.lengthSquared() < 1.0E-6) back = new Vector(0, 0, 1);
        back.normalize().multiply(-2.2);
        Location behind = feet.clone().add(back);
        KillFx.loop(age -> {
            if (age < DETONATE && age % 3 == 0) w.spawnParticle(Particle.DUST, feet.clone().add(0, 1, 0), 3, 0.3, 0.6, 0.3, 0, DARK);
            if (age == VANISH) w.playSound(behind, "killeffect.mark_of_death_disappear", 1.6f, 1.0f); // just the sound now
            if (age == LOCK) { // locked on
                w.playSound(feet, "killeffect.mark_of_death", 2.0f, 1.0f);
                if (body.isValid()) { // they freeze up
                    body.setHeadPose(new EulerAngle(Math.toRadians(-20), 0, 0));
                    body.setRightArmPose(new EulerAngle(Math.toRadians(-20), 0, Math.toRadians(25)));
                    body.setLeftArmPose(new EulerAngle(Math.toRadians(-20), 0, Math.toRadians(-25)));
                }
            }
            if (age > LOCK && age < DETONATE && body.isValid() && age % 2 == 0) { // shaking
                Location b = feet.clone().add((Math.random() - 0.5) * 0.06, 0, (Math.random() - 0.5) * 0.06);
                b.setYaw(yaw);
                body.setGravity(false);
                body.teleport(b);
            }
            if (age == DETONATE) { // the mark detonates
                // Just the circle and the explosion - no little particle cubes.
                BbAnimation.load("markofdeath").play(feet, yaw, 1f, java.util.Set.of("small_particle"));
                if (body.isValid()) {
                    Location c = feet.clone().add(0, 1.1, 0);
                    w.spawnParticle(Particle.DUST, c, 160, 0.9, 1.0, 0.9, 0, BLOOD);
                    w.spawnParticle(Particle.DUST, c, 80, 0.6, 0.8, 0.6, 0, DARK);
                    KillFx.chunks(c, 7, new org.bukkit.Material[]{org.bukkit.Material.NETHER_WART_BLOCK, org.bukkit.Material.REDSTONE_BLOCK,
                            org.bukkit.Material.RED_CONCRETE}, 0.2, 0.42, 0.7);
                    java.util.List<org.bukkit.inventory.ItemStack> bits = KillFx.stacks(org.bukkit.Material.ROTTEN_FLESH, org.bukkit.Material.BONE,
                            org.bukkit.Material.BEEF, org.bukkit.Material.BONE);
                    org.bukkit.inventory.EntityEquipment eq = body.getEquipment();
                    if (eq != null) {
                        bits.add(eq.getHelmet());
                        bits.add(eq.getChestplate());
                        bits.add(eq.getLeggings());
                        bits.add(eq.getBoots());
                    }
                    KillFx.items(c, bits, 0.7, 45L, org.bukkit.Material.REDSTONE_BLOCK.createBlockData());
                    KillFx.sound(c, org.bukkit.Sound.ENTITY_SLIME_SQUISH, 1.8f, 0.5f);
                    KillFx.sound(c, org.bukkit.Sound.ENTITY_GENERIC_EXPLODE, 1.0f, 1.4f);
                    body.remove();
                }
            }
            return age < END;
        });
    }
}
