package me.stolyy.heroes.vfx.killeffect;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;

import java.util.List;

/**
 * The animated-model kill effects. Each plays a ModelEngine model (converted for {@link BbAnimation}: {@code killeffects/<id>.json} + the
 * Hero4Pack item models), its sound ({@code killeffect.<sound>}) and its particles, on its timing.
 *
 * <p>Their models carry a grey stand-in body that ModelEngine re-skins as the victim. We can't do that, so where the
 * effect has one it's left out of the conversion and the victim's own body (an armor stand in their hero gear) does
 * what it did - leans back and rises, sinks, swells and pops, loses limbs. Jade Crystallize is a statue of its own, so the body just
 * gives way to the statue.
 */
final class ModelKillEffects {
    private ModelKillEffects() {}

    /** Per tick: the particles, and what the body does (return false when the body's gone). */
    private interface Fx { void at(World w, Location feet, int tick); }

    /** The model playing for the effect whose particles are being drawn right now (all on the main thread). */
    private static BbAnimation.Playback model;

    private interface BodyAct { boolean at(ArmorStand body, Location feet, int tick); }

    static List<KillEffects.KillEffect> all() {
        return List.of(
                new Ec("bubblybubble", "Bubbly Bubble", "bubble", ModelKillEffects::bubbly, ModelKillEffects::limbByLimb),
                new Ec("disintegration", "Disintegration", "digital_disintegration", ModelKillEffects::digital, (b, f, t) -> shrinkOut(b, t, 17, 20)),
                new Ec("ashestoashes", "Goodbye", "dissolve_into_ash", ModelKillEffects::ash, ModelKillEffects::sink),
                new Ec("featherscatter", "Feather Scatter", "feather_scatter", ModelKillEffects::feathers, ModelKillEffects::swellPop),
                // ---- Volume 1 (1.16+ "vanilla" set)
                new Ec("arcadegameover", "Arcade Game Over", "arcade_gameover", ModelKillEffects::none,
                        new Track(new double[]{0, .5, .9, 1.05}, new double[]{0, -2, 6, -10.5}, 24).spin(10, 18, 167)),
                new Ec("knockoutko", "KO", "knockout_ko", ModelKillEffects::knockout,
                        new Track(new double[]{0, .15, .3}, new double[]{0, 5, 6.4}, 27).flat(6)),
                new Ec("plantfoodfeasting", "Plant Food Feasting", "plantfood_feasting", ModelKillEffects::none,
                        new Track(new double[]{0, .5}, new double[]{0, -4}, 17)),
                new Ec("quicksand", "Quicksand", "quicksand", ModelKillEffects::quicksand,
                        new Track(new double[]{0, .3, .6, 1.0, 1.4}, new double[]{0, -4, -11.2, -22.2, -30.2}, 37).legs(14)),
                new Ec("sharkattack", "Shark Attack", "shark_attack", ModelKillEffects::none,
                        new Track(new double[]{0, .2, .3, .4, .75, .9, 1.0, 1.3, 1.45}, new double[]{0, 4.5, 2.9, 7.9, 2.9, -8.6, 7.9, 2.9, -8.6}, 31).hide(7, "legs", "feet", "stand").hide(18, "arms", "hand", "chest")),
                new Ec("tentaclegrasp", "Tentacle Grasp", "tentacle_grasp", ModelKillEffects::none,
                        new Track(new double[]{0, .95, 1.65, 1.9, 2.2, 2.4, 2.5}, new double[]{0, 2.3, 6.3, 15.2, 11.6, -34.8, -68.8}, 50).spin(19, 44, 87)),
                // ---- Vanilla Volume 5
                new Ec("constellation", "Constellation", "constellation", ModelKillEffects::constellation,
                        new Track(new double[]{0, .35, .5}, new double[]{0, -4, 0}, 11)),
                // fog: blown up so the clouds swallow them whole; they're gone by the time it drifts off (1.5s on)
                new Ec("fogenvelop", "Fog Envelop", "fog_envelop", ModelKillEffects::none, new Track(new double[]{0}, new double[]{0}, 30), 1.9f),
                new Ec("jadecrystallize", "Jade Crystallize", "jade_crystallize", ModelKillEffects::jade, ModelKillEffects::statue),
                new Ec("northstarrecalls", "Lights Out", "northstar_recalls", ModelKillEffects::northstar, new Track(new double[]{0}, new double[]{0}, 4)),
                new Ec("prismaticlight", "Prismatic Light", "prismatic_light", ModelKillEffects::none,
                        new Track(new double[]{0, .25, .5}, new double[]{-1, 2, -9}, 10).spin(0, 10, 360)),
                new Ec("quillink", "Quill Ink", "quill_ink", ModelKillEffects::quill,
                        new Track(new double[]{0}, new double[]{0}, 28).hide(13, "legs", "feet", "stand").hide(20, "arms", "hand", "chest")));
    }

    private static final class Ec implements KillEffects.KillEffect {
        private final String id, name, sound;
        private final Fx fx;
        private final BodyAct body;
        private final float scale;

        Ec(String id, String name, String sound, Fx fx, BodyAct body) {
            this(id, name, sound, fx, body, 1f);
        }

        Ec(String id, String name, String sound, Fx fx, BodyAct body, float scale) {
            this.id = id;
            this.name = name;
            this.sound = sound;
            this.fx = fx;
            this.body = body;
            this.scale = scale;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String displayName() {
            return name;
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand stand = KillFx.body(victim, at, KillFx::stiff);
            KillFx.afterLanding(stand, at, velocity, 60, this::run);
        }

        private void run(ArmorStand stand) {
            World w = stand.getWorld();
            Location feet = stand.getLocation();
            stand.setGravity(false);
            // KO's letters are flat: turn the model to the nearest player so it reads K.O. (their ModelEngine version
            // faced the killer); the rest keep the way the victim faced
            float yaw = id.equals("knockoutko") ? facingNearestPlayer(feet) + 180f : feet.getYaw();
            BbAnimation.Playback pb = BbAnimation.load(id).play(feet, yaw, scale);
            w.playSound(feet, "killeffect." + sound, 3f, 1f);
            boolean[] bodyGone = {false};
            KillFx.loop(tick -> {
                model = pb;
                fx.at(w, feet, tick);
                if (!bodyGone[0]) {
                    if (!stand.isValid() || !body.at(stand, feet, tick)) {
                        bodyGone[0] = true;
                        if (stand.isValid()) stand.remove();
                    }
                }
                return tick < 30 || !bodyGone[0] && tick < 60;
            });
        }
    }

    /** The yaw that turns a model's front toward the nearest player. */
    private static float facingNearestPlayer(Location feet) {
        org.bukkit.entity.Player best = null;
        double bestD = Double.MAX_VALUE;
        for (org.bukkit.entity.Player p : feet.getWorld().getPlayers()) {
            double d = p.getLocation().distanceSquared(feet);
            if (d > 0.25 && d < bestD) {
                bestD = d;
                best = p;
            }
        }
        if (best == null) return feet.getYaw();
        Vector to = best.getLocation().toVector().subtract(feet.toVector());
        return (float) Math.toDegrees(Math.atan2(-to.getX(), to.getZ()));
    }

    // ------------------------------------------------------------------ their particles

    private static Location mid(Location feet) {
        return feet.clone().add(0, 1.0, 0);
    }

    private static final Particle.DustTransition DARK = new Particle.DustTransition(Color.fromRGB(0x62, 0x24, 0x61), Color.BLACK, 1.75f);

    private static void bubbly(World w, Location feet, int t) {
        if (t <= 22 && t % 2 == 0) w.spawnParticle(Particle.SPLASH, mid(feet), 10, 0.5, 0.75, 0.5, 0);
        if (t <= 20) w.spawnParticle(Particle.BUBBLE_COLUMN_UP, mid(feet), 25, 0.5, 0.75, 0.5, 0);
    }

    private static void digital(World w, Location feet, int t) {
        if (t > 20) return;
        w.spawnParticle(Particle.END_ROD, mid(feet), 10, 0.5, 1.75, 0.5, 0.08);
        w.spawnParticle(Particle.ELECTRIC_SPARK, mid(feet), 10, 0.5, 1.75, 0.5, 0);
    }

    private static void ash(World w, Location feet, int t) {
        if (t <= 56) {
            w.spawnParticle(Particle.FLAME, mid(feet), 2, 0.5, 1.75, 0.5, 0.02);
            w.spawnParticle(Particle.SMOKE, mid(feet), 10, 0.5, 1.75, 0.5, 0.02);
        }
        if (t <= 56 && t % 2 == 0) w.spawnParticle(Particle.LAVA, feet, 1, 0.5, 0, 0.5, 0);
    }

    private static final org.bukkit.block.data.BlockData DOWN = Material.WHITE_WOOL.createBlockData();

    private static void feathers(World w, Location feet, int t) {
        if (t == 5) w.spawnParticle(Particle.SNOWFLAKE, mid(feet), 40, 0.5, 1.25, 0.5, 0.1);
        // white down drifting to the ground, from the pop on
        if (t >= 3 && t <= 30) {
            int n = t <= 10 ? 18 : 8;
            w.spawnParticle(Particle.FALLING_DUST, feet.clone().add(0, 1.6, 0), n, 1.0, 0.9, 1.0, 0, DOWN);
        }
        if (t == 3) { // and a burst of white specks falling outward
            java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
            for (int i = 0; i < 70; i++) {
                Location at = feet.clone().add(r.nextGaussian() * 0.35, 0.9 + r.nextDouble(1.6), r.nextGaussian() * 0.35);
                Location to = at.clone().add(r.nextGaussian() * 1.3, -r.nextDouble(1.0, 2.4), r.nextGaussian() * 1.3);
                w.spawnParticle(Particle.TRAIL, at, 1, 0, 0, 0, 0, new Particle.Trail(to, Color.WHITE, r.nextInt(28, 50)));
            }
        }
    }

    private static final Particle.DustTransition SAND = new Particle.DustTransition(Color.fromRGB(0xe7, 0xe0, 0xac), Color.BLACK, 1f);

    // ---- Volume 1 (1.16+) particles

    private static void none(World w, Location feet, int t) {}

    private static final Particle.DustOptions SANDY = new Particle.DustOptions(Color.fromRGB(0xe6, 0xc8, 0x7a), 2f);

    private static void quicksand(World w, Location feet, int t) {
        if (t >= 7 && t <= 9) {
            w.spawnParticle(Particle.ASH, mid(feet), 50, 0.5, 1.75, 0.5, 0.25);
            w.spawnParticle(Particle.SMOKE, mid(feet), 50, 0.5, 1.75, 0.5, 0.05);
        }
        if (t <= 18 && t % 2 == 0) w.spawnParticle(Particle.DUST, feet.clone().add(0, 0.3, 0), 20, 1, 1, 1, 0, SANDY);
    }

    /** Their stab spurts come off the crewmate's knife hand; it's in front of them at chest height. */
    private static void knockout(World w, Location feet, int t) {
        if (t == 0) w.spawnParticle(Particle.EXPLOSION, feet.clone().add(0, 1, 0), 1, 0, 0, 0, 0);
    }

    // ---- Vanilla Volume 5 particles (some fire from a moving part of the model)

    private static final Particle.DustTransition[] AURORA = {
            new Particle.DustTransition(Color.fromRGB(0xff, 0x94, 0xb3), Color.fromRGB(0xff, 0xf6, 0xae), 1.2f),
            new Particle.DustTransition(Color.fromRGB(0xff, 0xf6, 0xae), Color.fromRGB(0x9c, 0xd8, 0xfc), 1.2f),
            new Particle.DustTransition(Color.fromRGB(0x9c, 0xd8, 0xfc), Color.fromRGB(0xff, 0x94, 0xb3), 1.2f),
    };

    private static void constellation(World w, Location feet, int t) {
        if (t == 10) w.spawnParticle(Particle.FLASH, mid(feet), 2, 0, 0, 0, 0, Color.WHITE);
        if (t >= 10 && t <= 46 && t % 2 == 0) w.spawnParticle(Particle.WHITE_ASH, feet.clone().add(0, 1.75, 0), 10, 1, 0.35, 1, 0.3);
    }

    private static void jade(World w, Location feet, int t) {
        if (t == 0) w.spawnParticle(Particle.BLOCK, mid(feet), 100, 0.25, 0.5, 0.25, 0, Material.OXIDIZED_COPPER.createBlockData());
    }

    private static void northstar(World w, Location feet, int t) {
        if (t == 0) w.spawnParticle(Particle.FLASH, feet.clone().add(0, 1.5, 0), 2, 0, 0, 0, 0, Color.WHITE);
        if (t == 4 || t == 5) {
            w.spawnParticle(Particle.END_ROD, feet.clone().add(0, 1.75, 0), 20, 0.25, 0.25, 0.25, 0.3);
            w.spawnParticle(Particle.WHITE_ASH, feet.clone().add(0, 1.75, 0), 40, 0.25, 0.25, 0.25, 0.3);
        }
    }

    private static final Particle.DustOptions INK = new Particle.DustOptions(Color.BLACK, 3f);

    private static void quill(World w, Location feet, int t) {
        if (model == null) return;
        String part = t == 15 ? "bone5" : t == 20 ? "bone4" : t == 30 ? "bone2" : null;
        if (part != null) w.spawnParticle(Particle.DUST, model.part(part), 10, 0.3, 0.1, 0.3, 0, INK);
    }

    // ------------------------------------------------------------------ what the body does, after their grey body

    /**
     * Follows their grey body: its height (pixels, at times in seconds), gone at {@code vanish} (ticks). Optional:
     * a turn on the spot, arms/legs popping off, and falling flat - armor stands can't lie down, so at that tick the
     * body becomes a prone {@link org.bukkit.entity.Mannequin} in the same gear.
     */
    private static final class Track implements BodyAct {
        private final double[] times, ys;
        private final int vanish;
        private int spinFrom = -1, spinTo, armsAt = -1, legsAt = -1, flatAt = -1;
        private float spinDeg;
        private static final java.util.Map<java.util.UUID, org.bukkit.entity.Mannequin> FLAT = new java.util.HashMap<>();

        Track(double[] times, double[] ys, int vanish) {
            this.times = times;
            this.ys = ys;
            this.vanish = vanish;
        }

        Track spin(int from, int to, float degrees) {
            spinFrom = from;
            spinTo = to;
            spinDeg = degrees;
            return this;
        }

        Track arms(int at) {
            armsAt = at;
            return this;
        }

        Track legs(int at) {
            legsAt = at;
            return this;
        }

        Track flat(int at) {
            flatAt = at;
            return this;
        }

        private final java.util.Map<Integer, String[]> hides = new java.util.HashMap<>();

        /** At {@code tick}, these come off: head, chest, arms, hand, legs, feet. */
        Track hide(int tick, String... parts) {
            hides.put(tick, parts);
            return this;
        }

        private double y(double sec) {
            if (sec <= times[0]) return ys[0];
            for (int i = 0; i < times.length - 1; i++) {
                if (sec <= times[i + 1]) return ys[i] + (ys[i + 1] - ys[i]) * (sec - times[i]) / (times[i + 1] - times[i]);
            }
            return ys[ys.length - 1];
        }

        @Override
        public boolean at(ArmorStand b, Location feet, int t) {
            org.bukkit.entity.Mannequin m = FLAT.get(b.getUniqueId());
            if (t >= vanish) {
                if (m != null) m.remove();
                FLAT.remove(b.getUniqueId());
                return false;
            }
            if (t == flatAt) { // down they go
                Location at = feet.clone();
                at.setPitch(0);
                EntityEquipment from = b.getEquipment();
                m = b.getWorld().spawn(at, org.bukkit.entity.Mannequin.class, mm -> {
                    KillFx.tag(mm);
                    mm.setInvulnerable(true);
                    mm.setSilent(true);
                    mm.setInvisible(true);
                    mm.setGravity(false);
                    mm.setDescription(net.kyori.adventure.text.Component.empty());
                    mm.setCustomNameVisible(false);
                    EntityEquipment to = mm.getEquipment();
                    if (from != null && to != null) {
                        to.setHelmet(from.getHelmet());
                        to.setChestplate(from.getChestplate());
                        to.setLeggings(from.getLeggings());
                        to.setBoots(from.getBoots());
                        to.setItemInMainHand(from.getItemInMainHand());
                    }
                });
                m.setBodyYaw(feet.getYaw());
                m.setPose(org.bukkit.entity.Pose.SWIMMING, true);
                FLAT.put(b.getUniqueId(), m);
                b.setInvisible(true);
                if (from != null) {
                    from.setHelmet(null);
                    from.setChestplate(null);
                    from.setLeggings(null);
                    from.setBoots(null);
                    from.setItemInMainHand(null);
                }
            }
            if (m != null) return true; // lying there
            Location at = feet.clone().add(0, y(t / 20.0) / 16.0, 0);
            if (spinFrom >= 0 && t >= spinFrom) at.setYaw(feet.getYaw() + spinDeg * Math.min(1f, (t - spinFrom) / (float) Math.max(1, spinTo - spinFrom)));
            b.teleport(at);
            EntityEquipment eq = b.getEquipment();
            String[] off = hides.get(t);
            if (off != null && eq != null) for (String part : off) {
                switch (part) {
                    case "head" -> eq.setHelmet(null);
                    case "chest" -> eq.setChestplate(null);
                    case "arms" -> b.setArms(false);
                    case "hand" -> eq.setItemInMainHand(null);
                    case "legs" -> eq.setLeggings(null);
                    case "feet" -> eq.setBoots(null);
                    case "stand" -> b.setInvisible(true); // the wooden stand itself (its legs show once the gear's off)
                    default -> { }
                }
            }
            if (eq != null && t == armsAt) {
                b.setArms(false);
                eq.setItemInMainHand(null);
            }
            if (eq != null && t == legsAt) {
                eq.setLeggings(null);
                eq.setBoots(null);
            }
            return true;
        }
    }

    private static void scale(ArmorStand b, double s) {
        var a = b.getAttribute(Attribute.SCALE);
        if (a != null) a.setBaseValue(Math.max(0.0625, s));
    }

    /** Glass / Ice / Sand: their statue takes over straight away. */
    private static boolean statue(ArmorStand b, Location feet, int t) {
        return false;
    }

    /** Shrinks away between {@code from} and {@code to}, then gone. */
    private static boolean shrinkOut(ArmorStand b, int t, int from, int to) {
        if (t >= from) scale(b, 1 - (t - from + 1) / (double) (to - from + 1));
        return t < to;
    }

    /** Dark Matter: thrown back, arms reaching up - then lifted and gone (0.85 - 1.0s). */
    private static boolean leanBackRise(ArmorStand b, Location feet, int t) {
        if (t == 0) {
            b.setHeadPose(new EulerAngle(Math.toRadians(-26), 0, 0));
            b.setBodyPose(new EulerAngle(Math.toRadians(-25), 0, 0));
            b.setRightArmPose(new EulerAngle(Math.toRadians(-150), 0, Math.toRadians(14)));
            b.setLeftArmPose(new EulerAngle(Math.toRadians(-150), 0, Math.toRadians(-14)));
        }
        if (t >= 17) {
            double k = (t - 16) / 4.0;
            b.teleport(feet.clone().add(0, 1.3 * k, 0));
            scale(b, 1 - k);
        }
        return t < 20;
    }

    /** Bubbly Bubble: popped a piece at a time - an arm, then the other arm and a leg, then the rest, the head last. */
    private static boolean limbByLimb(ArmorStand b, Location feet, int t) {
        EntityEquipment eq = b.getEquipment();
        if (eq == null) return t < 12;
        if (t == 3) eq.setItemInMainHand(null);
        if (t == 6) {
            b.setArms(false);
            eq.setBoots(null);
        }
        if (t == 9) {
            eq.setChestplate(null);
            eq.setLeggings(null);
            b.setInvisible(true);
        }
        return t < 12;
    }

    /**
     * Ashes to Ashes, done as "I'll be back": a thumbs up, then they sink slowly into the molten ash at full size,
     * the arm last - with a glowing thumbs up made of particles over the fist, going down with it.
     */
    private static boolean sink(ArmorStand b, Location feet, int t) {
        EntityEquipment eq = b.getEquipment();
        if (t == 4) {
            if (eq != null) eq.setItemInMainHand(null);
            b.setHeadPose(new EulerAngle(Math.toRadians(-10), 0, 0));
        }
        if (t >= 4 && t <= 12) { // the arm comes up: thumbs up
            double k = (t - 4) / 8.0;
            b.setRightArmPose(new EulerAngle(Math.toRadians(-15 - 165 * k), Math.toRadians(10 * k), Math.toRadians(8 * k)));
        }
        double depth = 0;
        if (t >= 10) {
            double k = Math.min(1, (t - 10) / 46.0);
            depth = 2.45 * (k * k * (3 - 2 * k)); // slow in, slow out - down past the fingertips
            b.teleport(feet.clone().subtract(0, depth, 0));
        }
        if (t >= 13 && t <= 54 && t % 2 == 0) thumbsUp(feet); // stays put, hanging where the fist went up
        if (t % 10 == 0 && t >= 10) KillFx.sound(feet, org.bukkit.Sound.BLOCK_LAVA_POP, 0.9f, 0.6f);
        return t < 57;
    }

    /**
     * The thumbs up, in pixels: thumb straight up on the left, four curled fingers stacked to the right with a gap
     * between each, the cuff at the bottom-left (X = molten, H = highlight, C = cuff).
     */
    private static final String[] THUMB = {
            "...HX.......",
            "...HXX......",
            "...HXX......",
            "..HXXX......",
            "..HXXX......",
            "HXXXXXXXXXX.",
            "CXXXXXX.....",
            "CXXXXXXXXXXX",
            "CXXXXXX.....",
            "CXXXXXXXXXX.",
            "CXXXXXX.....",
            "CXXXXXXXXX..",
            "CXXXXXX.....",
            ".XXXXXXXX...",
    };
    private static final Particle.DustOptions CUFF = new Particle.DustOptions(Color.fromRGB(120, 40, 10), 1.0f);
    private static final Particle.DustOptions MOLTEN = new Particle.DustOptions(Color.fromRGB(255, 120, 20), 1.1f);
    private static final Particle.DustOptions MOLTEN_HI = new Particle.DustOptions(Color.fromRGB(255, 220, 90), 1.1f);

    /** Drawn for each nearby player facing them, over the raised fist, sinking as the body does. */
    private static void thumbsUp(Location feet) {
        double yaw = Math.toRadians(feet.getYaw());
        Vector right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw)); // the stand's right side, where the arm is
        Location centre = feet.clone().add(right.multiply(0.35)).add(0, 2.35 + 0.95, 0);
        double step = 0.1;
        for (org.bukkit.entity.Player p : feet.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(feet) > 64 * 64) continue;
            Vector toward = p.getEyeLocation().toVector().subtract(centre.toVector()).setY(0);
            if (toward.lengthSquared() < 1e-4) toward = new Vector(0, 0, 1);
            toward.normalize();
            Vector side = new Vector(toward.getZ(), 0, -toward.getX());
            for (int row = 0; row < THUMB.length; row++) {
                for (int col = 0; col < THUMB[row].length(); col++) {
                    char c = THUMB[row].charAt(col);
                    if (c == '.') continue;
                    Location at = centre.clone().add(side.clone().multiply((col - THUMB[row].length() / 2.0) * step)).add(0, (THUMB.length / 2.0 - row) * step, 0);
                    p.spawnParticle(Particle.DUST, at, 1, 0, 0, 0, 0, c == 'H' ? MOLTEN_HI : c == 'C' ? CUFF : MOLTEN);
                }
            }
        }
    }
    /** Feather Scatter: they're thrown up a little, swelling - and burst into feathers (0.15s). */
    private static boolean swellPop(ArmorStand b, Location feet, int t) {
        if (t == 0) {
            b.setHeadPose(new EulerAngle(Math.toRadians(-25), 0, 0));
            b.setRightArmPose(new EulerAngle(Math.toRadians(-130), 0, Math.toRadians(40)));
            b.setLeftArmPose(new EulerAngle(Math.toRadians(-130), 0, Math.toRadians(-40)));
        }
        double k = Math.min(1, (t + 1) / 2.0);
        b.teleport(feet.clone().add(0, 0.75 * k, 0));
        scale(b, 1 + 0.5 * k);
        if (t == 2) silhouette(b, feet.clone().add(0, 0.75, 0), 1.5);
        return t < 3;
    }

    /** The body as boxes (x right, y up from the feet, z forward; half-sizes): head, torso, arms, legs. */
    private static final double[][] PARTS = {
            // cx, cy, cz, hx, hy, hz, which colour (0 head, 1 chest, 2 legs, 3 boots)
            {0, 1.75, 0, 0.25, 0.25, 0.25, 0},
            {0, 1.125, 0, 0.25, 0.375, 0.125, 1},
            {0.375, 1.125, 0, 0.125, 0.375, 0.125, 1},
            {-0.375, 1.125, 0, 0.125, 0.375, 0.125, 1},
            {0.125, 0.55, 0, 0.125, 0.2, 0.125, 2},
            {-0.125, 0.55, 0, 0.125, 0.2, 0.125, 2},
            {0.125, 0.17, 0, 0.125, 0.17, 0.125, 3},
            {-0.125, 0.17, 0, 0.125, 0.17, 0.125, 3},
    };

    /**
     * Feather Scatter's after-image: specks over the shape of their body, in their hero's colours, that fall and drift
     * outward - the figure coming apart. TRAIL particles, so they really move.
     */
    private static void silhouette(ArmorStand b, Location base, double size) {
        World w = b.getWorld();
        java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
        EntityEquipment eq = b.getEquipment();
        Color chest = dye(eq != null ? eq.getChestplate() : null, Color.fromRGB(235, 235, 235));
        Color[] colours = {chest, chest, dye(eq != null ? eq.getLeggings() : null, chest), dye(eq != null ? eq.getBoots() : null, chest)};
        double yaw = Math.toRadians(base.getYaw());
        double cos = Math.cos(yaw), sin = Math.sin(yaw);
        Location centre = base.clone().add(0, 1.0 * size, 0);
        for (double[] p : PARTS) {
            int n = (int) Math.round(140 * p[3] * p[4] * 4); // more specks on bigger parts
            for (int i = 0; i < Math.max(8, n); i++) {
                double x = (p[0] + r.nextDouble(-p[3], p[3])) * size, y = (p[1] + r.nextDouble(-p[4], p[4])) * size, z = (p[2] + r.nextDouble(-p[5], p[5])) * size;
                Location at = base.clone().add(x * cos - z * sin, y, x * sin + z * cos); // turned the way they faced
                Vector out = at.toVector().subtract(centre.toVector());
                if (out.lengthSquared() < 1e-4) out = new Vector(0, 0.1, 0);
                out.normalize().multiply(r.nextDouble(0.5, 1.6));
                Location to = at.clone().add(out).add(r.nextGaussian() * 0.2, -r.nextDouble(1.2, 2.6), r.nextGaussian() * 0.2);
                Color c = colours[(int) p[6]];
                w.spawnParticle(Particle.DUST, at, 1, 0, 0, 0, 0, new Particle.DustOptions(c, 0.9f));
                w.spawnParticle(Particle.TRAIL, at, 1, 0, 0, 0, 0, new Particle.Trail(to, c, r.nextInt(24, 44)));
            }
        }
    }

    private static Color dye(org.bukkit.inventory.ItemStack item, Color fallback) {
        if (item != null && item.getItemMeta() instanceof org.bukkit.inventory.meta.LeatherArmorMeta m) return m.getColor();
        return fallback;
    }
}
