package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;
import org.joml.Matrix4f;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Unworthy (general, unlocks at Smash level 100): Mjolnir drops out of a darkening sky and lands head-first on their
 * head, driving them into the ground. It sits there crackling - then lightning strikes it, they're burnt to a crisp,
 * and the hammer flies back up into the clouds.
 */
final class UnworthyKillEffect extends AbstractKillEffect {
    private static final float SCALE = 2.6f;
    /**
     * The display origin is the hammer's middle (model y 3). Head-down, its striking face is this far below that
     * (model y 4 is 5/16 above the middle... flipped and centred: 0.25 of a model unit), so the origin sits this far
     * above whatever it lands on.
     */
    private static final double FACE = 0.25 * SCALE;
    /** End-over-end tumble while it flies, radians per tick (under pi, so the client turns it the right way). */
    private static final float TUMBLE = 0.75f;
    private static final double DROP_FROM = 22, HEAD_TOP = 2.0, SINK = 0.55;
    private static final int OMEN = 14, FALL = 9, SIT = 16, BURN = 14, LEAVE = 16;
    private static final Particle.DustOptions STORM = new Particle.DustOptions(Color.fromRGB(45, 48, 58), 3.0f);
    private static final Particle.DustOptions BOLT = new Particle.DustOptions(Color.fromRGB(170, 220, 255), 1.0f);

    UnworthyKillEffect() {
        super("unworthy", "Unworthy");
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
        KillFx.afterLanding(body, at, velocity, 60, this::strike);
    }

    private void strike(ArmorStand body) {
        World w = body.getWorld();
        Location feet = body.getLocation();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        float yaw = (float) Math.toRadians(r.nextDouble(360));
        body.setGravity(false);
        ItemStack model = ItemBuilder.from(Material.STICK).modelData("thor", "item", "default").build();
        Location sky = feet.clone().add(0, HEAD_TOP + DROP_FROM, 0);
        ItemDisplay hammer = w.spawn(AbstractDisplayBuilder.canonical(sky), ItemDisplay.class, d -> {
            KillFx.tag(d);
            d.setItemStack(model);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setTeleportDuration(1);
            d.setBrightness(new Display.Brightness(12, 15));
            d.setTransformationMatrix(matrix(yaw, 0));
        });
        KillFx.sound(feet, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.6f, 1.6f); // a far-off rumble
        double[] y = {sky.getY()}, vy = {0};
        float[] spin = {0};
        int[] landed = {-1};
        Runnable cleanup = () -> {
            if (hammer.isValid()) hammer.remove();
            if (body.isValid()) body.remove();
        };
        KillFx.loop(w, age -> {
            if (!hammer.isValid()) {
                cleanup.run();
                return false;
            }
            if (age < OMEN) { // the sky darkens over them; they look up
                if (age % 2 == 0) w.spawnParticle(Particle.DUST, feet.clone().add(0, 7, 0), 14, 2.2, 0.4, 2.2, 0, STORM);
                if (age == 4 && body.isValid()) body.setHeadPose(new EulerAngle(Math.toRadians(-55), 0, 0));
                return true;
            }
            if (landed[0] < 0) { // it falls, faster and faster
                int t = age - OMEN;
                if (t == 0) KillFx.sound(feet, Sound.ITEM_TRIDENT_RIPTIDE_1, 1.6f, 0.6f);
                vy[0] += 0.55;
                double target = feet.getY() + HEAD_TOP + FACE;
                y[0] = Math.max(target, y[0] - vy[0]);
                hammer.teleport(AbstractDisplayBuilder.canonical(new Location(w, feet.getX(), y[0], feet.getZ())));
                spin[0] += TUMBLE;
                turn(hammer, yaw, spin[0]);
                w.spawnParticle(Particle.ELECTRIC_SPARK, hammer.getLocation(), 3, 0.2, 0.2, 0.2, 0.05);
                if (y[0] <= target || t > FALL + 6) { // CLANG - into the ground they go
                    landed[0] = age;
                    if (body.isValid()) {
                        body.teleport(feet.clone().subtract(0, SINK, 0));
                        body.setHeadPose(new EulerAngle(Math.toRadians(25), 0, 0));
                        body.setLeftArmPose(new EulerAngle(Math.toRadians(-20), 0, Math.toRadians(-60)));
                        body.setRightArmPose(new EulerAngle(Math.toRadians(-20), 0, Math.toRadians(60)));
                        body.setLeftLegPose(new EulerAngle(0, 0, Math.toRadians(-25)));
                        body.setRightLegPose(new EulerAngle(0, 0, Math.toRadians(25)));
                    }
                    hammer.teleport(AbstractDisplayBuilder.canonical(feet.clone().add(0, HEAD_TOP - SINK + FACE, 0)));
                    hammer.setInterpolationDuration(0); // snaps head-down as it hits
                    hammer.setTransformationMatrix(matrix(yaw, 0));
                    spin[0] = 0;
                    KillFx.sound(feet, Sound.BLOCK_ANVIL_LAND, 2.0f, 0.5f);
                    KillFx.sound(feet, Sound.ENTITY_IRON_GOLEM_DAMAGE, 1.6f, 0.5f);
                    KillFx.sound(feet, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.3f);
                    w.spawnParticle(Particle.BLOCK, feet.clone().add(0, 0.1, 0), 40, 0.7, 0.1, 0.7, 0, KillFx.groundBlockData(feet.clone().subtract(0, 0.5, 0)));
                    w.spawnParticle(Particle.CLOUD, feet.clone().add(0, 0.2, 0), 16, 0.6, 0.05, 0.6, 0.12);
                    w.spawnParticle(Particle.ELECTRIC_SPARK, feet.clone().add(0, HEAD_TOP, 0), 30, 0.5, 0.4, 0.5, 0.3);
                }
                return true;
            }
            int t = age - landed[0];
            Location top = feet.clone().add(0, HEAD_TOP - SINK, 0);
            if (t < SIT) { // it just sits there, crackling - they can't lift it
                if (t % 2 == 0) w.spawnParticle(Particle.ELECTRIC_SPARK, top.clone().add(0, 0.5, 0), 4, 0.3, 0.4, 0.3, 0.08);
                if (t % 5 == 0) KillFx.sound(top, Sound.BLOCK_BEACON_AMBIENT, 1.0f, 2.0f);
                if (t == SIT - 6) KillFx.sound(top, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.0f, 1.8f);
                return true;
            }
            if (t == SIT) { // lightning strikes the hammer
                w.strikeLightningEffect(top);
                KillFx.sound(top, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 2.0f, 0.8f);
                w.spawnParticle(Particle.FLASH, top, 1, 0, 0, 0, 0, Color.WHITE);
                w.spawnParticle(Particle.ELECTRIC_SPARK, top, 60, 0.6, 1.0, 0.6, 0.5);
                bolt(w, top.clone().add(0, 0.5, 0), r);
                if (body.isValid()) { // burnt to a crisp
                    EntityEquipment eq = body.getEquipment();
                    if (eq != null) {
                        eq.setItemInMainHand(null);
                        eq.setItemInOffHand(null);
                        eq.setChestplate(dyed(Material.LEATHER_CHESTPLATE));
                        eq.setLeggings(dyed(Material.LEATHER_LEGGINGS));
                        eq.setBoots(dyed(Material.LEATHER_BOOTS));
                        eq.setHelmet(new ItemStack(Material.COAL_BLOCK));
                    }
                }
                return true;
            }
            if (t < SIT + BURN) { // smoking
                if (body.isValid()) {
                    w.spawnParticle(Particle.LARGE_SMOKE, KillFx.chest(body), 3, 0.25, 0.5, 0.25, 0.02);
                    if (t % 3 == 0) w.spawnParticle(Particle.ELECTRIC_SPARK, KillFx.chest(body), 4, 0.3, 0.5, 0.3, 0.1);
                }
                if (t == SIT + 4) KillFx.sound(top, Sound.BLOCK_FIRE_EXTINGUISH, 1.4f, 0.7f);
                return true;
            }
            if (t == SIT + BURN) { // they crumble to ash; the hammer's called home
                if (body.isValid()) {
                    w.spawnParticle(Particle.LARGE_SMOKE, KillFx.chest(body), 20, 0.3, 0.6, 0.3, 0.04);
                    w.spawnParticle(Particle.BLOCK, KillFx.chest(body), 30, 0.3, 0.6, 0.3, 0, Material.COAL_BLOCK.createBlockData());
                    KillFx.sound(top, Sound.BLOCK_SAND_BREAK, 1.4f, 0.5f);
                    body.remove();
                }
                KillFx.sound(top, Sound.ITEM_TRIDENT_RETURN, 2.0f, 0.7f);
                y[0] = hammer.getLocation().getY();
                vy[0] = 0;
            }
            int l = t - SIT - BURN; // and it flies back up into the clouds
            vy[0] += 0.12;
            y[0] += vy[0];
            hammer.teleport(AbstractDisplayBuilder.canonical(new Location(w, feet.getX(), y[0], feet.getZ())));
            spin[0] -= TUMBLE; // tumbling the other way on the way up
            turn(hammer, yaw, spin[0]);
            if (l % 2 == 0) w.spawnParticle(Particle.ELECTRIC_SPARK, hammer.getLocation(), 3, 0.1, 0.2, 0.1, 0.05);
            if (l >= LEAVE) {
                hammer.remove();
                return false;
            }
            return true;
        }, cleanup);
    }

    /**
     * Head-down (flipped about X) plus {@code tumble} end over end, turned to {@code yaw}; it pivots on its middle
     * (the model's handle is 1px off in x, and its middle is 5px below the model centre).
     */
    private static Matrix4f matrix(float yaw, float tumble) {
        return new Matrix4f().rotateY(yaw).rotateX((float) Math.PI + tumble).scale(SCALE).translate(-1f / 16f, 5f / 16f, 0);
    }

    /** Sets the hammer's turn, smoothed over a tick. */
    private static void turn(ItemDisplay hammer, float yaw, float tumble) {
        hammer.setInterpolationDelay(0);
        hammer.setInterpolationDuration(1);
        hammer.setTransformationMatrix(matrix(yaw, tumble));
    }

    /** A jagged bolt of dust from the clouds down to {@code to}. */
    private static void bolt(World w, Location to, ThreadLocalRandom r) {
        Location p = to.clone().add(r.nextGaussian() * 1.5, 18, r.nextGaussian() * 1.5);
        for (int i = 0; i < 24; i++) {
            Location next = p.clone().add(to.clone().subtract(p).toVector().multiply(1.0 / (24 - i)))
                    .add(r.nextGaussian() * 0.35, 0, r.nextGaussian() * 0.35);
            Vector seg = next.toVector().subtract(p.toVector());
            for (double s = 0; s <= 1; s += 0.25) w.spawnParticle(Particle.DUST, p.clone().add(seg.clone().multiply(s)), 1, 0, 0, 0, 0, BOLT);
            p = next;
        }
    }

    private static ItemStack dyed(Material leather) {
        ItemStack item = new ItemStack(leather);
        if (item.getItemMeta() instanceof LeatherArmorMeta m) {
            m.setColor(Color.fromRGB(28, 24, 22));
            item.setItemMeta(m);
        }
        return item;
    }
}
