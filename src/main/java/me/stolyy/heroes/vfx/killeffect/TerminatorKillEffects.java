package me.stolyy.heroes.vfx.killeffect;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** Tinmanator's kill effects: Time Displacement and Liquid Metal. */
final class TerminatorKillEffects {
    private TerminatorKillEffects() {}

    static List<KillEffects.KillEffect> all() {
        return List.of(new TimeDisplacement()); // Liquid Metal is kept in the code but cut
    }

    private abstract static class Base implements KillEffects.KillEffect {
        private final String id, name;

        Base(String id, String name) {
            this.id = id;
            this.name = name;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String displayName() {
            return name;
        }
    }

    private static Location canon(Location l) {
        Location c = l.clone();
        c.setYaw(0);
        c.setPitch(0);
        return c;
    }

    /** A flat square, centred on its spot and turned {@code turnDeg} about Y (stacked turned squares read round). */
    private static Transformation flat(float size, float height, float turnDeg) {
        Quaternionf rot = new Quaternionf().rotateY((float) Math.toRadians(turnDeg));
        Vector3f half = rot.transform(new Vector3f(size / 2f, 0, size / 2f));
        return new Transformation(new Vector3f(-half.x, 0, -half.z), rot, new Vector3f(size, height, size), new Quaternionf());
    }

    // =====================================================================================================
    /**
     * Time Displacement: a crackling blue electric sphere forms around them, lightning arcing off it into the
     * ground - a white flash - and they're gone. A perfectly round scorched crater is left, smoking.
     */
    static final class TimeDisplacement extends Base {
        private static final int CHARGE = 34, SMOKE = 60;
        private static final double RADIUS = 1.6;
        private static final Particle.DustOptions ARC = new Particle.DustOptions(Color.fromRGB(120, 200, 255), 1.0f);
        private static final Particle.DustOptions CORE = new Particle.DustOptions(Color.fromRGB(210, 240, 255), 1.4f);

        TimeDisplacement() {
            super("timedisplacement", "Time Displacement");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
            KillFx.afterLanding(body, at, velocity, 60, this::displace);
        }

        private void displace(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            Location centre = feet.clone().add(0, 1.0, 0);
            ThreadLocalRandom r = ThreadLocalRandom.current();
            List<BlockDisplay> crater = new ArrayList<>();
            KillFx.sound(centre, Sound.BLOCK_BEACON_ACTIVATE, 1.4f, 1.6f);
            KillFx.loop(age -> {
                if (age <= CHARGE) {
                    double t = age / (double) CHARGE;
                    // The sphere: points spread evenly over it, more of them as it charges.
                    int n = (int) (20 + 80 * t);
                    double golden = Math.PI * (3 - Math.sqrt(5));
                    for (int i = 0; i < n; i++) {
                        double y = 1 - (i + 0.5) / n * 2, rr = Math.sqrt(1 - y * y), th = golden * i + age * 0.15;
                        Location p = centre.clone().add(Math.cos(th) * rr * RADIUS, y * RADIUS, Math.sin(th) * rr * RADIUS);
                        if (r.nextDouble() < 0.5 + t * 0.5) w.spawnParticle(Particle.DUST, p, 1, 0, 0, 0, 0, ARC);
                    }
                    if (age % 3 == 0) arc(w, centre, r); // lightning arcing off it
                    w.spawnParticle(Particle.ELECTRIC_SPARK, centre, (int) (3 + 10 * t), 0.6, 0.8, 0.6, 0.2);
                    if (age % 6 == 0) KillFx.sound(centre, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.0f, (float) (0.8 + t));
                    if (age % 8 == 0) KillFx.sound(centre, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.4f, 2.0f);
                    if (body.isValid() && age % 2 == 0) { // they twitch in the field
                        body.setHeadPose(new EulerAngle(Math.toRadians(r.nextDouble(-25, 15)), Math.toRadians(r.nextDouble(-20, 20)), 0));
                        body.setRightArmPose(new EulerAngle(Math.toRadians(r.nextDouble(-40, 0)), 0, Math.toRadians(r.nextDouble(10, 40))));
                        body.setLeftArmPose(new EulerAngle(Math.toRadians(r.nextDouble(-40, 0)), 0, Math.toRadians(-r.nextDouble(10, 40))));
                    }
                    if (age == CHARGE) { // FLASH - gone
                        w.spawnParticle(Particle.FLASH, centre, 2, 0, 0, 0, 0, Color.WHITE);
                        w.spawnParticle(Particle.END_ROD, centre, 80, 0.6, 0.8, 0.6, 0.3);
                        w.spawnParticle(Particle.DUST, centre, 80, 1.2, 1.2, 1.2, 0, CORE);
                        KillFx.sound(centre, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 2.0f, 0.8f);
                        KillFx.sound(centre, Sound.BLOCK_BEACON_DEACTIVATE, 2.0f, 0.6f);
                        KillFx.sound(centre, Sound.ENTITY_GENERIC_EXPLODE, 1.0f, 0.5f);
                        if (body.isValid()) body.remove();
                        // The crater: round (stacked, turned squares), scorched black in the middle, ashen at the rim.
                        Location floor = canon(feet.clone().add(0, 0.01, 0));
                        crater.add(disc(floor, Material.GRAY_CONCRETE_POWDER, 3.4f, 0));
                        crater.add(disc(floor, Material.GRAY_CONCRETE_POWDER, 3.4f, 45));
                        crater.add(disc(floor.clone().add(0, 0.005, 0), Material.BLACK_CONCRETE, 2.6f, 22.5f));
                        crater.add(disc(floor.clone().add(0, 0.005, 0), Material.BLACK_CONCRETE, 2.6f, 67.5f));
                        crater.add(disc(floor.clone().add(0, 0.01, 0), Material.COAL_BLOCK, 1.5f, 0));
                        crater.add(disc(floor.clone().add(0, 0.01, 0), Material.COAL_BLOCK, 1.5f, 45));
                    }
                    return true;
                }
                int s = age - CHARGE;
                if (s % 2 == 0) w.spawnParticle(Particle.SMOKE, feet.clone().add(r.nextDouble(-1.2, 1.2), 0.1, r.nextDouble(-1.2, 1.2)), 2, 0.1, 0.05, 0.1, 0.02);
                if (s < 20 && s % 3 == 0) w.spawnParticle(Particle.ELECTRIC_SPARK, feet.clone().add(0, 0.2, 0), 4, 1.0, 0.05, 1.0, 0.05);
                if (s >= SMOKE) {
                    for (BlockDisplay d : crater) {
                        if (!d.isValid()) continue;
                        Transformation tr = d.getTransformation();
                        d.setInterpolationDelay(0);
                        d.setInterpolationDuration(10);
                        d.setTransformation(new Transformation(tr.getTranslation(), tr.getLeftRotation(), new Vector3f(0.01f, 0.01f, 0.01f), tr.getRightRotation()));
                    }
                    org.bukkit.Bukkit.getScheduler().runTaskLater(me.stolyy.heroes.Heroes.getInstance(), () -> crater.forEach(BlockDisplay::remove), 11L);
                    return false;
                }
                return true;
            });
        }

        /** A jagged arc of lightning from the sphere's surface down into the ground nearby. */
        private static void arc(World w, Location centre, ThreadLocalRandom r) {
            double a = r.nextDouble(0, Math.PI * 2);
            Vector start = centre.toVector().add(new Vector(Math.cos(a), r.nextDouble(-0.3, 0.6), Math.sin(a)).normalize().multiply(RADIUS));
            Vector end = centre.toVector().add(new Vector(Math.cos(a) * r.nextDouble(2.0, 3.2), -1.0, Math.sin(a) * r.nextDouble(2.0, 3.2)));
            Vector p = start.clone();
            for (int i = 0; i < 10; i++) {
                Vector next = start.clone().add(end.clone().subtract(start).multiply((i + 1) / 10.0))
                        .add(new Vector(r.nextGaussian() * 0.12, r.nextGaussian() * 0.12, r.nextGaussian() * 0.12));
                Vector seg = next.clone().subtract(p);
                for (double s = 0; s < 1; s += 0.34) {
                    w.spawnParticle(Particle.DUST, p.clone().add(seg.clone().multiply(s)).toLocation(w), 1, 0, 0, 0, 0, CORE);
                }
                p = next;
            }
            w.spawnParticle(Particle.ELECTRIC_SPARK, end.toLocation(w), 4, 0.1, 0.05, 0.1, 0.1);
        }

        private static BlockDisplay disc(Location at, Material m, float size, float turn) {
            BlockDisplay d = at.getWorld().spawn(at, BlockDisplay.class, e -> {
                KillFx.tag(e);
                e.setBlock(m.createBlockData());
                e.setBrightness(new Display.Brightness(4, 8));
                e.setTransformation(flat(0.02f, 0.02f, turn));
            });
            org.bukkit.Bukkit.getScheduler().runTaskLater(me.stolyy.heroes.Heroes.getInstance(), () -> {
                if (!d.isValid()) return;
                d.setInterpolationDelay(0);
                d.setInterpolationDuration(3);
                d.setTransformation(flat(size, 0.02f, turn));
            }, 1L);
            return d;
        }
    }

    // =====================================================================================================
    /**
     * Liquid Metal: chrome rises out of the ground around their feet and climbs them until they're a silver statue -
     * then it all melts back into a mirror puddle and soaks away.
     */
    static final class LiquidMetal extends Base {
        private static final float[] LAYERS = {0.15f, 0.45f, 0.75f, 1.05f, 1.35f, 1.65f, 1.9f};
        private static final int PER_LAYER = 4, LAYER_GAP = 4, GROW = 4, HOLD = 18, MELT = 12, PUDDLE = 30;

        LiquidMetal() {
            super("liquidmetal", "Liquid Metal");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, as -> {
                KillFx.stiff(as);
                as.setHeadPose(new EulerAngle(Math.toRadians(30), 0, 0)); // looking down at it
            });
            KillFx.afterLanding(body, at, velocity, 60, this::coat);
        }

        private record Blob(BlockDisplay d, Vector3f centre, float size, Quaternionf rot) {}

        private void coat(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            Location spot = canon(feet);
            ThreadLocalRandom r = ThreadLocalRandom.current();
            List<Blob> blobs = new ArrayList<>();
            int coated = LAYERS.length * LAYER_GAP + GROW, melt = coated + HOLD, puddle = melt + MELT;
            BlockDisplay[] pool = {null};
            KillFx.sound(feet, Sound.ITEM_BUCKET_EMPTY_LAVA, 1.2f, 1.6f);
            KillFx.loop(age -> {
                // A layer of chrome every few ticks, climbing from the feet up.
                if (age % LAYER_GAP == 0 && age / LAYER_GAP <= LAYERS.length && age > 0) {
                    float y = LAYERS[age / LAYER_GAP - 1];
                    for (int i = 0; i < PER_LAYER; i++) {
                        double a = i * Math.PI / 2 + r.nextDouble(-0.3, 0.3);
                        float rad = y > 1.4f ? 0.12f : 0.2f;
                        Vector3f c = new Vector3f((float) (Math.cos(a) * rad), y, (float) (Math.sin(a) * rad));
                        float size = (float) r.nextDouble(0.45, 0.6);
                        Quaternionf q = KillFx.randomTilt(12);
                        BlockDisplay d = w.spawn(spot, BlockDisplay.class, e -> {
                            KillFx.tag(e);
                            e.setBlock(Material.IRON_BLOCK.createBlockData());
                            e.setBrightness(new Display.Brightness(15, 15));
                            e.setTransformation(KillFx.centred(new Vector3f(c).sub(0, 0.3f, 0), 0.02f, q));
                        });
                        org.bukkit.Bukkit.getScheduler().runTaskLater(me.stolyy.heroes.Heroes.getInstance(), () -> {
                            if (!d.isValid()) return;
                            d.setInterpolationDelay(0);
                            d.setInterpolationDuration(GROW);
                            d.setTransformation(KillFx.centred(c, size, q));
                        }, 1L);
                        blobs.add(new Blob(d, c, size, q));
                    }
                    w.spawnParticle(Particle.FALLING_DUST, feet.clone().add(0, y, 0), 6, 0.3, 0.1, 0.3, 0, Material.IRON_BLOCK.createBlockData());
                    KillFx.sound(feet, Sound.BLOCK_LAVA_POP, 1.0f, 1.8f);
                    KillFx.sound(feet, Sound.ITEM_BUCKET_FILL_LAVA, 0.6f, 1.8f);
                }
                if (age == coated) { // a silver statue
                    KillFx.sound(feet, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.6f, 1.2f);
                    KillFx.sound(feet, Sound.BLOCK_ANVIL_PLACE, 0.8f, 1.8f);
                    w.spawnParticle(Particle.END_ROD, feet.clone().add(0, 1, 0), 15, 0.3, 0.8, 0.3, 0.01);
                    if (body.isValid()) body.remove(); // inside it now
                }
                if (age == melt) { // it melts: everything slumps down and spreads into a puddle
                    for (Blob b : blobs) {
                        if (!b.d.isValid()) continue;
                        Vector3f out = new Vector3f(b.centre.x * 4, 0.01f, b.centre.z * 4);
                        b.d.setInterpolationDelay(0);
                        b.d.setInterpolationDuration(MELT);
                        b.d.setTransformation(new Transformation(new Vector3f(out).sub(b.size, 0, b.size), new Quaternionf(),
                                new Vector3f(b.size * 2f, 0.04f, b.size * 2f), new Quaternionf()));
                    }
                    KillFx.sound(feet, Sound.BLOCK_LAVA_AMBIENT, 1.6f, 1.6f);
                    KillFx.sound(feet, Sound.ENTITY_SLIME_SQUISH, 1.4f, 1.4f);
                }
                if (age == puddle) { // one mirror puddle that soaks away
                    for (Blob b : blobs) if (b.d.isValid()) b.d.remove();
                    pool[0] = w.spawn(canon(feet.clone().add(0, 0.01, 0)), BlockDisplay.class, e -> {
                        KillFx.tag(e);
                        e.setBlock(Material.IRON_BLOCK.createBlockData());
                        e.setBrightness(new Display.Brightness(15, 15));
                        e.setTransformation(flat(2.4f, 0.03f, 45));
                    });
                    org.bukkit.Bukkit.getScheduler().runTaskLater(me.stolyy.heroes.Heroes.getInstance(), () -> {
                        if (pool[0] == null || !pool[0].isValid()) return;
                        pool[0].setInterpolationDelay(0);
                        pool[0].setInterpolationDuration(PUDDLE);
                        pool[0].setTransformation(flat(0.02f, 0.01f, 45));
                    }, 2L);
                }
                if (age > puddle && age % 4 == 0) w.spawnParticle(Particle.END_ROD, feet.clone().add(r.nextDouble(-0.8, 0.8), 0.05, r.nextDouble(-0.8, 0.8)), 1, 0, 0, 0, 0);
                if (age >= puddle + PUDDLE + 2) {
                    if (pool[0] != null) pool[0].remove();
                    if (body.isValid()) body.remove();
                    return false;
                }
                return true;
            });
        }
    }
}
