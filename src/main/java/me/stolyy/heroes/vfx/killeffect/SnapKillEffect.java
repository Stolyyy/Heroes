package me.stolyy.heroes.vfx.killeffect;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Snap (general, unlocks at Smash level 80): a snap of the fingers, a beat of silence - then they crumble away into dust from the head down,
 * the dust drifting off on the wind, piece by piece, until nothing's left.
 */
final class SnapKillEffect implements KillEffects.KillEffect {
    private static final int BEAT = 22, CRUMBLE = 46, HEIGHT_TOP = 2;
    private static final Particle.DustOptions[] DUST = {
            new Particle.DustOptions(Color.fromRGB(92, 74, 60), 1.3f),
            new Particle.DustOptions(Color.fromRGB(120, 100, 82), 1.1f),
            new Particle.DustOptions(Color.fromRGB(70, 58, 50), 0.9f),
    };
    /** What dust fades toward as it drifts off. */
    private static final Color ASH_GREY = Color.fromRGB(88, 80, 74);
    private static final BlockData ASH = Material.BROWN_CONCRETE_POWDER.createBlockData();

    @Override
    public String id() {
        return "snap";
    }

    @Override
    public String displayName() {
        return "Snap";
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
        KillFx.afterLanding(body, at, velocity, 60, this::snap);
    }

    private void snap(ArmorStand body) {
        World w = body.getWorld();
        Location feet = body.getLocation();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double wa = r.nextDouble(Math.PI * 2);
        Vector wind = new Vector(Math.cos(wa), 0, Math.sin(wa)); // which way the dust blows away
        body.setGravity(false);
        body.setInvisible(true); // just the hero's gear, no wooden stand
        // the dust takes the colour of whatever part of them is crumbling (read before the pieces go)
        EntityEquipment gear = body.getEquipment();
        Color chest = colour(gear != null ? gear.getChestplate() : null, Color.fromRGB(110, 92, 76));
        Color head = colour(gear != null ? gear.getHelmet() : null, chest);
        Color legs = colour(gear != null ? gear.getLeggings() : null, chest);
        Color boots = colour(gear != null ? gear.getBoots() : null, legs);
        // the snap
        KillFx.sound(feet, Sound.BLOCK_NOTE_BLOCK_HAT, 2.0f, 1.9f);
        KillFx.sound(feet, Sound.ENTITY_ITEM_FRAME_REMOVE_ITEM, 1.4f, 1.6f);
        KillFx.sound(feet, Sound.BLOCK_BEACON_DEACTIVATE, 0.8f, 0.6f);
        KillFx.loop(age -> {
            if (!body.isValid()) return false;
            if (age < BEAT) { // a beat: they look at their hands
                if (age == 8) {
                    body.setHeadPose(new EulerAngle(Math.toRadians(35), 0, 0));
                    body.setRightArmPose(new EulerAngle(Math.toRadians(-55), Math.toRadians(-15), 0));
                    body.setLeftArmPose(new EulerAngle(Math.toRadians(-55), Math.toRadians(15), 0));
                }
                if (age == BEAT - 4) w.spawnParticle(Particle.DUST, KillFx.chest(body).add(0, 0.5, 0), 4, 0.15, 0.1, 0.15, 0, new Particle.DustOptions(head, 1.2f));
                return true;
            }
            int t = age - BEAT;
            double k = t / (double) CRUMBLE;
            if (t == 0) KillFx.sound(feet, Sound.BLOCK_SAND_BREAK, 1.2f, 0.6f);
            if (t % 6 == 0) KillFx.sound(feet, Sound.BLOCK_SAND_STEP, 0.9f, 0.5f + (float) k * 0.4f);
            if (t % 9 == 0) KillFx.sound(feet, Sound.ENTITY_PHANTOM_FLAP, 0.4f, 0.6f);
            // the crumbling edge sweeps from the top of the head down to the feet
            double edge = HEIGHT_TOP * (1 - k);
            for (int i = 0; i < 7; i++) {
                double y = Math.max(0.05, edge + r.nextDouble(-0.15, 0.3));
                Location p = feet.clone().add(r.nextDouble(-0.3, 0.3), y, r.nextDouble(-0.3, 0.3));
                streak(w, p, wind, r, y > 1.45 ? head : y > 0.75 ? chest : y > 0.3 ? legs : boots);
            }
            // piece by piece
            EntityEquipment eq = body.getEquipment();
            if (eq != null) {
                if (t == (int) (CRUMBLE * 0.18)) eq.setHelmet(null);
                if (t == (int) (CRUMBLE * 0.40)) {
                    eq.setChestplate(null);
                    eq.setItemInMainHand(null);
                    eq.setItemInOffHand(null);
                    body.setArms(false);
                }
                if (t == (int) (CRUMBLE * 0.65)) eq.setLeggings(null);
                if (t == (int) (CRUMBLE * 0.92)) eq.setBoots(null);
            }
            if (t >= CRUMBLE) {
                // the last of it blows away
                for (int i = 0; i < 20; i++) streak(w, feet.clone().add(r.nextDouble(-0.3, 0.3), r.nextDouble(0.05, 0.3), r.nextDouble(-0.3, 0.3)), wind, r, boots);
                body.remove();
                return false;
            }
            return true;
        });
    }

    /** The dye of a leather piece, else {@code fallback} (hero heads are models - they take the chest colour). */
    private static Color colour(ItemStack item, Color fallback) {
        if (item != null && item.getItemMeta() instanceof LeatherArmorMeta m) return m.getColor();
        return fallback;
    }

    /** {@code c} faded {@code f} (0..1) of the way to ash grey. */
    private static Color fade(Color c, double f) {
        return Color.fromRGB((int) (c.getRed() + (ASH_GREY.getRed() - c.getRed()) * f),
                (int) (c.getGreen() + (ASH_GREY.getGreen() - c.getGreen()) * f),
                (int) (c.getBlue() + (ASH_GREY.getBlue() - c.getBlue()) * f));
    }

    /**
     * Dust coming off at {@code from}, in {@code colour}: a speck where it breaks away, and motes that actually fly
     * off on the wind (TRAIL particles travel to their target), lifting and spreading as they go.
     */
    private static void streak(World w, Location from, Vector wind, ThreadLocalRandom r, Color colour) {
        w.spawnParticle(Particle.DUST, from, 1, 0.02, 0.02, 0.02, 0, new Particle.DustOptions(colour, 1.1f));
        for (int i = 0; i < 6; i++) {
            double dist = r.nextDouble(2.5, 5.5);
            Location to = from.clone().add(wind.clone().multiply(dist))
                    .add(r.nextGaussian() * 0.6, r.nextDouble(0.4, 1.8), r.nextGaussian() * 0.6);
            Color c = fade(colour, r.nextDouble(0, 0.35));
            w.spawnParticle(Particle.TRAIL, from, 1, 0.03, 0.03, 0.03, 0, new Particle.Trail(to, c, r.nextInt(22, 40)));
        }
    }
}
