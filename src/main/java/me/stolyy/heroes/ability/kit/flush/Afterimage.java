package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.EulerAngle;

/**
 * A short-lived running afterimage of a hero: an invisible marker armor stand wearing the hero's
 * head and armor in a mid-stride pose, removed with a spark puff after {@code lifetimeTicks}.
 * Purely cosmetic: marker stands have no hitbox and never count as targets.
 */
final class Afterimage {
    private Afterimage() {}

    private static final EulerAngle ARM_FORWARD = new EulerAngle(Math.toRadians(-70), 0, Math.toRadians(8));
    private static final EulerAngle ARM_BACK = new EulerAngle(Math.toRadians(60), 0, Math.toRadians(-8));
    private static final EulerAngle LEG_FORWARD = new EulerAngle(Math.toRadians(-50), 0, 0);
    private static final EulerAngle LEG_BACK = new EulerAngle(Math.toRadians(45), 0, 0);

    /** Spawns at the hero's current position and facing; {@code mirrored} swaps which leg leads. */
    static void spawn(Hero hero, int lifetimeTicks, boolean mirrored) {
        spawn(hero, lifetimeTicks, mirrored, 10);
    }

    /** As above, with {@code puff} sparks when it vanishes (0 = it just fades). */
    static void spawn(Hero hero, int lifetimeTicks, boolean mirrored, int puff) {
        Location at = hero.getController().getEntity().getLocation();
        at.setPitch(0f);
        ArmorStand stand = create(hero, at, mirrored);
        Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> {
            if (!stand.isValid()) return;
            Location c = stand.getLocation().add(0, 1.0, 0);
            if (puff > 0) c.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, c, puff, 0.25, 0.5, 0.25, 0.03);
            stand.remove();
        }, lifetimeTicks);
    }

    /** A copy of the hero standing at {@code at} that stays until the caller removes it (the Speed Remnant). */
    static ArmorStand spawnStanding(Hero hero, Location at) {
        return create(hero, at, false);
    }

    private static ArmorStand create(Hero hero, Location at, boolean mirrored) {
        LivingEntity body = hero.getController().getEntity();
        HeroSkin skin = hero.getSkin();
        ItemStack head = HeroSkin.modelItem(skin.getHeadOverride(), Material.SPONGE, hero.getName(), "head", skin.getId())
                .name(Component.text(hero.getName()))
                .build();
        EntityEquipment worn = body.getEquipment();
        return at.getWorld().spawn(at, ArmorStand.class, s -> {
            s.setPersistent(false);
            s.setMarker(true);
            s.setInvisible(true);
            s.setGravity(false);
            s.setInvulnerable(true);
            s.setSilent(true);
            s.setArms(true);
            s.setBasePlate(false);
            s.setCollidable(false);
            EntityEquipment eq = s.getEquipment();
            eq.setHelmet(head);
            if (worn != null) {
                eq.setChestplate(copy(worn.getChestplate()));
                eq.setLeggings(copy(worn.getLeggings()));
                eq.setBoots(copy(worn.getBoots()));
            }
            s.setBodyPose(new EulerAngle(Math.toRadians(12), 0, 0));
            s.setHeadPose(new EulerAngle(Math.toRadians(-8), 0, 0));
            s.setRightArmPose(mirrored ? ARM_BACK : ARM_FORWARD);
            s.setLeftArmPose(mirrored ? ARM_FORWARD : ARM_BACK);
            s.setRightLegPose(mirrored ? LEG_FORWARD : LEG_BACK);
            s.setLeftLegPose(mirrored ? LEG_BACK : LEG_FORWARD);
        });
    }

    private static ItemStack copy(ItemStack item) {
        return item == null ? null : item.clone();
    }
}
