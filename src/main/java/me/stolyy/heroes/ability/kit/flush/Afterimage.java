package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.DisplayTags;
import me.stolyy.heroes.vfx.effect.ParticleBuilder;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.EulerAngle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * A short-lived running afterimage of a hero: an invisible marker armor stand wearing the hero's
 * head and armor in a mid-stride pose, tagged with {@link DisplayTags#VFX_DISPLAY} and removed
 * with a spark puff after {@code lifetimeTicks}. Purely cosmetic: marker stands have no hitbox
 * and never count as targets.
 */
final class Afterimage {
    private Afterimage() {}

    private static final EulerAngle ARM_FORWARD = new EulerAngle(Math.toRadians(-70), 0, Math.toRadians(8));
    private static final EulerAngle ARM_BACK = new EulerAngle(Math.toRadians(60), 0, Math.toRadians(-8));
    private static final EulerAngle LEG_FORWARD = new EulerAngle(Math.toRadians(-50), 0, 0);
    private static final EulerAngle LEG_BACK = new EulerAngle(Math.toRadians(45), 0, 0);

    private static final Map<Hero, Set<ArmorStand>> ACTIVE = new IdentityHashMap<>();

    /** Spawns at the hero's current position and facing; {@code mirrored} swaps which leg leads. */
    static void spawn(Hero hero, int lifetimeTicks, boolean mirrored) {
        spawn(hero, lifetimeTicks, mirrored, 10);
    }

    /** As above, with {@code puff} sparks when it vanishes (0 = it just fades). */
    static void spawn(Hero hero, int lifetimeTicks, boolean mirrored, int puff) {
        LivingEntity body = hero.getController().getEntity();
        Location at = body.getLocation();
        at.setPitch(0f);
        spawnAt(hero, at, lifetimeTicks, mirrored, puff);
    }

    /** Spawns an afterimage at a specific location and yaw (used by {@link AfterimageUlt}). */
    static void spawnAt(Hero hero, Location at, int lifetimeTicks, boolean mirrored, int puff) {
        if (hero.getController() == null || hero.getController().getEntity() == null || at.getWorld() == null) return;
        LivingEntity body = hero.getController().getEntity();
        Location pose = at.clone();
        pose.setPitch(0f);
        ArmorStand stand = create(hero, body, pose, mirrored);
        ACTIVE.computeIfAbsent(hero, k -> Collections.newSetFromMap(new IdentityHashMap<>())).add(stand);

        Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> {
            untrack(hero, stand);
            if (!stand.isValid()) return;
            World world = stand.getWorld();
            if (Bukkit.getWorld(world.getUID()) != null && puff > 0) {
                ParticleBuilder.of(Particle.ELECTRIC_SPARK)
                        .count(puff)
                        .offset(0.25, 0.5, 0.25)
                        .extra(0.03)
                        .spawn(stand.getLocation().add(0, 1.0, 0));
            }
            stand.remove();
        }, lifetimeTicks);
    }

    /** Immediately removes all tracked afterimages belonging to {@code hero} (teardown/owner loss). */
    static void clearFor(Hero hero) {
        Set<ArmorStand> stands = ACTIVE.remove(hero);
        if (stands == null) return;
        for (ArmorStand stand : new ArrayList<>(stands)) {
            if (stand.isValid()) stand.remove();
        }
    }

    private static void untrack(Hero hero, ArmorStand stand) {
        Set<ArmorStand> stands = ACTIVE.get(hero);
        if (stands == null) return;
        stands.remove(stand);
        if (stands.isEmpty()) ACTIVE.remove(hero);
    }

    private static ArmorStand create(Hero hero, LivingEntity body, Location at, boolean mirrored) {
        HeroSkin skin = hero.getSkin();
        ItemStack head = HeroSkin.modelItem(skin.getHeadOverride(), Material.SPONGE, hero.getName(), "head", skin.getId())
                .name(Component.text(hero.getName()))
                .build();
        EntityEquipment worn = body.getEquipment();
        return at.getWorld().spawn(at, ArmorStand.class, s -> {
            DisplayTags.tag(s, DisplayTags.VFX_DISPLAY);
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
