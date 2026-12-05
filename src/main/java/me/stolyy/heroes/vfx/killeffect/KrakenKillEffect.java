package me.stolyy.heroes.vfx.killeffect;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Kraken's Grip (Gravy Jones): one of his ult's tentacles bursts out of the ground beside them, snatches the body,
 * hoists it high - and SLAMS it into the ground. The head pops off (with physics), the body's driven into the dirt,
 * and the tentacle sinks back down.
 *
 * <p>The tentacle is the Tentacle Grasp tentacle: its five segments (Hero4Pack
 * {@code killeffect_tentaclegrasp_0..4}, converted from their model) laid along a curve that bows up from the base and
 * sways, as his ult's tentacle does - each segment turned to follow the curve, suckers toward the victim.
 */
final class KrakenKillEffect implements KillEffects.KillEffect {
    private static final double LENGTH = 8.0;
    /** Their tentacle: each segment's base height (pixels) up its 74px length; geometry k = 0.5, 7px behind the axis. */
    private static final double[] SEG_BASE = {0.1, 16.96, 32.01, 46.95, 61.97};
    private static final double TOTAL_PX = 74, K = 0.5, AXIS_Z = 7;
    private static final int RISE = 12, REACH = 8, LIFT = 16, SLAM = 4, HOLD = 10, SINK = 12;
    private static final double BASE_DIST = 3.0, LIFT_HEIGHT = 6.5, SLAM_DIST = 3.2;
    private static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.5f);

    @Override
    public String id() {
        return "kraken";
    }

    @Override
    public String displayName() {
        return "Kraken's Grip";
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        ArmorStand body = KillFx.body(victim, at, KillFx::reach);
        KillFx.afterLanding(body, at, velocity, 60, this::grab);
    }

    private void grab(ArmorStand body) {
        World w = body.getWorld();
        Location feet = body.getLocation();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double a = r.nextDouble(0, Math.PI * 2);
        Vector out = new Vector(Math.cos(a), 0, Math.sin(a));
        Vector base = feet.toVector().add(out.clone().multiply(BASE_DIST)).add(new Vector(0, -0.4, 0));
        Location baseLoc = base.toLocation(w);
        BlockData ground = feet.clone().subtract(0, 0.5, 0).getBlock().getBlockData();
        Location slamAt = feet.clone().subtract(out.clone().multiply(SLAM_DIST)); // the far side, over its "head"

        org.bukkit.entity.ItemDisplay[] segs = new org.bukkit.entity.ItemDisplay[SEG_BASE.length];
        for (int i = 0; i < segs.length; i++) {
            ItemStack item = new ItemStack(Material.STICK);
            item.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                    net.kyori.adventure.key.Key.key("minecraft", "killeffect_tentaclegrasp_" + i));
            Location spot = baseLoc.clone();
            spot.setYaw(0);
            spot.setPitch(0);
            segs[i] = w.spawn(spot, org.bukkit.entity.ItemDisplay.class, d -> {
                KillFx.tag(d);
                d.setItemStack(item);
                d.setItemDisplayTransform(org.bukkit.entity.ItemDisplay.ItemDisplayTransform.NONE);
                d.setTeleportDuration(1);
                d.setBrightness(new Display.Brightness(12, 15));
                d.setTransformationMatrix(new org.joml.Matrix4f().scale(0.001f));
            });
        }
        w.spawnParticle(Particle.BLOCK, baseLoc.clone().add(0, 0.7, 0), 40, 0.8, 0.2, 0.8, 0.25, ground);
        w.spawnParticle(Particle.SPLASH, baseLoc.clone().add(0, 0.9, 0), 40, 0.6, 0.3, 0.6, 0);
        KillFx.sound(baseLoc, Sound.ENTITY_WARDEN_EMERGE, 1.6f, 1.0f);
        KillFx.sound(baseLoc, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 1.6f, 0.6f);

        Vector idle = base.clone().add(new Vector(0, LENGTH * 0.75, 0)).add(out.clone().multiply(-1.2));
        Vector chest = feet.toVector().add(new Vector(0, 1.1, 0));
        Vector high = feet.toVector().add(out.clone().multiply(0.8)).add(new Vector(0, LIFT_HEIGHT, 0));
        Vector slam = slamAt.toVector().add(new Vector(0, 0.6, 0));
        double[] grown = {0};
        Vector tip = base.clone();
        int grabAt = RISE + REACH, slamStart = grabAt + LIFT, impact = slamStart + SLAM, sinkStart = impact + HOLD;

        KillFx.loop(age -> {
            if (!segs[0].isValid()) return false;
            if (age <= RISE) { // bursts out of the ground
                grown[0] = Math.min(1, age / (double) RISE);
                tip.copy(idle);
            } else if (age <= grabAt) { // reaches for them
                double t = (age - RISE) / (double) REACH;
                tip.copy(lerp(idle, chest, t * t));
                if (age == grabAt) {
                    KillFx.sound(feet, Sound.ENTITY_SQUID_SQUIRT, 1.6f, 0.6f);
                    KillFx.sound(feet, Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1.4f, 0.5f);
                    if (body.isValid()) body.setGravity(false);
                }
            } else if (age <= slamStart) { // hoists them high, dangling
                double t = (age - grabAt) / (double) LIFT;
                double e = 1 - Math.pow(1 - t, 2);
                tip.copy(lerp(chest, high, e));
                carry(body, tip, feet.getYaw() + (float) (age * 6), age);
                if (age % 4 == 0) KillFx.sound(tip.toLocation(w), Sound.ENTITY_SQUID_AMBIENT, 1.2f, 0.5f);
            } else if (age <= impact) { // SLAM - over the top and down the far side
                double t = (age - slamStart) / (double) SLAM;
                Vector arc = lerp(high, slam, t * t);
                arc.setY(arc.getY() + Math.sin(t * Math.PI) * 1.5);
                tip.copy(arc);
                carry(body, tip, feet.getYaw(), age);
                if (age == impact) slammed(body, slamAt, ground);
            } else if (age <= sinkStart) { // holds it there
                tip.copy(slam.clone().add(new Vector(0, -0.3, 0)));
            } else if (age <= sinkStart + SINK) { // back into the ground
                double t = (age - sinkStart) / (double) SINK;
                grown[0] = 1 - t;
                tip.copy(lerp(slam, base, t));
                if (age == sinkStart + 1) KillFx.sound(baseLoc, Sound.ENTITY_WARDEN_DIG, 1.6f, 1.0f);
                if (age % 2 == 0) w.spawnParticle(Particle.BLOCK, baseLoc.clone().add(0, 0.7, 0), 15, 0.7, 0.2, 0.7, 0.1, ground);
            } else {
                for (org.bukkit.entity.ItemDisplay d : segs) d.remove();
                return false;
            }
            render(segs, base, tip, grown[0], age, out, feet.toVector());
            if (age % 3 == 0) {
                Location drip = tip.toLocation(w);
                w.spawnParticle(Particle.FALLING_WATER, drip, 2, 0.2, 0.2, 0.2, 0);
            }
            return true;
        });
    }

    private static Vector lerp(Vector a, Vector b, double t) {
        return a.clone().add(b.clone().subtract(a).multiply(t));
    }

    /** The body hangs from the tip - flailing: arms and legs kicking out of step, head thrashing. */
    private static void carry(ArmorStand body, Vector tip, float yaw, int age) {
        if (!body.isValid()) return;
        Location l = tip.toLocation(body.getWorld()).subtract(0, 1.5, 0);
        l.setYaw(yaw);
        body.teleport(l);
        double s = age * 0.9;
        body.setRightArmPose(new org.bukkit.util.EulerAngle(Math.toRadians(-140 + Math.sin(s) * 60), 0, Math.toRadians(25 + Math.sin(s * 1.3) * 20)));
        body.setLeftArmPose(new org.bukkit.util.EulerAngle(Math.toRadians(-140 + Math.sin(s + 2.1) * 60), 0, Math.toRadians(-25 - Math.sin(s * 1.1) * 20)));
        body.setRightLegPose(new org.bukkit.util.EulerAngle(Math.toRadians(Math.sin(s * 1.2 + 1) * 45), 0, Math.toRadians(8)));
        body.setLeftLegPose(new org.bukkit.util.EulerAngle(Math.toRadians(Math.sin(s * 1.2 + 3.4) * 45), 0, Math.toRadians(-8)));
        body.setHeadPose(new org.bukkit.util.EulerAngle(Math.toRadians(-20 + Math.sin(s * 1.7) * 20), Math.toRadians(Math.sin(s * 0.8) * 30), 0));
        body.setBodyPose(new org.bukkit.util.EulerAngle(Math.toRadians(Math.sin(s * 0.7) * 8), 0, Math.toRadians(Math.sin(s * 0.9) * 6)));
    }

    /**
     * Lays their segments along a curve that bows up from the base and sways (as his ult does): each at its share of
     * the length, turned to follow the curve, suckers toward the victim, scaled so the five fill the tentacle.
     */
    private static void render(org.bukkit.entity.ItemDisplay[] segs, Vector base, Vector tip, double grown, int age, Vector out, Vector victim) {
        double g = Math.max(0.02, grown);
        Vector up = new Vector(0, 1, 0);
        Vector reach = tip.clone().subtract(base);
        double maxLen = LENGTH * g;
        if (reach.length() > maxLen) reach.normalize().multiply(maxLen);
        Vector p2 = base.clone().add(reach);
        Vector p1 = base.clone().add(up.clone().multiply(maxLen * 0.6));
        Vector bend = reach.clone().crossProduct(up);
        if (bend.lengthSquared() < 1.0E-4) bend = new Vector(-out.getZ(), 0, out.getX());
        bend.normalize();
        Vector toVictim = victim.clone().subtract(base).setY(0);
        float face = (float) Math.atan2(-toVictim.getX(), -toVictim.getZ()); // turns the suckers (model -Z) to them
        World w = segs[0].getWorld();
        // walk the curve by real length (its parameter doesn't run evenly), then each segment spans exactly from its
        // base to the next one's - stretched to fit, with a little overlap so bends don't open gaps
        int samples = 48;
        Vector[] pts = new Vector[samples + 1];
        double[] len = new double[samples + 1];
        for (int k = 0; k <= samples; k++) {
            pts[k] = curve(base, p1, p2, bend, k / (double) samples, age);
            len[k] = k == 0 ? 0 : len[k - 1] + pts[k].distance(pts[k - 1]);
        }
        double total = len[samples];
        Vector[] at = new Vector[segs.length + 1];
        for (int i = 0; i <= segs.length; i++) {
            double want = (i < segs.length ? SEG_BASE[i] / TOTAL_PX : 1) * total;
            int k = 1;
            while (k < samples && len[k] < want) k++;
            double span = len[k] - len[k - 1];
            double f = span < 1e-9 ? 0 : (want - len[k - 1]) / span;
            at[i] = pts[k - 1].clone().add(pts[k].clone().subtract(pts[k - 1]).multiply(f));
        }
        float thick = (float) (total / (TOTAL_PX / 16)); // blocks per 16 px across
        for (int i = 0; i < segs.length; i++) {
            Vector p = at[i];
            Vector ahead = at[i + 1].clone().subtract(p);
            double dist = ahead.length();
            if (dist < 1.0E-6) ahead = up.clone();
            double hPx = (i + 1 < segs.length ? SEG_BASE[i + 1] : TOTAL_PX) - SEG_BASE[i];
            float along = (float) (Math.max(dist, 1e-3) * 16 / hPx * 1.12); // its height to reach the next, plus overlap
            Vector3f dir = new Vector3f((float) ahead.getX(), (float) ahead.getY(), (float) ahead.getZ()).normalize();
            Quaternionf rot = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), dir).mul(new Quaternionf().rotationY(face));
            org.joml.Matrix4f m = new org.joml.Matrix4f().rotate(rot).scale(thick / 16f, along / 16f, thick / 16f)
                    .translate(0, 0, (float) AXIS_Z).scale((float) (16 / K)).scale(-1, 1, -1);
            org.bukkit.entity.ItemDisplay d = segs[i];
            if (!d.isValid()) continue;
            Location spot = p.toLocation(w);
            spot.setYaw(0);
            spot.setPitch(0);
            d.teleport(spot);
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(1);
            d.setTransformationMatrix(m);
        }
    }
    private static Vector curve(Vector base, Vector p1, Vector p2, Vector bend, double t, int age) {
        double u = 1 - t;
        Vector p = base.clone().multiply(u * u).add(p1.clone().multiply(2 * u * t)).add(p2.clone().multiply(t * t));
        return p.add(bend.clone().multiply(Math.sin(age * 0.22 + t * 5.5) * 0.45 * t));
    }
    /** BOOM - into the ground. The head pops off; the body's driven into the dirt. */
    private static void slammed(ArmorStand body, Location at, BlockData ground) {
        World w = at.getWorld();
        Location l = at.clone().add(0, 0.3, 0);
        w.spawnParticle(Particle.EXPLOSION, l, 2, 0.5, 0.2, 0.5, 0);
        w.spawnParticle(Particle.BLOCK, l, 120, 1.4, 0.3, 1.4, 0.3, ground);
        w.spawnParticle(Particle.SPLASH, l, 80, 1.4, 0.4, 1.4, 0.2);
        w.spawnParticle(Particle.DUST, l.clone().add(0, 0.5, 0), 60, 0.6, 0.4, 0.6, 0, BLOOD);
        KillFx.sound(l, Sound.ENTITY_GENERIC_EXPLODE, 1.5f, 0.8f);
        KillFx.sound(l, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 1.5f, 0.7f);
        KillFx.sound(l, Sound.ENTITY_SLIME_SQUISH, 1.6f, 0.5f);
        KillFx.chunks(l, 6, new Material[]{ground.getMaterial().isSolid() ? ground.getMaterial() : Material.DIRT}, 0.25, 0.45, 0.5);
        if (!body.isValid()) return;
        EntityEquipment eq = body.getEquipment();
        ItemStack head = eq != null ? eq.getHelmet() : null;
        if (eq != null) eq.setHelmet(null);
        double ha = ThreadLocalRandom.current().nextDouble(0, Math.PI * 2);
        KillFx.looseHead(l.clone().add(0, 0.6, 0), head, new Vector(Math.cos(ha) * 0.3, 0.6, Math.sin(ha) * 0.3), 60);
        // Driven into the ground, then gone.
        Location sunk = at.clone().subtract(0, 1.3, 0);
        sunk.setYaw(body.getLocation().getYaw());
        body.teleport(sunk);
        org.bukkit.Bukkit.getScheduler().runTaskLater(me.stolyy.heroes.Heroes.getInstance(), () -> {
            if (body.isValid()) body.remove();
        }, 24L);
    }
}
